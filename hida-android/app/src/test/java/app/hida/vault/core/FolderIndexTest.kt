package app.hida.vault.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderIndexTest {

    @Test
    fun what_is_written_is_read_back_including_awkward_names() {
        val index = FolderIndex()
        val trips = VaultFolder("id-1", "Trips\t2026 \\ \"north\"\nline two", VaultFolder.SECTION_GALLERY, 1_700_000_000_000)
        val scans = VaultFolder("id-2", "Сканы 文書", VaultFolder.SECTION_DOCUMENTS, 5)
        index.folders[trips.id] = trips
        index.folders[scans.id] = scans
        index.members["a.jpg"] = "id-1"
        index.members["b.pdf"] = "id-2"

        val back = FolderIndex.decode(index.encode())
        assertEquals(listOf(trips, scans), back.folders.values.toList())
        assertEquals(mapOf("a.jpg" to "id-1", "b.pdf" to "id-2"), back.members)
    }

    @Test
    fun a_file_in_a_folder_that_no_longer_exists_is_at_the_root() {
        val index = FolderIndex()
        index.folders["keep"] = VaultFolder("keep", "Keep", VaultFolder.SECTION_AUDIO, 1)
        index.members["a.mp3"] = "keep"
        index.members["b.mp3"] = "gone"
        val back = FolderIndex.decode(index.encode())
        assertEquals(mapOf("a.mp3" to "keep"), back.members)
    }

    @Test
    fun garbage_and_unknown_lines_never_fail() {
        assertTrue(FolderIndex.decode(ByteArray(0)).folders.isEmpty())
        assertTrue(FolderIndex.decode(byteArrayOf(0, 1, 2, -1, -2)).folders.isEmpty())
        assertTrue(FolderIndex.decode("something else\nF\tx\tgallery\t1\tName\n".toByteArray()).folders.isEmpty())
        val newer = "HIDA-FOLDERS 2\nX\tfuture\tfield\nF\tx\tgallery\t1\tName\textra\nF\tshort\nM\tfile.jpg\tx\tmore\n\n"
        val back = FolderIndex.decode(newer.toByteArray())
        assertEquals("Name", back.folders["x"]?.name)
        assertEquals("x", back.members["file.jpg"])
    }

    @Test
    fun names_are_cleaned_to_one_safe_line() {
        assertEquals("a b c", FolderIndex.cleanName("  a/b\\c \n"))
        assertEquals("", FolderIndex.cleanName(" \t\n "))
        assertEquals(VaultFolder.NAME_MAX_LENGTH, FolderIndex.cleanName("x".repeat(500)).length)
    }
}
