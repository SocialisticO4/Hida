package app.hida.vault.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.hida.vault.ui.theme.LocalTitleFaces
import app.hida.vault.ui.theme.rememberHaptics
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * How far a [PullHeader] is pulled out of its bar ([pulled], 0 to 1). It moves by the scrolling of the page under it,
 * through [connection]: at the page's top a finger that goes on pulling down draws the title out, and it springs back
 * as soon as the finger lets go.
 */
@Stable
class PullHeaderState internal constructor(private val scope: CoroutineScope) {
    internal var pulled by mutableFloatStateOf(0f)
        private set

    /** What a full pull takes, in pixels; none where the window is too short for a large title. */
    internal var reach = 0f
    private var moving: Job? = null

    internal val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (available.y >= 0f || pulled <= 0f || reach <= 0f) return Offset.Zero
            moving?.cancel()
            // The way back up belongs to the title until it is in, then to the page.
            val back = (-available.y).coerceAtMost(pulled * reach)
            pulled = (pulled - back / reach).coerceAtLeast(0f)
            return Offset(0f, -back)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // Only a finger pulls it out; what a fling has left goes to the page's own edge.
            if (available.y <= 0f || reach <= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
            moving?.cancel()
            // It resists more the further it is out.
            pulled = (pulled + available.y * 0.6f * (1f - pulled) / reach).coerceAtMost(1f)
            return Offset(0f, available.y)
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (pulled <= 0f) return Velocity.Zero
            moving?.cancel()
            moving = scope.launch {
                animate(pulled, 0f, animationSpec = Release) { value, _ -> pulled = value.coerceIn(0f, 1f) }
            }
            return available
        }
    }

    private companion object {
        val Release = spring<Float>(dampingRatio = 0.86f, stiffness = 380f)
    }
}

/** The header of a page; another [place] gets one of its own, at rest. */
@Composable
fun rememberPullHeader(place: Any? = Unit): PullHeaderState {
    val scope = rememberCoroutineScope()
    return remember(place) { PullHeaderState(scope) }
}

/**
 * The top of a page: its buttons, and its [title] only where that is needed. A page the bottom bar already names
 * ([named] is false) shows no title at rest, and with no [actions] either it takes no room at all. Any other page (a
 * folder, a setting) has its name in the bar, beside the way back.
 *
 * Pulled down at the page's top, the title comes out large in the middle, in the accent, wider and heavier the
 * further it is pulled, in the manner of the Essentials app (sameerasw/essentials), and springs back when let go. The
 * way back and the actions stay where they are throughout. Screen readers hear the page's name whether it shows or not.
 *
 * A new title fades in when it is about another [subject]; a count that goes up in the same one just changes.
 *
 * Put [PullHeaderState.connection] on the page with `nestedScroll`.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PullHeader(
    title: String,
    state: PullHeaderState,
    modifier: Modifier = Modifier,
    named: Boolean = true,
    subject: Any = title,
    onBack: (() -> Unit)? = null,
    backIcon: ImageVector = HidaIcons.ArrowBack,
    backLabel: String = "Back",
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val large = MaterialTheme.typography.displaySmall
    val small = MaterialTheme.typography.titleLarge
    val density = LocalDensity.current
    // In a window as short as a phone on its side there is no room to pull a title into.
    val tall = with(density) { LocalWindowInfo.current.containerSize.height.toDp() } >= 480.dp
    val reach = if (tall) with(density) { large.lineHeight.toPx() + TitleRoom.toPx() } else 0f
    SideEffect { state.reach = reach }
    // The font's own axes, in a few steps: every one of them is a typeface made from the font file on first use.
    val faces = LocalTitleFaces.current
    val step by remember(state, faces) { derivedStateOf { (state.pulled * (faces.size - 1)).roundToInt() } }
    LaunchedEffect(state, step) { if (step > 0 && step == faces.size - 1) haptics.select() }
    val shown = remember { Animatable(1f) }
    val first = remember { booleanArrayOf(true) }
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(subject) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        shown.snapTo(0f)
        shown.animateTo(1f, fade)
    }
    Layout(
        // A pane has a name of its own, which TalkBack reads out as the page opens.
        modifier = modifier.background(scheme.background).windowInsetsPadding(TopAppBarDefaults.windowInsets).semantics { paneTitle = title },
        content = {
            Row { if (onBack != null) IconAction(backIcon, backLabel, onBack, tint = scheme.onSurface) }
            Text(
                title,
                (if (named) Modifier.semantics { heading() } else Modifier.clearAndSetSemantics { }).graphicsLayer {
                    alpha = shown.value * if (named) 1f else titleOut(state.pulled)
                },
                color = if (named) lerp(scheme.onSurface, scheme.primary, state.pulled) else scheme.primary,
                style = large.copy(fontFamily = faces[step], fontWeight = FontWeight.Medium),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (actions != null) CompositionLocalProvider(LocalContentColor provides scheme.onSurface) { actions() }
            }
        },
    ) { (navigation, text, buttons), constraints ->
        val width = constraints.maxWidth
        val bar = if (named || onBack != null || actions != null) BarHeight.roundToPx() else 0
        val edge = 4.dp.roundToPx()
        val margin = 16.dp.roundToPx()
        val loose = Constraints(maxWidth = width, maxHeight = BarHeight.roundToPx())
        val back = navigation.measure(loose)
        val tools = buttons.measure(loose)
        // A long title is drawn smaller to fit its line, somewhat under the bar's size, and only then cut short. Text the
        // phone enlarges has further to go before it is small.
        val least = small.fontSize.toPx() / large.fontSize.toPx()
        val across = (width - 2 * margin).coerceAtLeast(1)
        val name = text.measure(Constraints(maxWidth = (across / (least * if (fontScale >= 1.3f) 0.62f else 0.85f)).toInt()))
        val pulled = state.pulled
        val out = reach * pulled
        layout(width, (bar + out).roundToInt()) {
            back.placeRelative(edge, (bar - back.height) / 2)
            tools.placeRelative(width - tools.width - edge, (bar - tools.height) / 2)
            if (!named && pulled == 0f) return@layout
            val natural = name.width.coerceAtLeast(1).toFloat()
            val grown = minOf(1f + TitleGrowth * pulled, across / natural)
            // Drawn out it stands in the room it has made for itself; on its way it comes down from the bar.
            val low = bar + (reach - TitleLift.toPx()) * pulled / 2f
            val scale: Float
            val x: Float
            val y: Float
            if (named) {
                // At rest it is a small bar's title: that size, or less where the buttons leave a long one no room.
                val start = if (back.width > 0) edge + back.width + edge else margin
                val room = (width - start - tools.width - 2 * edge).coerceAtLeast(1)
                val shrunk = minOf(least, room / natural)
                val way = (pulled / TitleOut).coerceIn(0f, 1f)
                scale = lerp(shrunk, grown, way)
                val middle = lerp(start + natural * shrunk / 2f, width / 2f, way)
                x = if (layoutDirection == LayoutDirection.Rtl) width - middle else middle
                y = lerp(bar / 2f, low, way)
            } else {
                scale = grown * (0.7f + 0.3f * titleOut(pulled))
                x = width / 2f
                y = low
            }
            name.placeWithLayer((x - name.width / 2f).roundToInt(), (y - name.height / 2f).roundToInt()) {
                scaleX = scale
                scaleY = scale
            }
        }
    }
}

/** The bar the buttons stand in, as tall as Material's small top bar. */
private val BarHeight = 64.dp

/** What a full pull makes room for beyond the title's own line, and how far of that the title sits nearer the bar. */
private val TitleRoom = 88.dp
private val TitleLift = 8.dp

/** How far out a title that was not there is at [pulled]: it waits until there is room for it above the rows. */
private fun titleOut(pulled: Float): Float = ((pulled - TitleIn) / (TitleOut - TitleIn)).coerceIn(0f, 1f)

/** Where in a full pull the title is out, and where one that was not there begins; how much larger than its style it ends. */
private const val TitleOut = 0.45f
private const val TitleIn = 0.18f
private const val TitleGrowth = 0.28f
