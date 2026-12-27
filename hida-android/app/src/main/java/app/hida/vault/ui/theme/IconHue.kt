package app.hida.vault.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.blend.Blend
import com.materialkolor.hct.Hct

/**
 * The colour of a row's round badge, as in Essentials and in Android's own Settings: each kind of thing has its own, so
 * a page can be read by colour before it is read by name. They are hues, not finished colours: each is turned a little
 * towards the theme's accent, so a page still belongs to the wallpaper.
 */
enum class IconHue(internal val hue: Double, internal val chroma: Double = 34.0) {
    Blue(258.0), Violet(300.0), Pink(350.0), Red(24.0), Orange(58.0), Yellow(82.0, chroma = 42.0), Green(142.0), Teal(196.0),
    Grey(262.0, chroma = 6.0),
}

/** A badge's fill and the symbol on it: pastel and deep, the same in light and dark. */
@Immutable
class BadgeColors(val container: Color, val ink: Color)

@Composable
fun IconHue.colors(): BadgeColors {
    val accent = MaterialTheme.colorScheme.primary
    return remember(this, accent) { badgeColors(accent.toArgb()) }
}

internal fun IconHue.badgeColors(accent: Int): BadgeColors {
    // Harmonised the way Material does it: up to 15 degrees of the way to the accent.
    val turned = Hct.fromInt(Blend.harmonize(Hct.from(hue, 48.0, 50.0).toInt(), accent)).hue
    return BadgeColors(
        container = Color(Hct.from(turned, chroma, BadgeTone).toInt()),
        ink = Color(Hct.from(turned, chroma * 1.7, InkTone).toInt()),
    )
}

/** Lightness of the fill and of the symbol: 50 apart, which Material counts on for text. */
private const val BadgeTone = 88.0
private const val InkTone = 34.0
