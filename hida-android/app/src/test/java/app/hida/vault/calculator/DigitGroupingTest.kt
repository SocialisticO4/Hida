package app.hida.vault.calculator

import org.junit.Assert.assertEquals
import org.junit.Test

class DigitGroupingTest {
    @Test
    fun whole_parts_are_grouped_in_threes() {
        assertEquals("2,024+1", groupDigits("2024+1"))
        assertEquals("34,146", groupDigits("34146"))
        assertEquals("482,915", groupDigits("482915"))
        assertEquals("1,234,567×(12,345−999)", groupDigits("1234567×(12345−999)"))
        assertEquals("−1,000", groupDigits("−1000"))
    }

    @Test
    fun short_numbers_fractions_and_exponents_are_left_alone() {
        assertEquals("999", groupDigits("999"))
        assertEquals("0.123456", groupDigits("0.123456"))
        assertEquals("12,345.678901", groupDigits("12345.678901"))
        assertEquals("1.2345E12345", groupDigits("1.2345E12345"))
        assertEquals("1.5E−1234", groupDigits("1.5E−1234"))
        assertEquals("cos(π)", groupDigits("cos(π)"))
    }

    @Test
    fun a_scrolled_or_cut_result_is_left_alone() {
        assertEquals("…123456", groupDigits("…123456"))
        assertEquals("123456…", groupDigits("123456…"))
    }
}
