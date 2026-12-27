package app.hida.vault.safety

import android.app.Application
import android.net.Uri
import app.hida.vault.core.MediaFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Adding files to the vault: what arrives is the whole file, the original is not touched, and an
 * import that breaks (the source goes away, the vault locks, the app is killed) leaves no broken
 * entry and harms nothing that was already there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ImportSafetyTest {
    private lateinit var h: VaultHarness
    private lateinit var source: FakeSource

    @Before
    fun setUp() {
        h = VaultHarness()
        source = FakeSource.install()
        h.setUp()
    }

    private fun import(uri: Uri): Result<MediaFile> = runBlocking { h.vault.importMedia(uri) }

    @Test
    fun a_picked_file_arrives_whole_under_its_name_and_the_original_is_not_touched() {
        val cases = listOf(
            Triple("empty.txt", ByteArray(0), "txt"),
            Triple("one.txt", Samples.text(1), "txt"),
            Triple("notes.txt", Samples.text(70_000), "txt"),
            // Exactly one encryption chunk, one byte either side, and several chunks.
            Triple("clip.mp4", Samples.mp4(256 * 1024 - 1), "mp4"),
            Triple("clip2.mp4", Samples.mp4(256 * 1024), "mp4"),
            Triple("clip3.mp4", Samples.mp4(256 * 1024 + 1), "mp4"),
            Triple("holiday.mp4", Samples.mp4(700_000), "mp4"),
            Triple("IMG_0042.jpg", Samples.jpeg(300_000), "jpg"),
            Triple("archive.bin", Samples.bytes(5_000), "bin"),
        )
        for ((name, bytes, ext) in cases) {
            val original = bytes.copyOf()
            val (uri, _) = source.add(name, bytes)
            val file = import(uri).getOrThrow()
            assertEquals(name, name, file.originalName)
            assertEquals(name, ext, file.ext)
            assertEquals("$name: size shown", bytes.size.toLong(), file.contentSize)
            assertBytes(name, original, h.plaintext(file.path))
            assertBytes("$name: the picked file itself", original, bytes)
            assertEquals("$name is directly in the vault folder", h.mediaDir.canonicalFile, File(file.path).canonicalFile.parentFile)
        }
        val listed = h.list()
        assertEquals(cases.size, listed.size)
        assertEquals(cases.map { it.first }.toSet(), listed.map { it.originalName }.toSet())
        assertTrue(listed.single { it.originalName == "holiday.mp4" }.isVideo)
        assertTrue(listed.single { it.originalName == "notes.txt" }.isDocument)
    }

    @Test
    fun nothing_readable_is_written_to_storage() {
        val secret = "MY-PASSPORT-NUMBER-X1234567 ".repeat(400).toByteArray()
        val (uri, _) = source.add("passport-scan-notes.txt", secret)
        import(uri).getOrThrow()
        val needle = "PASSPORT".toByteArray()
        val nameNeedle = "passport-scan".toByteArray()
        fun contains(hay: ByteArray, n: ByteArray): Boolean =
            (0..hay.size - n.size).any { i -> n.indices.all { hay[i + it] == n[it] } }
        val everything = (h.app.filesDir.walkTopDown() + h.app.cacheDir.walkTopDown()).filter { it.isFile }.toList()
        assertTrue(everything.any { it.parentFile == h.mediaDir && it.length() > secret.size })
        for (f in everything) {
            val bytes = f.readBytes()
            assertFalse("content readable in ${f.name}", contains(bytes, needle))
            assertFalse("file name readable in ${f.name}", contains(bytes, nameNeedle))
            assertFalse("file name used on disk: ${f.name}", f.name.contains("passport", ignoreCase = true))
        }
    }

    @Test
    fun a_source_that_breaks_partway_leaves_no_entry_and_harms_nothing() {
        val keep = Samples.mp4(400_000)
        val kept = import(source.add("keep.mp4", keep).first).getOrThrow()
        val before = h.filesOnDisk()

        val breaks = listOf(
            // While the first bytes are being looked at, mid-chunk, on a chunk edge, at the very end.
            Triple("a.mp4", Samples.mp4(700_000), 10L),
            Triple("b.mp4", Samples.mp4(700_000), 300_000L),
            Triple("c.mp4", Samples.mp4(700_000), 2L * 256 * 1024),
            Triple("d.mp4", Samples.mp4(700_000), 699_999L),
            // JPEGs take another path (read whole, to look for a motion photo).
            Triple("e.jpg", Samples.jpeg(300_000), 150_000L),
            Triple("f.txt", Samples.text(50_000), 49_999L),
        )
        for ((name, bytes, at) in breaks) {
            val (uri, item) = source.add(name, bytes)
            item.failAfter = at
            val result = import(uri)
            assertTrue("$name must be reported as failed", result.isFailure)
            assertEquals("$name left something in the vault folder", before, h.filesOnDisk())
        }
        assertEquals(listOf("keep.mp4"), h.list().map { it.originalName })
        assertBytes("the file that was already there", keep, h.plaintext(kept.path))

        // The same file imports fine once its source is whole again.
        val (uri, _) = source.add("b.mp4", breaks[1].second)
        assertTrue(import(uri).isSuccess)
        assertEquals(2, h.list().size)
    }

    @Test
    fun the_vault_locking_in_the_middle_of_an_import_leaves_no_half_file() {
        val kept = import(source.add("keep.txt", Samples.text(1000)).first).getOrThrow()
        val before = h.filesOnDisk()

        for ((name, bytes) in listOf("big.mp4" to Samples.mp4(900_000), "big.jpg" to Samples.jpeg(400_000))) {
            h.unlock()
            val (uri, item) = source.add(name, bytes)
            item.at = bytes.size / 2L
            item.onAt = { h.vault.lock() }
            val result = runCatching { import(uri) }
            assertFalse("$name must not be reported as added", result.getOrNull()?.isSuccess == true)
            assertFalse(h.vault.isVaultUnlocked())
            assertEquals("$name left something behind", before, h.filesOnDisk())
        }

        h.unlock()
        assertEquals(listOf("keep.txt"), h.list().map { it.originalName })
        assertBytes("the file that was already there", Samples.text(1000), h.plaintext(kept.path))
    }

    @Test
    fun nothing_can_be_added_while_the_vault_is_locked() {
        h.vault.lock()
        val (uri, item) = source.add("late.txt", Samples.text(100))
        try {
            import(uri)
            fail("An import into a locked vault must be refused")
        } catch (expected: IllegalStateException) {
        }
        assertEquals(0, item.opened)
        assertEquals(emptySet<String>(), h.filesOnDisk())
    }

    @Test
    fun only_picker_and_file_addresses_are_read() {
        for (address in listOf("https://example.com/a.jpg", "http://example.com/a.jpg", "ftp://example.com/a", "android.resource://app.hida.vault/1", "relative/path.jpg")) {
            assertTrue(address, import(Uri.parse(address)).isFailure)
        }
        // A picker address nothing answers for.
        assertTrue(import(Uri.parse("content://${FakeSource.AUTHORITY}/999")).isFailure)
        assertEquals(emptySet<String>(), h.filesOnDisk())
    }

    @Test
    fun a_hostile_file_name_cannot_place_a_file_outside_the_vault_folder() {
        val names = listOf("../../../databases/evil.db", "..\\..\\evil.exe", "a/b/c.jpg", "weird.j/../pg", ".hidden", "name.with.many.dots.TXT", "x.${"y".repeat(300)}", "\u202Egnp.exe", "")
        val outsideBefore = h.app.filesDir.walkTopDown().filter { it.isFile && it.parentFile != h.mediaDir }.map { it.path }.toSet()
        for (name in names) {
            val (uri, _) = source.add(name, Samples.text(64))
            val file = import(uri).getOrThrow()
            val onDisk = File(file.path)
            assertEquals("'$name' escaped", h.mediaDir.canonicalFile, onDisk.canonicalFile.parentFile)
            assertTrue("'$name' gave the file name ${onDisk.name}", Regex("[0-9a-f-]{36}\\.[a-z0-9]{1,10}").matches(onDisk.name))
            assertNotNull(h.list().firstOrNull { it.path == file.path })
        }
        val outsideAfter = h.app.filesDir.walkTopDown().filter { it.isFile && it.parentFile != h.mediaDir }.map { it.path }.toSet()
        assertEquals(outsideBefore, outsideAfter)
    }

    @Test
    fun a_file_cut_short_by_a_kill_does_not_take_the_rest_of_the_vault_down() {
        val good = Samples.mp4(600_000)
        val kept = import(source.add("good.mp4", good).first).getOrThrow()
        // What a kill in the middle of writing leaves: the start of an encrypted file.
        val whole = File(kept.path).readBytes()
        val broken = File(h.mediaDir, "11111111-2222-3333-4444-555555555555.mp4")
        broken.writeBytes(whole.copyOf(300_000))
        val headerOnly = File(h.mediaDir, "11111111-2222-3333-4444-666666666666.jpg")
        headerOnly.writeBytes(whole.copyOf(7))
        val zero = File(h.mediaDir, "11111111-2222-3333-4444-777777777777.txt")
        zero.writeBytes(ByteArray(0))

        h.newProcess()
        h.unlock()
        val listed = h.list()
        assertEquals("every entry is still listed", 4, listed.size)
        assertBytes("the whole file", good, h.plaintext(kept.path))
        // The broken ones can be removed like any other.
        runBlocking { h.vault.deleteMedia(listOf(broken.path, headerOnly.path, zero.path)) }
        assertEquals(listOf(kept.path), h.list().map { it.path })
    }

    @Test
    fun files_survive_lock_unlock_and_an_app_restart() {
        val contents = (1..5).associate { "file$it.mp4" to Samples.mp4(100_000 * it) }
        val paths = contents.mapValues { (name, bytes) -> import(source.add(name, bytes).first).getOrThrow().path }
        h.vault.lock()
        assertTrue(runCatching { h.list() }.isFailure)
        h.unlock()
        h.newProcess()
        assertFalse("a new process starts locked", h.vault.isVaultUnlocked())
        h.unlock()
        assertEquals(contents.keys, h.list().map { it.originalName }.toSet())
        for ((name, bytes) in contents) assertBytes(name, bytes, h.plaintext(paths.getValue(name)))
    }
}
