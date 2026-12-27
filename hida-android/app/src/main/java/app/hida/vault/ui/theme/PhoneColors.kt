package app.hida.vault.ui.theme

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.materialkolor.hct.Hct
import kotlin.math.abs

/** Android's colour styles: the recipes a phone can use to turn its wallpaper into colours. */
enum class ColorStyle { TONAL_SPOT, VIBRANT, EXPRESSIVE, NEUTRAL, MONOCHROME }

/** The colour the phone took from its wallpaper, and the style it is set to. */
data class PhoneColors(val seed: Int, val style: ColorStyle)

/** This phone's wallpaper colour and colour style, read from the palettes Android publishes. */
@RequiresApi(Build.VERSION_CODES.S)
fun phoneColors(context: Context): PhoneColors = phoneColorsOf(
    accent1 = context.getColor(android.R.color.system_accent1_500),
    accent2 = context.getColor(android.R.color.system_accent2_500),
    accent3 = context.getColor(android.R.color.system_accent3_500),
)

/**
 * Android has no call that names the style, but each one gives the three accent palettes its own
 * strengths of colour (HCT chroma), in both the 2021 and the 2025 colour spec:
 *
 *                 accent1    accent2    accent3
 *   neutral       8 to 12    3 to 8     16 to 20
 *   tonal spot    26 to 36   16         24 to 28
 *   vibrant       40 to 106  23 to 56   32 to 56
 *   expressive    36 to 48   16 to 25   32 to 48, and hues far apart
 *
 * Anything that fits nowhere counts as tonal spot, the style phones come with.
 */
internal fun phoneColorsOf(accent1: Int, accent2: Int, accent3: Int): PhoneColors {
    val first = Hct.fromInt(accent1)
    val second = Hct.fromInt(accent2)
    val third = Hct.fromInt(accent3)
    val turn = abs((second.hue - first.hue + 540.0) % 360.0 - 180.0)
    val style = when {
        first.chroma < 4.0 -> ColorStyle.MONOCHROME
        first.chroma < 18.0 -> ColorStyle.NEUTRAL
        third.chroma < 30.0 -> ColorStyle.TONAL_SPOT
        second.chroma < 30.0 && (turn > 25.0 || third.chroma > 36.0) -> ColorStyle.EXPRESSIVE
        else -> ColorStyle.VIBRANT
    }
    // The 2021 spec's expressive style turns accent1 a third of the circle away from the
    // wallpaper's colour; every other style keeps its hue there.
    val turned = style == ColorStyle.EXPRESSIVE && third.chroma < 36.0
    val seed = if (turned) Hct.from((first.hue + 120.0) % 360.0, first.chroma, first.tone).toInt() else accent1
    return PhoneColors(seed, style)
}
