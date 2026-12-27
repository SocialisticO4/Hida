package app.hida.vault.safety

import android.app.Application
import android.provider.MediaStore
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

/**
 * "Move out" deletes the vault's copy, so it is the one everyday action that could lose a file.
 * The rule these tests hold it to: at every moment the whole file is in the vault, or whole and
 * published outside it, and a failed move leaves no half-written copy outside.
 *
 * Both ways out are covered: the media library (Android 10 and later) and a picked folder
 * (Android 8 and 9).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoveOutSafetyTest {
    private lateinit var h: VaultHarness
    private lateinit var source: FakeSource
    private lateinit var outside: FakeOutside

    private val content = Samples.mp4(700_000)
    private lateinit var path: String

    @Before
    fun setUp() {
        h = VaultHarness()
        source = FakeSource.install()
        outside = FakeOutside.install()
        h.setUp()
        path = add("holiday.mp4", content)
    }

    private fun add(name: String, bytes: ByteArray): String =
        runBlocking { h.vault.importMedia(source.add(name, bytes).first).getOrThrow().path }

    private enum class Way { MediaLibrary, PickedFolder }

    private fun moveOut(way: Way, path: String = this.path): Boolean = runBlocking {
        when (way) {
            Way.MediaLibrary -> h.vault.exportMedia(path)
            Way.PickedFolder -> h.vault.exportMediaTo(path, FakeOutside.TREE)
        }
    }

    private fun assertStillInVault(what: String) {
        if (!h.vault.isVaultUnlocked()) h.unlock()
        val entry = h.list().singleOrNull { it.path == path }
        assertTrue("$what: the file is gone from the vault", entry != null)
        assertEquals("$what: its name", "holiday.mp4", entry!!.originalName)
        assertBytes("$what: the vault copy", content, h.plaintext(path))
    }

    @Test
    fun a_moved_file_is_whole_outside_and_gone_from_the_vault() {
        for (way in Way.entries) {
            val bytes = Samples.mp4(600_000)
            val p = add("trip $way.mp4", bytes)
            assertTrue("$way", moveOut(way, p))
            val copy = outside.visible.single { it.name == "trip $way.mp4" }
            assertBytes("$way", bytes, copy.content.toByteArray())
            assertFalse("$way: vault copy left behind", File(p).exists())
            assertFalse("$way: its name left behind", File("$p.name").exists())
            assertTrue("$way", h.list().none { it.path == p })
        }
        assertStillInVault("the file nobody moved")
    }

    @Test
    fun each_kind_goes_to_its_own_place_in_the_phones_storage() {
        val expected = listOf(
            Triple("a.jpg", Samples.jpeg(5_000), "Pictures/Restored"),
            Triple("b.mp4", Samples.mp4(5_000), "Movies/Restored"),
            Triple("c.mp3", "ID3".toByteArray() + Samples.bytes(5_000), "Music/Restored"),
            Triple("d.txt", Samples.text(5_000), "Download/Restored"),
        )
        for ((name, bytes, folder) in expected) {
            assertTrue(name, moveOut(Way.MediaLibrary, add(name, bytes)))
            val row = outside.visible.single { it.name == name }
            assertEquals(name, folder, row.values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
            assertBytes(name, bytes, row.content.toByteArray())
        }
    }

    @Test
    fun a_move_that_fails_at_any_step_keeps_the_vault_copy_and_leaves_no_half_file_outside() {
        val failures = listOf<Triple<String, List<Way>, FakeOutside.() -> Unit>>(
            Triple("the storage refuses a new file", Way.entries, { insertReturnsNull = true }),
            Triple("no permission", Way.entries, { insertThrows = true }),
            Triple("the new file can't be opened", Way.entries, { openFails = true }),
            Triple("no space for the first byte", Way.entries, { failAfter = 0 }),
            Triple("no space halfway", Way.entries, { failAfter = 300_000 }),
            Triple("no space for the last byte", Way.entries, { failAfter = 699_999 }),
            Triple("no space when the file is closed", Way.entries, { closeFails = true }),
            Triple("the copy is damaged on the way", Way.entries, { damagesContent = true }),
            Triple("publishing changes nothing", listOf(Way.MediaLibrary), { publishUpdatesNoRow = true }),
            Triple("publishing fails", listOf(Way.MediaLibrary), { publishThrows = true }),
        )
        for ((what, ways, breakIt) in failures) {
            for (way in ways) {
                outside = FakeOutside.install()
                outside.breakIt()
                assertFalse("$way, $what: must be reported as failed", moveOut(way))
                assertEquals("$way, $what: the failure was not reached", 1, outside.faults)
                assertEquals("$way, $what: left outside", emptyList<String>(), outside.remaining.map { it.name })
                assertStillInVault("$way, $what")
            }
        }
        // And once the trouble is over the same file moves out whole.
        outside = FakeOutside.install()
        assertTrue(moveOut(Way.MediaLibrary))
        assertBytes("the retry", content, outside.visible.single().content.toByteArray())
    }

    @Test
    fun when_even_the_clean_up_outside_fails_the_vault_copy_still_stays() {
        for (way in Way.entries) {
            outside = FakeOutside.install()
            outside.failAfter = 200_000
            outside.deleteThrows = true
            assertFalse("$way", moveOut(way))
            assertEquals("$way: write and clean-up must both have failed", 2, outside.faults)
            assertStillInVault("$way")
        }
    }

    @Test
    fun the_vault_locking_in_the_middle_of_a_move_keeps_the_vault_copy() {
        for (way in Way.entries) {
            outside = FakeOutside.install()
            outside.at = 300_000
            outside.onAt = { h.vault.lock() }
            assertFalse("$way", moveOut(way))
            assertFalse(h.vault.isVaultUnlocked())
            assertEquals("$way: left outside", emptyList<String>(), outside.remaining.map { it.name })
            assertStillInVault("$way")
        }
    }

    @Test
    fun the_vault_copy_is_there_until_the_last_byte_is_outside() {
        for (way in Way.entries) {
            for (at in listOf(0L, 300_000L, 650_000L)) {
                outside = FakeOutside.install()
                var checked = false
                // What a kill at this moment would leave behind.
                outside.at = at
                outside.onAt = {
                    checked = true
                    assertTrue("$way at $at", File(path).isFile)
                    assertTrue("$way at $at: its name", File("$path.name").isFile)
                    if (way == Way.MediaLibrary) assertEquals("half a file must not be shown yet", 0, outside.visible.size)
                    throw java.io.IOException("stop here")
                }
                assertFalse(moveOut(way))
                assertTrue(checked)
                assertStillInVault("$way at $at")
            }
        }
    }

    @Test
    fun a_damaged_file_is_not_moved_out_and_not_deleted() {
        val file = File(path)
        val whole = file.readBytes()
        val damages = mapOf(
            "a flipped bit in the first chunk" to whole.copyOf().also { it[5_000] = (it[5_000].toInt() xor 1).toByte() },
            "a flipped bit near the end" to whole.copyOf().also { it[it.size - 20] = (it[it.size - 20].toInt() xor 1).toByte() },
            "the end is missing" to whole.copyOf(whole.size - 1_000),
            // Cut exactly where one chunk ends: every chunk still there is intact.
            "the last chunk is missing" to whole.copyOf(whole.size - (700_000 % (256 * 1024) + 16)),
        )
        for ((what, bytes) in damages) {
            for (way in Way.entries) {
                outside = FakeOutside.install()
                file.writeBytes(bytes)
                assertFalse("$way, $what: must be reported as failed", moveOut(way))
                assertTrue("$way, $what: what is left of the file must stay", file.isFile)
                assertTrue("$way, $what: untouched", file.readBytes().contentEquals(bytes))
                assertEquals("$way, $what: the copy was not even started", 1, outside.rows.size)
                assertEquals("$way, $what: left outside", 0, outside.remaining.size)
            }
        }
        file.writeBytes(whole)
        assertStillInVault("repaired")
    }

    @Test
    fun nothing_is_moved_out_of_a_locked_vault() {
        h.vault.lock()
        for (way in Way.entries) {
            assertTrue("$way", runCatching { moveOut(way) }.exceptionOrNull() is IllegalStateException)
        }
        assertEquals(0, outside.rows.size)
        assertStillInVault("after the refusal")
    }

    @Test
    fun a_file_without_a_recorded_name_does_not_leak_its_vault_name() {
        File("$path.name").delete()
        assertTrue(moveOut(Way.MediaLibrary))
        val name = outside.visible.single().name!!
        assertTrue(name, Regex("restored_\\d+\\.mp4").matches(name))
        assertFalse(name.contains(File(path).nameWithoutExtension))
    }

    @Test
    @Config(sdk = [28])
    fun android_9_never_uses_the_media_library_way() {
        assertTrue(h.vault.exportNeedsFolder)
        assertFalse(moveOut(Way.MediaLibrary))
        assertEquals(0, outside.rows.size)
        assertStillInVault("Android 9")
        assertTrue(moveOut(Way.PickedFolder))
        assertBytes("Android 9, picked folder", content, outside.visible.single().content.toByteArray())
        assertFalse(File(path).exists())
    }
}
