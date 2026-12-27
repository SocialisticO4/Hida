package app.hida.vault.safety

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import app.hida.vault.MainActivity
import app.hida.vault.calculator.CalcController
import app.hida.vault.calculator.CalcMode
import app.hida.vault.calculator.CalcSession
import app.hida.vault.calculator.KeptCalculator
import app.hida.vault.calculator.convert.Rates
import app.hida.vault.calculator.convert.UnitCategory
import app.hida.vault.core.Vault
import app.hida.vault.ui.components.LocalUserActivity
import app.hida.vault.ui.screens.viewer.PlayerState
import app.hida.vault.ui.screens.viewer.rememberPlayerState
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The parts of auto-lock that live in the screens: the real app is started, the PIN is typed on
 * the calculator, and time passes. Two clocks move together in [pass]: the phone's uptime, which
 * the lock rules read, and the screens' own, which their timers wait on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class VaultUiTest {
    @get:Rule
    val screen = createEmptyComposeRule()

    private lateinit var h: VaultHarness

    @Before
    fun setUp() {
        h = VaultHarness()
        h.setUp()
        h.vault.lock()
        // Animations never end by themselves here; the tests move time on by hand.
        screen.mainClock.autoAdvance = false
    }

    private fun pass(ms: Long, step: Long = 250) {
        var left = ms
        while (left > 0) {
            val now = minOf(step, left)
            // What a tap has just changed is handed to the next frame, as on a phone; else it would wait for the next call.
            // Compose sends that word itself, from a job that lives as long as the process: here an earlier test may have ended it.
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idle()
            h.advance(now)
            screen.mainClock.advanceTimeBy(now)
            shadowOf(Looper.getMainLooper()).idle()
            left -= now
        }
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for: $what")
            shadowOf(Looper.getMainLooper()).idle()
            screen.mainClock.advanceTimeByFrame()
            Thread.sleep(5)
        }
    }

    private fun start(): ActivityScenario<MainActivity> =
        ActivityScenario.launch<MainActivity>(Intent(h.app, MainActivity::class.java)).also { pass(500) }

    private fun type(secret: String) {
        for (digit in secret) {
            screen.onNodeWithContentDescription(digit.toString()).performClick()
            pass(50)
        }
        screen.onNodeWithContentDescription("equals").performClick()
    }

    @Test
    fun the_pin_on_the_calculator_opens_the_vault_and_the_idle_countdown_closes_it() {
        h.vault.setSessionTimeout(60_000)
        start().use {
            type("482916")
            waitFor("the wrong PIN to be counted") { h.vault.getFailedAttempts() == 1 }
            pass(1_000)
            assertFalse(h.vault.isVaultUnlocked())

            screen.onNodeWithContentDescription("all clear").performClick()
            pass(100)
            type(VaultHarness.PIN)
            // The wrong try was counted before it was worked out, so it may still be running, and
            // "=" does nothing meanwhile. Press it again now and then, as a person would.
            var waits = 0
            waitFor("the vault to open") {
                if (!h.vault.isVaultUnlocked() && ++waits % 100 == 0) {
                    screen.onNodeWithContentDescription("equals").performClick()
                }
                h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive()
            }
            pass(50_000)
            assertTrue("locked before the minute was over", h.vault.isVaultUnlocked())
            pass(15_000)
            assertFalse("a minute without a touch must lock", h.vault.isVaultUnlocked())
            waitFor("the calculator") { !h.prefs.isVaultUnlockedRouteActive() }
        }
    }

    /** The three pads: the PIN works on both calculators, and the converter never tries one. */
    @Test
    fun the_pin_opens_the_vault_from_the_scientific_keys_and_is_never_tried_in_the_converter() {
        val asked = mutableListOf<String>()
        Rates.reset()
        Rates.fetch = {
            asked += it
            throw IOException("no network here")
        }
        CalcSession.category = null
        h.vault.setInternetAllowed(false)
        start().use {
            screen.onNodeWithContentDescription("Unit conversion mode").performClick()
            pass(500)
            screen.onNodeWithText("Currency").performClick()
            pass(500)
            type(VaultHarness.PIN)
            pass(1_000)
            type("1")
            pass(1_000)
            assertEquals("tried in the converter", 0, h.vault.getFailedAttempts())
            assertFalse(h.vault.isVaultUnlocked())
            waitFor("an amount from the built-in rates") { Rates.table != null }
            pass(500)
            // The age and the source of the rates are in Settings > Internet, not on the calculator.
            screen.onNodeWithText("updated", substring = true, ignoreCase = true).assertDoesNotExist()
            assertEquals("asked for rates with the internet switched off", emptyList<String>(), asked)

            screen.onNodeWithContentDescription("all clear").performClick()
            pass(100)
            screen.onNodeWithContentDescription("Scientific mode").performClick()
            pass(500)
            screen.onNodeWithContentDescription("sine").assertIsDisplayed()
            type(VaultHarness.PIN)
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
        }
        Rates.reset()
        CalcSession.category = null
    }

    /** On its side the calculator has other keys in other places; "=" must still open the vault. */
    @Test
    @Config(qualifiers = "w832dp-h384dp-land")
    fun the_pin_opens_the_vault_on_a_phone_on_its_side() {
        start().use {
            screen.onNodeWithContentDescription("sine").assertIsNotDisplayed()
            type(VaultHarness.PIN)
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
        }
    }

    /** The same places as Google's calculator, opened by the browser with nothing added; typed digits stay put. */
    @Test
    fun the_menus_privacy_policy_and_help_are_plain_links() {
        start().use {
            for ((item, address) in listOf("Privacy Policy" to "https://policies.google.com/privacy", "Help" to "https://support.google.com/pixelphone/answer/18872014")) {
                screen.onNodeWithContentDescription("More options").performClick()
                pass(500)
                screen.onNodeWithText(item).performClick()
                pass(500)
                val link = shadowOf(h.app).nextStartedActivity
                assertEquals(Intent.ACTION_VIEW, link.action)
                assertEquals(address, link.dataString)
                assertEquals("nothing goes along", null, link.extras)
            }
        }
    }

    @Test
    fun an_amount_is_not_carried_into_another_category() {
        CalcSession.category = UnitCategory.Length
        start().use { app ->
            fun typed(): String {
                var text = ""
                app.onActivity { text = ViewModelProvider(it)[KeptCalculator::class.java].controller().formulaText }
                return text
            }
            screen.onNodeWithContentDescription("Unit conversion mode").performClick()
            pass(500)
            for (key in listOf("1", "2")) screen.onNodeWithContentDescription(key).performClick()
            pass(200)
            for ((category, left) in listOf("Length" to "12", "Weight" to "")) {
                screen.onNodeWithContentDescription("Unit conversion mode, Length").performClick()
                pass(500)
                screen.onNode(hasText(category) and hasClickAction()).performClick()
                pass(1_000)
                assertEquals("after picking $category", left, typed())
            }
        }
        CalcSession.category = null
    }

    /** Picked from the history, a converted sum opens the converter again with the units it had. */
    @Test
    fun a_converted_sum_comes_back_from_the_history_with_its_units() {
        CalcSession.history.clear()
        CalcSession.category = UnitCategory.Length
        CalcSession.pairs[UnitCategory.Length] = "m" to "ft"
        start().use { app ->
            fun controller(): CalcController {
                lateinit var it: CalcController
                app.onActivity { activity -> it = ViewModelProvider(activity)[KeptCalculator::class.java].controller() }
                return it
            }
            screen.onNodeWithContentDescription("Unit conversion mode").performClick()
            pass(500)
            for (key in listOf("2", "plus", "3", "equals")) screen.onNodeWithContentDescription(key).performClick()
            waitFor("the history entry") { CalcSession.history.isNotEmpty() }
            screen.onNodeWithContentDescription("Basic mode").performClick()
            pass(500)
            CalcSession.category = UnitCategory.Weight
            CalcSession.pairs[UnitCategory.Length] = "in" to "cm"
            screen.onNodeWithContentDescription("History mode off").performClick()
            pass(1_000)
            screen.onNodeWithContentDescription("5 m equals", substring = true).performClick()
            pass(1_000)
            assertEquals(CalcMode.CONVERT, controller().mode)
            assertEquals("2+3", controller().formulaText)
            assertEquals(UnitCategory.Length, CalcSession.category)
            assertEquals("m" to "ft", CalcSession.pairs[UnitCategory.Length])
        }
        CalcSession.history.clear()
        CalcSession.category = null
        CalcSession.pairs.clear()
    }

    @Test
    fun a_sum_does_not_wait_for_a_pin_that_is_being_checked() {
        start().use {
            type("482916")
            waitFor("the check to start") { h.vault.getFailedAttempts() == 1 }
            screen.onNodeWithContentDescription("all clear").performClick()
            for (key in listOf("1", "2", "plus", "3")) screen.onNodeWithContentDescription(key).performClick()
            screen.onNodeWithContentDescription("equals").performClick()
            waitFor("the answer") { CalcSession.history.isNotEmpty() }
            assertEquals("12+3", CalcSession.history.last().formulaText)
        }
        CalcSession.history.clear()
    }

    /** Its files can still be saved with the old version of the app, so a slip of the finger must not delete them. */
    @Test
    fun a_vault_from_an_old_version_is_deleted_only_after_a_second_yes() {
        h.store.map["wrap_format_version"] = 1
        h.mediaDir.mkdirs()
        File(h.mediaDir, "old.enc").writeBytes(ByteArray(64))
        start().use {
            screen.onNodeWithText("Delete and start new").performClick()
            pass(1_000)
            assertEquals("one tap", setOf("old.enc"), h.filesOnDisk())
            screen.onNodeWithText("Cancel").performClick()
            pass(1_000)
            screen.onNodeWithText("Delete the old vault?").assertDoesNotExist()
            assertEquals("after Cancel", setOf("old.enc"), h.filesOnDisk())
            assertTrue(h.vault.isVaultLegacyFormat())

            screen.onNodeWithText("Delete and start new").performClick()
            pass(1_000)
            screen.onNodeWithText("Delete").performClick()
            waitFor("the old vault to go") { h.filesOnDisk().isEmpty() && !h.vault.isVaultInitialized() }
            waitFor("the notice to go") { screen.onAllNodesWithText("Delete and start new").fetchSemanticsNodes().isEmpty() }
        }
    }

    @Test
    fun leaving_the_app_for_longer_than_the_timeout_locks_on_return() {
        h.vault.setSessionTimeout(60_000)
        start().use { app ->
            type(VaultHarness.PIN)
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
            app.moveToState(Lifecycle.State.CREATED)
            h.advance(30_000)
            app.moveToState(Lifecycle.State.RESUMED)
            assertTrue("half a minute away", h.vault.isVaultUnlocked())
            app.moveToState(Lifecycle.State.CREATED)
            h.advance(61_000)
            app.moveToState(Lifecycle.State.RESUMED)
            assertFalse("a minute away", h.vault.isVaultUnlocked())
        }
    }

    @Test
    fun a_picker_that_is_closed_leaves_the_vault_its_usual_timeout_and_no_more() {
        h.vault.setSessionTimeout(60_000)
        start().use { app ->
            type(VaultHarness.PIN)
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
            pass(1_000)
            screen.onNodeWithContentDescription("Add").performClick()
            // The menu's rows come in one after the other and can be pressed once they have arrived.
            waitFor("the menu") { screen.onAllNodesWithText("Add files").fetchSemanticsNodes().isNotEmpty() }
            screen.onNodeWithText("Add files").performClick()
            pass(500)
            // Longer than the timeout, so the countdown looks at least once while the picker is open.
            pass(90_000)
            assertTrue("choosing files is still using Hida", h.vault.isVaultUnlocked())
            app.onActivity {
                val phone = shadowOf(it)
                phone.receiveResult(phone.nextStartedActivityForResult.intent, Activity.RESULT_CANCELED, null)
            }
            pass(50_000)
            assertTrue("locked before the minute was over", h.vault.isVaultUnlocked())
            pass(15_000)
            assertFalse("a minute after the picker closed", h.vault.isVaultUnlocked())
        }
    }

    @Test
    fun a_shorter_timeout_counts_at_once() {
        h.vault.setSessionTimeout(10 * 60_000)
        start().use {
            type(VaultHarness.PIN)
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
            pass(5_000)
            h.vault.setSessionTimeout(60_000)
            pass(40_000)
            assertTrue("locked before the minute was over", h.vault.isVaultUnlocked())
            pass(25_000)
            assertFalse("the countdown still ran on the old timeout", h.vault.isVaultUnlocked())
        }
    }

    @Test
    fun lock_with_the_phone_has_no_countdown() {
        h.vault.setSessionTimeout(Vault.SESSION_TIMEOUT_LOCK_ON_DEVICE)
        start().use {
            type(VaultHarness.PIN)
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
            pass(10 * 60_000, step = 1_000)
            assertTrue(h.vault.isVaultUnlocked())
        }
    }

    // ───────── The calculator when Android recreates the activity (new wallpaper colours) ─────────

    /** What the calculator shows as its sum, digits only; empty when there is none. */
    private fun shownDigits(): String =
        screen.onAllNodes(hasContentDescription("482916", substring = true) or hasContentDescription(VaultHarness.PIN, substring = true))
            .fetchSemanticsNodes().joinToString { it.config[SemanticsProperties.ContentDescription].joinToString() }.filter { it.isDigit() }

    @Test
    fun a_typed_sum_survives_a_recreated_activity() {
        start().use { app ->
            for (digit in "482916") {
                screen.onNodeWithContentDescription(digit.toString()).performClick()
                pass(50)
            }
            assertEquals("482916", shownDigits())
            app.recreate()
            pass(500)
            assertEquals("482916", shownDigits())
        }
    }

    @Test
    fun the_pin_that_opened_the_vault_is_not_on_the_calculator_afterwards() {
        start().use { app ->
            type(VaultHarness.PIN)
            assertEquals(VaultHarness.PIN, shownDigits())
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
            pass(1_000)
            app.recreate()
            pass(1_000)
            waitFor("the calculator") { screen.onAllNodes(hasContentDescription("equals")).fetchSemanticsNodes().isNotEmpty() }
            assertEquals("", shownDigits())
        }
    }

    @Test
    fun a_pin_still_being_checked_is_not_on_the_recreated_calculator() {
        start().use { app ->
            type(VaultHarness.PIN)
            app.recreate()
            pass(500)
            assertEquals("", shownDigits())
        }
    }

    @Test
    fun the_entry_that_erased_the_vault_is_not_carried_over() {
        h.vault.setWipeAfterFailedAttempts(3)
        runBlocking { repeat(2) { h.vault.unlock("111111") } }
        start().use { app ->
            type("482916")
            waitFor("the vault to be erased") { !h.vault.isVaultInitialized() }
            // The erase is still finishing in the background when the vault first reads as gone.
            waitFor("the entry to be dropped") {
                var left = ""
                app.onActivity { left = ViewModelProvider(it)[KeptCalculator::class.java].controller().formulaText }
                left.isEmpty()
            }
        }
    }

    @Test
    fun an_unlock_cut_off_by_a_recreated_activity_leaves_the_vault_locked() {
        start().use { app ->
            type(VaultHarness.PIN)
            // A try is counted before it is worked out and taken back once it proves right.
            waitFor("the check to start") { h.vault.getFailedAttempts() == 1 }
            assertFalse("too late to cut it off", h.vault.isVaultUnlocked())
            app.recreate()
            waitFor("the check to end") { h.vault.getFailedAttempts() == 0 }
            pass(1_000)
            assertFalse("the key is in memory behind the calculator", h.vault.isVaultUnlocked())
        }
    }

    // ───────── Settings ─────────

    @Test
    fun the_settings_list_scrolls_under_a_finger() {
        start().use {
            type(VaultHarness.PIN)
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
            pass(1_000)
            screen.onNode(hasContentDescription("Settings") or hasText("Settings")).performClick()
            pass(1_500)
            val list = screen.onNode(hasScrollAction())
            fun position() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            assertEquals(0f, position())
            list.performTouchInput { swipeUp(startY = height * 0.75f, endY = height * 0.2f) }
            pass(1_500)
            assertTrue("the list did not move", position() > 0f)
        }
    }

    // ───────── PR 2, fix 1: playback counts as using the vault ─────────

    @Test
    fun playing_counts_as_activity_and_pausing_does_not() {
        val name = ComponentName(h.app, ComponentActivity::class.java)
        shadowOf(h.app.packageManager).addActivityIfNotPresent(name)
        var touches = 0
        lateinit var player: PlayerState
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(name)).use { activity ->
            activity.onActivity {
                it.setContent {
                    CompositionLocalProvider(LocalUserActivity provides { touches++ }) {
                        player = rememberPlayerState(video = false)
                    }
                }
            }
            pass(1_000)
            assertEquals("nothing plays yet", 0, touches)

            setPlaying(player, true)
            pass(5 * 60_000, step = 1_000)
            // Far more often than the shortest timeout (15 s) needs.
            assertTrue("five minutes of playing gave $touches signs of activity", touches > 5 * 60)

            setPlaying(player, false)
            pass(1_000)
            val before = touches
            pass(5 * 60_000, step = 1_000)
            assertEquals("a paused video must not keep the vault open", before, touches)
        }
    }

    /** What the player's own listener sets when playback starts and stops; no decoder runs here. */
    @Suppress("UNCHECKED_CAST")
    private fun setPlaying(player: PlayerState, playing: Boolean) = screen.runOnUiThread {
        val field = PlayerState::class.java.getDeclaredField("playing\$delegate").apply { isAccessible = true }
        (field.get(player) as MutableState<Boolean>).value = playing
        Snapshot.sendApplyNotifications()
    }

    /** The phone tells how tall its keyboard is only when a field asks for it (PhoneKeyboard). On the calculator that would give the vault away. */
    @Test
    fun the_field_that_measures_the_phones_keyboard_is_only_in_the_vault_and_goes_again() {
        start().use { activity ->
            var fields = 0
            fun look(ms: Long) {
                fields = 0
                repeat((ms / 100).toInt()) {
                    pass(100)
                    activity.onActivity { fields = maxOf(fields, it.findViewById<ViewGroup>(android.R.id.content).childCount - 1) }
                }
            }
            look(15_000)
            assertEquals("on the calculator", 0, fields)
            type(VaultHarness.PIN)
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
            look(2_000)
            assertEquals("in the vault", 1, fields)
            // Three tries of ten seconds, with a pause before each: this phone never answers.
            pass(45_000)
            assertTrue(h.vault.isVaultUnlocked())
            look(1_000)
            assertEquals("left behind", 0, fields)
        }
    }
}
