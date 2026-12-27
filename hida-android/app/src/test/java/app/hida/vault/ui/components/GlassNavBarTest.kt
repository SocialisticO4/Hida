package app.hida.vault.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class GlassNavBarTest {
    private val tabs = 4
    private val track = 400f

    @Test fun aFingerPicksTheTabWhoseSlotItIsIn() {
        assertEquals(0, tabAt(10f, track, tabs, rtl = false))
        assertEquals(1, tabAt(150f, track, tabs, rtl = false))
        assertEquals(2, tabAt(200f, track, tabs, rtl = false))
        assertEquals(3, tabAt(399f, track, tabs, rtl = false))
    }

    @Test fun rightToLeftTheFirstTabIsOnTheRight() {
        assertEquals(3, tabAt(10f, track, tabs, rtl = true))
        assertEquals(2, tabAt(150f, track, tabs, rtl = true))
        assertEquals(0, tabAt(399f, track, tabs, rtl = true))
    }

    @Test fun aFingerPastEitherEndCountsAsOverTheEndTab() {
        assertEquals(0, tabAt(-40f, track, tabs, rtl = false))
        assertEquals(3, tabAt(520f, track, tabs, rtl = false))
        assertEquals(3, tabAt(-40f, track, tabs, rtl = true))
        assertEquals(0, tabAt(520f, track, tabs, rtl = true))
    }

    @Test fun aBarNotYetMeasuredPointsAtTheFirstSlot() {
        assertEquals(0, tabAt(50f, 0f, tabs, rtl = false))
        assertEquals(0f, lensPositionForFinger(50f, 0f, tabs), 0f)
    }

    @Test fun theLensCentresUnderTheFingerAndStaysInsideTheBar() {
        assertEquals(0f, lensPositionForFinger(50f, track, tabs), 0.0001f)
        assertEquals(1.5f, lensPositionForFinger(200f, track, tabs), 0.0001f)
        assertEquals(0f, lensPositionForFinger(10f, track, tabs), 0.0001f)
        assertEquals(3f, lensPositionForFinger(395f, track, tabs), 0.0001f)
        assertEquals(3f, lensPositionForFinger(900f, track, tabs), 0.0001f)
    }

    @Test fun letGoTheLensSettlesOnTheNearestTab() {
        assertEquals(1, tabUnderLens(1.3f, tabs, rtl = false))
        assertEquals(2, tabUnderLens(1.6f, tabs, rtl = false))
        assertEquals(0, tabUnderLens(0f, tabs, rtl = false))
        assertEquals(3, tabUnderLens(3f, tabs, rtl = false))
        // Halfway between two tabs the lens's centre is on the line between their slots, and goes to the next one.
        assertEquals(2, tabUnderLens(1.5f, tabs, rtl = false))
    }

    @Test fun letGoRightToLeftTheNearestTabIsCountedFromTheRight() {
        assertEquals(2, tabUnderLens(1.3f, tabs, rtl = true))
        assertEquals(0, tabUnderLens(3f, tabs, rtl = true))
        assertEquals(3, tabUnderLens(0.2f, tabs, rtl = true))
    }

    @Test fun aSpringOvershootPastAnEndStillSettlesOnTheEndTab() {
        assertEquals(0, tabUnderLens(-0.4f, tabs, rtl = false))
        assertEquals(3, tabUnderLens(3.4f, tabs, rtl = false))
    }

    @Test fun theLensRestsOverItsTabInEitherDirection() {
        assertEquals(0f, lensPositionOf(0, tabs, rtl = false), 0f)
        assertEquals(2f, lensPositionOf(2, tabs, rtl = false), 0f)
        assertEquals(3f, lensPositionOf(0, tabs, rtl = true), 0f)
        assertEquals(1f, lensPositionOf(2, tabs, rtl = true), 0f)
        assertEquals(350f, lensMiddle(lensPositionOf(3, tabs, rtl = false), track, tabs), 0.0001f)
        assertEquals(350f, lensMiddle(lensPositionOf(0, tabs, rtl = true), track, tabs), 0.0001f)
        assertEquals(200f, lensMiddle(1.5f, track, tabs), 0.0001f)
    }

    @Test fun everyTabTheLensRestsOnIsTheTabItSettlesOn() {
        for (rtl in listOf(false, true)) for (tab in 0 until tabs) {
            assertEquals(tab, tabUnderLens(lensPositionOf(tab, tabs, rtl), tabs, rtl))
            assertEquals(tab, tabAt(lensMiddle(lensPositionOf(tab, tabs, rtl), track, tabs), track, tabs, rtl))
        }
    }

    @Test fun theFingersTabIsTheTabUnderTheLensItCarries() {
        for (rtl in listOf(false, true)) for (x in listOf(-30f, 5f, 60f, 99f, 101f, 230f, 340f, 399f, 450f)) {
            assertEquals(tabAt(x, track, tabs, rtl), tabUnderLens(lensPositionForFinger(x, track, tabs), tabs, rtl))
        }
    }

    @Test fun aSlideThatStoppedLandsWhereItStopped() {
        assertEquals(1, tabAfterSlide(1.3f, 0f, tabs, rtl = false))
        assertEquals(2, tabAfterSlide(1.6f, 0f, tabs, rtl = false))
        assertEquals(2, tabAfterSlide(1.3f, 0f, tabs, rtl = true))
    }

    @Test fun aFlickCarriesTheLensToTheNextTabAndNoFurther() {
        assertEquals(2, tabAfterSlide(1.3f, 6f, tabs, rtl = false))
        assertEquals(0, tabAfterSlide(1.3f, -20f, tabs, rtl = false))
        assertEquals(1, tabAfterSlide(0.2f, 90f, tabs, rtl = false))
        assertEquals(2, tabAfterSlide(2.8f, -90f, tabs, rtl = false))
    }

    @Test fun aFlickNeverLeavesTheBar() {
        assertEquals(3, tabAfterSlide(3f, 60f, tabs, rtl = false))
        assertEquals(3, tabAfterSlide(0.4f, -60f, tabs, rtl = true))
    }

    @Test fun anEndGivesWayLessTheFurtherItIsPulled() {
        assertEquals(0f, lensOvershoot(200f, track, tabs), 0f)
        assertEquals(0f, lensOvershoot(350f, track, tabs), 0.0001f)
        val near = lensOvershoot(400f, track, tabs)
        val far = lensOvershoot(500f, track, tabs)
        assertTrue(near > 0f && far > near && far < 2 * near + near && far < 1f)
        assertEquals(-near, lensOvershoot(0f, track, tabs), 0.0001f)
        assertEquals(0f, lensOvershoot(200f, 0f, tabs), 0f)
    }

    @Test fun theBarFloatsClearOfNavigationButtonsAndLowOverAGestureHandle() {
        assertEquals(56.dp, glassBarBottomGap(48.dp, buttons = true))
        assertEquals(21.dp, glassBarBottomGap(24.dp, buttons = false))
        assertEquals(21.dp, glassBarBottomGap(0.dp, buttons = false))
    }

    @Test fun theBarGrowsOnlyWhenLargeTextNeedsIt() {
        assertEquals(62.dp, glassBarHeight(showLabels = true, labelLineHeight = 13.dp))
        assertEquals(62.dp, glassBarHeight(showLabels = true, labelLineHeight = 14.04.dp))
        assertEquals(73.dp, glassBarHeight(showLabels = true, labelLineHeight = 26.dp))
        assertEquals(56.dp, glassBarHeight(showLabels = false, labelLineHeight = 26.dp))
    }

    @Test fun darkGlassLaysNoPaleFilmOverThePage() {
        val dark = barTone(true)
        assertTrue(dark.of(Color.Black, 1f).red <= 0.03f)
        for (grey in listOf(0.1f, 0.2f, 0.5f, 0.8f, 1f)) assertTrue(dark.of(Color(grey, grey, grey), 1f).red < grey)
    }

    @Test fun namesStayReadableOverTheHardestPages() {
        fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
        assertTrue(contrast(Color(0xFFE6E0E9), barTone(true).of(Color.White, 1f)) >= 4f)
        assertTrue(contrast(Color(0xFF1D1B20), barTone(false).of(Color.Black, 1f)) >= 4.5f)
        assertTrue(contrast(Color(0xFF1D1B20), barTone(false).of(Color.White, 1f)) >= 4.5f)
    }

    @Test fun theOpenDestinationStaysReadableInItsLens() {
        fun contrast(a: Color, b: Color) = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
        fun seen(page: Color, dark: Boolean, tint: Color) =
            tint.copy(alpha = lensAtRest(dark, tint).film).compositeOver(barTone(dark).of(page, 1f))
        for (page in listOf(Color.Black, Color.Gray, Color.White)) {
            for ((dark, surface, text) in listOf(
                Triple(true, Color(0xFF121318), Color(0xFFE3E1E9)), Triple(false, Color(0xFFFAF8FF), Color(0xFF1A1B21)),
            )) assertTrue(contrast(text, seen(page, dark, lerp(surface, text, if (dark) 0.5f else 0.38f))) >= 4f)
        }
    }

    @Test fun theGlassHoldsBothExtremesBack() {
        val light = GlassTone(0.48f, 0.56f)
        assertEquals(0.48f, light.of(Color.Black, 1f).red, 0.01f)
        assertEquals(1f, light.of(Color.White, 1f).red, 0.01f)
        assertEquals(Color.White.green, GlassTone.Clear.of(Color.White, 1f).green, 0.01f)
    }

    @Test fun aSmallerPictureIsBlurredAsWideAsTheWholeOne() {
        fun sigma(radius: Float) = radius * 0.57735f + 0.5f // Android's own, in its blur effect.
        for (density in listOf(1f, 2f, 2.625f, 4f)) for (dp in listOf(2.2f, 9f)) {
            val whole = dp * density
            val step = blurStep(whole)
            val small = sigma(smallRadius(whole, step))
            // Enlarging adds a quarter of a small pixel's square to the spread.
            val seen = step * sqrt(small * small + if (step > 1) 0.25f else 0f)
            assertEquals("$dp dp at $density", sigma(whole), seen, 0.05f)
        }
        assertEquals(2, blurStep(2.2f * 2.625f))
        assertEquals(4, blurStep(9f * 2.625f))
    }
}
