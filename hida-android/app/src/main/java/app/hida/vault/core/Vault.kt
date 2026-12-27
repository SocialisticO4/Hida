package app.hida.vault.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// =====================================================================================
// Public types
// =====================================================================================

/** One vault entry. [path] is the handle every other function takes. */
data class MediaFile(
    val path: String,
    /** Random on-disk name (UUID + extension). Not the user's file name. */
    val name: String,
    /** Name the file had when imported; null when it was not recorded. */
    val originalName: String?,
    val ext: String,
    val isVideo: Boolean,
    val isAudio: Boolean,
    val isDocument: Boolean,
    val isMotionPhoto: Boolean,
    val lastModified: Long,
    /** Encrypted size on disk in bytes (plaintext size plus 16 bytes per 256 KiB). */
    val size: Long,
    /** The [VaultFolder] it is in, or null at the root of its section. */
    val folderId: String? = null,
) {
    /** The file's own size, as it was before it was locked away; what the user sees as its size. */
    val contentSize: Long get() = VaultFileFormat.plaintextSize(size)
}

/** Result of [Vault.moveIn]. */
class MovedIn(
    val file: MediaFile,
    /** The vault already held these very bytes: [file] is that entry, and no second copy was made. */
    val alreadyThere: Boolean,
    /** False when the original is still outside the vault, for example on a cloud drive. */
    val originalRemoved: Boolean,
)

/** Result of [Vault.unlock]. */
sealed interface UnlockResult {
    /** The real secret: the vault is unlocked and the failure counter is cleared. */
    data object Success : UnlockResult

    /** The decoy secret: show the empty decoy gallery. The vault is locked. */
    data object Decoy : UnlockResult

    /**
     * Wrong secret, counted. [lockoutMs] > 0 when this failure started a lockout.
     * [attemptsBeforeErase] is null when erase-after-failures is off.
     */
    data class WrongSecret(
        val lockoutMs: Long,
        val failedAttempts: Int,
        val attemptsBeforeErase: Int?,
    ) : UnlockResult

    /** Nothing was tried: a lockout is running for [remainingMs] more. */
    data class LockedOut(val remainingMs: Long) : UnlockResult

    /** This failure reached the erase threshold. The vault no longer exists. */
    data object Wiped : UnlockResult
}

/** Result of the biometric functions. */
sealed interface BiometricResult {
    data object Success : BiometricResult
    /** The user dismissed the prompt. Show nothing. */
    data object Cancelled : BiometricResult
    /** No class 3 biometric hardware, or none enrolled in system settings. */
    data object NotAvailable : BiometricResult
    /** Biometric unlock has not been enrolled for this vault. */
    data object NotEnrolled : BiometricResult
    /** The key was invalidated (a fingerprint or face was added). Unlock with the secret and
     *  enrol again; the stale enrolment has already been removed. */
    data object KeyInvalidated : BiometricResult
    /** Too many failed biometric tries; the system is refusing for now. */
    data object Lockout : BiometricResult
    /** The vault must be unlocked first (enrolment only). */
    data object VaultLocked : BiometricResult
    data class Failed(val message: String) : BiometricResult
}

/**
 * Text on the system biometric sheet. Pass the disguise's launcher label as [title] (the sheet
 * must not name the vault). The icon on the sheet is the application's own and cannot be
 * changed: Android 15+ rejects a prompt with a custom logo from a non-system app.
 */
data class BiometricPromptText(
    val title: String,
    val subtitle: String? = null,
    val negativeButton: String = "Cancel",
)

enum class SecretKind { NONE, DIGITS, TEXT }

enum class ThemeMode(val stored: String) { SYSTEM("system"), LIGHT("light"), DARK("dark") }

enum class UnlockStyle(val stored: String) { CALCULATOR("calculator"), KEYPAD("keypad") }

/** Facts for a Settings "security" panel. No secret material. */
data class SecurityStatus(
    /** 0 = no vault, 1 = legacy (reset needed), 2 = PBKDF2 (re-wraps on next unlock), 3 = Argon2id. */
    val wrapFormat: Int,
    val argon2MemoryKiB: Int,
    val argon2Passes: Int,
    val pepperRounds: Int,
    /** The pepper key is in a StrongBox security chip (otherwise the TEE). */
    val pepperStrongBox: Boolean,
    /** The biometric key is in StrongBox. False for a key enrolled by an older build: turn
     *  biometric unlock off and on again to move it. */
    val biometricStrongBox: Boolean,
    /** Keystore keys are unusable while the phone is locked (Android 15 and later). */
    val keysNeedUnlockedDevice: Boolean,
    val secretKind: SecretKind,
)

// =====================================================================================
// Facade
// =====================================================================================

/**
 * The single entry point to Hida's vault: keys, unlock, settings, media. Replaces the Expo
 * native module of the React Native app; names follow `hida-native/index.ts` where they still
 * make sense.
 *
 * Get it once from the Application context: `val vault = Vault.get(context)`. It is a process
 * singleton and thread-safe. `suspend` functions do their own dispatching: call them from any
 * coroutine, including one on the main thread. Non-suspend functions are cheap reads/writes of
 * settings and are safe on the main thread.
 *
 * ## Showing media (the contract with the UI)
 *
 * Nothing decrypted is ever written to storage. Every display function returns a
 * `content://<applicationId>.vaultmedia/<random token>` [Uri] served by [VaultMediaProvider],
 * which decrypts the requested bytes on demand through a seekable file descriptor.
 *
 *  - **Images (Coil 3):** pass the Uri as the model, nothing else:
 *    `AsyncImage(model = vault.mediaUri(path), ...)` for the full image and
 *    `AsyncImage(model = vault.thumbnailUri(path), ...)` for grid cells and video posters.
 *    Coil reads `content://` through the ContentResolver and does not disk-cache it. Thumbnail
 *    Uris are stable for a file until the vault locks, so Coil's memory cache works across
 *    recompositions. After [lock], call `imageLoader.memoryCache?.clear()`: decoded bitmaps in
 *    Coil's memory cache are the UI's to drop.
 *  - **Video and audio (Media3 ExoPlayer):** `MediaItem.fromUri(vault.mediaUri(path))` with the
 *    default data source; a motion photo's clip is `vault.motionVideoUri(path)`. Seeking works.
 *    Do not add a Media3 disk cache (`CacheDataSource`) in front of it.
 *  - **Text documents:** [documentText] returns the text; there is no Uri to load.
 *  - **"Open with" another app:** [openDocumentExternally]. This is the only place another app
 *    can read vault bytes: one Uri, read-only, granted to the app the user picks, dead as soon
 *    as the vault locks.
 *
 * Call [releaseMediaUri] when a viewer leaves the screen (not needed for thumbnails). All Uris
 * stop working at [lock]; a player still holding one gets an I/O error.
 *
 * ## Paths
 *
 * Every `path` must be a [MediaFile.path] from [listMedia] / [importMedia]. Anything that is not
 * a media file directly inside the vault folder throws [IllegalArgumentException].
 *
 * ## Locked vault
 *
 * Media and folder functions throw [IllegalStateException] ("Vault is locked") when called while
 * locked, except [deleteMedia], which needs no key.
 *
 * ## Activity
 *
 * The three biometric functions need a [FragmentActivity] (AndroidX BiometricPrompt hosts its
 * sheet through the FragmentManager). `FragmentActivity` is a `ComponentActivity`, so Compose's
 * `setContent` works unchanged.
 */
class Vault private constructor(private val app: Context) {

    private val prefs: PreferencesManager by lazy { PreferencesManager.open(app) }
    private val crypto: CryptoManager by lazy { CryptoManager.getInstance(app) }
    private var repositoryIfMade: MediaRepository? = null
    private val repository: MediaRepository by lazy { MediaRepository(app, crypto, prefs).also { repositoryIfMade = it } }

    init {
        // v2.x decrypted into cacheDir; make sure nothing of that survives the update, even if
        // the user never opens the gallery in this run.
        Thread {
            try {
                MediaRepository.sweepLegacyPlaintext(app)
            } catch (_: Exception) {
            }
        }.start()
    }

    // ==================== Vault state and setup ====================

    /** True after first-run setup. */
    fun isVaultInitialized(): Boolean = crypto.isVaultInitialized()

    /** True while the file key is in memory. */
    fun isVaultUnlocked(): Boolean = crypto.isVaultUnlocked()

    /** True for a vault written by a pre-2.0 build (wrap format 1). It cannot be opened: ask the
     *  user and call [wipeVault]. A v2.x vault (format 2) is not legacy; it opens normally. */
    fun isVaultLegacyFormat(): Boolean = crypto.isVaultLegacyFormat()

    /**
     * True when Hida's stored settings exist but the phone no longer holds the keys that open
     * them: the app was uninstalled with "keep app data" and installed again. The vault's files
     * cannot be decrypted any more. Until [resetLostVault] nothing is read from or written to
     * storage; show a notice and call no other function of this class.
     */
    fun isVaultKeysLost(): Boolean = prefs.keysLost

    /**
     * Ends the [isVaultKeysLost] state: deletes the unreadable files and settings and leaves an
     * empty app ready for first-run setup. Call it only after the user confirmed.
     */
    suspend fun resetLostVault() = withContext(Dispatchers.IO) {
        check(prefs.keysLost) { "The vault's keys are not lost" }
        val alias = prefs.getIconAlias()
        crypto.wipeEverything()
        prefs.resetAfterKeyLoss(app, alias)
    }

    /** Same as [isVaultInitialized]; kept for callers ported from the old API. */
    fun hasPin(): Boolean = crypto.isVaultInitialized()

    /** True if [secret] has an acceptable length (6-128 characters; digits-only or any text). */
    fun isAcceptableSecret(secret: String): Boolean = VaultKdf.isValidSecret(VaultKdf.normalize(secret))

    /**
     * First-run setup: creates the file key and wraps it under [secret]. Takes one to three
     * seconds (key generation, calibration, Argon2id). Leaves the vault unlocked so biometric
     * enrolment can follow; call [lock] when onboarding ends.
     * @throws IllegalArgumentException if the secret is not 6-128 characters
     * @throws IllegalStateException if a vault already exists (call [wipeVault] first)
     */
    suspend fun setupVault(secret: String) = withContext(Dispatchers.Default) {
        crypto.setupVault(secret)
        rememberSecretShape(secret)
    }

    /**
     * The whole unlock decision for every unlock screen (calculator, keypad, passphrase field):
     * lockout check, attempt counting, real / decoy / wrong with equal timing, erase threshold.
     * Takes about a second. After [UnlockResult.Success] also call [clearSession].
     * The first unlock of a vault created by v2.x re-wraps it to format 3 and takes a few seconds
     * longer, once.
     * @throws VaultUnavailableException when the phone could not check the secret (a Keystore
     *   error, no memory). The attempt was not counted: tell the user to try again.
     */
    suspend fun unlock(secret: String): UnlockResult = lockIfAbandoned { withContext(Dispatchers.Default) {
        val r = crypto.attemptUnlock(secret)
        when (r.outcome) {
            CryptoManager.UnlockOutcome.REAL -> {
                if (prefs.getPinLength() == 0) rememberSecretShape(secret)
                UnlockResult.Success
            }
            CryptoManager.UnlockOutcome.DECOY -> UnlockResult.Decoy
            CryptoManager.UnlockOutcome.LOCKED_OUT -> UnlockResult.LockedOut(r.lockoutMs)
            CryptoManager.UnlockOutcome.WIPED -> UnlockResult.Wiped
            CryptoManager.UnlockOutcome.UNAVAILABLE -> throw VaultUnavailableException()
            CryptoManager.UnlockOutcome.WRONG -> UnlockResult.WrongSecret(
                lockoutMs = r.lockoutMs,
                failedAttempts = r.failedAttempts,
                attemptsBeforeErase = r.attemptsBeforeWipe.takeIf { it >= 0 },
            )
        }
    } }

    /**
     * Runs an unlock whose screen can go away before it is worked out (Android recreates the
     * activity when the wallpaper's colours change). The key would then be in memory behind the
     * new lock screen, where no auto-lock runs, so it is dropped again.
     */
    private suspend inline fun <T> lockIfAbandoned(unlock: () -> T): T = try {
        unlock()
    } catch (e: CancellationException) {
        lock()
        throw e
    }

    /**
     * True if [secret] is the vault's current secret. For Settings ("enter current PIN", and to
     * refuse a decoy equal to the real secret). Vault must be unlocked; does not count as an
     * unlock attempt. Takes about a second.
     */
    suspend fun isVaultSecret(secret: String): Boolean = withContext(Dispatchers.Default) {
        crypto.isCurrentSecret(secret)
    }

    /** Forgets the file key and kills every media Uri. Cheap; safe on the main thread. */
    fun lock() {
        crypto.lockVault()
        // The folder names held in memory are plaintext too.
        repositoryIfMade?.folders?.forgetCache()
    }

    /**
     * Re-wraps the vault under [newSecret] (6-128 characters). Vault must be unlocked. Takes one
     * to three seconds. Biometric unlock is switched off and must be enrolled again. Returns
     * false if the vault is locked or the new wrap could not be saved (the old secret then still
     * works).
     * @throws IllegalArgumentException if the secret is not 6-128 characters
     */
    suspend fun changeSecret(newSecret: String): Boolean = withContext(Dispatchers.Default) {
        val ok = crypto.rewrapWithNewPin(newSecret)
        if (ok) rememberSecretShape(newSecret)
        ok
    }

    /** Whether the secret is a digits-only PIN or text, so the unlock screen can show the right
     *  input. The calculator and keypad can only type digits. */
    fun secretKind(): SecretKind = when (crypto.getSecretKind()) {
        CryptoManager.SECRET_KIND_DIGITS -> SecretKind.DIGITS
        CryptoManager.SECRET_KIND_TEXT -> SecretKind.TEXT
        else -> SecretKind.NONE
    }

    /** Length of a digits-only PIN, for keypad auto-submit. 0 for a text secret or no vault. */
    fun getPinLength(): Int = prefs.getPinLength()

    /**
     * Destroys the vault: every file, every key (in memory, in settings and in the Keystore),
     * the decoy, the failure counter and the erase setting. Not recoverable.
     */
    suspend fun wipeVault() = withContext(Dispatchers.IO) {
        crypto.wipeEverything()
        repositoryIfMade?.folders?.forgetCache()
    }

    fun securityStatus(): SecurityStatus = crypto.securityStatus().copy(secretKind = secretKind())

    // ==================== Decoy secret ====================

    /**
     * Sets the decoy (at least 4 characters). Vault must be unlocked. Check first that it is not
     * the real secret ([isVaultSecret]). Returns false if it is too short or the vault is locked.
     */
    suspend fun setDecoySecret(secret: String): Boolean = withContext(Dispatchers.Default) {
        crypto.saveDecoySecret(secret)
    }

    /** Removes the decoy. Vault must be unlocked. */
    suspend fun removeDecoySecret(): Boolean = withContext(Dispatchers.Default) {
        crypto.saveDecoySecret("")
    }

    /** True if [secret] is the decoy. Works while locked. [unlock] already includes this. */
    suspend fun matchesDecoySecret(secret: String): Boolean = withContext(Dispatchers.Default) {
        crypto.matchesDecoySecret(secret)
    }

    /** Whether a decoy is set. Only readable while the real vault is unlocked (false otherwise):
     *  the stored settings do not reveal it. */
    fun hasDecoySecret(): Boolean = crypto.hasDecoySecret()

    // ==================== Lockout and erase-after-failures ====================

    fun isLockedOut(): Boolean = prefs.isLockedOut()

    /** Milliseconds left of the current lockout; 0 when none. Poll it for a countdown. */
    fun getRemainingLockoutTime(): Long = prefs.getRemainingLockoutTime()

    fun getFailedAttempts(): Int = prefs.getFailedAttempts()

    /** 0 = off (default). Otherwise the vault is erased on this many wrong secrets in a row. */
    fun getWipeAfterFailedAttempts(): Int = prefs.getWipeAfterFailedAttempts()

    /** 0 turns it off; other values are clamped to 3-100. Returns the value stored.
     *  Never call this from the decoy session. */
    fun setWipeAfterFailedAttempts(attempts: Int): Int = prefs.setWipeAfterFailedAttempts(attempts)

    // ==================== Biometric ====================

    /** True when a class 3 (strong) biometric is enrolled in system settings and usable. */
    fun canUseBiometric(): Boolean = VaultBiometric.canAuthenticate(app)

    /** The user's on/off preference. Turning it off also deletes the biometric key. */
    fun isBiometricEnabled(): Boolean = prefs.isBiometricEnabled()

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.setBiometricEnabled(enabled)
        if (!enabled) crypto.disableBiometricUnlock()
    }

    /** True when a biometric wrap of the file key exists and its Keystore key is present. Show
     *  the fingerprint button only when this, [isBiometricEnabled] and [canUseBiometric] hold. */
    fun isBiometricUnlockEnrolled(): Boolean = crypto.isBiometricUnlockEnrolled()

    fun disableBiometricUnlock() = crypto.disableBiometricUnlock()

    /**
     * Enrols biometric unlock: shows the system sheet and, on success, stores a copy of the file
     * key wrapped under a Keystore key that only a class 3 biometric can use. Vault must be
     * unlocked. On [BiometricResult.Success] call `setBiometricEnabled(true)`.
     */
    suspend fun enrollBiometric(activity: FragmentActivity, text: BiometricPromptText): BiometricResult =
        VaultBiometric.enroll(activity, crypto, text)

    /**
     * Unlocks with a biometric. [BiometricResult.Success] means the vault is unlocked; then call
     * [clearSession]. On [BiometricResult.KeyInvalidated] or [BiometricResult.NotEnrolled] hide
     * the fingerprint button and ask for the secret.
     */
    suspend fun unlockWithBiometric(activity: FragmentActivity, text: BiometricPromptText): BiometricResult {
        val result = lockIfAbandoned { VaultBiometric.unlock(activity, crypto, text) }
        if (result == BiometricResult.Success) prefs.clearFailedAttempts()
        return result
    }

    /**
     * Plain "is the owner here" check (biometric or the phone's screen lock). Unlocks nothing.
     * For confirmations inside Settings.
     */
    suspend fun confirmUserPresence(activity: FragmentActivity, text: BiometricPromptText): BiometricResult =
        VaultBiometric.confirmPresence(activity, text)

    // ==================== Session (auto-lock bookkeeping) ====================
    //
    // These only record state; they never lock the vault. The app calls lock() itself when
    // isSessionExpired() says so.

    /** Positive milliseconds, or [SESSION_TIMEOUT_LOCK_ON_DEVICE] to lock when the screen turns off. */
    fun getSessionTimeout(): Long = prefs.getSessionTimeout()

    fun setSessionTimeout(timeoutMs: Long) = prefs.setSessionTimeout(timeoutMs)

    fun markAppPaused() = prefs.markAppPaused()

    fun clearPausedFlag() = prefs.clearPausedFlag()

    fun isSessionExpired(): Boolean = prefs.isSessionExpired()

    /** Resets paused / last-activity / screen-off-pending. Call after every successful unlock. */
    fun clearSession() = prefs.clearSession()

    /** Tell the vault whether a vault screen (gallery, viewers, settings) is in front. */
    fun setVaultUnlockedRouteActive(active: Boolean) = prefs.setVaultUnlockedRouteActive(active)

    /** For `disguise/ScreenOffLockInstaller`: on ACTION_SCREEN_OFF, marks a lock as pending when
     *  the timeout is "lock on screen off" and a vault screen was in front. */
    fun markScreenOffLockPendingIfApplicable() = prefs.markScreenOffLockPendingIfApplicable()

    fun isLockPendingScreenOff(): Boolean = prefs.isLockPendingScreenOff()

    // ==================== Preferences ====================

    fun isFirstLaunch(): Boolean = prefs.isFirstLaunch()

    fun setFirstLaunchComplete() = prefs.setFirstLaunchComplete()

    fun getThemeMode(): ThemeMode =
        ThemeMode.entries.firstOrNull { it.stored == prefs.getThemeMode() } ?: ThemeMode.SYSTEM

    fun setThemeMode(mode: ThemeMode) = prefs.setThemeMode(mode.stored)

    /** Appearance: use the system's wallpaper-based colours (Android 12+). Default true. */
    fun isDynamicColorEnabled(): Boolean = prefs.isDynamicColorEnabled()

    fun setDynamicColorEnabled(enabled: Boolean) = prefs.setDynamicColorEnabled(enabled)

    /** Appearance: pure black backgrounds in dark theme. Default true. */
    fun isPureBlackEnabled(): Boolean = prefs.isPureBlackEnabled()

    fun setPureBlackEnabled(enabled: Boolean) = prefs.setPureBlackEnabled(enabled)

    /** Appearance: the settings kept by name; null while one has never been set. Never set them from the decoy session. */
    fun getAppearance(key: AppearanceKey): String? = prefs.getAppearance(key)

    fun setAppearance(key: AppearanceKey, value: String) = prefs.setAppearance(key, value)

    fun getUnlockStyle(): UnlockStyle =
        UnlockStyle.entries.firstOrNull { it.stored == prefs.getUnlockStyle() } ?: UnlockStyle.CALCULATOR

    fun setUnlockStyle(style: UnlockStyle) = prefs.setUnlockStyle(style.stored)

    /**
     * May the calculator fetch currency rates? The only thing in Hida that uses the internet
     * (calculator/convert/Rates.kt); off, the last saved rates are used. Default true.
     */
    fun isInternetAllowed(): Boolean = prefs.isInternetAllowed()

    fun setInternetAllowed(allowed: Boolean) = prefs.setInternetAllowed(allowed)

    fun isConverterTipSeen(): Boolean = prefs.isConverterTipSeen()

    fun setConverterTipSeen() = prefs.setConverterTipSeen()

    fun isSoundEnabled(): Boolean = prefs.isSoundEnabled()

    fun setSoundEnabled(enabled: Boolean) = prefs.setSoundEnabled(enabled)

    /**
     * Whether Hida should be left out of the recent-apps list. Default false. Storage only:
     * applying it (`ActivityManager.AppTask.setExcludeFromRecents`) is the activity's job.
     * Readable while locked. Never set it from the decoy session.
     */
    fun isHideFromRecents(): Boolean = prefs.isHideFromRecents()

    fun setHideFromRecents(hide: Boolean) = prefs.setHideFromRecents(hide)

    /**
     * Whether screenshots, recording and casting of Hida are blocked; null while never chosen. Storage
     * only: `ScreenCapture` applies it. Readable while locked. Never set it from the decoy session.
     */
    fun isScreenCaptureBlocked(): Boolean? = prefs.isScreenCaptureBlocked()

    fun setScreenCaptureBlocked(blocked: Boolean) = prefs.setScreenCaptureBlocked(blocked)

    /** Launcher alias name, e.g. "HidaDefaultAlias". Storage only: switching the component is
     *  `disguise/IconAliasSwitcher`'s job. */
    fun getIconAlias(): String = prefs.getIconAlias()

    fun saveIconAlias(alias: String) = prefs.saveIconAlias(alias)

    // ==================== Media ====================

    /** Every entry, newest first. Decrypts each name; fine for thousands of entries. */
    suspend fun listMedia(): List<MediaFile> {
        requireUnlocked()
        val files = repository.getMediaFiles()
        val membership = withContext(Dispatchers.IO) { repository.folders.membership() }
        return coroutineScope {
            files.map { async(Dispatchers.IO) { describe(it, membership) } }.awaitAll()
        }
    }

    /** One entry, or null if it no longer exists. */
    suspend fun getMediaInfo(path: String): MediaFile? {
        requireUnlocked()
        val file = repository.resolveVaultFile(path)
        return if (file.isFile) withContext(Dispatchers.IO) { describe(file, repository.folders.membership()) } else null
    }

    /**
     * Encrypts the content behind [uri] (`content://` from a picker, or `file://`) into the
     * vault and leaves the source where it is. When the vault already holds the same bytes, that
     * entry is returned and no second copy is made. Failure carries the cause; nothing partial is
     * left.
     */
    suspend fun importMedia(uri: Uri): Result<MediaFile> {
        requireUnlocked()
        return repository.saveMediaFromUri(uri) { it.name in leaving }.map { describe(it.file, membership()) }
    }

    /**
     * [importMedia], then deletes the source: a move, not a copy. The source goes only after the
     * vault's copy is on storage and was read back and compared, so a crash, a full disk or a
     * refused delete leaves the file in both places, never in neither. Needs a [uri] from
     * `ACTION_OPEN_DOCUMENT`, whose grant includes deleting that one file; Android asks nothing. Or a
     * [phoneItem] that the user let Hida change (`MediaStore.createWriteRequest`). Any other one is
     * copied and its original stays.
     *
     * Fails with [LocationHiddenException], and nothing is touched, when Android may be keeping the
     * place a photo or video was taken from Hida; ACCESS_MEDIA_LOCATION is what helps then.
     */
    suspend fun moveIn(uri: Uri): Result<MovedIn> {
        requireUnlocked()
        return repository.saveMediaFromUri(uri) { it.name in leaving }.map { imported ->
            // Looked at again: the user may have deleted the entry that stands in for this file.
            val removed = imported.file.name !in leaving && repository.removeOriginal(uri, imported)
            MovedIn(describe(imported.file, membership()), imported.alreadyThere, removed)
        }
    }

    /** What a gallery app handed over as [uri], as the media library's own item; null if it isn't on this phone. */
    fun phoneItem(uri: Uri): Uri? = Originals.libraryItem(uri)

    /** Folder of each file; empty when it can't be read (the vault locked a moment ago). */
    private suspend fun membership(): Map<String, String> =
        withContext(Dispatchers.IO) { runCatching { repository.folders.membership() }.getOrDefault(emptyMap()) }

    /** Names on disk of entries whose delete is decided but still waits for its Undo window. */
    private val leaving: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Tells the vault that a [deleteMedia] of [paths] is coming ([gone] true), or was undone or
     * carried out. Meanwhile [moveIn] does not take one of them for the copy that lets it delete
     * an original. Kept here, not in the UI, because the window can outlast a lock.
     */
    fun markLeaving(paths: Collection<String>, gone: Boolean) {
        val names = paths.map { File(it).name }
        if (gone) leaving.addAll(names) else leaving.removeAll(names.toSet())
    }

    suspend fun deleteMedia(path: String) = deleteMedia(listOf(path))

    /**
     * Deletes entries for good. Unlike the other media functions this also works while the vault
     * is locked (it needs no key): the UI's "Undo" window may end after an auto-lock, and a file
     * the user deleted must not come back.
     */
    suspend fun deleteMedia(paths: List<String>) {
        val files = paths.map { repository.resolveVaultFile(it) }
        files.forEach { repository.deleteMedia(it) }
        withContext(Dispatchers.IO) { repository.folders.forget(files.map { it.name }) }
    }

    /**
     * Changes the name shown for an entry ([MediaFile.originalName]); the random name on disk
     * stays. The name is stored encrypted. Returns false if it is empty or could not be saved.
     */
    suspend fun renameMedia(path: String, name: String): Boolean {
        requireUnlocked()
        return repository.renameMedia(repository.resolveVaultFile(path), name)
    }

    // ==================== Folders ====================
    //
    // Folders live only in an encrypted index (ENCRYPTION.md, "Folders and names"); a vault from
    // an older version simply has none and all its files are at the root.

    /** Every folder of every section, in the order they were made. */
    suspend fun listFolders(): List<VaultFolder> {
        requireUnlocked()
        return withContext(Dispatchers.IO) { repository.folders.folders() }
    }

    /** Makes a folder in [section] (a `VaultFolder.SECTION_` constant).
     *  @throws IllegalArgumentException if the name is empty or the section unknown */
    suspend fun createFolder(name: String, section: String): VaultFolder {
        requireUnlocked()
        return withContext(Dispatchers.IO) { repository.folders.create(name, section) }
    }

    suspend fun renameFolder(id: String, name: String) {
        requireUnlocked()
        withContext(Dispatchers.IO) { repository.folders.rename(id, name) }
    }

    /** Removes a folder. Its files stay in the vault, at the root of their section; delete them
     *  with [deleteMedia] if they should go too. */
    suspend fun deleteFolder(id: String) {
        requireUnlocked()
        withContext(Dispatchers.IO) { repository.folders.delete(id) }
    }

    /** Puts entries into the folder [folderId], or back to the root when it is null. The caller
     *  keeps a file in a folder of its own section. */
    suspend fun moveToFolder(paths: List<String>, folderId: String?) {
        requireUnlocked()
        val names = paths.map { repository.resolveVaultFile(it).name }
        withContext(Dispatchers.IO) { repository.folders.move(names, folderId) }
    }

    /**
     * Writes the decrypted file to the phone's shared storage, to the folder it came from with
     * the name and date it had, reads it back, and only then removes it from the vault. A file
     * whose folder is not known, or closed to other apps, goes to a folder "Restored" (in
     * Pictures, Movies, Music or Download). Returns false and keeps the vault copy on any failure.
     */
    suspend fun exportMedia(path: String): Boolean {
        requireUnlocked()
        // Below Android 10 there is no Downloads collection; the caller asks for a folder instead.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return repository.exportMedia(repository.resolveVaultFile(path))
    }

    /** True where "Move out" first needs a folder from the system's folder picker (Android 8 and 9). */
    val exportNeedsFolder: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    /** [exportMedia] for Android 8 and 9: into [tree], a folder the user picked. */
    suspend fun exportMediaTo(path: String, tree: Uri): Boolean {
        requireUnlocked()
        return repository.exportMediaToTree(repository.resolveVaultFile(path), tree)
    }

    // ==================== Display (see the class comment) ====================

    /** Uri of the whole decrypted file: Coil model for photos, ExoPlayer `MediaItem.fromUri`
     *  for video and audio. Release with [releaseMediaUri]. */
    suspend fun mediaUri(path: String): Uri {
        requireUnlocked()
        val file = repository.resolveVaultFile(path)
        return withContext(Dispatchers.IO) { repository.mediaContentUri(file) }
    }

    /** Uri of the clip inside a motion photo (ExoPlayer), or null if [path] is not one. */
    suspend fun motionVideoUri(path: String): Uri? {
        requireUnlocked()
        return repository.motionVideoContentUri(repository.resolveVaultFile(path))
    }

    /**
     * Uri of a small JPEG (short side 512-1023 px) for grid cells and video posters (Coil):
     * the picture itself, a frame of a video, the cover inside a song, the first page of a PDF.
     * Null when there is nothing to show (other documents, undecodable files): show an icon.
     * The first call per file decodes it (tens to hundreds of ms, off the main thread); later
     * calls read an encrypted cache.
     */
    suspend fun thumbnailUri(path: String): Uri? {
        requireUnlocked()
        return repository.thumbnailContentUri(repository.resolveVaultFile(path))
    }

    /** Forget a Uri from [mediaUri] / [motionVideoUri] when its viewer closes. */
    fun releaseMediaUri(uri: Uri) = VaultMediaRegistry.release(uri)

    /** Decrypted UTF-8 text of a document, in memory only. Reads at most [maxBytes] (ceiling 8 MiB). */
    suspend fun documentText(path: String, maxBytes: Int = 1024 * 1024): String {
        requireUnlocked()
        return repository.getDocumentText(repository.resolveVaultFile(path), maxBytes)
    }

    /**
     * Shows the system "open with" chooser for one document. The chosen app gets a read-only
     * grant on a single Uri that dies when the vault locks. Whatever that app keeps of the
     * content is outside the vault: say so to the user before calling this.
     * Returns false if no app can open the type.
     */
    suspend fun openDocumentExternally(context: Context, path: String): Boolean {
        requireUnlocked()
        val file = repository.resolveVaultFile(path)
        val uri = repository.documentContentUri(file)
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, app.contentResolver.getType(uri) ?: "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(view, null).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return withContext(Dispatchers.Main) {
            runCatching { context.startActivity(chooser) }.isSuccess
        }
    }

    // ==================== Internals ====================

    private fun requireUnlocked() {
        check(crypto.isVaultUnlocked()) { "Vault is locked" }
    }

    private fun rememberSecretShape(secret: String) {
        val normalized = VaultKdf.normalize(secret)
        prefs.setPinLength(if (VaultKdf.isDigitsOnly(normalized)) normalized.length else 0)
    }

    private suspend fun describe(file: File, membership: Map<String, String>) = MediaFile(
        path = file.absolutePath,
        name = file.name,
        originalName = repository.loadOriginalName(file),
        ext = file.extension,
        isVideo = repository.isVideo(file),
        isAudio = repository.isAudio(file),
        isDocument = repository.isDocument(file),
        isMotionPhoto = repository.isMotionPhoto(file),
        lastModified = file.lastModified(),
        size = file.length(),
        folderId = membership[file.name],
    )

    companion object {
        @Volatile private var instance: Vault? = null

        fun get(context: Context): Vault {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: Vault(context.applicationContext).also { instance = it }
            }
        }

        const val SECRET_MIN_LENGTH = VaultKdf.MIN_SECRET_LENGTH
        const val SECRET_MAX_LENGTH = VaultKdf.MAX_SECRET_LENGTH
        const val DECOY_MIN_LENGTH = 4

        /** Session timeout value meaning "lock when the screen turns off". */
        const val SESSION_TIMEOUT_LOCK_ON_DEVICE = -1L
    }
}
