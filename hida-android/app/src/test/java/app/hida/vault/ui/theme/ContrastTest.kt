package app.hida.vault.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import app.hida.vault.calculator.PlayStoreColors
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The colour pairs the screens use, checked against WCAG AA: 4.5 to 1 for text, 3 to 1 for large
 * text, symbols and the edges of controls. In light, dark and pure black, for the fixed blue and
 * for wallpaper accents around the colour wheel.
 */
class ContrastTest {
    private val seeds = listOf(
        0xFF0B57D0, 0xFFB3261E, 0xFFE8710A, 0xFFF9AB00, 0xFF188038, 0xFF00897B, 0xFF8430CE, 0xFFD01884, 0xFF777777,
    ).map { it.toInt() }

    private fun ratio(a: Color, b: Color): Float {
        val x = a.compositeOver(b).luminance() + 0.05f
        val y = b.luminance() + 0.05f
        return maxOf(x, y) / minOf(x, y)
    }

    private class Pair3(val name: String, val fg: Color, val bg: Color, val least: Float)

    private fun pairs(s: ColorScheme, light: Boolean): List<Pair3> {
        val front = if (light) s.surfaceBright else s.surfaceDim
        val pages = mapOf(
            "page" to s.background, "row" to s.surfaceBright, "front page" to front,
            "dialog" to s.surfaceContainerHigh, "key" to s.surfaceContainerHighest,
        )
        return buildList {
            for ((where, bg) in pages) {
                add(Pair3("onSurface on $where", s.onSurface, bg, 4.5f))
                add(Pair3("onSurfaceVariant on $where", s.onSurfaceVariant, bg, 4.5f))
                add(Pair3("primary icon on $where", s.primary, bg, 3f))
            }
            for (where in listOf("page", "row", "front page", "dialog")) add(Pair3("error on $where", s.error, pages.getValue(where), 4.5f))
            add(Pair3("field label on dialog", s.primary, s.surfaceContainerHigh, 4.5f))
            add(Pair3("result on front page", s.tertiary, front, 4.5f))
            add(Pair3("result exponent on front page", s.tertiary.copy(alpha = 0.75f), front, 3f))
            add(Pair3("empty dot on front page", s.outline, front, 3f))
            add(Pair3("field edge on page", s.outline, s.background, 3f))
            add(Pair3("AC key", s.onPrimaryContainer, s.primaryContainer, 4.5f))
            add(Pair3("operator key", s.onSecondaryContainer, s.secondaryContainer, 4.5f))
            add(Pair3("chosen mode", s.onSecondary, s.secondary, 4.5f))
            add(Pair3("other modes and chips", s.onSurfaceVariant, s.surfaceContainerHigh, 4.5f))
            add(Pair3("equals key", s.onTertiary, s.tertiary, 4.5f))
            add(Pair3("filled button", s.onPrimary, s.primary, 4.5f))
            add(Pair3("erase button", s.onError, s.error, 4.5f))
            add(Pair3("toast", s.inverseOnSurface, s.inverseSurface, 4.5f))
            add(Pair3("undo", s.inversePrimary, s.inverseSurface, 4.5f))
        }
    }

    @Test
    fun every_pair_is_readable_in_light_dark_and_pure_black() {
        val bad = mutableListOf<String>()
        for (seed in seeds) {
            val dark = vaultSeedScheme(seed, dark = true).layered()
            val schemes = mapOf("light" to vaultSeedScheme(seed, dark = false).layered(), "dark" to dark, "pure black" to dark.pureBlack())
            for ((mode, scheme) in schemes) for (p in pairs(scheme, light = mode == "light")) {
                val r = ratio(p.fg, p.bg)
                if (r < p.least) bad += "%s, seed %06X: %s is %.2f, needs %.1f".format(mode, seed and 0xFFFFFF, p.name, r, p.least)
            }
        }
        assertTrue(bad.joinToString("\n", prefix = "${bad.size} pairs too faint:\n"), bad.isEmpty())
    }

    /** Whatever colour and strength is picked under Appearance, everything stays readable. */
    @Test
    fun every_colour_on_offer_is_readable() {
        val bad = mutableListOf<String>()
        for (accent in Accent.entries) for (strength in ColorStrength.entries) {
            val dark = accentScheme(accent, strength, dark = true).layered()
            val schemes = mapOf("light" to accentScheme(accent, strength, dark = false).layered(), "dark" to dark, "pure black" to dark.pureBlack())
            for ((mode, scheme) in schemes) for (p in pairs(scheme, light = mode == "light")) {
                val r = ratio(p.fg, p.bg)
                if (r < p.least) bad += "%s, %s %s: %s is %.2f, needs %.1f".format(mode, strength, accent, p.name, r, p.least)
            }
        }
        assertTrue(bad.joinToString("\n", prefix = "${bad.size} pairs too faint:\n"), bad.isEmpty())
    }

    /**
     * The calculator takes the phone's own colour style (calculator/CalculatorTheme.kt), so it is
     * checked by itself: the Play Store colours, and every style with accents around the wheel.
     */
    @Test
    fun the_calculators_own_colours_are_readable() {
        val palettes = listOf(PlayStoreColors) + ColorStyle.entries.flatMap { style -> seeds.map { PhoneColors(it, style) } }
        val schemes = palettes.flatMap { c ->
            val name = "%s %06X".format(c.style, c.seed and 0xFFFFFF)
            val dark = seedColorScheme(c.seed, dark = true, c.style)
            listOf("light $name" to seedColorScheme(c.seed, dark = false, c.style), "dark $name" to dark, "pure black $name" to dark.pureBlack())
        }
        val bad = mutableListOf<String>()
        for ((mode, s) in schemes) {
            val front = if (mode.startsWith("light")) s.surfaceBright else s.surfaceDim
            val pairs = buildList {
                for ((where, bg) in mapOf(
                    "display" to front, "page" to s.background, "history" to s.surfaceContainer,
                    "menu" to s.surfaceContainerHighest, "dialog" to s.surfaceContainerHigh,
                )) {
                    add(Pair3("onSurface on $where", s.onSurface, bg, 4.5f))
                    add(Pair3("onSurfaceVariant on $where", s.onSurfaceVariant, bg, 4.5f))
                }
                add(Pair3("digit key", s.onSurface, s.surfaceContainerHighest, 4.5f))
                add(Pair3("operator key", s.onSecondaryContainer, s.secondaryContainer, 4.5f))
                add(Pair3("AC key", s.onPrimaryContainer, s.primaryContainer, 4.5f))
                add(Pair3("chosen mode", s.onSecondary, s.secondary, 4.5f))
            add(Pair3("other modes and chips", s.onSurfaceVariant, s.surfaceContainerHigh, 4.5f))
            add(Pair3("equals key", s.onTertiary, s.tertiary, 4.5f))
                add(Pair3("result", s.tertiary, front, 4.5f))
                add(Pair3("result exponent", s.tertiary.copy(alpha = 0.75f), front, 3f))
                add(Pair3("error", s.error, front, 4.5f))
                add(Pair3("cursor", s.primary, front, 3f))
                add(Pair3("dialog button", s.primary, s.surfaceContainerHigh, 4.5f))
            }
            for (p in pairs) {
                val r = ratio(p.fg, p.bg)
                if (r < p.least) bad += "%s: %s is %.2f, needs %.1f".format(mode, p.name, r, p.least)
            }
        }
        assertTrue(bad.joinToString("\n", prefix = "${bad.size} pairs too faint:\n"), bad.isEmpty())
    }
}
