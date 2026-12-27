package app.hida.vault.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.intellij.lang.annotations.Language

// Liquid glass: a capsule that bends what is behind it round its edge, as a thick piece of polished glass does, and
// catches the light on its rim. Android 13 and later, where a RuntimeShader can draw it. The page is not copied: it is
// recorded once and drawn twice, in its place and again under the glass. The bar on an iPhone was the measure for how
// clear and how strong it is; the idea of drawing it with one shader over the blurred page, and the split of its
// colours, follow Kyant's AndroidLiquidGlass (Apache License 2.0).

/** The page that glass lies over: its recording, kept by [glassPage], and where it sits. */
@Stable
internal class GlassPage {
    /** Null while there is nothing to look at: before the page first draws, and while the app is stopped. */
    var recording: GraphicsLayer? by mutableStateOf(null)

    var place: LayoutCoordinates? = null

    /** Where [glass], attached to the same window, lies on this page; null until both are placed. */
    fun offsetOf(glass: LayoutCoordinates?): Offset? {
        val page = place?.takeIf { it.isAttached } ?: return null
        return page.localPositionOf(glass?.takeIf { it.isAttached } ?: return null)
    }
}

/**
 * Records this content for [page] as it draws. It must have a layer of its own (a `graphicsLayer` before this), or
 * every redraw of a neighbour records it again; and the glass must lie beside it, never inside.
 */
internal fun Modifier.glassPage(page: GlassPage): Modifier = this then GlassPageElement(page)

private data class GlassPageElement(val page: GlassPage) : ModifierNodeElement<GlassPageNode>() {
    override fun create() = GlassPageNode(page)
    override fun update(node: GlassPageNode) = node.moveTo(page)
    override fun InspectorInfo.inspectableProperties() {
        name = "glassPage"
    }
}

private class GlassPageNode(private var page: GlassPage) :
    Modifier.Node(), DrawModifierNode, LayoutAwareModifierNode, CompositionLocalConsumerModifierNode {

    // Android stops noticing changes inside a recorded layer once its activity was stopped and started again, so the
    // recording is dropped on every stop and made afresh on the next start.
    override fun onAttach() {
        coroutineScope.launch {
            currentValueOf(LocalLifecycleOwner).lifecycle.currentStateFlow
                .map { it.isAtLeast(Lifecycle.State.STARTED) }
                .distinctUntilChanged()
                .collect { started -> if (started) open() else close() }
        }
    }

    fun moveTo(other: GlassPage) {
        if (other === page) return
        other.place = page.place
        close()
        page = other
        open()
    }

    private fun open() {
        if (page.recording == null) page.recording = requireGraphicsContext().createGraphicsLayer()
    }

    private fun close() {
        page.recording?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        page.recording = null
    }

    override fun ContentDrawScope.draw() {
        val recording = page.recording ?: return drawContent()
        recording.record { this@draw.drawContent() }
        drawLayer(recording)
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        page.place = coordinates
    }

    override fun onDetach() {
        close()
        page.place = null
    }
}

/**
 * How a piece of glass treats light. Lengths are in dp; every strength is 0 to 1.
 *
 * The glass is flat in the middle and rounds off over its outer [bezel]. There it looks sideways, more the nearer the
 * edge, where it shows what lies [bend] further in: whatever crosses the edge is drawn out and then mirrored, which is
 * what tells glass from a tint. [dispersion] splits that light into its colours. [blur] frosts what is behind.
 *
 * [tone] is what the glass makes of the brightness behind it, so that its symbols stay readable whatever passes under
 * it, and [chroma] scales the colour that is left. [depth] is the shade a thick piece has inside its upper edge, and
 * [shadow] the one it casts.
 *
 * Light falls from the upper left. [facing] is what the rim that faces it throws back, [returning] what leaves through
 * the rim opposite, and [around] what the whole rim keeps; the rim has lost two thirds of its light at [rim]. [gleam]
 * is the light that enters the rounded edge and spreads into it, and [gather] what collects at the foot; both take on
 * something of [ambient], the colour the glass stands in. [line] darkens the rim's outermost half all round and [foot]
 * its lower side, which is what draws white glass on a white page.
 *
 * [inlay] is a second, smaller piece resting on the first: the open destination's.
 */
internal data class GlassOptics(
    val tone: GlassTone = GlassTone.Clear,
    val chroma: Float = 1f,
    val blur: Dp = 0.dp,
    val bezel: Dp = 14.dp,
    val bend: Dp = 14.dp,
    val dispersion: Float = 0f,
    val rim: Dp = 1.dp,
    val facing: Float = 0f,
    val returning: Float = 0f,
    val around: Float = 0f,
    val gleam: Float = 0f,
    val gather: Float = 0f,
    val ambient: Color = Color.White,
    val line: Float = 0f,
    val foot: Float = 0f,
    val depth: Float = 0f,
    val shadow: Float = 0f,
    val inlay: GlassInlay? = null,
)

/**
 * A capsule of glass over [area] of the piece it rests on, there at [strength]. It bends the page once more, by [bend]
 * over its own [bezel], and is coloured: [film] of what is seen through it is [tint], which pulls bright pictures down
 * and dark ones up to where a symbol in the accent can be read, and strong colours less than the rest. [gather] is the light at its foot.
 */
internal data class GlassInlay(
    val area: Rect,
    val strength: Float,
    val tint: Color,
    val film: Float,
    val gather: Float,
    val bezel: Dp,
    val bend: Dp,
)

/** Brightness through the glass, 0 to 1: [floor] + [slope] x + [hold] x². */
internal data class GlassTone(val floor: Float, val slope: Float, val hold: Float = 0f) {
    /** What a plain [color] behind the glass looks like through it, for the bar that has no glass to show it with. */
    fun of(color: Color, chroma: Float): Color {
        val bright = 0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue
        val through = floor + slope * bright + hold * bright * bright
        fun channel(value: Float) = (through + (value - bright) * chroma).coerceIn(0f, 1f)
        return Color(channel(color.red), channel(color.green), channel(color.blue))
    }

    companion object {
        val Clear = GlassTone(0f, 1f)
    }
}

/**
 * The one shader all glass is drawn with, or null where Android has none (before 13) or refuses it. From Android 13 on
 * it should not, but each version reserves a few more words of the shader language, and one that this shader uses would
 * otherwise stop the app from opening after a system update. An effect copies the values set on the shader when it is
 * made, so one shader serves every piece of glass.
 */
private val liquidGlassShader: Any? by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) null
    else runCatching { RuntimeShader(LiquidGlassShader) }
        .getOrNull()
}

/** Whether this phone's Android can draw liquid glass. */
internal val liquidGlassWorks: Boolean get() = liquidGlassShader != null

@Composable
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun rememberLiquidGlass(): LiquidGlass {
    val layer = rememberGraphicsLayer()
    val soft = rememberGraphicsLayer()
    val finished = rememberGraphicsLayer()
    return remember(layer, soft, finished) { LiquidGlass(layer, soft, finished) }
}

/**
 * One piece of glass, drawn into [layer]. Android filters a layer again whenever it is recorded again, or drawn in two
 * places at once; so the glass is recorded only when it changes itself (what is behind it may change freely, that is
 * looked up live), and for a second look at it in the same frame it is first drawn into [finished].
 *
 * What the glass blurs, it looks at in [soft], a smaller picture of it. The blur costs far more than all the rest, since
 * it looks at some twenty-five places for each pixel; at half the size there are a quarter of the
 * pixels and half the places, and once blurred the two cannot be told apart.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class LiquidGlass(private val layer: GraphicsLayer, private val soft: GraphicsLayer, private val finished: GraphicsLayer) {
    private val shader = liquidGlassShader as RuntimeShader
    private var shape: Rect? = null
    private var optics: GlassOptics? = null
    private var kept: Kept? = null
    private var looks = 1
    private var softened = 0f

    init {
        finished.compositingStrategy = CompositingStrategy.Offscreen
    }

    /** Draws a capsule of glass over [area], looking at [behind], which draws as if straight into this scope. */
    fun draw(scope: DrawScope, area: Rect, optics: GlassOptics, ground: Color, behind: DrawScope.() -> Unit) = with(scope) {
        if (area.width < 1f || area.height < 1f) return@with
        record(this, area, optics, ground, behind)
        drawLayer(layer)
    }

    /**
     * As [draw], over [page] seen from [at], but recorded again only when something here is different: nothing is done
     * for a page that scrolls. With [twice] the glass can be drawn once more in this frame, by [drawAgain].
     */
    fun drawKept(scope: DrawScope, area: Rect, optics: GlassOptics, ground: Color, page: GraphicsLayer?, at: Offset?, twice: Boolean) =
        with(scope) {
            if (area.width < 1f || area.height < 1f) return@with
            val now = Kept(area, optics, ground, page, at, density)
            if (now != kept) {
                record(this, area, optics, ground) { if (page != null && at != null) translate(-at.x, -at.y) { drawLayer(page) } }
                kept = now
                looks = 1
            }
            // Recorded as it comes into use, not before: Android may have dropped what a layer out of sight points to.
            if (twice && looks == 1) finish(this)
            looks = if (twice) 2 else 1
            drawLayer(if (twice) finished else layer)
        }

    private fun finish(scope: DrawScope) = with(scope) {
        val corner = layer.topLeft
        finished.record(layer.size) { translate(-corner.x.toFloat(), -corner.y.toFloat()) { drawLayer(layer) } }
        finished.topLeft = corner
    }

    /** Draws the glass as [drawKept] left it, for other glass that lies over it and looks at it. */
    fun drawAgain(scope: DrawScope) = with(scope) { drawLayer(finished) }

    private fun record(scope: DrawScope, area: Rect, optics: GlassOptics, ground: Color, behind: DrawScope.() -> Unit) = with(scope) {
        // Room round the capsule for what its edge must not run out of: the blur's reach, and the shadow under it.
        val margin = ceil(maxOf(optics.blur.toPx() * BlurMargin, if (optics.shadow > 0f) (ShadowReach + ShadowDrop).toPx() else 1f))
        val left = floor(area.left - margin)
        val top = floor(area.top - margin)
        val size = IntSize(ceil(area.right + margin - left).toInt(), ceil(area.bottom + margin - top).toInt())
        val radius = optics.blur.toPx()
        if (radius > 0f) {
            val step = blurStep(radius)
            soft.record(IntSize(ceilDiv(size.width, step), ceilDiv(size.height, step))) {
                drawRect(ground)
                scale(1f / step, Offset.Zero) { translate(-left, -top) { behind() } }
            }
            if (softened != radius) {
                val small = smallRadius(radius, step)
                soft.renderEffect = BlurEffect(small, small, TileMode.Clamp)
                softened = radius
            }
            layer.record(size) { scale(step.toFloat(), Offset.Zero) { drawLayer(soft) } }
        } else {
            layer.record(size) {
                drawRect(ground)
                translate(-left, -top) { behind() }
            }
        }
        layer.topLeft = IntOffset(left.toInt(), top.toInt())
        val local = area.translate(-left, -top)
        if (shape != local || this@LiquidGlass.optics != optics) {
            layer.renderEffect = effect(local, optics)
            shape = local
            this@LiquidGlass.optics = optics
        }
    }

    private fun DrawScope.effect(area: Rect, optics: GlassOptics): androidx.compose.ui.graphics.RenderEffect {
        shader.setFloatUniform("origin", area.left, area.top)
        shader.setFloatUniform("size", area.width, area.height)
        // A bezel past the middle would meet the one from the other side in a visible seam.
        val middle = minOf(area.width, area.height) / 2f
        shader.setFloatUniform("bezel", optics.bezel.toPx().coerceAtMost(middle))
        shader.setFloatUniform("bend", optics.bend.toPx())
        shader.setFloatUniform("dispersion", optics.dispersion)
        shader.setFloatUniform("tone", optics.tone.floor, optics.tone.slope, optics.tone.hold)
        shader.setFloatUniform("chroma", optics.chroma)
        shader.setFloatUniform("rim", optics.rim.toPx())
        shader.setFloatUniform("light", optics.facing, optics.returning, optics.around, optics.gleam)
        shader.setFloatUniform("gather", optics.gather)
        shader.setFloatUniform("ambient", optics.ambient.red, optics.ambient.green, optics.ambient.blue)
        shader.setFloatUniform("contour", optics.line, optics.foot)
        shader.setFloatUniform("depth", optics.depth, DepthReach.toPx())
        shader.setFloatUniform("shadow", optics.shadow, ShadowReach.toPx(), ShadowDrop.toPx())
        val inlay = optics.inlay?.takeIf { it.strength > 0f && it.area.width > 2f && it.area.height > 2f }
        shader.setFloatUniform("inlayOn", inlay?.strength ?: 0f)
        if (inlay != null) {
            val half = minOf(inlay.area.width, inlay.area.height) / 2f
            shader.setFloatUniform("inlay", inlay.area.center.x, inlay.area.center.y, inlay.area.width / 2f, inlay.area.height / 2f)
            shader.setFloatUniform("inlayEdge", inlay.bezel.toPx().coerceAtMost(half), inlay.bend.toPx())
            shader.setFloatUniform("inlayTint", inlay.tint.red, inlay.tint.green, inlay.tint.blue, inlay.film)
            shader.setFloatUniform("inlayGather", inlay.gather)
        }
        return RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }

    private data class Kept(val area: Rect, val optics: GlassOptics, val ground: Color, val page: GraphicsLayer?, val at: Offset?, val density: Float)
}

/** What a blur needs round the glass, in its own radius; Android's radius is about 1.7 times the blur's sigma. */
private const val BlurMargin = 0.9f

/** How far Android's blur of [radius] pixels spreads, as the sigma of its bell curve. */
private fun blurSigma(radius: Float) = radius * 0.57735f + 0.5f

/** How many times smaller a picture is blurred: as small as leaves the blur itself enough pixels to be smooth. */
internal fun blurStep(radius: Float): Int = when {
    blurSigma(radius) >= 8f -> 4
    blurSigma(radius) >= 2.5f -> 2
    else -> 1
}

/** The radius that blurs a picture [step] times smaller as [radius] does the whole one; enlarging it adds the rest. */
internal fun smallRadius(radius: Float, step: Int): Float {
    if (step == 1) return radius
    val sigma = blurSigma(radius) / step
    return ((sqrt(sigma * sigma - 0.25f) - 0.5f) / 0.57735f).coerceAtLeast(0f)
}

private fun ceilDiv(length: Int, step: Int) = (length + step - 1) / step

private val DepthReach = 8.dp
private val ShadowReach = 14.dp
private val ShadowDrop = 4.dp

/**
 * The glass itself. The distance to the capsule's edge gives, for each pixel, how far into the rounded bezel it lies
 * and which way the surface leans there; from those come the bent look-up into the page, the light on the rim and the
 * soft edge. The inlay is worked out in the same pass, so a resting bar costs one look at the page.
 */
@Language("AGSL")
private const val LiquidGlassShader = """
uniform shader content;
uniform float2 origin;
uniform float2 size;
uniform float bezel;
uniform float bend;
uniform float dispersion;
uniform float3 tone;
uniform float chroma;
uniform float rim;
uniform float4 light;
uniform float gather;
uniform float3 ambient;
uniform float2 contour;
uniform float2 depth;
uniform float3 shadow;
uniform float inlayOn;
uniform float4 inlay;
uniform float2 inlayEdge;
uniform float4 inlayTint;
uniform float inlayGather;

const half3 Luma = half3(0.2126, 0.7152, 0.0722);
const float2 Sun = float2(-0.42, -0.9075);

// From the line the capsule is rounded about, wide or (with very large text) tall.
float2 fromSpine(float2 c, float2 h, float r) {
    return sign(c) * max(abs(c) - (h - r), 0.0);
}

// The colours along the bend, red furthest out and violet furthest in: seven looks where they lie far apart, one a
// colour where they are close, and a single one where they would share a pixel.
half3 split(float2 at, float2 fan) {
    float apart = dot(fan, fan);
    if (apart < 0.36) return content.eval(at).rgb;
    if (apart < 12.0) return half3(content.eval(at + fan * 0.571).r, content.eval(at + fan * 0.095).g, content.eval(at - fan * 0.667).b);
    half3 a = content.eval(at + fan).rgb;
    half3 b = content.eval(at + fan * 0.6667).rgb;
    half3 c = content.eval(at + fan * 0.3333).rgb;
    half3 d = content.eval(at).rgb;
    half3 e = content.eval(at - fan * 0.3333).rgb;
    half3 f = content.eval(at - fan * 0.6667).rgb;
    half3 g = content.eval(at - fan).rgb;
    return half3((a.r + b.r + c.r + 0.5 * d.r) / 3.5, (0.5 * b.g + c.g + d.g + e.g) / 3.5, (e.b + f.b + g.b) / 3.0);
}

// The light on a rounded edge that leans towards n: spread through its bezel, and the fine line on its rim.
half3 lit(half3 color, float2 n, float t, float inside, half3 glow) {
    float facing = dot(n, Sun);
    float turned = abs(facing);
    float spread = light.w * t * t * t * (0.35 + 0.65 * turned);
    color += (1.0 - color) * glow * half(clamp(spread, 0.0, 1.0));
    float line = light.z + (facing > 0.0 ? light.x : light.y) * turned * turned * turned;
    return color + (1.0 - color) * half(clamp(line * exp(-inside * inside / (rim * rim)), 0.0, 1.0));
}

// Light that came in from above collects towards the foot of a piece h high, c from its middle.
half gathered(float amount, float c, float h) {
    float fall = clamp(c / h * 0.5 + 0.5, 0.0, 1.0);
    return half(amount * fall * fall * fall);
}

half4 main(float2 p) {
    float2 h = size * 0.5;
    float2 c = p - origin - h;
    float r = min(h.x, h.y);
    float2 s = fromSpine(c, h, r);
    float reach = length(s);
    float cover = clamp(r - reach + 0.5, 0.0, 1.0);

    float under = 0.0;
    if (shadow.x > 0.0 && cover < 1.0) {
        float away = max(length(fromSpine(c - float2(0.0, shadow.z), h, r)) - r, 0.0) / shadow.y;
        float near = clamp(1.0 - away, 0.0, 1.0);
        under = shadow.x * near * near * (1.0 - cover);
    }
    if (cover <= 0.0) return half4(0.0, 0.0, 0.0, half(under));

    float2 n = s / max(reach, 0.001);
    float inside = max(r - reach, 0.0);
    float t = clamp(1.0 - inside / bezel, 0.0, 1.0);
    // Steep, so that all the folding is done close to the rim and nothing behind a symbol is drawn double.
    float2 lean = n * t * t * t * bend;

    float on = 0.0;
    float2 ic = float2(0.0);
    float2 im = float2(0.0);
    float it = 0.0;
    float within = 0.0;
    if (inlayOn > 0.0) {
        ic = p - origin - inlay.xy;
        float ir = min(inlay.z, inlay.w);
        float2 js = fromSpine(ic, inlay.zw, ir);
        float far = length(js);
        on = clamp(ir - far + 0.5, 0.0, 1.0) * inlayOn;
        if (on > 0.0) {
            im = js / max(far, 0.001);
            within = max(ir - far, 0.0);
            it = clamp(1.0 - within / inlayEdge.x, 0.0, 1.0);
            lean += im * it * it * inlayEdge.y * inlayOn;
        }
    }

    half3 color = split(p - lean, lean * dispersion);
    half bright = dot(color, Luma);
    // Strong colours are held back less than white is: a yellow darkened as far turns to olive. For the same reason the
    // inlay lays less of its own colour over them.
    half vivid = max(max(color.r, color.g), color.b) - min(min(color.r, color.g), color.b);
    half through = half(tone.x) + half(tone.y) * bright + half(tone.z) * bright * bright * (1.0 - 0.65 * vivid);
    color = clamp(through + (color - bright) * half(chroma), 0.0, 1.0);
    // What yellow is left dark turns toward amber, as it does in shade, and not toward green.
    color.g -= max(min(color.r, color.g) - color.b, 0.0) * half(0.4 * max(-tone.z, 0.0));

    if (depth.x > 0.0 && inside < 2.0 * depth.y) {
        float covered = r - length(fromSpine(c - float2(0.0, depth.y), h, r));
        color *= half(1.0 - depth.x * (1.0 - smoothstep(-depth.y, depth.y, covered)));
    }
    half3 glow = mix(half3(1.0), half3(ambient), 0.55);
    if (gather > 0.0) color += (1.0 - color) * glow * gathered(gather, c.y, h.y);
    if (t > 0.0) {
        // The rim is no line but a glow that dies away inwards, and the shade that draws it on white is half as wide.
        float shade = exp(-4.0 * inside * inside / (rim * rim));
        color *= half(1.0 - shade * (contour.x + contour.y * max(n.y, 0.0)));
        color = lit(color, n, t, inside, glow);
    }
    if (on > 0.0) {
        half3 film = mix(color, half3(inlayTint.rgb), half(inlayTint.a) * (1.0 - 0.45 * vivid));
        film += (1.0 - film) * glow * gathered(inlayGather, ic.y, inlay.w);
        film *= half(1.0 - exp(-4.0 * within * within / (rim * rim)) * (contour.x + contour.y * max(im.y, 0.0)));
        color = mix(color, lit(film, im, it, within, glow), half(on));
    }
    return half4(color * half(cover), half(cover + under));
}
"""
