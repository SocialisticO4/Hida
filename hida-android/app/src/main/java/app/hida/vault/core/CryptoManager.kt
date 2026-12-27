package app.hida.vault.core

import android.app.ActivityManager
import android.content.Context
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * A secret could not be checked because the phone failed, not because the secret is wrong: the
 * Keystore returned an error, a key is missing, or there was no memory for the key derivation.
 * Nothing is counted for such an attempt; the caller asks the user to try again.
 */
class VaultUnavailableException(cause: Throwable? = null) : IllegalStateException("The vault could not be checked", cause)

/**
 * CryptoManager — secret-bound chunked ChaCha20-Poly1305 encryption.
 *
 * One random 32-byte ChaCha20 file key per vault encrypts every file. It is stored only wrapped
 * (AES-256-GCM) under a key derived from the user's secret (6-128 characters; digits-only PINs
 * and passphrases both work):
 *
 *  - Format 3 (current): Keystore HMAC pepper chain + Argon2id, see [VaultKdf]. Parameters and
 *    the pepper key alias live beside the salt; the pepper key is rotated on every new wrap.
 *  - Format 2 (written by v2.x): HMAC-SHA256(Keystore pepper, PIN) -> PBKDF2-HMAC-SHA256 600k.
 *    Still unlocks, and a successful format 2 unlock re-wraps the same file key to format 3 in
 *    one commit(); no media file is touched.
 *  - Format 1: pre-pepper. Not accepted; [isVaultLegacyFormat] tells the UI to reset.
 *
 * The unwrapped file key lives only in process memory while the vault is unlocked; [lockVault]
 * zeroes it and revokes every media URI. See ENCRYPTION.md for the full design and threat model.
 *
 * Everything device-specific is injected (settings, hardware keys, calibration, file deletion)
 * so the wrap logic runs unchanged in JVM unit tests. Production code uses [getInstance].
 */
internal class CryptoManager(
    private val prefs: PreferencesManager,
    private val keys: HardwareKeys,
    /** Picks KDF parameters for a new wrap under the given pepper alias. */
    private val calibrate: (pepperAlias: String) -> KdfParams,
    /** Deletes every vault file and cache; part of [wipeEverything]. */
    private val deleteVaultFiles: () -> Unit,
    /** Runs after the session key is zeroed (revokes media URIs). */
    private val onLock: () -> Unit,
) {

    private val biometricStore = BiometricCryptoStore()
    private val random = SecureRandom()

    // Session key. Chunk operations hold the read lock, so lockVault (write lock) can never zero
    // the key while a chunk is being encrypted — an import racing a lock must fail, not write a
    // file under an all-zero key.
    private val sessionLock = ReentrantReadWriteLock()
    @Volatile private var sessionChaChaKey: SecretKey? = null
    @Volatile private var sessionChaChaBytes: ByteArray? = null

    /** Serialises every read-modify-write of the wrap (setup, change, migration, wipe). */
    private val wrapLock = Any()

    // ==================== Vault state ====================

    fun isVaultInitialized(): Boolean =
        prefs.getPinSalt() != null && prefs.getWrappedKeyV2() != null

    fun isVaultUnlocked(): Boolean = sessionChaChaKey != null

    /** True only for format 1 (pre-pepper) vaults, which the app must reset. Format 2 vaults
     *  are not legacy: they unlock and migrate to format 3. */
    fun isVaultLegacyFormat(): Boolean =
        isVaultInitialized() && prefs.getWrapFormatVersion() < WRAP_FORMAT_PEPPERED

    fun getWrapFormatVersion(): Int = if (isVaultInitialized()) prefs.getWrapFormatVersion() else 0

    /** "digits", "text" or "none". Lets the UI pick keypad vs text entry without the secret. */
    fun getSecretKind(): String {
        if (!isVaultInitialized()) return "none"
        return prefs.getSecretKind() ?: SECRET_KIND_DIGITS
    }

    /**
     * First-time setup. Generates the file key and wraps it in format 3. Throws if the vault is
     * already initialized or the secret is not 6-128 characters. A setup that fails leaves no vault.
     */
    fun setupVault(secret: String) {
        val normalized = VaultKdf.normalize(secret)
        require(VaultKdf.isValidSecret(normalized)) { "Secret must be 6-128 characters" }
        // With lost keys the settings read as empty, which looks like "no vault". Nothing may be
        // deleted in that state except by the reset the user confirmed (Vault.resetLostVault).
        check(!prefs.keysLost) { "The stored vault must be reset first" }
        synchronized(wrapLock) {
            require(!isVaultInitialized()) { "Vault already initialized" }
            // Anything left in Keystore belongs to a wiped vault: drop it so this vault starts
            // with fresh keys.
            deleteAllVaultKeys()
            // The same for files: an erase that was cut off after the settings were cleared
            // leaves files no key opens any more, and they must not be listed in the new vault.
            deleteVaultFiles()
            val fileKey = ByteArray(CHACHA_KEY_SIZE).also { random.nextBytes(it) }
            try {
                check(writeV3Wrap(normalized, fileKey, previousAlias = null)) { "Could not save vault key" }
                installSessionKey(fileKey)
                writeDecoyState(null)
            } catch (e: Throwable) {
                // Nothing may stay of a vault that was only half made: it would pass for a finished one.
                fileKey.fill(0)
                runCatching { wipeEverything() }.exceptionOrNull()?.let(e::addSuppressed)
                throw e
            }
        }
    }

    enum class UnlockOutcome {
        REAL, DECOY, WRONG, LOCKED_OUT, WIPED,
        /** The secret could not be checked (Keystore error, missing key, no memory). Not counted. */
        UNAVAILABLE,
    }

    data class UnlockResult(
        val outcome: UnlockOutcome,
        val lockoutMs: Long,
        val failedAttempts: Int,
        /** Wrong attempts left before the vault is wiped; -1 when wipe is off. */
        val attemptsBeforeWipe: Int,
    )

    /**
     * The whole unlock decision in one place, for every unlock UI:
     * lockout check -> count the attempt (committed before the KDF, so killing the app mid-attempt
     * cannot save a guess) -> real unwrap -> decoy check (always run, so real, decoy and wrong take
     * the same time) -> clear / undo / confirm the count -> wipe at the configured threshold.
     * A DECOY result leaves the vault locked.
     *
     * UNAVAILABLE means the secret could not be checked at all (Keystore error, missing key, out
     * of memory): such an attempt is not counted, starts no lockout and never erases.
     */
    fun attemptUnlock(secret: String): UnlockResult {
        if (prefs.isLockedOut()) return result(UnlockOutcome.LOCKED_OUT)
        if (!isVaultInitialized()) {
            runDummyKdf()
            val decoy = matchesDecoySecret(secret)
            return result(if (decoy) UnlockOutcome.DECOY else UnlockOutcome.WRONG)
        }
        val attempts = prefs.beginUnlockAttempt()
        val real = try {
            unlockInternal(secret)
        } catch (_: VaultUnavailableException) {
            // The phone failed, not the secret: nothing was learned about it, so the attempt is
            // not counted, starts no lockout and can never erase the vault.
            prefs.cancelUnlockAttempt()
            val decoyOnly = matchesDecoySecret(secret)
            if (decoyOnly) lockVault()
            return result(if (decoyOnly) UnlockOutcome.DECOY else UnlockOutcome.UNAVAILABLE)
        }
        val decoy = matchesDecoySecret(secret)
        if (real) {
            prefs.clearFailedAttempts()
            return result(UnlockOutcome.REAL)
        }
        if (decoy) {
            prefs.cancelUnlockAttempt()
            lockVault()
            return result(UnlockOutcome.DECOY)
        }
        val wipeAt = prefs.getWipeAfterFailedAttempts()
        if (wipeAt > 0 && attempts >= wipeAt) {
            wipeEverything()
            return result(UnlockOutcome.WIPED, 0)
        }
        return result(UnlockOutcome.WRONG, prefs.failUnlockAttempt(attempts))
    }

    private fun result(outcome: UnlockOutcome, lockout: Long = prefs.getRemainingLockoutTime()): UnlockResult {
        val failed = prefs.getFailedAttempts()
        val wipeAt = prefs.getWipeAfterFailedAttempts()
        return UnlockResult(
            outcome = outcome,
            lockoutMs = lockout,
            failedAttempts = failed,
            attemptsBeforeWipe = if (wipeAt > 0) (wipeAt - failed).coerceAtLeast(0) else -1,
        )
    }

    private fun unlockInternal(secret: String): Boolean {
        if (!isVaultInitialized()) return false
        val version = prefs.getWrapFormatVersion()
        val wrappedBefore = prefs.getWrappedKeyV2()
        val fileKey = unwrapFileKey(secret) ?: return false
        if (version == WRAP_FORMAT_PEPPERED) {
            // Re-wrap the same file key to format 3. If anything fails the vault stays format 2
            // and the next unlock retries; this unlock still succeeds.
            synchronized(wrapLock) {
                val stillV2 = prefs.getWrapFormatVersion() == WRAP_FORMAT_PEPPERED &&
                    prefs.getWrappedKeyV2() == wrappedBefore
                val normalized = VaultKdf.normalize(secret)
                if (stillV2 && VaultKdf.isValidSecret(normalized)) {
                    // Best effort: if the re-wrap fails the vault stays on format 2, still
                    // opens, and the next unlock tries again.
                    try {
                        writeV3Wrap(normalized, fileKey, previousAlias = PEPPER_KEY_ALIAS_V2)
                    } catch (_: Exception) {
                    }
                }
            }
        } else {
            synchronized(wrapLock) { deleteStalePepperKeys() }
        }
        installSessionKey(fileKey)
        onUnlocked()
        return true
    }

    /**
     * The file key if [secret] opens the current wrap (format 2 or 3), null if it is the wrong
     * secret. Only a failed AES-GCM tag means "wrong": the derivation ran to the end and the key
     * it gave does not open the wrap. Everything else (the Keystore failing, a missing pepper
     * key, no memory for Argon2id, unreadable wrap data) says nothing about the secret and is
     * thrown as [VaultUnavailableException], so that it is never counted as a wrong try.
     */
    private fun unwrapFileKey(secret: String): ByteArray? = try {
        when (prefs.getWrapFormatVersion()) {
            WRAP_FORMAT_ARGON2 -> unwrapV3(secret)
            WRAP_FORMAT_PEPPERED -> unwrapV2(secret)
            else -> null
        }
    } catch (_: BadPaddingException) {
        // AEADBadTagException is one: the tag did not verify.
        null
    } catch (e: Exception) {
        throw VaultUnavailableException(e)
    }

    private fun unwrapV3(secret: String): ByteArray {
        val salt = b64d(prefs.getPinSalt() ?: throw IllegalStateException("No salt"))
        val wrapped = b64d(prefs.getWrappedKeyV2() ?: throw IllegalStateException("No wrap"))
        val paramsRaw = prefs.getKdfParamsV3() ?: throw IllegalStateException("No KDF parameters")
        val params = KdfParams.decode(paramsRaw) ?: throw IllegalStateException("Bad KDF parameters")
        val alias = prefs.getPepperAliasV3() ?: throw IllegalStateException("No pepper alias")
        val secretBytes = VaultKdf.normalize(secret).toByteArray(Charsets.UTF_8)
        var wrapKey: ByteArray? = null
        try {
            wrapKey = VaultKdf.deriveWrapKey(keys, secretBytes, salt, params, alias)
            return aesGcmDecrypt(wrapped, wrapKey, wrapAadV3(paramsRaw))
        } finally {
            secretBytes.fill(0)
            wrapKey?.fill(0)
        }
    }

    private fun unwrapV2(pin: String): ByteArray {
        val salt = b64d(prefs.getPinSalt() ?: throw IllegalStateException("No salt"))
        val wrapped = b64d(prefs.getWrappedKeyV2() ?: throw IllegalStateException("No wrap"))
        val pinKey = derivePinKeyPeppered(pin, salt)
        return aesGcmDecrypt(wrapped, pinKey.encoded, null)
    }

    /**
     * True if [secret] opens the current wrap and yields the key now in memory. Vault must be
     * unlocked. Not an unlock attempt: nothing is counted and the session is untouched.
     */
    fun isCurrentSecret(secret: String): Boolean {
        if (!isVaultUnlocked()) return false
        val candidate = try {
            unwrapFileKey(secret)
        } catch (_: VaultUnavailableException) {
            null
        } ?: return false
        try {
            val current = sessionLock.read { sessionChaChaBytes?.copyOf() } ?: return false
            try {
                return MessageDigest.isEqual(candidate, current)
            } finally {
                current.fill(0)
            }
        } finally {
            candidate.fill(0)
        }
    }

    /**
     * Re-wrap the in-memory file key under [newPin] (any accepted secret), with a fresh salt,
     * fresh calibration and a fresh pepper key; the old pepper key is deleted, so an old wrap
     * recovered from flash can no longer be attacked. Vault must be unlocked.
     */
    fun rewrapWithNewPin(newPin: String): Boolean {
        val normalized = VaultKdf.normalize(newPin)
        require(VaultKdf.isValidSecret(normalized)) { "Secret must be 6-128 characters" }
        synchronized(wrapLock) {
            val keyCopy = sessionLock.read { sessionChaChaBytes?.copyOf() } ?: return false
            try {
                val previous = when (prefs.getWrapFormatVersion()) {
                    WRAP_FORMAT_ARGON2 -> prefs.getPepperAliasV3()
                    else -> PEPPER_KEY_ALIAS_V2
                }
                if (!writeV3Wrap(normalized, keyCopy, previousAlias = previous)) return false
            } finally {
                keyCopy.fill(0)
            }
        }
        // A secret change also drops the biometric wrap; the user re-enrols.
        if (biometricStore.isEnrolled(prefs)) {
            biometricStore.disable(prefs)
        }
        return true
    }

    /**
     * Writes a format 3 wrap of [fileKey] under [normalizedSecret] in one commit(). Generates a
     * new pepper key first and deletes [previousAlias] only after the commit reached disk.
     * Caller holds [wrapLock]. Does not take ownership of [fileKey].
     */
    private fun writeV3Wrap(normalizedSecret: String, fileKey: ByteArray, previousAlias: String?): Boolean {
        val alias = PEPPER_ALIAS_PREFIX_V3 + ByteArray(6).also { random.nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        val strongBox = keys.generateHmacKey(alias)
        val secretBytes = normalizedSecret.toByteArray(Charsets.UTF_8)
        var wrapKey: ByteArray? = null
        try {
            val params = calibrate(alias)
            val paramsRaw = params.encode()
            val salt = ByteArray(SALT_SIZE).also { random.nextBytes(it) }
            wrapKey = VaultKdf.deriveWrapKey(keys, secretBytes, salt, params, alias)
            val wrapped = aesGcmEncrypt(fileKey, wrapKey, wrapAadV3(paramsRaw))
            val committed = prefs.saveVaultMaterialV3Atomic(
                saltBase64 = b64e(salt),
                wrappedBase64 = b64e(wrapped),
                kdfParams = paramsRaw,
                pepperAlias = alias,
                secretKind = if (VaultKdf.isDigitsOnly(normalizedSecret)) SECRET_KIND_DIGITS else SECRET_KIND_TEXT,
            )
            if (!committed) {
                keys.delete(alias)
                return false
            }
            prefs.setPepperStrongBox(strongBox)
            if (previousAlias != null && previousAlias != alias) keys.delete(previousAlias)
            return true
        } catch (e: Exception) {
            keys.delete(alias)
            throw e
        } finally {
            secretBytes.fill(0)
            wrapKey?.fill(0)
        }
    }

    /** Deletes pepper keys no wrap refers to (left by a kill between commit and delete). */
    private fun deleteStalePepperKeys() {
        if (prefs.getWrapFormatVersion() != WRAP_FORMAT_ARGON2) return
        val current = prefs.getPepperAliasV3() ?: return
        keys.aliasesWithPrefix(PEPPER_ALIAS_PREFIX_V3).filter { it != current }.forEach { keys.delete(it) }
        keys.delete(PEPPER_KEY_ALIAS_V2)
    }

    private fun deleteAllVaultKeys() {
        keys.aliasesWithPrefix(PEPPER_ALIAS_PREFIX_V3).forEach { keys.delete(it) }
        keys.delete(PEPPER_KEY_ALIAS_V2)
        keys.delete(DECOY_KEY_ALIAS)
        keys.delete(BiometricCryptoStore.KEY_ALIAS)
    }

    /** Clear the in-memory file key, zero its bytes, and revoke every media URI. */
    fun lockVault() {
        sessionLock.write {
            (sessionChaChaKey as? SessionKey)?.destroy()
            sessionChaChaBytes?.fill(0)
            sessionChaChaBytes = null
            sessionChaChaKey = null
        }
        onLock()
    }

    /**
     * Destroys the vault: file key in memory, every wrap and setting in secure_prefs, every
     * Keystore key (pepper, decoy, biometric), every encrypted file and every cache. Deleting the
     * Keystore keys is what makes ciphertext left on flash undecryptable (crypto-erase); deleted
     * flash blocks themselves cannot be overwritten reliably.
     */
    fun wipeEverything() {
        synchronized(wrapLock) {
            lockVault()
            prefs.wipeVaultCrypto()
            biometricStore.disable(prefs)
            deleteAllVaultKeys()
            keys.delete(DUMMY_PEPPER_ALIAS)
            deleteVaultFiles()
        }
    }

    /**
     * Runs the same derivation an unlock would, on a fixed dummy salt, and discards the result,
     * so attempts against an uninitialised vault take the same time as real ones.
     */
    fun runDummyKdf() {
        try {
            val salt = getOrCreateDummySalt()
            if (isVaultInitialized() && prefs.getWrapFormatVersion() == WRAP_FORMAT_PEPPERED) {
                derivePinKeyPeppered("000000", salt)
                return
            }
            val v3 = isVaultInitialized() && prefs.getWrapFormatVersion() == WRAP_FORMAT_ARGON2
            val params = (if (v3) prefs.getKdfParamsV3()?.let { KdfParams.decode(it) } else null) ?: KdfParams.DEFAULT
            val alias = (if (v3) prefs.getPepperAliasV3() else null)
                ?.takeIf { keys.hasKey(it) }
                ?: DUMMY_PEPPER_ALIAS.also { if (!keys.hasKey(it)) keys.generateHmacKey(it) }
            VaultKdf.deriveWrapKey(keys, "000000".toByteArray(Charsets.UTF_8), salt, params, alias).fill(0)
        } catch (_: Exception) {
            // Best-effort; even a failed KDF still consumed time.
        }
    }

    private fun getOrCreateDummySalt(): ByteArray {
        prefs.getDummyKdfSalt()?.let { return b64d(it) }
        val salt = ByteArray(SALT_SIZE).also { random.nextBytes(it) }
        prefs.saveDummyKdfSalt(b64e(salt))
        return salt
    }

    /**
     * Atomically swap the session key with a fresh one, zeroing the prior key material. Caller
     * transfers ownership of [bytes] to this method — do not read or mutate them afterwards.
     */
    private fun installSessionKey(bytes: ByteArray) {
        val key = makeSessionKey(bytes)
        sessionLock.write {
            (sessionChaChaKey as? SessionKey)?.destroy()
            sessionChaChaBytes?.fill(0)
            sessionChaChaBytes = bytes
            sessionChaChaKey = key
        }
    }

    /** Runs after every successful unlock: makes sure the decoy state exists and moves a v2.x
     *  plaintext decoy into the verifier (saveDecoyState drops the plaintext in the same commit). */
    private fun onUnlocked() {
        try {
            val legacy = prefs.getLegacyPlaintextDecoy()
            if (legacy != null || prefs.getDecoyVerifier() == null || prefs.getDecoyFlag() == null) {
                writeDecoyState(legacy?.let { VaultKdf.normalize(it) }?.takeIf { it.isNotEmpty() })
            }
        } catch (_: Exception) {
            // Decoy bookkeeping must never block a real unlock.
        }
    }

    // ==================== Decoy secret ====================

    /**
     * Sets ("" clears) the decoy. Needs the vault unlocked (the "is set" flag is encrypted under
     * the file key). Returns false when locked or when a non-empty secret is shorter than 4.
     */
    fun saveDecoySecret(secret: String): Boolean {
        val normalized = VaultKdf.normalize(secret)
        if (normalized.isNotEmpty() && normalized.codePointCount(0, normalized.length) < DECOY_MIN_LENGTH) return false
        if (!isVaultUnlocked()) return false
        return runCatching { writeDecoyState(normalized.ifEmpty { null }) }.getOrDefault(false)
    }

    private fun writeDecoyState(normalizedOrNull: String?): Boolean {
        if (!keys.hasKey(DECOY_KEY_ALIAS)) keys.generateHmacKey(DECOY_KEY_ALIAS)
        val salt = ByteArray(SALT_SIZE).also { random.nextBytes(it) }
        val verifier = if (normalizedOrNull != null) {
            decoyMac(normalizedOrNull, salt)
        } else {
            ByteArray(32).also { random.nextBytes(it) }
        }
        val nonce = generateNonce()
        val flag = byteArrayOf(if (normalizedOrNull != null) 1 else 0)
        val flagBlob = nonce + encryptChunk(flag, nonce, 0, DECOY_FLAG_AAD)
        return prefs.saveDecoyState(b64e(salt), b64e(verifier), b64e(flagBlob))
    }

    private fun decoyMac(normalized: String, salt: ByteArray): ByteArray {
        val mac = keys.mac(DECOY_KEY_ALIAS) ?: throw IllegalStateException("Decoy key missing")
        mac.update(DECOY_LABEL)
        mac.update(salt)
        val bytes = normalized.toByteArray(Charsets.UTF_8)
        try {
            return mac.doFinal(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    /** Constant-time decoy check; works while locked. False when no decoy is set. */
    fun matchesDecoySecret(secret: String): Boolean {
        val normalized = VaultKdf.normalize(secret)
        if (normalized.isEmpty()) return false
        return try {
            // A decoy set by v2.x stays in plaintext until the first real unlock converts it; until
            // then it is the one that counts.
            val legacy = prefs.getLegacyPlaintextDecoy()
            if (!legacy.isNullOrEmpty()) {
                return MessageDigest.isEqual(legacy.toByteArray(Charsets.UTF_8), normalized.toByteArray(Charsets.UTF_8))
            }
            val salt = prefs.getDecoySalt()?.let { b64d(it) } ?: return false
            val verifier = prefs.getDecoyVerifier()?.let { b64d(it) } ?: return false
            MessageDigest.isEqual(decoyMac(normalized, salt), verifier)
        } catch (_: Exception) {
            false
        }
    }

    /** Whether a decoy is set. Readable only while the real vault is unlocked. */
    fun hasDecoySecret(): Boolean {
        if (!isVaultUnlocked()) return false
        if (!prefs.getLegacyPlaintextDecoy().isNullOrEmpty()) return true
        val blob = prefs.getDecoyFlag()?.let { b64d(it) } ?: return false
        return try {
            val nonce = blob.copyOfRange(0, NONCE_SIZE)
            decryptChunk(blob.copyOfRange(NONCE_SIZE, blob.size), nonce, 0, DECOY_FLAG_AAD)[0] == 1.toByte()
        } catch (_: Exception) {
            false
        }
    }

    // ==================== Biometric-bound unlock ====================

    fun isBiometricUnlockEnrolled(): Boolean = biometricStore.isEnrolled(prefs)

    fun disableBiometricUnlock() {
        biometricStore.disable(prefs)
    }

    /**
     * Returns a Cipher initialised for biometric-bound *enrollment* (encrypt mode).
     * Caller (VaultBiometricHelper) must pass it into a BiometricPrompt CryptoObject
     * and call [finishBiometricEnroll] with the authorised cipher on success.
     */
    fun biometricEnrollCipher(): Cipher? {
        if (sessionChaChaBytes == null) return null
        return biometricStore.enrollCipher()
    }

    /** After BiometricPrompt success, wrap the in-memory ChaCha key with the authorised cipher. */
    fun finishBiometricEnroll(authorisedCipher: Cipher): Boolean {
        val keyCopy = sessionLock.read { sessionChaChaBytes?.copyOf() } ?: return false
        try {
            return biometricStore.finishEnroll(authorisedCipher, keyCopy, prefs)
        } finally {
            keyCopy.fill(0)
        }
    }

    /** Returns a Cipher initialised for biometric-bound decrypt; pass to BiometricPrompt. */
    fun biometricDecryptCipher(): Cipher? = biometricStore.decryptCipher(prefs)

    /**
     * After BiometricPrompt success, finishes unwrapping using the now-authorised cipher
     * and caches the chacha key in memory.
     */
    fun finishBiometricUnlock(authorisedCipher: Cipher): Boolean {
        val keyBytes = biometricStore.unwrap(authorisedCipher, prefs) ?: return false
        installSessionKey(keyBytes)
        onUnlocked()
        return true
    }

    /** Facts for a Settings "security" panel; contains no secret material. */
    fun securityStatus(): SecurityStatus {
        val version = getWrapFormatVersion()
        val params = if (version == WRAP_FORMAT_ARGON2) prefs.getKdfParamsV3()?.let { KdfParams.decode(it) } else null
        return SecurityStatus(
            wrapFormat = version,
            argon2MemoryKiB = params?.memoryKiB ?: 0,
            argon2Passes = params?.iterations ?: 0,
            pepperRounds = params?.pepperRounds ?: 0,
            pepperStrongBox = version == WRAP_FORMAT_ARGON2 && prefs.isPepperStrongBox(),
            biometricStrongBox = biometricStore.isEnrolled(prefs) && biometricStore.isStrongBoxBacked(),
            keysNeedUnlockedDevice = keys.unlockedDeviceRequiredSupported,
            secretKind = SecretKind.NONE,
        )
    }

    // ==================== Chunk crypto ====================

    private fun deriveChunkNonce(masterNonce: ByteArray, chunkIndex: Long): ByteArray {
        require(masterNonce.size == NONCE_SIZE) { "Bad nonce" }
        val derived = masterNonce.copyOf()
        val indexBytes = ByteBuffer.allocate(8).putLong(chunkIndex).array()
        for (i in 0 until 8) {
            derived[derived.size - 8 + i] =
                (derived[derived.size - 8 + i].toInt() xor indexBytes[i].toInt()).toByte()
        }
        return derived
    }

    fun encryptChunk(plaintext: ByteArray, masterNonce: ByteArray, chunkIndex: Long): ByteArray =
        encryptChunk(plaintext, masterNonce, chunkIndex, null)

    fun decryptChunk(ciphertext: ByteArray, masterNonce: ByteArray, chunkIndex: Long): ByteArray =
        decryptChunk(ciphertext, masterNonce, chunkIndex, null)

    fun encryptChunk(plaintext: ByteArray, masterNonce: ByteArray, chunkIndex: Long, aad: ByteArray?): ByteArray =
        chunkOp(Cipher.ENCRYPT_MODE, plaintext, masterNonce, chunkIndex, aad)

    /** Throws IllegalStateException when locked, AEADBadTagException on tampering. */
    fun decryptChunk(ciphertext: ByteArray, masterNonce: ByteArray, chunkIndex: Long, aad: ByteArray?): ByteArray =
        chunkOp(Cipher.DECRYPT_MODE, ciphertext, masterNonce, chunkIndex, aad)

    private fun chunkOp(mode: Int, input: ByteArray, masterNonce: ByteArray, chunkIndex: Long, aad: ByteArray?): ByteArray =
        sessionLock.read {
            val key = sessionChaChaKey ?: throw IllegalStateException("Vault is locked")
            ChunkCipher.run(mode, key, deriveChunkNonce(masterNonce, chunkIndex), input, aad)
        }

    fun generateNonce(): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        random.nextBytes(nonce)
        return nonce
    }

    // ==================== Format 2 KDF (unlock + migration only) ====================

    /** Peppered: HMAC-SHA256(pepperKey, PIN) -> 600k PBKDF2 iterations. Format 2 only. */
    private fun derivePinKeyPeppered(pin: String, salt: ByteArray): SecretKey {
        val pepperedChars = pepperPin(pin)
        return runPbkdf2(pepperedChars, salt, PBKDF2_ITERATIONS_PEPPERED)
    }

    /** Shared PBKDF2-HMAC-SHA256 -> AES-256 key. Wipes the password char[] so the
     *  PIN material does not outlive this call in the heap. */
    private fun runPbkdf2(password: CharArray, salt: ByteArray, iterations: Int): SecretKey {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val keyBytes = factory.generateSecret(spec).encoded
            return SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
            password.fill(' ')
        }
    }

    /** HMAC-SHA256(format 2 pepper key, UTF-8(pin)) -> base64 chars. The format 2 key is never
     *  created any more: without it no format 2 wrap can be opened anyway. */
    private fun pepperPin(pin: String): CharArray {
        val mac = keys.mac(PEPPER_KEY_ALIAS_V2) ?: throw IllegalStateException("Pepper key missing")
        val pinBytes = pin.toByteArray(Charsets.UTF_8)
        try {
            val hashed = mac.doFinal(pinBytes)
            try {
                return b64e(hashed).toCharArray()
            } finally {
                hashed.fill(0)
            }
        } finally {
            pinBytes.fill(0)
        }
    }

    // ==================== AES-GCM wrap helpers ====================

    private fun wrapAadV3(paramsRaw: String): ByteArray = (WRAP_AAD_V3_PREFIX + paramsRaw).toByteArray(Charsets.UTF_8)

    private fun aesGcmEncrypt(plaintext: ByteArray, keyBytes: ByteArray, aad: ByteArray?): ByteArray {
        val iv = ByteArray(GCM_IV_SIZE).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null) cipher.updateAAD(aad)
        return iv + cipher.doFinal(plaintext)
    }

    /** Throws AEADBadTagException on wrong key. */
    private fun aesGcmDecrypt(blob: ByteArray, keyBytes: ByteArray, aad: ByteArray?): ByteArray {
        require(blob.size > GCM_IV_SIZE + GCM_TAG_BITS / 8) { "Bad wrap" }
        val iv = blob.copyOfRange(0, GCM_IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null) cipher.updateAAD(aad)
        return cipher.doFinal(blob, GCM_IV_SIZE, blob.size - GCM_IV_SIZE)
    }

    // ==================== Session key object ====================

    /**
     * A ChaCha20 key whose bytes this class owns and can zero. SecretKeySpec copies its input
     * and cannot be destroyed, so a copy of the file key would outlive lockVault until GC.
     * Providers still copy the key per Cipher.init (getEncoded); those copies are short-lived
     * garbage we cannot zero — see ENCRYPTION.md, residual risks.
     */
    private class SessionKey(private val bytes: ByteArray) : SecretKey {
        @Volatile private var destroyed = false
        override fun getAlgorithm(): String = "ChaCha20"
        override fun getFormat(): String = "RAW"
        override fun getEncoded(): ByteArray {
            check(!destroyed) { "Vault is locked" }
            return bytes.clone()
        }
        override fun destroy() {
            destroyed = true
            bytes.fill(0)
        }
        override fun isDestroyed(): Boolean = destroyed
    }

    /** Uses [SessionKey] unless the crypto provider refuses a non-SecretKeySpec key. */
    private fun makeSessionKey(bytes: ByteArray): SecretKey {
        val own = SessionKey(bytes)
        return if (ChunkCipher.accepts(own, NONCE_SIZE)) own else SecretKeySpec(bytes, "ChaCha20")
    }

    companion object {
        @Volatile private var instance: CryptoManager? = null

        /** Process-wide singleton: the in-memory unlock state is shared by everything. */
        fun getInstance(context: Context): CryptoManager {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: run {
                    val app = context.applicationContext
                    // The normal heap limit, not the larger one the manifest asks for: that one is
                    // there to open what 2.2.0 wrote, and a new wrap should not depend on it.
                    val normalHeapBytes =
                        app.getSystemService(ActivityManager::class.java).memoryClass * 1024L * 1024L
                    CryptoManager(
                        prefs = PreferencesManager.open(app),
                        keys = KeystoreKeys,
                        calibrate = { alias -> VaultKdf.calibrate(KeystoreKeys, alias, normalHeapBytes) },
                        deleteVaultFiles = { MediaRepository.deleteAllVaultFiles(app) },
                        onLock = { VaultMediaRegistry.revokeAll() },
                    ).also { instance = it }
                }
            }
        }

        // Standard base64 with padding and no line breaks: byte-for-byte what v2.x stored with
        // android.util.Base64.NO_WRAP.
        private fun b64e(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        private fun b64d(text: String): ByteArray = Base64.getDecoder().decode(text)

        const val DECOY_MIN_LENGTH = 4

        const val NONCE_SIZE = 12
        const val CHUNK_SIZE = 256 * 1024
        const val AUTH_TAG_SIZE = 16
        const val ENCRYPTED_CHUNK_SIZE = CHUNK_SIZE + AUTH_TAG_SIZE

        private const val SALT_SIZE = 16
        private const val GCM_IV_SIZE = 12
        private const val GCM_TAG_BITS = 128
        private const val CHACHA_KEY_SIZE = 32
        // Format 2 PBKDF2 iterations. Kept only to open format 2 wraps.
        const val PBKDF2_ITERATIONS_PEPPERED = 600_000

        // Wrap format versions persisted in EncryptedSharedPreferences ("wrap_format_version").
        // 1 = pre-pepper (reset required), 2 = pepper + PBKDF2 (migrates on unlock),
        // 3 = pepper chain + Argon2id (current).
        const val WRAP_FORMAT_LEGACY = 1
        const val WRAP_FORMAT_PEPPERED = 2
        const val WRAP_FORMAT_ARGON2 = 3

        const val SECRET_KIND_DIGITS = "digits"
        const val SECRET_KIND_TEXT = "text"

        // Keystore aliases. Format 2 used one fixed pepper alias; format 3 uses a fresh alias per
        // wrap (prefix + random) so the previous key can be deleted after each re-wrap.
        const val PEPPER_KEY_ALIAS_V2 = "HidaVaultPepperKey"
        const val PEPPER_ALIAS_PREFIX_V3 = "HidaVaultPepper3-"
        private const val DUMMY_PEPPER_ALIAS = "HidaVaultPepperDummy"
        private const val DECOY_KEY_ALIAS = "HidaVaultDecoyKey"

        private const val WRAP_AAD_V3_PREFIX = "Hida-wrap-v3;"
        private val DECOY_LABEL = "Hida-decoy-v1".toByteArray(Charsets.US_ASCII) + 0.toByte()
        private val DECOY_FLAG_AAD = "Hida-decoy-flag-v1".toByteArray(Charsets.US_ASCII)
    }
}
