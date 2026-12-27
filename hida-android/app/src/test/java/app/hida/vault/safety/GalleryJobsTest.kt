package app.hida.vault.safety

import android.app.Application
import android.os.Looper
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.nav.Route
import app.hida.vault.ui.screens.gallery.GalleryTab
import app.hida.vault.ui.screens.gallery.GalleryUiState
import app.hida.vault.ui.screens.gallery.importInto
import app.hida.vault.ui.screens.gallery.moveOut
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * What the gallery's buttons start: adding many files, moving many out, and delete with its Undo
 * window, including when something fails or the vault locks partway.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GalleryJobsTest {
    private lateinit var h: VaultHarness
    private lateinit var source: FakeSource
    private lateinit var outside: FakeOutside
    private lateinit var state: AppState

    @Before
    fun setUp() {
        h = VaultHarness()
        source = FakeSource.install()
        outside = FakeOutside.install()
        h.setUp()
        h.vault.lock()
        state = AppState(h.app).also { it.start() }
        state.handleUnlock(h.unlock())
    }

    private fun addDirectly(vararg names: String): List<String> = runBlocking {
        val paths = names.map { h.vault.importMedia(source.add(it, it.toByteArray() + Samples.text(3_000)).first).getOrThrow().path }
        state.reloadMedia()
        paths
    }

    private fun awaitJob(ui: GalleryUiState) = VaultHarness.awaitMain("the job to end") { ui.job == null }

    private fun names() = h.list().map { it.originalName }.toSet()

    private fun passTime(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    // ───────── Adding ─────────

    @Test
    fun one_bad_file_does_not_stop_the_others() {
        val good1 = source.add("1.txt", "1".toByteArray() + Samples.text(10)).first
        val (bad, item) = source.add("2.txt", Samples.text(50_000))
        item.failAfter = 20_000
        val good2 = source.add("3.txt", "3".toByteArray() + Samples.text(10)).first
        val ui = state.gallery
        state.importInto(listOf(good1, bad, good2), GalleryTab.Docs, null)
        awaitJob(ui)
        assertEquals(setOf("1.txt", "3.txt"), names())
        VaultHarness.awaitMain("the grid to show both") { state.media.map { it.originalName }.toSet() == setOf("1.txt", "3.txt") }
    }

    @Test
    fun a_lock_partway_keeps_the_finished_files_and_starts_no_more() {
        val first = source.add("1.txt", "1".toByteArray() + Samples.text(10)).first
        val (second, item2) = source.add("2.mp4", Samples.mp4(600_000))
        item2.at = 300_000
        item2.onAt = { h.vault.lock() }
        val (third, item3) = source.add("3.txt", "3".toByteArray() + Samples.text(10))
        val ui = state.gallery
        state.importInto(listOf(first, second, third), GalleryTab.Docs, null)
        awaitJob(ui)
        assertEquals("the third file was started in a locked vault", 0, item3.opened)
        h.unlock()
        assertEquals(setOf("1.txt"), names())
        assertEquals("traces of the second file", 1, h.filesOnDisk().count { !it.endsWith(".name") })
    }

    @Test
    fun a_second_job_waits_its_turn_instead_of_mixing_with_the_first() {
        // The first import is held open, or so small a file can be done before the next line runs.
        val go = CountDownLatch(1)
        val (a, itemA) = source.add("a.txt", "a".toByteArray() + Samples.text(10))
        itemA.at = 0
        itemA.onAt = { go.await(30, TimeUnit.SECONDS) }
        val (b, itemB) = source.add("b.txt", "b".toByteArray() + Samples.text(10))
        val ui = state.gallery
        state.importInto(listOf(a), GalleryTab.Docs, null)
        state.importInto(listOf(b), GalleryTab.Docs, null)
        state.moveOut(addDirectly("c.txt"))
        go.countDown()
        awaitJob(ui)
        assertEquals(0, itemB.opened)
        assertEquals(0, outside.rows.size)
        assertEquals(setOf("a.txt", "c.txt"), names())
    }

    // ───────── Moving out ─────────

    @Test
    fun a_failure_partway_through_moving_out_loses_nothing() {
        val paths = addDirectly("1.txt", "2.txt", "3.txt")
        // The disk fills up during the second file.
        outside.at = 0
        var files = 0
        outside.onAt = { if (++files == 2) outside.failAfter = 0 }
        val ui = state.gallery
        state.moveOut(paths)
        awaitJob(ui)
        val out = outside.visible.map { it.name!! }.toSet()
        assertEquals(setOf("1.txt"), out)
        assertEquals(setOf("2.txt", "3.txt"), names())
        assertEquals("the screen shows what is really there", names(), state.media.map { it.originalName }.toSet())
        assertEquals("half a file left outside", out, outside.remaining.map { it.name }.toSet())
    }

    @Test
    fun a_lock_partway_through_moving_out_loses_nothing() {
        val paths = addDirectly("1.txt", "2.txt", "3.txt")
        outside.at = 0
        var files = 0
        outside.onAt = { if (++files == 2) h.vault.lock() }
        val ui = state.gallery
        state.moveOut(paths)
        awaitJob(ui)
        h.unlock()
        val out = outside.visible.map { it.name }.toSet()
        assertEquals("every file is in exactly one place", setOf("1.txt", "2.txt", "3.txt"), out + names())
        assertTrue("a file is in both places", out.intersect(names()).isEmpty())
        assertEquals("nothing half-written outside", out, outside.remaining.map { it.name }.toSet())
    }

    // ───────── Delete and Undo ─────────

    @Test
    fun undo_brings_everything_back_and_nothing_is_deleted_later() {
        val paths = addDirectly("a.txt", "b.txt")
        state.gallery.deleteLater(state, paths.toSet())
        assertEquals(paths.toSet(), state.gallery.hidden)
        passTime(GalleryUiState.UNDO_WINDOW_MS - 500)
        assertTrue("deleted before the Undo window ended", paths.all { File(it).exists() })
        state.gallery.undoDelete()
        assertTrue(state.gallery.hidden.isEmpty())
        assertNull(state.gallery.pendingDelete)
        passTime(60_000)
        Thread.sleep(50)
        passTime(1)
        assertEquals(setOf("a.txt", "b.txt"), names())
    }

    @Test
    fun the_delete_happens_when_the_window_ends_and_takes_only_those_files() {
        val (a, b) = addDirectly("a.txt", "b.txt")
        state.gallery.deleteLater(state, setOf(a))
        passTime(GalleryUiState.UNDO_WINDOW_MS + 1)
        VaultHarness.awaitMain("the delete") { state.gallery.pendingDelete == null && state.gallery.hidden.isEmpty() }
        assertFalse(File(a).exists())
        assertTrue(File(b).exists())
        assertEquals(listOf(b), state.media.map { it.path })
    }

    @Test
    fun undo_after_a_second_delete_brings_back_only_the_second() {
        val (a, b, c) = addDirectly("a.txt", "b.txt", "c.txt")
        state.gallery.deleteLater(state, setOf(a))
        state.gallery.deleteLater(state, setOf(b))
        VaultHarness.awaitMain("the first delete") { !File(a).exists() }
        assertTrue(File(b).exists())
        state.gallery.undoDelete()
        passTime(60_000)
        Thread.sleep(50)
        passTime(1)
        assertEquals(setOf("b.txt", "c.txt"), names())
        assertTrue(File(c).exists())
    }

    @Test
    fun a_lock_inside_the_undo_window_still_deletes_only_the_chosen_file() {
        val (a, b) = addDirectly("a.txt", "b.txt")
        state.gallery.deleteLater(state, setOf(a))
        state.lock()
        assertEquals(Route.Unlock, state.route)
        passTime(GalleryUiState.UNDO_WINDOW_MS + 1)
        VaultHarness.awaitMain("the delete") { !File(a).exists() }
        h.unlock()
        assertEquals(setOf("b.txt"), names())
        assertTrue(File(b).exists())
    }

    @Test
    fun a_kill_inside_the_undo_window_keeps_the_file() {
        val (a, _) = addDirectly("a.txt", "b.txt")
        state.gallery.deleteLater(state, setOf(a))
        h.newProcess()
        h.unlock()
        assertEquals(setOf("a.txt", "b.txt"), names())
    }
}
