package app.hida.vault.ui.screens.viewer

import app.hida.vault.ui.theme.tabular
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.ButtonGroup
import androidx.compose.foundation.layout.FlowRow
import android.graphics.BitmapFactory
import androidx.annotation.OptIn
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.media3.common.util.UnstableApi
import app.hida.vault.ui.components.ButtonEmphasis
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.HidaTopBar
import app.hida.vault.ui.components.IconAction
import app.hida.vault.ui.components.StatePanel
import app.hida.vault.ui.components.TonalKey
import app.hida.vault.ui.components.WideButton
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.components.formatTime
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.components.Choice
import app.hida.vault.ui.screens.gallery.ChoiceSheet
import app.hida.vault.ui.screens.gallery.MediaIcons
import app.hida.vault.ui.screens.gallery.MenuRow
import app.hida.vault.ui.screens.gallery.OverflowMenu
import app.hida.vault.ui.theme.ScreenMargin
import app.hida.vault.ui.theme.rememberHaptics
import app.hida.vault.ui.theme.segmentContainerColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** From this length a recording resumes where it was left. */
private const val LONG_AUDIO_MS = 10 * 60_000L

private enum class Repeat(val label: String) { Off("Repeat is off"), All("Repeating the folder"), One("Repeating this one") }

/**
 * The audio player: the file's own title, artist and cover when it has them, a seek bar to
 * drag, speed, and next, previous, shuffle and repeat within the folder it was opened from.
 */
@OptIn(UnstableApi::class)
@Composable
fun AudioPlayerScreen(path: String) {
    val app = LocalApp.current
    val ui = app.gallery
    val scheme = MaterialTheme.colorScheme

    val queue = remember { ui.queue.takeIf { path in it } ?: listOf(path) }
    var index by remember { mutableIntStateOf(queue.indexOf(path).coerceAtLeast(0)) }
    var shuffle by remember { mutableStateOf(false) }
    var repeat by remember { mutableStateOf(Repeat.Off) }
    // The order while shuffling: every other track once, in a fixed random order, from the current one.
    val shuffled = remember(shuffle) { if (shuffle) listOf(index) + (queue.indices - index).shuffled() else emptyList() }
    val current = queue[index]
    val file = rememberMediaFile(current)
    val state = rememberPlayerState(video = false)
    var menuOpen by remember { mutableStateOf(false) }
    var speedSheet by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<FileAsk?>(null) }

    PlayFromVault(state, current, startMs = remember(current) { ui.resume[current] ?: 0L }, autoPlay = true)

    // Long recordings (talks, audiobooks) carry on where they stopped until the vault locks; songs start over.
    LaunchedEffect(current) {
        snapshotFlow { state.positionMs }.collect { position ->
            if (!state.ready || state.durationMs < LONG_AUDIO_MS) return@collect
            if (position > 5_000 && position < state.durationMs - 5_000) ui.resume[current] = position else ui.resume.remove(current)
        }
    }

    fun neighbour(delta: Int): Int? {
        if (queue.size < 2) return null
        return if (shuffle) {
            val at = shuffled.indexOf(index)
            shuffled.getOrNull(at + delta) ?: if (repeat == Repeat.All) shuffled[Math.floorMod(at + delta, shuffled.size)] else null
        } else {
            (index + delta).takeIf { it in queue.indices } ?: if (repeat == Repeat.All) Math.floorMod(index + delta, queue.size) else null
        }
    }

    state.onEnded = {
        when {
            repeat == Repeat.One -> {
                state.seekTo(0)
                state.player.play()
            }
            else -> neighbour(1)?.let { index = it }
        }
    }

    if (file == null) {
        LaunchedEffect(Unit) { app.back() }
        Box(Modifier.fillMaxSize().background(scheme.background))
        return
    }

    val tags = state.metadata
    val title = tags.title?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: file.displayName.substringBeforeLast('.')
    val artist = listOfNotNull(
        (tags.artist ?: tags.albumArtist)?.toString()?.trim()?.takeIf { it.isNotEmpty() },
        tags.albumTitle?.toString()?.trim()?.takeIf { it.isNotEmpty() },
    ).joinToString(" · ")
    val artData = tags.artworkData
    val cover by produceState<ImageBitmap?>(null, artData) {
        value = artData?.let { bytes ->
            withContext(Dispatchers.Default) {
                runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    Column(Modifier.fillMaxSize().background(scheme.background)) {
        val position = if (queue.size > 1) "${index + 1} of ${queue.size}" else null
        // A file that can't play has no title on the page, so the bar names it.
        HidaTopBar(
            title = if (state.problem != null) file.displayName else position.orEmpty(),
            fileName = state.problem != null,
            subtitle = if (state.problem != null) position else null,
            onBack = { app.back() },
        ) {
            Box {
                IconAction(HidaIcons.MoreVert, "More options", { menuOpen = true })
                OverflowMenu(menuOpen, { menuOpen = false }, listOf(
                    {
                        MenuRow(HidaIcons.Info, "Details", {
                            menuOpen = false
                            ask = FileAsk.Details(
                                listOf(
                                    "Title" to tags.title?.toString(),
                                    "Artist" to (tags.artist ?: tags.albumArtist)?.toString(),
                                    "Album" to tags.albumTitle?.toString(),
                                    "Year" to (tags.recordingYear ?: tags.releaseYear)?.toString(),
                                    "Length" to formatTime(state.durationMs).takeIf { state.durationMs > 0 },
                                    "Format" to state.player.audioFormat?.let { f ->
                                        listOfNotNull(
                                            codecName(f),
                                            f.sampleRate.takeIf { it > 0 }?.let { "${it / 1000f} kHz".replace(".0 ", " ") },
                                            f.bitrate.takeIf { it > 0 }?.let { "${it / 1000} kbps" },
                                        ).joinToString(", ")
                                    },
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

        val problem = state.problem
        if (problem != null) {
            StatePanel(HidaIcons.MusicNote, problem.title, Modifier.weight(1f), body = problem.body) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    WideButton("Open in another app", { ask = FileAsk.OpenWith }, Modifier.widthIn(max = 320.dp), icon = HidaIcons.OpenInNew)
                    WideButton("Move out of the vault", { ask = FileAsk.MoveOut }, Modifier.widthIn(max = 320.dp), emphasis = ButtonEmphasis.TONAL)
                }
            }
            // One track that can't play doesn't stop the rest: previous and next stay at hand.
            if (queue.size > 1) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlainControl(MediaIcons.SkipPrevious, "Previous", enabled = neighbour(-1) != null) { neighbour(-1)?.let { index = it } }
                    PlainControl(MediaIcons.SkipNext, "Next", enabled = neighbour(1) != null) { neighbour(1)?.let { index = it } }
                }
            }
            return@Column
        }

        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
        ) {
            // On its side a phone has no height for a column: the cover goes left, the controls right.
            val sideBySide = maxWidth > maxHeight && maxHeight < 480.dp
            val art = if (sideBySide) maxHeight - 40.dp else min(maxWidth - 64.dp, maxHeight * 0.44f).coerceAtLeast(120.dp)
            val coverArt = @Composable {
                // The cover breathes out a little while the music plays.
                val grow by animateFloatAsState(if (state.playing) 1f else 0.9f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "cover")
                Box(
                    Modifier
                        .size(art)
                        .graphicsLayer {
                            scaleX = grow
                            scaleY = grow
                        }
                        .clip(MaterialTheme.shapes.extraLarge)
                        .background(scheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Crossfade(cover, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "cover") { image ->
                        if (image != null) {
                            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(HidaIcons.MusicNote, null, Modifier.size(art * 0.36f), tint = scheme.onSecondaryContainer)
                            }
                        }
                    }
                }
            }
            val controls = @Composable {
                Text(
                    title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = scheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (artist.isNotEmpty()) {
                    Text(
                        artist,
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                state.notice?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                }
                Spacer(Modifier.height(20.dp))
                SeekBar(
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    onSeek = { state.seekTo(it) },
                    wavy = state.playing,
                )
                Row(Modifier.fillMaxWidth().padding(horizontal = 11.dp)) {
                    Text(formatTime(state.positionMs), style = MaterialTheme.typography.labelMedium.tabular(), color = scheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(formatTime(state.durationMs), style = MaterialTheme.typography.labelMedium.tabular(), color = scheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
                TransportGroup(
                    playing = state.playing,
                    ended = state.ended,
                    nextEnabled = neighbour(1) != null,
                    onPrevious = {
                        // Past the first seconds, "previous" means "from the start", as on every player.
                        if (state.positionMs > 3_000 || neighbour(-1) == null) state.seekTo(0) else neighbour(-1)?.let { index = it }
                    },
                    onPlay = { state.toggle() },
                    onNext = { neighbour(1)?.let { index = it } },
                    // As wide as the seek bar on a phone; within a hand's reach on a tablet.
                    modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ToggleControl(MediaIcons.Shuffle, if (shuffle) "Shuffle is on" else "Shuffle is off", active = shuffle, enabled = queue.size > 1) {
                        shuffle = !shuffle
                    }
                    Chip(MediaIcons.Speed, if (state.speed == 1f) "Speed" else speedLabel(state.speed), "Playback speed, ${speedLabel(state.speed)}") { speedSheet = true }
                    ToggleControl(
                        if (repeat == Repeat.One) MediaIcons.RepeatOne else MediaIcons.Repeat, repeat.label, active = repeat != Repeat.Off, enabled = true,
                    ) { repeat = Repeat.entries[(repeat.ordinal + 1) % Repeat.entries.size] }
                    if (state.muted) Chip(HidaIcons.VolumeOff, "Muted, tap for sound", "Muted because your phone is on silent. Turn sound on") { state.setMutedState(false) }
                }
            }
            if (sideBySide) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    coverArt()
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) { controls() }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = ScreenMargin),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(8.dp))
                    coverArt()
                    Spacer(Modifier.height(28.dp))
                    controls()
                    Spacer(Modifier.height(24.dp))
                }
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
    FileDialogs(ask, file, onDismiss = { ask = null }, onGone = { app.back() })
}

/**
 * Previous, play and next as Material 3 Expressive's button group: the key under the finger widens
 * and its neighbours give way.
 */
@Composable
private fun TransportGroup(
    playing: Boolean,
    ended: Boolean,
    nextEnabled: Boolean,
    onPrevious: () -> Unit,
    onPlay: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previous = remember { MutableInteractionSource() }
    val play = remember { MutableInteractionSource() }
    val next = remember { MutableInteractionSource() }
    ButtonGroup(
        // Three keys that share the width always fit, so nothing ever overflows into a menu.
        overflowIndicator = {},
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        customItem({
            PlainControl(MediaIcons.SkipPrevious, "Previous", enabled = true, Modifier.weight(1f).animateWidth(previous).height(TransportHeight), previous, onPrevious)
        }, {})
        customItem({ PlayButton(playing, ended, Modifier.weight(1.5f).animateWidth(play).height(TransportHeight), play, onPlay) }, {})
        customItem({
            PlainControl(MediaIcons.SkipNext, "Next", enabled = nextEnabled, Modifier.weight(1f).animateWidth(next).height(TransportHeight), next, onNext)
        }, {})
    }
}

private val TransportHeight = 76.dp

/**
 * Play and pause: the one big key, in the calculator's equals colour, tightening under the finger.
 * Round while paused, it squares off into a soft square while the music plays, as Material's
 * toggle buttons change shape when they are on.
 */
@Composable
private fun PlayButton(playing: Boolean, ended: Boolean, modifier: Modifier, source: MutableInteractionSource, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val label = when {
        ended -> "Play again"
        playing -> "Pause"
        else -> "Play"
    }
    TonalKey(
        onClick, scheme.tertiary, scheme.onTertiary, modifier, label = label,
        restCorner = if (playing) 30 else 50, pressedCorner = if (playing) 20 else 30, source = source,
    ) {
        Icon(
            when {
                ended -> HidaIcons.Replay
                playing -> HidaIcons.Pause
                else -> HidaIcons.PlayArrow
            },
            null, Modifier.size(44.dp),
        )
    }
}

/** Previous and next: round keys in the calculator's operator colour. */
@Composable
private fun PlainControl(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier.size(56.dp),
    source: MutableInteractionSource = remember { MutableInteractionSource() },
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    TonalKey(onClick, scheme.secondaryContainer, scheme.onSecondaryContainer, modifier, label = label, enabled = enabled, source = source) {
        Icon(icon, null, Modifier.size(30.dp))
    }
}

/** Shuffle and repeat: Material's toggle icon button, round while off and a soft square while on. */
@Composable
private fun ToggleControl(icon: ImageVector, label: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val scheme = MaterialTheme.colorScheme
    IconToggleButton(
        checked = active,
        onCheckedChange = {
            haptics.select()
            onClick()
        },
        shapes = IconButtonDefaults.toggleableShapes(),
        modifier = Modifier.semantics {
            contentDescription = label.substringBefore(" is ").substringBefore("ing ").trim().ifEmpty { label }
            stateDescription = label
        },
        enabled = enabled,
        colors = IconButtonDefaults.iconToggleButtonColors(
            contentColor = scheme.onSurfaceVariant,
            checkedContainerColor = scheme.secondaryContainer,
            checkedContentColor = scheme.onSecondaryContainer,
        ),
    ) { Icon(icon, null, Modifier.size(24.dp)) }
}

/** A small tonal button under the controls. */
@Composable
private fun Chip(icon: ImageVector, text: String, label: String, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val scheme = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = {
            haptics.press()
            onClick()
        },
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.semantics { contentDescription = label },
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = segmentContainerColor, contentColor = scheme.onSurface),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
