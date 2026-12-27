package app.hida.vault.ui.components

import app.hida.vault.core.MediaFile
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** The name to show for a vault entry: the name it was imported with, else its stored name. */
val MediaFile.displayName: String
    get() = originalName?.trim()?.takeIf { it.isNotEmpty() } ?: name

val MediaFile.kindLabel: String
    get() = when {
        isAudio -> "Audio"
        isDocument -> "Document"
        isVideo -> "Video"
        isMotionPhoto -> "Motion photo"
        else -> "Photo"
    }

fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> "\u2014"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    else -> String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0)
}

fun formatDate(epochMs: Long): String =
    if (epochMs <= 0) "\u2014"
    else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMs))

/** "M:SS" or "H:MM:SS". */
fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}
