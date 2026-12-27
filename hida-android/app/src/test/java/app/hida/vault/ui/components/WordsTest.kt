package app.hida.vault.ui.components

import app.hida.vault.ui.screens.gallery.moveOutBody
import app.hida.vault.ui.screens.gallery.moveOutTitle
import app.hida.vault.ui.theme.tabularDigits
import app.hida.vault.core.MediaFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What Hida says, and for how long. */
class WordsTest {
    private fun file(name: String) = MediaFile(
        path = name, name = name, originalName = name, ext = name.substringAfterLast('.'), isVideo = false, isAudio = false, isDocument = true,
        isMotionPhoto = false, lastModified = 0, size = 1, folderId = null,
    )

    @Test fun aMessageStaysLongEnoughToRead() {
        assertEquals(4_000L, toastMillis("Folder created"))
        assertTrue(toastMillis("x".repeat(80)) > 6_000L)
        assertEquals("but never for good", 10_000L, toastMillis("x".repeat(400)))
    }

    @Test fun movingOutNamesTheFileOrCountsThem() {
        assertEquals("Move “Lease.pdf” out?", moveOutTitle(listOf(file("Lease.pdf"))))
        assertEquals("Move 2 items out?", moveOutTitle(listOf(file("a.pdf"), file("b.pdf"))))
    }

    @Test fun aLongNameKeepsItsExtension() {
        val title = moveOutTitle(listOf(file("Quarterly planning notes from the mountains, final version 2.pdf")))
        assertTrue(title, title.endsWith("version 2.pdf” out?"))
        assertTrue(title, title.length < 45)
    }

    @Test fun oneFileIsNeverCalledThem() {
        for (choosesFolder in listOf(true, false)) {
            val one = moveOutBody(1, choosesFolder)
            assertFalse(one, Regex("\\b(they|them)\\b", RegexOption.IGNORE_CASE).containsMatchIn(one))
            assertFalse(moveOutBody(2, choosesFolder), Regex("\\bit\\b", RegexOption.IGNORE_CASE).containsMatchIn(moveOutBody(2, choosesFolder)))
        }
    }

    @Test fun onlyTheDigitsAreSetToOneWidth() {
        val text = tabularDigits("Moving in 12 of 40")
        assertEquals(listOf("12", "40"), text.spanStyles.map { text.text.substring(it.start, it.end) })
    }

    /** Straight ones beside the curly quotes look like a slip of the keyboard. */
    @Test fun apostrophesAreCurlyInEveryTextOfTheVault() {
        val straight = Regex("\"[^\"]*[A-Za-z}]'(s|t|re|ll|ve|d)\\b[^\"]*\"")
        val found = File("src/main/java/app/hida/vault/ui").walk().filter { it.extension == "kt" }.flatMap { source ->
            source.readLines().filter { !it.trimStart().startsWith("*") && !it.trimStart().startsWith("/") }
                .mapNotNull { straight.find(it)?.value }.map { "${source.name}: $it" }
        }.toList()
        assertEquals(emptyList<String>(), found)
    }
}
