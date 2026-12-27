package app.hida.vault.ui.screens.viewer

import app.hida.vault.ui.theme.tabular
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import app.hida.vault.ui.components.kindLabel
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.onClick
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.provider.Settings
import android.view.Surface
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import app.hida.vault.ui.components.ButtonEmphasis
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.Loading
import app.hida.vault.ui.components.StatePanel
import app.hida.vault.ui.components.WideButton
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.components.formatTime
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.screens.gallery.HidaSheet
import androidx.compose.foundation.selection.selectableGroup
import app.hida.vault.ui.components.SegmentedGroup
import app.hida.vault.ui.components.RadioRow
import app.hida.vault.ui.components.Choice
import app.hida.vault.ui.screens.gallery.ChoiceSheet
import app.hida.vault.ui.screens.gallery.MediaIcons
import app.hida.vault.ui.screens.gallery.MenuRow
import app.hida.vault.ui.screens.gallery.OverflowMenu
import app.hida.vault.ui.theme.ViewerColors
import app.hida.vault.ui.theme.rememberHaptics
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal val Speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

internal fun speedLabel(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed.toString().trimEnd('0')}x"

/** Pinch zoom and pan of the picture, and whether it fits inside the screen or fills it. */
@Stable
private class PictureZoom {
    var fill by mutableStateOf(false)
    var scale by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    /** Size of the picture at scale 1 and of the screen, set by the layout. */
    var fitted = IntSize.Zero
    var viewport = IntSize.Zero

    private fun base(): Float =
        if (fill && fitted.width > 0 && fitted.height > 0) {
            max(viewport.width.toFloat() / fitted.width, viewport.height.toFloat() / fitted.height)
        } else 1f

    val total: Float get() = base() * scale

    fun transform(zoom: Float, by: Offset) {
        scale = (scale * zoom).coerceIn(1f, 4f)
        pan = clamp(pan + by)
    }

    private fun clamp(p: Offset): Offset {
        val maxX = ((fitted.width * total - viewport.width) / 2f).coerceAtLeast(0f)
        val maxY = ((fitted.height * total - viewport.height) / 2f).coerceAtLeast(0f)
        return Offset(p.x.coerceIn(-maxX, maxX), p.y.coerceIn(-maxY, maxY))
    }

    fun settle() {
        if (scale < 1.06f) scale = 1f
        pan = clamp(pan)
    }

    fun reset() {
        scale = 1f
        pan = Offset.Zero
    }
}

/** What a drag on the picture is changing right now, for the indicator. */
private sealed interface Hint {
    class Seek(val targetMs: Long, val deltaMs: Long) : Hint
    class Level(val icon: ImageVector, val label: String, val value: Float) : Hint
    class Skip(val forward: Boolean, val seconds: Int) : Hint
    data object Fast : Hint
}

/**
 * The video player. Controls hide themselves while it plays; a tap brings them back.
 * Double-tap the left or right side to skip 10 seconds (the middle pauses), hold to play at 2x,
 * drag sideways to seek, drag up or down on the left for brightness and on the right for
 * volume, pinch to zoom. The screen turns to the video's shape; the rotate button overrides it.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(path: String) {
    val app = LocalApp.current
    val ui = app.gallery
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val activity = remember(context) { context.findActivity() }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val queue = remember { ui.queue.takeIf { path in it } ?: listOf(path) }
    var index by remember { mutableIntStateOf(queue.indexOf(path).coerceAtLeast(0)) }
    val current = queue[index]
    val file = rememberMediaFile(current)
    val state = rememberPlayerState(video = true)
    val zoom = remember { PictureZoom() }

    var controls by remember { mutableStateOf(true) }
    var interaction by remember { mutableIntStateOf(0) }
    var scrubbing by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<Hint?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var speedSheet by remember { mutableStateOf(false) }
    var trackSheet by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<FileAsk?>(null) }
    var orientation by remember { mutableStateOf<Int?>(null) }
    val busy = menuOpen || speedSheet || trackSheet || ask != null

    // Subtitle files kept in the vault under the video's name ("Film.srt", "Film.en.srt") play with it.
    val subtitles = remember(file, app.media) { file?.let { subtitleSidecars(it, app.media) }.orEmpty() }
    PlayFromVault(state, current, startMs = remember(current) { ui.resume[current] ?: 0L }, autoPlay = true, subtitles = subtitles)

    // Where it stopped, so the same video resumes there until the vault locks.
    LaunchedEffect(current) {
        zoom.reset()
        snapshotFlow { state.positionMs }.collect { position ->
            if (!state.ready) return@collect
            if (position > 5_000 && position < state.durationMs - 5_000) ui.resume[current] = position else ui.resume.remove(current)
        }
    }

    // The screen takes the video's shape unless the rotate button chose otherwise.
    LaunchedEffect(state.aspect, orientation) {
        val wanted = orientation ?: when {
            state.aspect > 1.05f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            state.aspect in 0.01f..0.95f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> return@LaunchedEffect
        }
        activity?.requestedOrientation = wanted
    }
    DisposableEffect(activity) {
        // How the screen was set before this player turned it, handed back on the way out.
        val before = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onDispose {
            activity?.releaseOrientation(before)
            activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
        }
    }

    // Controls leave after a few quiet seconds of playing.
    // Longer when the phone's accessibility settings ask for it (TalkBack, "Time to take action").
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(controls, state.playing, interaction, scrubbing, busy) {
        if (controls && state.playing && !scrubbing && !busy) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(3500L, containsControls = true) ?: 3500L)
            controls = false
        }
    }
    LaunchedEffect(hint) {
        val shown = hint
        if (shown is Hint.Skip || shown is Hint.Level) {
            delay(700)
            if (hint === shown) hint = null
        }
    }
    SystemBarsHidden(hidden = !controls && state.problem == null)

    fun step(delta: Int) {
        val next = index + delta
        if (next in queue.indices) {
            index = next
            interaction++
        }
    }

    if (file == null) {
        // Deleted or moved out while it was open.
        LaunchedEffect(Unit) { app.back() }
        Box(Modifier.fillMaxSize().background(ViewerColors.bg))
        return
    }

    Box(Modifier.fillMaxSize().background(ViewerColors.bg)) {
        // ───────── Picture ─────────
        Layout(
            content = { PlayerSurface(state.player) },
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                // The tap below is a raw gesture TalkBack cannot make; this is the same thing for it.
                .semantics {
                    contentDescription = "${file.kindLabel}, ${file.displayName}"
                    onClick(if (controls) "Hide controls" else "Show controls") {
                        controls = !controls
                        interaction++
                        true
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            controls = !controls
                            interaction++
                        },
                        onDoubleTap = { at ->
                            val third = size.width / 3f
                            when {
                                at.x < third -> {
                                    state.skip(-10_000)
                                    haptics.select()
                                    hint = Hint.Skip(false, ((hint as? Hint.Skip)?.takeIf { !it.forward }?.seconds ?: 0) + 10)
                                }
                                at.x > 2 * third -> {
                                    state.skip(10_000)
                                    haptics.select()
                                    hint = Hint.Skip(true, ((hint as? Hint.Skip)?.takeIf { it.forward }?.seconds ?: 0) + 10)
                                }
                                else -> {
                                    haptics.press()
                                    state.toggle()
                                }
                            }
                        },
                        onLongPress = {
                            if (state.playing) {
                                haptics.heavy()
                                state.player.setPlaybackSpeed(2f)
                                hint = Hint.Fast
                            }
                        },
                        onPress = {
                            tryAwaitRelease()
                            if (hint == Hint.Fast) {
                                state.player.setPlaybackSpeed(state.speed)
                                hint = null
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    val slop = viewConfiguration.touchSlop
                    val edge = 40.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // Swipes that start at the very top or bottom belong to the system bars.
                        val fromEdge = down.position.y < edge || down.position.y > size.height - edge
                        var mode = 0 // 1 seek, 2 brightness, 3 volume, 4 pinch, 5 pan
                        var total = Offset.Zero
                        var startLevel = 0f
                        var seekFrom = 0L
                        var seekTo = 0L
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                if (mode == 1) {
                                    state.scrubbing(false)
                                    hint = null
                                }
                                mode = 4
                                zoom.transform(event.calculateZoom(), event.calculatePan())
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            val change = pressed[0]
                            val moved = change.positionChange()
                            if (mode == 4 || mode == 5) {
                                zoom.transform(1f, moved)
                                change.consume()
                                continue
                            }
                            total += moved
                            if (mode == 0 && !fromEdge && total.getDistance() > slop && hint != Hint.Fast) {
                                when {
                                    zoom.scale > 1.02f -> mode = 5
                                    abs(total.x) > abs(total.y) -> if (state.durationMs > 0) {
                                        mode = 1
                                        seekFrom = state.player.currentPosition
                                        seekTo = seekFrom
                                        state.scrubbing(true)
                                    }
                                    down.position.x < size.width / 2f -> {
                                        mode = 2
                                        startLevel = currentBrightness(context, activity?.window?.attributes?.screenBrightness ?: -1f)
                                    }
                                    else -> {
                                        mode = 3
                                        startLevel = currentVolume(context)
                                    }
                                }
                            }
                            when (mode) {
                                1 -> {
                                    change.consume()
                                    // The whole width is a minute and a half, or the video if it is shorter.
                                    val span = state.durationMs.coerceAtMost(90_000L)
                                    val target = (seekFrom + (total.x / size.width * span).toLong()).coerceIn(0L, state.durationMs)
                                    if (abs(target - seekTo) >= 500) {
                                        seekTo = target
                                        state.seekTo(target)
                                    }
                                    hint = Hint.Seek(target, target - seekFrom)
                                }
                                2 -> {
                                    change.consume()
                                    val level = (startLevel - total.y / (size.height * 0.6f)).coerceIn(0.01f, 1f)
                                    activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = level } }
                                    hint = Hint.Level(MediaIcons.BrightnessMedium, "Brightness", level)
                                }
                                3 -> {
                                    change.consume()
                                    val level = (startLevel - total.y / (size.height * 0.6f)).coerceIn(0f, 1f)
                                    setVolume(context, level)
                                    if (level > 0f && state.muted) state.setMutedState(false)
                                    hint = Hint.Level(if (level == 0f) HidaIcons.VolumeOff else HidaIcons.VolumeUp, "Volume", level)
                                }
                            }
                        }
                        when (mode) {
                            1 -> {
                                state.scrubbing(false)
                                state.seekTo(seekTo)
                                hint = null
                            }
                            4, 5 -> zoom.settle()
                        }
                        if (mode != 0) interaction++
                    }
                },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val aspect = state.aspect.takeIf { it > 0f } ?: (16f / 9f)
            val fitW: Int
            val fitH: Int
            if (width.toFloat() / height > aspect) {
                fitH = height
                fitW = (height * aspect).roundToInt()
            } else {
                fitW = width
                fitH = (width / aspect).roundToInt()
            }
            zoom.viewport = IntSize(width, height)
            zoom.fitted = IntSize(fitW, fitH)
            val s = zoom.total
            val w = (fitW * s).roundToInt().coerceAtLeast(1)
            val h = (fitH * s).roundToInt().coerceAtLeast(1)
            val surface = measurables.first().measure(Constraints.fixed(w, h))
            layout(width, height) {
                surface.place((width - w) / 2 + zoom.pan.x.roundToInt(), (height - h) / 2 + zoom.pan.y.roundToInt())
            }
        }

        // Black until the first picture of a file is there; a note for a file with sound only.
        if (!state.firstFrame && state.problem == null) {
            Box(Modifier.fillMaxSize().background(ViewerColors.bg), contentAlignment = Alignment.Center) {
                if (state.ready && !state.hasVideo) {
                    Icon(HidaIcons.MusicNote, null, Modifier.size(72.dp), tint = ViewerColors.muted)
                } else if (!state.ready || state.buffering) {
                    Loading(color = ViewerColors.fg)
                }
            }
        } else if (state.buffering && !scrubbing) {
            Loading(Modifier.align(Alignment.Center), color = ViewerColors.fg)
        }

        Subtitles(state.cues, raised = controls, modifier = Modifier.align(Alignment.BottomCenter))

        hint?.let { HintView(it, Modifier.align(Alignment.Center)) }

        val problem = state.problem
        if (problem != null) {
            Column(Modifier.fillMaxSize().background(ViewerColors.bg)) {
                ViewerTopBar(
                    file.displayName, { app.back() },
                    subtitle = if (queue.size > 1) "${index + 1} of ${queue.size}" else null,
                )
                StatePanel(
                    HidaIcons.Movie, problem.title, Modifier.weight(1f), body = problem.body,
                    tint = ViewerColors.muted, onColor = ViewerColors.fg,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        WideButton("Open in another app", { ask = FileAsk.OpenWith }, Modifier.widthIn(max = 320.dp), icon = HidaIcons.OpenInNew)
                        WideButton("Move out of the vault", { ask = FileAsk.MoveOut }, Modifier.widthIn(max = 320.dp), emphasis = ButtonEmphasis.TONAL)
                    }
                }
                // One file that can't play doesn't stop the rest: the queue's keys stay where they were.
                if (queue.size > 1) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                            .padding(bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RoundControl(MediaIcons.SkipPrevious, "Previous video", { step(-1) }, enabled = index > 0)
                        RoundControl(MediaIcons.SkipNext, "Next video", { step(1) }, enabled = index < queue.lastIndex)
                    }
                }
            }
        } else {
            // ───────── Controls ─────────
            AnimatedVisibility(controls, enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()), exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec())) {
                Box(Modifier.fillMaxSize()) {
                    ViewerTopBar(
                        title = file.displayName,
                        subtitle = if (queue.size > 1) "${index + 1} of ${queue.size}" else null,
                        onBack = { app.back() },
                        modifier = Modifier.align(Alignment.TopCenter),
                    ) {
                        if (state.audioTracks.size > 1 || state.textTracks.isNotEmpty()) {
                            ViewerButton(MediaIcons.Subtitles, "Subtitles and audio", { trackSheet = true })
                        }
                        Box {
                            ViewerButton(HidaIcons.MoreVert, "More options", { menuOpen = true })
                            OverflowMenu(menuOpen, { menuOpen = false }, listOf(
                                {
                                    MenuRow(HidaIcons.Info, "Details", {
                                        menuOpen = false
                                        ask = FileAsk.Details(
                                            listOf(
                                                "Length" to formatTime(state.durationMs).takeIf { state.durationMs > 0 },
                                                "Picture" to state.player.videoFormat?.let { "${it.width} × ${it.height}, ${codecName(it)}" },
                                                "Sound" to state.player.audioFormat?.let { codecName(it) },
                                            )
                                        )
                                    })
                                    MenuRow(MediaIcons.DriveFileRenameOutline, "Rename", {
                                        menuOpen = false
                                        ask = FileAsk.Rename
                                    })
                                    MenuRow(HidaIcons.OpenInNew, "Open in another app", {
                                        menuOpen = false
                                        ask = FileAsk.OpenWith
                                    })
                                    MenuRow(MediaIcons.Output, "Move out of the vault", {
                                        menuOpen = false
                                        ask = FileAsk.MoveOut
                                    })
                                },
                                // Delete stands apart, last.
                                {
                                    MenuRow(HidaIcons.DeleteOutlined, "Delete", {
                                        menuOpen = false
                                        ui.deleteLater(app, setOf(current))
                                        app.back()
                                    }, destructive = true)
                                },
                            ))
                        }
                    }

                    Row(
                        Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (landscape) 28.dp else 10.dp),
                    ) {
                        if (queue.size > 1) RoundControl(MediaIcons.SkipPrevious, "Previous video", { step(-1) }, enabled = index > 0)
                        RoundControl(HidaIcons.Replay10, "Back 10 seconds", {
                            state.skip(-10_000)
                            interaction++
                        })
                        RoundControl(
                            when {
                                state.ended -> HidaIcons.Replay
                                state.playing -> HidaIcons.Pause
                                else -> HidaIcons.PlayArrow
                            },
                            when {
                                state.ended -> "Play again"
                                state.playing -> "Pause"
                                else -> "Play"
                            },
                            {
                                state.toggle()
                                interaction++
                            },
                            large = true,
                            playing = state.playing && !state.ended,
                        )
                        RoundControl(HidaIcons.Forward10, "Forward 10 seconds", {
                            state.skip(10_000)
                            interaction++
                        })
                        if (queue.size > 1) RoundControl(MediaIcons.SkipNext, "Next video", { step(1) }, enabled = index < queue.lastIndex)
                    }

                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, ViewerColors.bar)))
                            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                            .padding(start = 8.dp, end = 8.dp, top = 24.dp, bottom = 4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${formatTime(state.positionMs)} / ${formatTime(state.durationMs)}",
                                style = MaterialTheme.typography.labelLarge.tabular(),
                                color = ViewerColors.fg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                // Gives way at a large font size, so every button stays on screen.
                                modifier = Modifier.weight(1f),
                            )
                            ControlChip(speedLabel(state.speed), "Playback speed, ${speedLabel(state.speed)}") { speedSheet = true }
                            ViewerButton(
                                if (state.muted) HidaIcons.VolumeOff else HidaIcons.VolumeUp,
                                if (state.muted) "Turn sound on" else "Turn sound off",
                                { state.setMutedState(!state.muted) },
                            )
                            ViewerButton(
                                if (zoom.fill) MediaIcons.FitScreen else MediaIcons.ZoomOutMap,
                                if (zoom.fill) "Fit the whole picture" else "Fill the screen",
                                {
                                    zoom.reset()
                                    zoom.fill = !zoom.fill
                                },
                            )
                            ViewerButton(MediaIcons.ScreenRotation, "Turn the screen", {
                                orientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            })
                        }
                        SeekBar(
                            positionMs = state.positionMs,
                            durationMs = state.durationMs,
                            onSeek = {
                                state.seekTo(it)
                                interaction++
                            },
                            colors = ViewerSeekColors,
                            onScrub = { state.seekTo(it) },
                            onScrubbing = {
                                scrubbing = it
                                state.scrubbing(it)
                            },
                        )
                    }
                }
            }

            // Says why there is no sound, and gives it back with one tap.
            val note = state.notice
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(top = if (controls) 72.dp else 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.muted && state.playing && state.player.audioFormat != null) {
                    NotePill(HidaIcons.VolumeOff, "Muted, your phone is on silent. Tap for sound") { state.setMutedState(false) }
                }
                if (note != null) NotePill(HidaIcons.Info, note, onClick = null)
            }
        }
    }

    if (speedSheet) {
        ChoiceSheet(
            title = "Playback speed",
            options = Speeds.map { Choice(it, if (it == 1f) "Normal" else speedLabel(it)) },
            selected = state.speed,
            onPick = {
                state.changeSpeed(it)
                speedSheet = false
            },
            onDismiss = { speedSheet = false },
        )
    }
    if (trackSheet) TrackSheet(state) { trackSheet = false }
    FileDialogs(ask, file, onDismiss = { ask = null }, onGone = { app.back() })
}

@Composable
internal fun TrackSheet(state: PlayerState, onDismiss: () -> Unit) {
    HidaSheet(onDismiss, "Subtitles and audio") {
        // Each is a choice of its own, as on a Settings page: radio rows, the chosen one filled.
        if (state.textTracks.isNotEmpty()) {
            SegmentedGroup(Modifier.padding(horizontal = 16.dp).selectableGroup(), title = "Subtitles") {
                item {
                    RadioRow(it, "No subtitles", state.textTracks.none { t -> t.selected }, {
                        state.subtitlesOff()
                        onDismiss()
                    })
                }
                for (option in state.textTracks) {
                    item {
                        RadioRow(it, option.label, option.selected, {
                            state.select(option)
                            onDismiss()
                        })
                    }
                }
            }
        }
        val audio = state.audioTracks.takeIf { it.size > 1 }.orEmpty()
        if (audio.isNotEmpty()) {
            SegmentedGroup(
                Modifier.padding(start = 16.dp, end = 16.dp, top = if (state.textTracks.isNotEmpty()) 16.dp else 0.dp).selectableGroup(),
                title = "Audio",
            ) {
                for (option in audio) {
                    item {
                        RadioRow(it, option.label, option.selected, {
                            state.select(option)
                            onDismiss()
                        })
                    }
                }
            }
        }
    }
}

/** The video's own controls: the big one is play and pause, squaring off while the video plays as the audio player's does. */
@Composable
private fun RoundControl(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    large: Boolean = false,
    playing: Boolean = false,
) {
    ViewerRoundButton(
        icon, label, onClick,
        size = if (large) 76.dp else 52.dp,
        iconSize = if (large) 44.dp else 28.dp,
        enabled = enabled,
        square = large && playing,
        container = if (large) ViewerColors.bar else ViewerColors.control,
    )
}

@Composable
private fun ControlChip(text: String, label: String, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    TextButton(
        onClick = {
            haptics.press()
            onClick()
        },
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.semantics { contentDescription = label },
        colors = ButtonDefaults.textButtonColors(contentColor = ViewerColors.fg),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun NotePill(icon: ImageVector, text: String, onClick: (() -> Unit)?) {
    Row(
        Modifier
            .padding(horizontal = 16.dp)
            .clip(CircleShape)
            .background(ViewerColors.bar)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = ViewerColors.fg)
        Text(text, style = MaterialTheme.typography.labelLarge, color = ViewerColors.fg)
    }
}

@Composable
private fun HintView(hint: Hint, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(MaterialTheme.shapes.large).background(ViewerColors.bar).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (hint) {
            is Hint.Seek -> Text(
                "${formatTime(hint.targetMs)}  (${if (hint.deltaMs < 0) "−" else "+"}${formatTime(abs(hint.deltaMs))})",
                style = MaterialTheme.typography.titleMedium, color = ViewerColors.fg,
            )
            is Hint.Skip -> {
                Icon(if (hint.forward) HidaIcons.Forward10 else HidaIcons.Replay10, null, tint = ViewerColors.fg)
                Text("${if (hint.forward) "+" else "−"}${hint.seconds} s", style = MaterialTheme.typography.titleMedium, color = ViewerColors.fg)
            }
            Hint.Fast -> {
                Icon(MediaIcons.FastForward, null, tint = ViewerColors.fg)
                Text("2x", style = MaterialTheme.typography.titleMedium, color = ViewerColors.fg)
            }
            is Hint.Level -> {
                Icon(hint.icon, hint.label, tint = ViewerColors.fg)
                Box(Modifier.width(120.dp).height(6.dp).clip(CircleShape).background(ViewerColors.fg.copy(alpha = 0.3f))) {
                    Box(Modifier.fillMaxWidth(hint.value).height(6.dp).background(ViewerColors.fg))
                }
                Text("${(hint.value * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = ViewerColors.fg)
            }
        }
    }
}

/** Subtitle lines over the foot of the picture: text on a dark plate, or the file's own images. */
@OptIn(UnstableApi::class)
@Composable
private fun Subtitles(cues: List<Cue>, raised: Boolean, modifier: Modifier = Modifier) {
    if (cues.isEmpty()) return
    Column(
        modifier
            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(start = 24.dp, end = 24.dp, bottom = if (raised) 124.dp else 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (cue in cues) {
            val bitmap = cue.bitmap
            val text = cue.text?.toString()?.trim()
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), null, Modifier.fillMaxWidth(cue.size.takeIf { it in 0.05f..1f } ?: 0.8f))
            } else if (!text.isNullOrEmpty()) {
                Text(
                    text,
                    style = MaterialTheme.typography.titleMedium,
                    color = ViewerColors.fg,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.clip(MaterialTheme.shapes.extraSmall).background(ViewerColors.bar).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

private fun currentVolume(context: Context): Float {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0.5f
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
}

/** Media volume only, never above the phone's own maximum, and without the system's volume panel. */
private fun setVolume(context: Context, level: Float) {
    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    try {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).roundToInt().coerceIn(0, max), 0)
    } catch (e: SecurityException) {
        // Do Not Disturb can refuse the change; the volume then stays where it was.
    }
}

/** The window's own brightness if a swipe already set it, else the phone's current setting. */
private fun currentBrightness(context: Context, windowValue: Float): Float {
    if (windowValue in 0f..1f) return windowValue
    val system = runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrNull()
    return system?.let { (it / 255f).coerceIn(0.01f, 1f) } ?: 0.5f
}

/**
 * Gives the screen's turn back after a video turned it: to [before] when the screen it came from
 * held a fixed way up. Otherwise, with auto-rotate off, letting go alone can leave the phone on its
 * side, so it first turns to where the rotation lock points, then lets go once that has taken (by
 * then "unspecified" means the same thing).
 */
private fun Activity.releaseOrientation(before: Int) {
    if (before != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
        requestedOrientation = before
        return
    }
    val resolver = contentResolver
    val autoRotate = runCatching { Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION) != 0 }.getOrDefault(true)
    if (autoRotate) {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        return
    }
    val locked = when (runCatching { Settings.System.getInt(resolver, Settings.System.USER_ROTATION) }.getOrDefault(Surface.ROTATION_0)) {
        Surface.ROTATION_90 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        Surface.ROTATION_180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        Surface.ROTATION_270 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }
    requestedOrientation = locked
    window.decorView.postDelayed({
        if (!isDestroyed && requestedOrientation == locked) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }, 800)
}
