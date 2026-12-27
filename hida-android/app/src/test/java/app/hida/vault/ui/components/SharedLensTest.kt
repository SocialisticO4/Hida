package app.hida.vault.ui.components

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import android.content.Intent
import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Gallery and Settings each draw the bottom bar and are both on screen while one fades into the other. There must be
 * one highlight between them, and it must arrive although the bar it was tapped on goes away while it is moving.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w384dp-h832dp")
class SharedLensTest {
    @get:Rule val screen = createEmptyComposeRule()

    private val items = listOf("Gallery", "Audio", "Document", "Settings").map { NavItem(it, HidaIcons.NavAudio) }
    private var gallery by mutableStateOf(true)
    private var settings by mutableStateOf(false)
    private lateinit var motion: BarMotion

    @Test
    fun two_bars_have_one_highlight_and_it_arrives() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(name)
        screen.mainClock.autoAdvance = false
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(name)).use { activity ->
            activity.onActivity {
                it.setContent {
                    motion = rememberBarMotion(Unit)
                    CompositionLocalProvider(LocalBarMotion provides motion) {
                        Box {
                            if (gallery) FloatingNavBar(items, current = 0, onSelect = { settings = true })
                            if (settings) FloatingNavBar(items, current = 3, onSelect = {})
                        }
                    }
                }
            }
            screen.mainClock.advanceTimeBy(500)
            val lens = motion.lens!!
            assertEquals(0f, lens.position.value, 0f)

            screen.onNodeWithContentDescription("Settings").performClick()
            screen.mainClock.advanceTimeBy(100)
            val underway = lens.position.value
            assertTrue("both pages are up and the highlight is moving: $underway", settings && underway > 0f && underway < 3f)
            assertSame("the second bar shows the same highlight", lens, motion.lens)

            gallery = false
            screen.mainClock.advanceTimeBy(1_500)
            assertSame(lens, motion.lens)
            assertEquals("it came to rest on Settings", 3f, lens.position.value, 0.01f)
        }
    }
}
