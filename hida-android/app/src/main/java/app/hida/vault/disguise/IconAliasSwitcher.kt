package app.hida.vault.disguise

import app.hida.vault.core.Vault

import android.content.ComponentName
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build

/**
 * Ensures exactly one MAIN/LAUNCHER activity-alias is enabled. Disabling only the "previous"
 * alias from prefs can leave multiple aliases enabled if PackageManager state drifts — launchers
 * then keep showing the wrong tile art (often the default Hida lock).
 */
internal object IconAliasSwitcher {

    /** Every launcher alias in AndroidManifest.xml, default first. The Settings icon picker
     *  lists these with [LauncherDisguiseBranding.displayNameForAlias] and
     *  [LauncherDisguiseBranding.launcherIconResId]. */
    val LAUNCHER_ALIASES = listOf(
        "HidaDefaultAlias",
        "CalculatorAlias",
        "CalculatorMaterialAlias",
        "CalculatorIosAlias",
        "WeatherAlias",
        "NotesAlias",
        "ClockAlias",
        "MusicAlias",
        "CalendarAlias",
        "MailAlias",
        "BrowserAlias",
        "CameraAlias",
        "MapsAlias",
        "PhoneAlias",
        "ContactsAlias",
        "MessagesAlias",
        "PlayStoreAlias",
        "DriveAlias",
        "FilesAlias",
        "WalletAlias",
        "BankingAlias",
        "ShoppingAlias",
        "VideosAlias",
        "ChatAlias",
        "PhotosAlias",
        "SettingsAlias",
        "NewsAlias",
        "FitnessAlias",
        "TranslateAlias",
    )

    fun normalizeAlias(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty() || t == "MainActivity") return "HidaDefaultAlias"
        return t
    }

    fun applyIconAlias(context: Context, requestedAlias: String) {
        val normalized = normalizeAlias(requestedAlias)
        val target =
            if (normalized in LAUNCHER_ALIASES) normalized else "HidaDefaultAlias"

        val pm = context.packageManager
        val pkg = context.packageName

        // MainActivity is never disabled: every alias targets it, and a
        // disabled MainActivity broke ActivityInfo lookups (blank calculator, biometric).
        // The target alias is enabled before any other is disabled, so the app is never
        // left without a launcher entry; with none, nothing could open the vault again
        // short of a reinstall, which deletes it.
        val settings = buildList {
            // Component class names use the code namespace, which is not the applicationId in
            // the debug twin (app.hida.vault.debug).
            val ns = "app.hida.vault"
            add(ComponentName(pkg, "$ns.MainActivity") to PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            add(ComponentName(pkg, "$ns.$target") to PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            for (name in LAUNCHER_ALIASES) {
                if (name != target) {
                    add(ComponentName(pkg, "$ns.$name") to PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // API 33+: one atomic PackageManager call and one PACKAGE_CHANGED broadcast,
            // so the launcher (Pixel / GrapheneOS Launcher3) redraws once.
            pm.setComponentEnabledSettings(
                settings.map { (component, state) ->
                    PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                }
            )
        } else {
            for ((component, state) in settings) {
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
        Vault.get(context).saveIconAlias(target)
        // The recents label and icon follow the new disguise at once, not only from the next resume.
        try {
            context.findActivity()?.let(LauncherDisguiseBranding::apply)
        } catch (_: Exception) {
        }
    }

    private fun Context.findActivity(): Activity? {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    /** Re-applies the saved alias; MainActivity runs it on every launch (self-heal). */
    fun reconcileFromPrefs(context: Context) {
        val vault = Vault.get(context)
        if (vault.isVaultKeysLost()) {
            // The stored choice cannot be read. Applying the default would put Hida's own icon
            // back on the launcher: keep the disguise the system has enabled, and remember it.
            enabledAlias(context)?.let { vault.saveIconAlias(it) }
            return
        }
        applyIconAlias(context, vault.getIconAlias())
    }

    /** The launcher alias the system has enabled right now, or null if that cannot be told. */
    private fun enabledAlias(context: Context): String? {
        val pm = context.packageManager
        fun state(name: String) = runCatching {
            pm.getComponentEnabledSetting(ComponentName(context.packageName, "app.hida.vault.$name"))
        }.getOrNull()
        LAUNCHER_ALIASES.firstOrNull { state(it) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED }?.let { return it }
        // Never switched: the manifest's default alias is the one in use.
        return "HidaDefaultAlias".takeIf { state(it) == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT }
    }
}
