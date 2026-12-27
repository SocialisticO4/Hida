package app.hida.vault.ui.components

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** How far a predictive back swipe has gone (0 to 1), and from which edge. */
@Stable
class BackSwipe {
    var progress by mutableFloatStateOf(0f)
        internal set
    var fromLeft by mutableStateOf(true)
        internal set
}

/**
 * System back with Android's predictive gesture: while the swipe is held the page shrinks toward
 * the far side and follows the finger ([predictiveBack]); let go past the threshold and [onBack]
 * runs, let go early and the page springs back. A handler registered later (a dialog, a detail
 * page inside the screen) takes precedence, as with BackHandler.
 */
@Composable
fun rememberBackSwipe(enabled: Boolean, onBack: () -> Unit): BackSwipe {
    val swipe = remember { BackSwipe() }
    val settle = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val back = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val latestOnBack by rememberUpdatedState(onBack)
    val latestEnabled by rememberUpdatedState(enabled)
    // A handler that is switched off or leaves while the system is still sending it a swipe makes
    // the dispatcher throw ("This input is not added to any dispatcher"), so it stays registered
    // until the swipe it has begun is over, and only then decides whether Back still applies.
    var swiping by remember { mutableStateOf(false) }
    PredictiveBackHandler(enabled = enabled || swiping) { events ->
        swiping = true
        try {
            events.collect { event: BackEventCompat ->
                swipe.fromLeft = event.swipeEdge == BackEventCompat.EDGE_LEFT
                swipe.progress = event.progress
            }
            swipe.progress = 0f
            if (latestEnabled) latestOnBack()
        } catch (e: CancellationException) {
            val from = swipe.progress
            scope.launch {
                settle.snapTo(from)
                settle.animateTo(0f, back) { swipe.progress = value }
            }
            throw e
        } finally {
            swiping = false
        }
    }
    return swipe
}

/** Draws the page as a held back swipe has it: up to 10 % smaller, shifted, with rounded corners. */
fun Modifier.predictiveBack(swipe: BackSwipe): Modifier = graphicsLayer {
    val p = swipe.progress
    if (p > 0f) {
        val scale = 1f - 0.1f * p
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin(if (swipe.fromLeft) 1f else 0f, 0.5f)
        translationX = (if (swipe.fromLeft) 1f else -1f) * 8.dp.toPx() * p
        shape = RoundedCornerShape((28 * p).dp)
        clip = true
    } else {
        shape = RectangleShape
        clip = false
    }
}
