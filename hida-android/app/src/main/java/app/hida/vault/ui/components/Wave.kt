package app.hida.vault.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.intellij.lang.annotations.Language

// The ripple animation: a press on one of a few buttons sends a wave over the page, as a finger does over water. The
// shader and its numbers are adapted from Essentials by Sameera Sandakelum (MIT License, open_source_licenses.txt).

/** By then even the far corner of a tablet has come to rest. */
private const val WaveSeconds = 2.4f

/** The wave has died away where it passed this long ago. */
private const val WaveRest = 1.5f
private val WaveHeight = 34.dp

/** How far the wave gets in a second. */
private val WaveSpeed = 1400.dp

/**
 * The one wave of the vault's pages. It lies on the page alone ([wavy]): the bar and the buttons float still above it,
 * and the glass shows it passing underneath. The lock screens are no such page, so nothing ever moves there.
 */
@Stable
class Wave internal constructor(private val scope: CoroutineScope, private val wanted: () -> Boolean) {
    /** Where the screen was last touched, in the window: whatever starts the wave was pressed there. */
    internal var touchedAt: Offset? = null

    internal var from: Offset? by mutableStateOf(null)
        private set

    /** Seconds since it set off; 0 while the water is still. */
    internal var time by mutableFloatStateOf(0f)
        private set
    private var run: Job? = null

    /** Sets off from the last touch, if the user has the ripple on and this phone can draw it. */
    fun start() {
        if (!waveWorks || !GlassPolicy.able || !EffectBudget.open || !wanted()) return
        run?.cancel()
        from = touchedAt
        run = scope.launch {
            EffectBudget.begin()
            try {
                // With animations switched off in Android's settings this is over at once.
                animate(0f, WaveSeconds, animationSpec = tween((WaveSeconds * 1000).toInt(), easing = LinearEasing)) { value, _ -> time = value }
                time = 0f
            } finally {
                EffectBudget.end()
            }
        }
    }
}

/** The wave of one [session]: a new one starts with still water. */
@Composable
internal fun rememberWave(session: Any?, wanted: () -> Boolean): Wave {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(wanted)
    return remember(session) { Wave(scope) { latest() } }
}

/** Null where nothing makes waves. */
val LocalWave = staticCompositionLocalOf<Wave?> { null }

/** The page the wave runs over. */
@Composable
internal fun Modifier.wavy(): Modifier {
    val wave = LocalWave.current
    if (wave == null || !waveWorks || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val place = remember { Place() }
    return onPlaced { place.coordinates = it }.graphicsLayer {
        // Still water costs nothing, and a phone that can't keep up is let off in the middle of a wave.
        renderEffect = if (wave.time <= 0f || !EffectBudget.open) null else {
            val from = wave.from?.let { at -> place.coordinates?.takeIf { it.isAttached }?.windowToLocal(at) }
                ?: Offset(size.width / 2, size.height / 2)
            // The smaller the page, the sooner it has all passed.
            if (wave.time > farthest(size, from) / WaveSpeed.toPx() + WaveRest) null
            else waveEffect(size.width, size.height, from, wave.time, WaveHeight.toPx(), WaveSpeed.toPx())
        }
    }
}

/** From [from] to the corner of a page of this [size] that is farthest away. */
internal fun farthest(size: Size, from: Offset): Float =
    hypot(maxOf(from.x, size.width - from.x), maxOf(from.y, size.height - from.y))

private class Place(var coordinates: LayoutCoordinates? = null)

/** See liquidGlassShader: a version of Android that refuses the shader costs the wave, not the app. */
private val waveShader: Any? by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) null else runCatching { RuntimeShader(WaveShader) }.getOrNull()
}

/** Whether this phone's Android can draw the wave. */
internal val waveWorks: Boolean get() = waveShader != null

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun waveEffect(width: Float, height: Float, from: Offset, time: Float, rise: Float, speed: Float): androidx.compose.ui.graphics.RenderEffect {
    val shader = waveShader as RuntimeShader
    shader.setFloatUniform("size", width, height)
    shader.setFloatUniform("from", from.x, from.y)
    shader.setFloatUniform("time", time)
    shader.setFloatUniform("rise", rise)
    shader.setFloatUniform("speed", speed)
    return RenderEffect.createRuntimeShaderEffect(shader, "page").asComposeRenderEffect()
}

@Language("AGSL")
internal const val WaveShader = """
uniform shader page;
uniform float2 size;
uniform float2 from;
uniform float time;
uniform float rise;
uniform float speed;

// A swing that dies away, 1 high at most.
float swing(float t, float beat, float decay) {
    return t > 0.0 ? sin(beat * t) * exp(-decay * t) : 0.0;
}

half4 main(float2 at) {
    float2 away = at - from;
    float far = length(away);
    // The wave gets here later than it set off, and a second, lower one follows it.
    float t = time - far / speed;
    if (t <= 0.0) return page.eval(at);
    float wave = swing(t, 12.0, 4.5) + 0.55 * swing(t - 0.22, 13.8, 3.6);
    half4 color = page.eval(clamp(at + away / max(far, 1.0) * rise * wave, float2(0.5), size - 0.5));
    // Its crests catch the light and its hollows lose some.
    color.rgb = clamp(color.rgb + half(0.16 * wave) * color.a, half3(0.0), half3(color.a));
    return color;
}
"""
