package app.hida.vault.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.hida.vault.ui.theme.rememberHaptics
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Let go this far along, or this fast (a second), a sideways swipe opens the next section. */
private val SwipeFar = 72.dp
private val SwipeFast = 400.dp

/** How much of the finger's way the page goes: some towards another section, hardly any past the last one. */
private const val PageFollows = 0.5f
private const val PageResists = 0.12f

/** Where the new section starts from, as a share of the page's width, before it glides into place. */
private const val EntersFrom = 0.18f

/**
 * A sideways swipe on the page opens the section beside the open one, as a tap on the bottom bar does.
 *
 * The page's own gestures come first. It is a swipe only once one finger has moved clearly more sideways than up or
 * down and nothing on the page has claimed it: scrolling, two fingers changing the size of the pictures and a long
 * press that sweeps over files all keep their fingers. The bar lies over the page, so a finger on it never gets here.
 *
 * [onSwipe] gets -1 for the section before this one and 1 for the one after it, and returns whether this page stays
 * and shows it; it then glides in from that side. It is not called where [previous] or [next] says there is none.
 */
@Composable
fun Modifier.sectionSwipe(enabled: Boolean, previous: Boolean, next: Boolean, onSwipe: (step: Int) -> Boolean): Modifier {
    val latestEnabled by rememberUpdatedState(enabled)
    val latestOnSwipe by rememberUpdatedState(onSwipe)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // A finger that moves left uncovers what is on the right.
    val onTheRight by rememberUpdatedState(if (rtl) previous else next)
    val onTheLeft by rememberUpdatedState(if (rtl) next else previous)
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val spring = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    var shift by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<Job?>(null) }
    val trail = rememberTrail()
    val latestTrail by rememberUpdatedState(trail)

    fun move(to: Float) {
        latestTrail?.moved(to - shift)
        shift = to
    }

    fun settle(from: Float) {
        settling?.cancel()
        shift = from
        if (from != 0f) settling = scope.launch { animate(from, 0f, animationSpec = spring) { value, _ -> move(value) } }
    }

    return this
        .pointerInput(rtl) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val tracker = VelocityTracker().apply { addPointerInputChange(down) }
                val start = sideways(down, { latestEnabled }) { tracker.addPointerInputChange(it) } ?: return@awaitEachGesture
                settling?.cancel()
                val rest = shift
                var step = 0
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        // Taken by the page (a second finger) or by the system (Back, Home).
                        if (change.isConsumed) break
                        tracker.addPointerInputChange(change)
                        val travel = change.position.x - start.position.x
                        val opens = if (travel < 0) onTheRight else onTheLeft
                        change.consume()
                        if (change.changedToUpIgnoreConsumed()) {
                            if (opens) step = swipeStep(travel, tracker.calculateVelocity().x, SwipeFar.toPx(), SwipeFast.toPx())
                            break
                        }
                        move(rest + travel * if (opens) PageFollows else PageResists)
                    }
                } finally {
                    if (step == 0) settle(shift)
                }
                if (step != 0) {
                    haptics.select()
                    val stays = latestOnSwipe(if (rtl) -step else step)
                    settle(if (stays) step * size.width * EntersFrom else shift)
                }
            }
        }
        .offset { IntOffset(shift.roundToInt(), 0) }
        .drawnOut(trail, sideways = true)
}

/** Waits until the finger [down] moves sideways; null once it does anything else or the page takes it. */
private suspend fun AwaitPointerEventScope.sideways(
    down: PointerInputChange,
    enabled: () -> Boolean,
    onChange: (PointerInputChange) -> Unit,
): PointerInputChange? {
    val slop = viewConfiguration.touchSlop
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.singleOrNull()?.takeIf { it.id == down.id } ?: return null
        if (!enabled() || !change.pressed || change.isConsumed) return null
        onChange(change)
        val moved = change.position - down.position
        when {
            abs(moved.x) > slop && abs(moved.x) > 1.5f * abs(moved.y) -> {
                change.consume()
                return change
            }
            abs(moved.y) > slop -> return null
        }
    }
}

/**
 * What a finger that is let go after [travel] pixels at [speed] pixels a second asks for: 1 for what lies on the right
 * (it moved left), -1 for the left, 0 for staying. A finger on its way back has changed its mind.
 */
internal fun swipeStep(travel: Float, speed: Float, far: Float, fast: Float): Int {
    val side = if (travel < 0) 1 else -1
    return when {
        travel == 0f || (abs(speed) >= fast && speed * travel < 0) -> 0
        abs(travel) >= far || abs(speed) >= fast -> side
        else -> 0
    }
}
