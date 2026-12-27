package app.hida.vault.ui.nav

import android.view.accessibility.AccessibilityManager
import android.os.Build
import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.hida.vault.ScreenCapture
import app.hida.vault.applyAppNightMode
import app.hida.vault.core.MediaFile
import app.hida.vault.core.AppearanceKey
import app.hida.vault.core.UnlockResult
import app.hida.vault.core.Vault
import app.hida.vault.disguise.LauncherDisguiseBranding
import app.hida.vault.disguise.RecentsVisibility
import app.hida.vault.ui.components.PhoneKeyboard
import app.hida.vault.ui.components.Toaster
import app.hida.vault.ui.screens.gallery.GalleryUiState
import app.hida.vault.ui.theme.Accent
import app.hida.vault.ui.theme.ColorStrength
import app.hida.vault.ui.theme.ThemeSettings
import app.hida.vault.ui.theme.MotionBlur
import app.hida.vault.ui.theme.TouchFeedback
import coil3.SingletonImageLoader

/** Every screen. The back stack is a list of these. */
sealed interface Route {
    /** First frame: decides between [Welcome] and [Unlock]. */
    data object Boot : Route
    data object Welcome : Route
    data object Unlock : Route
    data object Gallery : Route
    data object Settings : Route
    /** [paths] is the gallery's photos in display order, so the viewer can page through them. */
    class Photo(val paths: List<String>, val start: Int) : Route
    class Video(val path: String) : Route
    class Audio(val path: String) : Route
    class Document(val path: String) : Route
}

/** Screens that show vault content: the auto-lock rules apply to these. */
val Route.inVault: Boolean
    get() = this !is Route.Boot && this !is Route.Welcome && this !is Route.Unlock

/** Gallery, the photo and video viewers and documents follow rotation; everything else is portrait. */
val Route.rotates: Boolean
    get() = this is Route.Gallery || this is Route.Photo || this is Route.Video || this is Route.Document

/** The black viewers, where the system bar icons must be light. */
val Route.isBlack: Boolean
    get() = this is Route.Photo || this is Route.Video

/**
 * Navigation and the lock state machine:
 *  - leaving the app with a vault screen in front starts the auto-lock timeout; coming back
 *    after it has passed locks ([onBackground] / [onForeground]);
 *  - sitting inside the vault without touching it for the timeout locks ([touch] and the idle
 *    loop in HidaRoot);
 *  - "when phone locks" mode locks once the screen has been off (the screen-off receiver marks
 *    it; [onForeground] sees it through `isSessionExpired`);
 *  - every lock drops the key, forgets everything decrypted and returns to the unlock screen.
 */
@Stable
class AppState(context: Context) {
    private val appContext = context.applicationContext
    val vault: Vault = Vault.get(appContext)
    val toaster = Toaster()
    val sounds = Sounds(appContext, vault)
    val phoneKeyboard = PhoneKeyboard(vault.getAppearance(AppearanceKey.PHONE_KEYBOARD)) { vault.setAppearance(AppearanceKey.PHONE_KEYBOARD, it) }

    /**
     * [ms], or longer when the phone's accessibility settings ask for more time to act (TalkBack,
     * "Time to take action"), up to [most].
     */
    fun timeToAct(ms: Long, most: Long): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ms
        val manager = appContext.getSystemService(AccessibilityManager::class.java) ?: return ms
        val flags = AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT
        return manager.getRecommendedTimeoutMillis(ms.toInt(), flags).toLong().coerceIn(ms, most)
    }

    private val stack = mutableStateListOf<Route>(Route.Boot)
    val route: Route get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    /** True in the decoy vault: an empty gallery, and Settings that save nothing. */
    var decoy by mutableStateOf(false)
        private set

    /** What Settings → Appearance decides, as it is stored. */
    private var look by mutableStateOf(storedLook())
    /** The same as changed inside the decoy: lasts until the next lock, never stored. */
    private var decoyLook by mutableStateOf<ThemeSettings?>(null)
    val themeSettings: ThemeSettings get() = decoyLook ?: look

    /** What was picked in the decoy's Settings: kept until the next lock, so that nothing there jumps back, and never stored. */
    private val decoyPicks = HashMap<String, MutableState<*>>()

    /** The state of one setting for the Settings screens: [stored], or in the decoy what was picked there since it opened. */
    fun <T> setting(name: String, stored: () -> T): MutableState<T> {
        if (!decoy) return mutableStateOf(stored())
        @Suppress("UNCHECKED_CAST") // One name, one setting, one type.
        return decoyPicks.getOrPut(name) { mutableStateOf(stored()) } as MutableState<T>
    }

    /** Blocks or allows screenshots and recording of every screen, at once: for good, or in the decoy until the next lock. */
    fun blockCapture(blocked: Boolean) {
        ScreenCapture.apply(blocked)
        if (!decoy) vault.setScreenCaptureBlocked(blocked)
    }

    /** The same for the recent apps screen. */
    fun hideFromRecents(hide: Boolean) {
        RecentsVisibility.apply(appContext, hide)
        if (!decoy) vault.setHideFromRecents(hide)
    }

    /** Ends the decoy: what it changed for its own session goes back to what is stored. */
    private fun leaveDecoy() {
        if (decoy) {
            ScreenCapture.apply(vault.isScreenCaptureBlocked())
            RecentsVisibility.apply(appContext, vault.isHideFromRecents())
        }
        decoy = false
        decoyLook = null
        decoyPicks.clear()
    }

    /** A vault written by a pre-2.0 build, which cannot be opened. */
    var legacyVault by mutableStateOf(false)
        private set

    /** The stored vault can no longer be decrypted on this phone (Vault.isVaultKeysLost). */
    var keysLost by mutableStateOf(false)
        private set

    /** The vault's entries, kept here so the gallery does not reload when a viewer closes. */
    var media by mutableStateOf<List<MediaFile>>(emptyList())
        private set
    var mediaLoaded by mutableStateOf(false)
        private set

    /** Thumbnail Uris by path. They stay valid until the vault locks. */
    val thumbnails = mutableStateMapOf<String, Uri?>()

    /** Tab, column count, scroll and search of the gallery; a fresh one after every lock. */
    var gallery by mutableStateOf(newGallery())
        private set

    /** Set while the system file picker is open, so that trip out of the app does not start the timeout. */
    var pickerOpen = false

    private var lastTouch = SystemClock.elapsedRealtime()

    // ───────── Navigation ─────────

    fun start() {
        // A new UI over a process that still holds the key (the activity was recreated while the
        // app stayed alive): it starts at the lock screen, so the key must go too.
        if (vault.isVaultUnlocked()) vault.lock()
        when {
            // Before anything else: in this state no other vault function may be called.
            vault.isVaultKeysLost() -> keysLost = true
            vault.isVaultLegacyFormat() -> legacyVault = true
            vault.isFirstLaunch() || !vault.hasPin() -> reset(Route.Welcome)
            else -> reset(Route.Unlock)
        }
    }

    fun push(route: Route) {
        stack.add(route)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    private fun reset(route: Route) {
        // Added before the rest goes: the stack must never be empty, not even between two steps.
        stack.add(route)
        stack.removeRange(0, stack.lastIndex)
    }

    // ───────── Lock and unlock ─────────

    /** After a correct secret or biometric: into the real vault. */
    fun enterVault() {
        vault.clearSession()
        decoy = false
        touch()
        reset(Route.Gallery)
    }

    /** After the decoy secret: the vault is already locked; show the empty gallery. */
    fun enterDecoy() {
        // As after a real unlock: a "lock pending" mark left by a process that was killed with
        // the vault open would otherwise lock the decoy on its first return from another app,
        // which the real vault never does.
        vault.clearSession()
        decoy = true
        touch()
        reset(Route.Gallery)
    }

    /** Acts on the outcome of an unlock attempt. Returns true when the screen is being left. */
    fun handleUnlock(result: UnlockResult): Boolean = when (result) {
        UnlockResult.Success -> {
            sounds.play(Sound.Unlock)
            enterVault()
            true
        }
        UnlockResult.Decoy -> {
            sounds.play(Sound.Unlock)
            enterDecoy()
            true
        }
        UnlockResult.Wiped -> {
            // The erase-after-wrong-tries limit was reached: there is no vault any more.
            ScreenCapture.apply(vault.isScreenCaptureBlocked())
            forgetDecrypted()
            reset(Route.Welcome)
            true
        }
        is UnlockResult.WrongSecret, is UnlockResult.LockedOut -> false
    }

    /** Drops the key and everything decrypted, and goes back to the unlock screen. */
    fun lock() {
        vault.lock()
        vault.clearSession()
        forgetDecrypted()
        leaveDecoy()
        reset(Route.Unlock)
    }

    /** Onboarding is done: lock, so the first entry goes through the unlock screen like any other. */
    fun finishWelcome() {
        vault.setFirstLaunchComplete()
        vault.lock()
        reset(Route.Unlock)
    }

    /** The vault was erased from Settings (or the old-vault notice): start again. */
    fun afterWipe() {
        forgetDecrypted()
        legacyVault = false
        keysLost = false
        leaveDecoy()
        // An erased vault takes this choice with it.
        ScreenCapture.apply(vault.isScreenCaptureBlocked())
        reset(Route.Welcome)
    }

    /** How the lists are sorted and laid out is stored, but not from the decoy. */
    private fun newGallery() = GalleryUiState(vault::getAppearance) { key, value -> if (!decoy) vault.setAppearance(key, value) }

    private fun forgetDecrypted() {
        media = emptyList()
        mediaLoaded = false
        thumbnails.clear()
        gallery = newGallery()
        // Decoded bitmaps in Coil's memory cache are plaintext too.
        SingletonImageLoader.get(appContext).memoryCache?.clear()
    }

    // ───────── Auto-lock ─────────

    fun onBackground() {
        if (route.inVault && !pickerOpen && vault.getSessionTimeout() > 0) vault.markAppPaused()
    }

    fun onForeground() {
        if (!route.inVault) return
        if (vault.isSessionExpired()) lock() else vault.clearPausedFlag()
        touch()
    }

    /** Any touch inside the app, dialogs included. Restarts the idle countdown. */
    fun touch() {
        lastTouch = SystemClock.elapsedRealtime()
    }

    /** Milliseconds until the idle auto-lock is due; null when it does not apply right now. */
    fun idleRemaining(): Long? {
        if (!route.inVault) return null
        val idle = SystemClock.elapsedRealtime() - lastTouch
        // Choosing files in the system picker is still using Hida, so the timeout itself does
        // not run there. A picker left open and forgotten must not keep the vault open for ever,
        // though: it gets a longer allowance, in every auto-lock mode.
        if (pickerOpen) return PICKER_ALLOWANCE_MS - idle
        // An import or a move out counts one touch per file. A single large file can take longer
        // than the timeout, and a lock in the middle of it throws that file's work away.
        if (gallery.job != null) return null
        val timeout = vault.getSessionTimeout()
        if (timeout <= 0) return null
        return timeout - idle
    }

    // ───────── Media ─────────

    suspend fun reloadMedia() {
        if (decoy) {
            media = emptyList()
            mediaLoaded = true
            return
        }
        // "Vault is locked" here means an auto-lock raced the load; the lock has already
        // cleared the list.
        runCatching { vault.listMedia() }.onSuccess { media = it }
        mediaLoaded = true
    }

    /** Removes entries at once (optimistic delete, move out) before the next reload confirms. */
    fun dropMedia(paths: Set<String>) {
        media = media.filterNot { it.path in paths }
        paths.forEach { thumbnails.remove(it) }
    }

    // ───────── Appearance ─────────

    /** Changes the look to [next]: for good, or in the decoy until the next lock. */
    fun restyle(next: ThemeSettings) {
        if (decoy) {
            decoyLook = next
            return
        }
        val before = look
        look = next
        if (next.dynamicColor != before.dynamicColor) vault.setDynamicColorEnabled(next.dynamicColor)
        if (next.pureBlack != before.pureBlack) vault.setPureBlackEnabled(next.pureBlack)
        fun store(key: AppearanceKey, value: (ThemeSettings) -> Any) {
            if (value(next) != value(before)) vault.setAppearance(key, value(next).toString())
        }
        store(AppearanceKey.ACCENT) { it.accent.name }
        store(AppearanceKey.COLOR_STRENGTH) { it.strength.name }
        store(AppearanceKey.SYSTEM_FONT) { it.systemFont }
        store(AppearanceKey.BLUR) { it.blur }
        store(AppearanceKey.BAR_NAMES) { it.barNames }
        store(AppearanceKey.RIPPLE) { it.ripple }
        store(AppearanceKey.MOTION_BLUR) { it.motionBlur.name }
        store(AppearanceKey.TOUCH_FEEDBACK) { it.touch.name }
        if (next.mode != before.mode) {
            vault.setThemeMode(next.mode)
            // The system's per-app night mode follows, so the next launch's splash matches.
            // Never from the decoy, whose theme must not outlive its session.
            runCatching { applyAppNightMode(appContext, next.mode) }
        }
    }

    /** A name that is not known (stored by a later version) counts as never set. */
    private fun storedLook(): ThemeSettings {
        val plain = ThemeSettings()
        fun stored(key: AppearanceKey) = vault.getAppearance(key)
        return ThemeSettings(
            mode = vault.getThemeMode(),
            dynamicColor = vault.isDynamicColorEnabled(),
            accent = Accent.entries.firstOrNull { it.name == stored(AppearanceKey.ACCENT) } ?: plain.accent,
            strength = ColorStrength.entries.firstOrNull { it.name == stored(AppearanceKey.COLOR_STRENGTH) } ?: plain.strength,
            pureBlack = vault.isPureBlackEnabled(),
            systemFont = stored(AppearanceKey.SYSTEM_FONT)?.toBooleanStrictOrNull() ?: plain.systemFont,
            blur = stored(AppearanceKey.BLUR)?.toBooleanStrictOrNull() ?: plain.blur,
            barNames = stored(AppearanceKey.BAR_NAMES)?.toBooleanStrictOrNull() ?: plain.barNames,
            ripple = stored(AppearanceKey.RIPPLE)?.toBooleanStrictOrNull() ?: plain.ripple,
            motionBlur = MotionBlur.entries.firstOrNull { it.name == stored(AppearanceKey.MOTION_BLUR) } ?: plain.motionBlur,
            touch = TouchFeedback.entries.firstOrNull { it.name == stored(AppearanceKey.TOUCH_FEEDBACK) } ?: plain.touch,
        )
    }

    /** True when the unlock screen is the calculator, which turns with the phone like the real one. */
    fun calculatorUnlock(): Boolean =
        vault.getUnlockStyle() == app.hida.vault.core.UnlockStyle.CALCULATOR && vault.secretKind() != app.hida.vault.core.SecretKind.TEXT

    /** Launcher label of the disguise in use: the title of the biometric sheet, which must not name the vault. */
    fun disguiseLabel(): String = LauncherDisguiseBranding.displayNameForAlias(vault.getIconAlias())

    private companion object {
        /** How long the system file picker may stay open, untouched from Hida's side, before the vault locks. */
        const val PICKER_ALLOWANCE_MS = 10 * 60_000L
    }
}

val LocalApp = staticCompositionLocalOf<AppState> { error("AppState is provided by HidaRoot") }

// ───────────────────────── Sounds ─────────────────────────

enum class Sound(val resource: String) { Tap("tap"), Unlock("unlock"), Error("error") }

/**
 * The three short sounds (Settings → Sounds). They are looked up by name in res/raw, so the UI
 * compiles and runs silently until `tap`, `unlock` and `error` are added there.
 */
class Sounds(private val context: Context, private val vault: Vault) {
    private var pool: SoundPool? = null
    private val ids = HashMap<Sound, Int>()

    private fun ensureLoaded(): SoundPool? {
        pool?.let { return it }
        val created = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
        for (sound in Sound.entries) {
            val res = context.resources.getIdentifier(sound.resource, "raw", context.packageName)
            if (res != 0) ids[sound] = created.load(context, res, 1)
        }
        pool = created
        return created
    }

    /** Loads the sounds ahead of the first play; a no-op when sounds are off. */
    fun prime() {
        if (vault.isSoundEnabled()) ensureLoaded()
    }

    fun play(sound: Sound) {
        if (!vault.isSoundEnabled()) return
        val id = ids[sound] ?: ensureLoaded()?.let { ids[sound] } ?: return
        pool?.play(id, 1f, 1f, 1, 0, 1f)
    }
}
