package app.hida.vault.calculator

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.hida.vault.ui.theme.seedColorScheme
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The calculator's colours against the ones measured on Google Calculator's Play Store
 * screenshots (December 2026, dark theme). JPEG pictures, so each channel may be a few steps off.
 */
class CalculatorPaletteTest {
    private val dark = seedColorScheme(PlayStoreColors.seed, dark = true, PlayStoreColors.style)
    private val light = seedColorScheme(PlayStoreColors.seed, dark = false, PlayStoreColors.style)

    private fun assertNear(name: String, measured: Int, actual: Color, tolerance: Int = 10) {
        val argb = actual.toArgb()
        for (shift in intArrayOf(16, 8, 0)) {
            val want = (measured shr shift) and 0xFF
            val got = (argb shr shift) and 0xFF
            assertTrue("$name: measured #%06X, scheme #%06X".format(measured, argb and 0xFFFFFF), abs(want - got) <= tolerance)
        }
    }

    @Test
    fun dark_colours_match_the_play_store_pictures() {
        assertNear("page", 0x0A082F, dark.surface)
        assertNear("history panel", 0x151342, dark.surfaceContainer)
        assertNear("digit key", 0x201C58, dark.surfaceContainerHighest)
        assertNear("operator key", 0x3C34A0, dark.secondaryContainer)
        assertNear("operator sign", 0xC8C8F8, dark.onSecondaryContainer)
        assertNear("AC key", 0x8898FC, dark.primaryContainer)
        assertNear("AC label", 0x001070, dark.onPrimaryContainer)
        assertNear("equals key", 0xFCACE4, dark.tertiary)
        assertNear("digits and formula", 0xE6E3FE, dark.onSurface)
    }

    @Test
    fun window_colours_are_the_calculator_page() {
        // res/values/colors.xml and values-night/colors.xml carry these for phones before Android 12.
        assertNear("dark window", 0x0B082F, dark.surface, tolerance = 0)
        assertNear("light window", 0xF9F5FF, light.surface, tolerance = 0)
    }
}
