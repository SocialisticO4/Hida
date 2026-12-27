package app.hida.vault.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The size Hida's keyboard takes from the phone's own. */
class PhoneKeyboardTest {
    /** A large Galaxy phone, upright and on its side, with the heights measured on one. */
    private val upright = AppWindow(1440, 3120, 600, 0)
    private val onItsSide = AppWindow(3120, 1440, 600, 0)

    @Test
    fun it_is_as_tall_as_the_phones_own_in_each_direction() {
        val keyboard = PhoneKeyboard()
        keyboard.learn(upright, 1521)
        keyboard.learn(onItsSide, 782)
        assertEquals(405.6f, keyboard.height(upright).value, 0.05f)
        assertEquals(208.5f, keyboard.height(onItsSide).value, 0.05f)
    }

    @Test
    fun what_it_learned_is_still_known_after_a_restart() {
        var stored: String? = null
        PhoneKeyboard { stored = it }.apply {
            learn(upright, 1400)
            learn(onItsSide, 782)
            learn(upright, 1521)
        }
        val again = PhoneKeyboard(stored)
        assertEquals(405.6f, again.height(upright).value, 0.05f)
        assertEquals(208.5f, again.height(onItsSide).value, 0.05f)
    }

    @Test
    fun a_floating_keyboard_or_a_strip_is_not_taken_for_one() {
        var stored: String? = null
        val keyboard = PhoneKeyboard { stored = it }
        for (height in listOf(0, 1, 180, 440, 2500, 3120)) keyboard.learn(upright, height)
        assertNull(stored)
    }

    @Test
    fun a_stored_value_that_makes_no_sense_changes_nothing() {
        val fresh = PhoneKeyboard().height(upright)
        for (stored in listOf("", ";", "=", "1440x3120@600", "1440x3120@600=", "1440x3120@600=tall", "a=b;c")) {
            assertEquals(fresh, PhoneKeyboard(stored).height(upright))
        }
    }

    @Test
    fun it_remembers_only_a_few_window_sizes() {
        var stored = ""
        val keyboard = PhoneKeyboard { stored = it }
        for (i in 0 until 40) keyboard.learn(AppWindow(1000 + i, 2000, 400, 0), 800)
        assertEquals(8, stored.split(';').size)
        assertEquals(320.dp, keyboard.height(AppWindow(1039, 2000, 400, 0)))
    }

    @Test
    fun what_is_being_typed_keeps_its_room() {
        val low = AppWindow(1080, 1200, 480, 0)
        val keyboard = PhoneKeyboard()
        keyboard.learn(low, 880)
        assertEquals(240f, keyboard.height(low).value, 0.01f)
    }

    @Test
    fun before_the_phone_has_answered_it_fits_the_screen() {
        for ((width, height) in listOf(320 to 480, 360 to 640, 384 to 832, 411 to 915, 600 to 960, 800 to 1280)) {
            val tall = suggestedKeyboardHeight(width.dp, height.dp, 48.dp)
            assertTrue("$width x $height: $tall", tall in 260.dp..368.dp)
            val low = suggestedKeyboardHeight(height.dp, width.dp, 0.dp)
            assertTrue("$height x $width: $low", low in 150.dp..320.dp && low <= width.dp * 0.5f)
        }
    }
}
