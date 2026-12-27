package app.hida.vault.ui.components

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.hida.vault.core.MediaFile
import app.hida.vault.disguise.IconAliasSwitcher
import app.hida.vault.disguise.LauncherDisguiseBranding
import app.hida.vault.ui.screens.gallery.NamedCard
import app.hida.vault.ui.screens.gallery.Thumb
import app.hida.vault.ui.screens.viewer.ViewerTopBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The same thing has the same size and place on every screen, and nothing covers a button. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w384dp-h832dp-xhdpi", fontScale = 1.15f)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Letters have their real widths.
class EvenSizesTest {
    @get:Rule
    val screen = createEmptyComposeRule()

    private fun show(content: @Composable () -> Unit, test: () -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(name)
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(name)).use { activity ->
            activity.onActivity { it.setContent { MaterialTheme { content() } } }
            screen.waitForIdle()
            test()
        }
    }

    /** Long enough for a message to be up, and not so long that it is gone again. */
    private fun settle() {
        repeat(20) {
            Snapshot.sendApplyNotifications()
            screen.mainClock.advanceTimeBy(50)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun file(name: String) = MediaFile(
        path = "/$name", name = name, originalName = name, ext = name.substringAfterLast('.'),
        isVideo = false, isAudio = false, isDocument = true, isMotionPhoto = false, lastModified = 0, size = 1,
    )

    @Test
    fun the_names_in_a_row_of_documents_stand_on_one_line() {
        show({
            Row {
                Box(Modifier.size(118.dp)) { NamedCard(file("Lease.pdf"), Thumb.Ready(Uri.parse("x:lease"))) }
                Box(Modifier.size(118.dp)) { NamedCard(file("Notes.txt"), Thumb.None) }
                Box(Modifier.size(118.dp)) { NamedCard(file("New.pdf"), Thumb.Loading) }
            }
        }) {
            val tops = listOf("Lease.pdf", "Notes.txt", "New.pdf").map { screen.onNodeWithText(it).getUnclippedBoundsInRoot().top }
            assertEquals(tops.toString(), 1, tops.distinct().size)
        }
    }

    @Test
    fun a_file_has_its_name_in_the_same_place_in_every_viewer() {
        show({
            Box {
                ViewerTopBar("Photo.jpg", onBack = {}, subtitle = "24 December")
                HidaTopBar("Lease.pdf", subtitle = "Page 1 of 3", onBack = {}, fileName = true)
            }
        }) {
            for ((photo, document) in listOf("Photo.jpg" to "Lease.pdf", "24 December" to "Page 1 of 3")) {
                val a = screen.onNodeWithText(photo).getUnclippedBoundsInRoot()
                val b = screen.onNodeWithText(document).getUnclippedBoundsInRoot()
                for ((x, y) in listOf(a.left to b.left, a.top to b.top, a.height to b.height)) {
                    assertEquals("$a, $b", x.value, y.value, 1f)
                }
            }
        }
    }

    @Test
    fun a_long_message_lifts_the_add_button_and_a_short_one_leaves_it() {
        val toaster = Toaster()
        var lift = Dp.Unspecified
        show({
            Box(Modifier.fillMaxSize()) {
                lift = toaster.lift(corner = 80.dp)
                ToastHost(toaster, 0.dp)
            }
        }) {
            assertEquals(0.dp, lift)
            screen.mainClock.autoAdvance = false
            toaster.show("Moved 5 files into the vault. 3 went to their own section")
            settle()
            assertTrue("$lift", lift > 56.dp)
            toaster.show("Saved")
            settle()
            assertEquals(0.dp, lift)
        }
    }

    @Test
    fun no_two_icons_on_the_app_icon_page_read_the_same() {
        val shown = IconAliasSwitcher.LAUNCHER_ALIASES.map {
            LauncherDisguiseBranding.displayNameForAlias(it) to LauncherDisguiseBranding.variantForAlias(it)
        }
        assertEquals(shown.size, shown.distinct().size)
    }
}
