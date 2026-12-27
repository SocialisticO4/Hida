package app.hida.vault.core

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import java.nio.file.Files
import java.nio.file.Paths

/**
 * What a file was on the phone before it was moved into the vault, beyond its name and its bytes:
 * kept beside it, encrypted, so moving it out puts it back where and as it was.
 */
internal data class FileOrigin(
    /** When it was last changed, in milliseconds since 1970. */
    val modified: Long? = null,
    /** MediaStore's name of the storage it was on: [PRIMARY], or an SD card's id in lower case. */
    val volume: String? = null,
    /** Its folder on that storage, "DCIM/Camera/": no slash in front, one at the end. */
    val folder: String? = null,
) {
    val isEmpty: Boolean get() = modified == null && folder == null

    /** One `key<tab>value` per line under a header, escaped like the folder index. */
    fun encode(): ByteArray = buildString {
        append(HEADER).append('\n')
        modified?.let { append("modified\t").append(it).append('\n') }
        volume?.let { append("volume\t").append(FolderIndex.escape(it)).append('\n') }
        folder?.let { append("folder\t").append(FolderIndex.escape(it)).append('\n') }
    }.toByteArray(Charsets.UTF_8)

    companion object {
        private const val HEADER = "HIDA-ORIGIN 1"

        /** [MediaStore.VOLUME_EXTERNAL_PRIMARY], which only exists from Android 10. */
        const val PRIMARY = "external_primary"

        /** Reads what [encode] wrote; lines of a kind this version does not know are skipped. */
        fun decode(bytes: ByteArray): FileOrigin {
            val lines = String(bytes, Charsets.UTF_8).split('\n')
            if (lines.first() != HEADER) return FileOrigin()
            val values = lines.drop(1).mapNotNull { line ->
                val fields = line.split('\t')
                if (fields.size >= 2) fields[0] to FolderIndex.unescape(fields[1]) else null
            }.toMap()
            return FileOrigin(values["modified"]?.toLongOrNull(), values["volume"], values["folder"])
        }

        private val ON_PHONE = Regex("(?:/.*?)?(?:/emulated|/data/media)/\\d+/(.+)")
        private val ON_CARD = Regex("/(?:storage|mnt/.+?)/([0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})/(.+)")

        /** Volume and folder of the file at [path], under any of the names Android mounts a storage as. */
        fun placeOf(path: String): Pair<String, String>? {
            val phone = ON_PHONE.matchEntire(path)
            val card = if (phone == null) ON_CARD.matchEntire(path) else null
            val inside = phone?.groupValues?.get(1) ?: card?.groupValues?.get(2) ?: return null
            val folder = cleanFolder(inside.substringBeforeLast('/', "")) ?: return null
            return (card?.groupValues?.get(1)?.lowercase() ?: PRIMARY) to folder
        }

        /** [path] as [folder] holds it, or null when it names no folder or tries to climb out of one. */
        fun cleanFolder(path: String): String? {
            val parts = path.split('/').filter { it.isNotEmpty() }
            if (parts.isEmpty() || parts.any { it == "." || it == ".." }) return null
            return parts.joinToString("/", postfix = "/")
        }
    }
}

/**
 * The files outside the vault that the user picked: what Android says about one, and deleting it once
 * the vault holds it. The system file picker's grant covers both, for that file only, so Hida needs no
 * storage permission and Android asks nothing more. For what was picked in a gallery app the grant
 * comes from the user's answer to `MediaStore.createWriteRequest`, on the [libraryItem].
 */
internal class Originals(private val context: Context) {

    /** One look at a picked file. */
    class Seen(
        val name: String?,
        /** Its size in bytes, or -1 when the provider doesn't say. */
        val size: Long,
        val modified: Long?,
        val canDelete: Boolean,
    )

    /** Null when the provider answers nothing for [uri], as for a file that is gone. */
    fun look(uri: Uri): Seen? = context.contentResolver.query(uri, null, null, null, null)?.use { row ->
        if (!row.moveToFirst()) return null
        fun column(name: String) = row.getColumnIndex(name).takeIf { it >= 0 && !row.isNull(it) }
        Seen(
            name = column(OpenableColumns.DISPLAY_NAME)?.let(row::getString)?.trim()?.ifEmpty { null },
            size = column(OpenableColumns.SIZE)?.let(row::getLong) ?: -1L,
            modified = (column(DocumentsContract.Document.COLUMN_LAST_MODIFIED)?.let(row::getLong)
                // The media library counts in seconds.
                ?: column(MediaStore.MediaColumns.DATE_MODIFIED)?.let { row.getLong(it) * 1000 })?.takeIf { it > 0 },
            canDelete = uri.authority == MediaStore.AUTHORITY || column(DocumentsContract.Document.COLUMN_FLAGS)
                ?.let { row.getInt(it) and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0 } ?: false,
        )
    }

    fun originOf(uri: Uri, seen: Seen?): FileOrigin {
        val indexed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching { fromMediaLibrary(uri) }.getOrNull() else null
        val place = indexed ?: runCatching { fromDocumentId(uri) }.getOrNull()
        return FileOrigin(seen?.modified, place?.first, place?.second)
    }

    /** The media library knows the folder of any file on the phone; the picker's grant carries over to it. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun fromMediaLibrary(uri: Uri): Pair<String, String>? {
        val item = when (uri.authority) {
            MediaStore.AUTHORITY -> uri
            STORAGE, MEDIA -> MediaStore.getMediaUri(context, uri) ?: return null
            else -> return null
        }
        val columns = arrayOf(MediaStore.MediaColumns.VOLUME_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
        return context.contentResolver.query(item, columns, null, null, null)?.use { row ->
            if (!row.moveToFirst()) return null
            val folder = row.getString(1)?.let(FileOrigin::cleanFolder) ?: return null
            (row.getString(0) ?: FileOrigin.PRIMARY) to folder
        }
    }

    /** The storage and Downloads providers spell the path out in the document's id. */
    private fun fromDocumentId(uri: Uri): Pair<String, String>? {
        val id = DocumentsContract.getDocumentId(uri)
        return when (uri.authority) {
            STORAGE -> {
                val root = id.substringBefore(':')
                val folder = id.substringAfter(':').substringBeforeLast('/', "")
                when (root) {
                    "primary" -> FileOrigin.cleanFolder(folder)?.let { FileOrigin.PRIMARY to it }
                    // The Documents folder has a root of its own.
                    "home" -> FileOrigin.cleanFolder("Documents/$folder")?.let { FileOrigin.PRIMARY to it }
                    else -> FileOrigin.cleanFolder(folder)?.let { root.lowercase() to it }
                }
            }
            DOWNLOADS -> {
                // Mostly just a number, which says nothing of a folder inside Download.
                if (id.startsWith("raw:")) FileOrigin.placeOf(id.removePrefix("raw:")) else fromOpenFile(uri) ?: (FileOrigin.PRIMARY to "Download/")
            }
            else -> null
        }
    }

    /** Where the file is that Android opens for [uri]; null when it is handed over some other way. */
    private fun fromOpenFile(uri: Uri): Pair<String, String>? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { FileOrigin.placeOf(Files.readSymbolicLink(Paths.get("/proc/self/fd/${it.fd}")).toString()) }
    }.getOrNull()

    /**
     * Whether a blank location in the bytes of [uri] is the file's own, and not Android's doing. Where
     * Hida may see locations ([seesLocations], asked before the file was opened) Android gives the
     * phone's own files whole. Files picked under Downloads are opened in the name of the Downloads
     * app, whose permissions Hida doesn't know. Other providers hand out what they like, but there
     * the original is never deleted.
     */
    fun isBlankItself(uri: Uri, seesLocations: Boolean): Boolean = when (uri.authority) {
        STORAGE, MEDIA, MediaStore.AUTHORITY -> seesLocations
        DOWNLOADS -> false
        else -> true
    }

    fun isFromDownloads(uri: Uri): Boolean = uri.authority == DOWNLOADS

    /**
     * Deletes the picked file [uri], whose [read] bytes are now safely in the vault. It is left
     * alone, and the answer is false, when it is not a file on this phone (a cloud drive's copy
     * may be shared or synced), when the provider allows no delete, and when it is no longer the
     * file that was read: another size, or changed since.
     */
    fun delete(uri: Uri, before: Seen?, read: Long): Boolean {
        if (before == null || uri.authority !in ON_THIS_PHONE) return false
        return try {
            val now = look(uri) ?: return false
            if (!now.canDelete || now.modified != before.modified) return false
            if (now.size != read) return false
            val deleted = if (uri.authority == MediaStore.AUTHORITY) context.contentResolver.delete(uri, null, null) == 1
            else DocumentsContract.deleteDocument(context.contentResolver, uri)
            deleted && isGone(uri)
        } catch (_: Exception) {
            false
        }
    }

    /** The grant ends with the file, so being refused is as good an answer as finding nothing. */
    private fun isGone(uri: Uri): Boolean = runCatching { look(uri) }.getOrNull() == null

    companion object {
        /**
         * The media library's item behind [uri], a picture or video that a gallery app handed over: most
         * give that very address, Google Photos wraps it in one of its own. Null for anything else, such
         * as a photo that is only online.
         */
        fun libraryItem(uri: Uri): Uri? {
            val item = if (uri.authority == GOOGLE_PHOTOS) uri.pathSegments.firstOrNull { it.startsWith("content://${MediaStore.AUTHORITY}/") }?.toUri() else uri
            if (item?.scheme != "content" || item.authority != MediaStore.AUTHORITY) return null
            val parts = item.pathSegments
            if (parts.size != 4 || parts[2] != "media") return null
            val id = parts[3].toLongOrNull() ?: return null
            return when (parts[1]) {
                "images" -> ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(parts[0]), id)
                "video" -> ContentUris.withAppendedId(MediaStore.Video.Media.getContentUri(parts[0]), id)
                else -> null
            }
        }

        private const val GOOGLE_PHOTOS = "com.google.android.apps.photos.contentprovider"
        private const val STORAGE = "com.android.externalstorage.documents"
        private const val MEDIA = "com.android.providers.media.documents"
        private const val DOWNLOADS = "com.android.providers.downloads.documents"
        private val ON_THIS_PHONE = setOf(STORAGE, MEDIA, DOWNLOADS, MediaStore.AUTHORITY)
    }
}
