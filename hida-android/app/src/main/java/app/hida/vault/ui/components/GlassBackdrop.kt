package app.hida.vault.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * What the bottom bar's glass looks at: the page marked with [behindGlass]. The bar must lie beside that page, never
 * inside it, or it would look at itself. The page is recorded once ([page]) and drawn twice: in its place, and again
 * under the glass. Android 13 and later bend and frost it with a shader (liquid glass); Android 12, which has no
 * shaders, only blurs it; where [GlassPolicy] allows no blur nothing is recorded at all.
 */
@Stable
class GlassBackdrop {
    internal val page = GlassPage()
}

@Composable
fun rememberGlassBackdrop(): GlassBackdrop = remember { GlassBackdrop() }

/** Marks the page that shows through the bar. Costs nothing where the bar's glass is not blurred. */
fun Modifier.behindGlass(backdrop: GlassBackdrop): Modifier =
    // A layer of its own, so a redraw of the bar beside it never records the page again.
    if (!glassBlurSupported()) this else graphicsLayer().glassPage(backdrop.page)
