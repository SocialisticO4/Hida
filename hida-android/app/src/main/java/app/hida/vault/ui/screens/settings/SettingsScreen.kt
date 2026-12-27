package app.hida.vault.ui.screens.settings

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.ui.graphics.toArgb
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import app.hida.vault.BuildConfig
import app.hida.vault.ScreenCapture
import app.hida.vault.core.BiometricPromptText
import app.hida.vault.core.BiometricResult
import app.hida.vault.core.SecretKind
import app.hida.vault.core.ThemeMode
import app.hida.vault.core.UnlockStyle
import app.hida.vault.core.Vault
import app.hida.vault.disguise.IconAliasSwitcher
import app.hida.vault.disguise.LauncherDisguiseBranding
import app.hida.vault.ui.components.ConfirmDialog
import app.hida.vault.ui.components.DECOY_MIN
import app.hida.vault.ui.components.PIN_MIN
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.PullHeader
import app.hida.vault.ui.components.rememberPullHeader
import app.hida.vault.ui.components.scrollEdge
import app.hida.vault.ui.theme.IconHue
import app.hida.vault.ui.components.FloatingNavBar
import app.hida.vault.ui.components.NavItem
import app.hida.vault.ui.components.LocalWave
import app.hida.vault.ui.components.behindGlass
import app.hida.vault.ui.components.scrollBlur
import app.hida.vault.ui.components.wavy
import app.hida.vault.ui.components.navBarSpace
import app.hida.vault.ui.components.rememberGlassBackdrop
import app.hida.vault.ui.components.sectionSwipe
import app.hida.vault.ui.components.RowIcon
import app.hida.vault.ui.components.SegmentedGroup
import app.hida.vault.ui.components.SettingRow
import app.hida.vault.ui.components.SwitchPageRow
import app.hida.vault.ui.components.predictiveBack
import app.hida.vault.ui.components.rememberBackSwipe
import app.hida.vault.ui.findActivity
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.screens.gallery.GalleryTab
import app.hida.vault.ui.theme.GroupGap
import app.hida.vault.ui.theme.ScreenMargin
import app.hida.vault.ui.theme.rememberHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Auto-lock choices, in milliseconds. */
internal val TIMEOUTS = listOf(
    30_000L to "30 seconds",
    60_000L to "1 minute",
    120_000L to "2 minutes",
    300_000L to "5 minutes",
    600_000L to "10 minutes",
    Vault.SESSION_TIMEOUT_LOCK_ON_DEVICE to "When the phone locks",
)

/** The name of a time to lock. One that is not on the list (from another version) still says what it is. */
internal fun timeoutLabel(ms: Long): String = TIMEOUTS.firstOrNull { it.first == ms }?.second ?: run {
    val minutes = ms / 60_000
    if (ms % 60_000 == 0L) "$minutes minutes" else "${ms / 1000} seconds"
}

internal val ERASE_AFTER = listOf(0 to "Off", 5 to "After 5 wrong tries", 10 to "After 10 wrong tries", 20 to "After 20 wrong tries")

internal val THEMES = listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark")

/** The detail pages under the main list. */
internal enum class Page { Main, ChangeSecret, Decoy, UnlockStyle, AutoLock, EraseAfter, Internet, Appearance, AppIcon, About, Licences, CalculatorHelp, Privacy,
    Biometric, BlockCapture, HideRecents, Sounds, PureBlack, Blur, TabNames, Ripple, PhoneFont;
    val depth: Int get() = when (this) {
        Main -> 0
        Licences, CalculatorHelp, Privacy, PureBlack, Blur, TabNames, Ripple, PhoneFont -> 2
        else -> 1
    }

    /** The bottom bar stays over the list, and over the pages that decide how it looks. */
    val hasBar: Boolean get() = this == Main || this == Appearance || this == Blur || this == TabNames
}

/**
 * The launcher art of a disguise, for the App icon row and picker. The alias list and the
 * resource lookup are the platform's (`disguise/`), so the picker can never drift from the
 * manifest.
 */
@Composable
internal fun rememberDisguiseIcon(alias: String): ImageBitmap? {
    val context = LocalContext.current
    val density = LocalDensity.current
    val size = with(density) { 48.dp.roundToPx() }
    val line = with(density) { 1.dp.toPx() }
    val edge = MaterialTheme.colorScheme.outlineVariant.toArgb()
    return remember(alias, size, edge) { loadDisguiseIcon(context, alias, size, edge, line) }
}

/**
 * The launcher art, cut to the phone's own icon shape, with a hairline along that shape: a white icon
 * would otherwise have no edge on a light card. The shape differs by phone (a circle, a squircle).
 */
private fun loadDisguiseIcon(context: Context, alias: String, size: Int, edge: Int, line: Float): ImageBitmap? = runCatching {
    val id = LauncherDisguiseBranding.launcherIconResId(context.resources, context.packageName, alias)
    val art = ContextCompat.getDrawable(context, id) ?: return@runCatching null
    val bitmap = art.toBitmap(size, size)
    if (art is AdaptiveIconDrawable) {
        art.setBounds(0, 0, size, size)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = line * 2 // half of it falls outside the picture's shape and is cut off below
            color = edge
        }
        Canvas(bitmap).apply {
            clipPath(art.iconMask)
            drawPath(art.iconMask, pen)
        }
    }
    bitmap.asImageBitmap()
}.getOrNull()

/**
 * Settings: one line per setting in segmented groups, each choice on its own detail page.
 *
 * In the decoy every control looks and moves as it does in the real vault, but nothing is saved
 * and no vault setter is called; the rows about the secrets are not shown at all,
 * because "Decoy PIN" would give the second vault away.
 */
@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
fun SettingsScreen() {
    val app = LocalApp.current
    val vault = app.vault
    val decoy = app.decoy
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val toaster = app.toaster

    var unlockStyle by remember { app.setting("unlockStyle") { vault.getUnlockStyle() } }
    var timeout by remember { app.setting("timeout") { vault.getSessionTimeout() } }
    var biometricOn by remember { app.setting("biometric") { vault.isBiometricEnabled() && vault.isBiometricUnlockEnrolled() } }
    var soundOn by remember { app.setting("sound") { vault.isSoundEnabled() } }
    var hideRecents by remember { app.setting("hideRecents") { vault.isHideFromRecents() } }
    var internetOn by remember { app.setting("internet") { vault.isInternetAllowed() } }
    var alias by remember { app.setting("alias") { IconAliasSwitcher.normalizeAlias(vault.getIconAlias()) } }
    var hasDecoy by remember { mutableStateOf(!decoy && vault.hasDecoySecret()) }
    var eraseAfter by remember { mutableIntStateOf(if (decoy) 0 else vault.getWipeAfterFailedAttempts()) }
    val secretKind = remember { vault.secretKind() }
    val secretNoun = if (secretKind == SecretKind.TEXT) "passphrase" else "PIN"
    var confirmErase by remember { mutableStateOf(false) }
    // A passphrase can't be typed on the calculator, so it always has a screen of its own.
    val calculatorUnlock = unlockStyle == UnlockStyle.CALCULATOR && secretKind != SecretKind.TEXT

    // A pref that says "on" while the Keystore key is gone would show a fingerprint button that
    // cannot unlock: bring the pref back in line.
    LaunchedEffect(Unit) {
        if (!decoy && vault.isBiometricEnabled() && !vault.isBiometricUnlockEnrolled()) vault.setBiometricEnabled(false)
    }

    // The page stack: Main, a detail page, and (under About) Licences.
    val pages = remember { mutableStateListOf(Page.Main) }
    val page = pages.last()
    val open: (Page) -> Unit = { pages.add(it) }
    val close: () -> Unit = { if (pages.size > 1) pages.removeAt(pages.lastIndex) }
    val back = rememberBackSwipe(enabled = pages.size > 1, onBack = close)

    // The floating bar, drawn here as the gallery draws it there: with the same lens (LocalBarMotion), so the two
    // pages read as one bar.
    val settingsSlot = GalleryTab.entries.size
    val backdrop = rememberGlassBackdrop()
    val wave = LocalWave.current
    var toTop by remember { mutableIntStateOf(0) }
    fun onBarSelect(index: Int) {
        when {
            index != settingsSlot -> {
                app.gallery.tab = GalleryTab.entries[index]
                app.back()
            }
            page == Page.Main -> toTop++
            else -> close()
        }
    }
    // Kept here, above the page switch, so coming back from a detail page lands where the list was.
    val mainScroll = rememberScrollState()
    // The same for Appearance, which has pages under it; it starts at its top each time it is opened from the list.
    var lookScroll by remember { mutableStateOf(ScrollState(0)) }

    fun toggleBiometric() {
        val next = !biometricOn
        if (decoy) {
            biometricOn = next
            return
        }
        if (!next) {
            vault.setBiometricEnabled(false)
            biometricOn = false
            return
        }
        val activity = context.findActivity() ?: return
        scope.launch {
            val result = vault.enrollBiometric(activity, BiometricPromptText(title = app.disguiseLabel(), subtitle = "Confirm it’s you"))
            when (result) {
                BiometricResult.Success -> {
                    vault.setBiometricEnabled(true)
                    biometricOn = true
                    haptics.confirm()
                    // Nothing on the calculator gives it away, so it is said here.
                    if (calculatorUnlock) toaster.show("On. Hold = on the calculator to use it.")
                }
                BiometricResult.Cancelled -> Unit
                BiometricResult.NotAvailable, BiometricResult.NotEnrolled ->
                    toaster.show("Add a fingerprint or face in your phone’s settings first")
                else -> {
                    haptics.error()
                    toaster.show("Couldn’t turn on biometric unlock. Try again.")
                }
            }
        }
    }

    fun hideFromRecents(hide: Boolean) {
        hideRecents = hide
        app.hideFromRecents(hide)
    }

    fun switchSounds(on: Boolean) {
        soundOn = on
        if (!decoy) vault.setSoundEnabled(on)
    }

    val motion = MaterialTheme.motionScheme
    Box(Modifier.fillMaxSize()) {
    AnimatedContent(
        targetState = page,
        modifier = Modifier.behindGlass(backdrop).wavy().background(MaterialTheme.colorScheme.background).predictiveBack(back),
        transitionSpec = {
            val towardDetail = targetState.depth > initialState.depth
            // The page moves on the theme's spatial spring; the cross-fade is timed.
            (slideInHorizontally(motion.defaultSpatialSpec()) { if (towardDetail) it / 4 else -it / 4 } + fadeIn(motion.defaultEffectsSpec())) togetherWith
                (slideOutHorizontally(motion.defaultSpatialSpec()) { if (towardDetail) -it / 4 else it / 4 } + fadeOut(motion.fastEffectsSpec()))
        },
        label = "settings",
    ) { current ->
        when (current) {
            Page.Main -> MainPage(
                decoy = decoy,
                secretNoun = secretNoun,
                secretKind = secretKind,
                hasDecoy = hasDecoy,
                eraseAfter = eraseAfter,
                unlockStyle = unlockStyle,
                timeout = timeout,
                biometricOn = biometricOn,
                onBiometric = ::toggleBiometric,
                alias = alias,
                internetOn = internetOn,
                onBlockCapture = app::blockCapture,
                hideRecents = hideRecents,
                onHideRecents = ::hideFromRecents,
                soundOn = soundOn,
                onSound = ::switchSounds,
                onOpen = {
                    if (it == Page.Appearance) lookScroll = ScrollState(0)
                    open(it)
                },
                onErase = { confirmErase = true },
                scroll = mainScroll,
                toTop = toTop,
                // The last place in the bar: a swipe goes back to the section before it, which is another page.
                onSwipeBack = { onBarSelect(settingsSlot - 1) },
            )
            Page.ChangeSecret -> SecretPage(
                title = "Change $secretNoun",
                intro = "If you forget it, nobody can open the vault. There is no\u00A0reset.",
                minLength = PIN_MIN,
                allowPassphrase = true,
                confirmTwice = true,
                startWithPassphrase = secretKind == SecretKind.TEXT,
                onBack = close,
                onSubmit = { secret ->
                    when {
                        // A secret equal to the decoy could never open the real vault again.
                        vault.matchesDecoySecret(secret) -> "That is your decoy PIN. Choose a different one."
                        !runCatching { vault.changeSecret(secret) }.getOrDefault(false) -> "Couldn’t change it. Try again."
                        else -> {
                            val hadBiometric = biometricOn
                            // Changing the secret removes the biometric key.
                            biometricOn = false
                            close()
                            haptics.confirm()
                            toaster.show(if (hadBiometric) "Changed. Turn biometric unlock on again to keep using it." else "Changed")
                            null
                        }
                    }
                },
            )
            Page.Decoy -> SecretPage(
                title = "Decoy PIN",
                intro = "Entering this PIN opens an empty vault instead of yours. Use it if someone makes you unlock Hida.",
                minLength = DECOY_MIN,
                allowPassphrase = false,
                confirmTwice = false,
                onBack = close,
                onRemove = if (hasDecoy) ({
                    scope.launch {
                        vault.removeDecoySecret()
                        hasDecoy = false
                        close()
                        toaster.show("Decoy PIN removed")
                    }
                }) else null,
                onSubmit = { secret ->
                    when {
                        // A decoy equal to the real secret would lock the owner out of the real vault.
                        vault.isVaultSecret(secret) -> "That is your real $secretNoun. Choose a different one."
                        !vault.setDecoySecret(secret) -> "Couldn’t save it. Try again."
                        else -> {
                            hasDecoy = true
                            close()
                            haptics.confirm()
                            toaster.show("Decoy PIN saved")
                            null
                        }
                    }
                },
            )
            Page.UnlockStyle -> UnlockStylePage(unlockStyle, secretKind, decoy, onBack = close) {
                unlockStyle = it
                if (!decoy) vault.setUnlockStyle(it)
            }
            Page.AutoLock -> AutoLockPage(timeout, onBack = close) {
                timeout = it
                if (!decoy) vault.setSessionTimeout(it)
            }
            Page.EraseAfter -> EraseAfterPage(
                eraseAfter, secretNoun,
                calculatorUnlock = calculatorUnlock,
                onBack = close,
            ) { tries ->
                // The row is not shown in the decoy; should it ever be, nothing is stored from there.
                eraseAfter = if (decoy) tries else vault.setWipeAfterFailedAttempts(tries)
            }
            Page.Internet -> InternetPage(internetOn, onBack = close) { on ->
                internetOn = on
                if (!decoy) vault.setInternetAllowed(on)
            }
            Page.Appearance -> AppearancePage(app.themeSettings, onBack = close, onOpen = open, onChange = app::restyle, scroll = lookScroll)
            Page.Biometric -> BiometricPage(biometricOn, calculatorUnlock, onBack = close) { toggleBiometric() }
            Page.BlockCapture -> BlockCapturePage(ScreenCapture.blocked, onBack = close, onChange = app::blockCapture)
            Page.HideRecents -> HideRecentsPage(hideRecents, onBack = close, onChange = ::hideFromRecents)
            Page.Sounds -> SoundsPage(soundOn, onBack = close, onChange = ::switchSounds)
            Page.PureBlack -> PureBlackPage(app.themeSettings, onBack = close, onChange = app::restyle)
            Page.Blur -> BlurPage(app.themeSettings, onBack = close, onChange = app::restyle)
            Page.TabNames -> TabNamesPage(app.themeSettings, onBack = close, onChange = app::restyle)
            Page.Ripple -> RipplePage(app.themeSettings, onBack = close, onChange = app::restyle)
            Page.PhoneFont -> PhoneFontPage(app.themeSettings, onBack = close, onChange = app::restyle)
            Page.AppIcon -> AppIconPage(alias, onBack = close) { picked ->
                if (picked == alias) return@AppIconPage
                alias = picked
                wave?.start()
                // Changing the launcher tile from the decoy would show up in the real vault.
                if (!decoy) scope.launch {
                    // Some launchers restart the task when the alias changes; let the tap settle first.
                    delay(250)
                    runCatching { IconAliasSwitcher.applyIconAlias(context, picked) }
                    toaster.show("Changed. Find the new icon in your app list.")
                }
            }
            Page.About -> AboutPage(
                // In the decoy a "passphrase" would say that the PIN just typed is not the real secret.
                secretNoun = if (decoy) "PIN" else secretNoun,
                onBack = close, onLicences = { open(Page.Licences) },
                onHelp = { open(Page.CalculatorHelp) }, onPrivacy = { open(Page.Privacy) },
            )
            Page.CalculatorHelp -> TextPage("Calculator help", CalculatorHelp, onBack = close)
            Page.Privacy -> TextPage("Privacy", PrivacyText, onBack = close)
            Page.Licences -> LicencesPage(onBack = close)
        }
    }
    AnimatedVisibility(
        page.hasBar, Modifier.align(Alignment.BottomCenter),
        enter = fadeIn(motion.defaultEffectsSpec()), exit = fadeOut(motion.fastEffectsSpec()),
    ) {
        FloatingNavBar(items = BarItems, current = settingsSlot, onSelect = ::onBarSelect, backdrop = backdrop, frosted = true)
    }
    }

    if (confirmErase) {
        ConfirmDialog(
            icon = HidaIcons.DeleteForever,
            title = "Erase vault?",
            body = "Every file in the vault is deleted and your $secretNoun is removed. This cannot be undone.",
            confirmLabel = "Erase",
            onDismiss = { confirmErase = false },
            onConfirm = {
                confirmErase = false
                toaster.show("Vault erased")
                if (decoy) {
                    // Nothing is erased in the decoy, and it must not lead to setting up a new
                    // vault over the real one: it just locks.
                    app.lock()
                } else {
                    scope.launch {
                        try {
                            vault.wipeVault()
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                        }
                        app.afterWipe()
                    }
                }
            },
        )
    }
}

@Composable
private fun MainPage(
    decoy: Boolean,
    secretNoun: String,
    secretKind: SecretKind,
    hasDecoy: Boolean,
    eraseAfter: Int,
    unlockStyle: UnlockStyle,
    timeout: Long,
    biometricOn: Boolean,
    onBiometric: () -> Unit,
    alias: String,
    internetOn: Boolean,
    onBlockCapture: (Boolean) -> Unit,
    hideRecents: Boolean,
    onHideRecents: (Boolean) -> Unit,
    soundOn: Boolean,
    onSound: (Boolean) -> Unit,
    onOpen: (Page) -> Unit,
    onErase: () -> Unit,
    scroll: ScrollState,
    toTop: Int,
    onSwipeBack: () -> Unit,
) {
    val app = LocalApp.current
    // A second tap on Settings in the bar returns to the top.
    LaunchedEffect(toTop) { if (toTop > 0) scroll.animateScrollTo(0) }
    val disguiseName = LauncherDisguiseBranding.displayNameForAlias(alias)
    val disguiseIcon = rememberDisguiseIcon(alias)
    // In the decoy a "passphrase" would say that the PIN just typed is not the real secret.
    val styleLabel = if (secretKind == SecretKind.TEXT) (if (decoy) "Keyboard" else "Passphrase") else if (unlockStyle == UnlockStyle.KEYPAD) "Keypad" else "Calculator"

    SettingsPage(
        // The bar says where this is.
        "Settings", onBack = null, named = false, scroll = scroll, bottomBar = true,
        listModifier = Modifier.sectionSwipe(enabled = true, previous = true, next = false) {
            onSwipeBack()
            false
        },
    ) {
        VaultCard(timeout, onAutoLock = { onOpen(Page.AutoLock) })
        SegmentedGroup(title = "Security") {
            if (!decoy) {
                item { SettingRow(it, HidaIcons.Password, "Change $secretNoun", { onOpen(Page.ChangeSecret) }, hue = IconHue.Blue, opens = true) }
                item { SettingRow(it, HidaIcons.TheaterComedy, "Decoy PIN", { onOpen(Page.Decoy) }, hue = IconHue.Pink, value = if (hasDecoy) "On" else "Off") }
            }
            item {
                SettingRow(
                    it, if (unlockStyle == UnlockStyle.KEYPAD || secretKind == SecretKind.TEXT) HidaIcons.Dialpad else HidaIcons.Calculate,
                    "Unlock screen", { onOpen(Page.UnlockStyle) }, value = styleLabel, hue = IconHue.Violet,
                )
            }
            item {
                SettingRow(
                    it, HidaIcons.LockClock, "Auto-lock", { onOpen(Page.AutoLock) },
                    value = shortTimeout(timeoutLabel(timeout)),
                    hue = IconHue.Orange,
                )
            }
            item { SwitchPageRow(it, HidaIcons.Fingerprint, "Biometric unlock", biometricOn, { onBiometric() }, { onOpen(Page.Biometric) }, hue = IconHue.Green) }
            if (!decoy) {
                item {
                    SettingRow(
                        it, HidaIcons.AutoDelete, "Erase after wrong tries", { onOpen(Page.EraseAfter) },
                        value = if (eraseAfter > 0) "$eraseAfter tries" else "Off", hue = IconHue.Red,
                    )
                }
            }
        }
        SegmentedGroup(title = "Privacy") {
            item {
                SettingRow(
                    it, HidaIcons.Apps, "App icon", { onOpen(Page.AppIcon) }, value = disguiseName,
                    leading = {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                            if (disguiseIcon != null) Image(disguiseIcon, null, Modifier.size(32.dp)) else RowIcon(HidaIcons.Apps, IconHue.Pink)
                        }
                    },
                )
            }
            item { SwitchPageRow(it, HidaIcons.Screenshot, "Block screenshots", ScreenCapture.blocked, onBlockCapture, { onOpen(Page.BlockCapture) }, hue = IconHue.Orange) }
            item { SwitchPageRow(it, HidaIcons.VisibilityOff, "Hide from recent apps", hideRecents, onHideRecents, { onOpen(Page.HideRecents) }, hue = IconHue.Teal) }
            item { SettingRow(it, HidaIcons.Internet, "Internet", { onOpen(Page.Internet) }, value = if (internetOn) "On" else "Off", hue = IconHue.Blue) }
        }
        SegmentedGroup(title = "Look and sound") {
            item {
                SettingRow(
                    it, HidaIcons.Palette, "Appearance", { onOpen(Page.Appearance) },
                    value = THEMES.first { t -> t.first == app.themeSettings.mode }.second, hue = IconHue.Pink,
                )
            }
            item { SwitchPageRow(it, soundIcon(soundOn), "Sounds", soundOn, onSound, { onOpen(Page.Sounds) }, hue = IconHue.Green) }
        }
        SegmentedGroup {
            item {
                SettingRow(
                    it, HidaIcons.DeleteForever, "Erase vault", onErase,
                    hue = IconHue.Red, titleColor = MaterialTheme.colorScheme.error,
                )
            }
        }
        SegmentedGroup {
            item { SettingRow(it, HidaIcons.Info, "About", { onOpen(Page.About) }, hue = IconHue.Blue, value = "v${BuildConfig.VERSION_NAME}") }
        }
    }
}

/** The same destinations the gallery's bar shows: its sections, then Settings. */
private val BarItems = GalleryTab.entries.map { NavItem(it.title, it.icon) } +
    NavItem("Settings", HidaIcons.NavSettings)

private fun shortTimeout(label: String): String = when (label) {
    "When the phone locks" -> "Phone locks"
    else -> label.replace(" seconds", " s").replace(" minutes", " min").replace(" minute", " min")
}

/**
 * The frame of every Settings page: its [PullHeader], then the groups, [GroupGap] apart, clear of the
 * floating bar and the gesture bar.
 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: (() -> Unit)?,
    /** Off for a page whose name the bottom bar shows already. */
    named: Boolean = true,
    scroll: ScrollState = rememberScrollState(),
    bottomBar: Boolean = false,
    listModifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val header = rememberPullHeader()
    val density = LocalDensity.current
    val navInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    val bottom: Dp = (if (bottomBar) navBarSpace() else navInset) + 24.dp
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Horizontal))
            .nestedScroll(header.connection),
    ) {
        val fill = MaterialTheme.colorScheme.background
        PullHeader(
            title, header, named = named,
            // Over the page, whose rows pass under it into a soft edge.
            modifier = Modifier.zIndex(1f).scrollEdge(fill) { depth -> (scroll.value / depth).coerceIn(0f, 1f) },
            onBack = onBack,
            actions = actions,
        )
        Column(
            listModifier
                .fillMaxSize()
                .scrollBlur()
                .verticalScroll(scroll)
                .padding(start = ScreenMargin, end = ScreenMargin, top = 8.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(GroupGap),
            content = content,
        )
    }
}

/** Centred small print at the foot of a page. */
@Composable
internal fun FootNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    )
}
