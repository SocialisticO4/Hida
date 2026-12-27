package app.hida.vault.ui.screens.viewer

import app.hida.vault.core.MediaFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SubtitleSidecarTest {

    private var counter = 0

    private fun entry(name: String?, ext: String, video: Boolean = false, document: Boolean = !video) = MediaFile(
        path = "/vault/${counter++}.$ext",
        name = "${counter}.$ext",
        originalName = name,
        ext = ext,
        isVideo = video,
        isAudio = false,
        isDocument = document,
        isMotionPhoto = false,
        lastModified = 0L,
        size = 1L,
    )

    private val film = entry("Holiday Film.mkv", "mkv", video = true)

    @Test
    fun same_name_with_or_without_a_language_belongs_to_the_video() {
        val plain = entry("Holiday Film.srt", "srt")
        val english = entry("holiday film.en.srt", "srt")
        val german = entry("Holiday Film.German.ass", "ass")
        val other = entry("Other Film.srt", "srt")
        val longer = entry("Holiday Film 2.srt", "srt")
        val notes = entry("Holiday Film.txt", "txt")

        val found = subtitleSidecars(film, listOf(film, plain, english, german, other, longer, notes), Locale.ENGLISH)

        assertEquals(listOf(english, plain, german).map { it.path }, found.map { it.file.path })
        assertEquals("en", found[0].language)
        assertEquals("English", found[0].label)
        assertNull(found[1].language)
        assertEquals("Holiday Film.srt", found[1].label)
        assertEquals("de", found[2].language)
        assertEquals(listOf(true, false, false), found.map { it.preferred })
    }

    @Test
    fun three_letter_codes_and_notes_are_understood() {
        val forced = entry("Holiday Film.eng.forced.srt", "srt")
        val sdh = entry("Holiday Film.en.sdh.vtt", "vtt")

        val found = subtitleSidecars(film, listOf(forced, sdh), Locale.ENGLISH)

        assertEquals(listOf(sdh, forced).map { it.path }, found.map { it.file.path })
        assertEquals("English (SDH)", found[0].label)
        assertTrue(found[0].preferred)
        assertEquals("en", found[1].language)
        assertTrue(found[1].forced)
        assertFalse(found[1].preferred)
    }

    @Test
    fun the_phone_language_comes_first() {
        val english = entry("Holiday Film.en.srt", "srt")
        val french = entry("Holiday Film.fr.srt", "srt")

        val found = subtitleSidecars(film, listOf(english, french), Locale.FRENCH)

        assertEquals(listOf("fr", "en"), found.map { it.language })
        assertTrue(found[0].preferred)
    }

    @Test
    fun nothing_without_names_or_for_non_subtitle_files() {
        val noName = entry(null, "srt")
        val picture = entry("Holiday Film.srt", "srt", video = true, document = false)
        assertTrue(subtitleSidecars(film, listOf(noName, picture), Locale.ENGLISH).isEmpty())

        // A video imported without its name keeps only a random one: nothing pairs with that.
        val nameless = film.copy(path = "/vault/x.mkv", name = "x.mkv", originalName = null)
        assertTrue(subtitleSidecars(nameless, listOf(entry("x.srt", "srt")), Locale.ENGLISH).isEmpty())
    }
}
