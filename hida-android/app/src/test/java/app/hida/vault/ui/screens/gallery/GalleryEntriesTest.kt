package app.hida.vault.ui.screens.gallery

import app.hida.vault.core.MediaFile
import app.hida.vault.core.VaultFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class GalleryEntriesTest {

    private val today = LocalDate.of(2026, 12, 5)

    private fun noon(day: LocalDate): Long = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun file(name: String, day: LocalDate = today, size: Long = 1L, folder: String? = null) = MediaFile(
        path = "/vault/$name",
        name = "$name.bin",
        originalName = name,
        ext = "jpg",
        isVideo = false,
        isAudio = false,
        isDocument = false,
        isMotionPhoto = false,
        lastModified = noon(day),
        size = size,
        folderId = folder,
    )

    private fun card(name: String) = FolderCard(VaultFolder("id-$name", name, VaultFolder.SECTION_DOCUMENTS, 0L), count = 0, cover = null)

    @Test
    fun photos_by_date_sit_under_their_day() {
        val a = file("a", today)
        val b = file("b", today.minusDays(1))
        val c = file("c", today.minusDays(1))
        val d = file("d", today.minusYears(1))

        val entries = buildEntries(listOf(d, b, a, c), emptyList(), SortOrder.Newest, byDay = true, foldersPerRow = 2, today = today)

        val days = entries.filterIsInstance<DayEntry>()
        assertEquals(listOf("Today", "Yesterday"), days.take(2).map { it.label })
        assertTrue(days[2].label.contains(today.minusYears(1).year.toString()))
        assertEquals(listOf(listOf(a.path), listOf(b.path, c.path).sorted(), listOf(d.path)), days.map { it.paths.sorted() })
        // Every file follows its own day heading.
        assertEquals(4, entries.count { it is FileEntry })
        assertTrue(entries.first() is DayEntry)
    }

    @Test
    fun folders_come_first_in_rows_then_files_under_their_own_title() {
        val cards = listOf(card("One"), card("Two"), card("Three"))
        val entries = buildEntries(listOf(file("z"), file("y")), cards, SortOrder.NameAz, byDay = false, foldersPerRow = 2, today = today)

        assertEquals("Folders", (entries[0] as TitleEntry).text)
        val rows = entries.filterIsInstance<FolderRowEntry>()
        assertEquals(listOf(2, 1), rows.map { it.cards.size })
        assertEquals(2, rows.last().perRow)
        assertEquals("Files", (entries[3] as TitleEntry).text)
        assertEquals(listOf("y", "z"), entries.drop(4).map { (it as FileEntry).file.originalName })
    }

    @Test
    fun in_a_low_window_no_title_takes_the_room_of_a_picture() {
        val entries = buildEntries(listOf(file("z")), listOf(card("One")), SortOrder.NameAz, byDay = false, foldersPerRow = 4, titles = false, today = today)
        assertEquals(listOf(FolderRowEntry::class, FileEntry::class), entries.map { it::class })
    }

    @Test
    fun only_folders_and_no_files_has_no_files_title() {
        val entries = buildEntries(emptyList(), listOf(card("Only")), SortOrder.Newest, byDay = false, foldersPerRow = 3, today = today)
        assertEquals(2, entries.size)
        assertTrue(entries.none { it is TitleEntry && it.text == "Files" })
    }

    @Test
    fun sort_orders() {
        val small = file("Banana", today.minusDays(2), size = 10)
        val big = file("apple", today.minusDays(1), size = 30)
        val mid = file("Cherry", today, size = 20)
        val all = listOf(small, big, mid)
        fun names(order: SortOrder) = order.sort(all).map { it.originalName }

        assertEquals(listOf("Cherry", "apple", "Banana"), names(SortOrder.Newest))
        assertEquals(listOf("Banana", "apple", "Cherry"), names(SortOrder.Oldest))
        assertEquals(listOf("apple", "Banana", "Cherry"), names(SortOrder.NameAz))
        assertEquals(listOf("Cherry", "Banana", "apple"), names(SortOrder.NameZa))
        assertEquals(listOf("apple", "Cherry", "Banana"), names(SortOrder.Largest))
        assertEquals(listOf("Banana", "Cherry", "apple"), names(SortOrder.Smallest))
    }

    @Test
    fun name_sorts_have_no_day_headings() {
        val entries = buildEntries(listOf(file("a"), file("b", today.minusDays(3))), emptyList(), SortOrder.NameAz, byDay = true, foldersPerRow = 2, today = today)
        assertTrue(entries.all { it is FileEntry })
    }

    @Test
    fun counts_read_naturally() {
        assertEquals("1 item", countLabel(1))
        assertEquals("0 items", countLabel(0))
        assertEquals("3 folders", countLabel(3, "folder", "folders"))
    }
}
