package app.hida.vault.core

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Serves decrypted vault media as `content://<package>.vaultmedia/<token>` without ever writing
 * plaintext to storage. [openFile] returns a seekable descriptor from
 * [StorageManager.openProxyFileDescriptor]; every read is answered by decrypting the 256 KiB
 * chunk that holds the requested bytes. Coil and Media3 ExoPlayer (ContentDataSource) both read
 * content URIs through the ContentResolver.
 *
 * Not exported. Tokens are random, live only in memory, and are dropped when the vault locks
 * ([VaultMediaRegistry.revokeAll], called from [CryptoManager.lockVault]); every open
 * descriptor is closed at the same moment, so a player holding a URI gets EIO after a lock.
 * `grantUriPermissions` is on only so [Vault.openDocumentExternally] can hand one document to
 * an external viewer with a one-off read grant.
 *
 * Declared in the app manifest as
 * `<provider android:name="app.hida.vault.core.VaultMediaProvider"
 *  android:authorities="${'$'}{applicationId}.vaultmedia" android:exported="false"
 *  android:grantUriPermissions="true" />`.
 */
class VaultMediaProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = VaultMediaRegistry.lookup(uri)?.mimeType

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val entry = VaultMediaRegistry.lookup(uri) ?: return null
        val ctx = context ?: return null
        val crypto = CryptoManager.getInstance(ctx)
        if (!crypto.isVaultUnlocked()) return null
        val size = runCatching { VaultFileReader(entry.file, crypto).use { (it.size - entry.start).coerceAtLeast(0) } }
            .getOrNull() ?: return null
        val columns = projection?.filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
            ?.toTypedArray()
            ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map { if (it == OpenableColumns.SIZE) size else entry.displayName })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read-only")
        val entry = VaultMediaRegistry.lookup(uri) ?: throw FileNotFoundException("Unknown media")
        val ctx = context ?: throw FileNotFoundException("No context")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) throw FileNotFoundException("Requires Android 8")
        val crypto = CryptoManager.getInstance(ctx)
        if (!crypto.isVaultUnlocked()) throw FileNotFoundException("Vault is locked")
        val reader = try {
            VaultFileReader(entry.file, crypto)
        } catch (e: Exception) {
            throw FileNotFoundException("Cannot open media")
        }
        VaultMediaRegistry.track(reader)
        val callback = object : ProxyFileDescriptorCallback() {
            private val length = (reader.size - entry.start).coerceAtLeast(0)

            override fun onGetSize(): Long = length

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                if (offset >= length) return 0
                val want = minOf(size.toLong(), length - offset).toInt()
                var done = 0
                try {
                    while (done < want) {
                        val n = reader.read(entry.start + offset + done, data, done, want - done)
                        if (n <= 0) break
                        done += n
                    }
                } catch (_: Exception) {
                    throw ErrnoException("onRead", OsConstants.EIO)
                }
                return done
            }

            override fun onRelease() {
                VaultMediaRegistry.untrack(reader)
                reader.close()
            }
        }
        val storage = ctx.getSystemService(StorageManager::class.java)
        return try {
            storage.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, callback, ProxyThreads.next())
        } catch (e: Exception) {
            VaultMediaRegistry.untrack(reader)
            reader.close()
            throw FileNotFoundException("Cannot open proxy descriptor")
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}

/** Proxy-descriptor callbacks run on these threads, never on the main thread. */
private object ProxyThreads {
    private const val COUNT = 3
    private val counter = AtomicInteger()
    private val handlers: List<Handler> by lazy {
        List(COUNT) { i -> Handler(HandlerThread("HidaVaultMedia-$i").apply { start() }.looper) }
    }

    fun next(): Handler = handlers[Math.floorMod(counter.getAndIncrement(), COUNT)]
}

/** In-memory token table behind [VaultMediaProvider]. */
internal object VaultMediaRegistry {

    data class Entry(
        val file: File,
        val start: Long,
        val mimeType: String,
        val displayName: String,
    )

    private val entries = ConcurrentHashMap<String, Entry>()
    /** Stable tokens for thumbnails so the image loader's memory cache hits across recompositions. */
    private val thumbTokens = ConcurrentHashMap<String, String>()
    private val openReaders: MutableSet<VaultFileReader> =
        Collections.newSetFromMap(ConcurrentHashMap())
    private val random = SecureRandom()

    fun authority(context: Context): String = "${context.packageName}.vaultmedia"

    fun mimeFor(file: File, fallback: String = "application/octet-stream"): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: fallback

    fun register(context: Context, entry: Entry): Uri {
        val token = newToken()
        entries[token] = entry
        return uriFor(context, token)
    }

    fun registerThumbnail(context: Context, key: String, entry: Entry): Uri {
        val token = thumbTokens.compute(key) { _, existing ->
            if (existing != null && entries[existing]?.file == entry.file) existing
            else newToken().also { entries[it] = entry }
        }!!
        return uriFor(context, token)
    }

    fun lookup(uri: Uri): Entry? {
        val token = uri.pathSegments.singleOrNull() ?: return null
        return entries[token]
    }

    fun release(uri: Uri) {
        val token = uri.pathSegments.singleOrNull() ?: return
        entries.remove(token)
    }

    fun track(reader: VaultFileReader) {
        openReaders.add(reader)
    }

    fun untrack(reader: VaultFileReader) {
        openReaders.remove(reader)
    }

    /** Forget every token and close every open descriptor's reader (zeroes cached plaintext). */
    fun revokeAll() {
        entries.clear()
        thumbTokens.clear()
        val readers = openReaders.toList()
        openReaders.clear()
        readers.forEach {
            try {
                it.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun newToken(): String {
        val b = ByteArray(16)
        random.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun uriFor(context: Context, token: String): Uri =
        Uri.Builder().scheme("content").authority(authority(context)).appendPath(token).build()
}
