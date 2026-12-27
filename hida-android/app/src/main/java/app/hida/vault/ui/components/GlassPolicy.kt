package app.hida.vault.ui.components

import android.app.ActivityManager
import android.app.Application
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import app.hida.vault.BuildConfig

/**
 * Whether the bottom bar's glass blurs the page behind it, decided from the phone and kept current. Without the blur
 * the bar is the same capsule behind a nearly opaque tint, which costs nothing.
 *
 * The blur is GPU work on every frame in which the page under the bar changes, and a small picture of that strip of
 * the page in graphics memory. So it is on only where the phone can spare both ([glassTrouble]): never in power
 * saving or while the phone is hot, and only on hardware its maker or its size marks as able. It is also off for
 * whoever asked Android for less blur or for more contrast: glass is what those settings are there to remove.
 *
 * [blur] is snapshot state: a screen that reads it is redrawn when power saving is switched on or off, or when the user
 * switches the blur off for Hida ([wanted]).
 */
internal object GlassPolicy {
    val blur: Boolean get() = able && wanted

    /** Whether the phone has the blur to give right now, whatever the user wants. */
    var able by mutableStateOf(false)
        private set

    /** Why it has none, while [able] is false; null when Hida can't tell. */
    var trouble by mutableStateOf<GlassTrouble?>(null)
        private set

    /** The user's switch in Settings (Appearance, Blur behind the bar). */
    var wanted by mutableStateOf(true)

    /** Debug twin only: blur the page but never bend it, as Android 12 does, whatever this phone could do. */
    var plainOnly = false
        private set

    private var started = false
    private var lowRam = false
    private var ramBytes = 0L
    private var performanceClass = 0
    private var systemBlurs = false
    private var unwanted: GlassTrouble? = null
    private var powerSave = false
    private var thermal = 0

    /** Reads the phone once and follows what can change. Called when the first screen opens; later calls do nothing. */
    fun start(app: Application) {
        if (started) return
        started = true
        if (BuildConfig.DEBUG) debugTier()?.let { tier ->
            // The debug twin only: `adb shell setprop debug.hida.glass off|blur|liquid`, then restart the app.
            // Lets an emulator, which the rule below gives the plain capsule, show each kind of glass.
            able = tier != "off" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            plainOnly = tier == "blur"
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return // No GPU blur before Android 12: nothing to follow.
        val activity = app.getSystemService(ActivityManager::class.java)
        lowRam = activity?.isLowRamDevice == true
        ramBytes = ActivityManager.MemoryInfo().also { activity?.getMemoryInfo(it) }.totalMem
        performanceClass = Build.VERSION.MEDIA_PERFORMANCE_CLASS
        if (lowRam) return decide() // For good: such a phone never gets the blur, so there is nothing to follow.
        follow(app)
        decide()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun follow(app: Application) {
        unwanted = blursTurnedOff(app)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) followContrast(app)
        val power = app.getSystemService(PowerManager::class.java)
        powerSave = power?.isPowerSaveMode == true
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                powerSave = power?.isPowerSaveMode == true
                decide()
            }
        }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        runCatching {
            thermal = power?.currentThermalStatus ?: 0
            power?.addThermalStatusListener(app.mainExecutor) { status ->
                thermal = status
                decide()
            }
        }
        // The maker's own verdict on blurring behind windows: off on hardware not built for it, and off whenever the
        // system has switched its blurs off. The listener reports the current value as it is added, and again when
        // the setting that turns blurs off is changed.
        runCatching {
            val windows = app.getSystemService(WindowManager::class.java)
            systemBlurs = windows?.isCrossWindowBlurEnabled == true
            windows?.addCrossWindowBlurEnabledListener(app.mainExecutor) { enabled ->
                systemBlurs = enabled
                unwanted = blursTurnedOff(app)
                decide()
            }
        }
    }

    /** Android's contrast setting changes nothing else this follows, so it is followed on its own. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun followContrast(app: Application) {
        app.getSystemService(UiModeManager::class.java)?.addContrastChangeListener(app.mainExecutor) {
            unwanted = blursTurnedOff(app)
            decide()
        }
    }

    private fun decide() {
        trouble = glassTrouble(Build.VERSION.SDK_INT, lowRam, ramBytes, performanceClass, systemBlurs, powerSave, thermal, unwanted)
        able = trouble == null
    }

    /** The user's own word: Android's switch for window blurs is off, or its contrast setting is at its highest. */
    private fun blursTurnedOff(app: Application): GlassTrouble? {
        val switchedOff = runCatching { Settings.Global.getInt(app.contentResolver, DisableWindowBlurs, 0) == 1 }.getOrDefault(false)
        val highContrast = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            (app.getSystemService(UiModeManager::class.java)?.contrast ?: 0f) >= HighContrast
        return if (highContrast) GlassTrouble.Contrast else if (switchedOff) GlassTrouble.BlursOff else null
    }
}

/** Settings.Global.DISABLE_WINDOW_BLURS, which any app may read but the SDK does not name. */
private const val DisableWindowBlurs = "disable_window_blurs"

/** Android's contrast runs from -1 to 1; 0.5 is "medium", 1 is "high". */
private const val HighContrast = 1f

/** A phone sold with 8 GB reports a little under that; one sold with 6 GB reports about 5.5. */
internal const val GlassStrongRamBytes = 6_500L * 1024 * 1024

/** What can keep the blur, and the effects that need as much of the phone, from being drawn. */
internal enum class GlassTrouble { PowerSaving, Hot, Contrast, BlursOff, Phone }

/**
 * The rule behind [GlassPolicy], from plain values so it can be tested: what stands in the way of the blur, or null.
 *
 * Never: before Android 12 ([sdk] under 31, no GPU blur), on a phone Android marks as low on memory ([lowRam]), in
 * power saving ([powerSave]), or while the phone reports severe heat or worse ([thermal], PowerManager's scale).
 * Otherwise it takes hardware that can afford it: the system blurs behind its own windows there ([systemBlurs]), or
 * the phone is in Android's performance class of Android 12 or later ([performanceClass]), or it has 8 GB of memory or
 * more ([ramBytes]). What the user asked Android for ([unwanted]) comes before all of that but the first two and power
 * saving: that one is the quickest to change, and the system may turn its own blurs off with it.
 */
internal fun glassTrouble(
    sdk: Int,
    lowRam: Boolean,
    ramBytes: Long,
    performanceClass: Int,
    systemBlurs: Boolean,
    powerSave: Boolean,
    thermal: Int,
    unwanted: GlassTrouble? = null,
): GlassTrouble? = when {
    sdk < Build.VERSION_CODES.S || lowRam -> GlassTrouble.Phone
    powerSave -> GlassTrouble.PowerSaving
    unwanted != null -> unwanted
    thermal >= PowerManager.THERMAL_STATUS_SEVERE -> GlassTrouble.Hot
    systemBlurs || performanceClass >= Build.VERSION_CODES.S || ramBytes >= GlassStrongRamBytes -> null
    else -> GlassTrouble.Phone
}

/** The value of the system property `debug.hida.glass`, if it names a kind of glass. Read in debug builds only. */
private fun debugTier(): String? = testProperty("debug.hida.glass")?.takeIf { it == "off" || it == "blur" || it == "liquid" }

/** A system property set over adb, for builds that are tested and measured. */
@android.annotation.SuppressLint("PrivateApi")
internal fun testProperty(name: String): String? = runCatching {
    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as? String
}.getOrNull()
