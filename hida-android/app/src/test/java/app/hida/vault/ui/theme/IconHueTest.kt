package app.hida.vault.ui.theme

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class IconHueTest {
    /** The chips on the vault card set words in these colours, so they have to pass as text, whatever the wallpaper. */
    @Test fun everyBadgeReadsAsText() {
        for (accent in listOf(0xFFAFC6FF, 0xFF465D91, 0xFFFFB4AB, 0xFF9CD67D, 0xFFE9C400, 0xFFD0BCFF, 0xFF808080)) for (hue in IconHue.entries) {
            val colors = hue.badgeColors(accent.toInt())
            val light = colors.container.luminance()
            val dark = colors.ink.luminance()
            val ratio = (light + 0.05f) / (dark + 0.05f)
            assertTrue("$hue on ${accent.toString(16)}: $ratio", ratio >= 4.5f)
        }
    }
}
