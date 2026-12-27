package app.hida.vault.ui.screens.settings

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.hida.vault.core.SecretKind
import app.hida.vault.core.UnlockStyle
import app.hida.vault.ui.components.GroupPosition
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.SwitchPageRow
import app.hida.vault.ui.theme.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The switches of Settings and the pages that explain them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class SwitchPagesTest {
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
    fun the_switch_flips_and_the_rest_of_the_row_explains() {
        var on by mutableStateOf(false)
        var opened = 0
        show({ SwitchPageRow(GroupPosition(0, 1), HidaIcons.Fingerprint, "Biometric unlock", on, { on = it }, { opened++ }) }) {
            screen.onNodeWithText("Biometric unlock").performClick()
            assertEquals("the name opens the page", 1, opened)
            screen.onNode(isToggleable()).assertIsOff().performClick()
            screen.waitForIdle()
            screen.onNode(isToggleable()).assertIsOn()
            assertEquals("the switch only flips", 1, opened)
        }
    }

    @Test
    fun the_page_says_how_to_unlock_on_the_screen_in_use() {
        var calculator by mutableStateOf(true)
        show({ BiometricPage(on = true, calculatorUnlock = calculator, onBack = {}, onChange = {}) }) {
            screen.onNodeWithText("touch and hold =", substring = true).assertExists()
            calculator = false
            screen.waitForIdle()
            screen.onNodeWithText("touch and hold =", substring = true).assertDoesNotExist()
            screen.onNodeWithText("tap the fingerprint button", substring = true).assertExists()
        }
    }

    /** The decoy shows these pages too, and leaves out the rows about the secrets and the add button. */
    @Test
    fun no_page_gives_the_decoy_away() {
        val look = ThemeSettings()
        val pages = listOf<@Composable () -> Unit>(
            { BiometricPage(false, true, {}, {}) }, { BiometricPage(false, false, {}, {}) },
            { BlockCapturePage(true, {}, {}) }, { BlockCapturePage(false, {}, {}) },
            { UnlockStylePage(UnlockStyle.CALCULATOR, SecretKind.DIGITS, true, {}, {}) }, { UnlockStylePage(UnlockStyle.KEYPAD, SecretKind.TEXT, true, {}, {}) },
            { AutoLockPage(60_000, {}, {}) }, { InternetPage(true, {}, {}) },
            { HideRecentsPage(false, {}, {}) }, { SoundsPage(false, {}, {}) },
            { PureBlackPage(look, {}, {}) }, { BlurPage(look, {}, {}) }, { TabNamesPage(look, {}, {}) },
            { RipplePage(look, {}, {}) }, { PhoneFontPage(look, {}, {}) },
        )
        var shown by mutableStateOf(0)
        show({ pages[shown]() }) {
            for (index in pages.indices) {
                shown = index
                screen.waitForIdle()
                for (word in listOf("decoy", "passphrase", "Change PIN", "tap +")) {
                    screen.onNode(hasText(word, substring = true, ignoreCase = true)).assertDoesNotExist()
                }
            }
        }
    }

    @Test
    fun a_switch_that_is_off_never_blames_the_phone() {
        // This phone, a test, can draw none of them.
        assertNotNull(blurTrouble(ThemeSettings(blur = true)))
        assertNull(blurTrouble(ThemeSettings(blur = false)))
        assertNotNull(effectTrouble(on = true))
        assertNull(effectTrouble(on = false))
    }
}
