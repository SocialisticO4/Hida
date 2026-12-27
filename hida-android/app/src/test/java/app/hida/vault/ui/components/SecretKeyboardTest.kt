package app.hida.vault.ui.components

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Hida's own keyboard: what is on it, where its keys are, and that it types like the phone's. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SecretKeyboardTest {
    @get:Rule
    val screen = createEmptyComposeRule()

    private var typed by mutableStateOf("")
    private var usable by mutableStateOf(true)
    private var entered = 0
    private var hidden = 0

    /** Shows the keyboard as tall as the phone's own would be, [phone] pixels, or as a phone that has not told. */
    private fun board(phone: Int? = null, secret: Boolean = false, test: () -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(name)
        val screenSize = app.resources.displayMetrics
        val window = AppWindow(screenSize.widthPixels, screenSize.heightPixels, screenSize.densityDpi, 0)
        val keyboard = PhoneKeyboard().apply { if (phone != null) learn(window, phone) }
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(name)).use { activity ->
            activity.onActivity {
                it.setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalPhoneKeyboard provides keyboard, LocalAppWindow provides window) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                                SecretKeyboard(
                                    { c -> typed += c }, { typed = typed.dropLast(1) }, { entered++ }, "Save",
                                    enterEnabled = typed.isNotEmpty(), enabled = usable, secret = secret, onHide = { hidden++ },
                                )
                            }
                        }
                    }
                }
            }
            screen.waitForIdle()
            test()
        }
    }

    private fun key(name: String): SemanticsNodeInteraction = screen.onNodeWithContentDescription(name)
    private fun tap(vararg names: String) = names.forEach { key(it).performTouchInput { click() } }

    /** The middle of a key, for touches that take in more than one. */
    private fun middle(name: String): Offset = key(name).fetchSemanticsNode().boundsInRoot.center
    private fun touch(block: TouchInjectionScope.() -> Unit) {
        screen.onNode(isRoot()).performTouchInput(block)
        screen.waitForIdle()
    }

    // ── What is on it ──

    @Test
    fun every_sign_of_a_plain_keyboard_can_be_typed_at_every_height() {
        val plain = (' '..'~').toSet()
        for (height in 150..480 step 5) for (bar in listOf(0, 24, 48)) {
            val plan = KeyboardPlan(height.dp, bar.dp)
            val keys = HashSet<Char>()
            val seen = HashSet<Int>()
            val open = ArrayDeque(listOf(0))
            while (open.isNotEmpty()) {
                val page = open.removeFirst()
                if (!seen.add(page)) continue
                for (key in keyboardRows(page, plan.handy, plan.digits).flatten()) when (val action = key.action) {
                    is KeyAction.Type -> {
                        // Without holding: a held key is a short cut, never the only way.
                        keys += action.char
                        if (page == 0) keys += action.char.uppercaseChar()
                    }
                    is KeyAction.Page -> open += action.to
                    else -> Unit
                }
            }
            assertEquals("missing at $height with a bar of $bar", emptySet<Char>(), plain - keys)
        }
    }

    @Test
    fun no_sign_is_on_a_page_twice_and_no_two_keys_meet() {
        for ((handy, digits) in listOf(true to true, false to true, false to false)) for (page in 0..2) {
            val rows = keyboardRows(page, handy, digits)
            val chars = rows.flatten().mapNotNull { (it.action as? KeyAction.Type)?.char }
            assertEquals("page $page, $handy, $digits", chars.toSet().size, chars.size)
            for (row in rows) {
                for ((a, b) in row.zipWithNext()) assertTrue(a.at + a.wide <= b.at + 0.001f)
                assertTrue(row.first().at >= 0f && row.last().run { at + wide } <= 10.001f)
            }
        }
    }

    // ── Its size and its keys' places ──

    /** Measured on a large Galaxy phone: 405.6 dp with a toolbar above the keys and a strip below them. */
    @Test
    fun its_rows_are_where_the_phones_own_has_them() {
        val plan = KeyboardPlan(405.6.dp, 0.dp)
        assertTrue(plan.handy && plan.digits)
        fun near(expected: Double, real: Dp) = assertEquals(expected, real.value.toDouble(), 2.0)
        near(48.0, plan.foot)
        near(44.0, plan.rows[0])
        near(54.1, plan.rows[1])
        for (row in plan.rows.drop(2)) near(62.7, row)
    }

    @Test
    fun its_parts_fill_exactly_the_height_it_was_given() {
        for (height in 150..480 step 5) for (bar in listOf(0, 24, 48)) {
            val plan = KeyboardPlan((height + bar).dp, bar.dp)
            val sum = plan.rows.fold(plan.top + plan.foot + 4.dp) { all, row -> all + row }
            assertEquals(height + bar.toFloat(), sum.value, 0.01f)
            // Even in the lowest window Hida runs in, a key is not lower than a fingertip can meet.
            assertTrue("$height with a bar of $bar: ${plan.row}", plan.row >= 34.dp)
        }
    }

    @Test
    fun it_is_as_tall_as_the_phones_own_and_reaches_both_edges() = board(phone = 811) {
        val top = key("-").getUnclippedBoundsInRoot().top
        assertTrue("$top", top - (832.dp - 405.5.dp) in 0.dp..8.dp)
        val q = key("q").getUnclippedBoundsInRoot()
        val p = key("p").getUnclippedBoundsInRoot()
        assertEquals(8.2f, q.left.value, 1.5f)
        assertEquals(8.2f, (384.dp - p.right).value, 1.5f)
        assertEquals(31.5f, q.width.value, 1f)
        assertEquals(48.8f, q.height.value, 5f)
        key("Hide the keyboard").assertIsDisplayed()
    }

    @Test
    fun a_touch_between_two_keys_counts_for_the_nearer_one() = board(phone = 811) {
        val f = key("f").fetchSemanticsNode().boundsInRoot
        val g = key("g").fetchSemanticsNode().boundsInRoot
        touch { click(Offset(f.right + (g.left - f.right) * 0.3f, f.center.y)) }
        touch { click(Offset(f.right + (g.left - f.right) * 0.7f, f.center.y)) }
        // Beside "a" there is no key, and under it there are pixels that belong to no row.
        touch { click(Offset(2f, f.center.y)) }
        touch { click(Offset(f.center.x, f.bottom + 1f)) }
        assertEquals("fgaf", typed)
    }

    // ── Typing ──

    @Test
    fun it_types_capitals_signs_and_spaces() = board(phone = 811) {
        tap("Shift, off", "H", "i", "Space", "Numbers and signs", "~", "{", "Letters", "x", ".", "7")
        assertEquals("Hi ~{x.7", typed)
        tap("Delete")
        assertEquals("Hi ~{x.", typed)
        tap("Save")
        assertEquals(1, entered)
    }

    @Test
    fun two_quick_taps_on_shift_lock_the_capitals() = board {
        tap("Shift, off")
        tap("Shift, on")
        tap("A", "B")
        tap("Capitals, locked")
        tap("c")
        assertEquals("ABc", typed)
    }

    @Test
    fun shift_held_down_makes_capitals_until_it_is_let_go() = board {
        val shift = middle("Shift, off")
        val (a, b) = middle("a") to middle("b")
        touch {
            down(1, shift)
            for (letter in listOf(a, b)) {
                down(2, letter)
                advanceEventTime(60)
                up(2)
            }
            up(1)
        }
        tap("c")
        assertEquals("ABc", typed)
    }

    @Test
    fun a_held_letter_types_the_sign_in_its_corner() = board(phone = 811) {
        key("a").performTouchInput { longClick(durationMillis = 500) }
        key("p").performTouchInput { longClick(durationMillis = 500) }
        assertEquals("!]", typed)
    }

    @Test
    fun delete_goes_on_while_it_is_held() = board {
        typed = "a long passphrase that is wrong"
        screen.waitForIdle()
        tap("Delete")
        assertEquals("a long passphrase that is wron", typed)
        key("Delete").performTouchInput { longClick(durationMillis = 3_000) }
        assertEquals("", typed)
    }

    @Test
    fun fast_fingers_that_overlap_type_every_letter_in_order() = board {
        val spots = "word".map { middle(it.toString()) }
        touch {
            down(1, spots[0])
            down(2, spots[1])
            up(1)
            down(3, spots[2])
            up(2)
            down(4, spots[3])
            up(4)
            up(3)
        }
        assertEquals("word", typed)
    }

    @Test
    fun a_finger_that_slides_types_the_key_it_ends_on() = board {
        val (g, h) = middle("g") to middle("h")
        touch {
            down(g)
            moveTo(h)
            up()
        }
        assertEquals("h", typed)
        // Off the board it types nothing.
        touch {
            down(g)
            moveTo(Offset(g.x, 5f))
            up()
        }
        assertEquals("h", typed)
    }

    @Test
    fun a_finger_can_still_slide_off_the_confirm_key() = board {
        tap("a")
        val save = middle("Save")
        touch {
            down(save)
            moveTo(Offset(save.x, save.y - 400f))
            up()
        }
        assertEquals(0, entered)
    }

    // ── What it refuses ──

    @Test
    fun the_confirm_key_waits_for_something_to_confirm() = board {
        key("Save").assertIsNotEnabled()
        tap("Save")
        assertEquals(0, entered)
    }

    @Test
    fun it_types_nothing_while_a_secret_is_being_checked() = board {
        tap("a")
        usable = false
        screen.waitForIdle()
        tap("b", "Delete", "Save")
        assertEquals("a", typed)
        assertEquals(0, entered)
    }

    // ── For TalkBack ──

    @Test
    fun without_a_finger_on_the_glass_it_types_too() = board {
        for (name in listOf("Shift, off", "K", "e", "y", "Space", "Delete", "Save")) key(name).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("Key", typed)
        assertEquals(1, entered)
    }

    @Test
    fun its_button_puts_it_away() = board(phone = 811) {
        key("Hide the keyboard").performClick()
        assertEquals(1, hidden)
    }

    @Test
    @Config(qualifiers = "w832dp-h384dp-land-xhdpi")
    fun on_its_side_the_digits_are_on_the_page_of_signs() = board(phone = 417) {
        tap("Numbers and signs", "7", "=", "Letters", "k")
        assertEquals("7=k", typed)
    }

    /** Hebrew is written from right to left, and its keyboards still have their Latin letters from left to right. */
    @Test
    @Config(qualifiers = "iw-ldrtl-w384dp-h832dp-xhdpi")
    fun the_letters_go_from_left_to_right_in_every_language() = board {
        assertTrue(middle("q").x < middle("p").x)
        val (a, delete) = middle("a") to middle("Delete")
        assertTrue(a.x < delete.x)
        tap("q")
        assertEquals("q", typed)
    }
}
