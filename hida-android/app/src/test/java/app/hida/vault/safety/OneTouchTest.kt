package app.hida.vault.safety

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.HapticFeedbackConstants.LONG_PRESS
import android.view.HapticFeedbackConstants.VIRTUAL_KEY
import android.view.ViewGroup
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import app.hida.vault.MainActivity
import app.hida.vault.core.AppearanceKey
import app.hida.vault.core.VaultFolder
import app.hida.vault.ui.theme.TouchFeedback
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowViewGroup

/**
 * One touch, one vibration, in the real app. A second one starts within a millisecond and cuts the first off, so locking
 * the vault felt weaker than any ordinary button.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-420dpi", shadows = [FeelingView::class])
class OneTouchTest {
    @get:Rule
    val screen = createEmptyComposeRule()

    private lateinit var h: VaultHarness

    @Before
    fun setUp() {
        h = VaultHarness()
        h.setUp()
        val source = FakeSource.install()
        runBlocking {
            // Not the same bytes: the vault keeps one of two files that are alike.
            for ((name, size) in listOf("one.txt" to 300, "two.txt" to 400)) h.vault.importMedia(source.add(name, Samples.text(size)).first).getOrThrow()
            h.vault.createFolder("Papers", VaultFolder.SECTION_DOCUMENTS)
        }
        h.vault.lock()
        screen.mainClock.autoAdvance = false
        FeelingView.felt.clear()
    }

    private fun pass(ms: Long) {
        repeat((ms / 50).toInt()) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idle()
            h.advance(50)
            screen.mainClock.advanceTimeBy(50)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for: $what")
            pass(50)
            Thread.sleep(5)
        }
    }

    private fun open() {
        for (digit in VaultHarness.PIN) {
            screen.onNodeWithContentDescription(digit.toString()).performClick()
            pass(50)
        }
        screen.onNodeWithContentDescription("equals").performClick()
        waitFor("the vault to open") { h.prefs.isVaultUnlockedRouteActive() }
        pass(1_000)
    }

    private fun node(name: String) = screen.onAllNodes((hasText(name) or hasContentDescription(name)) and hasClickAction()).onFirst()

    /** What the phone was asked to play for [touch], all of it. */
    private fun felt(touch: () -> Unit): List<Int> {
        FeelingView.felt.clear()
        touch()
        pass(1_000)
        return FeelingView.felt.toList()
    }

    private fun tap(name: String) = felt { node(name).performSemanticsAction(SemanticsActions.OnClick) }

    private fun hold(name: String) = felt { node(name).performTouchInput { longClick() } }

    private fun start(steps: () -> Unit) = ActivityScenario.launch<MainActivity>(Intent(h.app, MainActivity::class.java)).use {
        pass(500)
        steps()
    }

    @Test
    fun holding_the_formula() = start {
        for (key in listOf("1", "2", "plus", "3")) screen.onNodeWithContentDescription(key).performClick()
        pass(500)
        assertEquals("holding the formula", listOf(LONG_PRESS), felt { screen.onNodeWithContentDescription("12 plus 3", substring = true).performTouchInput { longClick() } })
    }

    @Test
    fun holding_a_folder() = start {
        open()
        tap("Document")
        waitFor("the list") { screen.onAllNodes(hasText("one.txt")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("holding a folder's row", listOf(LONG_PRESS), hold("Papers"))
    }

    @Test
    fun locking_is_stronger_than_an_ordinary_button() = start {
        open()
        assertEquals("an ordinary button", listOf(VIRTUAL_KEY), tap("Settings"))
        assertEquals("Lock now", listOf(LONG_PRESS), tap("Lock now"))
        screen.onNodeWithContentDescription("all clear").performClick()
        open()
        assertEquals("the lock icon", listOf(LONG_PRESS), tap("Lock the vault"))
    }

    @Test
    fun deleting() = start {
        open()
        tap("Document")
        waitFor("the list") { screen.onAllNodes(hasText("one.txt")).fetchSemanticsNodes().isNotEmpty() }
        tap("two.txt")
        waitFor("the document") { screen.onAllNodes(hasContentDescription("More options")).fetchSemanticsNodes().isNotEmpty() }
        tap("More options")
        assertEquals("Delete in a file's menu", listOf(LONG_PRESS), tap("Delete"))
        assertEquals("holding a file", listOf(LONG_PRESS), hold("one.txt"))
        assertEquals("Delete on what is selected", listOf(LONG_PRESS), tap("Delete"))
    }
}

/** Keeps every effect a view is asked for; Robolectric's own keeps only the last. */
@Implements(ViewGroup::class)
class FeelingView : ShadowViewGroup() {
    @Implementation
    override fun performHapticFeedback(type: Int): Boolean {
        felt += type
        return super.performHapticFeedback(type)
    }

    companion object {
        val felt = mutableListOf<Int>()
    }
}
