package app.hida.vault.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import org.intellij.lang.annotations.Language

// Motion blur: a page on the move is drawn out along its way, as on film, and is sharp the moment it rests. The
// shader and its numbers are adapted from Essentials by Sameera Sandakelum (MIT License, open_source_licenses.txt).

/** The streak is as long as the way the page makes in this time, */
private const val ShutterMs = 22f

/** up to this. */
private val LongestStreak = 20.dp

/** Shorter ones are cut down the most, so that a page moved slowly can be read. */
private val ReadableStreak = 4.dp

/** How strong the motion blur is, 1 being Essentials' own; 0 for none, by choice or because the phone has no power to spare. */
val LocalMotionBlur = staticCompositionLocalOf { 0f }

/** Blurs what scrolls up and down inside this as it moves. Put it right before the scrolling itself. */
@Composable
internal fun Modifier.scrollBlur(): Modifier {
    val trail = rememberTrail() ?: return this
    return nestedScroll(trail.scrolling).drawnOut(trail, sideways = false)
}

/** The streak of something on the move; null where there is to be none. */
@Composable
internal fun rememberTrail(): Trail? {
    val strength = LocalMotionBlur.current
    val scope = rememberCoroutineScope()
    val trail = remember { Trail(scope) }
    return trail.takeIf { strength > 0f && motionBlurWorks && EffectBudget.open }
}

/** Follows a page's speed, frame by frame and only while it moves: at rest it asks for no frames and draws no effect. */
@Stable
internal class Trail(private val scope: CoroutineScope) {
    /** Pixels a millisecond, evened out over a few frames. */
    var speed by mutableFloatStateOf(0f)
        private set
    private var way = 0f
    private var following: Job? = null

    val scrolling = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y != 0f) moved(consumed.y)
            return Offset.Zero
        }
    }

    /** The page went [by] pixels on. */
    fun moved(by: Float) {
        way += by
        if (following?.isActive != true) following = scope.launch { follow() }
    }

    private suspend fun follow() {
        // Animations are switched off in Android's settings.
        if (currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) return
        EffectBudget.begin()
        try {
            var last = withFrameNanos { it }
            way = 0f
            do {
                val now = withFrameNanos { it }
                speed = nextSpeed(speed, way, (now - last) / 1_000_000f)
                last = now
                way = 0f
            } while (speed != 0f)
        } finally {
            EffectBudget.end()
        }
    }
}

/** The speed after a frame of [ms] milliseconds in which the page made [way] pixels: quick to rise, quicker to fall. */
internal fun nextSpeed(speed: Float, way: Float, ms: Float): Float {
    if (ms !in 1f..100f) return 0f // The app was held up or away: whatever it moved by was a jump.
    val next = if (way == 0f) speed * 0.45f else speed * 0.35f + way / ms * 0.65f
    return if (abs(next) < 0.02f) 0f else next
}

/** How long the streak is at [speed], in the unit that [longest] and [readable] have too. */
internal fun streak(speed: Float, strength: Float, longest: Float, readable: Float): Float {
    val full = (abs(speed) * ShutterMs * strength).coerceAtMost(longest)
    return if (full == 0f) 0f else full * full / (full + readable)
}

/** The most looks at the page that go into one pixel; the shader's loop is as long. */
private const val MostLooks = 10

/**
 * How many times shorter the page is drawn along its way while it is blurred. The blur takes the detail there anyway, so
 * nothing is lost to the eye, and the chip has that many times fewer pixels to fill and to blur; across, it stays sharp.
 * The finer the display, the more of them it can spare; and a [light] blur is for a phone that missed frames.
 */
internal fun shorter(density: Float, light: Boolean): Int = (if (density >= 3f) 3 else 2) + if (light) 1 else 0

/** A look for every two pixels of the [streak], each of which takes in two: closer ones cost and show nothing. */
internal fun looks(streak: Float, most: Int): Int = (streak / 2f).toInt().plus(2).coerceIn(3, most)

/** Draws this out along the [trail]. */
@Composable
internal fun Modifier.drawnOut(trail: Trail?, sideways: Boolean): Modifier {
    if (trail == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    // The page keeps a layer of its own, so that only the streak is made anew from frame to frame.
    return this then StreakElement(trail, sideways, LocalMotionBlur.current, light = EffectBudget.level != EffectBudget.Level.Full) then Modifier.graphicsLayer()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private data class StreakElement(val trail: Trail, val sideways: Boolean, val strength: Float, val light: Boolean) : ModifierNodeElement<StreakNode>() {
    override fun create() = StreakNode(this)
    override fun update(node: StreakNode) {
        node.look = this
        node.invalidateDraw()
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "drawnOut"
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class StreakNode(var look: StreakElement) : Modifier.Node(), DrawModifierNode {
    override val shouldAutoInvalidate = false
    private var layer: GraphicsLayer? = null

    override fun ContentDrawScope.draw() {
        val (trail, sideways, strength, light) = look
        val shorter = shorter(density, light)
        val length = streak(trail.speed, strength, LongestStreak.toPx(), ReadableStreak.toPx())
        // Too short to see, and at rest: the page as it is.
        if (length < shorter || size.minDimension < 1f) return drawContent()
        val small = layer ?: requireGraphicsContext().createGraphicsLayer().also { layer = it }
        val across = if (sideways) shorter else 1
        val down = if (sideways) 1 else shorter
        val width = ceil(size.width / across).toInt()
        val height = ceil(size.height / down).toInt()
        small.record(IntSize(width, height)) {
            scale(1f / across, 1f / down, Offset.Zero) { this@draw.drawContent() }
        }
        val way = length / shorter
        small.renderEffect = streakEffect(
            width.toFloat(), height.toFloat(), if (sideways) way else 0f, if (sideways) 0f else way,
            looks(way, if (light) MostLooks / 2 else MostLooks),
        )
        scale(across.toFloat(), down.toFloat(), Offset.Zero) { drawLayer(small) }
    }

    override fun onDetach() {
        layer?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        layer = null
    }
}

/** See liquidGlassShader: a version of Android that refuses the shader costs the blur, not the app. */
private val streakShader: Any? by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) null else runCatching { RuntimeShader(StreakShader) }.getOrNull()
}

/** Whether this phone's Android can draw motion blur. */
internal val motionBlurWorks: Boolean get() = streakShader != null

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun streakEffect(width: Float, height: Float, x: Float, y: Float, looks: Int): androidx.compose.ui.graphics.RenderEffect {
    val shader = streakShader as RuntimeShader
    shader.setFloatUniform("size", width, height)
    shader.setFloatUniform("streak", x, y)
    shader.setFloatUniform("looks", looks.toFloat())
    return RenderEffect.createRuntimeShaderEffect(shader, "page").asComposeRenderEffect()
}

@Language("AGSL")
internal const val StreakShader = """
uniform shader page;
uniform float2 size;
uniform float2 streak;
uniform float looks;

half4 main(float2 at) {
    half4 sum = half4(0.0);
    float whole = 0.0;
    for (int i = 0; i < 10; i++) {
        if (float(i) >= looks) break;
        float place = float(i) / (looks - 1.0) - 0.5;
        float weight = 1.0 - 0.5 * abs(place);
        sum += page.eval(clamp(at + streak * place, float2(0.5), size - 0.5)) * half(weight);
        whole += weight;
    }
    return sum / half(whole);
}
"""
