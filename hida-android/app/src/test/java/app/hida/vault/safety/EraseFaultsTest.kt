package app.hida.vault.safety

import android.app.Application
import app.hida.vault.core.CryptoManager
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.nav.Route
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Erasing: never by a fault of the phone, and always to the end. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class EraseFaultsTest {
    private lateinit var h: VaultHarness
    private lateinit var path: String

    @Before
    fun setUp() {
        h = VaultHarness()
        val source = FakeSource.install()
        h.setUp()
        path = runBlocking { h.vault.importMedia(source.add("keep.mp4", Samples.mp4(300_000)).first).getOrThrow().path }
    }

    private fun waitOut() = h.advance(h.vault.getRemainingLockoutTime() + 1)

    /**
     * An erase cut off by a kill after the settings were cleared but before the files were
     * deleted: the leftovers can't be opened by anyone and must not turn up in a new vault.
     */
    @Test
    fun an_erase_cut_off_halfway_is_finished_later() {
        h.vault.lock()
        h.prefs.wipeVaultCrypto()
        h.newProcess()
        assertFalse(h.vault.isVaultInitialized())
        val state = AppState(h.app).also { it.start() }
        assertEquals(Route.Welcome, state.route)
        h.setUp("864209")
        assertEquals("files of the erased vault show up in the new one", emptyList<String>(), h.list().map { it.name })
        assertEquals(emptySet<String>(), h.filesOnDisk())
    }

    // ───────── When the phone fails, not the PIN ─────────

    /** The Keystore answers [failures] times with an error, as a busy or restarting one does. */
    private class FlakyKeys(private val real: app.hida.vault.core.HardwareKeys, var failures: Int) : app.hida.vault.core.HardwareKeys by real {
        override fun mac(alias: String): javax.crypto.Mac? {
            if (alias.startsWith(CryptoManager.PEPPER_ALIAS_PREFIX_V3) && failures > 0) {
                failures--
                throw java.security.ProviderException("Keystore operation failed")
            }
            return real.mac(alias)
        }
    }

    private fun withFlakyKeystore(failures: Int): CryptoManager = CryptoManager(
        prefs = h.prefs,
        keys = FlakyKeys(h.keys, failures),
        calibrate = { error("no new wrap expected") },
        deleteVaultFiles = { app.hida.vault.core.MediaRepository.deleteAllVaultFiles(h.app) },
        onLock = {},
    )

    @Test
    fun the_right_pin_during_a_keystore_failure_does_not_erase_the_vault() {
        h.vault.setWipeAfterFailedAttempts(3)
        h.vault.lock()
        val crypto = withFlakyKeystore(failures = 3)
        repeat(3) {
            waitOut()
            crypto.attemptUnlock(VaultHarness.PIN)
        }
        assertTrue("the right PIN, entered three times while the Keystore failed, erased the vault", File(path).exists())
        assertTrue(h.vault.isVaultInitialized())
    }
}
