package app.hida.vault.safety

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import app.hida.vault.MainActivity
import app.hida.vault.ScreenCapture
import app.hida.vault.core.AppearanceKey
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.screens.gallery.GalleryTab
import app.hida.vault.ui.screens.gallery.SortOrder
import app.hida.vault.ui.theme.TouchFeedback
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Settings does what it says, in the real app: at once, after a lock and a restart, and for the session only in the decoy. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class SettingsTruthTest {
    @get:Rule
    val screen = createEmptyComposeRule()

    private lateinit var h: VaultHarness

    @Before
    fun setUp() {
        h = VaultHarness()
        h.setUp()
        runBlocking { assertTrue(h.vault.setDecoySecret(VaultHarness.DECOY)) }
        h.vault.lock()
        screen.mainClock.autoAdvance = false
    }

    @After
    fun tearDown() = ScreenCapture.apply(null)

    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idle()
            h.advance(50)
            screen.mainClock.advanceTimeBy(50)
            shadowOf(Looper.getMainLooper()).idle()
            left -= 50
        }
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for: $what")
            pass(50)
            Thread.sleep(5)
        }
    }

    private fun start(steps: (ActivityScenario<MainActivity>) -> Unit) =
        ActivityScenario.launch<MainActivity>(Intent(h.app, MainActivity::class.java)).use {
            pass(500)
            steps(it)
        }

    private fun type(secret: String) {
        for (digit in secret) {
            screen.onNodeWithContentDescription(digit.toString()).performClick()
            pass(50)
        }
        screen.onNodeWithContentDescription("equals").performClick()
    }

    private fun open(secret: String = VaultHarness.PIN) {
        type(secret)
        waitFor("the vault to open") { h.prefs.isVaultUnlockedRouteActive() }
        pass(1_000)
    }

    private fun tap(name: String) {
        val named = hasText(name) or hasContentDescription(name)
        screen.onAllNodes(named and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        pass(1_000)
    }

    /** The FLAG_SECURE of every window on show, dialogs and menus included. */
    private fun secure(): List<Boolean> = WindowInspector.getGlobalWindowViews().map {
        (it.layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    }

    private fun blockSwitch() = screen.onAllNodes(isToggleable()).onFirst()

    @Test
    fun blocking_screenshots_holds_at_once_on_every_window_and_after_a_restart() {
        start {
            assertEquals("the test build starts out open", listOf(false), secure().distinct())
            open()
            tap("Settings")
            tap("Block screenshots")
            blockSwitch().assertIsOff().performClick()
            pass(500)
            blockSwitch().assertIsOn()
            assertEquals("the open window", listOf(true), secure().distinct())
            tap("Back")
            tap("Erase vault")
            assertTrue("no dialog came up", secure().size > 1)
            assertEquals("a dialog", listOf(true), secure().distinct())
            // Changed under an open dialog, it holds there as well.
            ScreenCapture.apply(false)
            pass(500)
            assertEquals("an open dialog", listOf(false), secure().distinct())
        }
        assertEquals("stored", true, h.vault.isScreenCaptureBlocked())
        start { assertEquals("after a restart", listOf(true), secure().distinct()) }

        h.vault.setScreenCaptureBlocked(false)
        start { assertEquals("switched off, after a restart", listOf(false), secure().distinct()) }
    }

    @Test
    fun what_the_decoy_changes_stays_changed_there_and_nowhere_else() {
        fun kept() = HashMap(h.store.map).filterKeys { it !in Bookkeeping }
        start {
            open(VaultHarness.DECOY)
            val stored = kept()
            tap("Settings")
            tap("Block screenshots")
            blockSwitch().performClick()
            pass(500)
            assertEquals("it does what it says", listOf(true), secure().distinct())
            tap("Back")
            tap("Sounds")
            blockSwitch().assertIsOff().performClick()
            pass(500)
            tap("Back")
            tap("Audio")
            tap("Settings")
            tap("Sounds")
            // A switch that had jumped back would say that this is not the real vault.
            blockSwitch().assertIsOn()
            tap("Back")
            tap("Lock now")
            assertEquals("back to what is stored", listOf(false), secure().distinct())
            assertEquals("the decoy reached storage", stored, kept())
        }
    }

    @Test
    fun erasing_the_vault_puts_the_block_back_to_its_default() {
        h.vault.setScreenCaptureBlocked(false)
        runBlocking { h.vault.wipeVault() }
        assertNull(h.vault.isScreenCaptureBlocked())
    }

    @Test
    fun sort_order_list_or_grid_and_thumbnail_size_are_there_after_a_lock_and_a_restart() {
        fun AppState.choices() = listOf(gallery.sortOf(GalleryTab.Photos), gallery.sortOf(GalleryTab.Docs), gallery.isList(GalleryTab.Audio), gallery.isList(GalleryTab.Docs), gallery.columns)
        val state = AppState(h.app).also { it.start() }
        assertTrue(state.handleUnlock(h.unlock()))
        assertEquals(listOf(SortOrder.Newest, SortOrder.Newest, true, true, 3), state.choices())
        state.gallery.setSort(GalleryTab.Photos, SortOrder.Largest)
        state.gallery.setSort(GalleryTab.Docs, SortOrder.NameAz)
        state.gallery.setList(GalleryTab.Audio, false)
        state.gallery.columns = 5
        val mine = listOf(SortOrder.Largest, SortOrder.NameAz, false, true, 5)
        state.lock()
        assertEquals("after a lock", mine, state.choices())
        assertEquals("after a restart", mine, AppState(h.app).choices())

        assertTrue(state.handleUnlock(h.unlock(VaultHarness.DECOY)))
        state.gallery.setSort(GalleryTab.Photos, SortOrder.Oldest)
        state.gallery.columns = 2
        state.lock()
        assertEquals("changed in the decoy", mine, state.choices())

        h.vault.setAppearance(AppearanceKey.GALLERY_COLUMNS, "99")
        h.vault.setAppearance(AppearanceKey.SORT_GALLERY, "Shuffled")
        val odd = AppState(h.app)
        assertEquals("a value from another version", listOf(3, SortOrder.Newest), listOf(odd.gallery.columns, odd.gallery.sortOf(GalleryTab.Photos)))
    }

    /** The wait after wrong tries stays, but a calculator that talks of attempts is no calculator. */
    @Test
    fun the_calculator_keeps_quiet_about_wrong_tries_and_still_makes_you_wait() {
        start {
            for (count in 1..3) {
                type("482916")
                // "=" does nothing while the try before is still being worked out: press it again now and then.
                var waits = 0
                waitFor("try $count to be counted") {
                    if (h.vault.getFailedAttempts() < count && ++waits % 100 == 0) screen.onNodeWithContentDescription("equals").performClick()
                    h.vault.getFailedAttempts() == count
                }
                screen.onNodeWithContentDescription("all clear").performClick()
                pass(100)
            }
            waitFor("the wait to start") { h.vault.getRemainingLockoutTime() > 0 }
            pass(500)
            type(VaultHarness.PIN)
            pass(1_000)
            assertFalse("the wait was skipped", h.vault.isVaultUnlocked())
            for (word in listOf("attempt", "Try again", "wrong", "wait")) {
                assertEquals(word, 0, screen.onAllNodesWithText(word, substring = true, ignoreCase = true).fetchSemanticsNodes().size)
            }
            assertEquals("windows on show", 1, screen.onAllNodes(isRoot()).fetchSemanticsNodes().size)
            h.advance(6_000)
            screen.onNodeWithContentDescription("equals").performClick()
            waitFor("the vault to open after the wait") { h.vault.isVaultUnlocked() }
        }
    }

    /** Compose vibrates at a long press by itself, whatever Hida's setting says, unless it is told not to. */
    @Test
    fun a_long_press_on_the_calculator_is_silent_with_vibration_off() {
        h.vault.setAppearance(AppearanceKey.TOUCH_FEEDBACK, TouchFeedback.Off.name)
        start { app ->
            for (key in listOf("1", "2", "plus", "3")) screen.onNodeWithContentDescription(key).performClick()
            pass(500)
            screen.onNodeWithContentDescription("12 plus 3", substring = true).performTouchInput { longClick() }
            pass(1_000)
            app.onActivity { assertEquals(emptyList<Int>(), felt(it.window.decorView)) }
        }
    }

    private fun felt(view: View): List<Int> =
        listOf(shadowOf(view).lastHapticFeedbackPerformed()).filter { it != -1 } +
            ((view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { felt(group.getChildAt(it)) } } ?: emptyList())

    private companion object {
        /** What any unlock writes, real or not. */
        val Bookkeeping = setOf("VAULT_ROUTE_ACTIVE", "LAST_ACTIVITY_TIME", "last_activity_boot_count", "WAS_APP_PAUSED", "LOCK_PENDING_SCREEN_OFF", "failed_attempts")
    }
}
