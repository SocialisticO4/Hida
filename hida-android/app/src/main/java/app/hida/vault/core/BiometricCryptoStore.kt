package app.hida.vault.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages a biometric-required Android Keystore key that wraps the in-memory
 * ChaCha20 file key. Without successful BiometricPrompt, the wrap cannot be
 * inverted — even by the app process — because the Keystore enforces user-auth
 * on cipher use.
 *
 * Flow:
 *  enroll(chaChaKeyBytes)         — called once, while vault is unlocked, to enable biometric.
 *  decryptCipher()                — returns Cipher init'd in DECRYPT_MODE; pass to BiometricPrompt.
 *  unwrap(authorisedCipher)       — after BiometricPrompt success, recover ChaCha20 key bytes.
 *  disable()                      — delete Keystore entry + persisted blob.
 */
internal class BiometricCryptoStore {

    // Lazy: the Keystore is only touched once a biometric wrap exists or is being created.
    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    }

    fun isEnrolled(prefs: PreferencesManager): Boolean =
        prefs.getBiometricWrappedKey() != null &&
            prefs.getBiometricWrappedIv() != null &&
            keyStore.containsAlias(KEY_ALIAS)

    /**
     * Build the cipher used for enrollment. Caller MUST pass this cipher into
     * [androidx.biometric.BiometricPrompt.CryptoObject] and only call [finishEnroll]
     * with the cipher returned in the success result. Calling `cipher.doFinal()`
     * directly here would throw `UserNotAuthenticatedException` because the key is
     * created with `setUserAuthenticationRequired(true)`.
     */
    fun enrollCipher(): Cipher? {
        return try {
            // Recreate the alias on every enroll so a fresh IV/key is used.
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
            try {
                Cipher.getInstance(TRANSFORMATION).also { it.init(Cipher.ENCRYPT_MODE, createBiometricKey(true)) }
            } catch (_: Exception) {
                // A StrongBox that generated the key but cannot start the cipher: use the TEE.
                Cipher.getInstance(TRANSFORMATION).also { it.init(Cipher.ENCRYPT_MODE, createBiometricKey(false)) }
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Use the now-authorised cipher (after BiometricPrompt success) to wrap the key. */
    fun finishEnroll(
        authorisedCipher: Cipher,
        chaChaKeyBytes: ByteArray,
        prefs: PreferencesManager,
    ): Boolean {
        return try {
            val iv = authorisedCipher.iv
            val wrapped = authorisedCipher.doFinal(chaChaKeyBytes)
            prefs.saveBiometricWrappedKey(
                Base64.getEncoder().encodeToString(wrapped),
                Base64.getEncoder().encodeToString(iv),
            )
            true
        } catch (_: Exception) {
            disable(prefs)
            false
        }
    }

    /** Caller passes this into [androidx.biometric.BiometricPrompt.CryptoObject]. */
    fun decryptCipher(prefs: PreferencesManager): Cipher? {
        return try {
            val ivStr = prefs.getBiometricWrappedIv() ?: return null
            val iv = Base64.getDecoder().decode(ivStr)
            val ksKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: return null
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, ksKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            }
        } catch (_: Exception) {
            null
        }
    }

    /** After successful BiometricPrompt, the [authorisedCipher] is single-use authorised. */
    fun unwrap(authorisedCipher: Cipher, prefs: PreferencesManager): ByteArray? {
        return try {
            val wrappedStr = prefs.getBiometricWrappedKey() ?: return null
            val wrapped = Base64.getDecoder().decode(wrappedStr)
            authorisedCipher.doFinal(wrapped)
        } catch (_: Exception) {
            null
        }
    }

    fun disable(prefs: PreferencesManager) {
        try {
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        } catch (_: Exception) {
            // ignored — clearing prefs is the source of truth from the user's perspective
        }
        prefs.clearBiometricWrappedKey()
    }

    /** StrongBox when available (TEE otherwise); unlocked-device-required on Android 15+. */
    private fun createBiometricKey(allowStrongBox: Boolean): SecretKey {
        KeystoreKeys.generate(KEY_ALIAS, KeyProperties.KEY_ALGORITHM_AES, allowStrongBox) { strongBox ->
            KeystoreKeys.harden(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(true)
                    // Invalidate the wrap when the user changes/adds a fingerprint, mirroring
                    // best practice for biometric-bound keys.
                    .setInvalidatedByBiometricEnrollment(true),
                strongBox,
            ).build()
        }
        return keyStore.getKey(KEY_ALIAS, null) as SecretKey
    }

    /** True if the current biometric key is held by StrongBox (keys enrolled before this
     *  build stay in the TEE until the user re-enables biometric unlock). */
    fun isStrongBoxBacked(): Boolean = KeystoreKeys.isStrongBoxBacked(KEY_ALIAS)

    companion object {
        const val KEY_ALIAS = "HidaVaultBiometricKey"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
