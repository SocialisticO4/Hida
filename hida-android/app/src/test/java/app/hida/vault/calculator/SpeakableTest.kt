package app.hida.vault.calculator

import org.junit.Assert.assertEquals
import org.junit.Test

/** What TalkBack hears for the display. */
class SpeakableTest {
    @Test
    fun symbols_are_words() = assertEquals("12 plus 3 times 4", speakable("12+3×4"))

    @Test
    fun inverse_functions_are_not_read_as_the_plain_ones() {
        assertEquals("inverse sin left parenthesis 1 right parenthesis", speakable("sin⁻¹(1)"))
        assertEquals("sin left parenthesis 1 right parenthesis", speakable("sin(1)"))
    }
}
