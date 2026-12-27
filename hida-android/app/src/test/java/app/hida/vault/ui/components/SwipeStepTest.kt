package app.hida.vault.ui.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Test

class SwipeStepTest {
    private fun step(travel: Float, speed: Float = 0f) = swipeStep(travel, speed, far = 200f, fast = 1000f)

    @Test
    fun far_or_fast_opens_the_section_on_that_side() {
        assertEquals("far left", 1, step(-200f))
        assertEquals("far right", -1, step(200f))
        assertEquals("a flick left", 1, step(-40f, -1500f))
        assertEquals("a flick right", -1, step(40f, 1500f))
    }

    @Test
    fun a_short_slow_or_returning_finger_stays() {
        assertEquals("short and slow", 0, step(-150f, -500f))
        assertEquals("far, but flicked back", 0, step(-300f, 1500f))
        assertEquals("nowhere", 0, step(0f, 5000f))
    }

    // ───────── What is copied from rows of text ─────────

    private fun cut(text: String): AnnotatedString = buildAnnotatedString {
        append(text)
        markGoesOn()
    }

    @Test
    fun lines_are_copied_with_their_breaks_and_a_long_line_in_one_piece() {
        assertEquals("one\n\ntwo", joinRows(listOf("one", "", "two").map(::AnnotatedString)))
        assertEquals("first half, second half\nnext", joinRows(listOf(cut("first half, "), AnnotatedString("second half"), AnnotatedString("next"))))
    }

    @Test
    fun a_selection_that_starts_inside_a_long_line_still_has_no_break_in_it() {
        assertEquals("half, second", joinRows(listOf(cut("first half, ").subSequence(6, 12), AnnotatedString("second"))))
    }
}
