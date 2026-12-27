package app.hida.vault.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp

/**
 * Material 3 Expressive's press morph for what is not a Material button (a card, a labelled action,
 * a tile): the corners go from [rest] to [pressed] while [source] is held, and spring back, on the
 * theme's own spring. A changed [rest] (a tile that was chosen) moves there the same way.
 */
@Composable
fun rememberPressShape(source: InteractionSource, rest: Dp, pressed: Dp): Shape {
    val held by source.collectIsPressedAsState()
    val corner by animateDpAsState(if (held) pressed else rest, MaterialTheme.motionScheme.fastSpatialSpec(), label = "press shape")
    // The spring may swing a little past its end, and a corner can't be negative.
    return RoundedCornerShape(corner.coerceAtLeast(0.dp))
}
