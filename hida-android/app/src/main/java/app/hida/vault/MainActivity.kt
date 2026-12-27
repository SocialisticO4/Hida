package app.hida.vault

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import app.hida.vault.core.ThemeMode
import app.hida.vault.core.Vault
import app.hida.vault.disguise.IconAliasSwitcher
import app.hida.vault.disguise.LauncherDisguiseBranding
import app.hida.vault.disguise.RecentsVisibility
import app.hida.vault.ui.HidaRoot

/**
 * The single activity. A FragmentActivity (a ComponentActivity) because androidx.biometric's
 * BiometricPrompt needs one. Not exported: the launcher reaches it through the activity-aliases.
 */
class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before anything is drawn: with screenshots blocked, `adb screencap` returns black too; that is
        // intended, not a blank UI. If the choice cannot be read, the default holds.
        ScreenCapture.apply(runCatching { Vault.get(this).isScreenCaptureBlocked() }.getOrNull())
        SecureWindows.follow(this)
        // The splash is drawn by the system before any of this runs; keep the system's per-app
        // night mode in step with Hida's theme so the next splash already matches (Android 12+).
        // At this point no decoy is open, so the stored setting is the real one.
        try {
            applyAppNightMode(this, Vault.get(this).getThemeMode())
        } catch (_: Exception) {
        }
        // Exactly one launcher alias enabled and MainActivity itself never disabled: a self-heal
        // for installs where an older switcher disabled it (blank calculator, broken biometrics;
        //). Then the recents label and icon follow the disguise. Both are cosmetic,
        // so a failure must not stop the app from starting.
        try {
            IconAliasSwitcher.reconcileFromPrefs(this)
            LauncherDisguiseBranding.apply(this)
        } catch (_: Exception) {
        }
        enableEdgeToEdge()
        // Nothing is restored after the process was killed: the app always starts at the lock
        // screen, and no vault screen or half-typed entry comes back from a saved state. (Config
        // changes listed in the manifest do not recreate the activity.)
        super.onCreate(null)
        // "Hide from recent apps" lives on the task, and a new task starts visible: apply the
        // stored choice every time. Settings applies a change to the running task itself.
        try {
            RecentsVisibility.apply(this, Vault.get(this).isHideFromRecents())
        } catch (_: Exception) {
        }
        setContent { HidaRoot() }
    }

    override fun onResume() {
        super.onResume()
        try {
            LauncherDisguiseBranding.apply(this)
        } catch (_: Exception) {
        }
    }
}

/**
 * Keeps the system's per-app night mode (Android 12+) in step with Hida's Light / Dark / System
 * setting. The system draws the splash from the app's theme before any Hida code runs, in the
 * mode it knows for the app, so without this a phone in light mode shows a white splash before a
 * dark Hida (and the other way round). The system stores the mode per app; changing it updates the
 * running activity without recreating it (`uiMode` is in its configChanges), and "System" keeps
 * following the phone.
 *
 * MainActivity applies the stored setting at every start; call it as well wherever the real
 * setting changes. Never from the decoy: its theme is for its session only and must not outlive it.
 */
internal fun applyAppNightMode(context: Context, mode: ThemeMode) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val uiModeManager = context.getSystemService(UiModeManager::class.java) ?: return
    uiModeManager.setApplicationNightMode(
        when (mode) {
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        }
    )
}

