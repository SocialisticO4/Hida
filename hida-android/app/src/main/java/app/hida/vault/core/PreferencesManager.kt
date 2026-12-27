package app.hida.vault.core

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Everything Hida persists outside the media folder: wrapped keys, KDF parameters, throttling
 * state and settings. Backed by the `secure_prefs` EncryptedSharedPreferences file.
 *
 * Data continuity: the file name, the master-key scheme and every key string below are the ones
 * v2.0.0 wrote. Do not rename any of them; new state gets new keys.
 *
 * The constructor takes a plain [SharedPreferences] and two clocks so unit tests can run the
 * throttling and wrap bookkeeping on a JVM; production code uses [open].
 */
internal class PreferencesManager(
    sharedPreferences: SharedPreferences,
    /** Monotonic milliseconds since boot; cannot be set by the user. */
    private val elapsedRealtime: () -> Long,
    /** Number of boots of this device, or -1 if unknown. */
    private val bootCount: () -> Int,
) {

    // Replaced only by [resetAfterKeyLoss]; every other line reads it as a constant.
    @Volatile private var sharedPreferences: SharedPreferences = sharedPreferences

    /**
     * True when `secure_prefs` exists but the Keystore key that encrypts it is gone, so neither
     * the settings nor the wrapped file key can ever be read again (see [open]). Everything here
     * then works on an empty in-memory store until [resetAfterKeyLoss].
     */
    @Volatile var keysLost: Boolean = false
        private set

    // ==================== Vault crypto (secret-bound) ====================
    //
    // The secret is never stored. It derives a wrapping key which encrypts the file key; a wrong
    // secret fails the AES-GCM tag on unwrap. See CryptoManager.

    /**
     * Only in the [keysLost] state, and only after the user confirmed: removes the unreadable
     * settings file and starts a new, empty one under a new master key. [carryIconAlias] is the
     * launcher disguise in use, which lives in the system and is still known.
     */
    fun resetAfterKeyLoss(context: Context, carryIconAlias: String?) {
        check(keysLost) { "The settings are readable" }
        val app = context.applicationContext
        app.deleteSharedPreferences(PREFS_FILE)
        sharedPreferences = encryptedPrefs(app)
        keysLost = false
        if (carryIconAlias != null) saveIconAlias(carryIconAlias)
    }

    fun getPinSalt(): String? = sharedPreferences.getString(KEY_PIN_SALT, null)

    fun getWrappedKeyV2(): String? = sharedPreferences.getString(KEY_WRAPPED_KEY_V2, null)

    /**
     * Wrap-format version, see CryptoManager.WRAP_FORMAT_*. Default 1: vaults older than the
     * version key are format 1.
     */
    fun getWrapFormatVersion(): Int = sharedPreferences.getInt(KEY_WRAP_FORMAT_VERSION, 1)

    /**
     * Writes a complete format 3 wrap in one commit(): salt, wrapped key, KDF parameters, pepper
     * alias, secret kind and version. A kill or power loss between separate writes would leave a
     * salt that does not match its wrap and lose the vault. Returns false if the write did not
     * reach disk; the previous wrap is then still intact.
     */
    fun saveVaultMaterialV3Atomic(
        saltBase64: String,
        wrappedBase64: String,
        kdfParams: String,
        pepperAlias: String,
        secretKind: String,
    ): Boolean {
        return sharedPreferences.edit()
            .putString(KEY_PIN_SALT, saltBase64)
            .putString(KEY_WRAPPED_KEY_V2, wrappedBase64)
            .putString(KEY_KDF_PARAMS_V3, kdfParams)
            .putString(KEY_PEPPER_ALIAS_V3, pepperAlias)
            .putString(KEY_SECRET_KIND, secretKind)
            .putInt(KEY_WRAP_FORMAT_VERSION, 3)
            .commit()
    }

    fun getKdfParamsV3(): String? = sharedPreferences.getString(KEY_KDF_PARAMS_V3, null)

    fun getPepperAliasV3(): String? = sharedPreferences.getString(KEY_PEPPER_ALIAS_V3, null)

    /** "digits" or "text"; null before setup. Format 2 vaults predate the key and are digits. */
    fun getSecretKind(): String? = sharedPreferences.getString(KEY_SECRET_KIND, null)

    /** Per-install dummy salt for CryptoManager.runDummyKdf; created lazily on first call. */
    fun getDummyKdfSalt(): String? = sharedPreferences.getString(KEY_DUMMY_KDF_SALT, null)

    fun saveDummyKdfSalt(saltBase64: String) {
        sharedPreferences.edit().putString(KEY_DUMMY_KDF_SALT, saltBase64).apply()
    }

    fun hasPin(): Boolean = getPinSalt() != null && getWrappedKeyV2() != null

    /** True iff this install still carries v1 (Keystore-only) crypto state. */
    fun hasLegacyV1State(): Boolean =
        sharedPreferences.contains(KEY_LEGACY_PIN) ||
            sharedPreferences.contains(KEY_LEGACY_WRAPPED_KEY)

    /** One-time wipe of v1 state on upgrade. */
    fun clearLegacyV1State() {
        sharedPreferences.edit()
            .remove(KEY_LEGACY_PIN)
            .remove(KEY_LEGACY_WRAPPED_KEY)
            .apply()
    }

    /**
     * Removes everything secret-, key-, biometric-, decoy- and throttle-related so the user can
     * re-onboard from scratch. commit(): a wipe that only reached memory would come back after a
     * kill. The Keystore keys and the files are deleted by CryptoManager.wipeEverything.
     */
    fun wipeVaultCrypto() {
        sharedPreferences.edit()
            .remove(KEY_PIN_SALT)
            .remove(KEY_WRAPPED_KEY_V2)
            .remove(KEY_WRAP_FORMAT_VERSION)
            .remove(KEY_KDF_PARAMS_V3)
            .remove(KEY_PEPPER_ALIAS_V3)
            .remove(KEY_SECRET_KIND)
            .remove(KEY_PEPPER_STRONGBOX)
            .remove(KEY_BIOMETRIC_WRAPPED_KEY)
            .remove(KEY_BIOMETRIC_WRAPPED_IV)
            .remove(KEY_BIOMETRIC_ENABLED)
            .remove(KEY_DUMMY_KDF_SALT)
            .remove(KEY_LEGACY_PIN)
            .remove(KEY_LEGACY_WRAPPED_KEY)
            .remove(KEY_PIN_LENGTH)
            .remove(KEY_FAKE_PIN)
            .remove(KEY_DECOY_SALT)
            .remove(KEY_DECOY_VERIFIER)
            .remove(KEY_DECOY_FLAG)
            .remove(KEY_FAILED_ATTEMPTS)
            .remove(KEY_LOCKOUT_END_TIME)
            .remove(KEY_LOCKOUT_ANCHOR_ELAPSED)
            .remove(KEY_LOCKOUT_DURATION)
            .remove(KEY_LOCKOUT_BOOT_COUNT)
            .remove(KEY_WIPE_AFTER_ATTEMPTS)
            // The next vault starts out protected.
            .remove(KEY_BLOCK_SCREEN_CAPTURE)
            .commit()
    }

    // ==================== Decoy secret ====================
    //
    // The decoy routes to an empty gallery. It is not a second vault. What must hold is that
    // reading secure_prefs neither reveals the decoy nor whether one is set:
    //  - KEY_DECOY_VERIFIER = HMAC-SHA256(decoy Keystore key, label || salt || secret), always
    //    present once a vault exists (random bytes when no decoy is set);
    //  - KEY_DECOY_FLAG = whether a decoy is set, encrypted under the vault file key.
    // KEY_FAKE_PIN is where v2.x kept the decoy in plaintext. It is read once, converted on the
    // first unlock, and removed.

    fun getLegacyPlaintextDecoy(): String? = sharedPreferences.getString(KEY_FAKE_PIN, null)

    fun getDecoySalt(): String? = sharedPreferences.getString(KEY_DECOY_SALT, null)
    fun getDecoyVerifier(): String? = sharedPreferences.getString(KEY_DECOY_VERIFIER, null)
    fun getDecoyFlag(): String? = sharedPreferences.getString(KEY_DECOY_FLAG, null)

    /** Writes the decoy state and drops the legacy plaintext copy in the same commit. */
    fun saveDecoyState(saltBase64: String, verifierBase64: String, flagBase64: String): Boolean =
        sharedPreferences.edit()
            .putString(KEY_DECOY_SALT, saltBase64)
            .putString(KEY_DECOY_VERIFIER, verifierBase64)
            .putString(KEY_DECOY_FLAG, flagBase64)
            .remove(KEY_FAKE_PIN)
            .commit()

    fun setPepperStrongBox(value: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_PEPPER_STRONGBOX, value).apply()
    }

    fun isPepperStrongBox(): Boolean = sharedPreferences.getBoolean(KEY_PEPPER_STRONGBOX, false)

    // ==================== Biometric-bound key wrap ====================

    fun getBiometricWrappedKey(): String? =
        sharedPreferences.getString(KEY_BIOMETRIC_WRAPPED_KEY, null)

    fun saveBiometricWrappedKey(wrappedBase64: String, ivBase64: String) {
        sharedPreferences.edit()
            .putString(KEY_BIOMETRIC_WRAPPED_KEY, wrappedBase64)
            .putString(KEY_BIOMETRIC_WRAPPED_IV, ivBase64)
            .commit()
    }

    fun getBiometricWrappedIv(): String? =
        sharedPreferences.getString(KEY_BIOMETRIC_WRAPPED_IV, null)

    fun clearBiometricWrappedKey() {
        sharedPreferences.edit()
            .remove(KEY_BIOMETRIC_WRAPPED_KEY)
            .remove(KEY_BIOMETRIC_WRAPPED_IV)
            .apply()
    }

    fun setBiometricEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply()
    }

    fun isBiometricEnabled(): Boolean = sharedPreferences.getBoolean(KEY_BIOMETRIC_ENABLED, false)

    // ==================== Icon alias ====================

    fun saveIconAlias(alias: String) {
        sharedPreferences.edit().putString(KEY_ICON_ALIAS, alias).apply()
    }

    fun getIconAlias(): String =
        sharedPreferences.getString(KEY_ICON_ALIAS, "HidaDefaultAlias") ?: "HidaDefaultAlias"

    // ==================== First launch ====================

    fun isFirstLaunch(): Boolean = sharedPreferences.getBoolean(KEY_IS_FIRST_LAUNCH, true)

    fun setFirstLaunchComplete() {
        sharedPreferences.edit().putBoolean(KEY_IS_FIRST_LAUNCH, false).apply()
    }

    // ==================== Unlock style, PIN length, theme, sound ====================

    /** Stored value: "calculator" (default) | "keypad". */
    fun getUnlockStyle(): String =
        sharedPreferences.getString(KEY_UNLOCK_STYLE, "calculator") ?: "calculator"

    fun setUnlockStyle(style: String) {
        val safe = when (style) {
            "calculator", "keypad" -> style
            else -> "calculator"
        }
        sharedPreferences.edit().putString(KEY_UNLOCK_STYLE, safe).apply()
    }

    /**
     * Length of a digits-only PIN, for keypad auto-submit. 0 when unset or when the secret is
     * text. Stored in the clear inside secure_prefs: see ENCRYPTION.md, metadata.
     */
    fun getPinLength(): Int = sharedPreferences.getInt(KEY_PIN_LENGTH, 0)

    fun setPinLength(length: Int) {
        sharedPreferences.edit().putInt(KEY_PIN_LENGTH, length).apply()
    }

    /** Stored value: "system" | "light" | "dark" */
    fun getThemeMode(): String = sharedPreferences.getString(KEY_THEME_MODE, "system") ?: "system"

    fun setThemeMode(mode: String) {
        val safe = when (mode) {
            "light", "dark", "system" -> mode
            else -> "system"
        }
        sharedPreferences.edit().putString(KEY_THEME_MODE, safe).apply()
    }

    /** Use the system's wallpaper-based colours (Android 12+). Default true. */
    fun isDynamicColorEnabled(): Boolean = sharedPreferences.getBoolean(KEY_DYNAMIC_COLOR, true)

    fun setDynamicColorEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
    }

    /** Pure black backgrounds in dark theme. Default true. */
    fun isPureBlackEnabled(): Boolean = sharedPreferences.getBoolean(KEY_PURE_BLACK, true)

    fun setPureBlackEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_PURE_BLACK, enabled).apply()
    }

    /** The rest of Appearance, by name: what each value means is the theme's business (ThemeSettings). */
    fun getAppearance(key: AppearanceKey): String? = sharedPreferences.getString(key.stored, null)

    fun setAppearance(key: AppearanceKey, value: String) {
        sharedPreferences.edit().putString(key.stored, value).apply()
    }

    /** May the calculator fetch currency rates from the internet? Default true. */
    fun isInternetAllowed(): Boolean = sharedPreferences.getBoolean(KEY_INTERNET_ALLOWED, true)

    fun setInternetAllowed(allowed: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_INTERNET_ALLOWED, allowed).apply()
    }

    /** Has the calculator's note about its unit converter been put away? */
    fun isConverterTipSeen(): Boolean = sharedPreferences.getBoolean(KEY_CONVERTER_TIP_SEEN, false)

    fun setConverterTipSeen() {
        sharedPreferences.edit().putBoolean(KEY_CONVERTER_TIP_SEEN, true).apply()
    }

    fun setSoundEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_SOUND_ENABLED, enabled).apply()
    }

    fun isSoundEnabled(): Boolean = sharedPreferences.getBoolean(KEY_SOUND_ENABLED, false)

    // ==================== Brute-force throttling ====================
    //
    // The lockout is measured on a monotonic clock (SystemClock.elapsedRealtime), which the user
    // cannot set and which does not move when the wall clock changes. It restarts at boot, so a
    // reboot (boot count changed, or the clock ran backwards) restarts the whole lockout window:
    // rebooting can only lengthen a lockout, never skip it.
    // The counter is committed before the key derivation starts (beginUnlockAttempt), so killing
    // the app mid-attempt does not save a guess.

    /** Counts an attempt before its result is known. Returns the new count. */
    fun beginUnlockAttempt(): Int {
        val attempts = getFailedAttempts() + 1
        sharedPreferences.edit().putInt(KEY_FAILED_ATTEMPTS, attempts).commit()
        return attempts
    }

    /** Undoes [beginUnlockAttempt] for an attempt that was neither right nor wrong (decoy). */
    fun cancelUnlockAttempt() {
        val attempts = (getFailedAttempts() - 1).coerceAtLeast(0)
        sharedPreferences.edit().putInt(KEY_FAILED_ATTEMPTS, attempts).commit()
    }

    /** Confirms [attempts] as wrong: starts the lockout for this count. Returns it in ms (0 = none). */
    fun failUnlockAttempt(attempts: Int): Long {
        val duration = lockoutForAttempts(attempts)
        if (duration > 0) startLockout(duration)
        return duration
    }

    fun getFailedAttempts(): Int = sharedPreferences.getInt(KEY_FAILED_ATTEMPTS, 0)

    private fun startLockout(durationMs: Long) {
        sharedPreferences.edit()
            .putLong(KEY_LOCKOUT_ANCHOR_ELAPSED, elapsedRealtime())
            .putLong(KEY_LOCKOUT_DURATION, durationMs)
            .putInt(KEY_LOCKOUT_BOOT_COUNT, bootCount())
            .remove(KEY_LOCKOUT_END_TIME)
            .commit()
    }

    fun getRemainingLockoutTime(): Long {
        val duration = sharedPreferences.getLong(KEY_LOCKOUT_DURATION, 0)
        if (duration <= 0) {
            // A lockout written by v2.x used the wall clock. Its end time cannot be trusted (the
            // clock may have been moved), so an unexpired one is restarted at its full length.
            val legacyEnd = sharedPreferences.getLong(KEY_LOCKOUT_END_TIME, 0)
            if (legacyEnd <= 0) return 0
            val restart = lockoutForAttempts(getFailedAttempts())
            if (restart > 0) startLockout(restart) else sharedPreferences.edit().remove(KEY_LOCKOUT_END_TIME).apply()
            return restart
        }
        val anchor = sharedPreferences.getLong(KEY_LOCKOUT_ANCHOR_ELAPSED, 0)
        val storedBoot = sharedPreferences.getInt(KEY_LOCKOUT_BOOT_COUNT, -1)
        val now = elapsedRealtime()
        val boot = bootCount()
        if (now < anchor || (storedBoot != -1 && boot != -1 && storedBoot != boot)) {
            startLockout(duration)
            return duration
        }
        val remaining = minOf(anchor + duration - now, duration)
        if (remaining <= 0) {
            sharedPreferences.edit().remove(KEY_LOCKOUT_DURATION).remove(KEY_LOCKOUT_ANCHOR_ELAPSED).apply()
            return 0
        }
        return remaining
    }

    fun isLockedOut(): Boolean = getRemainingLockoutTime() > 0

    fun clearFailedAttempts() {
        sharedPreferences.edit()
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .remove(KEY_LOCKOUT_END_TIME)
            .remove(KEY_LOCKOUT_DURATION)
            .remove(KEY_LOCKOUT_ANCHOR_ELAPSED)
            .remove(KEY_LOCKOUT_BOOT_COUNT)
            // apply(): a lost clear only leaves the counter higher.
            .apply()
    }

    // ==================== Recents ====================

    /** Whether the app asks to be left out of the recent-apps list. Default false. */
    fun isHideFromRecents(): Boolean = sharedPreferences.getBoolean(KEY_HIDE_FROM_RECENTS, false)

    fun setHideFromRecents(hide: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_HIDE_FROM_RECENTS, hide).apply()
    }

    // ==================== Screenshots ====================

    /** Whether screenshots and recording are blocked; null while it has never been chosen. */
    fun isScreenCaptureBlocked(): Boolean? =
        if (sharedPreferences.contains(KEY_BLOCK_SCREEN_CAPTURE)) sharedPreferences.getBoolean(KEY_BLOCK_SCREEN_CAPTURE, true) else null

    /** commit(): someone who has just turned it on must find it on after a crash too. */
    fun setScreenCaptureBlocked(blocked: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_BLOCK_SCREEN_CAPTURE, blocked).commit()
    }

    /** 0 = off (default). Otherwise the vault is wiped on this many consecutive wrong secrets. */
    fun getWipeAfterFailedAttempts(): Int = sharedPreferences.getInt(KEY_WIPE_AFTER_ATTEMPTS, 0)

    /** Accepts 0 (off) or 3..100; returns the stored value. */
    fun setWipeAfterFailedAttempts(attempts: Int): Int {
        val safe = if (attempts <= 0) 0 else attempts.coerceIn(MIN_WIPE_AFTER_ATTEMPTS, MAX_WIPE_AFTER_ATTEMPTS)
        sharedPreferences.edit().putInt(KEY_WIPE_AFTER_ATTEMPTS, safe).commit()
        return safe
    }

    // ==================== Session management ====================

    fun setSessionTimeout(timeoutMs: Long) {
        val safe = when {
            timeoutMs == SESSION_TIMEOUT_LOCK_ON_DEVICE -> SESSION_TIMEOUT_LOCK_ON_DEVICE
            timeoutMs > 0L -> timeoutMs
            else -> DEFAULT_SESSION_TIMEOUT
        }
        sharedPreferences.edit().putLong(KEY_SESSION_TIMEOUT, safe).apply()
    }

    fun getSessionTimeout(): Long {
        val raw = sharedPreferences.getLong(KEY_SESSION_TIMEOUT, DEFAULT_SESSION_TIMEOUT)
        // Legacy stored "Never" (0 ms) migrated to lock when device sleeps.
        return if (raw == 0L) SESSION_TIMEOUT_LOCK_ON_DEVICE else raw
    }

    /**
     * Records when the app left the foreground, on the monotonic clock: a session timeout must
     * not be extendable by setting the date back. [KEY_LAST_ACTIVITY] holds elapsedRealtime;
     * a value from v2.x (wall clock) or from before a reboot reads as expired.
     */
    fun markAppPaused() {
        sharedPreferences.edit()
            .putLong(KEY_LAST_ACTIVITY, elapsedRealtime())
            .putInt(KEY_LAST_ACTIVITY_BOOT, bootCount())
            .putBoolean(KEY_WAS_PAUSED, true)
            .apply()
    }

    fun clearPausedFlag() {
        sharedPreferences.edit().putBoolean(KEY_WAS_PAUSED, false).apply()
    }

    fun wasAppPaused(): Boolean = sharedPreferences.getBoolean(KEY_WAS_PAUSED, false)

    fun isSessionExpired(): Boolean {
        if (isLockPendingScreenOff()) return true
        val timeout = getSessionTimeout()
        if (!wasAppPaused()) return false
        if (timeout <= 0L) return false

        val lastActivity = sharedPreferences.getLong(KEY_LAST_ACTIVITY, 0)
        if (lastActivity == 0L) return true
        val storedBoot = sharedPreferences.getInt(KEY_LAST_ACTIVITY_BOOT, -1)
        val boot = bootCount()
        val now = elapsedRealtime()
        // Different boot, unknown boot, or a clock that ran backwards: the pause happened in
        // another boot session (or was written by v2.x in wall-clock time). Treat as expired.
        if (storedBoot == -1 || boot == -1 || storedBoot != boot || now < lastActivity) return true
        return now - lastActivity > timeout
    }

    /** The UI reports whether a vault screen (gallery, viewers, settings) is in front. */
    fun setVaultUnlockedRouteActive(active: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_VAULT_ROUTE_ACTIVE, active).apply()
    }

    fun isVaultUnlockedRouteActive(): Boolean = sharedPreferences.getBoolean(KEY_VAULT_ROUTE_ACTIVE, false)

    /**
     * Invoked from ACTION_SCREEN_OFF when [SESSION_TIMEOUT_LOCK_ON_DEVICE] is selected
     * and the user was inside the vault.
     */
    fun markScreenOffLockPendingIfApplicable() {
        if (getSessionTimeout() != SESSION_TIMEOUT_LOCK_ON_DEVICE) return
        if (!isVaultUnlockedRouteActive()) return
        sharedPreferences.edit().putBoolean(KEY_LOCK_PENDING_SCREEN_OFF, true).apply()
    }

    fun isLockPendingScreenOff(): Boolean = sharedPreferences.getBoolean(KEY_LOCK_PENDING_SCREEN_OFF, false)

    fun clearSession() {
        sharedPreferences.edit()
            .putLong(KEY_LAST_ACTIVITY, 0)
            .putBoolean(KEY_WAS_PAUSED, false)
            .putBoolean(KEY_LOCK_PENDING_SCREEN_OFF, false)
            .apply()
    }

    companion object {
        @Volatile private var instance: PreferencesManager? = null

        /**
         * The process-wide instance over `secure_prefs`. File name, key scheme and value scheme
         * are exactly what v2.0.0 used; changing any of them makes the existing vault unreadable.
         */
        @Suppress("DEPRECATION") // security-crypto is deprecated but owns the existing file format.
        fun open(context: Context): PreferencesManager {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: run {
                    val app = context.applicationContext
                    // Checked before the master key is built: building it would create a new key
                    // under the same alias and hide the loss from every later start.
                    val lost = masterKeyLost(app)
                    PreferencesManager(
                        if (lost) VolatilePreferences() else encryptedPrefs(app),
                        elapsedRealtime = { SystemClock.elapsedRealtime() },
                        bootCount = {
                            runCatching {
                                Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)
                            }.getOrDefault(-1)
                        },
                    ).also {
                        it.keysLost = lost
                        instance = it
                    }
                }
            }
        }

        @Suppress("DEPRECATION")
        private fun encryptedPrefs(app: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(app)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                app,
                PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }

        /**
         * True only when the settings file is on disk and the Keystore, asked twice, answers
         * without an error that it holds neither the master key nor any other key of this app.
         * That is what an uninstall with "keep app data" followed by a reinstall leaves: the data
         * stays, the keys are deleted with the app. A Keystore that fails to answer is not a
         * lost key: the error is thrown on, as before, and nothing is concluded from it.
         * Deliberately narrow: if the master key is gone but any other key of the app survived
         * (a pepper or biometric key), this answers false and the start fails as it always did.
         */
        @Suppress("DEPRECATION")
        private fun masterKeyLost(app: Context): Boolean {
            val file = java.io.File(app.applicationInfo.dataDir, "shared_prefs/$PREFS_FILE.xml")
            if (!file.isFile || file.length() == 0L) return false
            repeat(2) { attempt ->
                val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                if (keyStore.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) return false
                if (keyStore.aliases().hasMoreElements()) return false
                if (attempt == 0) Thread.sleep(150)
            }
            return true
        }

        private const val PREFS_FILE = "secure_prefs"

        /** Lockout after [attempts] consecutive wrong secrets: none for 1-2, then 5 s doubling to 300 s. */
        fun lockoutForAttempts(attempts: Int): Long {
            if (attempts < MAX_ATTEMPTS_BEFORE_DELAY) return 0
            val step = (attempts - MAX_ATTEMPTS_BEFORE_DELAY).coerceAtMost(6)
            return (BASE_LOCKOUT_MS * (1L shl step)).coerceAtMost(MAX_LOCKOUT_MS)
        }

        // v1 (legacy) — plaintext PIN + Keystore-only wrapped key. Kept for the one-time wipe on
        // upgrade; never read for new operations.
        private const val KEY_LEGACY_PIN = "APP_PIN"
        private const val KEY_LEGACY_WRAPPED_KEY = "wrapped_encryption_key"

        // Secret-bound key wrap. The "_v2" names date from wrap format 2 and are reused by
        // format 3 so that hasPin() and the migration read the same keys.
        private const val KEY_PIN_SALT = "pin_salt_v2"
        private const val KEY_WRAPPED_KEY_V2 = "wrapped_chacha_key_v2"
        private const val KEY_BIOMETRIC_WRAPPED_KEY = "biometric_wrapped_key_v2"
        private const val KEY_BIOMETRIC_WRAPPED_IV = "biometric_wrapped_iv_v2"
        private const val KEY_DUMMY_KDF_SALT = "dummy_kdf_salt_v2"
        private const val KEY_WRAP_FORMAT_VERSION = "wrap_format_version"

        // Format 3 (Argon2id) additions.
        private const val KEY_KDF_PARAMS_V3 = "kdf_params_v3"
        private const val KEY_PEPPER_ALIAS_V3 = "pepper_alias_v3"
        private const val KEY_SECRET_KIND = "secret_kind"
        private const val KEY_PEPPER_STRONGBOX = "pepper_strongbox_v3"

        private const val KEY_FAKE_PIN = "APP_FAKE_PIN"
        private const val KEY_DECOY_SALT = "decoy_salt_v1"
        private const val KEY_DECOY_VERIFIER = "decoy_verifier_v1"
        private const val KEY_DECOY_FLAG = "decoy_flag_v1"

        private const val KEY_ICON_ALIAS = "APP_ICON_ALIAS"
        private const val KEY_IS_FIRST_LAUNCH = "is_first_launch"

        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        /** v2.x wall-clock lockout end; converted on first read, then removed. */
        private const val KEY_LOCKOUT_END_TIME = "LOCKOUT_END_TIME"
        private const val KEY_LOCKOUT_ANCHOR_ELAPSED = "lockout_anchor_elapsed"
        private const val KEY_LOCKOUT_DURATION = "lockout_duration_ms"
        private const val KEY_LOCKOUT_BOOT_COUNT = "lockout_boot_count"
        private const val KEY_WIPE_AFTER_ATTEMPTS = "wipe_after_failed_attempts"
        private const val KEY_HIDE_FROM_RECENTS = "HIDE_FROM_RECENTS"
        private const val KEY_BLOCK_SCREEN_CAPTURE = "BLOCK_SCREEN_CAPTURE"
        const val MIN_WIPE_AFTER_ATTEMPTS = 3
        const val MAX_WIPE_AFTER_ATTEMPTS = 100
        private const val MAX_ATTEMPTS_BEFORE_DELAY = 3
        private const val BASE_LOCKOUT_MS = 5000L
        private const val MAX_LOCKOUT_MS = 300000L

        private const val KEY_LAST_ACTIVITY = "LAST_ACTIVITY_TIME"
        private const val KEY_LAST_ACTIVITY_BOOT = "last_activity_boot_count"
        private const val KEY_SESSION_TIMEOUT = "SESSION_TIMEOUT_MS"
        /** Persisted sentinel: lock when the screen turns off (replaces legacy 0 "Never"). */
        const val SESSION_TIMEOUT_LOCK_ON_DEVICE = -1L
        private const val KEY_VAULT_ROUTE_ACTIVE = "VAULT_ROUTE_ACTIVE"
        private const val KEY_LOCK_PENDING_SCREEN_OFF = "LOCK_PENDING_SCREEN_OFF"
        private const val KEY_WAS_PAUSED = "WAS_APP_PAUSED"
        private const val KEY_BIOMETRIC_ENABLED = "BIOMETRIC_ENABLED"
        private const val KEY_SOUND_ENABLED = "SOUND_ENABLED"
        private const val KEY_THEME_MODE = "THEME_MODE"
        private const val KEY_DYNAMIC_COLOR = "DYNAMIC_COLOR"
        private const val KEY_PURE_BLACK = "PURE_BLACK"
        private const val KEY_INTERNET_ALLOWED = "INTERNET_ALLOWED"
        private const val KEY_CONVERTER_TIP_SEEN = "CONVERTER_TIP_SEEN"
        private const val KEY_UNLOCK_STYLE = "UNLOCK_STYLE"
        private const val KEY_PIN_LENGTH = "PIN_LENGTH"
        private const val DEFAULT_SESSION_TIMEOUT = 60000L
    }
}

/** The settings of the look, the gallery's included, that are kept as a name; one never set has none, and the default holds. */
enum class AppearanceKey(internal val stored: String) {
    ACCENT("ACCENT"), COLOR_STRENGTH("COLOR_STRENGTH"), SYSTEM_FONT("SYSTEM_FONT"), BLUR("BLUR"), BAR_NAMES("BAR_NAMES"),
    TOUCH_FEEDBACK("TOUCH_FEEDBACK"), RIPPLE("RIPPLE"), MOTION_BLUR("MOTION_BLUR"),
    GALLERY_COLUMNS("GALLERY_COLUMNS"),
    SORT_GALLERY("SORT_GALLERY"), SORT_AUDIO("SORT_AUDIO"), SORT_DOCUMENTS("SORT_DOCUMENTS"),
    LIST_AUDIO("LIST_AUDIO"), LIST_DOCUMENTS("LIST_DOCUMENTS"),

    /** Not a setting: how tall the phone's own keyboard is (ui/components/PhoneKeyboard.kt). */
    PHONE_KEYBOARD("PHONE_KEYBOARD"),
}
