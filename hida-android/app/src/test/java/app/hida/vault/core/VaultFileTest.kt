package app.hida.vault.core

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.util.Random

class VaultFileTest {

    private val chunk = CryptoManager.CHUNK_SIZE
    private val encChunk = CryptoManager.ENCRYPTED_CHUNK_SIZE
    private val rnd = Random(42)
    private lateinit var dir: File
    private lateinit var crypto: CryptoManager

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("hida-vaultfile").toFile()
        crypto = Fixture().crypto().apply { setupVault("482915") }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }

    private fun writeV2(pt: ByteArray, name: String, input: InputStream = ByteArrayInputStream(pt)): File =
        File(dir, name).also { f -> FileOutputStream(f).use { VaultFileFormat.encrypt(crypto, input, it) } }

    /** The layout v2.x wrote: nonce, then chunks with no associated data. */
    private fun writeLegacy(pt: ByteArray, name: String, nonce: ByteArray = crypto.generateNonce()): File =
        File(dir, name).also { f ->
            FileOutputStream(f).use { out ->
                out.write(nonce)
                var off = 0
                var i = 0L
                while (off < pt.size) {
                    val end = minOf(off + chunk, pt.size)
                    out.write(crypto.encryptChunk(pt.copyOfRange(off, end), nonce, i))
                    off = end
                    i++
                }
            }
        }

    /** Both ways of reading, which must agree. */
    private fun readAll(f: File, c: CryptoManager = crypto): ByteArray {
        val stream = ChunkedDecryptionInputStream(f, c).use { it.readBytes() }
        assertArrayEquals("read through at once", stream, readThrough(f, c))
        return stream
    }

    private fun readThrough(f: File, c: CryptoManager = crypto): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        VaultFileReader(f, c).use { it.readThrough(out::write) }
        return out.toByteArray()
    }

    private fun assertRefused(what: String, f: File, c: CryptoManager = crypto) {
        try {
            readAll(f, c)
            fail("$what was accepted")
        } catch (_: java.io.IOException) {
        }
    }

    private fun file(name: String, content: ByteArray) = File(dir, name).also { it.writeBytes(content) }

    /** Hands out at most 7 bytes per read call. */
    private class Dribble(private val b: ByteArray) : InputStream() {
        private var p = 0
        override fun read(): Int = if (p >= b.size) -1 else b[p++].toInt() and 0xFF
        override fun read(d: ByteArray, o: Int, l: Int): Int {
            if (p >= b.size) return -1
            val n = minOf(7, l, b.size - p)
            System.arraycopy(b, p, d, o, n)
            p += n
            return n
        }
    }

    @Test
    fun both_layouts_round_trip_at_every_chunk_edge() {
        for (n in listOf(0, 1, 15, 16, 17, 1000, chunk - 1, chunk, chunk + 1, 2 * chunk, 2 * chunk + 5, 3 * chunk)) {
            val pt = random(n)
            val v2 = writeV2(pt, "v2_$n")
            val chunks = if (n == 0) 1 else (n + chunk - 1) / chunk
            assertEquals("v2 length for $n", 16L + n + 16L * chunks, v2.length())
            assertArrayEquals("v2 round trip $n", pt, readAll(v2))
            VaultFileReader(v2, crypto).use { r ->
                assertEquals(n.toLong(), r.size)
                assertEquals(-1, r.read(n.toLong(), ByteArray(4), 0, 4))
                if (n > 10) repeat(30) {
                    val pos = rnd.nextInt(n)
                    val len = 1 + rnd.nextInt(minOf(n - pos, 300_000))
                    val buf = ByteArray(len)
                    var done = 0
                    while (done < len) {
                        val k = r.read(pos.toLong() + done, buf, done, len - done)
                        if (k <= 0) break
                        done += k
                    }
                    assertEquals(len, done)
                    assertArrayEquals("random access $n@$pos+$len", pt.copyOfRange(pos, pos + len), buf)
                }
            }
            assertArrayEquals("legacy round trip $n", pt, readAll(writeLegacy(pt, "legacy_$n")))
        }
    }

    @Test
    fun writer_handles_a_source_that_returns_short_reads() {
        val pt = random(chunk + 12345)
        assertArrayEquals(pt, readAll(writeV2(pt, "dribble", Dribble(pt))))
    }

    @Test
    fun tampered_v2_files_are_refused() {
        val pt = random(3 * chunk + 77)
        val enc = writeV2(pt, "big").readBytes()
        for (keep in 1..3) {
            assertRefused("cut after chunk $keep", file("cut$keep", enc.copyOf(16 + keep * encChunk)))
        }
        assertRefused("cut to the header", file("cut0", enc.copyOf(16)))
        assertRefused("cut to 12 bytes", file("cut12", enc.copyOf(12)))
        assertRefused("cut to 5 bytes", file("cut5", enc.copyOf(5)))
        assertRefused("cut inside the last chunk", file("cutmid", enc.copyOf(enc.size - 5)))
        assertRefused("header stripped", file("strip", enc.copyOfRange(4, enc.size)))

        val swapped = enc.copyOf()
        System.arraycopy(enc, 16 + encChunk, swapped, 16, encChunk)
        System.arraycopy(enc, 16, swapped, 16 + encChunk, encChunk)
        assertRefused("chunks swapped", file("swap", swapped))

        val flipped = enc.copyOf()
        flipped[16 + 2 * encChunk + 100] = (flipped[16 + 2 * encChunk + 100].toInt() xor 1).toByte()
        assertRefused("bit flipped", file("flip", flipped))

        assertRefused("chunk appended", file("append", enc + enc.copyOfRange(16, 16 + encChunk)))

        val other = Fixture().crypto().apply { setupVault("482915") }
        assertRefused("another vault's key", File(dir, "big"), other)
    }

    @Test
    fun a_cut_file_fails_at_its_end_but_earlier_bytes_are_never_wrong() {
        val pt = random(3 * chunk + 77)
        val enc = writeV2(pt, "big").readBytes()
        val cut = file("cut2", enc.copyOf(16 + 2 * encChunk))
        VaultFileReader(cut, crypto).use { r ->
            val buf = ByteArray(1000)
            assertEquals(1000, r.read(500, buf, 0, 1000))
            assertArrayEquals(pt.copyOfRange(500, 1500), buf)
            try {
                r.read(chunk + 10L, buf, 0, 10)
                fail("the last chunk of a cut file must not authenticate")
            } catch (_: java.io.IOException) {
            }
        }
    }

    @Test
    fun legacy_files_keep_working_and_cannot_be_impersonated() {
        val pt = random(3 * chunk + 77)
        // A v2.x file whose random nonce happens to start with the version 2 marker.
        val unlucky = byteArrayOf(0x48, 0x49, 0x44, 0x02) + random(8)
        assertArrayEquals(pt, readAll(writeLegacy(pt, "unlucky", unlucky)))

        val le = writeLegacy(pt, "legacy").readBytes()
        // Documented limit of the old layout: a cut exactly between chunks reads as a shorter file.
        assertArrayEquals(pt.copyOf(chunk), readAll(file("lcut", le.copyOf(12 + encChunk))))
        assertRefused("legacy cut inside a chunk", file("lcutmid", le.copyOf(le.size - 3)))
        assertRefused("legacy trailing fragment", file("ltail", le.copyOf(12 + encChunk + 9)))
    }

    @Test
    fun reads_fail_once_the_vault_locks() {
        val pt = random(chunk + 10)
        val f = writeV2(pt, "locked")
        val reader = VaultFileReader(f, crypto)
        crypto.lockVault()
        try {
            reader.read(chunk + 1L, ByteArray(4), 0, 4)
            fail("read after lock")
        } catch (_: java.io.IOException) {
        } finally {
            reader.close()
        }
        assertRefused("open while locked", f)
    }

    @Test
    fun stream_skip_and_offsets() {
        val pt = random(2 * chunk + 9)
        val f = writeV2(pt, "skip")
        ChunkedDecryptionInputStream(f, crypto).use { s ->
            assertEquals(chunk + 9L, s.skip(chunk + 9L))
            assertEquals(pt[chunk + 9].toInt() and 0xFF, s.read())
            assertTrue(s.available() > 0)
        }
    }

    @Test
    fun plaintext_size_is_read_from_the_length_alone() {
        for (n in listOf(0, 1, 838, chunk - 1, chunk, chunk + 1, 3 * chunk + 17)) {
            val f = writeV2(random(n), "size-$n")
            assertEquals("size of $n bytes", n.toLong(), VaultFileFormat.plaintextSize(f.length()))
        }
        assertEquals(0L, VaultFileFormat.plaintextSize(0L))
    }

    @Test
    fun many_chunks_at_once_come_out_in_order_and_wiped() {
        val pt = random(23 * chunk + 5)
        val f = writeV2(pt, "many")
        assertArrayEquals(pt, readThrough(f))
        val seen = ArrayList<ByteArray>()
        VaultFileReader(f, crypto).use { reader -> reader.readThrough { seen += it } }
        assertEquals(24, seen.size)
        assertTrue("what was handed out is wiped", seen.all { bytes -> bytes.all { it == 0.toByte() } })
    }

    @Test
    fun a_failure_anywhere_ends_reading_through_with_only_true_bytes() {
        val pt = random(12 * chunk)
        val f = writeV2(pt, "hurt")
        f.writeBytes(f.readBytes().also { it[16 + 7 * encChunk + 99] = (it[16 + 7 * encChunk + 99].toInt() xor 1).toByte() })
        fun until(what: String, chunks: Int, consume: (Int) -> Unit = {}) {
            val out = java.io.ByteArrayOutputStream()
            var n = 0
            try {
                VaultFileReader(f, crypto).use { r -> r.readThrough { out.write(it); consume(++n) } }
                fail(what)
            } catch (_: java.io.IOException) {
            }
            assertArrayEquals(what, pt.copyOf(chunks * chunk), out.toByteArray())
        }
        until("a damaged chunk", 7)
        until("the one who reads it", 3) { if (it == 3) throw java.io.IOException("No space left on device") }
        until("the vault locks", 2) { if (it == 2) crypto.lockVault() }
    }

    @Test
    fun a_source_that_breaks_far_into_the_file_breaks_the_writing() {
        val source = object : InputStream() {
            var left = 9 * chunk + 1
            override fun read(): Int = throw java.io.IOException("gone")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left == 0) throw java.io.IOException("gone")
                return minOf(len, left).also { left -= it }
            }
        }
        try {
            writeV2(ByteArray(0), "broken", source)
            fail("the file is not whole")
        } catch (_: java.io.IOException) {
        }
    }
}
