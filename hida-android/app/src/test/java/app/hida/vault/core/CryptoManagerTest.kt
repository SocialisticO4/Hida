package app.hida.vault.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class CryptoManagerTest {

    private val rnd = SecureRandom()
    private fun bytes(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)

    /**
     * Writes a vault exactly as v2.x did (wrap format 2), from the format description and not
     * through production code: HMAC-SHA256(pepper, PIN) -> base64 chars -> PBKDF2-HMAC-SHA256
     * 600k -> AES-256-GCM(iv || ct), no associated data.
     */
    private fun writeFormat2Vault(f: Fixture, pin: String, fileKey: ByteArray, legacyDecoy: String? = null) {
        f.keys.store[CryptoManager.PEPPER_KEY_ALIAS_V2] = bytes(32)
        val salt = bytes(16)
        val peppered = f.keys.mac(CryptoManager.PEPPER_KEY_ALIAS_V2)!!.doFinal(pin.toByteArray())
        val pinKey = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(b64(peppered).toCharArray(), salt, 600_000, 256)).encoded
        val iv = bytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(pinKey, "AES"), GCMParameterSpec(128, iv))
        f.store.map["pin_salt_v2"] = b64(salt)
        f.store.map["wrapped_chacha_key_v2"] = b64(iv + cipher.doFinal(fileKey))
        f.store.map["wrap_format_version"] = 2
        f.store.map["PIN_LENGTH"] = pin.length
        if (legacyDecoy != null) f.store.map["APP_FAKE_PIN"] = legacyDecoy
    }

    /** A chunk sealed with [fileKey] outside the vault; only the same key opens it. */
    private fun sealWith(fileKey: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray {
        val c = Cipher.getInstance("ChaCha20-Poly1305")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(fileKey, "ChaCha20"), IvParameterSpec(nonce))
        return c.doFinal(plaintext)
    }

    private fun v3Aliases(f: Fixture) = f.keys.aliasesWithPrefix(CryptoManager.PEPPER_ALIAS_PREFIX_V3)

    @Test
    fun setup_writes_format3_and_unlocks_across_restarts() {
        val f = Fixture()
        val c = f.crypto()
        assertFalse(c.isVaultInitialized())
        c.setupVault("482915")
        assertTrue(c.isVaultInitialized() && c.isVaultUnlocked())
        assertEquals(3, f.store.map["wrap_format_version"])
        assertEquals("argon2id-v13;m=65536;t=1;p=1;hmac-sha256;r=3", f.store.map["kdf_params_v3"])
        assertEquals("digits", c.getSecretKind())
        assertEquals(1, v3Aliases(f).size)
        assertFalse(c.isVaultLegacyFormat())

        val nonce = c.generateNonce()
        val sealed = c.encryptChunk("hello".toByteArray(), nonce, 5)
        c.lockVault()
        assertFalse(c.isVaultUnlocked())
        assertEquals(1, f.locks)
        try { c.encryptChunk(ByteArray(1), nonce, 0); fail("must be locked") } catch (_: IllegalStateException) {}

        val restarted = f.crypto()
        assertEquals(CryptoManager.UnlockOutcome.WRONG, restarted.attemptUnlock("482916").outcome)
        assertFalse(restarted.isVaultUnlocked())
        assertEquals(CryptoManager.UnlockOutcome.REAL, restarted.attemptUnlock("482915").outcome)
        assertArrayEquals("hello".toByteArray(), restarted.decryptChunk(sealed, nonce, 5))
        assertEquals(0, f.prefs.getFailedAttempts())
        // Setting up twice must not replace an existing vault.
        try { restarted.setupVault("111111"); fail("second setup") } catch (_: IllegalArgumentException) {}
    }

    /** The decoy's key is made last, when the wrap is already saved. */
    @Test
    fun a_setup_that_fails_halfway_leaves_no_vault_and_can_be_tried_again() {
        val f = Fixture()
        val c = f.crypto()
        f.keys.refuse = "HidaVaultDecoyKey"
        try { c.setupVault("482915"); fail("setup must fail") } catch (_: java.security.ProviderException) {}
        assertFalse(c.isVaultUnlocked())
        assertFalse(c.isVaultInitialized())
        assertFalse(f.crypto().isVaultInitialized())
        assertTrue("keys left: ${f.keys.store.keys}", f.keys.store.isEmpty())
        assertFalse(f.store.map.keys.any { it in setOf("pin_salt_v2", "wrapped_chacha_key_v2", "wrap_format_version") })

        f.keys.refuse = null
        c.setupVault("482915")
        assertEquals(CryptoManager.UnlockOutcome.REAL, f.crypto().attemptUnlock("482915").outcome)
    }

    @Test
    fun setup_rejects_short_and_overlong_secrets() {
        val c = Fixture().crypto()
        for (bad in listOf("", "12345", "x".repeat(129))) {
            try { c.setupVault(bad); fail("accepted '$bad'") } catch (_: IllegalArgumentException) {}
        }
        assertFalse(c.isVaultInitialized())
    }

    @Test
    fun format2_vault_unlocks_and_is_rewrapped_to_format3_with_the_same_file_key() {
        val f = Fixture()
        val fileKey = bytes(32)
        writeFormat2Vault(f, "135790", fileKey, legacyDecoy = "2468")
        val nonce = bytes(12)
        val sealed = sealWith(fileKey, nonce, "old media".toByteArray())
        val oldWrap = f.store.map["wrapped_chacha_key_v2"]

        val c = f.crypto()
        assertTrue(c.isVaultInitialized())
        assertFalse("format 2 is not 'legacy'", c.isVaultLegacyFormat())
        assertEquals("digits", c.getSecretKind())
        // Before the first unlock the v2.x plaintext decoy still works.
        assertTrue(c.matchesDecoySecret("2468"))
        assertEquals(CryptoManager.UnlockOutcome.DECOY, c.attemptUnlock("2468").outcome)
        assertEquals(2, f.store.map["wrap_format_version"])

        assertEquals(CryptoManager.UnlockOutcome.WRONG, c.attemptUnlock("135791").outcome)
        assertEquals(2, f.store.map["wrap_format_version"])
        assertTrue(f.keys.hasKey(CryptoManager.PEPPER_KEY_ALIAS_V2))

        assertEquals(CryptoManager.UnlockOutcome.REAL, c.attemptUnlock("135790").outcome)
        // Same file key: media sealed before the update still opens.
        assertArrayEquals("old media".toByteArray(), c.decryptChunk(sealed, nonce, 0))
        // Re-wrapped in place.
        assertEquals(3, f.store.map["wrap_format_version"])
        assertNotEquals(oldWrap, f.store.map["wrapped_chacha_key_v2"])
        assertEquals("digits", f.store.map["secret_kind"])
        assertEquals(1, f.calibrations)
        // The format 2 pepper key is gone; exactly one format 3 pepper key exists and is the stored one.
        assertFalse(f.keys.hasKey(CryptoManager.PEPPER_KEY_ALIAS_V2))
        assertEquals(listOf(f.store.map["pepper_alias_v3"]), v3Aliases(f))
        // The plaintext decoy was converted and removed.
        assertFalse(f.store.map.containsKey("APP_FAKE_PIN"))
        assertFalse(f.store.map.values.any { it == "2468" })
        assertTrue(c.hasDecoySecret())
        assertTrue(c.matchesDecoySecret("2468"))

        // A new process opens it through format 3 alone (the format 2 key no longer exists).
        c.lockVault()
        val restarted = f.crypto()
        assertEquals(CryptoManager.UnlockOutcome.REAL, restarted.attemptUnlock("135790").outcome)
        assertArrayEquals("old media".toByteArray(), restarted.decryptChunk(sealed, nonce, 0))
        assertEquals("no second migration", 1, f.calibrations)
        assertEquals(CryptoManager.UnlockOutcome.DECOY, f.crypto().attemptUnlock("2468").outcome)
    }

    @Test
    fun failed_rewrap_leaves_format2_intact_and_the_next_unlock_retries() {
        val f = Fixture()
        val fileKey = bytes(32)
        writeFormat2Vault(f, "135790", fileKey)
        val nonce = bytes(12)
        val sealed = sealWith(fileKey, nonce, "x".toByteArray())
        val wrapBefore = f.store.map["wrapped_chacha_key_v2"]
        val saltBefore = f.store.map["pin_salt_v2"]

        // 1) The KDF step of the re-wrap throws.
        f.failCalibration = true
        var c = f.crypto()
        assertEquals(CryptoManager.UnlockOutcome.REAL, c.attemptUnlock("135790").outcome)
        assertArrayEquals("x".toByteArray(), c.decryptChunk(sealed, nonce, 0))
        assertEquals(2, f.store.map["wrap_format_version"])
        assertEquals(wrapBefore, f.store.map["wrapped_chacha_key_v2"])
        assertTrue(f.keys.hasKey(CryptoManager.PEPPER_KEY_ALIAS_V2))
        assertTrue("no orphan pepper key", v3Aliases(f).isEmpty())
        c.lockVault()

        // 2) The write to disk fails (attempt counter commit + wrap commit).
        f.failCalibration = false
        f.store.failCommits = 2
        c = f.crypto()
        assertEquals(CryptoManager.UnlockOutcome.REAL, c.attemptUnlock("135790").outcome)
        assertEquals(2, f.store.map["wrap_format_version"])
        assertEquals(wrapBefore, f.store.map["wrapped_chacha_key_v2"])
        assertEquals(saltBefore, f.store.map["pin_salt_v2"])
        assertNull(f.store.map["kdf_params_v3"])
        assertTrue(f.keys.hasKey(CryptoManager.PEPPER_KEY_ALIAS_V2))
        assertTrue(v3Aliases(f).isEmpty())
        c.lockVault()

        // 3) Nothing in the way: it migrates.
        c = f.crypto()
        assertEquals(CryptoManager.UnlockOutcome.REAL, c.attemptUnlock("135790").outcome)
        assertEquals(3, f.store.map["wrap_format_version"])
        assertFalse(f.keys.hasKey(CryptoManager.PEPPER_KEY_ALIAS_V2))
        assertArrayEquals("x".toByteArray(), c.decryptChunk(sealed, nonce, 0))
    }

    @Test
    fun format1_vault_is_reported_legacy_and_never_opens() {
        val f = Fixture()
        f.store.map["pin_salt_v2"] = b64(bytes(16))
        f.store.map["wrapped_chacha_key_v2"] = b64(bytes(60))
        // No wrap_format_version key: format 1.
        val c = f.crypto()
        assertTrue(c.isVaultLegacyFormat())
        assertEquals(CryptoManager.UnlockOutcome.WRONG, c.attemptUnlock("123456").outcome)
        assertFalse(c.isVaultUnlocked())
    }

    @Test
    fun changing_the_secret_rotates_the_pepper_key_and_accepts_passphrases() {
        val f = Fixture()
        val c = f.crypto()
        c.setupVault("482915")
        val nonce = c.generateNonce()
        val sealed = c.encryptChunk("keep".toByteArray(), nonce, 0)
        val aliasBefore = f.store.map["pepper_alias_v3"]

        assertTrue(c.isCurrentSecret("482915"))
        assertFalse(c.isCurrentSecret("482916"))
        assertEquals("isCurrentSecret is not an attempt", 0, f.prefs.getFailedAttempts())

        assertTrue(c.rewrapWithNewPin("caf\u00e9 au lait 42"))
        assertEquals("text", c.getSecretKind())
        assertNotEquals(aliasBefore, f.store.map["pepper_alias_v3"])
        assertEquals("old pepper key deleted", listOf(f.store.map["pepper_alias_v3"]), v3Aliases(f))
        c.lockVault()

        val restarted = f.crypto()
        assertEquals(CryptoManager.UnlockOutcome.WRONG, restarted.attemptUnlock("482915").outcome)
        // The same passphrase typed with a decomposed accent is the same secret.
        assertEquals(CryptoManager.UnlockOutcome.REAL, restarted.attemptUnlock("cafe\u0301 au lait 42").outcome)
        assertArrayEquals("keep".toByteArray(), restarted.decryptChunk(sealed, nonce, 0))

        // A failed write keeps the current secret working.
        f.store.failCommits = 1
        assertFalse(restarted.rewrapWithNewPin("another secret"))
        assertEquals(1, v3Aliases(f).size)
        restarted.lockVault()
        assertEquals(CryptoManager.UnlockOutcome.REAL, f.crypto().attemptUnlock("caf\u00e9 au lait 42").outcome)
    }

    @Test
    fun lowered_kdf_parameters_in_storage_do_not_unlock_or_weaken() {
        val f = Fixture()
        f.crypto().apply { setupVault("482915"); lockVault() }
        val good = f.store.map["kdf_params_v3"]
        f.store.map["kdf_params_v3"] = "argon2id-v13;m=8;t=1;p=1;hmac-sha256;r=1"
        // Below the floor: refused before any derivation. That says nothing about the secret, so
        // it is not a wrong try, and it must not open the vault either.
        assertEquals(CryptoManager.UnlockOutcome.UNAVAILABLE, f.crypto().attemptUnlock("482915").outcome)
        assertFalse(f.crypto().isVaultUnlocked())
        assertEquals(0, f.prefs.getFailedAttempts())
        // In range but different from what the wrap was sealed with: the AAD no longer matches.
        f.store.map["kdf_params_v3"] = "argon2id-v13;m=65536;t=1;p=1;hmac-sha256;r=3 ".trim().replace("r=3", "r=2")
        assertEquals(CryptoManager.UnlockOutcome.WRONG, f.crypto().attemptUnlock("482915").outcome)
        f.store.map["kdf_params_v3"] = good
        f.now += 60_000
        assertEquals(CryptoManager.UnlockOutcome.REAL, f.crypto().attemptUnlock("482915").outcome)
    }

    @Test
    fun wrong_attempts_lock_out_on_the_monotonic_clock_and_survive_reboot() {
        val f = Fixture()
        f.crypto().apply { setupVault("482915"); lockVault() }
        val c = f.crypto()

        assertEquals(0L, c.attemptUnlock("000001").lockoutMs)
        assertEquals(0L, c.attemptUnlock("000002").lockoutMs)
        val third = c.attemptUnlock("000003")
        assertEquals(CryptoManager.UnlockOutcome.WRONG, third.outcome)
        assertEquals(5_000L, third.lockoutMs)
        assertEquals(3, third.failedAttempts)

        // Locked out: even the right secret is not tried, and nothing is counted.
        val blocked = c.attemptUnlock("482915")
        assertEquals(CryptoManager.UnlockOutcome.LOCKED_OUT, blocked.outcome)
        assertEquals(5_000L, blocked.lockoutMs)
        assertEquals(3, f.prefs.getFailedAttempts())

        f.now += 4_000
        assertEquals(1_000L, f.prefs.getRemainingLockoutTime())

        // Reboot: the monotonic clock restarts near zero and the boot count changes. The whole
        // window starts again; it is never skipped.
        f.boot += 1
        f.now = 30_000
        assertEquals(5_000L, f.prefs.getRemainingLockoutTime())
        f.now += 4_999
        assertTrue(f.prefs.isLockedOut())
        f.now += 2
        assertFalse(f.prefs.isLockedOut())

        // Doubling, capped at five minutes.
        assertEquals(10_000L, c.attemptUnlock("000004").lockoutMs)
        f.now += 10_001
        assertEquals(20_000L, c.attemptUnlock("000005").lockoutMs)
        assertEquals(300_000L, PreferencesManager.lockoutForAttempts(9))
        assertEquals(300_000L, PreferencesManager.lockoutForAttempts(500))

        // The clock running backwards without a boot-count change is also treated as a reboot.
        f.now = 10
        assertEquals(20_000L, f.prefs.getRemainingLockoutTime())
        f.now += 20_001

        assertEquals(CryptoManager.UnlockOutcome.REAL, c.attemptUnlock("482915").outcome)
        assertEquals(0, f.prefs.getFailedAttempts())
        assertEquals(0L, f.prefs.getRemainingLockoutTime())
    }

    @Test
    fun an_attempt_is_counted_before_the_key_derivation() {
        val f = Fixture()
        f.crypto().apply { setupVault("482915"); lockVault() }
        // What attemptUnlock does first; the process then dies before the result is known.
        f.prefs.beginUnlockAttempt()
        assertEquals("a killed attempt still counts", 1, f.crypto().let { f.prefs.getFailedAttempts() })
    }

    @Test
    fun legacy_wall_clock_lockout_is_restarted_not_trusted() {
        val f = Fixture()
        f.store.map["failed_attempts"] = 4
        f.store.map["LOCKOUT_END_TIME"] = System.currentTimeMillis() + 3_600_000
        assertEquals(10_000L, f.prefs.getRemainingLockoutTime())
        assertFalse(f.store.map.containsKey("LOCKOUT_END_TIME"))
        f.now += 10_001
        assertFalse(f.prefs.isLockedOut())
    }

    @Test
    fun decoy_is_stored_as_a_verifier_and_never_counts_or_unlocks() {
        val f = Fixture()
        val c = f.crypto()
        c.setupVault("482915")
        assertFalse(c.hasDecoySecret())
        assertNull(f.store.map["APP_FAKE_PIN"])
        val verifierWhenUnset = f.store.map["decoy_verifier_v1"]
        assertTrue("a verifier exists even with no decoy", verifierWhenUnset is String)

        assertFalse("too short", c.saveDecoySecret("123"))
        assertTrue(c.saveDecoySecret("7531"))
        assertTrue(c.hasDecoySecret())
        assertFalse("decoy not stored readable", f.store.map.values.any { it == "7531" })
        c.lockVault()

        val locked = f.crypto()
        assertFalse("flag unreadable while locked", locked.hasDecoySecret())
        assertTrue(locked.matchesDecoySecret("7531"))
        assertFalse(locked.matchesDecoySecret("7532"))
        assertFalse("cannot change the decoy while locked", locked.saveDecoySecret("9999"))

        locked.attemptUnlock("000001")
        val r = locked.attemptUnlock("7531")
        assertEquals(CryptoManager.UnlockOutcome.DECOY, r.outcome)
        assertFalse(locked.isVaultUnlocked())
        assertEquals("decoy neither counts nor clears", 1, f.prefs.getFailedAttempts())

        assertEquals(CryptoManager.UnlockOutcome.REAL, locked.attemptUnlock("482915").outcome)
        assertTrue(locked.saveDecoySecret(""))
        assertFalse(locked.hasDecoySecret())
        assertFalse(locked.matchesDecoySecret("7531"))
        assertTrue(f.store.map["decoy_verifier_v1"] is String)
    }

    @Test
    fun erase_after_failures_wipes_keys_settings_and_files() {
        val f = Fixture()
        val c = f.crypto()
        c.setupVault("482915")
        assertTrue(c.saveDecoySecret("7531"))
        assertEquals(3, f.prefs.setWipeAfterFailedAttempts(1))
        assertEquals(0, f.prefs.setWipeAfterFailedAttempts(0))
        assertEquals(3, f.prefs.setWipeAfterFailedAttempts(3))
        c.lockVault()

        val locked = f.crypto()
        val first = locked.attemptUnlock("000001")
        assertEquals(CryptoManager.UnlockOutcome.WRONG, first.outcome)
        assertEquals(2, first.attemptsBeforeWipe)
        assertEquals(CryptoManager.UnlockOutcome.DECOY, locked.attemptUnlock("7531").outcome)
        assertEquals(CryptoManager.UnlockOutcome.WRONG, locked.attemptUnlock("000002").outcome)
        // Setup itself clears leftover files of an earlier, cut-off erase: one call so far.
        assertEquals(1, f.filesDeleted)
        assertEquals(CryptoManager.UnlockOutcome.WIPED, locked.attemptUnlock("000003").outcome)

        assertFalse(locked.isVaultInitialized())
        assertEquals(2, f.filesDeleted)
        assertTrue("every key deleted", f.keys.store.isEmpty())
        for (k in listOf("pin_salt_v2", "wrapped_chacha_key_v2", "kdf_params_v3", "pepper_alias_v3",
            "decoy_verifier_v1", "decoy_flag_v1", "failed_attempts", "wipe_after_failed_attempts")) {
            assertFalse("$k left behind", f.store.map.containsKey(k))
        }
        // Afterwards the real secret is just another wrong entry, with no lockout state left.
        assertEquals(CryptoManager.UnlockOutcome.WRONG, f.crypto().attemptUnlock("482915").outcome)
        assertFalse(f.prefs.isLockedOut())
    }

    @Test
    fun session_timeout_uses_the_monotonic_clock() {
        val f = Fixture()
        f.prefs.setSessionTimeout(60_000)
        assertFalse(f.prefs.isSessionExpired())
        f.prefs.markAppPaused()
        f.now += 59_000
        assertFalse(f.prefs.isSessionExpired())
        f.now += 2_000
        assertTrue(f.prefs.isSessionExpired())
        f.prefs.clearSession()
        assertFalse(f.prefs.isSessionExpired())
        // Paused in an earlier boot: expired.
        f.prefs.markAppPaused()
        f.boot += 1
        f.now = 1_000
        assertTrue(f.prefs.isSessionExpired())
        // A pause time written by v2.x (wall clock, no boot count): expired.
        f.prefs.clearSession()
        f.store.map["WAS_APP_PAUSED"] = true
        f.store.map["LAST_ACTIVITY_TIME"] = System.currentTimeMillis()
        f.store.map.remove("last_activity_boot_count")
        assertTrue(f.prefs.isSessionExpired())
        // Lock-on-screen-off mode.
        f.prefs.clearSession()
        f.prefs.setSessionTimeout(PreferencesManager.SESSION_TIMEOUT_LOCK_ON_DEVICE)
        f.prefs.setVaultUnlockedRouteActive(true)
        f.prefs.markScreenOffLockPendingIfApplicable()
        assertTrue(f.prefs.isSessionExpired())
    }
}
