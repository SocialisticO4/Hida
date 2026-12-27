package app.hida.vault.ui.components

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.hida.vault.ui.screens.gallery.NameDialog
import app.hida.vault.ui.screens.unlock.UnlockContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Large text, and a phone on its side: what a person needs to go on stays on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TightRoomTest {
    @get:Rule
    val screen = createEmptyComposeRule()

    private fun show(content: @Composable () -> Unit, test: () -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(name)
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(name)).use { activity ->
            activity.onActivity { it.setContent { MaterialTheme { content() } } }
            screen.waitForIdle()
            test()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp", fontScale = 2f)
    fun a_long_dialog_scrolls_its_words_and_keeps_its_buttons() {
        show({
            ConfirmDialog(HidaIcons.Info, "Erase everything?", "Every file in the vault is deleted. ".repeat(20), "Erase", onConfirm = {}, onDismiss = {})
        }) {
            screen.onNodeWithText("Cancel").assertIsDisplayed()
            screen.onNodeWithText("Erase").assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun on_its_side_a_name_being_typed_and_its_buttons_are_in_sight() {
        show({ NameDialog("Rename folder", "Holiday", "Rename", onConfirm = {}, onDismiss = {}) }) {
            screen.onNodeWithText("Holiday", substring = true).assertIsDisplayed()
            screen.onNodeWithText("Cancel").assertIsDisplayed()
        }
    }

    /** The room above the keys here is that of a large Galaxy phone on its side, where the lower half of the name was cut off. */
    private fun the_whole_line_shows(title: String, problem: String? = null) =
        show({ NameDialog(title, "hill.jpg", "Rename", onConfirm = {}, onDismiss = {}, keepExtension = true, problem = { problem }) }) {
            val line = screen.onNodeWithContentDescription("Name: hill.jpg")
            val whole = line.getUnclippedBoundsInRoot()
            assertTrue("the line is ${whole.height} high", whole.height >= 48.dp)
            val seen = line.fetchSemanticsNode().boundsInRoot.height
            assertEquals(with(screen.density) { whole.height.toPx() }, seen, 1f)
            screen.onNodeWithText("Cancel").assertIsDisplayed()
            screen.onNodeWithText(problem ?: title).assertIsDisplayed()
        }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w800dp-h290dp-land", fontScale = 1.15f)
    fun on_its_side_the_whole_line_being_typed_shows() = the_whole_line_shows("Rename file")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w800dp-h290dp-land", fontScale = 1.15f)
    fun on_its_side_the_whole_line_shows_with_what_is_wrong_with_it() = the_whole_line_shows("Rename folder", "There is already a folder with this name")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w800dp-h290dp-land", fontScale = 2f)
    fun on_its_side_the_whole_line_shows_with_the_largest_text() = the_whole_line_shows("Rename file")

    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun on_its_side_the_unlock_screen_shows_what_it_asks_beside_the_keys() {
        val warning = "Too many wrong tries. Try again in 29 s."
        show({
            UnlockContent(
                passphrase = false, secret = "", message = warning, enabled = true, busy = false, biometric = false, shake = 0f, pulse = 0f,
                onKey = {}, onDelete = {}, onEnter = {}, onBiometric = {},
            )
        }) {
            screen.onNodeWithText("Enter PIN").assertIsDisplayed()
            screen.onNodeWithText(warning).assertIsDisplayed()
            screen.onNodeWithText("0").assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun above_a_keyboard_the_words_of_an_empty_place_come_before_its_badge() {
        show({ StatePanel(HidaIcons.Search, "Nothing found", body = "No name here matches “qz”.") }) {
            screen.onNodeWithText("Nothing found").assertIsDisplayed()
            screen.onNodeWithText("No name here matches “qz”.").assertIsDisplayed()
        }
    }
}
