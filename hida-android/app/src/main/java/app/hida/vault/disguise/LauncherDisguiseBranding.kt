package app.hida.vault.disguise

import app.hida.vault.R
import app.hida.vault.core.Vault

import android.app.Activity
import android.app.ActivityManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat

/**
 * The disguise outside the launcher: maps each launcher alias in AndroidManifest.xml to its
 * display name and icon, and sets the recents (task) label and icon to match the enabled alias.
 *
 * What it cannot reach, because the system reads the installed manifest from its own process:
 *  - System Settings → Apps and App info use `<application android:label/icon>` ("Hida", lock).
 *  - The system biometric sheet (Android 9+, drawn by SystemUI) shows the app's own icon, and
 *    on Android 15+ also its name, above the title Hida passes (the disguise name). Setting a
 *    logo needs the privileged SET_BIOMETRIC_DIALOG_ADVANCED permission; on Android 15+ even
 *    asking for one makes the prompt fail for a normal app. A field changed inside Hida's own
 *    process (such as `ApplicationInfo.icon`) is invisible to those system processes, and
 *    androidx.biometric's Android 8.x dialog shows only a fingerprint glyph.
 */
internal object LauncherDisguiseBranding {

    private fun normalizedAlias(alias: String): String = when {
        alias.isBlank() || alias == "MainActivity" -> "HidaDefaultAlias"
        else -> alias
    }

    private data class ResSpec(val name: String, val type: String)

    /**
     * Must match [AndroidManifest.xml] `activity-alias` android:icon names (`@mipmap/ic_disguise_*`),
     * not legacy drawable tiles — otherwise the Recents icon ≠ launcher tile.
     */
    private fun resSpecForAlias(aliasRaw: String): ResSpec {
        return when (normalizedAlias(aliasRaw)) {
            "HidaDefaultAlias" -> ResSpec("ic_launcher", "mipmap")
            "CalculatorAlias" -> ResSpec("ic_disguise_calculator", "mipmap")
            "CalculatorMaterialAlias" -> ResSpec("ic_disguise_calculator_material", "mipmap")
            "CalculatorIosAlias" -> ResSpec("ic_disguise_calculator_ios", "mipmap")
            "WeatherAlias" -> ResSpec("ic_disguise_weather", "mipmap")
            "NotesAlias" -> ResSpec("ic_disguise_notes", "mipmap")
            "ClockAlias" -> ResSpec("ic_disguise_clock", "mipmap")
            "MusicAlias" -> ResSpec("ic_disguise_music", "mipmap")
            "CalendarAlias" -> ResSpec("ic_disguise_calendar", "mipmap")
            "MailAlias" -> ResSpec("ic_disguise_mail", "mipmap")
            "BrowserAlias" -> ResSpec("ic_disguise_browser", "mipmap")
            "CameraAlias" -> ResSpec("ic_disguise_camera", "mipmap")
            "MapsAlias" -> ResSpec("ic_disguise_maps", "mipmap")
            "PhoneAlias" -> ResSpec("ic_disguise_phone", "mipmap")
            "ContactsAlias" -> ResSpec("ic_disguise_contacts", "mipmap")
            "MessagesAlias" -> ResSpec("ic_disguise_messages", "mipmap")
            "PlayStoreAlias" -> ResSpec("ic_disguise_playstore", "mipmap")
            "DriveAlias" -> ResSpec("ic_disguise_drive", "mipmap")
            "FilesAlias" -> ResSpec("ic_disguise_files", "mipmap")
            "WalletAlias" -> ResSpec("ic_disguise_wallet", "mipmap")
            "BankingAlias" -> ResSpec("ic_disguise_banking", "mipmap")
            "ShoppingAlias" -> ResSpec("ic_disguise_shopping", "mipmap")
            "VideosAlias" -> ResSpec("ic_disguise_videos", "mipmap")
            "ChatAlias" -> ResSpec("ic_disguise_chat", "mipmap")
            "PhotosAlias" -> ResSpec("ic_disguise_photos", "mipmap")
            "SettingsAlias" -> ResSpec("ic_disguise_settings", "mipmap")
            "NewsAlias" -> ResSpec("ic_disguise_news", "mipmap")
            "FitnessAlias" -> ResSpec("ic_disguise_fitness", "mipmap")
            "TranslateAlias" -> ResSpec("ic_disguise_translate", "mipmap")
            else -> ResSpec("ic_launcher", "mipmap")
        }
    }

    /**
     * User-visible label aligned with launcher-alias [android:label] in AndroidManifest.xml.
     * Single source of truth for task description and biometric subtitle — keep in sync.
     */
    fun displayNameForAlias(aliasRaw: String): String =
        when (normalizedAlias(aliasRaw)) {
            "HidaDefaultAlias" -> "Hida"
            "CalculatorAlias" -> "Calculator"
            "CalculatorMaterialAlias" -> "Calculator"
            "CalculatorIosAlias" -> "Calc"
            "WeatherAlias" -> "Weather"
            "NotesAlias" -> "Keep Notes"
            "ClockAlias" -> "Clock"
            "MusicAlias" -> "YT Music"
            "CalendarAlias" -> "Calendar"
            "MailAlias" -> "Gmail"
            "BrowserAlias" -> "Chrome"
            "CameraAlias" -> "Camera"
            "MapsAlias" -> "Maps"
            "PhoneAlias" -> "Phone"
            "ContactsAlias" -> "Contacts"
            "MessagesAlias" -> "Messages"
            "PlayStoreAlias" -> "Play Store"
            "DriveAlias" -> "Drive"
            "FilesAlias" -> "Files"
            "WalletAlias" -> "Google Pay"
            "BankingAlias" -> "PayPal"
            "ShoppingAlias" -> "Amazon"
            "VideosAlias" -> "YouTube"
            "ChatAlias" -> "WhatsApp"
            "PhotosAlias" -> "Photos"
            "SettingsAlias" -> "Settings"
            "NewsAlias" -> "Google News"
            "FitnessAlias" -> "Google Fit"
            "TranslateAlias" -> "Google Translate"
            else -> "Hida"
        }

    /** What tells one calculator from another on the App icon page. The home screen shows only the name. */
    fun variantForAlias(aliasRaw: String): String? =
        when (normalizedAlias(aliasRaw)) {
            "CalculatorAlias" -> "Google’s"
            "CalculatorMaterialAlias" -> "Lavender"
            "CalculatorIosAlias" -> "Dark"
            else -> null
        }

    private fun resolveResId(resources: Resources, pkg: String, aliasRaw: String): Int {
        val spec = resSpecForAlias(aliasRaw)
        var id = resources.getIdentifier(spec.name, spec.type, pkg)
        if (id == 0 && spec.type == "mipmap") {
            id = resources.getIdentifier(spec.name, "drawable", pkg)
        }
        return id
    }

    /** Resolved launcher resource id for disguise artwork (matching [AndroidManifest.xml] aliases). */
    fun launcherIconResId(resources: Resources, pkg: String, alias: String): Int =
        resolveResId(resources, pkg, alias)

    /**
     * Sets the Recents label, icon and card colour to the enabled disguise.
     *
     * From Android 9 the icon is handed over as a resource, so the launcher masks it like the
     * home-screen icon; a drawn bitmap is treated as an old-style icon and shrunk onto a white
     * disc. The card colour is the page colour (`@color/window_background`): a card without a
     * screenshot (every release build is FLAG_SECURE) and the frame shown on return from Recents
     * then match the screen the app opens on. Re-applied on every resume and right after a
     * disguise switch, so it follows the current disguise and light / dark mode.
     */
    fun apply(activity: Activity) {
        val alias = Vault.get(activity).getIconAlias()
        val title = displayNameForAlias(alias)
        val iconRes = resolveResId(activity.resources, activity.packageName, alias)
        // Opaque: TaskDescription rejects translucent colours.
        @ColorInt val page = ContextCompat.getColor(activity, R.color.window_background) or (0xFF shl 24)
        val td = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                ActivityManager.TaskDescription.Builder()
                    .setLabel(title)
                    .apply { if (iconRes != 0) setIcon(iconRes) }
                    .setPrimaryColor(page)
                    .setBackgroundColor(page)
                    .build()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(title, iconRes, page)
            else -> {
                val icon = (if (iconRes == 0) null else ContextCompat.getDrawable(activity, iconRes))
                    ?.let(::drawableToTrayBitmap) ?: return
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(title, icon, page)
            }
        }
        activity.setTaskDescription(td)
    }

    private fun drawableToTrayBitmap(d: Drawable): Bitmap? {
        try {
            if (d is BitmapDrawable && d.bitmap != null) {
                return d.bitmap
            }
            val w = d.intrinsicWidth.takeIf { it > 0 } ?: 144
            val h = d.intrinsicHeight.takeIf { it > 0 } ?: 144
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            d.setBounds(0, 0, canvas.width, canvas.height)
            d.draw(canvas)
            return bmp
        } catch (_: Throwable) {
            return null
        }
    }
}
