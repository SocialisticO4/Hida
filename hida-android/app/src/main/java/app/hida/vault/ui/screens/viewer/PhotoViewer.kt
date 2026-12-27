package app.hida.vault.ui.screens.viewer

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import app.hida.vault.ui.components.rememberPressShape
import androidx.compose.ui.semantics.onClick
import android.net.Uri
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import app.hida.vault.core.MediaFile
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.StatePanel
import app.hida.vault.ui.components.WideButton
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.components.formatDate
import app.hida.vault.ui.components.kindLabel
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.nav.Route
import app.hida.vault.ui.screens.gallery.MediaIcons
import app.hida.vault.ui.screens.gallery.MenuRow
import app.hida.vault.ui.screens.gallery.OverflowMenu
import app.hida.vault.ui.screens.gallery.Thumb
import app.hida.vault.ui.screens.gallery.ThumbImage
import app.hida.vault.ui.screens.gallery.UndoBar
import app.hida.vault.ui.screens.gallery.ViewerRequest
import app.hida.vault.ui.screens.gallery.countLabel
import app.hida.vault.ui.screens.gallery.rememberThumb
import app.hida.vault.ui.theme.ViewerColors
import app.hida.vault.ui.theme.rememberHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max

/** Kept for the old route: the viewer without a thumbnail to open from. */
@Composable
fun PhotoViewerScreen(route: Route.Photo) {
    val app = LocalApp.current
    val request = remember(route) {
        val byPath = app.media.associateBy { it.path }
        ViewerRequest(route.paths.mapNotNull { byPath[it] }, route.start).also { it.opened = true }
    }
    DisposableEffect(Unit) { onDispose { app.gallery.immersive = false } }
    PhotoViewer(request, onPage = {}, onClosed = { app.back() })
}

// ───────────────────────── Zoom ─────────────────────────

/**
 * Zoom and pan of one picture. [scale] 1 is the whole picture fitted to the screen. A pinch may
 * overshoot both ends a little and springs back on release (the soft limit).
 */
@Stable
internal class ZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    var viewport = Size.Zero
    /** Size of the picture at scale 1. */
    var content = Size.Zero
    var maxScale = 6f

    private val anim = Animatable(0f)
    private val flingX = Animatable(0f)
    private val flingY = Animatable(0f)

    val zoomed: Boolean get() = scale > 1.01f

    private fun limit(s: Float): Offset = Offset(
        ((content.width * s - viewport.width) / 2f).coerceAtLeast(0f),
        ((content.height * s - viewport.height) / 2f).coerceAtLeast(0f),
    )

    private fun clamp(o: Offset, s: Float): Offset {
        val l = limit(s)
        return Offset(o.x.coerceIn(-l.x, l.x), o.y.coerceIn(-l.y, l.y))
    }

    /** True when the picture cannot move any further the way [dx] pulls it. */
    fun atEdge(dx: Float): Boolean {
        val l = limit(scale).x
        return if (dx > 0) offset.x >= l - 1f else offset.x <= -l + 1f
    }

    suspend fun stop() {
        anim.stop()
        flingX.stop()
        flingY.stop()
    }

    /** A pinch step: [zoom] about [centroid] (in the screen's coordinates), then moved by [pan]. */
    fun transformBy(zoom: Float, pan: Offset, centroid: Offset) {
        var z = zoom
        if (scale > maxScale && z > 1f) z = 1f + (z - 1f) * 0.25f
        if (scale < 1f && z < 1f) z = 1f - (1f - z) * 0.4f
        val next = (scale * z).coerceIn(0.6f, maxScale * 1.4f)
        val applied = next / scale
        val q = centroid - Offset(viewport.width / 2f, viewport.height / 2f)
        val moved = q - (q - offset) * applied + pan
        scale = next
        offset = if (next >= 1f) clamp(moved, next) else moved
    }

    fun panBy(delta: Offset) {
        offset = clamp(offset + delta, scale)
    }

    /** Back inside the limits after a pinch. */
    suspend fun settle() = animateTo(scale.coerceIn(1f, maxScale), null)

    /** Double tap: in to [target] at the tapped point, or back out to the whole picture. */
    suspend fun toggle(at: Offset, target: Float) {
        if (zoomed) animateTo(1f, null) else animateTo(target.coerceIn(1.5f, maxScale), at)
    }

    private suspend fun animateTo(target: Float, focus: Offset?) {
        val fromScale = scale
        val fromOffset = offset
        val toOffset = if (focus != null) {
            val q = focus - Offset(viewport.width / 2f, viewport.height / 2f)
            clamp(q - (q - fromOffset) * (target / fromScale), target)
        } else if (target <= 1f) Offset.Zero else clamp(fromOffset * (target / fromScale), target)
        anim.snapTo(0f)
        anim.animateTo(1f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)) {
            scale = fromScale + (target - fromScale) * value
            offset = lerp(fromOffset, toOffset, value)
        }
    }

    /** Carries on after a pan was let go, slowing down, and stops at the picture's edge. */
    suspend fun fling(velocity: Velocity, density: Density) = coroutineScope {
        val l = limit(scale)
        val decay = splineBasedDecay<Float>(density)
        launch {
            flingX.snapTo(offset.x)
            flingX.updateBounds(-l.x, l.x)
            flingX.animateDecay(velocity.x, decay) { offset = Offset(value, offset.y) }
        }
        launch {
            flingY.snapTo(offset.y)
            flingY.updateBounds(-l.y, l.y)
            flingY.animateDecay(velocity.y, decay) { offset = Offset(offset.x, value) }
        }
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }
}

private fun fitSize(viewport: Size, aspect: Float): Size =
    if (viewport.width <= 0f || viewport.height <= 0f) Size.Zero
    else if (viewport.width / viewport.height > aspect) Size(viewport.height * aspect, viewport.height)
    else Size(viewport.width, viewport.width / aspect)

private fun centred(viewport: Size, size: Size): Rect =
    Rect(Offset((viewport.width - size.width) / 2f, (viewport.height - size.height) / 2f), size)

/** The rectangle a picture of [aspect] needs to cover [box] completely, centred on it. */
private fun coverRect(box: Rect, aspect: Float): Rect {
    val size = if (aspect >= box.width / box.height) Size(box.height * aspect, box.height) else Size(box.width, box.width / aspect)
    return Rect(Offset(box.center.x - size.width / 2f, box.center.y - size.height / 2f), size)
}

private fun lerpRect(a: Rect, b: Rect, t: Float): Rect =
    Rect(a.left + (b.left - a.left) * t, a.top + (b.top - a.top) * t, a.right + (b.right - a.right) * t, a.bottom + (b.bottom - a.bottom) * t)

// ───────────────────────── Viewer ─────────────────────────

/**
 * The photo viewer, drawn over the gallery. A picture grows out of its thumbnail and shrinks
 * back into it; swipe sideways through the folder, pinch or double-tap to zoom, drag down to
 * close, tap to hide the bars, hold a motion photo to play it.
 */
@Composable
fun PhotoViewer(request: ViewerRequest, onPage: (MediaFile) -> Unit, onClosed: () -> Unit) {
    val app = LocalApp.current
    val ui = app.gallery
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val context = LocalContext.current
    val density = LocalDensity.current

    // The folder as it is now: renamed files carry their new name, deleted ones are gone.
    val files = remember(request, app.media, ui.hidden) {
        val byPath = app.media.associateBy { it.path }
        request.files.mapNotNull { f -> byPath[f.path]?.takeIf { it.path !in ui.hidden } }
    }
    val pager = rememberPagerState(initialPage = request.page.coerceIn(0, (files.size - 1).coerceAtLeast(0))) { files.size }
    val current = files.getOrNull(pager.currentPage.coerceIn(0, (files.size - 1).coerceAtLeast(0)))
    val zooms = remember { HashMap<String, ZoomState>() }
    val aspects = remember { mutableStateMapOf<String, Float>() }
    val facts = remember { HashMap<String, String>() }

    val motionSpecs = MaterialTheme.motionScheme
    val presence = remember { Animatable(if (request.opened) 1f else 0f) }
    var closing by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<Rect?>(null) }
    val drag = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var back by remember { mutableFloatStateOf(0f) }
    var chrome by remember { mutableStateOf(true) }
    var viewport by remember { mutableStateOf(Size.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var menuOpen by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<FileAsk?>(null) }
    var motion by remember { mutableStateOf<String?>(null) }

    fun close() {
        if (closing) return
        closing = true
        scope.launch {
            val file = current
            if (file != null) {
                zooms[file.path]?.reset()
                // Where the picture is right now (pulled down, or pushed back by the back gesture).
                val a = aspects[file.path] ?: 1f
                val fit = centred(viewport, fitSize(viewport, a))
                val s = dismissScale(drag.value, back, viewport)
                anchor = Rect(
                    Offset(fit.center.x - fit.width * s / 2f, fit.center.y - fit.height * s / 2f) + drag.value,
                    Size(fit.width * s, fit.height * s),
                )
            }
            ui.immersive = false
            presence.animateTo(0f, motionSpecs.slowEffectsSpec())
            onClosed()
        }
    }

    LaunchedEffect(Unit) {
        ui.immersive = true
        if (!request.opened) {
            // The thumbnail tells the picture's shape; a moment is enough to learn it.
            val first = request.files.getOrNull(request.page)?.path
            if (first != null) withTimeoutOrNull(160) { snapshotFlow { aspects[first] }.first { it != null } }
            presence.animateTo(1f, motionSpecs.defaultSpatialSpec())
            request.opened = true
        }
    }
    LaunchedEffect(files.isEmpty()) { if (files.isEmpty()) onClosed() }
    LaunchedEffect(current?.path) {
        request.page = pager.currentPage
        motion = null
        current?.let(onPage)
    }

    // The back gesture pushes the picture away before it lets go. The handler stays registered
    // until a swipe it has begun is over, even if a pull-down starts closing meanwhile: one that is
    // switched off mid-swipe makes the dispatcher throw ("This input is not added to any dispatcher").
    var swiping by remember { mutableStateOf(false) }
    PredictiveBackHandler(enabled = !closing || swiping) { progress ->
        swiping = true
        try {
            progress.collect { back = it.progress }
            close()
        } catch (e: CancellationException) {
            back = 0f
            throw e
        } finally {
            swiping = false
        }
    }
    SystemBarsHidden(hidden = !chrome && !closing)

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                viewport = it.size.toSize()
                origin = it.positionInWindow()
            },
    ) {
        val t = presence.value
        val pulled = (drag.value.y / (viewport.height * 0.5f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = (t * (1f - pulled) * (1f - back * 0.45f)).coerceIn(0f, 1f) }.background(ViewerColors.bg))

        val file = current
        val aspect = file?.let { aspects[it.path] } ?: 1f
        val fit = centred(viewport, fitSize(viewport, aspect))
        val tile = file?.let { ui.tileBounds[it.path] }?.translate(-origin)
        val moving = t < 1f || closing
        val from = anchor ?: fit
        val image = if (moving && tile != null) lerpRect(coverRect(tile, aspect), from, t) else null
        val clip = if (moving && tile != null) lerpRect(tile, from, t) else null

        HorizontalPager(
            state = pager,
            beyondViewportPageCount = 1,
            pageSpacing = 16.dp,
            userScrollEnabled = !moving,
            key = { files.getOrNull(it)?.path ?: it },
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    if (clip != null) {
                        val radius = 6.dp.toPx() * (1f - t)
                        clipPath(Path().apply { addRoundRect(RoundRect(clip, CornerRadius(radius))) }) { this@drawWithContent.drawContent() }
                    } else drawContent()
                }
                .graphicsLayer {
                    if (image != null && fit.width > 0f) {
                        val s = image.width / fit.width
                        scaleX = s
                        scaleY = s
                        translationX = image.center.x - fit.center.x
                        translationY = image.center.y - fit.center.y
                    } else if (moving) {
                        // No thumbnail on screen to land on: fade and settle instead.
                        alpha = t
                        val s = 0.92f + 0.08f * t
                        scaleX = s
                        scaleY = s
                    } else {
                        val s = dismissScale(drag.value, back, viewport)
                        scaleX = s
                        scaleY = s
                        translationX = drag.value.x
                        translationY = drag.value.y
                    }
                },
        ) { page ->
            val item = files.getOrNull(page) ?: return@HorizontalPager
            val zoom = remember(item.path) { zooms.getOrPut(item.path) { ZoomState() } }
            PhotoPage(
                file = item,
                zoom = zoom,
                active = page == pager.currentPage,
                playMotion = motion == item.path,
                onAspect = { aspects[item.path] = it },
                onFacts = { facts[item.path] = it },
                onTap = { chrome = !chrome },
                onHold = { holding ->
                    if (item.isMotionPhoto) {
                        if (holding) haptics.heavy()
                        motion = if (holding) item.path else null
                    }
                },
                onPlayVideo = {
                    ui.queue = files.filter { it.isVideo }.map { it.path }
                    app.push(Route.Video(item.path))
                },
                onDismissDrag = { delta -> scope.launch { drag.snapTo(drag.value + delta) } },
                onDismissEnd = { velocity ->
                    if (drag.value.y > with(density) { 96.dp.toPx() } || velocity > 1400f) close()
                    else scope.launch { drag.animateTo(Offset.Zero, motionSpecs.defaultSpatialSpec()) }
                },
                onOpenWith = { ask = FileAsk.OpenWith },
            )
        }

        // ───────── Bars ─────────
        AnimatedVisibility(
            visible = chrome && !moving && pulled == 0f && back == 0f && file != null,
            enter = fadeIn(motionSpecs.defaultEffectsSpec()),
            exit = fadeOut(motionSpecs.fastEffectsSpec()),
        ) {
            if (file == null) return@AnimatedVisibility
            Box(Modifier.fillMaxSize()) {
                ViewerTopBar(
                    title = file.displayName,
                    subtitle = listOfNotNull(formatDate(file.lastModified), "${pager.currentPage + 1} of ${files.size}".takeIf { files.size > 1 }).joinToString(" · "),
                    onBack = ::close,
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    if (file.isMotionPhoto) {
                        ViewerButton(
                            HidaIcons.MotionPhotosOn, if (motion == null) "Play the motion" else "Stop the motion",
                            { motion = if (motion == null) file.path else null },
                        )
                    }
                    Box {
                        ViewerButton(HidaIcons.MoreVert, "More options", { menuOpen = true })
                        OverflowMenu(menuOpen, { menuOpen = false }) {
                            MenuRow(MediaIcons.DriveFileRenameOutline, "Rename", {
                                menuOpen = false
                                ask = FileAsk.Rename
                            })
                            MenuRow(HidaIcons.OpenInNew, "Open in another app", {
                                menuOpen = false
                                ask = FileAsk.OpenWith
                            })
                        }
                    }
                }
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, ViewerColors.bar)))
                        .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(top = 20.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    BarAction(HidaIcons.Info, "Details") {
                        scope.launch {
                            val more = if (file.isImage()) {
                                val uri = runCatching { app.vault.mediaUri(file.path) }.getOrNull()
                                try {
                                    uri?.let { readPhotoFacts(context, it) }.orEmpty()
                                } finally {
                                    uri?.let { app.vault.releaseMediaUri(it) }
                                }
                            } else emptyList()
                            ask = FileAsk.Details(listOf("Picture" to facts[file.path]) + more)
                        }
                    }
                    BarAction(MediaIcons.Output, "Move out") { ask = FileAsk.MoveOut }
                    BarAction(HidaIcons.DeleteOutlined, "Delete", heavy = true) {
                        ui.deleteLater(app, setOf(file.path))
                    }
                }
            }
        }

        val pending = ui.pendingDelete
        if (pending != null && !moving) {
            UndoBar(
                "Deleted ${countLabel(pending.paths.size)}",
                onUndo = { ui.undoDelete() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(start = 16.dp, end = 16.dp, bottom = 96.dp),
            )
        }
    }

    current?.let { file ->
        FileDialogs(ask, file, onDismiss = { ask = null }, onGone = { ask = null })
    }
}

private fun MediaFile.isImage(): Boolean = !isVideo && !isAudio && !isDocument

/** How far a pull down or the back gesture has shrunk the picture. */
private fun dismissScale(drag: Offset, back: Float, viewport: Size): Float {
    val pulled = (drag.y / viewport.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
    return (1f - pulled * 0.5f) * (1f - back * 0.12f)
}

@Composable
private fun BarAction(icon: ImageVector, label: String, heavy: Boolean = false, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val source = remember { MutableInteractionSource() }
    Column(
        Modifier
            .clip(rememberPressShape(source, rest = 24.dp, pressed = 12.dp))
            .clickable(source, LocalIndication.current, role = Role.Button) {
                if (heavy) haptics.heavy() else haptics.press()
                onClick()
            }
            .widthIn(min = 88.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = ViewerColors.fg)
        Text(label, style = MaterialTheme.typography.labelMedium, color = ViewerColors.fg, maxLines = 1)
    }
}

// ───────────────────────── One page ─────────────────────────

private class Patch(val bitmap: ImageBitmap, val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * One picture (or a video's poster with a play button). The thumbnail shows at once in the
 * picture's final place and the full picture fades in over it, so nothing jumps; zoomed far
 * into a large photo, the part on screen is decoded again at full sharpness.
 */
@Composable
private fun PhotoPage(
    file: MediaFile,
    zoom: ZoomState,
    active: Boolean,
    playMotion: Boolean,
    onAspect: (Float) -> Unit,
    onFacts: (String) -> Unit,
    onTap: () -> Unit,
    onHold: (Boolean) -> Unit,
    onPlayVideo: () -> Unit,
    onDismissDrag: (Offset) -> Unit,
    onDismissEnd: (Float) -> Unit,
    onOpenWith: () -> Unit,
) {
    val app = LocalApp.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val thumb = rememberThumb(file)
    var decoded by remember(file.path) { mutableStateOf<DecodedImage?>(null) }
    var failed by remember(file.path) { mutableStateOf(false) }
    var uri by remember(file.path) { mutableStateOf<Uri?>(null) }
    var region by remember(file.path) { mutableStateOf<RegionSource?>(null) }
    var patch by remember(file.path) { mutableStateOf<Patch?>(null) }
    var thumbAspect by remember(file.path) { mutableFloatStateOf(0f) }
    var size by remember { mutableStateOf(Size.Zero) }

    // The full picture, straight from the vault into memory. Videos keep their poster.
    LaunchedEffect(file.path) {
        if (file.isVideo) return@LaunchedEffect
        val source = runCatching { app.vault.mediaUri(file.path) }.getOrNull()
        if (source == null) {
            failed = true
            return@LaunchedEffect
        }
        try {
            uri = source
            val image = decodeImage(context, source, file.ext)
            if (image == null) failed = true else {
                decoded = image
                onAspect(image.aspect)
                onFacts(
                    "${image.fullWidth} × ${image.fullHeight}" +
                        (image.fullWidth.toLong() * image.fullHeight / 1_000_000f).let { if (it >= 0.95f) String.format(java.util.Locale.US, " (%.1f MP)", it) else "" } +
                        if (image.animated) ", animated" else ""
                )
            }
            awaitCancellation()
        } finally {
            region?.close()
            app.vault.releaseMediaUri(source)
        }
    }
    LaunchedEffect(active) { if (!active) zoom.reset() }

    val aspect = decoded?.aspect ?: thumbAspect.takeIf { it > 0f } ?: 1f
    val fit = fitSize(size, aspect)
    zoom.viewport = size
    zoom.content = fit
    val image = decoded
    if (image != null && fit.width > 0f) {
        // Far enough in that one pixel of the file covers about three of the screen.
        zoom.maxScale = max(4f, image.fullWidth / fit.width * 3f).coerceAtMost(24f)
    }

    // Deep zoom: when the bitmap has fewer pixels than the screen now shows, decode what is visible.
    LaunchedEffect(image, zoom.scale, zoom.offset, fit) {
        val source = uri ?: return@LaunchedEffect
        if (image == null || image.animated || fit.width <= 0f) return@LaunchedEffect
        val shownWidth = fit.width * zoom.scale
        if (image.sample <= 1.01f || shownWidth <= image.drawable.intrinsicWidth * 1.1f) {
            patch = null
            return@LaunchedEffect
        }
        delay(180)
        val reader = region ?: RegionSource.open(context, source, image.mimeType)?.also { region = it } ?: return@LaunchedEffect
        val s = zoom.scale
        val left = ((fit.width * s - size.width) / 2f - zoom.offset.x).coerceAtLeast(0f) / (fit.width * s)
        val top = ((fit.height * s - size.height) / 2f - zoom.offset.y).coerceAtLeast(0f) / (fit.height * s)
        val right = (left + size.width / (fit.width * s)).coerceAtMost(1f)
        val bottom = (top + size.height / (fit.height * s)).coerceAtMost(1f)
        val target = ((right - left) * fit.width * s).toInt().coerceAtLeast(1)
        val bitmap = withContext(Dispatchers.IO) { runCatching { reader.decode(left, top, right, bottom, target) }.getOrNull() }
        if (bitmap != null) patch = Patch(bitmap.asImageBitmap(), left, top, right, bottom)
    }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { size = it.size.toSize() }
            .pointerInput(file.path) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { at ->
                        if (!file.isVideo) scope.launch {
                            // To where the picture fills the screen, or 2.5x if it already nearly does.
                            val fill = max(size.width / fit.width.coerceAtLeast(1f), size.height / fit.height.coerceAtLeast(1f))
                            zoom.toggle(at, if (fill > 1.3f) fill else 2.5f)
                        }
                    },
                    onLongPress = { onHold(true) },
                    onPress = {
                        tryAwaitRelease()
                        onHold(false)
                    },
                )
            }
            .pointerInput(file.path) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    scope.launch { zoom.stop() }
                    val tracker = VelocityTracker()
                    var mode = 0 // 1 pan, 2 pinch, 3 pull down, 4 the pager's
                    var total = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2 && !file.isVideo && mode != 3) {
                            mode = 2
                            zoom.transformBy(event.calculateZoom(), event.calculatePan(), event.calculateCentroid(useCurrent = true))
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        val change = pressed[0]
                        val delta = change.positionChange()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (mode == 2) {
                            zoom.panBy(delta)
                            change.consume()
                            continue
                        }
                        total += delta
                        if (mode == 0 && total.getDistance() > slop) {
                            mode = when {
                                zoom.zoomed -> if (abs(total.x) > abs(total.y) && zoom.atEdge(total.x)) 4 else 1
                                total.y > 0 && abs(total.y) > abs(total.x) * 1.5f -> 3
                                else -> 4
                            }
                        }
                        when (mode) {
                            1 -> {
                                zoom.panBy(delta)
                                change.consume()
                            }
                            3 -> {
                                onDismissDrag(delta)
                                change.consume()
                            }
                        }
                    }
                    when (mode) {
                        1 -> scope.launch { zoom.fling(tracker.calculateVelocity(), density) }
                        2 -> scope.launch { zoom.settle() }
                        3 -> onDismissEnd(tracker.calculateVelocity().y)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (fit.width > 0f) {
            Box(
                Modifier
                    .size(with(density) { fit.width.toDp() }, with(density) { fit.height.toDp() })
                    .graphicsLayer {
                        scaleX = zoom.scale
                        scaleY = zoom.scale
                        translationX = zoom.offset.x
                        translationY = zoom.offset.y
                    }
                    .semantics {
                        contentDescription = "${file.kindLabel}, ${file.displayName}"
                        onClick("Show or hide the bars") {
                            onTap()
                            true
                        }
                    },
            ) {
                val full by animateFloatAsState(if (image != null) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "full")
                if (thumb is Thumb.Ready && full < 1f) {
                    ThumbAspect(thumb.uri) {
                        thumbAspect = it
                        if (decoded == null) onAspect(it)
                    }
                    ThumbImage(thumb.uri, Modifier.fillMaxSize(), ContentScale.Fit)
                }
                if (image != null) DrawableImage(image.drawable, Modifier.fillMaxSize().graphicsLayer { alpha = full })
                patch?.let { p ->
                    Image(
                        p.bitmap, null,
                        Modifier
                            .offset(with(density) { (fit.width * p.left).toDp() }, with(density) { (fit.height * p.top).toDp() })
                            .size(with(density) { (fit.width * (p.right - p.left)).toDp() }, with(density) { (fit.height * (p.bottom - p.top)).toDp() }),
                        contentScale = ContentScale.FillBounds,
                    )
                }
                if (playMotion && active) MotionClip(file.path)
            }
        }
        when {
            file.isVideo -> ViewerRoundButton(HidaIcons.PlayArrow, "Play video", onPlayVideo, size = 84.dp, iconSize = 48.dp)
            failed && thumb !is Thumb.Ready -> StatePanel(
                HidaIcons.BrokenImage, "This picture can’t be shown",
                body = "This phone can’t open this kind of image. Another app may be able to.",
                tint = ViewerColors.muted, onColor = ViewerColors.fg,
            ) {
                WideButton("Open in another app", onOpenWith, Modifier.widthIn(max = 320.dp), icon = HidaIcons.OpenInNew)
            }
        }
    }
}

/** Learns a thumbnail's shape from Coil's memory cache (the grid has just shown it). */
@Composable
private fun ThumbAspect(uri: Uri, onAspect: (Float) -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(uri) {
        val result = coil3.SingletonImageLoader.get(context).execute(coil3.request.ImageRequest.Builder(context).data(uri).build())
        val image = result.image
        if (image != null && image.width > 0 && image.height > 0) onAspect(image.width.toFloat() / image.height)
    }
}

/** The clip inside a motion photo, played over the still while the picture is held. */
@OptIn(UnstableApi::class)
@Composable
private fun MotionClip(path: String) {
    val state = rememberPlayerState(video = true)
    PlayFromVault(state, path, startMs = 0L, autoPlay = true, motionClip = true)
    // A texture, not a separate surface: it sits inside the zoomed, moving picture.
    PlayerSurface(
        state.player,
        Modifier.fillMaxSize().graphicsLayer { alpha = if (state.firstFrame) 1f else 0f },
        surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
    )
}
