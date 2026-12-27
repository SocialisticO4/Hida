package app.hida.vault.ui.theme

import android.app.Activity
import android.app.Application
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowVibrator
import java.time.Duration

/** Settings > Appearance > Vibration: Off is silent, On is the phone's own, Stronger is longer and fuller than the phone's own. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HapticsTest {
    private lateinit var view: View
    private lateinit var motor: ShadowVibrator

    @Before
    fun setUp() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        view = View(activity).also(activity::setContentView)
        motor = shadowOf(activity.getSystemService(VibratorManager::class.java).defaultVibrator)
        ShadowVibrator.reset()
    }

    private val every = listOf<Pair<String, Haptics.() -> Unit>>(
        "press" to { press() }, "key" to { key() }, "select" to { select() }, "confirm" to { confirm() },
        "error" to { error() }, "heavy" to { heavy() }, "settle" to { settle() }, "glide" to { glide() },
    )

    private fun viewEffect() = shadowOf(view).lastHapticFeedbackPerformed()

    @Test
    fun off_is_silent_for_every_kind_of_touch() {
        for ((name, play) in every) {
            Haptics(view, TouchFeedback.Off).play()
            assertEquals("$name reached the view", -1, viewEffect())
            assertEquals("$name reached the motor", null, motor.vibrationAttributesFromLastVibration)
        }
    }

    @Test
    fun on_is_the_phones_own_effect() {
        Haptics(view, TouchFeedback.On).press()
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, viewEffect())
        assertEquals("sent past the phone's own effect", null, motor.vibrationAttributesFromLastVibration)
    }

    /** A click primitive is over in 45 to 62 ms, the phone's own tap in 137: the big moments felt weaker than a tap. */
    @Test
    fun on_plays_the_phones_long_press_for_a_big_moment_even_where_it_knows_click_primitives() {
        motor.setSupportedPrimitives(listOf(VibrationEffect.Composition.PRIMITIVE_CLICK))
        Haptics(view, TouchFeedback.On).heavy()
        assertEquals(HapticFeedbackConstants.LONG_PRESS, viewEffect())
        Haptics(view, TouchFeedback.On).settle()
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, viewEffect())
        assertEquals("a click of Hida's own", null, motor.vibrationAttributesFromLastVibration)
    }

    @Test
    fun stronger_plays_hidas_own_pulses_on_every_phone_and_obeys_the_phones_switch() {
        // No click primitive is reported as supported here: that must not turn Stronger back into On.
        for ((name, play) in every) {
            ShadowVibrator.reset()
            Haptics(view, TouchFeedback.Stronger).play()
            assertEquals("$name fell back to the phone's effect", -1, viewEffect())
            val sent = motor.vibrationAttributesFromLastVibration as VibrationAttributes?
            assertEquals("$name is not marked as touch, so the phone's setting can't silence it", VibrationAttributes.USAGE_TOUCH, sent?.usage)
        }
    }

    /** The phone's own effect was measured at 137 ms on a large Galaxy phone, and the full-strength click at 45 ms. */
    @Test
    fun stronger_runs_longer_than_the_phones_own_effect_and_harder_than_its_click() {
        val touches = StrongPulse.entries - StrongPulse.Tick
        for (pulse in touches) {
            assertTrue("$pulse is over before the phone's own effect", pulse.length > 137)
            assertTrue("$pulse is at full strength no longer than a click", pulse.hit >= 45)
        }
        val steps = listOf(StrongPulse.Tick, StrongPulse.Select, StrongPulse.Key, StrongPulse.Press, StrongPulse.Settle, StrongPulse.Heavy)
        for ((lighter, heavier) in steps.zipWithNext()) assertTrue("$lighter and $heavier feel the same", heavier.hit >= lighter.hit * 1.2)
    }

    @Test
    fun a_strong_pulse_starts_at_full_strength_and_fades_only_where_the_motor_can() {
        assertEquals(
            VibrationEffect.createWaveform(longArrayOf(70, 47, 48), intArrayOf(255, 127, 63), -1),
            StrongPulse.Press.effect(fades = true),
        )
        assertEquals(VibrationEffect.createWaveform(longArrayOf(70), intArrayOf(255), -1), StrongPulse.Press.effect(fades = false))
        assertEquals(
            VibrationEffect.createWaveform(longArrayOf(95, 70, 95), intArrayOf(255, 0, 255), -1),
            StrongPulse.Error.effect(fades = false),
        )
    }

    /** Pages passing under the thumb, photos under a sweep: whole pulses would run into one buzz. */
    @Test
    fun choices_in_quick_succession_are_short_ticks() {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        val haptics = Haptics(view, TouchFeedback.Stronger)
        val played = listOf(0L, 50L, 50L, 1000L).map { wait ->
            ShadowSystemClock.advanceBy(Duration.ofMillis(wait))
            haptics.select()
            motor.milliseconds to motor.pattern?.toList()
        }
        assertEquals("the second and third are the same short tick", played[1], played[2])
        assertEquals("after a pause it is a whole pulse again", played[0], played[3])
        assertTrue("a tick is a whole pulse: $played", played[0] != played[1])
    }

    @Test
    fun says_when_the_phone_itself_has_touch_vibration_off() {
        assertFalse(touchVibrationOff(view.context))
        @Suppress("DEPRECATION")
        Settings.System.putInt(view.context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0)
        assertTrue(touchVibrationOff(view.context))
    }
}
