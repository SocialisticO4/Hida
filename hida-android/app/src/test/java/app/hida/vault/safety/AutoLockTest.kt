package app.hida.vault.safety

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import app.hida.vault.core.ThemeMode
import app.hida.vault.ui.theme.Accent
import app.hida.vault.ui.theme.ColorStrength
import app.hida.vault.ui.theme.ThemeSettings
import app.hida.vault.ui.theme.MotionBlur
import app.hida.vault.ui.theme.TouchFeedback
import app.hida.vault.core.UnlockResult
import app.hida.vault.core.Vault
import app.hida.vault.disguise.ScreenOffLockInstaller
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.nav.Route
import app.hida.vault.ui.screens.gallery.LongJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The lock state machine ([AppState]) over the real vault: when it must lock, when it must not,
 * and that a lock leaves nothing behind. The countdown loop itself is in HidaRoot and is covered
 * by VaultUiTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AutoLockTest {
    private lateinit var h: VaultHarness
    private lateinit var source: FakeSource
    private lateinit var state: AppState

    @Before
    fun setUp() {
        h = VaultHarness()
        source = FakeSource.install()
        h.setUp()
        runBlocking {
            h.vault.importMedia(source.add("private.txt", Samples.text(500)).first).getOrThrow()
            assertTrue(h.vault.setDecoySecret(VaultHarness.DECOY))
        }
        h.vault.setSessionTimeout(MINUTE)
        h.vault.lock()
        state = AppState(h.app).also { it.start() }
        assertEquals(Route.Unlock, state.route)
        assertTrue(state.handleUnlock(h.unlock()))
        runBlocking { state.reloadMedia() }
        assertEquals(1, state.media.size)
    }

    private fun assertLocked(what: String) {
        assertFalse("$what: the key is still in memory", h.vault.isVaultUnlocked())
        assertEquals("$what: screen", Route.Unlock, state.route)
        assertFalse("$what: can go back into the vault", state.canGoBack)
        assertTrue("$what: file list kept", state.media.isEmpty())
        assertTrue("$what: pictures kept", state.thumbnails.isEmpty())
        assertFalse("$what: decoy flag kept", state.decoy)
    }

    private fun assertOpen(what: String) {
        assertTrue("$what: locked", h.vault.isVaultUnlocked())
        assertTrue("$what: thrown out of the vault", state.route !is Route.Unlock)
    }

    private fun away(ms: Long) {
        state.onBackground()
        h.advance(ms)
        state.onForeground()
    }

    /** Whether the countdown would lock now. */
    private fun idleDue(): Boolean = state.idleRemaining()?.let { it <= 0 } ?: false

    // ───────── Leaving and coming back ─────────

    @Test
    fun coming_back_within_the_timeout_stays_open_and_after_it_locks() {
        away(MINUTE - 1_000)
        assertOpen("59 seconds away")
        // Each trip counts by itself; two short ones don't add up to a long one.
        away(MINUTE - 1_000)
        assertOpen("59 seconds away again")
        away(MINUTE + 1)
        assertLocked("a minute away")
    }

    @Test
    fun it_locks_from_every_screen_of_the_vault() {
        val path = state.media.single().path
        val screens = listOf(Route.Settings, Route.Photo(listOf(path), 0), Route.Video(path), Route.Audio(path), Route.Document(path))
        for (screen in screens) {
            if (!h.vault.isVaultUnlocked()) state.handleUnlock(h.unlock())
            state.push(screen)
            away(MINUTE + 1)
            assertLocked("${screen::class.simpleName}")
        }
    }

    @Test
    fun a_reboot_while_away_locks() {
        state.onBackground()
        h.reboot()
        state.onForeground()
        assertLocked("after a reboot")
    }

    @Test
    fun an_app_that_was_killed_starts_locked() {
        state.onBackground()
        h.newProcess()
        val next = AppState(h.app).also { it.start() }
        assertFalse(h.vault.isVaultUnlocked())
        assertEquals(Route.Unlock, next.route)
    }

    @Test
    fun a_new_screen_over_a_process_that_still_holds_the_key_locks_it() {
        assertTrue(h.vault.isVaultUnlocked())
        val next = AppState(h.app).also { it.start() }
        assertFalse(h.vault.isVaultUnlocked())
        assertEquals(Route.Unlock, next.route)
    }

    @Test
    fun the_unlock_screen_itself_is_never_timed() {
        state.lock()
        assertNull(state.idleRemaining())
        away(10 * MINUTE)
        assertEquals(Route.Unlock, state.route)
        // And the time spent there does not lock a vault opened afterwards.
        state.handleUnlock(h.unlock())
        away(1_000)
        assertOpen("just unlocked")
    }

    // ───────── Not touching it ─────────

    @Test
    fun without_a_touch_the_countdown_runs_out_and_a_touch_restarts_it() {
        assertEquals(MINUTE, state.idleRemaining())
        h.advance(MINUTE - 1_000)
        assertFalse(idleDue())
        state.touch()
        assertEquals(MINUTE, state.idleRemaining())
        h.advance(MINUTE)
        assertTrue(idleDue())
    }

    @Test
    fun each_timeout_choice_is_the_time_it_says() {
        for (choice in listOf(15_000L, 30_000L, MINUTE, 5 * MINUTE)) {
            h.vault.setSessionTimeout(choice)
            state.touch()
            h.advance(choice - 1)
            assertFalse("$choice", idleDue())
            h.advance(1)
            assertTrue("$choice", idleDue())
        }
    }

    // ───────── PR 2, fix 2: a running import or move out ─────────

    @Test
    fun no_idle_lock_while_an_import_or_move_out_runs_and_a_fresh_countdown_after_it() {
        state.gallery.job = LongJob("Adding", 1)
        h.advance(20 * MINUTE)
        assertNull("one large file must not be cut off", state.idleRemaining())
        // The job counts a touch as each file ends, so the countdown starts there.
        state.touch()
        state.gallery.job = null
        assertEquals(MINUTE, state.idleRemaining())
        h.advance(MINUTE)
        assertTrue(idleDue())
    }

    @Test
    fun a_running_job_does_not_stop_the_lock_after_a_long_time_away() {
        state.gallery.job = LongJob("Adding", 1)
        away(MINUTE + 1)
        assertLocked("away during an import")
    }

    // ───────── PR 2, fix 3: "lock when the phone locks" ─────────

    private fun screenOff() {
        // Installed the way HidaApplication does it. The installer is a process singleton that
        // keeps its first vault, so it is made to forget that one.
        ScreenOffLockInstaller::class.java.getDeclaredField("receiver").apply { isAccessible = true }.set(null, null)
        ScreenOffLockInstaller.install(h.app)
        h.app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun screen_off_drops_the_key_at_once_when_set_to_lock_with_the_phone() {
        h.vault.setSessionTimeout(Vault.SESSION_TIMEOUT_LOCK_ON_DEVICE)
        h.vault.setVaultUnlockedRouteActive(true) // HidaRoot reports this for every vault screen.
        assertNull("this mode has no countdown", state.idleRemaining())
        away(60 * MINUTE)
        assertOpen("an hour in another app, screen on")

        state.onBackground()
        screenOff()
        assertFalse("the key must go now, not when Hida is opened again", h.vault.isVaultUnlocked())
        state.onForeground()
        assertLocked("back after the phone was locked")

        // The mark is used up: the next unlock is a normal one.
        state.handleUnlock(h.unlock())
        away(1_000)
        assertOpen("after unlocking again")
    }

    @Test
    fun screen_off_does_nothing_extra_with_a_timed_lock_or_outside_the_vault() {
        h.vault.setVaultUnlockedRouteActive(true)
        screenOff()
        assertTrue("a timed lock goes by its time", h.vault.isVaultUnlocked())
        assertFalse(h.vault.isLockPendingScreenOff())

        h.vault.setSessionTimeout(Vault.SESSION_TIMEOUT_LOCK_ON_DEVICE)
        h.vault.setVaultUnlockedRouteActive(false)
        screenOff()
        assertFalse("nothing to lock on the calculator", h.vault.isLockPendingScreenOff())
    }

    @Test
    fun the_old_never_setting_means_lock_with_the_phone() {
        h.store.map["SESSION_TIMEOUT_MS"] = 0L
        assertEquals(Vault.SESSION_TIMEOUT_LOCK_ON_DEVICE, h.vault.getSessionTimeout())
        h.vault.setSessionTimeout(0)
        assertTrue("no value may mean never", h.vault.getSessionTimeout() > 0)
        h.vault.setSessionTimeout(-500)
        assertTrue("no value may mean never", h.vault.getSessionTimeout() > 0)
    }

    // ───────── PR 2, fix 4: the system file picker ─────────

    @Test
    fun the_file_picker_may_outlast_the_timeout_but_not_ten_minutes() {
        for (timeout in listOf(MINUTE, Vault.SESSION_TIMEOUT_LOCK_ON_DEVICE)) {
            h.vault.setSessionTimeout(timeout)
            state.touch()
            state.pickerOpen = true
            state.onBackground()
            h.advance(9 * MINUTE)
            assertFalse("still choosing, timeout $timeout", idleDue())
            state.onForeground()
            assertOpen("back from the picker, timeout $timeout")

            state.onBackground()
            h.advance(10 * MINUTE)
            assertTrue("a forgotten picker must lock, timeout $timeout", idleDue())
            state.pickerOpen = false
            state.touch()
        }
    }

    @Test
    fun once_the_picker_is_closed_the_normal_timeout_is_back() {
        state.pickerOpen = true
        away(5 * MINUTE)
        state.pickerOpen = false
        state.touch()
        assertEquals(MINUTE, state.idleRemaining())
        away(MINUTE + 1)
        assertLocked("away after the picker")
    }

    // ───────── PR 2, fix 5: the decoy ─────────

    @Test
    fun a_mark_left_by_a_killed_session_does_not_throw_the_decoy_out() {
        h.vault.setSessionTimeout(Vault.SESSION_TIMEOUT_LOCK_ON_DEVICE)
        h.vault.setVaultUnlockedRouteActive(true)
        h.vault.markScreenOffLockPendingIfApplicable()
        assertTrue(h.vault.isLockPendingScreenOff())
        h.newProcess()

        val next = AppState(h.app).also { it.start() }
        state = next
        assertEquals(UnlockResult.Decoy, h.unlock(VaultHarness.DECOY))
        assertTrue(next.handleUnlock(UnlockResult.Decoy))
        next.onBackground()
        next.onForeground()
        assertEquals("a decoy that closes itself gives itself away", Route.Gallery, next.route)
        assertTrue(next.decoy)
    }

    @Test
    fun the_decoy_shows_nothing_holds_no_key_and_locks_like_the_vault() {
        state.lock()
        state.handleUnlock(h.unlock(VaultHarness.DECOY))
        assertTrue(state.decoy)
        assertFalse("the real key must not be in memory", h.vault.isVaultUnlocked())
        runBlocking { state.reloadMedia() }
        assertTrue(state.mediaLoaded)
        assertTrue(state.media.isEmpty())

        assertEquals(MINUTE, state.idleRemaining())
        away(MINUTE + 1)
        assertLocked("decoy left for a minute")
    }

    @Test
    fun appearance_changed_in_the_decoy_is_forgotten_and_never_stored() {
        val mine = ThemeSettings(mode = ThemeMode.LIGHT, accent = Accent.Pink, dynamicColor = false, barNames = false)
        state.restyle(mine)
        state.lock()
        state.handleUnlock(h.unlock(VaultHarness.DECOY))
        val stored = HashMap(h.store.map)
        assertEquals("the decoy looks like the vault", mine, state.themeSettings)
        val other = ThemeSettings(
            ThemeMode.DARK, dynamicColor = true, Accent.Teal, ColorStrength.Bright, pureBlack = false, systemFont = true, blur = false,
            barNames = true, ripple = false, MotionBlur.High, TouchFeedback.Off,
        )
        state.restyle(other)
        assertEquals(other, state.themeSettings)
        assertEquals("a change in the decoy reached storage", stored, HashMap(h.store.map))
        state.lock()
        assertEquals(mine, state.themeSettings)
    }

    @Test
    fun appearance_starts_as_approved_and_every_choice_is_still_there_after_a_restart() {
        assertEquals(ThemeSettings(), state.themeSettings)
        val every = ThemeSettings(
            ThemeMode.DARK, dynamicColor = false, Accent.OrangeMix, ColorStrength.Neutral, pureBlack = false, systemFont = true, blur = false,
            barNames = false, ripple = false, MotionBlur.Low, TouchFeedback.Stronger,
        )
        state.restyle(every)
        assertEquals(every, AppState(h.app).themeSettings)
    }

    // ───────── What a lock leaves behind ─────────

    @Test
    fun a_lock_forgets_everything_and_kills_every_open_address() {
        val path = state.media.single().path
        val uri = runBlocking { h.vault.mediaUri(path) }
        assertNotNull(app.hida.vault.core.VaultMediaRegistry.lookup(uri))
        state.thumbnails[path] = uri
        state.gallery.query = "private"
        state.gallery.resume[path] = 5L
        val oldGallery = state.gallery
        state.push(Route.Document(path))

        state.lock()
        assertLocked("lock")
        assertNull("the address still works", app.hida.vault.core.VaultMediaRegistry.lookup(uri))
        assertTrue("search and positions kept", state.gallery !== oldGallery)
        assertEquals("", state.gallery.query)
        assertTrue(state.gallery.resume.isEmpty())
        // And a load that was on its way when the lock fell brings nothing back.
        runBlocking { state.reloadMedia() }
        assertTrue(state.media.isEmpty())
    }

    private companion object {
        const val MINUTE = 60_000L
    }

    /** The screen may be drawn at any moment, also between two steps of a lock: there must always be a route to draw. */
    @Test
    fun locking_never_leaves_the_app_without_a_screen() {
        val shown = mutableListOf<Route>()
        val steps = Snapshot.takeMutableSnapshot(writeObserver = { shown += state.route })
        steps.enter { state.lock() }
        steps.apply().check()
        assertTrue(shown.isNotEmpty())
        assertEquals(Route.Unlock, state.route)
    }
}
