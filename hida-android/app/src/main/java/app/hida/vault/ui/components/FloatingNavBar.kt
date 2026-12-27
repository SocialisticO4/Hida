package app.hida.vault.ui.components

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.clickable
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.takeOrElse
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import app.hida.vault.ui.theme.rememberHaptics
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One destination of the bar: its name and its symbol. */
class NavItem(val label: String, val icon: ImageVector)

/**
 * The app's destinations in a floating capsule of glass over the foot of the page. How it is laid out and moves was
 * measured against an iPhone's bar; its glass is Hida's own.
 * Its symbols are described in [HidaIcons].
 *
 * The page runs on under it and shows through [backdrop] (mark the page with [behindGlass]; the bar lies beside it,
 * never inside). On Android 13 and later the capsule is liquid glass ([LiquidGlass]): the page is seen through it,
 * drawn out and mirrored in its rounded edge, and light from the upper left runs along its rim. On Android 12 the page
 * is only blurred, and where [GlassPolicy] allows no blur, or no [backdrop] is given, the capsule is a nearly opaque
 * tint. The symbols, the lens and the way they move are the same in all three.
 *
 * Over pictures the glass is clear. Over a page of text it is [frosted], so that no words can be read behind the
 * bar's own.
 *
 * The bar has no colour of its own: glass takes its colour from the page, and every symbol and name is one plain
 * colour. The open destination ([current]) is told by the lens over it, at rest a smaller piece of glass, a shade of
 * grey apart from the bar. Every symbol is drawn twice, outside the lens and inside it, where a lens that is held
 * makes them grow. On its way it is a drop of clear glass that bends what it lies over round its own edge; held by a
 * finger it stands proud of the bar.
 *
 * A tap opens a destination through [onSelect], the open one included (the page then returns to its top). A finger
 * that slides along the bar, or rests on it for a moment, carries the lens: it follows the finger, ticks at each
 * destination it crosses, runs a little past an end, and on letting go lands where the slide was heading and opens
 * it. The slide is only a shortcut; each destination is also a tab with its own tap, name and selected state for
 * screen readers and keyboards.
 */
@Composable
fun FloatingNavBar(
    items: List<NavItem>,
    current: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = null,
    frosted: Boolean = false,
) {
    val showLabels = LocalBarNames.current
    val sunk: () -> Float = remember { { 0f } }
    val onSlide = onSelect
    val count = items.size
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptics = rememberHaptics()
    val open = current
    val shared = LocalBarMotion.current
    val own = rememberCoroutineScope()
    val lens = remember(shared) {
        shared?.lens ?: BarLens(lensPositionOf(open, count, rtl), shared?.scope ?: own).also { shared?.lens = it }
    }
    // Where the lens is sent must outlive this bar: the page it opens may draw its own and take this one away.
    val scope = lens.scope
    lens.count = count
    val latestOpen by rememberUpdatedState(open)
    val latestRtl by rememberUpdatedState(rtl)
    val latestOnSlide by rememberUpdatedState(onSlide)
    val latestOnSelect by rememberUpdatedState(onSelect)

    // Back to Home or a deep link: the lens hops to whatever is open, unless a finger is holding it. A tap has already
    // sent it on its way, before the page it opens was composed.
    LaunchedEffect(open, rtl) { scope.hop(lens, lensPositionOf(open, count, rtl)) }
    LaunchedEffect(lens) { lens.stretchWithSpeed() }

    val slide = Modifier.pointerInput(lens, haptics) {
        fun track() = lens.track(size.width.toFloat(), this)
        slideLens(
            onTouch = { x ->
                lens.finger = x + GlassTrackInset.toPx()
                scope.launch { lens.glow.animateTo(1f, GlowInSpec) }
                lens.touched = tabAt(x, track(), count, latestRtl) == latestOpen
                if (lens.touched) scope.launch { lens.lift.animateTo(LensTouchLift, LensLiftSpec) }
            },
            onPickUp = { x, sliding ->
                lens.held = true
                lens.slid = sliding
                lens.tab = tabAt(x, track(), count, latestRtl)
                lens.aimAt(x, track())
                if (sliding) haptics.press()
                scope.launch { lens.lift.animateTo(1f, LensLiftSpec) }
                scope.launch { lens.stand.animateTo(1f, LensLiftSpec) }
                scope.launch { lens.press.animateTo(if (sliding) BarDragPress else 1f, BarPressSpec) }
                scope.launch { lens.position.animateTo(lens.aim, LensTravelSpec) }
            },
            onMove = { x, sliding ->
                lens.finger = x + GlassTrackInset.toPx()
                if (sliding && !lens.slid) {
                    lens.slid = true
                    haptics.press()
                    scope.launch { lens.press.animateTo(BarDragPress, BarReleaseSpec) }
                }
                lens.aimAt(x, track())
                // Never cancel the move before this one: a cancelled move stops the lens dead, and the next one starts
                // from rest, so the lens stutters behind the finger. A new animateTo takes over the running one and
                // keeps its speed.
                scope.launch { lens.position.animateTo(lens.aim, LensFollowSpec) }
                if (lens.overshoot != lens.pull.targetValue) scope.launch { lens.pull.animateTo(lens.overshoot, LensFollowSpec) }
                // The lens is centred under the finger, so the finger's tab is the one the lens's centre is over.
                val tab = tabAt(x, track(), count, latestRtl)
                if (tab != lens.tab) {
                    lens.tab = tab
                    haptics.glide()
                }
            },
            onLetGo = { speed ->
                scope.launch { lens.glow.animateTo(0f, GlowOutSpec) }
                // A finger that never reached the lens leaves it alone: it may be on its way to another destination.
                if (lens.touched || lens.held) scope.launch { lens.lift.animateTo(0f, LensDropSpec) }
                lens.touched = false
                if (lens.held) {
                    lens.held = false
                    val landed = !speed.isNaN()
                    val tab = if (landed) tabAfterSlide(lens.aim, speed / track() * count, count, latestRtl) else latestOpen
                    scope.launch { lens.position.animateTo(lensPositionOf(tab, count, latestRtl), LensTravelSpec) }
                    scope.launch { lens.stand.animateTo(0f, LensDropSpec) }
                    scope.launch { lens.pull.animateTo(0f, LensTravelSpec) }
                    scope.launch { lens.press.animateTo(0f, BarReleaseSpec) }
                    when {
                        !landed -> Unit
                        // A slow tap: the finger rested long enough to lift the lens but never slid.
                        !lens.slid -> { haptics.press(); latestOnSelect(tab) }
                        else -> {
                            haptics.settle()
                            if (tab != latestOpen) latestOnSlide(tab)
                        }
                    }
                }
            },
        )
    }

    val faces = items.mapIndexed { index, item -> rememberBarItem(index, item) }
    val colors = MaterialTheme.colorScheme
    // The bar's layers are made anew whenever the page is recorded anew, after a stop and a start: see GlassPageNode.
    val glass = backdrop?.takeIf { glassBlurSupported() }
    val inside = key(glass?.page?.recording) { rememberGraphicsLayer() }
    val place = remember { Placed() }
    val grown = lens.grownIcon

    Box(
        modifier
            .glassBarPlace(showLabels)
            // Both before the layer below: the finger and the page are measured against the bar at rest, not against
            // one that grows and leans.
            .onPlaced { place.at(it) }
            .then(slide)
            // Held, the whole bar grows a little, and leans after the finger by a hair.
            .graphicsLayer {
                scaleX = lens.barGrowth
                scaleY = lens.barGrowth
                translationX = lens.lean(size.width, this)
            },
    ) {
        GlassShadow(Modifier.matchParentSize())
        // Drawn into that layer only: the lens shows the part of it that it covers. A layer of its own, so a lens
        // that moves never records it again.
        BarFaces(faces, colors.onSurface, grown, showLabels,
            Modifier.matchParentSize().graphicsLayer().drawWithContent { inside.record { this@drawWithContent.drawContent() } })
        if (glass != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && liquidGlassWorks && !GlassPolicy.plainOnly) {
            LiquidBar(glass.page, lens, inside, place, sunk, frosted, Modifier.matchParentSize())
        } else {
            PlainBar(glass, lens, inside, place, Modifier.matchParentSize())
        }
        // The plain symbols everywhere but under the lens, which shows its own.
        BarFaces(faces, colors.onSurface, { 1f }, showLabels,
            Modifier.matchParentSize().drawWithCache {
                val hole = Path()
                onDrawWithContent {
                    clipPath(hole.capsule(lens.area(size, this)), ClipOp.Difference) { this@onDrawWithContent.drawContent() }
                }
            })
        Row(Modifier.matchParentSize().padding(horizontal = GlassTrackInset, vertical = GlassLensInset).selectableGroup()) {
            faces.forEach { face ->
                BarSlot(face, selected = face.index == current,
                    onClick = {
                        scope.hop(lens, lensPositionOf(face.index, count, rtl))
                        haptics.press()
                        onSelect(face.index)
                    },
                    Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

/** One thing a [GlassToolbar] can do: its name, its symbol, whether it can be done now, and whether it gives the heavy click. */
class ToolbarItem(val label: String, val icon: ImageVector, val enabled: Boolean = true, val heavy: Boolean = false, val onClick: () -> Unit)

/**
 * The actions on what is selected, in the bottom bar's place, size and glass. It holds no lens, since nothing in it is
 * open; a finger lights the place it touches instead. Its symbols and names are the bar's own, laid out the same way,
 * so choosing files changes what the bar holds and not the bar. It keeps its names even where the bar shows none
 * ([LocalBarNames]): what is about to happen to the files should not have to be guessed.
 */
@Composable
fun GlassToolbar(items: List<ToolbarItem>, modifier: Modifier = Modifier, backdrop: GlassBackdrop? = null, frosted: Boolean = false) {
    val haptics = rememberHaptics()
    val colors = MaterialTheme.colorScheme
    val glass = backdrop?.takeIf { glassBlurSupported() }
    val place = remember { Placed() }
    Box(modifier.glassBarPlace(showLabels = true).onPlaced { place.at(it) }) {
        GlassShadow(Modifier.matchParentSize())
        if (glass != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && liquidGlassWorks && !GlassPolicy.plainOnly) {
            LiquidPane(glass.page, place, frosted, Modifier.matchParentSize())
        } else {
            PlainPane(glass, place, Modifier.matchParentSize())
        }
        Row(Modifier.matchParentSize().padding(horizontal = GlassTrackInset, vertical = GlassLensInset)) {
            items.forEachIndexed { index, item ->
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable(enabled = item.enabled, role = Role.Button) {
                            if (item.heavy) haptics.heavy() else haptics.press()
                            item.onClick()
                        }
                        .semantics { contentDescription = item.label },
                )
            }
        }
        BarNames(items.map { it.label }, items.map { it.icon }, { if (items[it].enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f) },
            { 1f }, showLabels = true, Modifier.matchParentSize())
    }
}

/** Where the bar sits, and how large: over the foot of the window, clear of the system's navigation. */
@Composable
private fun Modifier.glassBarPlace(showLabels: Boolean): Modifier = this
    .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Horizontal))
    .padding(start = GlassBarSideMargin, end = GlassBarSideMargin, bottom = glassNavBarBottomGap())
    .widthIn(max = GlassBarMaxWidth)
    .fillMaxWidth()
    .height(glassNavBarHeight(showLabels))

/** Two shadows, as a thing has that floats: a wide one under it, and a thin dark one close to its edge. */
@Composable
private fun GlassShadow(modifier: Modifier) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val shadow = remember(dark) {
        Shadow(radius = 26.dp, color = Color.Black, offset = DpOffset(0.dp, 8.dp), alpha = if (dark) 0.40f else 0.16f)
    }
    val contact = remember(dark) {
        Shadow(radius = 3.dp, color = Color.Black, offset = DpOffset(0.dp, 1.dp), alpha = if (dark) 0.30f else 0.12f)
    }
    Box(modifier.keptWithRoom(ShadowRoom).outerShadow(shadow).outerShadow(contact))
}

/** Sends the lens to [target] as a tap does: a drop of glass on its way, a pill again as it lands. */
private fun CoroutineScope.hop(lens: BarLens, target: Float) {
    if (lens.held || lens.position.targetValue == target) return
    launch { lens.lift.animateTo(0f, LensHopSpec) }
    launch { lens.position.animateTo(target, LensTravelSpec) }
}

/**
 * One lens for all the pages that draw the bar. Gallery and Settings each have a bar of their own and fade into each
 * other, so for a moment both are on screen; with a lens each, the second one set off later and trailed behind the
 * first. [scope] outlives the pages, so a lens on its way arrives also when the page it left is gone.
 */
@Stable
class BarMotion internal constructor(internal val scope: CoroutineScope) {
    internal var lens: BarLens? = null
}

/** What the bars under it share; a new [session] starts with a lens that lies where its first bar opens. */
@Composable
fun rememberBarMotion(session: Any?): BarMotion {
    val scope = rememberCoroutineScope()
    return remember(session) { BarMotion(scope) }
}

/** The lens the bars share; without one a bar keeps its own. */
val LocalBarMotion = staticCompositionLocalOf<BarMotion?> { null }

/** Whether the bar shows its destinations' names under their symbols. */
val LocalBarNames = staticCompositionLocalOf { true }

/**
 * The lens's state, all of it read while drawing, so a moving lens redraws the bar and never recomposes it.
 *
 * [position] is where it lies, in slots from the bar's left edge; [pull] how far a finger past an end takes it along,
 * -1 to 1; [lift] how much of it is a drop of glass instead of a flat pill; [stand] how far a finger that holds it
 * raises it off the bar; [stretch] how much longer than itself it is drawn out. [press] is the whole bar's answer to a
 * finger that holds it, and [glow] the light under that [finger].
 */
@Stable
internal class BarLens(start: Float, val scope: CoroutineScope) {
    /** How many destinations share the bar, all of them as wide as each other. */
    var count by mutableIntStateOf(1)

    val position = Animatable(start)
    val pull = Animatable(0f)
    val lift = Animatable(0f)
    val stand = Animatable(0f)
    val stretch = Animatable(0f)
    val press = Animatable(0f)
    val glow = Animatable(0f)
    var finger by mutableFloatStateOf(0f)

    /** A finger came down on the lens; [held], it is carrying it; [slid], it has moved since. */
    var touched = false
    var held = false
    var slid = false

    /** Where the finger wants the lens, in slots, and how far past an end it is, resisting more the further it goes. */
    var aim = start
        private set
    var overshoot = 0f
        private set

    /** The tab under the held lens, so a tick marks each new one. */
    var tab = 0

    val barGrowth: Float get() = 1f + BarHeldGrowth * press.value

    /** What a symbol under the lens grows to, about its own middle. */
    val grownIcon: () -> Float = { 1f + LensGrowsIcon * lift.value }

    /** The width the slots share in a bar [width] wide. */
    fun track(width: Float, density: Density): Float = with(density) { (width - 2 * GlassTrackInset.toPx()).coerceAtLeast(1f) }

    fun aimAt(x: Float, track: Float) {
        aim = lensPositionForFinger(x, track, count)
        overshoot = lensOvershoot(x, track, count)
    }

    /** Drawn out by speed: a little on a hop, more behind a finger. */
    fun wantedStretch(): Float {
        position.value // The speed is not state of its own: it changes with this.
        if (!position.isRunning) return 0f
        val speed = abs(position.velocity)
        return if (held) (speed * LensHeldStretch).coerceAtMost(LensMaxHeldStretch) else (speed * LensHopStretch).coerceAtMost(LensMaxHopStretch)
    }

    /** Draws the lens out with its speed for as long as a bar shows it; of two bars that do, one is enough. */
    suspend fun stretchWithSpeed() = stretching.withLock {
        // Launched, not collected as the latest: a cancelled move loses the speed it had.
        snapshotFlow { wantedStretch() }.collect { wanted -> scope.launch { stretch.animateTo(wanted, LensStretchSpec) } }
    }

    private val stretching = Mutex()

    /** How far the held bar leans after the lens, in pixels. */
    fun lean(width: Float, density: Density): Float =
        ((position.value + 0.5f) / count - 0.5f) * track(width, density) * BarLean * stand.value

    /**
     * The lens's outline in a bar of [size]. As a drop it fills the bar's height, and held it grows past the bar's own
     * edge. Moving, it draws out along its path and thins; arriving, it is pressed together a little and eases back.
     */
    fun area(size: Size, density: Density): Rect = with(density) {
        val track = track(size.width, density)
        val out = stretch.value
        val grown = GlassLensInset.toPx() * lift.value + LensStand.toPx() * stand.value
        val width = (track / count + 2 * GlassLensOverlap.toPx()) * (1f + out) + 2 * grown
        val height = (size.height - 2 * GlassLensInset.toPx()) * (1f - out * LensThins) + 2 * grown
        val middle = GlassTrackInset.toPx() + lensMiddle(position.value, track, count) + pull.value * LensPastEnd.toPx()
        Rect(middle - width / 2f, (size.height - height) / 2f, middle + width / 2f, (size.height + height) / 2f)
    }
}

/**
 * One finger on the bar, from touch to lift. [onTouch] comes with the touch itself. The lens is picked up when the
 * finger slides sideways past the touch slop or has rested for [LensHoldMillis]; from then on the
 * finger is the lens's alone, so the tab under it never also takes a tap. Positions are measured from the track's left
 * edge; the flag that comes with them tells whether the finger has slid since it came down. [onLetGo] gets the finger's
 * speed in pixels a second, or NaN when the gesture was taken away.
 */
private suspend fun PointerInputScope.slideLens(
    onTouch: (Float) -> Unit,
    onPickUp: (Float, Boolean) -> Unit,
    onMove: (Float, Boolean) -> Unit,
    onLetGo: (Float) -> Unit,
) {
    val inset = GlassTrackInset.toPx()
    awaitEachGesture {
        // The Initial pass: the bar sees each move before the tab under the finger does, and can keep it.
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val tracker = VelocityTracker().apply { addPointerInputChange(down) }
        var speed = Float.NaN
        onTouch(down.position.x - inset)
        try {
            val picked = pickedUp(down, LensHoldMillis) { tracker.addPointerInputChange(it) }
            if (!picked) return@awaitEachGesture
            fun slid(x: Float) = abs(x - down.position.x) > viewConfiguration.touchSlop
            val at = currentEvent.changes.fastFirstOrNull { it.id == down.id }?.position?.x ?: down.position.x
            var sliding = slid(at)
            onPickUp(at - inset, sliding)
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.fastFirstOrNull { it.id == down.id } ?: break
                // A gesture the system takes over (Back, Home) ends as a lift that comes already consumed.
                val takenAway = change.isConsumed
                tracker.addPointerInputChange(change)
                change.consume()
                if (change.changedToUpIgnoreConsumed()) {
                    if (!takenAway) speed = tracker.calculateVelocity().x
                    break
                }
                sliding = sliding || slid(change.position.x)
                onMove(change.position.x - inset, sliding)
            }
        } finally {
            onLetGo(speed)
        }
    }
}

/** Waits until the finger [down] picks the lens up: true once it does, false when it lifts or moves away first. */
private suspend fun AwaitPointerEventScope.pickedUp(
    down: PointerInputChange,
    holdMillis: Long,
    onChange: (PointerInputChange) -> Unit,
): Boolean = withTimeoutOrNull(holdMillis) {
    var picked: Boolean? = null
    while (picked == null) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.fastFirstOrNull { it.id == down.id }
        val moved = change?.let { it.position - down.position } ?: Offset.Zero
        if (change != null) onChange(change)
        picked = when {
            change == null || !change.pressed -> false
            abs(moved.x) > viewConfiguration.touchSlop && abs(moved.x) > abs(moved.y) -> true
            abs(moved.y) > viewConfiguration.touchSlop -> false
            else -> null
        }
    }
    // Kept from the tab under the finger, which would otherwise go on waiting for a hold.
    if (picked) currentEvent.changes.fastForEach { it.consume() }
    picked
} ?: true

/** The bar as liquid glass over [page], with the lens on it: a pill at rest, a drop of clear glass once lifted. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun LiquidBar(page: GlassPage, lens: BarLens, inside: GraphicsLayer, place: Placed, sunk: () -> Float, frosted: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val (body, drop) = key(page.recording) { rememberLiquidGlass() to rememberLiquidGlass() }
    // The page is looked up once more when the bar has arrived, in case it was measured before all was in place.
    val arrived by remember(sunk) { derivedStateOf { sunk() == 0f } }
    LaunchedEffect(arrived) { if (arrived) place.lookAgain() }
    val grey = lensGrey(colors)
    // What is left of the resting lens's grey in the drop it becomes.
    val tinge = grey.copy(alpha = if (dark) 0.18f else 0.12f)
    val bar = remember(dark, frosted) { barOptics(dark, frosted) }
    val pill = remember(dark, grey) { lensAtRest(dark, grey) }
    val light = barGlow(dark)
    Box(modifier.drawWithCache {
        val hole = Path()
        val capsule = Path().capsule(size.toRect())
        val glow = FingerGlow(size, light)
        onDrawBehind {
            val seen = page.recording
            val at = place.on(page, sunk)
            val raised = lens.lift.value.coerceIn(0f, 1f)
            val lifted = raised >= LensFlat
            val area = lens.area(size, this)
            // The resting lens is part of the bar's own glass, and melts into it as the drop rises.
            val glass = bar.copy(inlay = pill.copy(area = area, strength = if (lifted) 1f - raised else 1f))
            body.drawKept(this, size.toRect(), glass, colors.background, seen, at, twice = lifted)
            glow.draw(this, capsule, lens)
            if (!lifted) {
                clipPath(hole.capsule(area)) { drawLayer(inside) }
            } else {
                drop.draw(this, area, dropOptics(dark, raised), colors.background) {
                    if (seen != null && at != null) translate(-at.x, -at.y) { drawLayer(seen) }
                    body.drawAgain(this)
                    glow.draw(this, capsule, lens)
                    // Under the symbols, which keep their colour.
                    drawRect(tinge, area.topLeft, area.size, alpha = raised)
                    drawLayer(inside)
                }
            }
        }
    })
}

/** The bar's liquid glass over [page] with nothing on it. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun LiquidPane(page: GlassPage, place: Placed, frosted: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val body = key(page.recording) { rememberLiquidGlass() }
    val bar = remember(dark, frosted) { barOptics(dark, frosted) }
    Box(modifier.drawBehind {
        body.drawKept(this, size.toRect(), bar, colors.background, page.recording, place.on(page) { 0f }, twice = false)
    })
}

/** The bar's glass without a shader, with nothing on it: see [PlainBar]. */
@Composable
private fun PlainPane(backdrop: GlassBackdrop?, place: Placed, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val tint = plainTone(dark).of(colors.background, chroma = 0.76f).copy(alpha = if (backdrop == null) 0.96f else 0.62f)
    Box(
        modifier
            .clip(CircleShape)
            .then(if (backdrop != null) Modifier.frosted(backdrop.page, place) else Modifier)
            .background(tint)
            .drawWithCache {
                val rim = GlassRim(size, 1.dp.toPx(), dark)
                onDrawBehind { rim.draw(this, 1f) }
            },
    )
}

/** The bar without a shader: blurred over [backdrop] on Android 12, a nearly opaque tint where nothing is blurred. */
@Composable
private fun PlainBar(backdrop: GlassBackdrop?, lens: BarLens, inside: GraphicsLayer, place: Placed, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val grey = lensGrey(colors)
    val pill = remember(dark, grey) { PlainLens(dark, grey) }
    val light = barGlow(dark)
    Box(modifier) {
        PlainPane(backdrop, place, Modifier.matchParentSize())
        // Not clipped by the glass: held, the lens swells past the bar's edge.
        Box(Modifier.matchParentSize().drawWithCache {
            val hole = Path()
            val capsule = Path().capsule(size.toRect())
            val glow = FingerGlow(size, light)
            val line = GlassRimWidth.toPx()
            onDrawBehind {
                glow.draw(this, capsule, lens)
                val raised = lens.lift.value.coerceIn(0f, 1f)
                val area = lens.area(size, this)
                pill.draw(this, area, line)
                clipPath(hole.capsule(area)) { drawLayer(inside) }
                if (raised >= LensFlat) {
                    translate(area.left, area.top) { GlassRim(area.size, 1.dp.toPx(), dark).draw(this, raised) }
                }
            }
        })
    }
}

/**
 * The resting lens where no shader draws it: the same grey glass, its foot lighter than its head and its rim lit from
 * the upper left. Its brushes are kept while its size is. The rim's width comes in pixels: inside a layer that is being
 * recorded a draw scope cannot turn dp into them.
 */
private class PlainLens(private val dark: Boolean, private val tint: Color) {
    private var made: Size = Size.Unspecified
    private lateinit var glass: Brush
    private lateinit var rim: Brush

    fun draw(scope: DrawScope, area: Rect, width: Float) = with(scope) {
        if (area.width < 2f || area.height < 2f) return@with
        if (made != area.size) make(area.size)
        translate(area.left, area.top) {
            drawRoundRect(glass, Offset.Zero, area.size, CornerRadius(area.height / 2f))
            val inner = Size(area.width - width, area.height - width)
            drawRoundRect(rim, Offset(width / 2f, width / 2f), inner, CornerRadius(inner.height / 2f), style = Stroke(width))
        }
    }

    private fun make(size: Size) {
        made = size
        val body = tint.copy(alpha = if (dark) 0.34f else 0.27f)
        glass = Brush.verticalGradient(
            0f to body, 0.5f to body, 1f to Color.White.copy(alpha = if (dark) 0.12f else 0.20f).compositeOver(body), startY = 0f, endY = size.height)
        fun white(share: Float) = Color.White.copy(alpha = share * if (dark) 0.6f else 1f)
        rim = Brush.linearGradient(0f to white(0.8f), 0.4f to white(0.14f), 0.6f to white(0.14f), 1f to white(0.6f),
            start = Offset(size.width / 2f - size.height * 0.6f, 0f), end = Offset(size.width / 2f + size.height * 0.6f, size.height))
    }
}

/**
 * What the bar makes of the brightness behind it. Dark: smoked glass, which adds next to no light, so black stays black
 * and nothing pale lies over the page, and lets less through the brighter it is, down to where white names can be read
 * over a white picture. Light: clear white glass, with a floor under a black page so that dark names can still be read.
 */
internal fun barTone(dark: Boolean) = if (dark) GlassTone(0.015f, 0.84f, -0.46f) else GlassTone(0.56f, 0.44f)

/** The brightness of the bar that shows no page: it has only its own grey to stand out by. */
private fun plainTone(dark: Boolean) = if (dark) GlassTone(0.15f, 0.74f, -0.42f) else GlassTone(0.48f, 0.545f)

/**
 * The capsule's glass: a thick, polished slab. What is behind it stays recognisable and keeps its colours, its rounded
 * edge is wide enough to be seen bending them, and its rim is lit where it faces the light and where that leaves again.
 * On a page with nothing to bend, that light and the shadow under it are what make it glass.
 */
private fun barOptics(dark: Boolean, frosted: Boolean) = GlassOptics(
    tone = barTone(dark),
    chroma = if (dark) 1.15f else 1.25f,
    blur = if (frosted) 9.dp else 2.2.dp,
    bezel = 16.dp,
    bend = 17.dp,
    dispersion = 0.03f,
    rim = GlassRimWidth,
    facing = if (dark) 0.95f else 1f,
    returning = if (dark) 0.60f else 0.90f,
    around = if (dark) 0.12f else 0.50f,
    gleam = if (dark) 0.16f else 0.45f,
    gather = if (dark) 0.05f else 0f,
    line = if (dark) 0f else 0.36f,
    foot = if (dark) 0f else 0.30f,
    depth = if (dark) 0.12f else 0.10f,
)

/** The lens's grey, between the page and what is written on it: lighter than a dark bar, darker than a light one. */
private fun lensGrey(colors: ColorScheme) = lerp(colors.surface, colors.onSurface, if (colors.surface.luminance() < 0.5f) 0.5f else 0.38f)

/** The lens at rest, still without its place. [tint] is its grey. */
internal fun lensAtRest(dark: Boolean, tint: Color) = GlassInlay(
    area = Rect.Zero,
    strength = 1f,
    tint = tint,
    film = if (dark) 0.30f else 0.32f,
    gather = if (dark) 0.10f else 0.20f,
    bezel = 7.dp,
    bend = 2.dp,
)

private val GlassRimWidth = 0.85.dp

/** The lens [raised] off the bar, 0 to 1: a drop that bends what it lies over round its edge, less than the
 * bar does, so a name under it is never cut by its own mirror image. */
private fun dropOptics(dark: Boolean, raised: Float) = GlassOptics(
    bezel = 12.dp,
    bend = 11.dp * raised,
    dispersion = 0.05f * raised,
    chroma = 1f + 0.1f * raised,
    rim = GlassRimWidth,
    facing = (if (dark) 0.95f else 1f) * raised,
    returning = (if (dark) 0.60f else 0.80f) * raised,
    around = (if (dark) 0.12f else 0.30f) * raised,
    gleam = (if (dark) 0.14f else 0.30f) * raised,
    line = (if (dark) 0f else 0.16f) * raised,
    foot = (if (dark) 0f else 0.12f) * raised,
    depth = (if (dark) 0.10f else 0.04f) * raised,
    shadow = (if (dark) 0.34f else 0.16f) * raised,
)

private fun barGlow(dark: Boolean): Float = if (dark) 0.10f else 0.35f

/** The light a finger wakes in the glass: a little everywhere, most under the fingertip. */
private class FingerGlow(private val bar: Size, private val light: Float) {
    private val reach = bar.height * 1.7f
    private val spot = Brush.radialGradient(
        0f to Color.White, 0.25f to Color.White.copy(alpha = 0.78f), 0.5f to Color.White.copy(alpha = 0.37f),
        0.75f to Color.White.copy(alpha = 0.10f), 1f to Color.Transparent,
        center = Offset.Zero, radius = reach,
    )

    fun draw(scope: DrawScope, outline: Path, lens: BarLens) = with(scope) {
        val strength = lens.glow.value.coerceIn(0f, 1f) * light
        if (strength <= 0f) return@with
        clipPath(outline) {
            drawRect(Color.White, Offset.Zero, bar, alpha = strength * 0.4f)
            translate(lens.finger, bar.height / 2f) { drawCircle(spot, reach, Offset.Zero, alpha = strength) }
        }
    }
}

/** Where the bar lies at rest, before it grows, leans or rises into place. Placing it again draws the glass again. */
private class Placed {
    private var coordinates: LayoutCoordinates? = null
    private var count = 0
    private var placings by mutableIntStateOf(0)

    fun at(placed: LayoutCoordinates) {
        coordinates = placed
        lookAgain()
    }

    /** Only writes the state: read here, while the bar is being placed, it would place the bar again on every frame. */
    fun lookAgain() {
        placings = ++count
    }

    /** The bar's corner on [page] once it is no longer [sunk], in whole pixels so that rounding never moves the glass. */
    fun on(page: GlassPage, sunk: () -> Float): Offset? {
        if (placings == 0) return null
        return Snapshot.withoutReadObservation {
            page.offsetOf(coordinates)?.let { Offset(it.x.roundToInt().toFloat(), (it.y - sunk()).roundToInt().toFloat()) }
        }
    }
}

/** One destination: what the slot that takes its touch and the two faces that show it have in common. */
@Stable
private class BarItem(val index: Int, val item: NavItem, val touch: MutableInteractionSource) {
    val label: String get() = item.label
}

@Composable
private fun rememberBarItem(index: Int, item: NavItem): BarItem {
    val touch = remember { MutableInteractionSource() }
    return remember(index, item, touch) { BarItem(index, item, touch) }
}

/** The destinations' symbols and names, all in [color] and each [grown] about its own middle. For the eye only. */
@Composable
private fun BarFaces(items: List<BarItem>, color: Color, grown: () -> Float, showLabels: Boolean, modifier: Modifier) =
    BarNames(items.map { it.label }, items.map { it.item.icon }, { color }, grown, showLabels, modifier)

/** A row of symbols over their names, each in the middle of its place. For the eye only. */
@Composable
private fun BarNames(
    labels: List<String>, icons: List<ImageVector>, color: (Int) -> Color, grown: () -> Float,
    showLabels: Boolean, modifier: Modifier,
) {
    val style = fittedLabelStyle(labels)
    CompositionLocalProvider(LocalDensity provides barLabelDensity()) {
        Row(modifier.padding(horizontal = GlassTrackInset, vertical = GlassLensInset).clearAndSetSemantics { }) {
            labels.forEachIndexed { index, label ->
                Column(
                    Modifier.weight(1f).fillMaxHeight().graphicsLayer {
                        scaleX = grown()
                        scaleY = grown()
                    },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(icons[index], contentDescription = null, Modifier.size(GlassIconSize), tint = color(index))
                    if (showLabels) Text(label, Modifier.padding(top = GlassLabelGap), color = color(index), style = style, maxLines = 1,
                        softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * [barLabelStyle] as large as the longest of [labels] has room for in its place, and so for all of them: with large text
 * or in a narrow window the names get smaller together, and none is cut short.
 */
@Composable
private fun fittedLabelStyle(labels: List<String>): TextStyle {
    val style = barLabelStyle()
    val density = barLabelDensity()
    val measurer = rememberTextMeasurer()
    val direction = LocalLayoutDirection.current
    val inset = screenEdges.only(WindowInsetsSides.Horizontal)
    val window = LocalWindowInfo.current.containerSize.width - inset.getLeft(density, direction) - inset.getRight(density, direction)
    return remember(measurer, style, density, labels, window) {
        with(density) {
            val bar = (window - 2 * GlassBarSideMargin.toPx()).coerceAtMost(GlassBarMaxWidth.toPx())
            val room = (bar - 2 * GlassTrackInset.toPx()) / labels.size - 2 * GlassItemPadding.toPx()
            val longest = labels.maxOf { measurer.measure(it, style, maxLines = 1, softWrap = false, density = density).size.width }
            if (longest <= room) style else style.copy(fontSize = style.fontSize * (room / longest).coerceAtLeast(0.6f))
        }
    }
}

/** Small and heavy, as on iOS; a size up from its 10, which is too small for a text that follows Android's text size. */
@Composable
private fun barLabelStyle(): TextStyle =
    MaterialTheme.typography.labelSmall.copy(
        fontWeight = FontWeight.SemiBold, lineHeight = 13.sp, letterSpacing = 0.sp, fontFeatureSettings = null)

/** The part of one destination that takes the tap, the hold that shows a hidden name, and a keyboard's focus. */
@Composable
private fun BarSlot(item: BarItem, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val focused by item.touch.collectIsFocusedAsState()
    Box(
        modifier
            .selectable(selected = selected, interactionSource = item.touch, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = item.label }
            .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.secondary, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Spacer(Modifier.size(GlassIconSize))
    }
}

/** This path, now the capsule that fills [area]. */
private fun Path.capsule(area: Rect): Path = apply {
    rewind()
    addRoundRect(RoundRect(area, CornerRadius(area.height / 2f)))
}

/** The names stop growing at 1.5 times: a quarter of a phone's width has no room for more. */
@Composable
private fun barLabelDensity(): Density {
    val density = LocalDensity.current
    return if (density.fontScale <= 1.5f) density else remember(density) { Density(density.density, 1.5f) }
}

/** Height of the bar at the current text size, labels shown or not. */
@Composable
internal fun glassNavBarHeight(showLabels: Boolean): Dp {
    val style = barLabelStyle()
    val line = with(barLabelDensity()) { style.lineHeight.takeOrElse { style.fontSize }.toDp() }
    return glassBarHeight(showLabels, line)
}

/** How far the bar floats above the window's bottom edge. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun glassNavBarBottomGap(): Dp {
    val density = LocalDensity.current
    val inset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    return glassBarBottomGap(inset, buttons = WindowInsets.tappableElement.getBottom(density) > 0)
}

/** What the bar covers at the foot of the window: its height and the gap under it. */
@Composable
internal fun glassNavBarSpace(showLabels: Boolean): Dp = glassNavBarBottomGap() + glassNavBarHeight(showLabels)

/**
 * Whether the page is blurred behind the bar right now. [GlassPolicy] decides it from the phone (Android version,
 * memory, the maker's own blur support) and its state (power saving, heat); everywhere else the bar is the plain
 * tinted capsule. Read in composition, so the bar changes as soon as the answer does.
 */
internal fun glassBlurSupported(): Boolean = GlassPolicy.blur

/**
 * A soft shadow around the capsule and not under it: under translucent glass a shadow would show through as a grey
 * smudge. The shadow is drawn once and kept; the clip is rebuilt only when the bar changes size.
 */
private fun Modifier.outerShadow(shadow: Shadow): Modifier =
    drawWithCache {
        val capsule = Path().apply { addRoundRect(RoundRect(size.toRect(), cornerRadius = CornerRadius(size.height / 2f))) }
        onDrawWithContent { clipPath(capsule, ClipOp.Difference) { this@onDrawWithContent.drawContent() } }
    }.dropShadow(CircleShape, shadow)

/**
 * Draws what follows once into a picture of its own, [room] larger than this on every side, and from then on only shows
 * the picture: for soft things that do not change while the page moves under them.
 */
private fun Modifier.keptWithRoom(room: Dp): Modifier = this
    .layout { measurable, constraints ->
        val more = room.roundToPx()
        val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth + 2 * more, constraints.maxHeight + 2 * more))
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-more, -more) }
    }
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .padding(room)

/** What the bar's shadows need round it: the reach of the wide one and how far it falls. */
private val ShadowRoom = 40.dp

/**
 * The lit edge of a capsule of glass [size] large, [width] wide, where no shader draws it: in the dark a line of light
 * along the top and the foot, in the light a thin shade all round, darkest at the ends. Built once per size.
 */
private class GlassRim(size: Size, width: Float, dark: Boolean) {
    private val stroke = Stroke(width)
    private val corner = CornerRadius((size.height - width) / 2f)
    private val topLeft = Offset(width / 2f, width / 2f)
    private val box = Size(size.width - width, size.height - width)
    private val brush = if (dark) Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.24f), 0.5f to Color.Transparent, 1f to Color.White.copy(alpha = 0.20f),
        startY = 0f, endY = size.height,
    ) else (size.height / 2f / size.width).coerceIn(0.01f, 0.49f).let { end ->
        Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = 0.18f), end to Color.Black.copy(alpha = 0.05f),
            1f - end to Color.Black.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.18f),
            startX = 0f, endX = size.width,
        )
    }

    /** Draws the edge at [strength] of its light. */
    fun draw(scope: DrawScope, strength: Float) = with(scope) {
        drawRoundRect(brush, topLeft, box, corner, alpha = strength, style = stroke)
    }
}

/**
 * Android 12's glass: the recorded [page] drawn again under the bar, blurred. The tint is the bar's own background,
 * so it is the same with or without the blur. The layer is made anew whenever the page is recorded anew.
 */
@Composable
private fun Modifier.frosted(page: GlassPage, place: Placed): Modifier {
    val frost = key(page.recording) { rememberGraphicsLayer() }
    return drawWithCache {
        val soft = PlainBlur.toPx()
        frost.renderEffect = BlurEffect(soft, soft, TileMode.Clamp)
        onDrawBehind {
            val seen = page.recording
            val at = place.on(page) { 0f }
            if (seen != null && at != null) {
                frost.record { translate(-at.x, -at.y) { drawLayer(seen) } }
                drawLayer(frost)
            }
        }
    }
}

private val PlainBlur = 20.dp

// How things move. The springs are those measured on iOS, given there as a response time in seconds: a stiffness is
// (2 pi / response) squared.

/** How the lens chases a sliding finger: stiff, with a touch of give, so it follows closely without wobbling. */
private val LensFollowSpec = spring<Float>(dampingRatio = 0.85f, stiffness = 2000f)

/** How the lens travels to a destination: quick and without a bounce. What gives on arrival is its shape. */
private val LensTravelSpec = spring<Float>(dampingRatio = 1f, stiffness = 576f)

/** How it turns into a drop under a finger, and back into a pill. */
private val LensLiftSpec = spring<Float>(dampingRatio = 0.625f, stiffness = 540f)
private val LensDropSpec = spring<Float>(dampingRatio = 0.70f, stiffness = 158f)

/** The same on a hop, up and back down in one: all glass about halfway over, a pill again a little after it lands. */
private val LensHopSpec = keyframes<Float> {
    durationMillis = 440
    1f at 130 using LinearOutSlowInEasing
    0f at 440 using FastOutSlowInEasing
}

/** Loose, so a lens that stops is pressed together a little before it is itself again. */
private val LensStretchSpec = spring<Float>(dampingRatio = 0.42f, stiffness = 320f)

private val BarPressSpec = tween<Float>(durationMillis = 90)
private val BarReleaseSpec = spring<Float>(dampingRatio = 0.6f, stiffness = 530f)
private val GlowInSpec = tween<Float>(durationMillis = 90)
private val GlowOutSpec = tween<Float>(durationMillis = 260)

/** How long a finger rests on the bar before it picks the lens up. */
private const val LensHoldMillis = 120L

/** Below this the lens is as good as flat, and is drawn as the pill it rests as: no shader, no second look at the page. */
private const val LensFlat = 0.01f

/** How much of a drop the lens becomes at the touch of a finger on it. */
private const val LensTouchLift = 0.5f

/** What holding the lens adds to it on each side, over the bar's full height: it stands proud of the bar by this. */
private val LensStand = 5.dp

/** The furthest a finger past an end takes the lens along. */
private val LensPastEnd = 22.dp

/** How much a symbol grows under the lens. */
private const val LensGrowsIcon = 0.16f

/** How far a slot a second draws the lens out, and at most, on a hop and behind a finger; and how much it thins by it. */
private const val LensHopStretch = 0.014f
private const val LensMaxHopStretch = 0.24f
private const val LensHeldStretch = 0.025f
private const val LensMaxHeldStretch = 0.45f
private const val LensThins = 0.4f

/** How much the bar grows under a finger that rests on it; [BarDragPress] of that while the finger slides. */
private const val BarHeldGrowth = 0.05f
private const val BarDragPress = 0.4f

/** How far the bar leans after the lens, as a share of the lens's way from the middle. */
private const val BarLean = 0.018f

/** Height of the bar at the current text size. */
@Composable
fun navBarHeight(): Dp = glassNavBarHeight(LocalBarNames.current)

/** How far the bar floats above the window's bottom edge, clear of the system navigation. */
@Composable
fun navBarBottomGap(): Dp = glassNavBarBottomGap()

/** What the bar covers at the foot of the window: its height and the gap under it. */
@Composable
fun navBarSpace(): Dp = navBarBottomGap() + navBarHeight()
