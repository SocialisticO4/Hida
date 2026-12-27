package app.hida.vault.safety

import android.app.Application
import app.hida.vault.core.SecretKind
import app.hida.vault.core.UnlockResult
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.nav.Route
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * PIN, decoy, lockout and erase, seen from the app: what each does to the files. The key wrap
 * and the counting rules themselves are covered by CryptoManagerTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PinAndEraseTest {
    private lateinit var h: VaultHarness
    private lateinit var source: FakeSource
    private val content = Samples.mp4(300_000)
    private lateinit var path: String

    @Before
    fun setUp() {
        h = VaultHarness()
        source = FakeSource.install()
        h.setUp()
        path = runBlocking { h.vault.importMedia(source.add("keep.mp4", content).first).getOrThrow().path }
    }

    private fun assertFileSafe(what: String) = assertBytes(what, content, h.plaintext(path))

    /** Waits out whatever lockout is running. */
    private fun waitOut() = h.advance(h.vault.getRemainingLockoutTime() + 1)

    // ───────── Changing the PIN ─────────

    @Test
    fun after_a_pin_change_the_files_open_with_the_new_pin_only() {
        assertTrue(runBlocking { h.vault.changeSecret("a longer passphrase") })
        assertFileSafe("right after the change")
        h.newProcess()
        assertTrue(h.unlock() is UnlockResult.WrongSecret)
        assertEquals(UnlockResult.Success, h.unlock("a longer passphrase"))
        assertFileSafe("after a restart")
        assertEquals(SecretKind.TEXT, h.vault.secretKind())
        assertEquals(0, h.vault.getPinLength())
        assertTrue(runBlocking { h.vault.changeSecret("73737373") })
        assertEquals(SecretKind.DIGITS, h.vault.secretKind())
        assertEquals(8, h.vault.getPinLength())
        assertFileSafe("after the second change")
    }

    @Test
    fun a_pin_change_that_cannot_be_saved_keeps_the_old_pin_working() {
        h.store.failCommits = 1
        assertFalse(runBlocking { h.vault.changeSecret("222222") })
        assertEquals("PIN length of the PIN that still counts", 6, h.vault.getPinLength())
        h.newProcess()
        assertEquals(UnlockResult.Success, h.unlock())
        assertFileSafe("after the failed change")

        // Refused for its length, or because the vault is locked: the same.
        assertTrue(runCatching { runBlocking { h.vault.changeSecret("123") } }.isFailure)
        h.vault.lock()
        assertFalse(runBlocking { h.vault.changeSecret("222222") })
        assertEquals(UnlockResult.Success, h.unlock())
        assertFileSafe("after the refused changes")
    }

    @Test
    fun setting_up_again_cannot_replace_an_existing_vault() {
        h.vault.lock()
        assertTrue(runCatching { runBlocking { h.vault.setupVault("999999") } }.isFailure)
        assertEquals(UnlockResult.Success, h.unlock())
        assertFileSafe("after a second setup was refused")
    }

    // ───────── Decoy ─────────

    @Test
    fun the_decoy_never_opens_reveals_or_harms_the_real_files() {
        assertTrue(runBlocking { h.vault.setDecoySecret(VaultHarness.DECOY) })
        h.vault.lock()
        assertEquals(UnlockResult.Decoy, h.unlock(VaultHarness.DECOY))
        assertFalse(h.vault.isVaultUnlocked())
        assertFalse(h.vault.hasDecoySecret())
        assertTrue(runCatching { h.list() }.isFailure)
        assertTrue(runCatching { h.plaintext(path) }.isFailure)
        // Entering the decoy while the real vault is open closes the real vault.
        assertEquals(UnlockResult.Success, h.unlock())
        assertEquals(UnlockResult.Decoy, h.unlock(VaultHarness.DECOY))
        assertFalse(h.vault.isVaultUnlocked())
        h.unlock()
        assertFileSafe("after the decoy")
    }

    @Test
    fun the_decoy_survives_a_pin_change_and_a_restart() {
        assertTrue(runBlocking { h.vault.setDecoySecret(VaultHarness.DECOY) })
        assertTrue(runBlocking { h.vault.changeSecret("222222") })
        h.newProcess()
        assertEquals(UnlockResult.Decoy, h.unlock(VaultHarness.DECOY))
        assertEquals(UnlockResult.Success, h.unlock("222222"))
        assertTrue(h.vault.hasDecoySecret())
    }

    // ───────── Wrong tries ─────────

    @Test
    fun with_erase_off_no_number_of_wrong_tries_touches_the_files() {
        assertEquals("off unless the owner turns it on", 0, h.vault.getWipeAfterFailedAttempts())
        h.vault.lock()
        repeat(120) {
            waitOut()
            val r = h.unlock("000000")
            assertTrue("try ${it + 1}: $r", r is UnlockResult.WrongSecret)
            assertNull((r as UnlockResult.WrongSecret).attemptsBeforeErase)
        }
        waitOut()
        assertEquals(UnlockResult.Success, h.unlock())
        assertFileSafe("after 120 wrong tries")
        assertEquals(0, h.vault.getFailedAttempts())
    }

    @Test
    fun the_countdown_to_erase_is_right_and_the_real_pin_resets_it() {
        h.vault.setWipeAfterFailedAttempts(5)
        assertTrue(runBlocking { h.vault.setDecoySecret(VaultHarness.DECOY) })
        h.vault.lock()
        fun wrong(): UnlockResult { waitOut(); return h.unlock("000000") }
        for (left in 4 downTo 1) {
            assertEquals(left, (wrong() as UnlockResult.WrongSecret).attemptsBeforeErase)
            // Tries during a lockout and the decoy are not wrong tries.
            if (h.vault.isLockedOut()) assertTrue(h.unlock("000000") is UnlockResult.LockedOut)
            waitOut()
            assertEquals(UnlockResult.Decoy, h.unlock(VaultHarness.DECOY))
        }
        waitOut()
        assertEquals("the last try may still be the right one", UnlockResult.Success, h.unlock())
        assertFileSafe("one try before the erase")
        h.vault.lock()
        assertEquals("the count starts over", 4, (wrong() as UnlockResult.WrongSecret).attemptsBeforeErase)
    }

    @Test
    fun a_restart_or_reboot_neither_forgets_wrong_tries_nor_adds_any() {
        h.vault.setWipeAfterFailedAttempts(4)
        h.vault.lock()
        h.unlock("000000")
        h.unlock("000001")
        h.newProcess()
        h.reboot()
        assertEquals(2, h.vault.getFailedAttempts())
        assertEquals(1, (h.unlock("000002") as UnlockResult.WrongSecret).attemptsBeforeErase)
        assertTrue(h.vault.isLockedOut())
        h.newProcess()
        assertTrue("a restart must not end the lockout", h.vault.isLockedOut())
        waitOut()
        assertEquals(UnlockResult.Success, h.unlock())
        assertFileSafe("after restarts")
    }

    // ───────── Erase ─────────

    private fun assertErased() {
        assertFalse(h.vault.isVaultInitialized())
        assertFalse(h.vault.isVaultUnlocked())
        assertEquals("files left", emptySet<String>(), h.filesOnDisk())
        assertEquals("pictures left", 0, h.thumbDir.listFiles().orEmpty().size)
        assertTrue("keys left: ${h.keys.store.keys}", h.keys.store.isEmpty())
    }

    @Test
    fun reaching_the_limit_erases_everything_and_starts_over() {
        h.thumbDir.mkdirs()
        File(h.thumbDir, "x.jpg").writeBytes(ByteArray(10))
        h.vault.setWipeAfterFailedAttempts(3)
        runBlocking { h.vault.setDecoySecret(VaultHarness.DECOY) }
        h.vault.lock()
        val state = AppState(h.app).also { it.start() }
        assertFalse(state.handleUnlock(h.unlock("000001")))
        assertFalse(state.handleUnlock(h.unlock("000002")))
        assertTrue(File(path).exists())
        assertTrue(state.handleUnlock(h.unlock("000003")))
        assertEquals(Route.Welcome, state.route)
        assertErased()
        assertFalse("the decoy is erased too", h.unlock(VaultHarness.DECOY) == UnlockResult.Decoy)

        h.setUp("864209")
        assertTrue(h.list().isEmpty())
        val again = runBlocking { h.vault.importMedia(source.add("new.txt", Samples.text(50)).first).getOrThrow() }
        h.newProcess()
        assertEquals(UnlockResult.Success, h.unlock("864209"))
        assertEquals(listOf(again.path), h.list().map { it.path })
    }

    @Test
    fun erase_from_settings_takes_everything_and_forgets_open_folders() {
        runBlocking {
            val folder = h.vault.createFolder("Trip", app.hida.vault.core.VaultFolder.SECTION_GALLERY)
            h.vault.moveToFolder(listOf(path), folder.id)
            h.vault.wipeVault()
        }
        assertErased()
        h.setUp("864209")
        assertTrue(runBlocking { h.vault.listFolders() }.isEmpty())
        assertTrue(h.list().isEmpty())
    }
}
