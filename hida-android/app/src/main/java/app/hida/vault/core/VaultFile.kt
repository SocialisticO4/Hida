package app.hida.vault.core

import android.media.MediaDataSource
import android.os.Process
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.io.RandomAccessFile
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * On-disk file formats for everything in `files/secure_media/` (and the encrypted thumbnail
 * cache). Both use ChaCha20-Poly1305 over 256 KiB plaintext chunks with nonce_i = master XOR i.
 *
 * Legacy (every file written before this version, still read):
 *   [12-byte master nonce][chunk 0 ct+tag]...[chunk n-1 ct+tag]
 *   No associated data. A file cut at a chunk boundary decrypts as a shorter valid file.
 *
 * Version 2 (every file written from now on):
 *   ["HID" 0x02][12-byte master nonce][chunk 0 ct+tag]...[chunk n-1 ct+tag]
 *   AAD of every chunk = the 4 header bytes || final flag (0x01 on the last chunk, else 0x00).
 *   There is always at least one chunk; an empty file is one final chunk of 0 bytes (tag only).
 *   Cutting the file at a chunk boundary leaves a last chunk whose tag was computed with flag 0,
 *   so it fails authentication; removing the header makes every chunk fail (AAD changes).
 */
internal object VaultFileFormat {
    val MAGIC_V2 = byteArrayOf(0x48, 0x49, 0x44, 0x02)
    const val HEADER_V2 = 4 + CryptoManager.NONCE_SIZE
    const val HEADER_LEGACY = CryptoManager.NONCE_SIZE

    private val AAD_MIDDLE = MAGIC_V2 + 0.toByte()
    private val AAD_FINAL = MAGIC_V2 + 1.toByte()

    fun aad(isFinal: Boolean): ByteArray = if (isFinal) AAD_FINAL else AAD_MIDDLE

    /**
     * The plaintext length of a version-2 vault file [length] bytes long: less the header and one
     * tag per chunk, read from the length alone. Exact for version 2, within 4 bytes for legacy
     * files; for showing a file's size without opening it.
     */
    fun plaintextSize(length: Long): Long {
        val body = (length - HEADER_V2).coerceAtLeast(0L)
        val enc = CryptoManager.ENCRYPTED_CHUNK_SIZE.toLong()
        return body / enc * CryptoManager.CHUNK_SIZE + (body % enc - CryptoManager.AUTH_TAG_SIZE).coerceAtLeast(0L)
    }

    /**
     * Encrypts [input] to [output] in format version 2. Does not close either stream. Both are used
     * on the calling thread only, in order; the chunks in between are encrypted several at a time.
     */
    fun encrypt(crypto: CryptoManager, input: InputStream, output: OutputStream) {
        val nonce = crypto.generateNonce()
        output.write(MAGIC_V2)
        output.write(nonce)
        val src = PushbackInputStream(input, 1)
        val buffers = ArrayList<ByteArray>()
        val free = ArrayDeque<ByteArray>()
        val queue = ChunkQueue()
        try {
            var index = 0L
            while (true) {
                val buffer = free.removeLastOrNull() ?: ByteArray(CryptoManager.CHUNK_SIZE).also { buffers += it }
                // Fill loop: a single read() may return fewer bytes than asked (SAF, USB, slow
                // providers). A short chunk anywhere but the end would corrupt the layout.
                var filled = 0
                while (filled < buffer.size) {
                    val n = src.read(buffer, filled, buffer.size - filled)
                    if (n == -1) break
                    filled += n
                }
                val isFinal = if (filled < buffer.size) {
                    true
                } else {
                    val next = src.read()
                    if (next == -1) true else { src.unread(next); false }
                }
                val at = index++
                queue.add(alone = isFinal && at == 0L) {
                    val chunk = if (filled == buffer.size) buffer else buffer.copyOf(filled)
                    try {
                        buffer to crypto.encryptChunk(chunk, nonce, at, aad(isFinal))
                    } finally {
                        if (chunk !== buffer) chunk.fill(0)
                    }
                }
                while (queue.isFull || isFinal && !queue.isEmpty) {
                    val (done, encrypted) = queue.next()
                    output.write(encrypted)
                    free += done
                }
                if (isFinal) break
            }
        } finally {
            // Not before the last worker is through with them.
            queue.abandon()
            buffers.forEach { it.fill(0) }
        }
    }
}

/**
 * Chunks of one file being encrypted or decrypted on several cores at once, handed back in the order
 * they were added. For passes over a whole file; the caller reads and writes, so storage sees one
 * thread and one direction as before.
 */
private class ChunkQueue {
    private val waiting = ArrayDeque<Future<Pair<ByteArray, ByteArray>>>()

    val isEmpty: Boolean get() = waiting.isEmpty()
    val isFull: Boolean get() = waiting.size > CORES

    /** [alone] work is done right here: most files next to a photo are one small chunk. */
    fun add(alone: Boolean, work: () -> Pair<ByteArray, ByteArray>) {
        val task = FutureTask(work)
        if (alone) task.run() else workers.execute(task)
        waiting += task
    }

    fun next(): Pair<ByteArray, ByteArray> = try {
        waiting.removeFirst().get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    /** Waits for what is still being worked on and wipes what comes of it. */
    fun abandon() {
        waiting.forEach { task -> runCatching { task.get() }.onSuccess { it.first.fill(0); it.second.fill(0) } }
        waiting.clear()
    }

    private companion object {
        /** One core is left to the caller and the UI. Four chunks at once keep memory under 3 MB. */
        val CORES = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)

        val workers = ThreadPoolExecutor(CORES, CORES, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) { work ->
            thread(start = false, isDaemon = true, name = "HidaChunks") {
                // Drawing the screen goes first while a large file is moved. A thread that ended here
                // would take its chunk with it and leave the caller waiting for ever.
                try { Process.setThreadPriority(Process.THREAD_PRIORITY_LESS_FAVORABLE) } catch (_: Throwable) {}
                work.run()
            }
        }.apply { allowCoreThreadTimeOut(true) }
    }
}

/**
 * Random-access decryption of a vault file in either format. Holds at most one decrypted chunk
 * in memory and zeroes it on eviction and on [close]. Thread-safe.
 */
internal class VaultFileReader(file: File, private val crypto: CryptoManager) : Closeable {

    private val raf = RandomAccessFile(file, "r")
    private val nonce: ByteArray
    private val headerSize: Int
    private val isV2: Boolean
    private val chunkCount: Long
    private val bodyLength: Long

    /** Plaintext length in bytes. */
    val size: Long

    private var cachedIndex = -1L
    private var cached: ByteArray? = null
    private var closed = false

    init {
        try {
            val length = raf.length()
            val head = ByteArray(minOf(VaultFileFormat.HEADER_V2.toLong(), length).toInt())
            readFullyAt(0, head)
            val hasMagic = head.size >= 4 && (0 until 4).all { head[it] == VaultFileFormat.MAGIC_V2[it] }

            var chosen: Layout? = null
            if (hasMagic && head.size == VaultFileFormat.HEADER_V2) {
                val v2 = layout(length - VaultFileFormat.HEADER_V2, minLastChunk = CryptoManager.AUTH_TAG_SIZE)
                if (v2 != null && v2.chunks >= 1) {
                    val candidate = v2.copy(v2 = true, header = VaultFileFormat.HEADER_V2, nonce = head.copyOfRange(4, 16))
                    if (verifiesFirstChunk(candidate)) chosen = candidate
                }
            }
            if (chosen == null) {
                // Legacy files carry no marker. A legacy file starting with the v2 magic by
                // chance (1 in 2^32) is still read, but only if its first chunk authenticates,
                // so a v2 file with its tail cut off can never be passed off as legacy.
                if (head.size < VaultFileFormat.HEADER_LEGACY) throw IOException("Vault file too short")
                val legacy = layout(length - VaultFileFormat.HEADER_LEGACY, minLastChunk = CryptoManager.AUTH_TAG_SIZE + 1)
                    ?: throw IOException("Vault file has an invalid length")
                val candidate = legacy.copy(v2 = false, header = VaultFileFormat.HEADER_LEGACY, nonce = head.copyOf(12))
                if (hasMagic && (candidate.chunks == 0L || !verifiesFirstChunk(candidate))) {
                    throw IOException("Vault file failed authentication")
                }
                chosen = candidate
            }
            nonce = chosen.nonce
            headerSize = chosen.header
            isV2 = chosen.v2
            chunkCount = chosen.chunks
            bodyLength = length - chosen.header
            size = chosen.plaintextSize
        } catch (e: Throwable) {
            raf.close()
            cached?.fill(0)
            throw e
        }
    }

    private data class Layout(
        val chunks: Long,
        val plaintextSize: Long,
        val v2: Boolean = false,
        val header: Int = 0,
        val nonce: ByteArray = ByteArray(0),
    )

    private fun layout(body: Long, minLastChunk: Int): Layout? {
        if (body < 0) return null
        val enc = CryptoManager.ENCRYPTED_CHUNK_SIZE.toLong()
        val full = body / enc
        val rem = body % enc
        if (rem == 0L) return Layout(full, full * CryptoManager.CHUNK_SIZE)
        if (rem < minLastChunk) return null
        return Layout(full + 1, full * CryptoManager.CHUNK_SIZE + rem - CryptoManager.AUTH_TAG_SIZE)
    }

    private fun verifiesFirstChunk(c: Layout): Boolean {
        val body = raf.length() - c.header
        val len = minOf(CryptoManager.ENCRYPTED_CHUNK_SIZE.toLong(), body).toInt()
        val ct = ByteArray(len)
        readFullyAt(c.header.toLong(), ct)
        val aad = if (c.v2) VaultFileFormat.aad(isFinal = c.chunks == 1L) else null
        return try {
            val pt = crypto.decryptChunk(ct, c.nonce, 0, aad)
            cached?.fill(0)
            cached = pt
            cachedIndex = 0
            true
        } catch (e: IllegalStateException) {
            throw IOException("Vault is locked")
        } catch (_: Exception) {
            false
        }
    }

    private fun readFullyAt(position: Long, dst: ByteArray) {
        raf.seek(position)
        var off = 0
        while (off < dst.size) {
            val n = raf.read(dst, off, dst.size - off)
            if (n == -1) throw IOException("Unexpected end of vault file")
            off += n
        }
    }

    private fun chunk(index: Long): ByteArray {
        if (index == cachedIndex) cached?.let { return it }
        val pt = decrypt(encryptedChunk(index), index)
        cached?.fill(0)
        cached = pt
        cachedIndex = index
        return pt
    }

    @Synchronized
    private fun encryptedChunk(index: Long): ByteArray {
        if (closed) throw IOException("Vault file closed")
        val enc = CryptoManager.ENCRYPTED_CHUNK_SIZE.toLong()
        val start = index * enc
        val ct = ByteArray(minOf(enc, bodyLength - start).toInt())
        readFullyAt(headerSize + start, ct)
        return ct
    }

    private fun decrypt(ct: ByteArray, index: Long): ByteArray {
        val aad = if (isV2) VaultFileFormat.aad(isFinal = index == chunkCount - 1) else null
        return try {
            crypto.decryptChunk(ct, nonce, index, aad)
        } catch (_: IllegalStateException) {
            throw IOException("Vault is locked")
        } catch (_: Exception) {
            throw IOException("Vault file failed authentication")
        }
    }

    /**
     * Copies up to [length] plaintext bytes starting at [position] into [dst]. Returns the
     * number of bytes copied, or -1 at or past the end.
     */
    @Synchronized
    fun read(position: Long, dst: ByteArray, offset: Int, length: Int): Int {
        if (closed) throw IOException("Vault file closed")
        if (position < 0) throw IOException("Negative position")
        if (position >= size) return -1
        if (length == 0) return 0
        var pos = position
        var off = offset
        var remaining = minOf(length.toLong(), size - position).toInt()
        var copied = 0
        while (remaining > 0) {
            val index = pos / CryptoManager.CHUNK_SIZE
            val within = (pos % CryptoManager.CHUNK_SIZE).toInt()
            val pt = chunk(index)
            val n = minOf(remaining, pt.size - within)
            if (n <= 0) throw IOException("Vault file layout mismatch")
            System.arraycopy(pt, within, dst, off, n)
            pos += n
            off += n
            remaining -= n
            copied += n
        }
        return copied
    }

    /**
     * Hands the whole plaintext to [consume], chunk by chunk and in order, on the calling thread.
     * Faster than reading it as a stream: chunks ahead are decrypted meanwhile. Each array is wiped
     * after its turn. Throws where [read] does, and as soon as the vault is locked, also when the
     * next chunk was ready; what was handed out before is authentic.
     */
    fun readThrough(consume: (ByteArray) -> Unit) {
        val queue = ChunkQueue()
        var done = 0L
        try {
            var next = 0L
            while (done < size) {
                while (next < chunkCount && !queue.isFull) {
                    val index = next++
                    val ct = encryptedChunk(index)
                    queue.add(alone = chunkCount == 1L) { ct to decrypt(ct, index) }
                }
                val plain = queue.next().second
                try {
                    if (!crypto.isVaultUnlocked()) throw IOException("Vault is locked")
                    consume(plain)
                } finally {
                    plain.fill(0)
                }
                done += plain.size
            }
        } finally {
            queue.abandon()
        }
        if (done != size) throw IOException("Vault file layout mismatch")
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        cached?.fill(0)
        cached = null
        cachedIndex = -1
        raf.close()
    }
}

/** Sequential plaintext stream over a [VaultFileReader], starting at [start]. */
internal class ChunkedDecryptionInputStream(
    private val reader: VaultFileReader,
    start: Long = 0,
) : InputStream() {

    constructor(file: File, cryptoManager: CryptoManager) : this(VaultFileReader(file, cryptoManager))

    private var position = start
    private var mark = start

    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n <= 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = reader.read(position, b, off, len)
        if (n > 0) position += n
        return n
    }

    override fun skip(n: Long): Long {
        if (n <= 0) return 0
        val skipped = minOf(n, (reader.size - position).coerceAtLeast(0))
        position += skipped
        return skipped
    }

    override fun available(): Int = (reader.size - position).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

    override fun markSupported(): Boolean = true

    override fun mark(readlimit: Int) {
        mark = position
    }

    override fun reset() {
        position = mark
    }

    override fun close() {
        reader.close()
    }
}

/**
 * Lets MediaMetadataRetriever / MediaExtractor read an encrypted file without a plaintext copy.
 * [start] skips a prefix (motion photos: the MP4 after the JPEG).
 */
internal class DecryptingMediaDataSource(
    private val reader: VaultFileReader,
    private val start: Long = 0,
) : MediaDataSource() {

    override fun getSize(): Long = (reader.size - start).coerceAtLeast(0)

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= getSize()) return -1
        return reader.read(start + position, buffer, offset, size)
    }

    override fun close() {
        reader.close()
    }
}
