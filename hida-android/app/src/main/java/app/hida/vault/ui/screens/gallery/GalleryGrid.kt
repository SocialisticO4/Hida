package app.hida.vault.ui.screens.gallery

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import app.hida.vault.ui.components.rememberPressShape
import android.net.Uri
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.hida.vault.core.MediaFile
import app.hida.vault.core.VaultFolder
import app.hida.vault.ui.components.GroupPosition
import app.hida.vault.ui.components.GroupTitle
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.RowIcon
import app.hida.vault.ui.components.SegmentRowMinHeight
import app.hida.vault.ui.components.SegmentRowPadding
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.components.formatBytes
import app.hida.vault.ui.components.kindLabel
import app.hida.vault.ui.components.segmentColors
import app.hida.vault.ui.components.segmentShapes
import app.hida.vault.ui.components.scrollBlur
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.theme.IconHue
import app.hida.vault.ui.theme.ScreenMargin
import app.hida.vault.ui.theme.ViewerColors
import app.hida.vault.ui.theme.rememberHaptics
import app.hida.vault.ui.theme.segmentContainerColor
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.DateFormat
import java.util.Date

// ───────────────────────── Thumbnails ─────────────────────────

sealed interface Thumb {
    data object Loading : Thumb
    /** No picture can be made: the tile shows a symbol. */
    data object None : Thumb
    class Ready(val uri: Uri) : Thumb
}

/**
 * The thumbnail of one entry. Its Uri is asked for once and kept in AppState until the vault
 * locks; Coil keeps the decoded bitmap in memory, so scrolling back over thousands of tiles
 * costs nothing.
 */
@Composable
internal fun rememberThumb(file: MediaFile): Thumb {
    val app = LocalApp.current
    val cached = app.thumbnails
    if (cached.containsKey(file.path)) return cached[file.path]?.let { Thumb.Ready(it) } ?: Thumb.None
    val state = produceState<Thumb>(Thumb.Loading, file.path) {
        val uri = runCatching { app.vault.thumbnailUri(file.path) }.getOrNull()
        cached[file.path] = uri
        value = uri?.let { Thumb.Ready(it) } ?: Thumb.None
    }
    return state.value
}

@Composable
internal fun ThumbImage(uri: Uri, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop, alignment: Alignment = Alignment.Center) {
    val context = LocalContext.current
    val request = remember(uri) { ImageRequest.Builder(context).data(uri).crossfade(140).build() }
    AsyncImage(model = request, contentDescription = null, modifier = modifier, alignment = alignment, contentScale = scale)
}

internal fun MediaFile.symbol(): ImageVector = when {
    isAudio -> HidaIcons.MusicNote
    isVideo -> HidaIcons.Movie
    isDocument -> when (ext.lowercase()) {
        "pdf" -> MediaIcons.PictureAsPdf
        in TEXT_EXTENSIONS -> MediaIcons.Article
        else -> HidaIcons.InsertDriveFile
    }
    else -> HidaIcons.Image
}

/** Told apart by colour in a list, the way file managers do: PDFs red, text blue. */
internal fun MediaFile.hue(): IconHue = when {
    isAudio -> IconHue.Violet
    isVideo -> IconHue.Pink
    isDocument -> when (ext.lowercase()) {
        "pdf" -> IconHue.Red
        "xls", "xlsx", "csv", "tsv", "ods" -> IconHue.Green
        "ppt", "pptx", "odp" -> IconHue.Orange
        "zip", "rar", "7z", "tar", "gz" -> IconHue.Yellow
        in TEXT_EXTENSIONS, "doc", "docx", "odt", "rtf" -> IconHue.Blue
        else -> IconHue.Teal
    }
    else -> IconHue.Green
}

/** Extensions shown in the text viewer without looking inside the file first. */
internal val TEXT_EXTENSIONS = setOf(
    "txt", "text", "md", "markdown", "log", "csv", "tsv", "json", "xml", "yaml", "yml", "ini", "conf", "cfg",
    "properties", "toml", "html", "htm", "css", "js", "ts", "kt", "kts", "java", "py", "c", "h", "cpp", "hpp",
    "cs", "rs", "go", "rb", "php", "swift", "sh", "bat", "ps1", "sql", "srt", "vtt", "ass", "ssa", "gradle",
    "tex", "nfo", "env", "gitignore", "lua", "dart", "vcf", "ics",
)

private val SHORT_DATE: DateFormat get() = DateFormat.getDateInstance(DateFormat.MEDIUM)

/** Where large text needs a second line, it breaks between the parts, never inside a size or a date. */
internal fun MediaFile.detailLine(): String =
    listOf(ext.uppercase().ifEmpty { "File" }, formatBytes(contentSize), SHORT_DATE.format(Date(lastModified)))
        .joinToString(" · ") { it.replace(' ', '\u00A0') }

// ───────────────────────── Grid ─────────────────────────

private val TileGap = 3.dp
private val TileCorner = 12.dp
private val TileShape = RoundedCornerShape(TileCorner)

/**
 * A hairline just inside a picture's edge, light on a dark theme and dark on a light one, so a dark photo does not run
 * into a black page, nor a white one into a white page. Neutral: a tint would look like dirt on the picture.
 */
@Composable
private fun Modifier.photoEdge(shape: Shape): Modifier {
    val ink = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color.White else Color.Black
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        // Half of the line falls outside the picture, where the clip takes it off.
        val stroke = Stroke(2.dp.toPx())
        onDrawWithContent {
            drawContent()
            drawOutline(outline, ink, alpha = 0.1f, style = stroke)
        }
    }
}

/**
 * One place of the vault as a grid ([columns] across) or a list ([list]): its folders, then its
 * files. In a [low] window the folders take less of it. Stateless about what is selected; it reports taps, long presses and sweeps.
 *
 * A long press starts selecting, and dragging on from it selects every file up to the one under
 * the finger, scrolling when the finger nears the top or bottom. Two fingers pinch the column
 * count.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaGrid(
    entries: List<GridEntry>,
    state: LazyGridState,
    columns: Int,
    low: Boolean,
    list: Boolean,
    selection: Set<String>,
    selecting: Boolean,
    marked: Set<String>,
    tileBounds: HashMap<String, Rect>,
    bottomSpace: Dp,
    onOpen: (MediaFile) -> Unit,
    onToggle: (MediaFile) -> Unit,
    onSelect: (Set<String>) -> Unit,
    onToggleDay: (DayEntry) -> Unit,
    onOpenFolder: (VaultFolder) -> Unit,
    onFolderMenu: (VaultFolder) -> Unit,
    onPinch: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val order = remember(entries) { entries.mapNotNull { (it as? FileEntry)?.file?.path } }
    // In the list, each unbroken run of files is one segmented group.
    val rowPositions = remember(entries) { segmentPositions(entries) }
    val indexOf = remember(order) { HashMap<String, Int>(order.size * 2).apply { order.forEachIndexed { i, p -> put(p, i) } } }
    val currentSelection by rememberUpdatedState(selection)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnPinch by rememberUpdatedState(onPinch)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var scrollSpeed by remember { mutableFloatStateOf(0f) }
    val sweep = remember { Sweep() }

    fun fileAt(position: Offset): String? {
        val window = coordinates?.takeIf { it.isAttached }?.localToWindow(position) ?: return null
        return tileBounds.entries.firstOrNull { it.value.contains(window) }?.key
    }

    fun sweepTo(position: Offset) {
        val start = sweep.start ?: return
        val index = indexOf[fileAt(position) ?: return] ?: return
        if (index == sweep.last) return
        sweep.last = index
        haptics.select()
        val range = if (index >= start) start..index else index..start
        currentOnSelect(sweep.base + order.subList(range.first, range.last + 1))
    }

    // Keeps the grid moving while the finger rests near an edge, and keeps selecting as tiles pass.
    LaunchedEffect(scrollSpeed) {
        if (scrollSpeed == 0f) return@LaunchedEffect
        while (isActive) {
            state.scrollBy(scrollSpeed)
            sweepTo(sweep.position)
            delay(12)
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(if (list) 1 else columns),
        state = state,
        modifier = modifier
            .fillMaxSize()
            .scrollBlur()
            .onGloballyPositioned { coordinates = it }
            .pointerInput(list) {
                if (list) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var zoom = 1f
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            zoom *= event.calculateZoom()
                            event.changes.forEach { it.consume() }
                            // One step per third of a pinch, and several in one long pinch.
                            if (zoom > 1.3f) {
                                currentOnPinch(-1)
                                zoom = 1f
                            } else if (zoom < 0.77f) {
                                currentOnPinch(1)
                                zoom = 1f
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(order) {
                val edge = 96.dp.toPx()
                detectDragGesturesAfterLongPress(
                    onDragStart = { position ->
                        val path = fileAt(position)
                        val index = path?.let { indexOf[it] }
                        if (path != null && index != null) {
                            haptics.heavy()
                            sweep.start = index
                            sweep.last = index
                            sweep.position = position
                            sweep.base = currentSelection
                            currentOnSelect(currentSelection + path)
                        }
                    },
                    onDragEnd = {
                        sweep.start = null
                        scrollSpeed = 0f
                    },
                    onDragCancel = {
                        sweep.start = null
                        scrollSpeed = 0f
                    },
                    onDrag = { change, _ ->
                        if (sweep.start != null) {
                            change.consume()
                            sweep.position = change.position
                            val fromTop = change.position.y
                            val fromBottom = size.height - change.position.y
                            scrollSpeed = when {
                                fromBottom < edge -> (edge - fromBottom) / 5f
                                fromTop < edge -> -(edge - fromTop) / 5f
                                else -> 0f
                            }
                            sweepTo(change.position)
                        }
                    },
                )
            }
            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Horizontal)),
        contentPadding = PaddingValues(
            start = if (list) 0.dp else TileGap,
            end = if (list) 0.dp else TileGap,
            top = 4.dp,
            bottom = bottomSpace,
        ),
        horizontalArrangement = Arrangement.spacedBy(TileGap),
        verticalArrangement = Arrangement.spacedBy(if (list) ListItemDefaults.SegmentedGap else TileGap),
    ) {
        items(
            items = entries,
            key = { it.key },
            span = { if (it is FileEntry) GridItemSpan(1) else GridItemSpan(maxLineSpan) },
            contentType = {
                when (it) {
                    is FileEntry -> 0
                    is DayEntry -> 1
                    is FolderRowEntry -> 2
                    is TitleEntry -> 3
                }
            },
        ) { entry ->
            when (entry) {
                is TitleEntry -> BlockTitle(entry.text, first = entry === entries.first(), Modifier.animateItem().then(if (list) Modifier.padding(horizontal = ScreenMargin) else Modifier))
                is FolderRowEntry -> FolderRow(entry, rowPositions[entry.key], selecting, low, onOpenFolder, onFolderMenu, Modifier.animateItem())
                is DayEntry -> DayHeader(
                    entry, selecting,
                    allSelected = selecting && entry.paths.all { it in selection },
                    onToggle = { onToggleDay(entry) },
                    modifier = Modifier.animateItem(),
                )
                is FileEntry -> {
                    val file = entry.file
                    val selected = file.path in selection
                    val itemModifier = Modifier
                        .animateItem()
                        .trackBounds(file.path, tileBounds)
                    // The lift at the end of a long press is not a tap on the tile.
                    val click = { if (sweep.start == null) { if (selecting) onToggle(file) else onOpen(file) } }
                    val startSelecting = { onSelect(selection + file.path) }
                    if (list) {
                        FileRow(file, rowPositions[file.path] ?: GroupPosition(0, 1), selected, selecting, file.path in marked, click, startSelecting, itemModifier)
                    } else {
                        FileTile(file, selected, selecting, file.path in marked, dense = columns >= 5, click, startSelecting, itemModifier)
                    }
                }
            }
        }
    }
}

private class Sweep {
    var start: Int? = null
    var last: Int = -1
    var position: Offset = Offset.Zero
    var base: Set<String> = emptySet()
}

private const val DisabledAlpha = 0.38f

/** New and moved files glow, then fade slowly enough to be noticed. */
private val MarkFade = tween<Float>(900)

/**
 * The place of every row in its run, by entry key, for the corners of the list rows: a run of
 * files, or of folders one to a row.
 */
private fun segmentPositions(entries: List<GridEntry>): Map<String, GroupPosition> {
    val out = HashMap<String, GroupPosition>(entries.size * 2)
    fun kind(entry: GridEntry): Int = when {
        entry is FileEntry -> 1
        entry is FolderRowEntry && entry.perRow == 1 -> 2
        else -> 0
    }
    var i = 0
    while (i < entries.size) {
        val k = kind(entries[i])
        if (k == 0) {
            i++
            continue
        }
        var end = i
        while (end < entries.size && kind(entries[end]) == k) end++
        for (j in i until end) out[entries[j].key] = GroupPosition(j - i, end - i)
        i = end
    }
    return out
}

/** Records where a tile is in the window while it is on screen. */
@Composable
private fun Modifier.trackBounds(path: String, bounds: HashMap<String, Rect>): Modifier {
    DisposableEffect(path) { onDispose { bounds.remove(path) } }
    return onGloballyPositioned { bounds[path] = it.boundsInWindow() }
}

@Composable
private fun BlockTitle(text: String, first: Boolean, modifier: Modifier = Modifier) {
    // Twice as far from the group before it as from its own; the first has only the top bar above it.
    GroupTitle(text, modifier.padding(top = if (first) 4.dp else 18.dp).semantics { heading() })
}

@Composable
private fun DayHeader(
    day: DayEntry,
    selecting: Boolean,
    allSelected: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = ScreenMargin, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            day.label,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (selecting) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Checkbox, onClickLabel = "Select this day", onClick = onToggle)
                    .semantics {
                        contentDescription = "All of ${day.label}"
                        selected = allSelected
                    },
                contentAlignment = Alignment.Center,
            ) { CheckMark(allSelected) }
        }
    }
}

/** The round tick of selection mode: filled when chosen, an outline when not. */
@Composable
private fun CheckMark(checked: Boolean, modifier: Modifier = Modifier, onPicture: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(
                when {
                    checked -> scheme.primary
                    onPicture -> ViewerColors.control
                    else -> Color.Transparent
                }
            )
            .then(
                if (checked) Modifier
                else Modifier.border(2.dp, if (onPicture) ViewerColors.fg else scheme.outline, CircleShape)
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Icon(HidaIcons.Check, null, Modifier.size(18.dp), tint = scheme.onPrimary)
    }
}

// ───────────────────────── Files ─────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileTile(
    file: MediaFile,
    selected: Boolean,
    selecting: Boolean,
    marked: Boolean,
    dense: Boolean,
    onClick: () -> Unit,
    onLongClickAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val thumb = rememberThumb(file)
    val motion = MaterialTheme.motionScheme
    // A chosen tile steps in, and its frame rounds off by as much: the two corners share one centre.
    val inset by animateDpAsState(if (selected) 10.dp else 0.dp, motion.fastSpatialSpec(), label = "inset")
    val step = inset.coerceAtLeast(0.dp)
    val mark by animateFloatAsState(if (marked) 1f else 0f, if (marked) motion.fastEffectsSpec() else MarkFade, label = "mark")
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(TileCorner + step))
            .background(if (selected) scheme.secondaryContainer else Color.Transparent)
            .clickable(role = if (selecting) Role.Checkbox else Role.Button, onClick = onClick)
            .semantics {
                contentDescription = "${file.kindLabel}, ${file.displayName}"
                if (selecting) this.selected = selected
                else onLongClick("Select") {
                    onLongClickAction()
                    true
                }
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(step)
                .clip(TileShape)
                .background(segmentContainerColor)
                .then(if (file.isImage || file.isVideo) Modifier.photoEdge(TileShape) else Modifier),
        ) {
            val picture = file.isImage || file.isVideo
            when {
                !picture && !dense -> NamedCard(file, thumb)
                thumb is Thumb.Ready -> {
                    ThumbImage(thumb.uri, Modifier.fillMaxSize())
                    if (!picture) Badge(file.symbol(), Modifier.align(Alignment.BottomStart), dense = true)
                }
                thumb is Thumb.None -> Column(
                    Modifier.fillMaxSize().padding(6.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(file.symbol(), null, Modifier.size(if (dense) 22.dp else 30.dp), tint = scheme.primary)
                    if (!dense) {
                        Text(
                            file.ext.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
            if (file.isVideo) {
                Badge(HidaIcons.PlayArrow, Modifier.align(Alignment.BottomStart), dense)
            } else if (file.isMotionPhoto) {
                Badge(HidaIcons.MotionPhotosOn, Modifier.align(Alignment.TopEnd), dense)
            }
        }
        if (mark > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = mark }
                    .border(3.dp, scheme.primary, RoundedCornerShape(TileCorner + step)),
            )
        }
        if (selecting) CheckMark(selected, Modifier.align(Alignment.TopStart).padding(6.dp), onPicture = !selected)
    }
}

/**
 * A list row's picture: 40 dp, rounded, with a hairline round it, so a white page keeps its edge
 * on a white row in the light theme.
 */
@Composable
private fun Modifier.rowPicture(): Modifier {
    val shape = MaterialTheme.shapes.small
    return size(40.dp).clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
}

/**
 * A document or a song as a file card: its first page or its cover, and under it the file's symbol
 * and name. A page alone says nothing about which file it is, and a white first page is a blank
 * square. Without a picture the symbol stands in its place, large, so the names of a row stay on
 * one line whatever each file has to show.
 */
@Composable
internal fun NamedCard(file: MediaFile, thumb: Thumb) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        // A page's top says more than its middle: a title, a letterhead.
        if (thumb is Thumb.Ready) {
            ThumbImage(thumb.uri, Modifier.weight(1f).fillMaxWidth(), alignment = Alignment.TopCenter)
        } else {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (thumb is Thumb.None) Icon(file.symbol(), null, Modifier.size(32.dp), tint = scheme.primary)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // In large text the name needs the room more, and its ending says the same.
            if (LocalDensity.current.fontScale < 1.5f) Icon(file.symbol(), null, Modifier.size(16.dp), tint = scheme.primary)
            Text(
                file.displayName,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}

@Composable
private fun Badge(icon: ImageVector, modifier: Modifier = Modifier, dense: Boolean = false) {
    Box(
        modifier
            .padding(if (dense) 3.dp else 5.dp)
            .size(if (dense) 18.dp else 22.dp)
            .clip(CircleShape)
            .background(ViewerColors.control),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(if (dense) 12.dp else 15.dp), tint = ViewerColors.fg) }
}

/**
 * One row of the list view: a segment of the run of files it sits in, as a row of Settings is. A
 * picture of the file leads where there is one, else its symbol in the accent. A chosen row fills
 * and rounds off, as a chosen option does.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FileRow(
    file: MediaFile,
    position: GroupPosition,
    selected: Boolean,
    selecting: Boolean,
    marked: Boolean,
    onClick: () -> Unit,
    onLongClickAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val thumb = rememberThumb(file)
    val motion = MaterialTheme.motionScheme
    val mark by animateFloatAsState(if (marked) 1f else 0f, if (marked) motion.fastEffectsSpec() else MarkFade, label = "mark")
    val fill = if (mark > 0f) lerp(segmentContainerColor, scheme.primaryContainer, mark) else segmentContainerColor
    val colors = ListItemDefaults.segmentedColors(
        containerColor = fill,
        disabledContainerColor = fill,
        selectedContainerColor = scheme.secondaryContainer,
    )
    val rowModifier = modifier
        .padding(horizontal = ScreenMargin)
        .heightIn(min = SegmentRowMinHeight)
        .semantics {
            if (!selecting) onLongClick("Select") {
                onLongClickAction()
                true
            }
        }
    val leading: @Composable () -> Unit = {
        when {
            // Every row shows whether it is chosen, not only the ones that are.
            selecting -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { CheckMark(selected) }
            thumb is Thumb.Ready -> ThumbImage(thumb.uri, Modifier.rowPicture())
            else -> RowIcon(file.symbol(), file.hue())
        }
    }
    val supporting: @Composable () -> Unit = {
        Text(file.detailLine(), maxLines = if (LocalDensity.current.fontScale >= 1.3f) 2 else 1, overflow = TextOverflow.Ellipsis)
    }
    val title: @Composable () -> Unit = {
        Text(
            file.displayName,
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
    }
    if (selecting) {
        SegmentedListItem(
            verticalAlignment = Alignment.CenterVertically,
            selected = selected,
            onClick = onClick,
            shapes = segmentShapes(position),
            modifier = rowModifier,
            colors = colors,
            contentPadding = SegmentRowPadding,
            leadingContent = leading,
            supportingContent = supporting,
            content = title,
        )
    } else {
        SegmentedListItem(
            verticalAlignment = Alignment.CenterVertically,
            onClick = onClick,
            shapes = segmentShapes(position),
            modifier = rowModifier,
            colors = colors,
            contentPadding = SegmentRowPadding,
            leadingContent = leading,
            supportingContent = supporting,
            content = title,
        )
    }
}

// ───────────────────────── Folders ─────────────────────────

@Composable
private fun FolderRow(
    row: FolderRowEntry,
    position: GroupPosition?,
    selecting: Boolean,
    low: Boolean,
    onOpen: (VaultFolder) -> Unit,
    onMenu: (VaultFolder) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (row.perRow == 1 && position != null) {
        FolderListRow(row.cards.first(), position, enabled = !selecting, onOpen, onMenu, modifier)
        return
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = ScreenMargin - TileGap, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (card in row.cards) FolderCardView(card, enabled = !selecting, low, onOpen, onMenu, Modifier.weight(1f))
        // A short last row keeps the same card width.
        repeat(row.perRow - row.cards.size) { Spacer(Modifier.weight(1f)) }
    }
}

/**
 * A folder in the list: a row of its group, as a row of Settings that opens a page is, with how
 * much it holds in the accent and an arrow. A long press offers its options.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FolderListRow(
    card: FolderCard,
    position: GroupPosition,
    enabled: Boolean,
    onOpen: (VaultFolder) -> Unit,
    onMenu: (VaultFolder) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val cover = card.cover?.let { rememberThumb(it) }
    // Folders can't be chosen, so while files are, they stand back.
    val shown = if (enabled) 1f else DisabledAlpha
    SegmentedListItem(
        verticalAlignment = Alignment.CenterVertically,
        onClick = {
            haptics.press()
            onOpen(card.folder)
        },
        onLongClick = {
            haptics.heavy()
            onMenu(card.folder)
        },
        onLongClickLabel = "Folder options",
        shapes = segmentShapes(position),
        modifier = modifier.padding(horizontal = ScreenMargin).heightIn(min = SegmentRowMinHeight),
        enabled = enabled,
        colors = segmentColors(),
        contentPadding = SegmentRowPadding,
        leadingContent = {
            if (cover is Thumb.Ready) ThumbImage(cover.uri, Modifier.graphicsLayer { alpha = shown }.rowPicture())
            else RowIcon(HidaIcons.Folder, IconHue.Yellow, enabled)
        },
        // Under the name, like a file's details: beside it, the count took the room a long name needs.
        supportingContent = { Text(if (card.count == 0) "Empty" else countLabel(card.count), maxLines = 1) },
        trailingContent = { Icon(HidaIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant.copy(alpha = shown)) },
    ) {
        Text(
            card.folder.name, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface.copy(alpha = shown),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderCardView(
    card: FolderCard,
    enabled: Boolean,
    low: Boolean,
    onOpen: (VaultFolder) -> Unit,
    onMenu: (VaultFolder) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val cover = card.cover?.let { rememberThumb(it) }
    val source = remember { MutableInteractionSource() }
    // The corners of the card and its cover share a centre either way: 16 dp inside 28, or 12 inside 20.
    val space = if (low) 8.dp else 12.dp
    val name = @Composable { place: Modifier ->
        Text(
            card.folder.name, place,
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    val count = @Composable {
        Text(
            if (low) "${card.count}" else if (card.count == 0) "Empty" else countLabel(card.count),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
    Row(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else DisabledAlpha }
            .clip(rememberPressShape(source, rest = if (low) 20.dp else 28.dp, pressed = if (low) 10.dp else 14.dp))
            .background(segmentContainerColor)
            .combinedClickable(
                interactionSource = source,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = "Open folder",
                onLongClickLabel = "Folder options",
                onLongClick = {
                    haptics.heavy()
                    onMenu(card.folder)
                },
                hapticFeedbackEnabled = false,
                onClick = {
                    haptics.press()
                    onOpen(card.folder)
                },
            )
            .semantics(mergeDescendants = true) { stateDescription = countLabel(card.count) }
            .padding(space),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space),
    ) {
        Box(
            Modifier.size(if (low) 32.dp else 48.dp).clip(if (low) MaterialTheme.shapes.small else MaterialTheme.shapes.medium).background(scheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (cover is Thumb.Ready) ThumbImage(cover.uri, Modifier.fillMaxSize())
            else Icon(HidaIcons.Folder, null, Modifier.size(if (low) 20.dp else 24.dp), tint = scheme.onSecondaryContainer)
        }
        if (low) {
            name(Modifier.weight(1f))
            Box(Modifier.padding(end = 4.dp)) { count() }
        } else {
            Column(Modifier.weight(1f)) {
                name(Modifier)
                count()
            }
        }
    }
}
