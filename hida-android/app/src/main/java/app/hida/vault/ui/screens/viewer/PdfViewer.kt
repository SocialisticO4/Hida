package app.hida.vault.ui.screens.viewer

import app.hida.vault.ui.theme.segmentContainerColor
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.hida.vault.core.MediaFile
import app.hida.vault.ui.components.ButtonEmphasis
import app.hida.vault.ui.components.DialogButton
import app.hida.vault.ui.components.DialogText
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.HidaTopBar
import app.hida.vault.ui.components.IconAction
import app.hida.vault.ui.components.Loading
import app.hida.vault.ui.components.PinPad
import app.hida.vault.ui.components.SecretBox
import app.hida.vault.ui.components.SecretKeyboard
import app.hida.vault.ui.components.StatePanel
import app.hida.vault.ui.components.WideButton
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.screens.gallery.Caret
import app.hida.vault.ui.screens.gallery.KeyboardDialog
import app.hida.vault.ui.screens.gallery.roomForOneLine
import app.hida.vault.ui.screens.gallery.MediaIcons
import app.hida.vault.ui.screens.gallery.MenuRow
import app.hida.vault.ui.screens.gallery.TypedLine
import app.hida.vault.ui.screens.gallery.dropLastCharacter
import app.hida.vault.ui.screens.gallery.keyHeightFor
import app.hida.vault.ui.theme.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.math.abs
import kotlin.math.roundToInt

// ───────────────────────── The document ─────────────────────────

/** Calls that exist from Android 15, kept apart so older phones never load them. */
@RequiresApi(35)
private object Pdf35 {
    fun open(pfd: ParcelFileDescriptor, password: String): PdfRenderer =
        PdfRenderer(pfd, LoadParams.Builder().setPassword(password).build())

    /** Where [query] occurs on a page: for each occurrence, its boxes in page points. */
    fun search(page: PdfRenderer.Page, query: String): List<List<RectF>> = page.searchText(query).map { it.bounds }
}

private sealed interface PdfOpen {
    class Ready(val file: PdfFile) : PdfOpen
    /** Locked with a password. [wrong] after a password was tried and refused. */
    class NeedsPassword(val wrong: Boolean) : PdfOpen
    data object Failed : PdfOpen
}

/**
 * An open PDF, drawn by the platform's own renderer (`android.graphics.pdf.PdfRenderer`) from a
 * seekable descriptor of the vault provider: the file is decrypted block by block as the
 * renderer reads it and never exists on disk. The renderer allows one page at a time, so every
 * call is serialised.
 */
private class PdfFile(private val pfd: ParcelFileDescriptor, private val renderer: PdfRenderer) : Closeable {
    val pageCount: Int = renderer.pageCount
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private var closed = false

    private fun <T> onPage(index: Int, block: (PdfRenderer.Page) -> T): T? = synchronized(this) {
        if (closed || index !in 0 until pageCount) null
        else runCatching { renderer.openPage(index).use(block) }.getOrNull()
    }

    /** Width and height of a page in points (1/72 inch). */
    suspend fun pageSize(index: Int): Size? = withContext(worker) { onPage(index) { Size(it.width.toFloat(), it.height.toFloat()) } }

    /** The whole page, [widthPx] wide. */
    suspend fun render(index: Int, widthPx: Int): Bitmap? = withContext(worker) {
        onPage(index) { page ->
            val scale = widthPx / page.width.toFloat()
            val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(1), (page.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        }
    }

    /** A part of the page drawn as if the whole page were [pageWidthPx] wide: sharp at any zoom. */
    suspend fun renderPart(index: Int, pageWidthPx: Float, left: Float, top: Float, width: Int, height: Int): Bitmap? = withContext(worker) {
        onPage(index) { page ->
            val scale = pageWidthPx / page.width
            val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate(-left, -top)
            }
            page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        }
    }

    suspend fun search(index: Int, query: String): List<List<RectF>> = withContext(worker) {
        if (Build.VERSION.SDK_INT >= 35) onPage(index) { Pdf35.search(it, query) }.orEmpty() else emptyList()
    }

    override fun close() = synchronized(this) {
        if (!closed) {
            closed = true
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }
}

private suspend fun openPdf(context: Context, uri: Uri, password: String?): PdfOpen = withContext(Dispatchers.IO) {
    val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return@withContext PdfOpen.Failed
    try {
        val renderer = if (password != null && Build.VERSION.SDK_INT >= 35) Pdf35.open(pfd, password) else PdfRenderer(pfd)
        PdfOpen.Ready(PdfFile(pfd, renderer))
    } catch (e: SecurityException) {
        runCatching { pfd.close() }
        PdfOpen.NeedsPassword(wrong = password != null)
    } catch (e: Exception) {
        runCatching { pfd.close() }
        PdfOpen.Failed
    }
}

// ───────────────────────── Screen ─────────────────────────

private class PdfPatch(val bitmap: ImageBitmap, val left: Float, val top: Float, val right: Float, val bottom: Float)

internal class PdfMatch(val page: Int, val boxes: List<RectF>)

/** The matches of one text in a PDF, gathered page by page, and the one being looked at. */
@Stable
internal class PdfFind {
    val matches = mutableStateListOf<PdfMatch>()
    private var index by mutableIntStateOf(-1)

    /** The text that every page has been searched for. */
    var found by mutableStateOf("")
        private set

    val current: PdfMatch? get() = matches.getOrNull(index)

    fun clear() {
        matches.clear()
        index = -1
        found = ""
    }

    /** Searches [pages] pages for [text] with [search], and calls [onFirst] with the page of the first match. */
    suspend fun run(text: String, pages: Int, search: suspend (page: Int, text: String) -> List<List<RectF>>, onFirst: (page: Int) -> Unit) {
        clear()
        for (page in 0 until pages) {
            val hits = search(page, text)
            if (hits.isEmpty()) continue
            matches += hits.map { PdfMatch(page, it) }
            if (index < 0) {
                index = 0
                onFirst(page)
            }
        }
        found = text
    }

    fun step(delta: Int): PdfMatch? {
        if (matches.isEmpty()) return null
        index = Math.floorMod(index + delta, matches.size)
        return current
    }

    /** What the find line says while it holds [text]; a plus while pages are left to search. */
    fun status(text: String): String = when {
        text.length < SHORTEST -> ""
        matches.isEmpty() -> if (found == text) "No matches" else "Searching"
        else -> "${index + 1} of ${matches.size}${if (found == text) "" else "+"}"
    }

    companion object {
        /** One letter would match nearly every word of a long document. */
        const val SHORTEST = 2
    }
}

@Stable
private class PdfZoom {
    var scale by mutableFloatStateOf(1f)
    /** Sideways shift of the zoomed pages, in screen pixels (0 or negative). */
    var x by mutableFloatStateOf(0f)
    var viewport = IntSize.Zero

    fun clampX(value: Float, s: Float = scale): Float = value.coerceIn(-(viewport.width * (s - 1f)).coerceAtLeast(0f), 0f)
}

private val InvertColors = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
)

private const val MAX_PDF_ZOOM = 6f

/**
 * The PDF viewer: every page in one long column, drawn at the screen's own sharpness and drawn
 * again for the part on show whenever the zoom settles. Pinch or double-tap to zoom, drag the
 * handle at the side or use "Go to page" to jump, find text (Android 15 and later), and
 * optionally show the pages light on dark.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PdfViewer(file: MediaFile, menu: @Composable (onDismiss: () -> Unit, extra: @Composable () -> Unit) -> Unit) {
    val app = LocalApp.current
    val ui = app.gallery
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val scheme = MaterialTheme.colorScheme
    val dark = ui.pdfDarkPages ?: false

    var opened by remember { mutableStateOf<PdfOpen?>(null) }
    var password by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var jumpAsk by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    // The find line is typed on Hida's own keyboard, docked under the pages while it is up.
    var typing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val find = remember { PdfFind() }

    // The file stays open for as long as the screen does; a new password opens it again.
    LaunchedEffect(file.path, password) {
        val uri = runCatching { app.vault.mediaUri(file.path) }.getOrNull()
        if (uri == null) {
            opened = PdfOpen.Failed
            return@LaunchedEffect
        }
        var pdf: PdfFile? = null
        try {
            val result = openPdf(context, uri, password)
            pdf = (result as? PdfOpen.Ready)?.file
            opened = result
            awaitCancellation()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { pdf?.close() }
            app.vault.releaseMediaUri(uri)
        }
    }

    val doc = (opened as? PdfOpen.Ready)?.file
    val list = rememberLazyListState()
    val zoom = remember { PdfZoom() }
    val sizes = remember(doc) { mutableStateMapOf<Int, Size>() }
    val currentPage by remember(doc) {
        derivedStateOf {
            val info = list.layoutInfo
            val middle = info.viewportStartOffset + (zoom.viewport.height / zoom.scale) / 2f
            (info.visibleItemsInfo.firstOrNull { it.offset <= middle && it.offset + it.size >= middle } ?: info.visibleItemsInfo.firstOrNull())?.index ?: 0
        }
    }

    // Page shapes, read in the background; until one is known the first page's shape stands in.
    LaunchedEffect(doc) {
        val pdf = doc ?: return@LaunchedEffect
        for (i in 0 until pdf.pageCount) pdf.pageSize(i)?.let { sizes[i] = it }
    }

    // Matches show as the letters go in, as they do in a text file.
    val needle = query.trim()
    LaunchedEffect(doc, needle, searching) {
        val pdf = doc
        if (pdf == null || !searching || needle.length < PdfFind.SHORTEST) {
            find.clear()
            return@LaunchedEffect
        }
        delay(220)
        find.run(needle, pdf.pageCount, pdf::search) { page -> launch { list.scrollToItem(page) } }
        // Letters still being typed often match nothing yet: the buzz is for whoever has finished.
        if (find.matches.isEmpty() && !typing) haptics.error()
    }

    fun stepMatch(delta: Int) {
        val match = find.step(delta) ?: return
        scope.launch { list.scrollToItem(match.page) }
    }

    fun closeFind() {
        searching = false
        typing = false
    }

    BackHandler(enabled = searching, onBack = ::closeFind)

    Column(Modifier.fillMaxSize().background(scheme.background)) {
        if (searching) {
            FindBar(
                query = query,
                typing = typing,
                onType = { typing = true },
                onClear = {
                    query = ""
                    typing = true
                },
                status = find.status(needle),
                onPrevious = { stepMatch(-1) },
                onNext = { stepMatch(1) },
                onClose = ::closeFind,
            )
        } else {
            HidaTopBar(
                title = file.displayName,
                fileName = true,
                subtitle = doc?.let { "Page ${currentPage + 1} of ${it.pageCount}" },
                onBack = { app.back() },
            ) {
                if (doc != null && Build.VERSION.SDK_INT >= 35) IconAction(HidaIcons.Search, "Find in document", {
                    searching = true
                    typing = true
                })
                Box {
                    IconAction(HidaIcons.MoreVert, "More options", { menuOpen = true })
                    if (menuOpen) {
                        menu({ menuOpen = false }) {
                            if (doc != null) {
                                MenuRow(MediaIcons.Article, "Go to page", {
                                    menuOpen = false
                                    jumpAsk = true
                                })
                                MenuRow(HidaIcons.InvertColors, if (dark) "Show pages as printed" else "Show pages light on dark", {
                                    menuOpen = false
                                    ui.pdfDarkPages = !dark
                                })
                            }
                        }
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
        when (val state = opened) {
            null -> Loading(Modifier.fillMaxSize())
            PdfOpen.Failed -> ProblemPanel(
                MediaIcons.PictureAsPdf, "This PDF can’t be shown",
                "It may be damaged, or use something this phone can’t show. Another app may be able to open it.",
            )
            is PdfOpen.NeedsPassword -> {
                if (Build.VERSION.SDK_INT >= 35) {
                    ProblemPanel(HidaIcons.Lock, "This PDF is locked", "It needs its own password.", openWith = false)
                    PdfPasswordDialog(wrong = state.wrong, onDismiss = { app.back() }, onConfirm = { password = it })
                } else {
                    ProblemPanel(
                        HidaIcons.Lock, "This PDF is locked",
                        "Password-protected PDFs can be opened here from Android 15. On this phone, another app has to open it.",
                    )
                }
            }
            is PdfOpen.Ready -> PdfPages(
                doc = state.file,
                list = list,
                zoom = zoom,
                sizes = sizes,
                dark = dark,
                matches = find.matches,
                currentMatch = find.current,
                currentPage = currentPage,
                onJumpAsk = { jumpAsk = true },
            )
        }
        }
        if (searching && typing) {
            SecretKeyboard(
                onKey = { c -> if (query.length < 80) query += c },
                onDelete = { query = dropLastCharacter(query) },
                onEnter = {
                    typing = false
                    if (find.found == needle && find.matches.isEmpty()) haptics.error()
                },
                enterLabel = "Find",
                enterEnabled = needle.length >= PdfFind.SHORTEST,
                enterIcon = HidaIcons.Search,
                onHide = { typing = false },
            )
        }
    }

    if (jumpAsk && doc != null) {
        PageNumberDialog(doc.pageCount, currentPage + 1, onDismiss = { jumpAsk = false }) { page ->
            jumpAsk = false
            scope.launch { list.scrollToItem(page - 1) }
        }
    }
}

@Composable
private fun PdfPages(
    doc: PdfFile,
    list: LazyListState,
    zoom: PdfZoom,
    sizes: Map<Int, Size>,
    dark: Boolean,
    matches: List<PdfMatch>,
    currentMatch: PdfMatch?,
    currentPage: Int,
    onJumpAsk: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = rememberHaptics()
    val patches = remember(doc) { mutableStateMapOf<Int, PdfPatch>() }
    val cache = remember(doc) { PageCache() }
    val margin = with(density) { 8.dp.toPx() }
    var fling by remember { mutableStateOf<Job?>(null) }
    val zoomAnim = remember { Animatable(0f) }
    // Search hits in the accent, the current one stronger. They sit on the page, not on the
    // theme: a white page takes the deep tone of the accent and a dark (inverted) page the light
    // one, so a dark theme's pale accent doesn't vanish on white paper.
    val scheme = MaterialTheme.colorScheme
    val hit = remember(scheme.primary, scheme.inversePrimary, dark) {
        val tones = listOf(scheme.primary, scheme.inversePrimary)
        if (dark) tones.maxBy { it.luminance() } else tones.minBy { it.luminance() }
    }
    val hitStrong = hit.copy(alpha = 0.5f)
    val hitSoft = hit.copy(alpha = 0.24f)

    fun zoomAt(factor: Float, focus: Offset) {
        val from = zoom.scale
        val to = (from * factor).coerceIn(1f, MAX_PDF_ZOOM)
        if (to == from) return
        zoom.x = zoom.clampX(focus.x - (focus.x - zoom.x) * (to / from), to)
        zoom.scale = to
        // Keeps the line under the fingers where it is.
        list.dispatchRawDelta(focus.y / from - focus.y / to)
    }

    fun panBy(delta: Offset): Float {
        zoom.x = zoom.clampX(zoom.x + delta.x)
        return list.dispatchRawDelta(-delta.y / zoom.scale)
    }

    // The part on show, drawn again at the zoom it is seen at once things have stopped moving.
    LaunchedEffect(doc, zoom.scale, zoom.x, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, dark) {
        if (zoom.scale <= 1.05f) {
            patches.clear()
            return@LaunchedEffect
        }
        delay(160)
        val s = zoom.scale
        val width = zoom.viewport.width.toFloat()
        val height = zoom.viewport.height.toFloat()
        val pageWidth = width - 2 * margin
        if (pageWidth <= 0f) return@LaunchedEffect
        val seenLeft = -zoom.x / s
        val seenRight = seenLeft + width / s
        val seenBottom = height / s
        val keep = HashSet<Int>()
        val info = list.layoutInfo
        for (item in info.visibleItemsInfo) {
            val top = (item.offset - info.viewportStartOffset).toFloat()
            val x0 = maxOf(seenLeft, margin)
            val x1 = minOf(seenRight, margin + pageWidth)
            val y0 = maxOf(0f, top)
            val y1 = minOf(seenBottom, top + item.size)
            if (x1 - x0 < 1f || y1 - y0 < 1f) continue
            keep += item.index
            val bitmap = doc.renderPart(
                item.index, pageWidth * s,
                left = (x0 - margin) * s, top = (y0 - top) * s,
                width = ((x1 - x0) * s).roundToInt(), height = ((y1 - y0) * s).roundToInt(),
            ) ?: continue
            patches[item.index] = PdfPatch(
                bitmap.asImageBitmap(),
                (x0 - margin) / pageWidth, (y0 - top) / item.size, (x1 - margin) / pageWidth, (y1 - top) / item.size,
            )
        }
        patches.keys.filter { it !in keep }.forEach { patches.remove(it) }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clipToBounds()
            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Horizontal)),
    ) {
        val widthPx = constraints.maxWidth
        val heightPx = constraints.maxHeight
        zoom.viewport = IntSize(widthPx, heightPx)
        val pagePx = (widthPx - 2 * margin).roundToInt().coerceAtLeast(1)
        val firstShape = sizes[0]?.let { it.width / it.height } ?: (210f / 297f)
        // Room at the end so the last page can be read at the top of a zoomed screen.
        val tail = with(density) { (heightPx - heightPx / zoom.scale).toDp() } + 24.dp + with(density) { screenEdges.getBottom(density).toDp() }

        LazyColumn(
            state = list,
            userScrollEnabled = false,
            contentPadding = PaddingValues(top = 8.dp, bottom = tail),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(doc) {
                    detectTapGestures(
                        onDoubleTap = { at ->
                            scope.launch {
                                val from = zoom.scale
                                val to = if (from > 1.05f) 1f else 2.5f
                                zoomAnim.snapTo(0f)
                                var last = from
                                // No bounce: the zoom is applied as ratios and is clamped at 1x, so an overshoot would stick.
                                zoomAnim.animateTo(1f, spring(stiffness = 380f)) {
                                    val now = from + (to - from) * value
                                    zoomAt(now / last, at)
                                    last = now
                                }
                            }
                        },
                    )
                }
                .pointerInput(doc) {
                    val slop = viewConfiguration.touchSlop
                    val decay = splineBasedDecay<Float>(this)
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        fling?.cancel()
                        val tracker = VelocityTracker()
                        var total = Offset.Zero
                        var moving = false
                        var pinched = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                pinched = true
                                zoomAt(event.calculateZoom(), event.calculateCentroid(useCurrent = true))
                                panBy(event.calculatePan())
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            val change = pressed[0]
                            val delta = change.positionChange()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            total += delta
                            if (!moving && total.getDistance() > slop) moving = true
                            if (moving) {
                                panBy(delta)
                                change.consume()
                            }
                        }
                        if (moving && !pinched) {
                            val velocity = tracker.calculateVelocity()
                            fling = scope.launch {
                                launch {
                                    var last = 0f
                                    AnimationState(0f, velocity.y).animateDecay(decay) {
                                        val step = value - last
                                        last = value
                                        val wanted = -step / zoom.scale
                                        if (abs(list.dispatchRawDelta(wanted) - wanted) > 0.5f) cancelAnimation()
                                    }
                                }
                                if (zoom.scale > 1.01f) launch {
                                    var last = 0f
                                    AnimationState(0f, velocity.x).animateDecay(decay) {
                                        val step = value - last
                                        last = value
                                        val before = zoom.x
                                        zoom.x = zoom.clampX(before + step)
                                        if (zoom.x == before) cancelAnimation()
                                    }
                                }
                            }
                        }
                    }
                }
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.x
                },
        ) {
            items(doc.pageCount, key = { it }) { index ->
                val size = sizes[index]
                val shape = size?.let { it.width / it.height } ?: firstShape
                val base by produceState(cache[index, pagePx], doc, index, pagePx) {
                    if (value == null) value = doc.render(index, pagePx)?.asImageBitmap()?.also { cache[index, pagePx] = it }
                }
                val patch = patches[index]
                val found = remember(matches.size, index) { matches.filter { it.page == index } }
                Box(
                    Modifier
                        .padding(horizontal = 8.dp)
                        .fillMaxWidth()
                        .aspectRatio(shape)
                        .background(if (dark) Color.Black else Color.White)
                        .semantics {
                            contentDescription = "Page ${index + 1} of ${doc.pageCount}"
                            // The list scrolls by raw gestures, which TalkBack cannot make.
                            customActions = listOfNotNull(
                                (index + 1).takeIf { it < doc.pageCount }?.let { next ->
                                    CustomAccessibilityAction("Next page") {
                                        scope.launch { list.scrollToItem(next) }
                                        true
                                    }
                                },
                                (index - 1).takeIf { it >= 0 }?.let { previous ->
                                    CustomAccessibilityAction("Previous page") {
                                        scope.launch { list.scrollToItem(previous) }
                                        true
                                    }
                                },
                            )
                        }
                        .drawBehind {
                            val filter = if (dark) InvertColors else null
                            base?.let { drawImage(it, dstSize = androidx.compose.ui.unit.IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()), colorFilter = filter) }
                            patch?.let { p ->
                                drawImage(
                                    p.bitmap,
                                    dstOffset = IntOffset((p.left * this.size.width).roundToInt(), (p.top * this.size.height).roundToInt()),
                                    dstSize = IntSize(((p.right - p.left) * this.size.width).roundToInt(), ((p.bottom - p.top) * this.size.height).roundToInt()),
                                    colorFilter = filter,
                                )
                            }
                            if (size != null) {
                                for (match in found) {
                                    val strong = match === currentMatch
                                    for (box in match.boxes) {
                                        drawRect(
                                            if (strong) hitStrong else hitSoft,
                                            Offset(box.left / size.width * this.size.width, box.top / size.height * this.size.height),
                                            Size(box.width() / size.width * this.size.width, box.height() / size.height * this.size.height),
                                        )
                                    }
                                }
                            }
                        },
                )
            }
        }

        // The page on show, and a handle to drag through a long document.
        if (doc.pageCount > 1) {
            var dragging by remember { mutableStateOf(false) }
            val moving = list.isScrollInProgress || dragging
            var shown by remember { mutableStateOf(true) }
            LaunchedEffect(currentPage, moving) {
                shown = true
                if (!moving) {
                    delay(1800)
                    shown = false
                }
            }
            AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()), exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec())) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier
                        .padding(bottom = 24.dp)
                        .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom))
                        .clickable(role = Role.Button, onClickLabel = "Go to page", onClick = onJumpAsk),
                ) {
                    Text(
                        "${currentPage + 1} / ${doc.pageCount}",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                            .semantics { contentDescription = "Page ${currentPage + 1} of ${doc.pageCount}" },
                    )
                }
            }
            if (doc.pageCount > 3) {
                val track = heightPx - with(density) { 96.dp.toPx() }
                val fraction = currentPage.toFloat() / (doc.pageCount - 1)
                AnimatedVisibility(shown, Modifier.align(Alignment.TopEnd), enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()), exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec())) {
                    Box(
                        Modifier
                            .offset { IntOffset(0, (with(density) { 16.dp.toPx() } + track * fraction).roundToInt()) }
                            .size(width = 28.dp, height = 56.dp)
                            .pointerInput(doc) {
                                var y = 0f
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        dragging = true
                                        y = track * (currentPage.toFloat() / (doc.pageCount - 1))
                                        haptics.press()
                                    },
                                    onDragEnd = { dragging = false },
                                    onDragCancel = { dragging = false },
                                ) { change, dy ->
                                    change.consume()
                                    y = (y + dy).coerceIn(0f, track)
                                    val page = (y / track * (doc.pageCount - 1)).roundToInt()
                                    if (page != list.firstVisibleItemIndex) {
                                        haptics.select()
                                        scope.launch { list.scrollToItem(page) }
                                    }
                                }
                            }
                            // For fingers only: TalkBack has the pages' own actions and "Go to page".
                            .clearAndSetSemantics { },
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Box(Modifier.padding(end = 4.dp).size(width = 6.dp, height = 48.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    }
                }
            }
        }
    }
}

/** A few rendered pages kept by page number and width; the oldest goes first. */
private class PageCache {
    private val pages = object : LinkedHashMap<Long, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ImageBitmap>?): Boolean = size > 8
    }

    operator fun get(index: Int, width: Int): ImageBitmap? = pages[index.toLong() shl 32 or width.toLong()]
    operator fun set(index: Int, width: Int, bitmap: ImageBitmap) {
        pages[index.toLong() shl 32 or width.toLong()] = bitmap
    }
}

// ───────────────────────── Small pieces ─────────────────────────

/** A message in place of a document, with the two ways out. */
@Composable
internal fun ProblemPanel(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String, openWith: Boolean = true) {
    val actions = LocalDocActions.current
    StatePanel(icon, title, body = body) {
        if (openWith) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                WideButton("Open in another app", { actions(FileAsk.OpenWith) }, icon = HidaIcons.OpenInNew)
                WideButton("Move out of the vault", { actions(FileAsk.MoveOut) }, emphasis = ButtonEmphasis.TONAL)
            }
        }
    }
}

/**
 * The find line in the top bar, typed on Hida's own keyboard, with the count of matches and
 * steps to the next and previous. Tapping the line brings the keyboard back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FindBar(
    query: String,
    typing: Boolean,
    onType: () -> Unit,
    onClear: () -> Unit,
    status: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    TopAppBar(
        navigationIcon = { IconAction(HidaIcons.ArrowBack, "Close find", onClose) },
        title = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .background(segmentContainerColor)
                    .clickable(onClickLabel = "Type", onClick = onType)
                    .padding(horizontal = 16.dp)
                    .semantics(mergeDescendants = true) { contentDescription = if (query.isEmpty()) "Find" else "Find: $query" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (query.isNotEmpty()) {
                    Text(
                        query,
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.StartEllipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Caret(active = typing)
                if (query.isEmpty()) Text("Find", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1)
            }
        },
        actions = {
            if (status.isNotEmpty()) {
                Text(
                    status, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant, maxLines = 1,
                    modifier = Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (query.isNotEmpty() && typing) IconAction(HidaIcons.Close, "Clear", onClear)
            IconAction(MediaIcons.KeyboardArrowUp, "Previous match", onPrevious)
            IconAction(MediaIcons.KeyboardArrowDown, "Next match", onNext)
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = scheme.background, scrolledContainerColor = scheme.background),
    )
}

@Composable
private fun PdfPasswordDialog(wrong: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    val alone = roomForOneLine
    val wrongPassword = "That password didn’t open it. Try again."
    KeyboardDialog(
        onDismiss, "Password needed", icon = HidaIcons.Lock,
        problem = if (wrong) wrongPassword else null,
        buttons = {
            DialogButton("Cancel", onDismiss)
            DialogButton("Open", { onConfirm(value) }, enabled = value.isNotEmpty())
        },
        keys = {
            SecretKeyboard(
                onKey = { c -> if (value.length < 128) value += c },
                onDelete = { value = dropLastCharacter(value) },
                onEnter = { if (value.isNotEmpty()) onConfirm(value) },
                enterLabel = "Open",
                enterIcon = HidaIcons.LockOpen,
                enterEnabled = value.isNotEmpty(),
                secret = !shown,
            )
        },
    ) {
        if (!alone) DialogText("This PDF has its own password. It is used to open the file and is not stored.")
        SecretBox(
            value = value,
            shown = shown,
            onToggleShown = { shown = !shown },
            error = wrong,
            placeholder = "PDF password",
            modifier = Modifier.padding(top = if (alone) 0.dp else 16.dp),
        )
        if (wrong && !alone) {
            Text(
                wrongPassword,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            )
        }
    }
}

@Composable
private fun PageNumberDialog(pageCount: Int, current: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var value by remember { mutableStateOf("") }
    val page = value.toIntOrNull()?.takeIf { it in 1..pageCount }
    val problem = if (value.isNotEmpty() && page == null) "There is no page $value" else null
    KeyboardDialog(
        onDismiss, "Go to page", lowTitle = "Go to page, 1 to $pageCount", problem = problem,
        buttons = {
            DialogButton("Cancel", onDismiss)
            DialogButton("Go", { page?.let(onConfirm) }, enabled = page != null)
        },
        keys = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(8.dp),
            ) {
                PinPad(
                    onDigit = { d -> if (value.length < 6) value = (value + d).trimStart('0') },
                    onDelete = { value = value.dropLast(1) },
                    onEnter = { page?.let(onConfirm) },
                    enterLabel = "Go",
                    enterEnabled = page != null,
                    keyHeight = keyHeightFor(56.dp, 40.dp),
                )
            }
        },
    ) {
        TypedLine(
            "Page, 1 to $pageCount",
            value,
            placeholder = current.toString(),
            problem = problem,
        )
    }
}
