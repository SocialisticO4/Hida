package app.hida.vault.ui.screens.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import com.caverock.androidsvg.SVG
import kotlin.math.max
import kotlin.math.roundToInt

/** Long side, in pixels, an SVG is drawn at: sharp on the screen and through a fair zoom. */
private const val SVG_LONG_SIDE = 3000f

/**
 * Draws an SVG with AndroidSVG (pure Java) onto a white sheet. The file is only parsed and
 * drawn: scripts are not run, and nothing it links to (other files, the network) is loaded.
 */
internal fun decodeSvg(context: Context, uri: Uri): DecodedImage? {
    runCatching { SVG.setInternalEntitiesEnabled(false) }
    val svg = context.contentResolver.openInputStream(uri)?.use { SVG.getFromInputStream(it) } ?: return null
    val box = svg.documentViewBox
    var width = svg.documentWidth
    var height = svg.documentHeight
    if (width <= 0f || height <= 0f) {
        width = box?.width()?.takeIf { it > 0f } ?: 512f
        height = box?.height()?.takeIf { it > 0f } ?: 512f
    }
    if (box == null) svg.setDocumentViewBox(0f, 0f, width, height)
    val scale = SVG_LONG_SIDE / max(width, height)
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    svg.setDocumentWidth("100%")
    svg.setDocumentHeight("100%")
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.WHITE)
    svg.renderToCanvas(Canvas(bitmap))
    return DecodedImage(BitmapDrawable(context.resources, bitmap), w, h, "image/svg+xml", animated = false)
}
