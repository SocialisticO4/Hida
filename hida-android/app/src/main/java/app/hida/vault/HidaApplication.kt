package app.hida.vault

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import app.hida.vault.disguise.ScreenOffLockInstaller
import java.util.Collections
import java.util.WeakHashMap

class HidaApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        keepSelectedTextHere()
        // Whether the bottom bar's glass may blur the page: read once, then followed.
        app.hida.vault.ui.components.GlassPolicy.start(this)
        // Before any activity exists, so no window of this process escapes the policy.
        registerActivityLifecycleCallbacks(SecureWindows)
        // ACTION_SCREEN_OFF receiver behind the "lock when the device sleeps" auto-lock option.
        // The React Native build lost this call once in a template merge and the option silently
        // never locked. Process-lifetime; it ends with the process.
        ScreenOffLockInstaller.install(this)
    }

    /**
     * Compose hands text that is being selected, and what stands around it, to the phone's text classifier, another
     * process, to guess what it is. Vault text stays here, so the guessing is off; it must be before anything is drawn.
     */
    @OptIn(ExperimentalFoundationApi::class)
    private fun keepSelectedTextHere() {
        ComposeFoundationFlags.isSmartSelectionEnabled = false
    }
}

/**
 * Blocked unless the user has turned it off, in every release build. The debug build, a separate app
 * (app.hida.vault.debug) with no real vault, starts out open, so its screens can be looked at during UI
 * work.
 */
internal val CAPTURE_BLOCKED_BY_DEFAULT: Boolean = !BuildConfig.DEBUG

/**
 * Settings > Block screenshots, as it holds right now. While [blocked], every window of the process is
 * FLAG_SECURE: no screenshots, and a black frame in recordings, casts and assistant screen reads.
 *
 * Compose `Dialog`, `Popup` and `ModalBottomSheet` create windows of their own and take
 * `securePolicy = SecurePolicy`, which reads [blocked] while composing, so an open one follows a change
 * too. Toasts are drawn by the system and cannot be secured: never put vault data in a toast.
 */
internal object ScreenCapture {
    var blocked: Boolean by mutableStateOf(CAPTURE_BLOCKED_BY_DEFAULT)
        private set

    /** Applies a choice to every open window at once; null (never chosen) is the default. */
    fun apply(choice: Boolean?) {
        blocked = choice ?: CAPTURE_BLOCKED_BY_DEFAULT
        SecureWindows.refresh()
    }
}

/**
 * Keeps the windows Compose does not make in step with [ScreenCapture]: MainActivity's, any other activity's
 * in the process (a library's, e.g. a system-UI-less fullscreen player) and those of DialogFragments
 * (androidx.biometric's FingerprintDialogFragment on API 26-27).
 */
internal object SecureWindows : Application.ActivityLifecycleCallbacks {
    private val activities: MutableSet<Activity> = Collections.newSetFromMap(WeakHashMap())

    /** From now on [activity]'s window follows [ScreenCapture]. Called before anything is drawn. */
    fun follow(activity: Activity) {
        activities += activity
        mark(activity.window)
    }

    /** Puts what [ScreenCapture] says now on every open window: before it returns, when called on the main thread. */
    fun refresh() {
        for (activity in activities.toList()) activity.runOnUiThread {
            mark(activity.window)
            (activity as? FragmentActivity)?.supportFragmentManager?.fragments?.forEach { fragment ->
                (fragment as? DialogFragment)?.dialog?.window?.let(::mark)
            }
        }
    }

    private fun mark(window: Window) {
        if (ScreenCapture.blocked) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun harden(window: Window) {
        mark(window)
        // API 31+: while one of our windows is visible, the system hides every non-system
        // overlay (SYSTEM_ALERT_WINDOW), so another app cannot draw a fake keypad over the
        // calculator or tap-jack a confirm button. Needs the normal HIDE_OVERLAY_WINDOWS permission.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }
    }

    private fun hardenDialog(fragment: Fragment) {
        (fragment as? DialogFragment)?.dialog?.window?.let(::harden)
    }

    private val dialogFragments = object : FragmentManager.FragmentLifecycleCallbacks() {
        // A DialogFragment builds its dialog while its view is created and shows it in onStart.
        // ActivityCreated is dispatched between the two, so the flag is on the window before the
        // window manager first sees it. Started repeats it for a fragment that builds its dialog
        // late; setting the flag twice is harmless.
        @Deprecated("Still dispatched by androidx.fragment; the only callback before onStart")
        override fun onFragmentActivityCreated(fm: FragmentManager, f: Fragment, savedInstanceState: Bundle?) {
            hardenDialog(f)
        }

        override fun onFragmentStarted(fm: FragmentManager, f: Fragment) {
            hardenDialog(f)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        follow(activity)
        harden(activity.window)
        // Whatever the switch says, the recent apps screen never shows the vault. API 33+: the system never
        // takes a task snapshot of this activity, so none is kept in memory or written under
        // /data/system_ce/*/snapshots. Below 33, see onActivityPaused.
        if (CAPTURE_BLOCKED_BY_DEFAULT && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(false)
        }
        (activity as? FragmentActivity)?.supportFragmentManager
            ?.registerFragmentLifecycleCallbacks(dialogFragments, true)
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = mark(activity.window)

    /** Below API 33 the snapshot for the recent apps screen is a blank frame only while the window is secure. */
    override fun onActivityPaused(activity: Activity) {
        if (CAPTURE_BLOCKED_BY_DEFAULT && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
