package app.hida.vault.ui.components

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The ripple and the motion blur: what they draw, that a page at rest costs nothing, and when a phone is let off. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w384dp-h832dp-xhdpi", sdk = [35])
class MotionEffectsTest {
    @get:Rule val screen = createEmptyComposeRule()

    @Test
    fun android_accepts_both_shaders() {
        assertTrue(waveWorks)
        assertTrue(motionBlurWorks)
    }

    @Test
    fun speed_follows_the_page_and_ends_at_nothing() {
        var speed = 0f
        repeat(10) { speed = nextSpeed(speed, way = 24f, ms = 8f) }
        assertEquals(3f, speed, 0.01f)
        var frames = 0
        while (speed != 0f) {
            speed = nextSpeed(speed, way = 0f, ms = 8f)
            frames++
        }
        assertTrue("sharp again after $frames frames", frames <= 8)
        assertEquals("a jump after a pause is not speed", 0f, nextSpeed(2f, way = 900f, ms = 400f), 0f)
    }

    @Test
    fun slow_pages_stay_readable_and_fast_ones_stay_whole() {
        val slow = streak(0.2f, strength = 1f, longest = 60f, readable = 12f)
        assertTrue("$slow px", slow in 0.5f..2f)
        assertTrue(streak(50f, strength = 2f, longest = 60f, readable = 12f) <= 60f)
        assertEquals(streak(1f, 1f, 60f, 12f), streak(-1f, 1f, 60f, 12f), 0f)
        assertEquals("a short streak takes few looks", 3, looks(3f, 10))
        for (density in listOf(1.5f, 2f, 2.6f, 3f, 3.5f, 4f)) {
            val longest = 20 * density / shorter(density, light = false)
            assertTrue("no gaps between the looks at $density", longest / (looks(longest, 10) - 1) < 3f)
        }
        assertEquals(10, looks(60f, 10))
        assertEquals(5, looks(60f, 5))
    }

    @Test
    fun a_phone_that_drops_frames_is_let_off_and_one_that_does_not_is_not() {
        val good = FrameTally()
        assertFalse((0 until 4_000).any { good.add(it % 12 == 0) })
        val bad = FrameTally()
        val after = generateSequence(0) { it + 1 }.first { bad.add(it % 5 == 0) }
        assertTrue("after $after frames", after <= 40)
        assertFalse("the count starts afresh", bad.add(true))
    }

    @Test
    fun only_frames_the_graphics_chip_missed_count() {
        fun ms(value: Double) = (value * 1_000_000).toLong()
        /** Frames [gap] ms apart on a display of 120 a second; true if any of them counts. */
        fun counts(gap: Double, took: Double, allowed: Double, gpu: Double, turn: Double = 8.33): Boolean {
            val watch = FrameWatch(ms(turn))
            return (1..20).any { watch.missed(ms(100 + it * gap), ms(took), ms(allowed), ms(gpu)) }
        }
        assertFalse("a chip that slows its clock and just makes it", counts(gap = 8.33, took = 12.0, allowed = 11.0, gpu = 8.2))
        assertTrue("one that does not make it", counts(gap = 16.66, took = 19.0, allowed = 11.0, gpu = 11.0))
        assertTrue("one that does not say", counts(gap = 16.66, took = 19.0, allowed = 11.0, gpu = 0.0))
        assertFalse("a display gone down to 60 a second", counts(gap = 16.66, took = 14.0, allowed = 19.0, gpu = 9.0))
        assertFalse("an app that was busy itself", counts(gap = 25.0, took = 24.0, allowed = 11.0, gpu = 3.0))
        val faster = FrameWatch(ms(16.66))
        for (at in 1..5) faster.missed(ms(at * 8.33), ms(8.0), ms(11.0), ms(5.0))
        assertTrue("a display that sped up under way", faster.missed(ms(7 * 8.33), ms(19.0), ms(11.0), ms(11.0)))
    }

    @Test
    fun a_wave_is_over_once_it_passed_the_farthest_corner() {
        assertEquals(500f, farthest(Size(300f, 400f), Offset.Zero), 0.01f)
        assertEquals(250f, farthest(Size(300f, 400f), Offset(150f, 200f)), 0.01f)
    }

    @Test
    fun the_blur_runs_only_while_the_page_moves() {
        lateinit var trail: Trail
        show {
            trail = Trail(rememberCoroutineScope())
            Box(Modifier.fillMaxSize().testTag("page").nestedScroll(trail.scrolling).verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().height(4_000.dp).background(Color.Gray))
            }
        }
        assertEquals(0f, trail.speed, 0f)
        screen.onNodeWithTag("page").performTouchInput {
            down(Offset(width / 2f, height * 0.8f))
            repeat(8) { moveBy(Offset(0f, -40f)) }
        }
        assertNotEquals("a page under a moving finger has speed", 0f, trail.speed)
        screen.mainClock.advanceTimeBy(500)
        assertEquals("and none under a resting one", 0f, trail.speed, 0f)
        screen.onNodeWithTag("page").performTouchInput { up() }
    }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = ComponentName(app, ComponentActivity::class.java)
        shadowOf(app.packageManager).addActivityIfNotPresent(name)
        screen.mainClock.autoAdvance = false
        ActivityScenario.launch<ComponentActivity>(Intent().setComponent(name)).onActivity { it.setContent { content() } }
        screen.mainClock.advanceTimeBy(500)
    }
}
