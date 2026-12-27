package app.hida.vault.safety

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import app.hida.vault.core.ChunkedDecryptionInputStream
import app.hida.vault.core.CryptoManager
import app.hida.vault.core.FakeHardwareKeys
import app.hida.vault.core.FakeSharedPreferences
import app.hida.vault.core.KdfParams
import app.hida.vault.core.MediaFile
import app.hida.vault.core.MediaRepository
import app.hida.vault.core.PreferencesManager
import app.hida.vault.core.UnlockResult
import app.hida.vault.core.Vault
import app.hida.vault.core.VaultMediaRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowSystemClock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration
import java.util.function.Supplier

/**
 * The real [Vault], with everything under it real except what only a phone has:
 *  - the settings file is an in-memory map ([store]) instead of `secure_prefs`;
 *  - the Keystore keys are software keys ([keys]);
 *  - the Argon2id cost is the smallest allowed, so an unlock takes milliseconds.
 * Files, the folder index, the media repository and the lock state are the app's own code,
 * working on Robolectric's per-test data directory.
 *
 * The app reaches these through three process singletons. They are private, so the harness
 * places its instances by reflection; if a field is renamed the tests fail at once with the
 * field's name, which is the wanted outcome.
 */
internal class VaultHarness {
    val app: Application = RuntimeEnvironment.getApplication()
    val store = FakeSharedPreferences()
    var boot = 7
    val prefs = PreferencesManager(store, { SystemClock.elapsedRealtime() }, { boot })
    val keys = FakeHardwareKeys()

    lateinit var crypto: CryptoManager
        private set
    lateinit var vault: Vault
        private set

    val mediaDir = File(app.filesDir, "secure_media")
    val thumbDir = File(app.cacheDir, "vault_thumbs")

    init {
        VaultMediaRegistry.revokeAll()
        newProcess()
    }

    /**
     * The app's process was killed and started again: nothing is in memory (no key, no cached
     * folder index), everything on disk and in the settings is as it was.
     */
    fun newProcess() {
        crypto = CryptoManager(
            prefs = prefs,
            keys = keys,
            calibrate = { KdfParams(KdfParams.MIN_MEMORY_KIB, 1, 1, 3) },
            deleteVaultFiles = { MediaRepository.deleteAllVaultFiles(app) },
            onLock = { VaultMediaRegistry.revokeAll() },
        )
        setSingleton(PreferencesManager::class.java, prefs)
        setSingleton(CryptoManager::class.java, crypto)
        setSingleton(Vault::class.java, null)
        vault = Vault.get(app)
    }

    /** First-run setup with [pin], left unlocked. */
    fun setUp(pin: String = PIN) = runBlocking {
        vault.setupVault(pin)
        vault.setFirstLaunchComplete()
    }

    fun unlock(secret: String = PIN): UnlockResult = runBlocking { vault.unlock(secret) }

    fun list(): List<MediaFile> = runBlocking { vault.listMedia() }

    /** Everything in the vault folder except `.nomedia`, by name. */
    fun filesOnDisk(): Set<String> = mediaDir.list().orEmpty().filter { it != ".nomedia" }.toSet()

    /** The decrypted content of an entry. */
    fun plaintext(path: String): ByteArray =
        ChunkedDecryptionInputStream(File(path), crypto).use { it.readBytes() }

    fun advance(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
    }

    /** The phone restarted: the uptime clock starts again near zero and the boot count goes up. */
    fun reboot() {
        boot += 1
    }

    companion object {
        const val PIN = "482915"
        const val DECOY = "7531"

        fun setSingleton(owner: Class<*>, value: Any?) {
            val field = runCatching { owner.getDeclaredField("instance") }.getOrElse {
                throw AssertionError("${owner.simpleName} no longer keeps its singleton in a field named 'instance'")
            }
            field.isAccessible = true
            field.set(null, value)
        }

        /** Runs what is waiting on the main thread until [done], for work that hops to other threads. */
        fun awaitMain(what: String, timeoutMs: Long = 20_000, done: () -> Boolean) {
            val end = System.currentTimeMillis() + timeoutMs
            val looper = shadowOf(Looper.getMainLooper())
            while (true) {
                looper.idle()
                if (done()) return
                if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for: $what")
                Thread.sleep(5)
            }
        }
    }
}

// ───────────────────────── Files to import ─────────────────────────

/**
 * Stands in for what the system file picker hands over. [add] is a file of some app's provider,
 * `content://test.files/<n>`: a display name, a size and a type, and a stream that can break
 * partway. [addOnPhone] is a file in the phone's own storage, through one of the system's
 * document providers: it also has a date and can be deleted.
 */
internal class FakeSource : ContentProvider() {
    class Item(val name: String?, val bytes: ByteArray, val mime: String?) {
        /** The stream throws once this many bytes were read; -1 = never. */
        var failAfter = -1L
        /** Runs once this many bytes were read (and before more are handed out). */
        var at = -1L
        var onAt: (() -> Unit)? = null
        /** Runs before every read. */
        var whileRead: (() -> Unit)? = null
        var opened = 0

        /** The size the provider claims, where that is not the truth. */
        var claimedSize: Long? = null
        var modified: Long? = null
        var canDelete = false
        /** The provider refuses, or says yes and does nothing. */
        var deleteThrows = false
        var deleteDoesNothing = false
        /** The file on storage that opening a descriptor gives. */
        var onStorage: File? = null
        /** Runs when a delete is asked for, before it is carried out. */
        var onDelete: (() -> Unit)? = null
        var gone = false
    }

    private val items = HashMap<Uri, Item>()

    fun add(name: String?, bytes: ByteArray, mime: String? = null): Pair<Uri, Item> {
        val item = Item(name, bytes, mime)
        return place(Uri.parse("content://$AUTHORITY/${items.size + 1}"), item) to item
    }

    /** [id] is the document's id: "primary:DCIM/Camera/a.jpg" in [STORAGE]. */
    fun addOnPhone(id: String, bytes: ByteArray, name: String = id.substringAfterLast('/'), authority: String = STORAGE): Pair<Uri, Item> {
        val item = Item(name, bytes, null).apply {
            modified = 1_500_000_000_000L
            canDelete = true
        }
        return place(DocumentsContract.buildDocumentUri(authority, id), item) to item
    }

    private fun place(uri: Uri, item: Item): Uri {
        items[uri] = item
        shadowOf(context!!.contentResolver).registerInputStreamSupplier(uri, Supplier<InputStream> { stream(item) })
        return uri
    }

    private fun stream(item: Item): InputStream {
        item.opened++
        return object : InputStream() {
            private var pos = 0
            private var fired = false
            private fun gate() {
                item.whileRead?.invoke()
                if (item.failAfter in 0..pos) throw IOException("The file went away")
                if (!fired && item.at in 0..pos) {
                    fired = true
                    item.onAt?.invoke()
                }
            }
            override fun read(): Int {
                gate()
                return if (pos >= item.bytes.size) -1 else item.bytes[pos++].toInt() and 0xFF
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                gate()
                if (pos >= item.bytes.size) return -1
                var n = minOf(len, item.bytes.size - pos, 8192)
                if (item.failAfter > pos) n = minOf(n.toLong(), item.failAfter - pos).toInt()
                if (!fired && item.at > pos) n = minOf(n.toLong(), item.at - pos).toInt()
                System.arraycopy(item.bytes, pos, b, off, n)
                pos += n
                return n
            }
        }
    }

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val item = items[uri]?.takeIf { !it.gone } ?: return null
        val size = item.claimedSize ?: item.bytes.size.toLong()
        if (uri.authority == AUTHORITY) return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf<Any?>(item.name, size))
        }
        val document = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_FLAGS,
        )
        return MatrixCursor(document).apply {
            addRow(arrayOf<Any?>(item.name, size, item.modified, if (item.canDelete) DocumentsContract.Document.FLAG_SUPPORTS_DELETE else 0))
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "android:deleteDocument") return null
        val item = items.getValue(extras!!.getParcelable<Uri>("uri")!!)
        item.onDelete?.invoke()
        if (item.deleteThrows) throw SecurityException("Not allowed")
        if (!item.deleteDoesNothing) item.gone = true
        return Bundle()
    }
    override fun openFile(uri: Uri, mode: String): android.os.ParcelFileDescriptor? =
        items[uri]?.onStorage?.let { android.os.ParcelFileDescriptor.open(it, android.os.ParcelFileDescriptor.MODE_READ_ONLY) }
            ?: throw java.io.FileNotFoundException("No descriptor")
    override fun getType(uri: Uri): String? = items[uri]?.mime
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        const val AUTHORITY = "test.files"
        const val STORAGE = "com.android.externalstorage.documents"
        const val MEDIA = "com.android.providers.media.documents"
        const val DOWNLOADS = "com.android.providers.downloads.documents"
        const val CLOUD = "com.example.cloud.documents"
        private val ALL = listOf(AUTHORITY, STORAGE, MEDIA, DOWNLOADS, CLOUD)

        fun install(): FakeSource = FakeSource().also {
            it.attachInfo(RuntimeEnvironment.getApplication(), android.content.pm.ProviderInfo().apply { authority = ALL.joinToString(";") })
            ALL.forEach { name -> ShadowContentResolver.registerProviderInternal(name, it) }
        }
    }
}

// ───────────────────────── The phone's shared storage ─────────────────────────

/**
 * Stands in for where "Move out" writes: the media library (`content://media/...`, Android 10
 * and later) and a folder picked in the system's folder picker (a documents tree, Android 8
 * and 9). Each step can be made to fail the way a full disk, a removed SD card or a provider
 * crash would.
 */
internal class FakeOutside : ContentProvider() {
    class Row(val uri: Uri, val values: ContentValues) {
        val content = ByteArrayOutputStream()
        var closed = false
        var deleted = false
        val name: String? get() = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
        val pending: Boolean get() = values.getAsInteger(MediaStore.MediaColumns.IS_PENDING) == 1
    }

    val rows = ArrayList<Row>()

    /** How often a planned failure really happened, so a test can tell it was reached. */
    var faults = 0
    private fun fault(e: Exception): Nothing {
        faults++
        throw e
    }

    /** What another app could see: written completely, published and not taken back. */
    val visible: List<Row> get() = rows.filter { !it.deleted && !it.pending && it.closed }
    /** Anything still there in any state: a half-written leftover counts. */
    val remaining: List<Row> get() = rows.filter { !it.deleted }

    var insertReturnsNull = false
    var insertThrows = false
    var openFails = false
    /** The write throws once this many bytes arrived; -1 = never. */
    var failAfter = -1L
    /** Closing the file throws (a disk that filled up while the last bytes were still buffered). */
    var closeFails = false
    /** Runs once, when this many bytes arrived. */
    var at = -1L
    var onAt: (() -> Unit)? = null
    var publishUpdatesNoRow = false
    /** What is read back is not what was written. */
    var damagesContent = false
    /** Folders the media library takes no file in, like another app's. */
    var refusedFolders = emptySet<String>()
    /** Folder on the phone ("external_primary" to "DCIM/Camera/") of picked documents, as the media library knows it. */
    val index = HashMap<Uri, Pair<String, String>>()
    private fun mediaUri(doc: Uri) = Uri.parse("content://media/external/file/${doc.lastPathSegment!!.filter(Char::isDigit)}")

    /** Where the content of an unpublished file can be reached by path, for its date. */
    var dataFile: File? = null
    /** The date that file had when it was published. */
    var publishedDate: Long? = null
    var publishThrows = false
    var deleteThrows = false

    private fun newRow(base: Uri, values: ContentValues): Row {
        val uri = Uri.withAppendedPath(base, (rows.size + 1).toString())
        val row = Row(uri, ContentValues(values))
        rows += row
        shadowOf(context!!.contentResolver).registerOutputStreamSupplier(uri, Supplier<OutputStream> { open(row) })
        shadowOf(context!!.contentResolver).registerInputStreamSupplier(uri, Supplier<InputStream> {
            val bytes = row.content.toByteArray()
            if (damagesContent) {
                faults++
                bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 1).toByte()
            }
            bytes.inputStream()
        })
        return row
    }

    private fun open(row: Row): OutputStream {
        if (openFails) fault(IllegalStateException("No output stream"))
        return object : OutputStream() {
            private var fired = false
            private fun gate(coming: Int) {
                val size = row.content.size().toLong()
                if (!fired && at in 0..size) {
                    fired = true
                    onAt?.invoke()
                }
                if (failAfter in 0 until size + coming) fault(IOException("No space left on device"))
            }
            override fun write(b: Int) {
                gate(1)
                row.content.write(b)
            }
            override fun write(b: ByteArray, off: Int, len: Int) {
                // Large writes are cut where something is planned to happen.
                val first = if (fired) 0 else (at - row.content.size()).coerceIn(0, len.toLong()).toInt()
                if (first > 0) {
                    gate(first)
                    row.content.write(b, off, first)
                }
                gate(len - first)
                row.content.write(b, off + first, len - first)
            }
            override fun close() {
                if (closeFails) fault(IOException("No space left on device"))
                row.closed = true
            }
        }
    }

    override fun onCreate() = true

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        if (insertThrows) fault(SecurityException("No access to the media library"))
        if (insertReturnsNull) { faults++; return null }
        val folder = values?.getAsString(MediaStore.MediaColumns.RELATIVE_PATH)
        if (folder in refusedFolders) throw IllegalArgumentException("Primary directory of $folder not allowed")
        return newRow(uri, values ?: ContentValues()).uri
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
        val row = rows.firstOrNull { it.uri == uri && !it.deleted } ?: return 0
        if (publishThrows) fault(IllegalStateException("The media library is gone"))
        if (publishUpdatesNoRow) { faults++; return 0 }
        values?.let { row.values.putAll(it) }
        if (!row.pending) publishedDate = dataFile?.lastModified()
        return 1
    }

    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
        if (deleteThrows) fault(IllegalStateException("The media library is gone"))
        val row = rows.firstOrNull { it.uri == uri && !it.deleted } ?: return 0
        row.deleted = true
        return 1
    }

    /** The folder picker's provider is driven through `call` (DocumentsContract). */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val uri = extras?.getParcelable<Uri>("uri")
        return when (method) {
            "get_media_uri" -> Bundle().apply { if (uri in index) putParcelable("uri", mediaUri(uri!!)) }
            "android:createDocument" -> {
                if (insertThrows) fault(SecurityException("The folder is gone"))
                if (insertReturnsNull) { faults++; return Bundle() }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, extras?.getString("_display_name"))
                    put(MediaStore.MediaColumns.MIME_TYPE, extras?.getString("mime_type"))
                }
                Bundle().apply { putParcelable("uri", newRow(uri!!, values).uri) }
            }
            "android:deleteDocument" -> {
                delete(uri!!, null, null)
                Bundle()
            }
            else -> null
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? = when {
        projection?.contentEquals(arrayOf(MediaStore.MediaColumns.VOLUME_NAME, MediaStore.MediaColumns.RELATIVE_PATH)) == true ->
            index.entries.firstOrNull { (doc, _) -> doc.lastPathSegment!!.filter(Char::isDigit) == uri.lastPathSegment }
                ?.let { (_, place) -> MatrixCursor(projection).apply { addRow(arrayOf(place.first, place.second)) } }
        projection?.contentEquals(arrayOf(MediaStore.MediaColumns.DATA)) == true && dataFile != null ->
            MatrixCursor(projection).apply { addRow(arrayOf(dataFile!!.path)) }
        // An item of the media library, looked at after the user let Hida change it.
        projection == null -> rows.firstOrNull { it.uri == uri && !it.deleted }?.let { row ->
            MatrixCursor(arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED))
                .apply { addRow(arrayOf<Any?>(row.name, row.content.size(), 1_700_000_000L)) }
        }
        else -> null
    }
    override fun getType(uri: Uri): String? = null

    companion object {
        const val DOCS = "test.docs"
        /** What the folder picker hands back for a folder the user chose. */
        val TREE: Uri = DocumentsContract.buildTreeDocumentUri(DOCS, "picked")

        fun install(): FakeOutside = FakeOutside().also {
            it.attachInfo(RuntimeEnvironment.getApplication(), android.content.pm.ProviderInfo().apply { authority = "${MediaStore.AUTHORITY};$DOCS" })
            ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, it)
            ShadowContentResolver.registerProviderInternal(DOCS, it)
        }
    }
}

// ───────────────────────── Sample content ─────────────────────────

internal object Samples {
    private val random = java.util.Random(20261225)

    fun bytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    /** A JPEG as far as its first bytes go. */
    fun jpeg(n: Int): ByteArray = bytes(n).also {
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0)
            .copyInto(it)
    }

    /** An MP4 as far as its first bytes go. */
    fun mp4(n: Int): ByteArray = bytes(n).also {
        byteArrayOf(0, 0, 0, 0x18) .copyInto(it)
        "ftypisom".toByteArray().copyInto(it, 4)
    }

    /** What Android does to the place in a file it hands to an app that may not see it. */
    private fun ByteArray.blank(from: Int, to: Int, really: Boolean) = apply { if (really) fill(0, from, to) }

    private fun segment(marker: Int, body: ByteArray): ByteArray =
        byteArrayOf(0xFF.toByte(), marker.toByte(), ((body.size + 2) shr 8).toByte(), (body.size + 2).toByte()) + body

    /** A JPEG whose EXIF holds a latitude and a longitude; [blanked] as MediaProvider blanks it. */
    fun locatedJpeg(blanked: Boolean): ByteArray {
        val tiff = java.nio.ByteBuffer.allocate(8 + 18 + 54 + 48)
        fun entry(tag: Int, type: Int, count: Int, value: Int) = tiff.putShort(tag.toShort()).putShort(type.toShort()).putInt(count).putInt(value)
        tiff.put("MM".toByteArray()).putShort(42).putInt(8)
        tiff.putShort(1); entry(0x8825, 4, 1, 26); tiff.putInt(0)
        val gps = tiff.position()
        tiff.putShort(4)
        entry(1, 2, 2, if (blanked) 0 else 'N'.code shl 24)
        entry(2, 5, 3, gps + 54)
        entry(3, 2, 2, if (blanked) 0 else 'E'.code shl 24)
        entry(4, 5, 3, gps + 78)
        tiff.putInt(0)
        for (n in listOf(28, 1, 36, 1, 50, 1, 77, 1, 12, 1, 30, 1)) tiff.putInt(if (blanked) 0 else n)
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + segment(0xE1, "Exif\u0000\u0000".toByteArray() + tiff.array()) + jpegEnd
    }

    /** One whose place is only in its XMP. */
    fun jpegWithXmp(blanked: Boolean): ByteArray {
        val xmp = "<x:xmpmeta><rdf:Description exif:GPSLatitude=\"28,36.5N\"/></x:xmpmeta>"
        val at = xmp.indexOf("28,36.5N")
        val bytes = xmp.toByteArray().blank(at, at + 8, blanked)
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + segment(0xE1, "http://ns.adobe.com/xap/1.0/\u0000".toByteArray() + bytes) + jpegEnd
    }

    private val jpegEnd = segment(0xDA, byteArrayOf(1, 1, 0, 0, 63, 0)) + ByteArray(3_000) { (it % 200 + 1).toByte() }

    private fun box(type: String, body: ByteArray): ByteArray =
        java.nio.ByteBuffer.allocate(8).putInt(body.size + 8).put(type.toByteArray(Charsets.ISO_8859_1)).array() + body

    private fun mp4Of(vararg inMoov: ByteArray): ByteArray =
        box("ftyp", "isom".toByteArray() + ByteArray(4)) + box("mdat", ByteArray(4_000) { it.toByte() }) +
            box("moov", inMoov.fold(box("mvhd", ByteArray(100))) { all, one -> all + one })

    /** A phone's video: the place in moov/udta/©xyz. */
    fun locatedMp4(blanked: Boolean): ByteArray {
        val place = box("\u00A9xyz", byteArrayOf(0, 18, 0x15, 0xC7.toByte()) + "+28.6129+077.2295/".toByteArray())
        return mp4Of(box("udta", place.blank(4, place.size, blanked)))
    }

    /** One tagged as iTunes does: moov/udta/meta/ilst/©xyz, which Android blanks but for four bytes. */
    fun taggedMp4(blanked: Boolean): ByteArray {
        val place = box("\u00A9xyz", box("data", ByteArray(8) + "+28.6129+077.2295/".toByteArray()))
        place.blank(4, 8, blanked).blank(12, place.size, blanked)
        return mp4Of(box("udta", box("meta", ByteArray(4) + box("hdlr", ByteArray(24)) + box("ilst", place))))
    }

    fun text(n: Int): ByteArray = ByteArray(n) { ('a' + it % 26).code.toByte() }
}

internal fun assertBytes(what: String, expected: ByteArray, actual: ByteArray) {
    assertEquals("$what: length", expected.size, actual.size)
    if (!expected.contentEquals(actual)) throw AssertionError("$what: content differs")
}
