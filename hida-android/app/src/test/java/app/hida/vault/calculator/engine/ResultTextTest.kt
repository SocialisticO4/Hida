package app.hida.vault.calculator.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Strings read off Google Calculator on a real phone: the live preview is 30 digit widths
 * wide, the result after "=" 21, a history entry 18.
 */
class ResultTextTest {
    private val big = "999999999×999999999×999999"

    @Test
    fun previewLine() {
        assertEquals("6.2831853071795864769252867665", preview("2π"))
        assertEquals("999998998000002000999999", preview(big))
        assertEquals("9.3326215443944152681699238E157", preview("100!"))
    }

    @Test
    fun finalLine() {
        assertEquals("0.3333333333333333333", final("1÷3"))
        assertEquals("9.99998998000002000E23", final(big))
    }

    @Test
    fun historyShortForm() {
        assertEquals("9.99998998000002E23", ResultText(value(big), 21).short)
        assertEquals("9.99998998000002E23", ResultText(value(big), 30).short)
        assertEquals("0.5", ResultText(value("1÷2"), 21).short)
        assertEquals("120", ResultText(value("5!"), 21).short)
    }

    @Test
    fun exponentStart() {
        val r = ResultText(value("100!"), 30)
        val s = r.at(r.initialOffset)
        assertEquals(27, s.exponentStart)
        assertEquals('E', s.text[s.exponentStart])
        val third = ResultText(value("1÷3"), 21)
        assertEquals(-1, third.at(third.initialOffset).exponentStart)
    }

    @Test
    fun negativeNumbersUseTheMinusSign() {
        assertEquals("−5", final("2−7"))
        assertEquals("−0.3333333333333333333", shown(value("−1÷3"), 22))
        // ExactCalculator keeps the point when no digit follows it (unverified on the phone).
        assertEquals("1.E−10", final("⏨−10"))
        assertEquals("−2.5", final("−5÷2"))
    }

    @Test
    fun smallAndExactNumbers() {
        assertEquals("0", final("2−2"))
        assertEquals("0.001", final("⏨−3"))
        assertEquals("1024", final("2^10"))
        assertEquals("1000000", final("⏨6"))
        assertEquals("0.000001", final("⏨−6"))
    }

    @Test
    fun scrollingANeverEndingResult() {
        val r = ResultText(value("1÷3"), 21)
        assertEquals(19, r.initialOffset)
        assertEquals(19, r.minOffset)
        assertEquals(Int.MAX_VALUE, r.maxOffset)
        assertTrue(!r.exact)
        val scrolled = r.at(r.initialOffset + 10)
        // Scrolled right: an ellipsis on the left, the position as a dimmed exponent.
        assertEquals("…3333333333333333E−25", scrolled.text) // last digit shown: 10^−25
        assertEquals(scrolled.text.indexOf('E'), scrolled.exponentStart)
        // Copy takes the digits up to the last one shown.
        assertEquals("0." + "3".repeat(25), r.fullText())
        // Scrolling left past the start is clamped.
        assertEquals("0.3333333333333333333", r.at(-1000).text)
    }

    @Test
    fun scrollingALongExactResult() {
        val r = ResultText(value(big), 21)
        assertTrue(r.exact)
        assertEquals(-4, r.initialOffset)
        assertEquals(-4, r.minOffset)
        assertEquals(-1, r.maxOffset)
        // The ellipsis takes the place of the first digit of the window.
        assertEquals("…98998000002000999999", r.at(r.maxOffset).text)
        // Copy gives the exact value.
        r.at(r.initialOffset)
        assertEquals("999998998000002000999999", r.fullText())
    }

    @Test
    fun fullTextOfAShortResultIsWhatIsShown() {
        assertEquals("0.5", ResultText(value("1÷2"), 21).fullText())
        assertEquals("−5", ResultText(value("2−7"), 21).fullText())
    }

    @Test
    fun abbreviation() {
        assertEquals("0.33333…", ResultText(value("1÷3"), 21).abbreviated)
        assertEquals("9.999…E23", ResultText(value(big), 21).abbreviated)
        assertEquals("0.5", ResultText(value("1÷2"), 21).abbreviated)
    }
}
