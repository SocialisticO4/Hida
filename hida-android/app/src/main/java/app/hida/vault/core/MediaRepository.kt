package app.hida.vault.core

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.core.content.PermissionChecker
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.inspector.frame.FrameExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.FilterInputStream
import java.io.InputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * MediaRepository - secure media storage with chunked encryption.
 *
 * Every file is ChaCha20-Poly1305 in 256 KiB chunks; see [VaultFileFormat] for the two on-disk
 * layouts (legacy, read only; version 2, written). Viewers and the grid read through
 * [VaultMediaProvider] content URIs, which decrypt on demand. Nothing here writes plaintext to
 * storage; the only plaintext leaving the vault is an explicit export to shared storage.
 */
internal class MediaRepository(
    private val context: Context,
    val cryptoManager: CryptoManager,
    private val prefs: PreferencesManager,
) {

    companion object {
        /** Only JPEGs can be motion photos; they are read whole into memory on import to look
         *  for the clip, unless they are larger than this. Everything else is stream-encrypted,
         *  so a large video, PDF or archive cannot exhaust the heap. */
        private const val MOTION_PHOTO_MAX_BYTES = 64L * 1024 * 1024

        /** How much of a new file is looked at to tell what it is. */
        private const val SNIFF_BYTES = 4096

        /** Width of the first page of a PDF, and long side of an SVG, as a grid thumbnail. */
        private const val PAGE_THUMB_WIDTH_PX = 720

        /** JPEG thumbnail quality for grid thumbnails. */
        private const val THUMB_JPEG_QUALITY = 82

        /**
         * Grid thumbnails are downsampled until the short side is below twice this,
         * so it lands between 512 and 1023 px: sharp at the largest grid cell (two
         * columns on a 1440 px screen) and a small fraction of a 12 MP original.
         */
        private const val GRID_THUMB_MIN_SIDE_PX = 512

        /** Where a video's grid picture is taken: past a fade-in from black, before most cuts. */
        private const val VIDEO_THUMB_AT_MS = 833L

        /** How long Media3 may take to hand back a frame before the tile keeps its placeholder. */
        private const val MEDIA3_FRAME_TIMEOUT_S = 6L

        /** How long the platform's frame reader may take before Media3 is asked instead. */
        private const val FRAME_TIMEOUT_S = 8L

        /** Encrypted grid-thumbnail cache (vault file format, file key) under cacheDir. */
        const val THUMB_CACHE_DIR = "vault_thumbs"

        /**
         * Hard ceiling on [getDecryptedBytes]. Sidecars (`.meta`, `.name`) are tiny
         * (a few hundred bytes encrypted); 1 MiB is generous and stops a tampered or
         * corrupted sidecar from OOMing the process via the in-memory buffer.
         */
        private const val MAX_BYTES_FOR_GET_DECRYPTED_BYTES = 1L * 1024 * 1024

        /** Upper bound for [getDocumentText]. */
        const val MAX_DOCUMENT_TEXT_BYTES = 8 * 1024 * 1024

        private const val MEDIA_DIR = "secure_media"

        /** Sidecars of an entry, all encrypted: its name, and where the clip in a motion photo starts. */
        private const val NAME = ".name"
        private const val META = ".meta"
        /** Before the entry's name: its [FileOrigin]. The dot in front keeps older versions of Hida,
         *  which don't know it, from listing it as a file. */
        private const val ORIGIN_PREFIX = ".from-"

        /** "1000074652.jpg": the number Android's photo picker gives instead of a file's name. */
        private val PICKER_NAME = Regex("\\d+\\.\\w+")

        /** The public folders MediaStore takes each kind of media in (Android 10 and later). */
        private val IMAGE_FOLDERS = setOf("DCIM", "Pictures")
        private val VIDEO_FOLDERS = setOf("DCIM", "Movies", "Pictures")
        private val AUDIO_FOLDERS = setOf("Alarms", "Audiobooks", "Music", "Notifications", "Podcasts", "Recordings", "Ringtones")

        /** Where v2.x wrote decrypted temp files. Never written any more; swept at start-up. */
        private const val LEGACY_PLAINTEXT_DIR = "decrypted"

        /** Deletes every encrypted file and every cache. Used by the vault wipe. */
        fun deleteAllVaultFiles(context: Context) {
            File(context.filesDir, MEDIA_DIR).listFiles()?.forEach { if (it.name != ".nomedia") it.delete() }
            File(context.cacheDir, THUMB_CACHE_DIR).listFiles()?.forEach { it.delete() }
            sweepLegacyPlaintext(context)
        }

        /**
         * Removes decrypted files left by v2.x (which decrypted into cacheDir) so an update does
         * not leave old plaintext lying in the cache.
         */
        fun sweepLegacyPlaintext(context: Context) {
            val legacy = File(context.cacheDir, LEGACY_PLAINTEXT_DIR)
            legacy.listFiles()?.forEach { it.delete() }
            legacy.delete()
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && (
                    file.name.startsWith("hida_") ||
                    file.name.startsWith("motion_video") ||
                    file.name.startsWith("DocumentPicker")
                )) {
                    file.delete()
                }
            }
        }
    }

    private val directory = File(context.filesDir, MEDIA_DIR)
    private val thumbDir = File(context.cacheDir, THUMB_CACHE_DIR)
    private val motionPhotoParser = MotionPhotoParser()
    private val originals = Originals(context)

    init {
        // One-time wipe of legacy v1 crypto state (plaintext PIN + Keystore-only wrap).
        // Any existing encrypted files are also dropped because they were encrypted with
        // the v1 key, which we no longer carry forward.
        if (prefs.hasLegacyV1State() && !prefs.hasPin()) {
            prefs.clearLegacyV1State()
            if (directory.exists()) clearAllMedia()
        }
        if (!directory.exists()) {
            directory.mkdirs()
        } else if (!prefs.hasPin() && (directory.list()?.isNotEmpty() == true)) {
            // Defensive: no PIN set up but stale ciphertext on disk. Wipe.
            clearAllMedia()
        }
        // Keep media scanners away from the encrypted files and the thumbnail cache.
        ensureNoMedia(directory)
        ensureNoMedia(context.cacheDir)
        sweepLegacyPlaintext(context)
        // Interrupted thumbnail writes (ciphertext, but useless).
        thumbDir.listFiles()?.forEach { if (it.name.endsWith(".part")) it.delete() }
        // A folder index or a name that was being replaced when the app was killed.
        directory.listFiles()?.forEach { if (it.name.startsWith(VaultFolderStore.TEMP_PREFIX)) it.delete() }
        // Sidecars are written before their file is there: an import killed in between leaves some.
        directory.listFiles()?.forEach { if (ownerOf(it)?.exists() == false) it.delete() }
    }

    /** Folders and which file is in which (encrypted index, see [VaultFolderStore]). */
    val folders = VaultFolderStore(directory, cryptoManager)

    private fun ensureNoMedia(dir: File) {
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) {
            noMedia.createNewFile()
        }
    }

    // ==================== Path validation ====================

    /**
     * Resolves a JS-supplied path to a primary media file directly inside files/secure_media/.
     * Canonical-path check (no `..`, no symlink escapes); sidecars and `.nomedia` are refused.
     * Throws IllegalArgumentException for anything else. The file need not exist.
     */
    fun resolveVaultFile(path: String): File {
        val root = directory.canonicalFile
        val target = File(path).canonicalFile
        require(target.parentFile == root) { "Path outside the vault" }
        val name = target.name
        require(name != ".nomedia" && !name.endsWith(".meta") && !name.endsWith(".name") && !name.startsWith(".")) {
            "Not a vault media file"
        }
        return target
    }

    fun isVaultPath(path: String): Boolean = runCatching { resolveVaultFile(path) }.isSuccess

    fun clearAllMedia() {
        // Preserve the .nomedia sentinel so the system media scanner doesn't
        // briefly index the directory between this wipe and the next init.
        directory.listFiles()?.forEach {
            if (it.exists() && it.name != ".nomedia") it.delete()
        }
        thumbDir.listFiles()?.forEach { it.delete() }
        ensureNoMedia(directory)
    }

    suspend fun getMediaFiles(): List<File> = withContext(Dispatchers.IO) {
        entries().sortedByDescending { it.lastModified() }
    }

    /** The files of the vault themselves, without what is kept beside them. */
    private fun entries(): List<File> =
        directory.listFiles()
            ?.filter { isEntryName(it.name) && it.isFile }
            ?: emptyList()

    /** What starts with a dot is .nomedia, the folder index, a record of origin or a temporary file. */
    private fun isEntryName(name: String): Boolean = !name.startsWith(".") && !name.endsWith(META) && !name.endsWith(NAME)

    // ==================== Import ====================

    /** What [saveMediaFromUri] did, and what [removeOriginal] needs to finish the move. */
    class Imported(
        /** The vault's copy; the one it already had when [alreadyThere]. */
        val file: File,
        val alreadyThere: Boolean,
        val seen: Originals.Seen?,
        val bytes: Long,
    )

    /**
     * Encrypts the content behind [uri] into the vault and reads it back to prove the copy. The
     * original is not touched: [removeOriginal] does that afterwards.
     *
     * When the vault already holds the very same bytes no second copy is kept and that entry is
     * returned. [leaving] says which files are about to be deleted and so can't stand in for it.
     *
     * Fails with [LocationHiddenException] when the place a photo or video was taken came in blank,
     * unless the file itself is like that.
     */
    suspend fun saveMediaFromUri(uri: Uri, leaving: (File) -> Boolean = { false }): Result<Imported> = withContext(Dispatchers.IO) {
        // Only the content:// addresses of a picker or a gallery app and file:// are read.
        when (uri.scheme?.lowercase()) {
            "content", "file" -> {}
            else -> return@withContext Result.failure(
                IllegalArgumentException("Unsupported URI scheme")
            )
        }
        var target: File? = null
        var part: File? = null
        try {
            val contentResolver = context.contentResolver

            // Before the file is opened, because that is when Android decides what to blank.
            val seesLocations = maySeeLocations()
            // Read before the copy: afterwards the original may be gone.
            val seen = originals.look(uri)
            val origin = originals.originOf(uri, seen)
            var originalName = seen?.name
            if (originalName == null) {
                val seg = uri.lastPathSegment?.let { raw ->
                    runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)
                }
                if (!seg.isNullOrBlank()) originalName = seg.substringAfterLast("/")
            }
            var nameExt = ""
            originalName?.let { name ->
                val lastDot = name.lastIndexOf('.')
                if (lastDot > 0 && lastDot < name.length - 1) nameExt = name.substring(lastDot + 1)
            }

            // What the file is comes from its first bytes where they tell, then from its name,
            // then from the type the picker reported (FileTypes.extensionFor). The extension
            // becomes part of a file name inside the vault folder; it is always a short
            // letters-and-digits token, so a crafted display name cannot inject path characters.
            val measured = MeasuredInputStream(
                contentResolver.openInputStream(uri) ?: throw Exception("Failed to open the file"),
            )
            BufferedInputStream(measured, 64 * 1024).use { input ->
                val head = ByteArray(SNIFF_BYTES)
                input.mark(SNIFF_BYTES)
                var headLength = 0
                while (headLength < head.size) {
                    val n = input.read(head, headLength, head.size - headLength)
                    if (n <= 0) break
                    headLength += n
                }
                input.reset()
                val ext = FileTypes.extensionFor(nameExt, contentResolver.getType(uri), head, headLength) { mime ->
                    android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                }

                val final = File(directory, "${UUID.randomUUID()}.$ext")
                target = final
                // Written under a hidden name and renamed once complete, so a library refresh
                // during the import never lists, or makes a thumbnail of, a half-written file.
                val hidden = File(directory, "${VaultFolderStore.TEMP_PREFIX}${final.name}")
                part = hidden

                var motionInfo: MotionPhotoParser.MotionPhotoInfo? = null
                val jpeg = ext == "jpg" || ext == "jpeg" || ext == "jpe" || ext == "jfif"
                if (jpeg && seen != null && seen.size in 0..MOTION_PHOTO_MAX_BYTES) {
                    val originalBytes = input.readBytes()
                    try {
                        encryptToFile(originalBytes, hidden)
                        motionInfo = motionPhotoParser.getMotionPhotoInfo(originalBytes)
                    } finally {
                        originalBytes.fill(0)
                    }
                } else {
                    encryptFromStream(input, hidden)
                }

                val digest = measured.digest()
                val bytes = measured.count
                if (!holds(hidden, bytes, digest)) throw IOException("The copy in the vault is not the file")

                val blank = VaultFileReader(hidden, cryptoManager).use(HiddenLocation::isIn)
                if (blank && !originals.isBlankItself(uri, seesLocations)) throw LocationHiddenException(originals.isFromDownloads(uri))

                // A copy whose location was blanked before it came here is nothing the whole file doesn't hold.
                val twin = twinOf(bytes, digest, leaving) ?: if (blank) lookalikeOf(hidden, bytes, leaving, whole = true) else null
                if (twin != null) {
                    hidden.delete()
                    completeSidecars(twin, originalName, origin)
                    return@withContext Result.success(Imported(twin, true, seen, bytes))
                }
                val blanked = if (blank) null else lookalikeOf(hidden, bytes, leaving, whole = false)
                if (blanked != null) {
                    // The whole file takes the place of the copy without its location, in one step. It is
                    // the real one: it goes back to where it was, not to where the copy lay.
                    replaceOrigin(blanked, origin)
                    hidden.setLastModified(blanked.lastModified())
                    if (!hidden.renameTo(blanked)) throw IOException("Couldn't finish the file")
                    syncDirectory()
                    completeSidecars(blanked, originalName, origin)
                    return@withContext Result.success(Imported(blanked, true, seen, bytes))
                }

                // What belongs to the file first, the file itself last: from the moment it shows
                // in the vault it has its name, and nothing that follows can fail.
                originalName?.let { saveOriginalName(final, it) }
                saveOrigin(final, origin)
                motionInfo?.let { saveMetadata(final, it) }
                if (!hidden.renameTo(final)) throw IOException("Couldn't finish the file")
                syncDirectory()
                Result.success(Imported(final, false, seen, bytes))
            }
        } catch (e: Exception) {
            // A half-written file would show up as a broken vault entry: remove it.
            part?.delete()
            target?.let { f ->
                f.delete()
                sidecarsOf(f).forEach { it.delete() }
            }
            // printStackTrace removed: stack frames could leak vault file paths to logcat
            Result.failure(e)
        }
    }

    /**
     * The second half of a move into the vault: deletes the file [uri] that [imported] came from.
     * False when it is still there, see [Originals.delete].
     */
    suspend fun removeOriginal(uri: Uri, imported: Imported): Boolean = withContext(Dispatchers.IO) {
        imported.file.isFile && originals.delete(uri, imported.seen, imported.bytes)
    }

    /** True when [file] decrypts, whole and authentic, to the [bytes] bytes with this SHA-256. */
    private fun holds(file: File, bytes: Long, digest: ByteArray): Boolean =
        VaultFileReader(file, cryptoManager).use { reader ->
            reader.size == bytes && MessageDigest.getInstance("SHA-256").also { sha -> reader.readThrough(sha::update) }.digest().contentEquals(digest)
        }

    /** The vault's own copy of exactly these bytes, if it has one. Empty files are never alike. */
    private fun twinOf(bytes: Long, digest: ByteArray, leaving: (File) -> Boolean): File? {
        if (bytes == 0L) return null
        return entriesOfSize(bytes).firstOrNull { file ->
            !leaving(file) &&
                // A damaged entry is no copy.
                runCatching { holds(file, bytes, digest) }.getOrDefault(false)
        }
    }

    /**
     * An entry that is the file in [new] except that one of the two has its location blanked: the
     * entry has it and [new] doesn't when [whole], the other way round when not. Hida got such
     * copies before it was allowed to see locations.
     */
    private fun lookalikeOf(new: File, bytes: Long, leaving: (File) -> Boolean, whole: Boolean): File? = entriesOfSize(bytes).firstOrNull { file ->
        !leaving(file) && runCatching {
            VaultFileReader(file, cryptoManager).use { old ->
                old.size == bytes && HiddenLocation.isIn(old) != whole && VaultFileReader(new, cryptoManager).use {
                    if (whole) differsOnlyInZeros(blank = it, full = old) else differsOnlyInZeros(blank = old, full = it)
                }
            }
        }.getOrDefault(false)
    }

    /** True when every byte of [blank] is either that of [full] or zero. Both are the same length. */
    private fun differsOnlyInZeros(blank: VaultFileReader, full: VaultFileReader): Boolean {
        val a = ByteArray(64 * 1024)
        val b = ByteArray(a.size)
        DataInputStream(ChunkedDecryptionInputStream(blank)).use { blanks ->
            DataInputStream(ChunkedDecryptionInputStream(full)).use { fulls ->
                var left = blank.size
                while (left > 0) {
                    val n = minOf(left, a.size.toLong()).toInt()
                    blanks.readFully(a, 0, n)
                    fulls.readFully(b, 0, n)
                    for (i in 0 until n) if (a[i] != b[i] && a[i] != 0.toByte()) return false
                    left -= n
                }
            }
        }
        return true
    }

    /** An entry from before these were kept, or cut off before its name was, gets them now. */
    private suspend fun completeSidecars(entry: File, name: String?, origin: FileOrigin) {
        // Android's photo picker, which Hida used to open, gave a number for a name.
        val nameless = loadOriginalName(entry)?.matches(PICKER_NAME) ?: true
        if (nameless && name != null) runCatching { saveOriginalName(entry, name) }
        if (!originFile(entry).exists()) runCatching { saveOrigin(entry, origin) }
    }

    /**
     * Whether Android gives Hida files with the place they were taken in them. It looks at the switch
     * behind a permission too (app op), so this has to as well.
     */
    private fun maySeeLocations(): Boolean {
        fun has(permission: String) = PermissionChecker.checkSelfPermission(context, permission) == PermissionChecker.PERMISSION_GRANTED
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || has(Manifest.permission.ACCESS_MEDIA_LOCATION) ||
            // What "Allow limited access" gives; Android shows locations with it too.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    }

    /** Length on disk of each entry by name. An entry never changes its length: it comes and it goes. */
    private val lengths = HashMap<String, Long>()

    /**
     * The entries that can hold [bytes] bytes. The length alone rules out nearly every file; it is up
     * to 4 bytes off for old ones. Only new names are looked up, so moving many files into a vault
     * of thousands doesn't ask the length of every one of them each time.
     */
    private fun entriesOfSize(bytes: Long): List<File> = synchronized(lengths) {
        val names = directory.list()?.filterTo(HashSet(), ::isEntryName) ?: return emptyList()
        lengths.keys.retainAll(names)
        names.filter { name ->
            val length = lengths.getOrPut(name) { File(directory, name).length() }
            VaultFileFormat.plaintextSize(length) in bytes - 4..bytes + 4
        }.map { File(directory, it) }.filter { it.isFile }
    }

    /** Puts the names just written in the folder on storage, so losing power can't undo them. */
    private fun syncDirectory() {
        runCatching {
            val fd = Os.open(directory.path, OsConstants.O_RDONLY, 0)
            try {
                Os.fsync(fd)
            } finally {
                Os.close(fd)
            }
        }
    }

    /** Stream-encrypts to [outputFile] (format version 2). */
    private fun encryptFromStream(inputStream: InputStream, outputFile: File) {
        FileOutputStream(outputFile).use { fos ->
            VaultFileFormat.encrypt(cryptoManager, inputStream, fos)
            fos.fd.sync()
        }
    }

    private fun encryptToFile(plaintext: ByteArray, outputFile: File) {
        encryptFromStream(ByteArrayInputStream(plaintext), outputFile)
    }

    // ==================== Decrypt ====================

    /**
     * Decrypt a vault file fully into memory. Reserved for tiny metadata sidecars
     * (`.meta`, `.name`) — never call this for primary media. The size cap below
     * stops a corrupted or tampered sidecar from OOMing the process and leaving
     * plaintext fragments in heap dumps.
     */
    suspend fun getDecryptedBytes(file: File): ByteArray? = withContext(Dispatchers.IO) {
        if (file.length() > MAX_BYTES_FOR_GET_DECRYPTED_BYTES) return@withContext null
        try {
            VaultFileReader(file, cryptoManager).use { reader ->
                val out = ByteArray(reader.size.toInt())
                var done = 0
                while (done < out.size) {
                    val n = reader.read(done.toLong(), out, done, out.size - done)
                    if (n <= 0) break
                    done += n
                }
                out
            }
        } catch (_: Exception) {
            null
        }
    }

    fun getDecryptedStream(file: File): InputStream {
        return ChunkedDecryptionInputStream(file, cryptoManager)
    }

    /**
     * UTF-8 text of a vault document, decrypted in memory only. Reads at most [maxBytes]
     * (capped at [MAX_DOCUMENT_TEXT_BYTES]); a trailing partial UTF-8 sequence is dropped.
     */
    suspend fun getDocumentText(file: File, maxBytes: Int): String = withContext(Dispatchers.IO) {
        val cap = maxBytes.coerceIn(1, MAX_DOCUMENT_TEXT_BYTES)
        VaultFileReader(file, cryptoManager).use { reader ->
            val len = minOf(reader.size, cap.toLong()).toInt()
            val buf = ByteArray(len)
            var done = 0
            while (done < len) {
                val n = reader.read(done.toLong(), buf, done, len - done)
                if (n <= 0) break
                done += n
            }
            try {
                String(buf, 0, done, Charsets.UTF_8)
            } finally {
                buf.fill(0)
            }
        }
    }

    // ==================== Content URIs (no plaintext on disk) ====================

    private fun mimeFor(file: File): String {
        val ext = file.extension.lowercase()
        return FileTypes.mimeFor(ext) ?: VaultMediaRegistry.mimeFor(file, "application/octet-stream")
    }

    /** content:// URI for the whole decrypted file (image, video, audio, document). */
    fun mediaContentUri(file: File): Uri {
        require(file.isFile) { "No such media" }
        return VaultMediaRegistry.register(
            context,
            VaultMediaRegistry.Entry(file, 0, mimeFor(file), "media.${file.extension}"),
        )
    }

    /** content:// URI for the MP4 inside a motion photo. */
    suspend fun motionVideoContentUri(file: File): Uri? {
        val info = loadMetadata(file) ?: return null
        return VaultMediaRegistry.register(
            context,
            VaultMediaRegistry.Entry(file, info.videoOffset, "video/mp4", "motion.mp4"),
        )
    }

    /** content:// URI for an external viewer; carries the original file name. */
    suspend fun documentContentUri(file: File): Uri {
        require(file.isFile) { "No such media" }
        val name = loadOriginalName(file)?.replace('/', '_') ?: "document.${file.extension}"
        return VaultMediaRegistry.register(context, VaultMediaRegistry.Entry(file, 0, mimeFor(file), name))
    }

    /** content:// URI for the grid thumbnail, served from the encrypted cache. Null when the
     *  file cannot be thumbnailed here (GIF frames, rare formats); the grid shows its fallback. */
    suspend fun thumbnailContentUri(file: File): Uri? {
        val cached = getEncryptedThumbnail(file) ?: return null
        return VaultMediaRegistry.registerThumbnail(
            context,
            file.absolutePath,
            VaultMediaRegistry.Entry(cached, 0, "image/jpeg", "thumb.jpg"),
        )
    }

    // ==================== Thumbnails ====================

    private fun thumbCacheFile(file: File) = File(thumbDir, "${file.name}.jpg")

    /**
     * Remembers that a file has no picture (a song without a cover, a locked PDF, a video nothing
     * can decode), so the grid doesn't try again. It replaced the older ".none" marker when videos
     * gained Media3 frames, so files marked before are tried once more.
     */
    private fun noPictureMarker(file: File) = File(thumbDir, "${file.name}.nopic")

    /**
     * Grid thumbnail as a small JPEG, stored encrypted (vault file format under the file key) in
     * cacheDir/vault_thumbs/. Produced without any plaintext file: images decode from the
     * decrypting stream, video frames come from MediaMetadataRetriever over a
     * [DecryptingMediaDataSource]. Returns the encrypted cache file, or null.
     */
    suspend fun getEncryptedThumbnail(file: File): File? = withContext(Dispatchers.IO) {
        val cached = thumbCacheFile(file)
        if (cached.isFile && cached.length() > 0) return@withContext cached
        val none = noPictureMarker(file)
        if (none.exists()) return@withContext null
        val ext = file.extension.lowercase()
        val jpeg = when {
            isVideo(file) -> withinTime(FRAME_TIMEOUT_S) { videoThumbnailJpegBytes(file) } ?: media3ThumbnailJpegBytes(file)
            isAudio(file) -> audioCoverJpegBytes(file)
            ext == "svg" -> svgThumbnailJpegBytes(file)
            ext == "pdf" -> pdfThumbnailJpegBytes(file)
            isDocument(file) -> return@withContext null
            else -> imageThumbnailJpegBytes(file)
        }
        if (jpeg == null) {
            runCatching {
                thumbDir.mkdirs()
                none.createNewFile()
            }
            return@withContext null
        }
        try {
            thumbDir.mkdirs()
            val part = File(thumbDir, "${cached.name}.${UUID.randomUUID()}.part")
            try {
                encryptToFile(jpeg, part)
                if (!part.renameTo(cached)) return@withContext null
            } finally {
                part.delete()
            }
            cached
        } catch (_: Exception) {
            null
        } finally {
            jpeg.fill(0)
        }
    }

    private fun compressJpeg(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, THUMB_JPEG_QUALITY, out)
        return out.toByteArray()
    }

    private fun videoThumbnailJpegBytes(file: File, start: Long = 0): ByteArray? {
        var retriever: MediaMetadataRetriever? = null
        return try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(DecryptingMediaDataSource(VaultFileReader(file, cryptoManager), start))
            val bmp = retriever.getFrameAtTime(833_334L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            val small = downscale(bmp)
            try {
                compressJpeg(small)
            } finally {
                if (small !== bmp) small.recycle()
                bmp.recycle()
            }
        } catch (_: Throwable) {
            null
        } finally {
            try {
                retriever?.release()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * A frame from a video the platform's own reader can't open (AVI, FLV, MPEG-2 programme
     * streams, some Matroska files), read by Media3's frame extractor through the same extractors
     * the player uses, so a video that plays also gets a picture in the grid. One at a time, and
     * a file that stalls gives up after a few seconds.
     */
    @OptIn(UnstableApi::class)
    private fun media3ThumbnailJpegBytes(file: File): ByteArray? = synchronized(media3FrameLock) {
        val uri = runCatching { mediaContentUri(file) }.getOrNull() ?: return null
        try {
            FrameExtractor.Builder(context, MediaItem.fromUri(uri))
                .setMediaSourceFactory(DefaultMediaSourceFactory(context, DefaultExtractorsFactory()))
                .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                .build()
                .use { extractor ->
                    val bmp = extractor.getFrame(VIDEO_THUMB_AT_MS).get(MEDIA3_FRAME_TIMEOUT_S, TimeUnit.SECONDS).bitmap
                    val small = downscale(bmp)
                    try {
                        compressJpeg(small)
                    } finally {
                        if (small !== bmp) small.recycle()
                        bmp.recycle()
                    }
                }
        } catch (_: Throwable) {
            null
        } finally {
            VaultMediaRegistry.release(uri)
        }
    }

    private val media3FrameLock = Any()

    /**
     * The platform's frame reader can stall on an odd file and can't be interrupted, so it runs
     * here: a stall then costs one idle thread, and the tile shows its placeholder instead of
     * loading for ever.
     */
    private val frameReaders = Executors.newCachedThreadPool { task -> Thread(task, "hida-frames").apply { isDaemon = true } }

    private fun <T : Any> withinTime(seconds: Long, block: () -> T?): T? {
        val task = frameReaders.submit(Callable { block() })
        return try {
            task.get(seconds, TimeUnit.SECONDS)
        } catch (_: Exception) {
            task.cancel(true)
            null
        }
    }

    /** The cover picture stored inside a music file, if it has one. */
    private fun audioCoverJpegBytes(file: File): ByteArray? {
        var retriever: MediaMetadataRetriever? = null
        return try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(DecryptingMediaDataSource(VaultFileReader(file, cryptoManager), 0))
            val picture = retriever.embeddedPicture ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(picture, 0, picture.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= GRID_THUMB_MIN_SIDE_PX) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(picture, 0, picture.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            try {
                compressJpeg(bitmap)
            } finally {
                bitmap.recycle()
            }
        } catch (_: Throwable) {
            null
        } finally {
            try {
                retriever?.release()
            } catch (_: Exception) {
            }
        }
    }

    /** The first page of a PDF, drawn by the platform renderer from a seekable vault descriptor. */
    private fun pdfThumbnailJpegBytes(file: File): ByteArray? {
        val uri = mediaContentUri(file)
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount < 1) return null
                    renderer.openPage(0).use { page ->
                        val scale = PAGE_THUMB_WIDTH_PX / page.width.toFloat()
                        val bitmap = Bitmap.createBitmap(
                            PAGE_THUMB_WIDTH_PX, (page.height * scale).toInt().coerceIn(1, PAGE_THUMB_WIDTH_PX * 3), Bitmap.Config.ARGB_8888,
                        )
                        try {
                            bitmap.eraseColor(android.graphics.Color.WHITE)
                            page.render(bitmap, null, Matrix().apply { setScale(scale, scale) }, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            compressJpeg(bitmap)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Password-protected, damaged, or too large to draw.
            null
        } finally {
            VaultMediaRegistry.release(uri)
        }
    }

    /** An SVG drawn onto a white sheet (AndroidSVG, pure Java; nothing it links to is loaded). */
    private fun svgThumbnailJpegBytes(file: File): ByteArray? {
        return try {
            runCatching { com.caverock.androidsvg.SVG.setInternalEntitiesEnabled(false) }
            val svg = openBuffered(file).use { com.caverock.androidsvg.SVG.getFromInputStream(it) }
            val box = svg.documentViewBox
            var width = svg.documentWidth
            var height = svg.documentHeight
            if (width <= 0f || height <= 0f) {
                width = box?.width()?.takeIf { it > 0f } ?: 512f
                height = box?.height()?.takeIf { it > 0f } ?: 512f
            }
            if (box == null) svg.setDocumentViewBox(0f, 0f, width, height)
            val scale = PAGE_THUMB_WIDTH_PX / maxOf(width, height)
            svg.setDocumentWidth("100%")
            svg.setDocumentHeight("100%")
            val bitmap = Bitmap.createBitmap((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.WHITE)
                svg.renderToCanvas(android.graphics.Canvas(bitmap))
                compressJpeg(bitmap)
            } finally {
                bitmap.recycle()
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Video frames come back at full resolution; bring them to grid size. */
    private fun downscale(bmp: Bitmap): Bitmap {
        val short = minOf(bmp.width, bmp.height)
        if (short < GRID_THUMB_MIN_SIDE_PX * 2) return bmp
        val scale = (GRID_THUMB_MIN_SIDE_PX * 2 - 1).toFloat() / short
        return Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
    }

    private fun imageThumbnailJpegBytes(file: File): ByteArray? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openBuffered(file).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= GRID_THUMB_MIN_SIDE_PX) {
                sample *= 2
            }
            val decoded = openBuffered(file).use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null
            val upright = applyExifOrientation(decoded, file)
            try {
                compressJpeg(upright)
            } finally {
                upright.recycle()
            }
        } catch (_: Throwable) {
            // Includes OutOfMemoryError on a huge image: the grid shows its fallback tile.
            null
        }
    }

    private fun openBuffered(file: File): InputStream =
        BufferedInputStream(getDecryptedStream(file), 64 * 1024)

    /** BitmapFactory ignores the EXIF rotation that cameras write; apply it by hand. */
    private fun applyExifOrientation(bitmap: Bitmap, source: File): Bitmap {
        val degrees = try {
            val orientation = openBuffered(source).use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (_: Exception) {
            0f
        }
        if (degrees == 0f) return bitmap
        val rotated = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { postRotate(degrees) }, true,
        )
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    // ==================== Export / delete ====================

    /** A place in shared storage that takes a file: MediaStore has a collection per kind of folder. */
    private class Place(val collection: Uri, val folder: String)

    /**
     * Where a file may go, best first: the folder it came from, on the storage it came from; the
     * same folder on the phone's own storage when that card is gone; a folder named Restored.
     * MediaStore makes a folder that no longer exists again, and takes files only in the public
     * folders of their kind: from anywhere else (another app's folder) a file goes to Restored.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun placesFor(file: File, origin: FileOrigin): List<Place> {
        val primary = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val volumes = MediaStore.getExternalVolumeNames(context)
        val places = ArrayList<Place>()
        origin.folder?.let { folder ->
            for (volume in listOfNotNull(origin.volume?.takeIf { it != primary && it in volumes }, primary)) {
                collectionFor(file, folder.substringBefore('/'), volume)?.let { places += Place(it, folder) }
            }
        }
        places += when {
            isVideo(file) -> Place(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "Movies/Restored")
            isAudio(file) -> Place(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "Music/Restored")
            isDocument(file) -> Place(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "Download/Restored")
            else -> Place(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "Pictures/Restored")
        }
        return places
    }

    /** The collection that takes [file] in the public folder [top], or null when none does. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun collectionFor(file: File, top: String, volume: String): Uri? = when {
        top == "Download" -> MediaStore.Downloads.getContentUri(volume)
        top == "Documents" -> MediaStore.Files.getContentUri(volume)
        isVideo(file) && top in VIDEO_FOLDERS -> MediaStore.Video.Media.getContentUri(volume)
        isAudio(file) && top in AUDIO_FOLDERS -> MediaStore.Audio.Media.getContentUri(volume)
        !isVideo(file) && !isAudio(file) && !isDocument(file) && top in IMAGE_FOLDERS -> MediaStore.Images.Media.getContentUri(volume)
        else -> null
    }

    /**
     * The type to announce for a file leaving as [displayName]. Android adds an extension to a
     * name that doesn't fit the type, so the name decides wherever it can.
     */
    private fun outsideMime(file: File, displayName: String): String {
        val types = android.webkit.MimeTypeMap.getSingleton()
        val fromName = types.getMimeTypeFromExtension(displayName.substringAfterLast('.', "").lowercase())
        if (isDocument(file)) return fromName ?: "application/octet-stream"
        val ext = file.extension.lowercase()
        val fromContent = FileTypes.mimeFor(ext) ?: types.getMimeTypeFromExtension(ext)
            ?: if (isVideo(file)) "video/mp4" else if (isAudio(file)) "audio/mpeg" else "image/jpeg"
        return fromName?.takeIf { it.substringBefore('/') == fromContent.substringBefore('/') } ?: fromContent
    }

    /** The recorded name, or one that says nothing: the random name in the vault must never show outside. */
    private suspend fun outsideName(file: File): String =
        loadOriginalName(file) ?: "restored_${System.currentTimeMillis()}.${file.extension.lowercase()}"

    /**
     * Decrypts [file] into [target] and reads [target] back. False unless every byte arrived; the
     * caller then deletes [target] and keeps the vault's copy.
     */
    private fun writeOutside(file: File, target: Uri): Boolean = try {
        val resolver = context.contentResolver
        val out = resolver.openOutputStream(target) ?: throw IOException("openOutputStream returned null")
        val sha = MessageDigest.getInstance("SHA-256")
        val size = out.use { output ->
            val size = VaultFileReader(file, cryptoManager).use { reader ->
                reader.readThrough {
                    sha.update(it)
                    output.write(it)
                }
                reader.size
            }
            // On storage, not just in memory: the vault's copy goes next. A provider that hands
            // out a pipe instead of a file can't do this.
            output.flush()
            (output as? FileOutputStream)?.let { runCatching { it.fd.sync() } }
            size
        }
        val back = resolver.openInputStream(target) ?: throw IOException("openInputStream returned null")
        val arrived = back.measure()
        arrived.count == size && arrived.digest().contentEquals(sha.digest())
    } catch (_: Exception) {
        false
    }

    /**
     * Android 10 and later: into MediaStore, back to the folder the file came from where Android
     * allows it, with its name and the date it was last changed.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    suspend fun exportMedia(file: File): Boolean = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val origin = loadOrigin(file)
            val displayName = outsideName(file)
            val details = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, outsideMime(file, displayName))
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val places = placesFor(file, origin)
            var uri: Uri? = null
            for ((i, place) in places.withIndex()) {
                details.put(MediaStore.MediaColumns.RELATIVE_PATH, place.folder)
                uri = try {
                    resolver.insert(place.collection, details)
                } catch (e: RuntimeException) {
                    // Not a folder MediaStore takes this file in: the next place.
                    if (i == places.lastIndex) throw e
                    null
                }
                if (uri != null) break
            }
            if (uri == null) return@withContext false

            // Track whether the bytes actually landed in MediaStore. If anything below
            // throws or returns a falsy state, we delete the orphaned MediaStore row
            // and KEEP the vault file — losing the encrypted source after a partial
            // export would be permanent data loss.
            val published = writeOutside(file, uri) && try {
                origin.modified?.let { restoreDate(uri, it) }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) > 0
            } catch (_: Exception) {
                false
            }

            if (!published) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
                return@withContext false
            }

            // Only now is it safe to remove the encrypted source.
            deleteMedia(file)
            true
        } catch (_: Exception) {
            // Stack frames intentionally not logged: they would leak vault paths.
            false
        }
    }

    /**
     * Gives the file behind [uri], still unpublished, the date it had. MediaStore takes no date
     * from an app but reads the file's own when it is published. Android 11 and later let an app
     * reach its own media by path; on Android 10 this does nothing and the date is today's.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun restoreDate(uri: Uri, modified: Long) {
        runCatching {
            @Suppress("DEPRECATION")
            val path = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            if (path != null) File(path).setLastModified(modified)
        }
    }

    /**
     * Android 8 and 9: MediaStore takes no new file there without a storage permission, which
     * Hida does not ask for, so the file goes into a folder the user picked in the system's folder
     * picker ([tree], a document tree). As with [exportMedia], the vault copy is removed only after
     * the bytes are written, and a half-written copy outside is deleted again.
     */
    suspend fun exportMediaToTree(file: File, tree: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val displayName = outsideName(file)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val target = DocumentsContract.createDocument(resolver, parent, outsideMime(file, displayName), displayName)
                ?: return@withContext false
            if (!writeOutside(file, target)) {
                try {
                    DocumentsContract.deleteDocument(resolver, target)
                } catch (_: Exception) {
                }
                return@withContext false
            }
            deleteMedia(file)
            true
        } catch (_: Exception) {
            // Stack frames intentionally not logged: they would leak vault paths.
            false
        }
    }

    suspend fun deleteMedia(file: File) {
        withContext(Dispatchers.IO) {
            if (file.exists()) file.delete()
            sidecarsOf(file).forEach { it.delete() }
            thumbCacheFile(file).delete()
            noPictureMarker(file).delete()
            File(thumbDir, "${file.name}.none").delete()
        }
    }

    // ==================== Sidecars ====================

    // Import writes these before the original is deleted, so a write that fails must be heard of:
    // it throws, and the import is undone.

    private fun sidecar(mediaFile: File, suffix: String) = File(mediaFile.parent, "${mediaFile.name}$suffix")

    private fun originFile(mediaFile: File) = File(mediaFile.parent, "$ORIGIN_PREFIX${mediaFile.name}")

    private fun sidecarsOf(mediaFile: File) = listOf(sidecar(mediaFile, NAME), sidecar(mediaFile, META), originFile(mediaFile))

    /** The entry that [file] is a sidecar of, or null when it is none. */
    private fun ownerOf(file: File): File? {
        val name = file.name
        val owner = when {
            name.startsWith(ORIGIN_PREFIX) -> name.removePrefix(ORIGIN_PREFIX)
            name.startsWith(".") -> return null
            name.endsWith(NAME) -> name.removeSuffix(NAME)
            name.endsWith(META) -> name.removeSuffix(META)
            else -> return null
        }
        return File(file.parent, owner)
    }

    private fun saveOriginalName(mediaFile: File, originalName: String) =
        encryptToFile(originalName.toByteArray(Charsets.UTF_8), sidecar(mediaFile, NAME))

    private fun saveOrigin(mediaFile: File, origin: FileOrigin) {
        if (!origin.isEmpty) encryptToFile(origin.encode(), originFile(mediaFile))
    }

    /** Swaps the record of where [mediaFile] was in one step, unless [origin] says nothing. */
    private fun replaceOrigin(mediaFile: File, origin: FileOrigin) {
        if (origin.isEmpty) return
        val temp = File(mediaFile.parent, "${VaultFolderStore.TEMP_PREFIX}${UUID.randomUUID()}")
        try {
            encryptToFile(origin.encode(), temp)
            if (!temp.renameTo(originFile(mediaFile))) throw IOException("Couldn't replace the record")
        } finally {
            temp.delete()
        }
    }

    /** Empty for a file from before this was kept, or one whose record can't be read. */
    private suspend fun loadOrigin(mediaFile: File): FileOrigin {
        val file = originFile(mediaFile)
        if (!file.exists()) return FileOrigin()
        return getDecryptedBytes(file)?.let(FileOrigin::decode) ?: FileOrigin()
    }

    suspend fun loadOriginalName(mediaFile: File): String? = withContext(Dispatchers.IO) {
        val nameFile = sidecar(mediaFile, NAME)
        if (!nameFile.exists()) return@withContext null
        try {
            getDecryptedBytes(nameFile)?.toString(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Replaces the name shown for [mediaFile] (its encrypted `.name` sidecar; the random name on
     * disk never changes). The new sidecar is written beside the old one and renamed over it, so
     * a crash leaves one of the two names, never none.
     */
    suspend fun renameMedia(mediaFile: File, newName: String): Boolean = withContext(Dispatchers.IO) {
        val clean = FolderIndex.cleanName(newName)
        if (clean.isEmpty() || !mediaFile.isFile) return@withContext false
        val nameFile = sidecar(mediaFile, NAME)
        val temp = File(mediaFile.parent, "${VaultFolderStore.TEMP_PREFIX}${UUID.randomUUID()}")
        try {
            encryptToFile(clean.toByteArray(Charsets.UTF_8), temp)
            temp.renameTo(nameFile)
        } catch (_: Exception) {
            false
        } finally {
            temp.delete()
        }
    }

    // The kind of an entry is the kind of its extension, which import chose from the file's
    // content (FileTypes). Whatever is not a picture, a video or sound is a document.

    fun isVideo(file: File): Boolean = FileTypes.kindOf(file.extension) == FileTypes.Kind.VIDEO

    fun isAudio(file: File): Boolean = FileTypes.kindOf(file.extension) == FileTypes.Kind.AUDIO

    fun isDocument(file: File): Boolean = FileTypes.kindOf(file.extension) == FileTypes.Kind.DOCUMENT

    fun isMotionPhoto(file: File): Boolean {
        return sidecar(file, META).exists()
    }

    private fun saveMetadata(mediaFile: File, motionInfo: MotionPhotoParser.MotionPhotoInfo) {
        encryptToFile("v=1;offset=${motionInfo.videoOffset}".toByteArray(), sidecar(mediaFile, META))
    }

    suspend fun loadMetadata(mediaFile: File): MotionPhotoParser.MotionPhotoInfo? {
        val metaFile = sidecar(mediaFile, META)
        if (!metaFile.exists()) return null

        return try {
            val content = getDecryptedBytes(metaFile)?.toString(Charsets.UTF_8)
            val offset = content?.substringAfter("offset=")?.toLongOrNull() ?: return null
            if (offset <= 0) return null
            MotionPhotoParser.MotionPhotoInfo(offset, 0, 0)
        } catch (_: Exception) {
            null
        }
    }
}

/** Counts and hashes (SHA-256) what is read through it, to compare a copy with its source. */
private class MeasuredInputStream(input: InputStream) : FilterInputStream(input) {
    private val sha = MessageDigest.getInstance("SHA-256")
    var count = 0L
        private set

    /** Of everything read so far. Call it once, at the end. */
    fun digest(): ByteArray = sha.digest()

    override fun read(): Int {
        val value = super.read()
        if (value >= 0) {
            sha.update(value.toByte())
            count++
        }
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) {
            sha.update(b, off, n)
            count += n
        }
        return n
    }

    // Going back or jumping ahead would make the sum wrong.
    override fun markSupported() = false
    override fun skip(n: Long): Long = if (n > 0 && read() >= 0) 1 else 0
}

/** Reads the stream to its end, closes it, and returns its measure. */
private fun InputStream.measure(): MeasuredInputStream {
    val measured = MeasuredInputStream(this)
    measured.use {
        val buffer = ByteArray(64 * 1024)
        while (it.read(buffer) >= 0) {
            // Only the measure is wanted.
        }
        buffer.fill(0)
    }
    return measured
}
