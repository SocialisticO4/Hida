package app.hida.vault.ui.components

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.hida.vault.BuildConfig

/**
 * Keeps the wave and the motion blur from costing frames. [GlassPolicy] says which phones may try them; this looks at
 * how they do on this one. While an effect is on screen, Android reports on every frame. Too many of them missed for
 * want of graphics power, and the effects step down: first to a lighter kind, then to nothing. After a pause they get
 * another try, since a phone may only have been busy or warm; one that fails it waits longer for the next.
 */
internal object EffectBudget {
    enum class Level { Full, Less, None }

    var level by mutableStateOf(Level.Full)
        private set

    /** Whether the effects are drawn at all. */
    val open: Boolean get() = level != Level.None

    private val tally = FrameTally()
    private val main = Handler(Looper.getMainLooper())
    private var window: Window? = null
    private var running = 0
    private var listener: Any? = null
    private var pause = FirstPause

    /** Builds for measuring only: `adb shell setprop debug.hida.effects always`, then restart the app, and nothing steps down. */
    private val always by lazy { (BuildConfig.DEBUG || BuildConfig.SPEED_CHECK) && testProperty("debug.hida.effects") == "always" }

    /** The window whose frames count; null once it is gone. */
    fun watch(window: Window?) {
        stop()
        this.window = window
        if (running > 0) start()
    }

    /** An effect starts moving. Frames are only looked at from here to [end]. */
    fun begin() {
        if (running++ == 0) start()
    }

    fun end() {
        if (--running == 0) stop()
    }

    /** Another try right away, as when the user picks the effect again. */
    fun reset() {
        main.removeCallbacks(tryMore)
        tally.clear()
        pause = FirstPause
        level = Level.Full
    }

    private val tryMore = Runnable {
        moveTo(if (level == Level.None) Level.Less else Level.Full)
        if (level != Level.Full) restAWhile()
    }

    private fun stepDown() {
        moveTo(if (level == Level.Full) Level.Less else Level.None)
        restAWhile()
        pause = (pause * 3).coerceAtMost(LongestPause)
    }

    private fun restAWhile() {
        main.removeCallbacks(tryMore)
        main.postDelayed(tryMore, pause)
    }

    private fun moveTo(next: Level) {
        if (BuildConfig.DEBUG || BuildConfig.SPEED_CHECK) Log.i("HidaEffects", "$level to $next")
        tally.clear()
        level = next
    }

    private fun start() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !always) window?.let { listen(it) }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun listen(window: Window) {
        val watch = FrameWatch((1_000_000_000f / (window.decorView.display?.refreshRate ?: 60f).coerceAtLeast(30f)).toLong())
        val onFrame = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val missed = watch.missed(
                at = metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP),
                took = metrics.getMetric(FrameMetrics.TOTAL_DURATION),
                allowed = metrics.getMetric(FrameMetrics.DEADLINE),
                gpu = metrics.getMetric(FrameMetrics.GPU_DURATION),
            )
            if (tally.add(missed)) stepDown()
        }
        runCatching { window.addOnFrameMetricsAvailableListener(onFrame, main) }.onSuccess { listener = onFrame }
    }

    private fun stop() {
        val onFrame = listener as? Window.OnFrameMetricsAvailableListener ?: return
        listener = null
        runCatching { window?.removeOnFrameMetricsAvailableListener(onFrame) }
    }
}

private const val FirstPause = 20_000L
private const val LongestPause = 5 * 60_000L

/**
 * Tells which frames the display had to wait for because of the graphics chip. How long the chip worked says little by
 * itself: it slows its clock down until it just makes it. So a frame is missed when all three are true: the one before
 * it stayed on the display for longer than its turn, it took longer than Android allowed it, and the chip had
 * a real part in that. A display that changes to a slower rate, or an app that is busy itself, is not the effects' doing.
 */
internal class FrameWatch(private var turn: Long) {
    private var last = 0L

    /** Whether the frame that began [at] was missed; it [took] so long, [gpu] of it on the graphics chip. All in nanoseconds. */
    fun missed(at: Long, took: Long, allowed: Long, gpu: Long): Boolean {
        val gap = at - last
        val first = last == 0L
        last = at
        if (first || gap <= 0) return false
        // The display may have sped up since the effect began.
        if (gap in FastestTurn until turn) turn = gap
        val chip = gpu <= 0 || gpu > turn / 2 // Not every chip says how long it took.
        return gap > turn * 3 / 2 && gap < LongGap && took > allowed && chip
    }

    private companion object {
        /** No display is faster than 240 frames a second. */
        const val FastestTurn = 4_000_000L

        /** Longer than this there was nothing to draw. */
        const val LongGap = 250_000_000L
    }
}

/** Counts frames in runs of [run]; more than [spare] missed ones in a run are too many. */
internal class FrameTally(private val run: Int = 90, private val spare: Int = 8) {
    private var frames = 0
    private var missed = 0

    /** Adds a frame; true as soon as too many were missed, and the count starts afresh. */
    fun add(isMissed: Boolean): Boolean {
        frames++
        if (isMissed) missed++
        val tooMany = missed > spare
        if (tooMany || frames == run) clear()
        return tooMany
    }

    fun clear() {
        frames = 0
        missed = 0
    }
}
