package app.hida.vault.safety

import android.app.Application
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.withKeyDown
import androidx.test.core.app.ActivityScenario
import app.hida.vault.MainActivity
import app.hida.vault.core.VaultMediaRegistry
import app.hida.vault.ui.components.MAX_COPY_CHARS
import app.hida.vault.ui.components.SelectableText
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.nav.LocalApp
import java.io.File
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

/**
 * Two things done with a finger in the open vault, on the real screens: a sideways swipe changes the section without
 * taking a touch from the page's other gestures, and text can be selected and copied, marked as sensitive.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class SwipeAndCopyTest {
    @get:Rule
    val screen = createEmptyComposeRule()

    private lateinit var h: VaultHarness
    private lateinit var source: FakeSource

    @Before
    fun setUp() {
        h = VaultHarness()
        h.setUp()
        source = FakeSource.install()
        serveVaultFiles()
        screen.mainClock.autoAdvance = false
    }

    /** Robolectric has no proxy descriptors, which the vault's own provider reads its files through. */
    private fun serveVaultFiles() {
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                val plain = File.createTempFile("plain", null)
                plain.writeBytes(h.plaintext(VaultMediaRegistry.lookup(uri)!!.file.path))
                return ParcelFileDescriptor.open(plain, ParcelFileDescriptor.MODE_READ_ONLY).also { plain.delete() }
            }
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = null
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
        }
        val name = VaultMediaRegistry.authority(h.app)
        provider.attachInfo(h.app, ProviderInfo().apply { authority = name })
        ShadowContentResolver.registerProviderInternal(name, provider)
    }

    private fun add(name: String, bytes: ByteArray) {
        runBlocking { h.vault.importMedia(source.add(name, bytes).first).getOrThrow() }
    }

    private fun pass(ms: Long) {
        var left = ms
        while (left > 0) {
            h.advance(50)
            screen.mainClock.advanceTimeBy(50)
            shadowOf(Looper.getMainLooper()).idle()
            left -= 50
        }
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!done()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for: $what")
            pass(50)
            Thread.sleep(5)
        }
    }

    private lateinit var app: ActivityScenario<MainActivity>

    private fun pressBack() {
        app.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        pass(1_000)
    }

    private fun inVault(steps: () -> Unit) {
        h.vault.lock()
        ActivityScenario.launch<MainActivity>(Intent(h.app, MainActivity::class.java)).use {
            app = it
            pass(500)
            for (digit in VaultHarness.PIN) {
                screen.onNodeWithContentDescription(digit.toString()).performClick()
                pass(50)
            }
            screen.onNodeWithContentDescription("equals").performClick()
            waitFor("the vault to open") { h.vault.isVaultUnlocked() && h.prefs.isVaultUnlockedRouteActive() }
            pass(1_000)
            steps()
        }
    }

    // ───────── Swiping between the sections ─────────

    /** The place the bottom bar marks as open. */
    private fun place(): String =
        screen.onAllNodes(isSelected()).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() }
            .single { it in setOf("Gallery", "Audio", "Document", "Settings") }

    /** The same touches on the whole screen, as a finger makes them. */
    private fun touch(gesture: TouchInjectionScope.() -> Unit) {
        screen.onAllNodes(isRoot()).onFirst().performTouchInput(gesture)
        pass(1_000)
    }

    private fun TouchInjectionScope.drag(from: Offset, by: Offset, steps: Int = 12) {
        down(from)
        repeat(steps) { moveBy(by / steps.toFloat(), 16) }
        up()
    }

    private fun swipeLeft() = touch { drag(Offset(width * 0.8f, height * 0.5f), Offset(-width * 0.5f, 0f)) }
    private fun swipeRight() = touch { drag(Offset(width * 0.3f, height * 0.5f), Offset(width * 0.5f, 0f)) }

    @Test
    fun swiping_goes_through_the_sections_in_the_bars_order_and_stops_at_its_ends() = inVault {
        assertEquals("Gallery", place())
        swipeRight()
        assertEquals("nothing before it", "Gallery", place())
        for (next in listOf("Audio", "Document", "Settings", "Settings")) {
            swipeLeft()
            assertEquals(next, place())
        }
        for (previous in listOf("Document", "Audio", "Gallery", "Gallery")) {
            swipeRight()
            assertEquals(previous, place())
        }
    }

    @Test
    fun a_short_drag_and_a_slanted_one_stay() = inVault {
        touch { drag(Offset(width * 0.6f, height * 0.5f), Offset(-120f, 0f), steps = 30) }
        assertEquals("a short, slow drag", "Gallery", place())
        touch { drag(Offset(width * 0.8f, height * 0.3f), Offset(-width * 0.4f, width * 0.4f)) }
        assertEquals("a slanted drag", "Gallery", place())
    }

    private fun addPhotos(count: Int) = repeat(count) { add("photo$it.jpg", Samples.jpeg(2_000)) }

    private fun tiles(): Int = screen.onAllNodes(hasContentDescription("photo", substring = true, ignoreCase = true)).fetchSemanticsNodes().size

    @Test
    fun scrolling_the_pictures_with_a_drifting_finger_scrolls_and_stays() {
        addPhotos(60)
        inVault {
            waitFor("the pictures") { tiles() > 0 }
            val list = screen.onNode(hasScrollToIndexAction())
            fun position() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            val before = position()
            touch { drag(Offset(width * 0.7f, height * 0.7f), Offset(-width * 0.25f, -height * 0.4f)) }
            assertTrue("the list did not scroll", position() > before)
            assertEquals("Gallery", place())
        }
    }

    @Test
    fun two_fingers_change_the_size_of_the_pictures_and_stay() {
        addPhotos(12)
        inVault {
            waitFor("the pictures") { tiles() > 0 }
            fun tileWidth() = screen.onAllNodes(hasContentDescription("photo", substring = true, ignoreCase = true)).onFirst().fetchSemanticsNode().size.width
            val before = tileWidth()
            touch {
                // Apart sideways, the way that looks most like a swipe.
                val y = height * 0.4f
                down(0, Offset(width * 0.45f, y))
                down(1, Offset(width * 0.55f, y))
                repeat(12) {
                    updatePointerBy(0, Offset(-width * 0.02f, 0f))
                    updatePointerBy(1, Offset(width * 0.02f, 0f))
                    move(16)
                }
                up(0)
                up(1)
            }
            assertTrue("the pictures did not grow", tileWidth() > before)
            assertEquals("Gallery", place())
        }
    }

    @Test
    fun a_long_press_that_sweeps_sideways_chooses_files_and_stays() {
        addPhotos(12)
        inVault {
            waitFor("the pictures") { tiles() > 0 }
            // Away and back first: the places of the pictures must be the ones after the page has glided in.
            swipeLeft()
            assertEquals("Audio", place())
            swipeRight()
            assertEquals("Gallery", place())
            waitFor("the pictures") { tiles() > 0 }
            val row = screen.onAllNodes(hasContentDescription("photo", substring = true, ignoreCase = true)).fetchSemanticsNodes().map { it.boundsInRoot }
            val first = row.minWith(compareBy({ it.top }, { it.left }))
            val last = row.filter { it.top == first.top }.maxBy { it.left }
            val across = row.count { it.top == first.top }
            assertTrue("one picture to a row", across > 1)
            touch {
                down(first.center)
                advanceEventTime(700)
                move()
                repeat(12) { moveBy((last.center - first.center) / 12f, 16) }
                up()
            }
            screen.onNodeWithText("$across selected").assertExists()
            swipeLeft()
            screen.onNodeWithText("$across selected").assertExists()
        }
    }

    @Test
    fun a_search_is_not_swiped_away() {
        addPhotos(3)
        inVault {
            waitFor("the pictures") { tiles() > 0 }
            screen.onNodeWithContentDescription("Search").performClick()
            pass(1_000)
            touch { drag(Offset(width * 0.8f, height * 0.35f), Offset(-width * 0.5f, 0f)) }
            screen.onNodeWithContentDescription("Close search").assertExists()
        }
    }

    @Test
    fun a_finger_on_the_bottom_bar_moves_only_its_lens() = inVault {
        val gallery = screen.onNodeWithContentDescription("Gallery").fetchSemanticsNode().boundsInRoot
        val audio = screen.onNodeWithContentDescription("Audio").fetchSemanticsNode().boundsInRoot
        // To the right: as a swipe on the page this would go the other way, and from Gallery nowhere.
        touch { drag(gallery.center, audio.center - gallery.center, steps = 30) }
        assertEquals("Audio", place())
        touch { drag(audio.center, gallery.center - audio.center, steps = 30) }
        assertEquals("Gallery", place())
    }

    @Test
    fun a_swipe_the_system_takes_over_changes_nothing() = inVault {
        touch {
            down(Offset(width * 0.8f, height * 0.5f))
            repeat(12) { moveBy(Offset(-width * 0.04f, 0f), 16) }
            cancel()
        }
        assertEquals("Gallery", place())
    }

    // ───────── Selecting and copying text ─────────

    private val clipboard get() = h.app.getSystemService(ClipboardManager::class.java)
    private fun copied(): String? = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
    private fun assertSensitive() {
        assertTrue("not marked as sensitive", clipboard.primaryClipDescription!!.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
        assertEquals("the label must say nothing", "", clipboard.primaryClipDescription!!.label.toString())
    }

    private fun openDocument(name: String, line: String) {
        screen.onNodeWithContentDescription("Document").performClick()
        waitFor("the document in the list") { screen.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText(name).performClick()
        waitFor("the text") { screen.onAllNodesWithText(line).fetchSemanticsNodes().isNotEmpty() }
        pass(500)
    }

    private fun SemanticsNodeInteraction.holdFirstWord() {
        performTouchInput { longClick(Offset(12f, height / 2f), durationMillis = 800) }
        pass(500)
    }

    private fun pressCopyKeys() {
        screen.onAllNodes(isRoot()).onFirst().performKeyInput { withKeyDown(Key.CtrlLeft) { keyDown(Key.C); keyUp(Key.C) } }
        pass(300)
    }

    @Test
    fun a_word_held_in_a_document_can_be_copied_and_back_lets_go_of_it() {
        add("notes.txt", "Locker code\nis 4471 today".toByteArray())
        inVault {
            openDocument("notes.txt", "Locker code")
            screen.onNodeWithText("Locker code").holdFirstWord()
            pressCopyKeys()
            assertEquals("Locker", copied())
            assertSensitive()
            clipboard.clearPrimaryClip()
            pressBack()
            pressCopyKeys()
            assertNull("still selected after Back", copied())
            screen.onNodeWithText("Locker code").assertExists()
            pressBack()
            screen.onNodeWithText("Locker code").assertDoesNotExist()
        }
    }

    @Test
    fun a_selection_scrolled_out_of_sight_is_still_copied() {
        add("notes.txt", ("Locker code\n" + (1..300).joinToString("\n") { "line $it" }).toByteArray())
        inVault {
            openDocument("notes.txt", "Locker code")
            screen.onNodeWithText("Locker code").holdFirstWord()
            screen.onNode(hasScrollToIndexAction()).performScrollToIndex(250)
            pass(500)
            screen.onNodeWithText("line 251").assertExists()
            pressCopyKeys()
            assertEquals("Locker", copied())
        }
    }

    @Test
    fun copy_all_takes_the_whole_document_with_its_own_line_breaks_only() {
        val long = "x".repeat(4_500) + "end"
        val text = "first\n\n$long\n" + (1..3_000).joinToString("\n") { "line $it" }
        add("notes.txt", text.toByteArray())
        inVault {
            openDocument("notes.txt", "first")
            screen.onNodeWithContentDescription("More options").performClick()
            pass(500)
            screen.onNodeWithText("Copy all").performClick()
            waitFor("the copy") { copied() != null }
            assertEquals(text, copied())
            assertSensitive()
        }
    }

    @Test
    fun a_document_too_long_for_the_clipboard_says_so() {
        add("big.txt", ("first\n" + "a line of text\n".repeat(MAX_COPY_CHARS / 10)).toByteArray())
        inVault {
            openDocument("big.txt", "first")
            screen.onNodeWithContentDescription("More options").performClick()
            pass(500)
            screen.onNodeWithText("Copy all").performClick()
            waitFor("the message") { screen.onAllNodesWithText("Too long to copy", substring = true).fetchSemanticsNodes().isNotEmpty() }
            assertNull(copied())
        }
    }

    @Test
    fun a_value_on_the_details_page_can_be_copied() {
        add("notes.txt", "hello".toByteArray())
        inVault {
            openDocument("notes.txt", "hello")
            screen.onNodeWithContentDescription("More options").performClick()
            pass(500)
            screen.onNodeWithText("Details").performClick()
            pass(1_500)
            val name = screen.onNode(hasText("Name") and hasText("notes.txt"))
            val copy = name.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Copy" }
            screen.runOnUiThread { copy.action() }
            assertEquals("notes.txt", copied())
            assertSensitive()
        }
    }

    /** What the menu over a selection offers. Other apps' entries would hand them vault text. */
    @Test
    fun the_menu_over_a_selection_holds_copy_and_select_all_and_nothing_else() {
        val name = ComponentName(h.app, ComponentActivity::class.java)
        shadowOf(h.app.packageManager).addActivityIfNotPresent(name)
        var menu: TextContextMenuDataProvider? = null
        val toolbar = object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                menu = dataProvider
                awaitCancellation()
            }
        }
        fun items() = menu!!.data().components.filterIsInstance<TextContextMenuItem>()
        val session = object : TextContextMenuSession {
            override fun close() = Unit
        }
        var all = 0
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(name)).use { activity ->
            for (whole in listOf(false, true)) {
                menu = null
                activity.onActivity {
                    it.setContent {
                        CompositionLocalProvider(LocalApp provides AppState(it), LocalTextContextMenuToolbarProvider provides toolbar) {
                            SelectableText(onCopyAll = if (whole) ({ all++ }) else null) { Text("Locker code") }
                        }
                    }
                }
                pass(500)
                screen.onNodeWithText("Locker code").holdFirstWord()
                waitFor("the menu") { menu != null }
                assertEquals(listOf("Copy", if (whole) "Copy all" else "Select all"), items().map { it.label })
                screen.runOnUiThread { items().last().run { onClick(session) } }
                pass(300)
                if (whole) assertEquals(1, all)
                else {
                    screen.runOnUiThread { items().first().run { onClick(session) } }
                    pass(300)
                    assertEquals("Locker code", copied())
                }
            }
        }
    }
}
