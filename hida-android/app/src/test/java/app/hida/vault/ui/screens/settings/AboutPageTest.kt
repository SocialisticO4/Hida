package app.hida.vault.ui.screens.settings

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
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

/** The About page: what it says, and the dial on it, which must not take the page's own scrolling. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h480dp-xhdpi")
class AboutPageTest {
    @get:Rule
    val screen = createEmptyComposeRule()

    private val opened = mutableListOf<String>()

    private fun show(noun: String = "PIN", test: () -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(name)
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(name)).use { activity ->
            activity.onActivity {
                it.setContent { MaterialTheme { AboutPage(noun, onBack = {}, onLicences = { opened += "Licences" }, onHelp = { opened += "Calculator help" }, onPrivacy = { opened += "Privacy" }) } }
            }
            screen.waitForIdle()
            test()
        }
    }

    private fun top() = screen.onNodeWithText("Version", substring = true).getUnclippedBoundsInRoot().top.value

    /** A finger set down on the mark, which is in the middle under the top bar, and drawn along [by]. */
    private fun drawAcrossTheMark(by: Offset) = screen.onNode(hasScrollAction()).performTouchInput {
        down(onTheMark())
        repeat(10) { moveBy(by / 10f) }
        up()
    }

    private fun TouchInjectionScope.onTheMark() = Offset(width / 2f, 60f * density)

    @Test
    fun it_warns_about_the_secret_by_its_own_name_and_leads_to_the_other_texts() = show("passphrase") {
        screen.onNodeWithText("Keep your passphrase safe").assertExists()
        val texts = listOf("Calculator help", "Privacy", "Licences")
        for (text in texts) screen.onNodeWithText(text).performScrollTo().performClick()
        assertEquals(texts, opened)
    }

    @Test
    fun up_from_the_mark_scrolls_the_page_and_sideways_does_not() = show {
        val rest = top()
        drawAcrossTheMark(Offset(200f, 0f))
        screen.waitForIdle()
        assertEquals("the dial turns in its place", rest, top(), 0.5f)
        drawAcrossTheMark(Offset(0f, -200f))
        screen.waitForIdle()
        assertTrue("the page did not scroll", top() < rest - 40f)
    }

    @Test
    fun only_what_goes_round_turns_the_dial() {
        val above = Offset(0f, -100f)
        val below = Offset(0f, 100f)
        fun after(start: Offset, move: Offset) = turnOf(start + move, move, nearest = 30f)
        // Over the top to the right is clockwise, under the foot it is the other way.
        assertEquals(5.73f, after(above, Offset(10f, 0f)), 0.01f)
        assertEquals(-5.73f, after(below, Offset(10f, 0f)), 0.01f)
        assertEquals(0f, after(above, Offset(0f, -10f)), 0.001f)
        // Close to the middle it does not spin wildly.
        assertTrue(after(Offset(0f, -1f), Offset(3f, 0f)) < 1f)
    }
}
