package app.hida.vault.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeMonochrome
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading the phone's wallpaper colour and colour style back from the palettes it publishes. */
class PhoneColorsTest {
    private val phone = DynamicScheme.Platform.PHONE

    private fun scheme(style: ColorStyle, source: Hct, dark: Boolean, spec: ColorSpec.SpecVersion): DynamicScheme = when (style) {
        ColorStyle.TONAL_SPOT -> SchemeTonalSpot(source, dark, 0.0, spec, phone)
        ColorStyle.VIBRANT -> SchemeVibrant(source, dark, 0.0, spec, phone)
        ColorStyle.EXPRESSIVE -> SchemeExpressive(source, dark, 0.0, spec, phone)
        ColorStyle.NEUTRAL -> SchemeNeutral(source, dark, 0.0, spec, phone)
        ColorStyle.MONOCHROME -> SchemeMonochrome(source, dark, 0.0, spec, phone)
    }

    /** A phone's palettes at shade 500 (tone 50) for a wallpaper of [hue]. */
    private fun read(s: DynamicScheme) =
        phoneColorsOf(s.primaryPalette.tone(50), s.secondaryPalette.tone(50), s.tertiaryPalette.tone(50))

    @Test
    fun every_style_is_recognised_at_every_hue_in_both_colour_specs() {
        val wrong = mutableListOf<String>()
        for (style in ColorStyle.entries) for (spec in listOf(ColorSpec.SpecVersion.SPEC_2021, ColorSpec.SpecVersion.SPEC_2025))
            for (dark in listOf(true, false)) for (hue in 0 until 360 step 6) {
                val got = read(scheme(style, Hct.from(hue.toDouble(), 48.0, 50.0), dark, spec))
                if (got.style != style) wrong += "$style $spec dark=$dark hue $hue read as ${got.style}"
                if (style != ColorStyle.MONOCHROME) {
                    val off = abs((Hct.fromInt(got.seed).hue - hue + 540.0) % 360.0 - 180.0)
                    if (off > 6.0) wrong += "$style $spec dark=$dark hue $hue: the seed is $off degrees off"
                }
            }
        assertTrue(wrong.joinToString("\n", prefix = "${wrong.size} wrong:\n"), wrong.isEmpty())
    }

    private fun assertNear(name: String, measured: Int, actual: Color, tolerance: Int) {
        val argb = actual.toArgb()
        for (shift in intArrayOf(16, 8, 0)) {
            val apart = abs(((measured shr shift) and 0xFF) - ((argb shr shift) and 0xFF))
            assertTrue("$name: Google #%06X, Hida #%06X".format(measured, argb and 0xFFFFFF), apart <= tolerance)
        }
    }

    private fun assertLooksLike(phone: String, colors: PhoneColors, page: Int, digit: Int, op: Int, ac: Int, equals: Int) {
        val s = seedColorScheme(colors.seed, dark = true, colors.style)
        assertNear("$phone page", page, s.surface, 8)
        assertNear("$phone digit", digit, s.surfaceContainerHighest, 8)
        assertNear("$phone operator", op, s.secondaryContainer, 8)
        assertNear("$phone AC", ac, s.primaryContainer, 8)
        assertNear("$phone equals", equals, s.tertiary, 8)
    }

    /**
     * Google Calculator as measured on phones in dark mode, against the scheme Hida builds there.
     * The phones' accents were not written down, so the hues are the ones that fit the pictures.
     */
    @Test
    fun the_calculator_matches_googles_on_measured_phones() {
        fun phoneWith(style: ColorStyle, hue: Double) =
            read(scheme(style, Hct.from(hue, 48.0, 50.0), dark = true, ColorSpec.SpecVersion.SPEC_2025))
        assertLooksLike(
            "large Galaxy phone", phoneWith(ColorStyle.TONAL_SPOT, 252.0),
            page = 0x0C0E12, digit = 0x21262D, op = 0x2F3D4B, ac = 0x395571, equals = 0xE1DCFF,
        )
        assertLooksLike(
            "Pixel", phoneWith(ColorStyle.VIBRANT, 239.0),
            page = 0x000F1E, digit = 0x002842, op = 0x00639C, ac = 0x00B6FF, equals = 0xA49CFF,
        )
    }
}
