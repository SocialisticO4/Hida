package app.hida.vault.safety

import android.app.Application
import androidx.security.crypto.MasterKey
import app.hida.vault.core.CryptoManager
import app.hida.vault.core.PreferencesManager
import app.hida.vault.core.ThemeMode
import app.hida.vault.core.UnlockResult
import app.hida.vault.core.Vault
import app.hida.vault.core.VaultMediaRegistry
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.nav.Route
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * The phone no longer has the keys that open Hida's settings (uninstalled with "keep app data",
 * then installed again). This state may only be concluded when it is certain, must not touch
 * anything until the owner confirms, and must then give a clean start.
 *
 * Everything is the production wiring here: the encrypted settings file, the Keystore code and
 * the full-cost key derivation, over a software Keystore ([SoftwareAndroidKeyStore]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LostKeysTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val media = File(app.filesDir, "secure_media")
    private val settings get() = File(app.applicationInfo.dataDir, "shared_prefs/secure_prefs.xml")
    private val masterAlias = MasterKey.DEFAULT_MASTER_KEY_ALIAS
    private lateinit var vault: Vault

    @Before
    fun setUp() {
        SoftwareAndroidKeyStore.install()
        VaultMediaRegistry.revokeAll()
        startProcess()
        val source = FakeSource.install()
        runBlocking {
            vault.setupVault(VaultHarness.PIN)
            vault.importMedia(source.add("letter.txt", Samples.text(4_000)).first).getOrThrow()
        }
        vault.saveIconAlias("NotesAlias")
        vault.setFirstLaunchComplete()
        vault.lock()
        settingsOnDisk()
        assertTrue(settings.isFile)
        assertEquals(2, vaultFiles().size)
    }

    @After
    fun tearDown() {
        SoftwareAndroidKeyStore.uninstall()
        for (owner in listOf(Vault::class.java, CryptoManager::class.java, PreferencesManager::class.java)) {
            VaultHarness.setSingleton(owner, null)
        }
    }

    /** A new process: every singleton is made again from what is stored. */
    private fun startProcess() {
        for (owner in listOf(Vault::class.java, CryptoManager::class.java, PreferencesManager::class.java)) {
            VaultHarness.setSingleton(owner, null)
        }
        vault = Vault.get(app)
    }

    /** Waits for the settings Android still writes in the background (what `apply()` queued). */
    private fun settingsOnDisk() {
        Class.forName("android.app.QueuedWork").getMethod("waitToFinish").invoke(null)
    }

    private fun vaultFiles(): Map<String, List<Byte>> =
        media.listFiles().orEmpty().filter { it.name != ".nomedia" }.associate { it.name to it.readBytes().toList() }

    private fun unlock(): UnlockResult = runBlocking { vault.unlock(VaultHarness.PIN) }

    @Test
    fun a_normal_restart_is_not_a_loss() {
        startProcess()
        assertFalse(vault.isVaultKeysLost())
        assertEquals(UnlockResult.Success, unlock())
        assertEquals("letter.txt", runBlocking { vault.listMedia() }.single().originalName)
        assertEquals("NotesAlias", vault.getIconAlias())
    }

    @Test
    fun a_first_install_is_not_a_loss() {
        SoftwareAndroidKeyStore.keys.clear()
        app.deleteSharedPreferences("secure_prefs")
        startProcess()
        assertFalse(vault.isVaultKeysLost())
        assertTrue(vault.isFirstLaunch())
    }

    @Test
    fun reinstalling_with_kept_data_shows_the_notice_and_touches_nothing() {
        val filesBefore = vaultFiles()
        val settingsBefore = settings.readBytes()
        SoftwareAndroidKeyStore.keys.clear()

        // Opened, looked at, left and opened again, as often as the owner likes.
        repeat(3) {
            startProcess()
            val state = AppState(app).also { it.start() }
            assertTrue(vault.isVaultKeysLost())
            assertTrue("the notice must show", state.keysLost)
            assertEquals("neither setup nor unlock may open behind it", Route.Boot, state.route)
            state.onBackground()
            state.onForeground()
            vault.setVaultUnlockedRouteActive(false)
            vault.markScreenOffLockPendingIfApplicable()
            state.restyle(state.themeSettings.copy(mode = ThemeMode.DARK))
            settingsOnDisk()
        }
        assertEquals("a vault file changed", filesBefore, vaultFiles())
        assertTrue("the settings file changed", settingsBefore.contentEquals(settings.readBytes()))
        assertFalse("a new master key would hide the loss", masterAlias in SoftwareAndroidKeyStore.keys)
    }

    @Test
    fun keys_that_come_back_open_the_vault_again() {
        val keys = HashMap(SoftwareAndroidKeyStore.keys)
        SoftwareAndroidKeyStore.keys.clear()
        startProcess()
        AppState(app).start()
        assertTrue(vault.isVaultKeysLost())

        SoftwareAndroidKeyStore.keys.putAll(keys)
        startProcess()
        assertFalse(vault.isVaultKeysLost())
        assertEquals(UnlockResult.Success, unlock())
        assertEquals("letter.txt", runBlocking { vault.listMedia() }.single().originalName)
    }

    @Test
    fun a_keystore_that_does_not_answer_is_never_taken_for_lost_keys() {
        val filesBefore = vaultFiles()
        val settingsBefore = settings.readBytes()
        SoftwareAndroidKeyStore.broken = true
        startProcess()
        val result = runCatching { vault.isVaultKeysLost() }
        assertTrue("no answer must not read as 'lost'", result.isFailure)

        // It answers again: everything is as before.
        SoftwareAndroidKeyStore.broken = false
        startProcess()
        assertFalse(vault.isVaultKeysLost())
        assertEquals(filesBefore, vaultFiles())
        assertTrue(settingsBefore.contentEquals(settings.readBytes()))
        assertEquals(UnlockResult.Success, unlock())
    }

    @Test
    fun one_surviving_key_is_not_certain_enough() {
        val filesBefore = vaultFiles()
        SoftwareAndroidKeyStore.keys.remove(masterAlias)
        assertTrue("the vault's own keys remain", SoftwareAndroidKeyStore.keys.isNotEmpty())
        startProcess()
        assertTrue(runCatching { vault.isVaultKeysLost() }.getOrNull() != true)
        assertEquals(filesBefore, vaultFiles())
    }

    @Test
    fun a_healthy_vault_refuses_the_reset() {
        startProcess()
        val filesBefore = vaultFiles()
        assertTrue(runCatching { runBlocking { vault.resetLostVault() } }.exceptionOrNull() is IllegalStateException)
        assertEquals(filesBefore, vaultFiles())
        assertEquals(UnlockResult.Success, unlock())
    }

    @Test
    fun after_the_owner_confirms_it_is_a_clean_first_run_that_lasts() {
        SoftwareAndroidKeyStore.keys.clear()
        startProcess()
        val state = AppState(app).also { it.start() }
        val aliasShown = vault.getIconAlias()
        runBlocking { vault.resetLostVault() }
        state.afterWipe()
        assertFalse(state.keysLost)
        assertEquals(Route.Welcome, state.route)
        assertFalse(vault.isVaultKeysLost())
        assertEquals("the unreadable files must be gone", 0, vaultFiles().size)
        assertFalse(vault.isVaultInitialized())
        assertTrue(vault.isFirstLaunch())
        assertEquals(aliasShown, vault.getIconAlias())

        // A new vault works, and is still there after a restart.
        val source = FakeSource.install()
        runBlocking {
            vault.setupVault("135790")
            vault.importMedia(source.add("new.txt", Samples.text(100)).first).getOrThrow()
        }
        state.finishWelcome()
        settingsOnDisk()
        startProcess()
        assertFalse(vault.isVaultKeysLost())
        assertTrue("the old PIN opens nothing", unlock() is UnlockResult.WrongSecret)
        assertEquals(UnlockResult.Success, runBlocking { vault.unlock("135790") })
        assertEquals(listOf("new.txt"), runBlocking { vault.listMedia() }.map { it.originalName })
    }
}
