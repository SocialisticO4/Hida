package app.hida.vault.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.hida.vault.ui.components.ConfirmDialog
import app.hida.vault.ui.components.DialogButton
import app.hida.vault.ui.components.DialogShell
import app.hida.vault.ui.components.DialogText
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.LocalUserActivity
import app.hida.vault.ui.components.ToastHost
import app.hida.vault.ui.components.navBarSpace
import app.hida.vault.ui.components.EffectBudget
import app.hida.vault.ui.components.GlassPolicy
import app.hida.vault.ui.components.LocalAppWindow
import app.hida.vault.ui.components.LocalBarMotion
import app.hida.vault.ui.components.LocalBarNames
import app.hida.vault.ui.components.LocalMotionBlur
import app.hida.vault.ui.components.LocalPhoneKeyboard
import app.hida.vault.ui.components.MeasurePhoneKeyboard
import app.hida.vault.ui.components.currentWindow
import app.hida.vault.ui.components.LocalWave
import app.hida.vault.ui.components.rememberWave
import app.hida.vault.ui.components.rememberBarMotion
import app.hida.vault.ui.components.predictiveBack
import app.hida.vault.ui.components.rememberBackSwipe
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.nav.Route
import app.hida.vault.ui.nav.inVault
import app.hida.vault.ui.nav.isBlack
import app.hida.vault.ui.nav.rotates
import app.hida.vault.ui.screens.gallery.GalleryScreen
import app.hida.vault.ui.screens.gallery.UndoBarSpace
import app.hida.vault.ui.screens.settings.SettingsScreen
import app.hida.vault.ui.screens.unlock.UnlockScreen
import app.hida.vault.ui.screens.viewer.AudioPlayerScreen
import app.hida.vault.ui.screens.viewer.DocumentScreen
import app.hida.vault.ui.screens.viewer.PhotoViewerScreen
import app.hida.vault.ui.screens.viewer.VideoPlayerScreen
import app.hida.vault.ui.screens.welcome.WelcomeScreen
import app.hida.vault.ui.theme.HidaTheme
import app.hida.vault.ui.theme.ViewerColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The activity behind a Compose context. Biometric prompts need it. */
fun Context.findActivity(): FragmentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is FragmentActivity) return current
        current = current.baseContext
    }
    return null
}

/**
 * The whole UI: theme, navigation and the lock state machine. `MainActivity` calls it from
 * `setContent`.
 */
@Composable
fun HidaRoot() {
    val context = LocalContext.current
    // Started before the first frame, so the first thing drawn is already the lock screen (or
    // first run), on the colour the window opened with.
    val app = remember { AppState(context).also { it.start() } }

    // Leaving and returning to the app: the background half of auto-lock.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, app) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> app.onBackground()
                Lifecycle.Event.ON_START -> app.onForeground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val route = app.route
    val inVault = route.inVault

    // The foreground half: no touch for the whole timeout locks. The loop looks again every
    // second, so a touch costs one timestamp, not a restarted timer. It must not sleep until the countdown is
    // due: what is due changes meanwhile, when the file picker closes or a shorter timeout is chosen.
    LaunchedEffect(app, inVault) {
        if (!inVault) return@LaunchedEffect
        while (true) {
            val remaining = app.idleRemaining()
            when {
                remaining == null -> delay(1000) // "when phone locks": nothing to count down
                remaining <= 0 -> {
                    app.lock()
                    return@LaunchedEffect
                }
                else -> delay(remaining.coerceAtMost(1_000))
            }
        }
    }

    // Tells the screen-off receiver whether a vault screen is in front.
    LaunchedEffect(app, inVault) { app.vault.setVaultUnlockedRouteActive(inVault) }

    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity) {
        EffectBudget.watch(activity?.window)
        onDispose { EffectBudget.watch(null) }
    }
    // The calculator turns with the phone like the real one; the other lock screens stay upright.
    val calculatorUnlock = remember(route) { route is Route.Unlock && app.calculatorUnlock() }
    val rotates = route.rotates || calculatorUnlock
    LaunchedEffect(activity, rotates) {
        activity?.requestedOrientation =
            if (rotates) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    // Asked on quiet screens only: never on the calculator, and not over a video.
    val window = currentWindow()
    MeasurePhoneKeyboard(app.phoneKeyboard, activity, window, wanted = route is Route.Welcome || route is Route.Gallery || route is Route.Settings)

    val look = app.themeSettings
    SideEffect { GlassPolicy.wanted = look.blur }
    // One wave a session, like the lens: a lock leaves still water.
    val wave = rememberWave(app.gallery) { app.themeSettings.ripple }
    val latestWave by rememberUpdatedState(wave)
    HidaTheme(settings = look, lightBars = route.isBlack || app.gallery.immersive) {
        CompositionLocalProvider(
            LocalApp provides app,
            // The gallery's state is a new one after every lock, and so is the lens.
            LocalBarMotion provides rememberBarMotion(app.gallery),
            LocalBarNames provides look.barNames,
            LocalWave provides wave,
            // Work for the GPU in every frame of a scroll, so only where the glass is affordable too.
            LocalMotionBlur provides if (GlassPolicy.able) look.motionBlur.strength else 0f,
            LocalUserActivity provides app::touch,
            LocalPhoneKeyboard provides app.phoneKeyboard,
            LocalAppWindow provides window,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (route.isBlack) ViewerColors.bg else MaterialTheme.colorScheme.background)
                    // Sees every touch before the screens do, and consumes none of them.
                    .pointerInput(app) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                latestWave.touchedAt = event.changes.first().position
                                app.touch()
                            }
                        }
                    },
            ) {
                val back = rememberBackSwipe(enabled = app.canGoBack, onBack = app::back)

                val motion = MaterialTheme.motionScheme
                AnimatedContent(
                    targetState = route,
                    modifier = Modifier.predictiveBack(back),
                    transitionSpec = {
                        // Lock and unlock cut straight over: nothing of the vault lingers on screen
                        // and the unlock screen, seen many times a day, never animates in.
                        if (targetState is Route.Unlock || initialState is Route.Unlock || initialState is Route.Boot ||
                            targetState is Route.Welcome
                        ) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else if ((initialState is Route.Gallery && targetState is Route.Settings) ||
                            (initialState is Route.Settings && targetState is Route.Gallery)
                        ) {
                            // Both pages draw the floating bar in the same place: the new page
                            // fades in over the old one, so the bar never blinks.
                            fadeIn(tween(200)) togetherWith fadeOut(tween(1, delayMillis = 200))
                        } else {
                            fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                        }
                    },
                    label = "screen",
                ) { screen ->
                    when (screen) {
                        Route.Boot -> Box(Modifier.fillMaxSize())
                        Route.Welcome -> WelcomeScreen()
                        Route.Unlock -> UnlockScreen()
                        Route.Gallery -> GalleryScreen()
                        Route.Settings -> SettingsScreen()
                        is Route.Photo -> PhotoViewerScreen(screen)
                        is Route.Video -> VideoPlayerScreen(screen.path)
                        is Route.Audio -> AudioPlayerScreen(screen.path)
                        is Route.Document -> DocumentScreen(screen.path)
                    }
                }

                LegacyVaultNotice(app)
                LostKeysNotice(app)
                // Toasts rise above the floating bar where a screen draws one.
                val barShown = (route is Route.Gallery && !app.gallery.immersive) || route is Route.Settings
                // It may not cover the Undo of a deletion either.
                val undoShown = route is Route.Gallery && app.gallery.pendingDelete != null
                ToastHost(app.toaster, (if (barShown) navBarSpace() else 0.dp) + (if (undoShown) UndoBarSpace else 0.dp))
            }
        }
    }
}

/**
 * A vault from a pre-2.0 build cannot be opened by this version. The user can leave the app to rescue
 * files with the old version first.
 */
@Composable
private fun LegacyVaultNotice(app: AppState) {
    if (!app.legacyVault) return
    UnopenableVaultNotice(
        app,
        reason = "It was made by an old version of Hida, and its lock can’t be brought up to date. To go on " +
            "you need to start a new vault, which deletes the files in the old one. If you still need " +
            "them, close Hida now and move them out with the old version first.",
        deleteVault = { app.vault.wipeVault() },
    )
}

/**
 * Hida's data was kept through an uninstall, but the phone deleted the keys with the app, as some do, so the
 * files can never be decrypted.
 */
@Composable
private fun LostKeysNotice(app: AppState) {
    if (!app.keysLost) return
    UnopenableVaultNotice(
        app,
        reason = "The keys that unlock it are no longer on this phone. That can happen when the app is removed and " +
            "installed again, even if its data was kept. Without them the files can’t be read, with any PIN. " +
            "If you didn’t reinstall the app, close it and open it again before you delete anything.",
        deleteVault = { app.vault.resetLostVault() },
    )
}

/**
 * Shown instead of the app, with the [reason]. It cannot be dismissed; nothing is deleted until the button is
 * pressed and the question after it is confirmed, and leaving the app leaves everything as it is.
 */
@Composable
private fun UnopenableVaultNotice(app: AppState, reason: String, deleteVault: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    DialogShell(
        onDismiss = {},
        title = "This vault can’t be opened",
        icon = HidaIcons.Warning,
        iconTint = MaterialTheme.colorScheme.error,
        dismissable = false,
        buttons = { DialogButton("Delete and start new", onClick = { confirm = true }, destructive = true) },
    ) {
        DialogText(reason + if (failed) "\n\nCouldn’t start a new vault. Try again." else "")
    }
    if (confirm) {
        ConfirmDialog(
            icon = HidaIcons.DeleteForever,
            title = "Delete the old vault?",
            body = "Every file in it is deleted so a new vault can be set up. This cannot be undone.",
            confirmLabel = "Delete",
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                scope.launch {
                    val done = runCatching { deleteVault() }
                    if (done.isSuccess) app.afterWipe() else failed = true
                }
            },
        )
    }
}
