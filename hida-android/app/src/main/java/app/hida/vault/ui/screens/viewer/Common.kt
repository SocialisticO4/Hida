package app.hida.vault.ui.screens.viewer

import app.hida.vault.ui.screens.gallery.moveOutBody
import app.hida.vault.ui.screens.gallery.moveOutTitle
import app.hida.vault.ui.theme.tabular
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.hida.vault.core.MediaFile
import app.hida.vault.ui.components.ConfirmDialog
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.components.formatBytes
import app.hida.vault.ui.components.formatDate
import app.hida.vault.ui.components.formatTime
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.screens.gallery.DetailRows
import app.hida.vault.ui.screens.gallery.HidaSheet
import app.hida.vault.ui.screens.gallery.MediaIcons
import app.hida.vault.ui.screens.gallery.NameDialog
import app.hida.vault.ui.screens.gallery.moveOut
import app.hida.vault.ui.screens.gallery.refreshLibrary
import app.hida.vault.ui.theme.ViewerColors
import app.hida.vault.ui.theme.rememberHaptics
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/** The entry behind a path, from the list the gallery already loaded. */
@Composable
internal fun rememberMediaFile(path: String): MediaFile? {
    val app = LocalApp.current
    return remember(path, app.media) { app.media.firstOrNull { it.path == path } }
}

internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** "JPEG image", "MP4 video", "PDF document": what the details sheet calls a file's type. */
internal fun MediaFile.typeName(): String {
    val e = ext.uppercase().ifEmpty { "Unknown" }
    return when {
        isVideo -> "$e video"
        isAudio -> "$e audio"
        isDocument -> if (ext.equals("pdf", ignoreCase = true)) "PDF document" else "$e file"
        isMotionPhoto -> "$e motion photo"
        else -> "$e image"
    }
}

internal fun MediaFile.baseDetails(): List<Pair<String, String?>> = listOf(
    "Name" to displayName,
    "Type" to typeName(),
    "Size" to formatBytes(contentSize),
    "Added to the vault" to formatDate(lastModified),
)

// ───────────────────────── What a viewer can do with its file ─────────────────────────

internal sealed interface FileAsk {
    data object Rename : FileAsk
    data object MoveOut : FileAsk
    data object OpenWith : FileAsk
    /** [extra] are the viewer's own lines (dimensions, duration, pages). */
    class Details(val extra: List<Pair<String, String?>> = emptyList()) : FileAsk
}

/**
 * The dialogs behind a viewer's Rename, Move out, Open with and Details. [onGone] is called when
 * the file has left the vault, so the viewer can close or move on.
 */
@Composable
internal fun FileDialogs(ask: FileAsk?, file: MediaFile, onDismiss: () -> Unit, onGone: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    when (ask) {
        null -> Unit
        FileAsk.Rename -> NameDialog(
            title = "Rename file",
            initial = file.displayName,
            confirmLabel = "Rename",
            keepExtension = true,
            onDismiss = onDismiss,
            onConfirm = { name ->
                onDismiss()
                scope.launch {
                    val ok = runCatching { app.vault.renameMedia(file.path, name) }.getOrDefault(false)
                    if (ok) haptics.confirm() else haptics.error()
                    if (!ok) app.toaster.show("Couldn’t rename the file. Try again.")
                    app.refreshLibrary()
                }
            },
        )
        FileAsk.MoveOut -> ConfirmDialog(
            icon = MediaIcons.Output,
            title = moveOutTitle(listOf(file)),
            body = moveOutBody(1, app.vault.exportNeedsFolder),
            confirmLabel = "Move out",
            destructive = false,
            onDismiss = onDismiss,
            onConfirm = {
                onDismiss()
                app.moveOut(listOf(file.path))
                onGone()
            },
        )
        FileAsk.OpenWith -> ConfirmDialog(
            icon = HidaIcons.OpenInNew,
            title = "Open in another app?",
            body = "The app you choose can read this file until the vault locks. Anything it saves or keeps is outside the vault.",
            confirmLabel = "Choose app",
            destructive = false,
            onDismiss = onDismiss,
            onConfirm = {
                onDismiss()
                scope.launch {
                    val opened = runCatching { app.vault.openDocumentExternally(context, file.path) }.getOrDefault(false)
                    if (!opened) {
                        haptics.error()
                        app.toaster.show("No app on this phone opens this kind of file")
                    }
                }
            },
        )
        is FileAsk.Details -> HidaSheet(onDismiss, "Details") { DetailRows(file.baseDetails() + ask.extra) }
    }
}

// ───────────────────────── Black viewer chrome ─────────────────────────

/** The bar over a black viewer: back, the name, actions; a soft scrim keeps it readable. */
@Composable
internal fun ViewerTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(ViewerColors.bar, Color.Transparent)))
            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .heightIn(min = 64.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ViewerButton(HidaIcons.ArrowBack, "Back", onBack)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(
                title, style = MaterialTheme.typography.titleMedium, color = ViewerColors.fg,
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ViewerColors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        actions()
    }
}

/** A white icon button for the black viewers. */
@Composable
internal fun ViewerButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = ViewerColors.fg,
) {
    val haptics = rememberHaptics()
    IconButton(
        onClick = {
            haptics.press()
            onClick()
        },
        shapes = IconButtonDefaults.shapes(),
        modifier = modifier,
        enabled = enabled,
    ) { Icon(icon, label, tint = if (enabled) tint else tint.copy(alpha = 0.38f)) }
}

/**
 * A round control over a picture or a video: Material's filled icon button in the viewers' colours,
 * tightening under the finger. [square] rests it as a soft square instead, for a video that plays.
 */
@Composable
internal fun ViewerRoundButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    size: Dp,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    square: Boolean = false,
    container: Color = ViewerColors.control,
    source: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val haptics = rememberHaptics()
    FilledIconButton(
        onClick = {
            haptics.press()
            onClick()
        },
        shapes = IconButtonDefaults.shapes(
            shape = if (square) RoundedCornerShape(size * 0.3f) else CircleShape,
            pressedShape = RoundedCornerShape(size * 0.2f),
        ),
        modifier = modifier.size(size),
        enabled = enabled,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = container,
            contentColor = ViewerColors.fg,
            disabledContainerColor = container,
            disabledContentColor = ViewerColors.fg.copy(alpha = 0.38f),
        ),
        interactionSource = source,
    ) { Icon(icon, label, Modifier.size(iconSize)) }
}

/**
 * Hides the status and navigation bars while [hidden] (a swipe from the edge shows them for a
 * moment) and puts them back when the viewer leaves.
 */
@Composable
internal fun SystemBarsHidden(hidden: Boolean) {
    val view = LocalView.current
    val window = remember(view) { view.context.findActivity()?.window }
    DisposableEffect(window, hidden) {
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hidden) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

// ───────────────────────── Seek bar ─────────────────────────

internal class SeekColors(val played: Color, val track: Color, val thumb: Color, val bubble: Color, val onBubble: Color)

@Composable
internal fun themedSeekColors(): SeekColors = MaterialTheme.colorScheme.run {
    SeekColors(primary, surfaceContainerHighest, primary, inverseSurface, inverseOnSurface)
}

/** Seconds for the seek bar's ripple to travel one wavelength. */
private const val WAVE_PERIOD_S = 2.4f

internal val ViewerSeekColors = SeekColors(ViewerColors.fg, ViewerColors.fg.copy(alpha = 0.3f), ViewerColors.fg, ViewerColors.fg, ViewerColors.bg)

/**
 * The position in a video or a song. Touch anywhere on it and drag: the thumb follows the
 * finger, a bubble over it shows the time it would jump to, and [onScrub] reports that time as
 * it changes (for a preview frame). Letting go calls [onSeek]. With [wavy] on (the music is
 * playing) the played part ripples gently, as the phone's own media player does, and lies flat
 * again when paused, under the finger, or with animations turned off.
 */
@Composable
internal fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    colors: SeekColors = themedSeekColors(),
    onScrub: (Long) -> Unit = {},
    onScrubbing: (Boolean) -> Unit = {},
    wavy: Boolean = false,
) {
    val haptics = rememberHaptics()
    val duration = durationMs.coerceAtLeast(0L)
    var scrub by remember { mutableStateOf<Float?>(null) }
    var width by remember { mutableIntStateOf(0) }
    val fraction = scrub ?: if (duration > 0) (positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    // Material's slider handle: an upright bar with a gap on either side, slimmer and taller while held.
    val springs = MaterialTheme.motionScheme
    val trackHeight by animateDpAsState(if (scrub != null) 8.dp else 4.dp, springs.fastSpatialSpec(), label = "track")
    val handleWidth by animateDpAsState(if (scrub != null) 2.dp else 4.dp, springs.fastSpatialSpec(), label = "handle width")
    val handleHeight by animateDpAsState(if (scrub != null) 32.dp else 24.dp, springs.fastSpatialSpec(), label = "handle height")
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnScrub by rememberUpdatedState(onScrub)
    val currentOnScrubbing by rememberUpdatedState(onScrubbing)
    val currentDuration by rememberUpdatedState(duration)
    var lastSecond by remember { mutableFloatStateOf(-1f) }
    val context = LocalContext.current
    val motion = remember(context) {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) > 0f
    }
    val rippling = wavy && motion
    val wave by animateFloatAsState(if (rippling && scrub == null) 1f else 0f, springs.slowEffectsSpec(), label = "wave")
    // How far the ripple has travelled, in wavelengths; read only while drawing, so it redraws without recomposing.
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(rippling) {
        if (!rippling) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) phase = (phase + (now - last) / 1e9f / WAVE_PERIOD_S) % 1f
                last = now
            }
        }
    }
    val wavePath = remember { Path() }

    Box(modifier.fillMaxWidth().height(48.dp).onSizeChanged { width = it.width }) {
        Canvas(
            Modifier
                .matchParentSize()
                .semantics {
                    contentDescription = "Position"
                    stateDescription = "${formatTime((fraction * duration).roundToLong())} of ${formatTime(duration)}"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { target ->
                        if (currentDuration <= 0) false
                        else {
                            currentOnSeek((target.coerceIn(0f, 1f) * currentDuration).roundToLong())
                            true
                        }
                    }
                }
                .pointerInput(Unit) {
                    val pad = 11.dp.toPx()
                    fun at(x: Float): Float = ((x - pad) / (size.width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (currentDuration <= 0) return@awaitEachGesture
                        down.consume()
                        haptics.select()
                        scrub = at(down.position.x)
                        currentOnScrubbing(true)
                        currentOnScrub((scrub!! * currentDuration).roundToLong())
                        var released = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                released = true
                                break
                            }
                            if (change.positionChange() != Offset.Zero) {
                                change.consume()
                                val f = at(change.position.x)
                                scrub = f
                                val ms = (f * currentDuration).roundToLong()
                                // The preview follows the finger second by second, not pixel by pixel.
                                if ((ms / 1000).toFloat() != lastSecond) {
                                    lastSecond = (ms / 1000).toFloat()
                                    currentOnScrub(ms)
                                }
                            }
                        }
                        val f = scrub
                        scrub = null
                        currentOnScrubbing(false)
                        if (released && f != null) currentOnSeek((f * currentDuration).roundToLong())
                    }
                },
        ) {
            val pad = 11.dp.toPx()
            val y = size.height / 2
            val h = trackHeight.toPx()
            val usable = size.width - 2 * pad
            val x = pad + usable * fraction
            val round = CornerRadius(h / 2)
            val handle = handleWidth.toPx().coerceAtLeast(1f)
            val gap = handle / 2 + 4.dp.toPx()
            // Where the played part ends and the rest begins, clear of the handle.
            val playedEnd = x - gap
            val restStart = x + gap
            if (pad + usable - restStart > 0f) {
                drawRoundRect(colors.track, Offset(restStart, y - h / 2), Size(pad + usable - restStart, h), round)
            }
            val amplitude = 3.dp.toPx() * wave
            if (amplitude > 0.2f && playedEnd > pad) {
                val length = 36.dp.toPx()
                val step = 2.dp.toPx()
                wavePath.reset()
                var px = pad
                while (true) {
                    // Flat where it leaves the start and where it meets the thumb, so both ends sit on the line.
                    val taper = minOf((px - pad) / (length / 4), (playedEnd - px) / (length / 2), 1f).coerceAtLeast(0f)
                    val py = y + amplitude * taper * sin(2f * PI.toFloat() * ((px - pad) / length - phase))
                    if (px == pad) wavePath.moveTo(px, py) else wavePath.lineTo(px, py)
                    if (px >= playedEnd) break
                    px = minOf(px + step, playedEnd)
                }
                drawPath(wavePath, colors.played, style = Stroke(width = h, cap = StrokeCap.Round))
            } else if (playedEnd > pad) {
                drawRoundRect(colors.played, Offset(pad, y - h / 2), Size(playedEnd - pad, h), round)
            }
            val tall = handleHeight.toPx().coerceAtLeast(1f)
            drawRoundRect(colors.thumb, Offset(x - handle / 2, y - tall / 2), Size(handle, tall), CornerRadius(handle / 2))
        }
        // The time under the finger, in a bubble that rides above the thumb.
        val shown = scrub
        if (shown != null && width > 0) {
            Layout(
                content = {
                    Surface(shape = CircleShape, color = colors.bubble, contentColor = colors.onBubble, shadowElevation = 4.dp) {
                        Text(
                            formatTime((shown * duration).roundToLong()),
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                },
            ) { measurables, constraints ->
                val bubble = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
                val pad = 11.dp.roundToPx()
                val x = pad + ((width - 2 * pad) * shown).roundToInt()
                layout(constraints.maxWidth, constraints.maxHeight) {
                    bubble.place(
                        (x - bubble.width / 2).coerceIn(0, (width - bubble.width).coerceAtLeast(0)),
                        -bubble.height - 6.dp.roundToPx(),
                    )
                }
            }
        }
    }
}
