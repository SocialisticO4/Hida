package app.hida.vault.ui.components

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import app.hida.vault.ui.theme.balanced
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.hida.vault.ScreenCapture
import app.hida.vault.ui.theme.rememberHaptics
import kotlinx.coroutines.delay

/**
 * Called on every touch inside a dialog. Dialogs are separate windows, so the root's touch
 * watcher never sees them; without this, typing a new PIN for longer than the auto-lock timeout
 * would lock the vault mid-dialog. HidaRoot provides the real callback.
 */
val LocalUserActivity = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * Every dialog, sheet, popup and menu is its own window, so each must ask for a secure window
 * itself. Read while composing, so an open one follows Settings > Block screenshots at once.
 */
val SecurePolicy: SecureFlagPolicy
    get() = if (ScreenCapture.blocked) SecureFlagPolicy.SecureOn else SecureFlagPolicy.SecureOff

/**
 * The one dialog shell: Material 3's dialog surface (28 dp corners, surfaceContainerHigh), an
 * optional icon over a centred title, the body, and text buttons at the end. A secure window.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun DialogShell(
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.secondary,
    dismissable: Boolean = true,
    maxWidth: Dp = 400.dp,
    buttons: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val onActivity = LocalUserActivity.current
    Dialog(
        onDismissRequest = { if (dismissable) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = dismissable,
            dismissOnClickOutside = dismissable,
            usePlatformDefaultWidth = false,
            securePolicy = SecurePolicy,
        ),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = modifier
                .padding(horizontal = 24.dp, vertical = 24.dp)
                .widthIn(max = maxWidth)
                .fillMaxWidth()
                .pointerInput(onActivity) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            onActivity()
                        }
                    }
                },
        ) {
            Column(Modifier.padding(vertical = 24.dp)) {
                // Only the words scroll, where the text is large or the screen low; the buttons under them never leave it.
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                    if (icon != null) {
                        Icon(icon, null, Modifier.align(Alignment.CenterHorizontally).size(24.dp), tint = iconTint)
                    }
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmallEmphasized.balanced(),
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = if (icon != null) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (icon != null) 16.dp else 0.dp, bottom = 16.dp)
                            .semantics { heading() },
                    )
                    content()
                }
                if (buttons != null) {
                    // Wraps, so long labels at a large font size stack instead of running off the dialog.
                    FlowRow(
                        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) { buttons() }
                }
            }
        }
    }
}

/** A dialog's text button, with the tap click (the heavy one for a destructive confirm). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DialogButton(label: String, onClick: () -> Unit, enabled: Boolean = true, destructive: Boolean = false) {
    val haptics = rememberHaptics()
    TextButton(
        onClick = {
            if (destructive) haptics.heavy() else haptics.press()
            onClick()
        },
        shapes = ButtonDefaults.shapes(),
        enabled = enabled,
    ) {
        Text(label, color = if (destructive && enabled) MaterialTheme.colorScheme.error else Color.Unspecified)
    }
}

/** The body text of a dialog. */
@Composable
fun DialogText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/**
 * A question with Cancel and one confirming action. By default the action is destructive: the
 * icon and the confirm label turn error red and the confirm gives the heavy click.
 */
@Composable
fun ConfirmDialog(
    icon: ImageVector,
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = true,
    dismissLabel: String = "Cancel",
) {
    DialogShell(
        onDismiss, title, icon = icon,
        iconTint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
        buttons = {
            DialogButton(dismissLabel, onDismiss)
            DialogButton(confirmLabel, onConfirm, destructive = destructive)
        },
    ) { DialogText(body) }
}

data class Choice<T>(val value: T, val label: String, val body: String? = null)

/** A single choice from a short list: leading radio buttons; picking one closes the dialog. */
@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<Choice<T>>,
    selected: T,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberHaptics()
    DialogShell(onDismiss, title, buttons = { DialogButton("Cancel", onDismiss) }) {
        Column(Modifier.selectableGroup()) {
            for (option in options) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .selectable(
                            selected = option.value == selected,
                            role = Role.RadioButton,
                            onClick = {
                                haptics.select()
                                onPick(option.value)
                            },
                        )
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    RadioButton(selected = option.value == selected, onClick = null)
                    Column {
                        Text(option.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        if (option.body != null) {
                            Text(option.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────── Toast ─────────────────────────

/**
 * Short confirmation of an action ("3 files added", "PIN changed"). Drawn inside the app's own
 * window, so it is covered by the secure-window policy like everything else: a system toast is
 * drawn by SystemUI and could be captured.
 */
@Stable
class Toaster {
    internal var current by mutableStateOf<Pair<Int, String>?>(null)
    private var nextId = 0

    /** The size of the message on screen, in pixels. */
    internal var size by mutableStateOf(IntSize.Zero)

    fun show(message: String) {
        current = ++nextId to message
    }

    internal fun dismiss() {
        current = null
    }
}

/** How long [message] stays: 4 s for a few words, and for a longer one the time it takes to read, 10 s at most. */
internal fun toastMillis(message: String): Long = (2_000L + message.length * 60L).coerceIn(4_000L, 10_000L)

/**
 * How far a button in the bottom corner has to rise to stay clear of the message on screen. A short
 * message, in the middle, does not reach a button that takes [corner] of the width.
 */
@Composable
internal fun Toaster.lift(corner: Dp): Dp {
    if (current == null) return 0.dp
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize.width
    return with(density) { if ((window - size.width) / 2 < corner.roundToPx()) size.height.toDp() + 12.dp else 0.dp }
}

/** Place once, above every screen: a Material snackbar-style pill that springs up from the foot. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ToastHost(toaster: Toaster, bottomSpace: Dp) {
    val toast = toaster.current
    val motion = MaterialTheme.motionScheme
    // Holds the last message while the pill animates out.
    var last by remember { mutableStateOf("") }
    if (toast != null) last = toast.second
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(toast?.first) {
        if (toast == null) return@LaunchedEffect
        // Longer still when the phone's accessibility settings ask for more time to read (TalkBack,
        // "Time to take action").
        val base = toastMillis(toast.second)
        delay(accessibility?.calculateRecommendedTimeoutMillis(base, containsText = true) ?: base)
        if (toaster.current?.first == toast.first) toaster.dismiss()
    }
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(start = 16.dp, end = 16.dp, bottom = bottomSpace + 12.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.9f) +
                slideInVertically(motion.defaultSpatialSpec()) { it },
            exit = fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastEffectsSpec()) { it / 4 },
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .onSizeChanged { toaster.size = it }
                    .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Dismiss") {
                        toaster.dismiss()
                    }
                    .semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(last, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
            }
        }
    }
}
