package app.hida.vault.ui.screens.gallery

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/** An app on this phone that lets the user choose photos and videos in it, such as Google Photos. */
internal class GalleryApp(val component: ComponentName, val label: String, val icon: ImageBitmap) {
    /** Deleting the phone's copy leaves the one that Google Photos backed up. */
    val keepsBackup: Boolean get() = component.packageName == "com.google.android.apps.photos"
}

private val PhotoTypes = arrayOf("image/*", "video/*")

/**
 * The gallery apps of this phone, whoever made them; the manifest's `<queries>` lets Hida see these and
 * no others. None below Android 11, where no question of Android's lets Hida move what they hand over.
 */
internal fun galleryApps(context: Context): List<GalleryApp> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
    val packages = context.packageManager
    return packages.queryIntentActivities(Intent(Intent.ACTION_PICK).setType("image/*"), 0)
        .filter { it.activityInfo.exported }
        .distinctBy { it.activityInfo.packageName }
        .map {
            val app = it.activityInfo.applicationInfo
            GalleryApp(
                ComponentName(app.packageName, it.activityInfo.name),
                app.loadLabel(packages).toString(),
                app.loadIcon(packages).toBitmap().asImageBitmap(),
            )
        }
        .sortedBy { it.label.lowercase() }
}

/** Choosing in a gallery app. The answer is read-only: Vault.phoneItem says what can be moved. */
internal class PickInGallery : ActivityResultContract<ComponentName, List<Uri>>() {
    override fun createIntent(context: Context, input: ComponentName): Intent =
        Intent(Intent.ACTION_PICK).setType("*/*").setComponent(input)
            .putExtra(Intent.EXTRA_MIME_TYPES, PhotoTypes)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
        val clip = intent.clipData
        val many = if (clip == null) emptyList() else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        return (many + listOfNotNull(intent.data)).distinct()
    }
}

private const val STORAGE = "com.android.externalstorage.documents"

/**
 * The system's file picker, opened on the phone's storage or in the folder [start]. Left to itself it
 * opens on Recent, which shows nothing older than 45 days.
 */
internal class PickFiles : ActivityResultContracts.OpenMultipleDocuments() {
    var start: Uri? = null

    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, start ?: DocumentsContract.buildRootUri(STORAGE, "primary"))
}

/** The folder that [file] was picked in, to open the picker there the next time; null where that isn't known. */
internal fun folderOf(file: Uri): Uri? {
    if (file.authority != STORAGE) return null
    val id = DocumentsContract.getDocumentId(file)
    val folder = if ('/' in id) id.substringBeforeLast('/') else id.substringBefore(':') + ":"
    return DocumentsContract.buildDocumentUri(STORAGE, folder)
}

@Composable
internal fun PickFromSheet(apps: List<GalleryApp>, onApp: (GalleryApp) -> Unit, onFiles: () -> Unit, onDismiss: () -> Unit) {
    HidaSheet(onDismiss, "Add photos and videos from") {
        SheetGroup {
            for (app in apps) {
                SheetRow(
                    MediaIcons.AddPhotoAlternate, app.label, { onApp(app) },
                    body = if (app.keepsBackup) "Anything backed up stays in your Google account" else null,
                    picture = app.icon,
                )
            }
            SheetRow(MediaIcons.FolderOpen, "Folders", onFiles, body = "Browse everything on the phone")
        }
    }
}

/** Asks Android to let Hida change, and so move, [items] of the media library. */
@androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
internal fun moveRequest(context: Context, items: List<Uri>) =
    MediaStore.createWriteRequest(context.contentResolver, items).intentSender
