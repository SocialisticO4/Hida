package app.hida.vault.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import app.hida.vault.R

/**
 * Hida's own mark: the launcher icon's padlock of smoked glass on a white Material shape, white in the dark as well.
 * The first-run pages, the keypad's page and About wear it.
 *
 * [stage] says which of [MarkShapes] it has, and in between two of them it is on the way from one to the other: the
 * first-run pages move it from step to step. [finger] turns the padlock into a fingerprint in the same graphite, from
 * 0 to 1. [angle] is how far the shape, never what is on it, is turned, in degrees. With [turning] it also turns slowly by
 * itself, one turn in 48 seconds; that draws every frame for as long as the page is open.
 */
@Composable
fun VaultMark(
    size: Dp,
    modifier: Modifier = Modifier,
    stage: () -> Float = { 0f },
    finger: () -> Float = { 0f },
    angle: () -> Float = { 0f },
    turning: Boolean = false,
) {
    val turn: State<Float>? = if (!turning) null else rememberInfiniteTransition(label = "mark").animateFloat(
        0f, 360f, infiniteRepeatable(tween(48_000, easing = LinearEasing)), label = "turn",
    )
    val figure = remember { MarkFigure() }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val box = this.size
                // The light falls from above, as on the launcher icon: the white is a breath darker at its foot, and a soft
                // shadow lies under it. The shadow is round whatever the shape, so a turning shape costs no blur.
                val white = Brush.verticalGradient(listOf(Color.White, MarkFoot))
                val under = Offset(box.width / 2f, box.height * 0.545f)
                val reach = box.width * 0.6f
                val shade = Brush.radialGradient(
                    0.6f to Color.Black.copy(alpha = 0.16f), 0.74f to Color.Black.copy(alpha = 0.08f),
                    0.88f to Color.Black.copy(alpha = 0.02f), 1f to Color.Transparent,
                    center = under, radius = reach,
                )
                onDrawBehind {
                    drawCircle(shade, reach, under)
                    drawPath(figure.path(box, stage(), angle() + (turn?.value ?: 0f)), white)
                }
            },
        )
        Image(
            painterResource(R.drawable.vault_padlock),
            contentDescription = null,
            modifier = Modifier.size(size * 0.75f).graphicsLayer {
                val gone = finger().coerceIn(0f, 1f)
                alpha = 1f - gone
                scaleX = 1f - 0.2f * gone
                scaleY = scaleX
            },
        )
        Icon(
            HidaIcons.Fingerprint,
            contentDescription = null,
            tint = MarkInk,
            modifier = Modifier.size(size * 0.52f).graphicsLayer {
                val shown = finger().coerceIn(0f, 1f)
                alpha = shown
                scaleX = 0.8f + 0.2f * shown
                scaleY = scaleX
            },
        )
    }
}

/** The foot of the mark's white, and the graphite of its padlock for a symbol that stands in for it. */
private val MarkFoot = Color(0xFFECECEF)
internal val MarkInk = Color(0xFF2E3034)

/** The shape of each first-run step, in order; everywhere else the mark has the first. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val MarkShapes: List<RoundedPolygon> = listOf(
    MaterialShapes.Cookie9Sided, MaterialShapes.Cookie6Sided, MaterialShapes.Cookie7Sided, MaterialShapes.Cookie12Sided,
)

/** Draws a shape somewhere between two neighbours of [MarkShapes]. */
private class MarkFigure {
    private val morphs = MarkShapes.zipWithNext { from, to -> Morph(from, to) }
    private val path = Path()

    fun path(size: Size, stage: Float, turn: Float): Path {
        val at = stage.coerceIn(0f, morphs.size.toFloat())
        val leg = at.toInt().coerceAtMost(morphs.lastIndex)
        path.rewind()
        morphs[leg].asCubics(at - leg).forEachIndexed { index, it ->
            if (index == 0) path.moveTo(it.anchor0X, it.anchor0Y)
            path.cubicTo(it.control0X, it.control0Y, it.control1X, it.control1Y, it.anchor1X, it.anchor1Y)
        }
        path.close()
        // Material's shapes fill a square of 1: turn it round its middle, then draw it out to the size asked for.
        path.transform(Matrix().apply {
            scale(size.width, size.height)
            translate(0.5f, 0.5f)
            rotateZ(turn)
            translate(-0.5f, -0.5f)
        })
        return path
    }
}
