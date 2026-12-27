package app.hida.vault.ui.screens.viewer

import android.graphics.RectF
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Find in a PDF counts while the text is still being typed, as find in a text file does. */
class PdfFindTest {
    private val find = PdfFind()
    private val words = listOf("river", "stone", "river river")

    private fun hits(page: Int, text: String): List<List<RectF>> = List(words[page].windowed(text.length).count { it == text }) { emptyList() }

    @Test
    fun it_counts_every_match_and_goes_to_the_first() = runBlocking {
        val shown = ArrayList<Int>()
        assertEquals("Searching", find.status("river"))
        find.run("river", 3, ::hits) { shown += it }
        assertEquals("1 of 3", find.status("river"))
        assertEquals(listOf(0), shown)
        assertEquals(2, find.step(-1)?.page)
        assertEquals("3 of 3", find.status("river"))
        find.step(1)
        assertEquals("1 of 3", find.status("river"))
    }

    @Test
    fun it_says_no_matches_only_once_every_page_is_searched() = runBlocking {
        assertEquals("", find.status("l"))
        assertEquals("Searching", find.status("lake"))
        find.run("lake", 3, ::hits) {}
        assertEquals("No matches", find.status("lake"))
        assertEquals("Searching", find.status("lakes"))
        assertNull(find.step(1))
    }

    @Test
    fun the_next_letter_replaces_a_search_that_is_still_running() = runBlocking {
        val never = CompletableDeferred<Unit>()
        val first = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
            find.run("ri", 3, { page, text -> if (page == 2) never.await(); hits(page, text) }) {}
        }
        assertEquals("1 of 1+", find.status("ri"))
        first.cancelAndJoin()
        find.run("st", 3, ::hits) {}
        assertEquals("1 of 1", find.status("st"))
        assertEquals(1, find.current?.page)
    }
}
