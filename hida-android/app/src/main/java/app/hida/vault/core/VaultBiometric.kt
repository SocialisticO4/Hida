package app.hida.vault.core

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.crypto.Cipher
import kotlin.coroutines.resume

/**
 * Biometric prompts for the vault, on AndroidX [BiometricPrompt].
 *
 * Enrol and unlock are bound to a [BiometricPrompt.CryptoObject] and allow class 3
 * (BIOMETRIC_STRONG) only: the Keystore key that wraps the file key works only inside the
 * cipher the system hands back after it has verified the biometric. A prompt that merely reports
 * "the user passed" could not use that key, and must never be put in front of it.
 *
 * No logo is ever set on the sheet. From Android 15 the system refuses a prompt that carries a
 * logo (SecurityException in AuthService) unless the app holds SET_BIOMETRIC_DIALOG_ADVANCED,
 * which is reserved for system apps, so setting one would break every prompt. The sheet shows
 * the application's own icon; the title is the caller's (the disguise label).
 */
internal object VaultBiometric {

    /** One callback thread for every prompt. */
    private val executor: Executor by lazy { Executors.newSingleThreadExecutor() }

    /** Class 3 only: a class 2 sensor (many face unlocks) cannot authorise the vault's key. */
    fun canAuthenticate(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS

    suspend fun unlock(activity: FragmentActivity, crypto: CryptoManager, text: BiometricPromptText): BiometricResult {
        if (!crypto.isBiometricUnlockEnrolled()) return BiometricResult.NotEnrolled
        val cipher = withContext(Dispatchers.Default) { crypto.biometricDecryptCipher() }
        if (cipher == null) {
            // Keystore key gone or permanently invalidated (a new fingerprint was enrolled).
            crypto.disableBiometricUnlock()
            return BiometricResult.KeyInvalidated
        }
        return when (val outcome = prompt(activity, text, cipher, cryptoBound = true)) {
            is PromptOutcome.Authenticated -> {
                val ok = outcome.cipher != null &&
                    withContext(Dispatchers.Default) { crypto.finishBiometricUnlock(outcome.cipher) }
                if (ok) {
                    BiometricResult.Success
                } else {
                    crypto.disableBiometricUnlock()
                    BiometricResult.KeyInvalidated
                }
            }
            is PromptOutcome.Error -> outcome.result
        }
    }

    suspend fun enroll(activity: FragmentActivity, crypto: CryptoManager, text: BiometricPromptText): BiometricResult {
        if (!crypto.isVaultUnlocked()) return BiometricResult.VaultLocked
        if (!canAuthenticate(activity)) return BiometricResult.NotAvailable
        // Key generation can take a moment in StrongBox: keep it off the main thread.
        val cipher = withContext(Dispatchers.Default) { crypto.biometricEnrollCipher() }
            ?: return BiometricResult.NotAvailable
        return when (val outcome = prompt(activity, text, cipher, cryptoBound = true)) {
            is PromptOutcome.Authenticated -> {
                val ok = outcome.cipher != null &&
                    withContext(Dispatchers.Default) { crypto.finishBiometricEnroll(outcome.cipher) }
                if (ok) {
                    BiometricResult.Success
                } else {
                    crypto.disableBiometricUnlock()
                    BiometricResult.Failed("Could not save the biometric key")
                }
            }
            is PromptOutcome.Error -> {
                // Drop the half-made key so the next attempt starts clean.
                crypto.disableBiometricUnlock()
                outcome.result
            }
        }
    }

    /** Presence check only (class 2 or 3 biometric, or the device credential). Unlocks nothing. */
    suspend fun confirmPresence(activity: FragmentActivity, text: BiometricPromptText): BiometricResult =
        when (val outcome = prompt(activity, text, cipher = null, cryptoBound = false)) {
            is PromptOutcome.Authenticated -> BiometricResult.Success
            is PromptOutcome.Error -> outcome.result
        }

    private sealed interface PromptOutcome {
        class Authenticated(val cipher: Cipher?) : PromptOutcome
        class Error(val result: BiometricResult) : PromptOutcome
    }

    private suspend fun prompt(
        activity: FragmentActivity,
        text: BiometricPromptText,
        cipher: Cipher?,
        cryptoBound: Boolean,
    ): PromptOutcome = withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine { continuation ->
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (continuation.isActive) {
                        continuation.resume(PromptOutcome.Authenticated(result.cryptoObject?.cipher))
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (continuation.isActive) {
                        continuation.resume(PromptOutcome.Error(mapError(errorCode, errString)))
                    }
                }
                // onAuthenticationFailed (one non-matching touch) is not final: the sheet stays up.
            }
            try {
                val prompt = BiometricPrompt(activity, executor, callback)
                val builder = BiometricPrompt.PromptInfo.Builder()
                    .setTitle(text.title)
                    .setSubtitle(text.subtitle)
                    .setConfirmationRequired(true)
                if (cryptoBound) {
                    // A CryptoObject prompt must be class 3 and cannot offer the device credential.
                    builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        .setNegativeButtonText(text.negativeButton)
                } else {
                    builder.setAllowedAuthenticators(
                        BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    )
                }
                if (cipher != null) {
                    prompt.authenticate(builder.build(), BiometricPrompt.CryptoObject(cipher))
                } else {
                    prompt.authenticate(builder.build())
                }
                continuation.invokeOnCancellation {
                    activity.runOnUiThread {
                        try {
                            prompt.cancelAuthentication()
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (e: Throwable) {
                if (continuation.isActive) {
                    continuation.resume(PromptOutcome.Error(BiometricResult.Failed("Biometric prompt could not start")))
                }
            }
        }
    }

    private fun mapError(code: Int, message: CharSequence): BiometricResult = when (code) {
        BiometricPrompt.ERROR_CANCELED,
        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
        BiometricPrompt.ERROR_USER_CANCELED,
        BiometricPrompt.ERROR_TIMEOUT,
        -> BiometricResult.Cancelled

        BiometricPrompt.ERROR_HW_NOT_PRESENT,
        BiometricPrompt.ERROR_HW_UNAVAILABLE,
        BiometricPrompt.ERROR_NO_BIOMETRICS,
        BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
        -> BiometricResult.NotAvailable

        BiometricPrompt.ERROR_LOCKOUT,
        BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
        -> BiometricResult.Lockout

        else -> BiometricResult.Failed(message.toString())
    }
}
