package app.hida.vault.safety

import android.app.Application
import app.hida.vault.core.MediaFile
import app.hida.vault.core.VaultFolder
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
 * Deleting takes exactly the files asked for, and moving between folders or renaming can never
 * lose one: folders and names are only an index beside the files.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DeleteAndFolderSafetyTest {
    private lateinit var h: VaultHarness
    private lateinit var source: FakeSource
    private val contents = LinkedHashMap<String, ByteArray>()
    private val paths = LinkedHashMap<String, String>()

    @Before
    fun setUp() {
        h = VaultHarness()
        source = FakeSource.install()
        h.setUp()
        for (name in listOf("a.txt", "b.txt", "c.txt", "d.txt")) {
            contents[name] = Samples.text(20_000) + Samples.bytes(500)
            paths[name] = runBlocking { h.vault.importMedia(source.add(name, contents.getValue(name)).first).getOrThrow().path }
        }
    }

    private fun path(name: String) = paths.getValue(name)
    private fun entry(name: String): MediaFile = h.list().single { it.path == path(name) }

    private fun assertAllHere(what: String, vararg names: String) {
        val listed = h.list().associateBy { it.path }
        assertEquals("$what: number of files", names.size, listed.size)
        for (name in names) {
            assertTrue("$what: $name is missing", path(name) in listed)
            assertBytes("$what: $name", contents.getValue(name), h.plaintext(path(name)))
        }
    }

    // ───────── Delete ─────────

    @Test
    fun delete_takes_the_chosen_files_with_their_traces_and_nothing_else() {
        // A grid picture of b, as the thumbnail cache keeps it.
        h.thumbDir.mkdirs()
        val thumbB = File(h.thumbDir, "${File(path("b.txt")).name}.jpg").apply { writeBytes(ByteArray(10)) }
        val thumbC = File(h.thumbDir, "${File(path("c.txt")).name}.jpg").apply { writeBytes(ByteArray(10)) }

        runBlocking { h.vault.deleteMedia(listOf(path("b.txt"))) }
        assertAllHere("after deleting b", "a.txt", "c.txt", "d.txt")
        assertFalse(File(path("b.txt")).exists())
        assertFalse(File(path("b.txt") + ".name").exists())
        assertFalse(thumbB.exists())
        assertTrue(thumbC.exists())

        // Twice, or a list with something already gone, is harmless.
        runBlocking { h.vault.deleteMedia(listOf(path("b.txt"), path("c.txt"))) }
        assertAllHere("after deleting c", "a.txt", "d.txt")
        runBlocking { h.vault.deleteMedia(emptyList()) }
        assertAllHere("after deleting nothing", "a.txt", "d.txt")
    }

    @Test
    fun delete_still_works_after_an_auto_lock_and_stays_done() {
        h.vault.lock()
        runBlocking { h.vault.deleteMedia(listOf(path("a.txt"))) }
        assertFalse("a delete must not open the vault", h.vault.isVaultUnlocked())
        h.unlock()
        assertAllHere("after unlocking", "b.txt", "c.txt", "d.txt")
    }

    @Test
    fun one_bad_address_in_a_delete_deletes_nothing() {
        val outsideFile = File(h.app.filesDir, "important.db").apply { writeText("x") }
        val bad = listOf(
            outsideFile.path,
            "${h.mediaDir.path}/../important.db",
            h.mediaDir.path,
            "${h.mediaDir.path}/.nomedia",
            "${h.mediaDir.path}/.folders",
            path("a.txt") + ".name",
            "/etc/hosts",
            "",
        )
        for (address in bad) {
            val result = runCatching { runBlocking { h.vault.deleteMedia(listOf(path("a.txt"), address)) } }
            assertTrue("'$address' must be refused", result.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(outsideFile.exists())
        assertAllHere("after the refusals", "a.txt", "b.txt", "c.txt", "d.txt")
    }

    // ───────── Folders ─────────

    @Test
    fun moving_between_folders_never_touches_the_files() {
        val before = paths.values.associateWith { File(it).readBytes().toList() }
        val (one, two) = runBlocking {
            h.vault.createFolder("One", VaultFolder.SECTION_DOCUMENTS) to h.vault.createFolder("Two", VaultFolder.SECTION_DOCUMENTS)
        }
        runBlocking {
            h.vault.moveToFolder(listOf(path("a.txt"), path("b.txt")), one.id)
            h.vault.moveToFolder(listOf(path("b.txt"), path("c.txt")), two.id)
        }
        fun check(what: String) {
            assertEquals(what, one.id, entry("a.txt").folderId)
            assertEquals(what, two.id, entry("b.txt").folderId)
            assertEquals(what, two.id, entry("c.txt").folderId)
            assertEquals(what, null, entry("d.txt").folderId)
        }
        check("after the moves")
        h.newProcess()
        h.unlock()
        check("after a restart")

        // Deleting a folder keeps what was in it.
        runBlocking { h.vault.deleteFolder(two.id) }
        assertEquals(null, entry("b.txt").folderId)
        assertAllHere("after deleting a folder", "a.txt", "b.txt", "c.txt", "d.txt")
        runBlocking { h.vault.moveToFolder(listOf(path("a.txt")), null) }
        assertEquals(null, entry("a.txt").folderId)
        for ((p, bytes) in before) assertTrue("the file itself was rewritten", File(p).readBytes().toList() == bytes)
    }

    @Test
    fun a_move_that_fails_leaves_the_file_where_it_was() {
        val folder = runBlocking { h.vault.createFolder("Real", VaultFolder.SECTION_DOCUMENTS) }
        runBlocking { h.vault.moveToFolder(listOf(path("a.txt")), folder.id) }

        assertTrue(runCatching { runBlocking { h.vault.moveToFolder(listOf(path("a.txt")), "no-such-folder") } }.isFailure)
        assertEquals(folder.id, entry("a.txt").folderId)

        h.vault.lock()
        assertTrue(runCatching { runBlocking { h.vault.moveToFolder(listOf(path("a.txt")), null) } }.exceptionOrNull() is IllegalStateException)
        h.unlock()
        assertEquals(folder.id, entry("a.txt").folderId)
        assertAllHere("after failed moves", "a.txt", "b.txt", "c.txt", "d.txt")
    }

    @Test
    fun a_damaged_or_missing_folder_index_loses_folders_but_never_files() {
        val index = File(h.mediaDir, ".folders")
        val folder = runBlocking { h.vault.createFolder("Trip", VaultFolder.SECTION_DOCUMENTS) }
        runBlocking { h.vault.moveToFolder(paths.values.toList(), folder.id) }
        val good = index.readBytes()

        val damages = mapOf(
            "cut short" to good.copyOf(good.size / 2),
            "empty" to ByteArray(0),
            "random bytes" to Samples.bytes(300),
            "a flipped bit" to good.copyOf().also { it[it.size - 3] = (it[it.size - 3].toInt() xor 1).toByte() },
        )
        for ((what, bytes) in damages) {
            index.writeBytes(bytes)
            h.newProcess()
            h.unlock()
            assertAllHere(what, "a.txt", "b.txt", "c.txt", "d.txt")
            assertTrue(what, h.list().all { it.folderId == null })
        }
        index.delete()
        h.newProcess()
        h.unlock()
        assertAllHere("missing", "a.txt", "b.txt", "c.txt", "d.txt")
        // Folders work again afterwards.
        val again = runBlocking { h.vault.createFolder("Again", VaultFolder.SECTION_DOCUMENTS) }
        runBlocking { h.vault.moveToFolder(listOf(path("d.txt")), again.id) }
        assertEquals(again.id, entry("d.txt").folderId)
    }

    @Test
    fun a_kill_while_the_index_or_a_name_is_replaced_keeps_the_old_one() {
        val folder = runBlocking { h.vault.createFolder("Trip", VaultFolder.SECTION_DOCUMENTS) }
        runBlocking { h.vault.moveToFolder(listOf(path("a.txt")), folder.id) }
        // What such a kill leaves: a temporary file, not yet renamed over the real one.
        val leftovers = listOf(".tmp-1234", ".tmp-abcd").map { File(h.mediaDir, it).apply { writeBytes(Samples.bytes(50)) } }

        h.newProcess()
        h.unlock()
        assertAllHere("after the kill", "a.txt", "b.txt", "c.txt", "d.txt")
        assertEquals(folder.id, entry("a.txt").folderId)
        assertEquals("a.txt", entry("a.txt").originalName)
        leftovers.forEach { assertFalse("${it.name} was not cleaned up", it.exists()) }
    }

    // ───────── Rename ─────────

    @Test
    fun renaming_changes_the_name_only() {
        assertTrue(runBlocking { h.vault.renameMedia(path("a.txt"), "Taxes 2026.txt") })
        assertEquals("Taxes 2026.txt", entry("a.txt").originalName)
        assertAllHere("after a rename", "a.txt", "b.txt", "c.txt", "d.txt")

        for (empty in listOf("", "   ", "\n\t")) assertFalse(runBlocking { h.vault.renameMedia(path("a.txt"), empty) })
        assertEquals("Taxes 2026.txt", entry("a.txt").originalName)

        // A name can't be given to a file that is gone, and doesn't bring one back.
        runBlocking { h.vault.deleteMedia(path("b.txt")) }
        assertFalse(runBlocking { h.vault.renameMedia(path("b.txt"), "ghost.txt") })
        assertAllHere("after renaming a deleted file", "a.txt", "c.txt", "d.txt")

        h.vault.lock()
        assertTrue(runCatching { runBlocking { h.vault.renameMedia(path("a.txt"), "x") } }.exceptionOrNull() is IllegalStateException)
        h.unlock()
        assertEquals("Taxes 2026.txt", entry("a.txt").originalName)
    }
}
