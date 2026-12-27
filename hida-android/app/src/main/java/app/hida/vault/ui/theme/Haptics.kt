package app.hida.vault.ui.theme

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView

/** The app's vibration at a touch. Whatever is chosen, the phone's own touch feedback setting can still silence it. */
enum class TouchFeedback { Off, On, Stronger }

/**
 * What each touch feels like at [TouchFeedback.Stronger]: how long the motor runs at its full strength and then, in
 * two steps, fades out. An outcome is two such hits, with a pause of [gap] between them. All in milliseconds.
 *
 * On a large Galaxy phone the phone's own effect runs for 137 ms, and one click at the top of the scale for 45 ms, so
 * that click felt weaker, not stronger. These run longer than the phone's own and keep the motor at full strength
 * until it has reached its full swing. The fade makes the rest: at full strength to the end a key would only buzz,
 * and with it the next key still starts with a hit of its own.
 */
internal enum class StrongPulse(val hit: Long, val fade: Long, val gap: Long = 0) {
    /** One of many in quick succession, such as pages passing by: short, or they would run into one buzz. */
    Tick(hit = 35, fade = 0),
    Select(hit = 45, fade = 100),
    Key(hit = 55, fade = 95),
    Press(hit = 70, fade = 95),
    Settle(hit = 90, fade = 95),
    Heavy(hit = 130, fade = 110),
    Confirm(hit = 50, fade = 100, gap = 70),
    Error(hit = 95, fade = 95, gap = 70);

    /** How long all of it takes. */
    val length: Long get() = (if (gap > 0) hit + gap else 0) + hit + fade

    /** [fades] is false for a motor that only knows on and off: a fade would be more of the same there. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun effect(fades: Boolean): VibrationEffect {
        val steps = buildList {
            if (gap > 0) {
                add(hit to FULL)
                add(gap to 0)
            }
            add(hit to FULL)
            if (fades && fade > 0) {
                add(fade / 2 to FULL / 2)
                add(fade - fade / 2 to FULL / 4)
            }
        }
        return VibrationEffect.createWaveform(steps.map { it.first }.toLongArray(), steps.map { it.second }.toIntArray(), -1)
    }

    private companion object {
        const val FULL = 255
    }
}

/**
 * The one haptics rule, the same as another app by the same developer: the virtual-key click for every tap
 * and switch, a segment tick for picking an option, the system confirm and reject effects for
 * outcomes, and the system's long-press effect for the few big moments (lock, long press, a destructive
 * confirm). One touch gets one of them: a second one cuts the first off. All of it follows the system "Touch feedback" setting. The user can also switch it off for Hida
 * alone, or have longer, fuller pulses instead of the phone's own ([TouchFeedback], [StrongPulse]).
 */
class Haptics(private val view: View, private val touch: TouchFeedback = TouchFeedback.On) {
    private val context: Context get() = view.context

    // For Stronger only. What On plays is the phone's own view feedback.
    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator?.takeIf { it.hasVibrator() }
        } else {
            null
        }
    }

    /** Button, key, row or tile pressed; switch flipped. */
    fun press() = feedback(HapticFeedbackConstants.VIRTUAL_KEY, StrongPulse.Press)

    /** A calculator key, as the finger lands on it. */
    fun key() = feedback(HapticFeedbackConstants.KEYBOARD_TAP, StrongPulse.Key)

    /** Tab, segment or radio picked; a tile selected. */
    fun select() = feedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) HapticFeedbackConstants.SEGMENT_TICK
        else HapticFeedbackConstants.CLOCK_TICK,
        if (inQuickSuccession()) StrongPulse.Tick else StrongPulse.Select,
    )

    /** Something finished as asked: unlocked, saved, added. */
    fun confirm() = feedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
        else HapticFeedbackConstants.CONTEXT_CLICK,
        StrongPulse.Confirm,
    )

    /** A refused action: wrong PIN, something that failed. */
    fun error() = feedback(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT
        else HapticFeedbackConstants.LONG_PRESS,
        StrongPulse.Error,
    )

    /**
     * Lock, long press, destructive confirm: the phone's own long-press effect. A click primitive, even at full
     * strength, is over in a third of the time an ordinary tap takes on a large Galaxy phone, and feels weaker.
     */
    fun heavy() = feedback(HapticFeedbackConstants.LONG_PRESS, StrongPulse.Heavy)

    /** The bottom bar's pill landing on a destination after a slide: a tap, a little firmer when stronger. */
    fun settle() = feedback(HapticFeedbackConstants.VIRTUAL_KEY, StrongPulse.Settle)

    /** The held pill passing onto another destination; never closer together than 60 ms. */
    fun glide() {
        val now = SystemClock.uptimeMillis()
        if (now - lastGlide < 60L) return
        lastGlide = now
        feedback(HapticFeedbackConstants.VIRTUAL_KEY, StrongPulse.Tick)
    }

    private var lastGlide = 0L
    private var lastSelect = 0L

    /** True when the last choice was made so shortly before that its [StrongPulse.Select] is hardly over. */
    private fun inQuickSuccession(): Boolean {
        val now = SystemClock.uptimeMillis()
        return (now - lastSelect < 2 * StrongPulse.Select.length).also { lastSelect = now }
    }

    /**
     * The view's own effect [constant], or [strong] where the user wants more. That one is sent to the vibrator as
     * touch feedback, so the system setting scales and silences it too; it needs Android 13.
     */
    private fun feedback(constant: Int, strong: StrongPulse) {
        if (touch == TouchFeedback.Off || !view.isAttachedToWindow || !view.isHapticFeedbackEnabled) return
        val v = vibrator
        if (touch == TouchFeedback.Stronger && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && v != null) {
            v.vibrate(strong.effect(v.hasAmplitudeControl()), VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build())
        } else {
            view.performHapticFeedback(constant)
        }
    }
}

/** What the user chose for vibration, for [rememberHaptics]. */
internal val LocalTouchFeedback = staticCompositionLocalOf { TouchFeedback.On }

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    val touch = LocalTouchFeedback.current
    return remember(view, touch) { Haptics(view, touch) }
}

/**
 * For what Compose vibrates by itself, such as the start and the handles of a text selection: nothing when vibration
 * is off, Hida's own pulses when it is stronger.
 */
@Composable
internal fun rememberChosenHapticFeedback(touch: TouchFeedback): HapticFeedback {
    val view = LocalView.current
    val system = LocalHapticFeedback.current
    return remember(view, system, touch) {
        val haptics = Haptics(view, touch)
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                when (touch) {
                    TouchFeedback.Off -> Unit
                    TouchFeedback.On -> system.performHapticFeedback(hapticFeedbackType)
                    TouchFeedback.Stronger -> if (hapticFeedbackType == HapticFeedbackType.LongPress) haptics.heavy() else haptics.select()
                }
            }
        }
    }
}

/** True when touch vibration is switched off in the phone's own settings. Android has no newer way to ask. */
@Suppress("DEPRECATION")
internal fun touchVibrationOff(context: Context): Boolean =
    Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0
