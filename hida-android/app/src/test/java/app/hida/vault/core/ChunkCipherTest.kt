package app.hida.vault.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** Android 8 has no ChaCha20-Poly1305 of its own, so Bouncy Castle stands in: a vault must read the same with both. */
class ChunkCipherTest {
    private val random = Random(7)
    private fun bytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
    private fun unhex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val ways: Map<String, (Int, ByteArray, ByteArray, ByteArray, ByteArray?) -> ByteArray> = mapOf(
        "system" to { mode, key, nonce, input, aad -> ChunkCipher.bySystem("ChaCha20-Poly1305", mode, SecretKeySpec(key, "ChaCha20"), nonce, input, aad) },
        "Bouncy Castle" to { mode, key, nonce, input, aad -> ChunkCipher.byBouncyCastle(mode, SecretKeySpec(key, "ChaCha20"), nonce, input, aad) },
    )

    @Test
    fun both_give_the_standards_own_example() {
        // RFC 8439, 2.8.2.
        val key = ByteArray(32) { (0x80 + it).toByte() }
        val nonce = unhex("070000004041424344454647")
        val aad = unhex("50515253c0c1c2c3c4c5c6c7")
        val text = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."
        for ((name, cipher) in ways) {
            val sealed = cipher(Cipher.ENCRYPT_MODE, key, nonce, text.toByteArray(), aad)
            assertEquals(name, "d31a8d34648e60db7b86afbc53ef7ec2", hex(sealed.copyOf(16)))
            assertEquals(name, "1ae10b594f09e26a7e902ecbd0600691", hex(sealed.copyOfRange(sealed.size - 16, sealed.size)))
        }
    }

    @Test
    fun each_reads_what_the_other_wrote() {
        val chunk = CryptoManager.CHUNK_SIZE
        for (size in listOf(0, 1, 15, 16, 17, 63, 64, 65, 4_096, chunk - 1, chunk)) for (aad in listOf(null, ByteArray(0), bytes(20))) {
            val key = bytes(32)
            val nonce = bytes(12)
            val plain = bytes(size)
            val sealed = ways.mapValues { (_, cipher) -> cipher(Cipher.ENCRYPT_MODE, key, nonce, plain, aad) }
            assertArrayEquals("$size bytes", sealed["system"], sealed["Bouncy Castle"])
            for ((name, cipher) in ways) assertArrayEquals("$name, $size bytes", plain, cipher(Cipher.DECRYPT_MODE, key, nonce, sealed.getValue("system"), aad))
        }
    }

    @Test
    fun both_refuse_anything_that_was_changed() {
        val key = bytes(32)
        val nonce = bytes(12)
        val aad = bytes(8)
        val sealed = ways.getValue("system")(Cipher.ENCRYPT_MODE, key, nonce, bytes(1_000), aad)
        fun flipped(b: ByteArray, at: Int) = b.clone().also { it[at] = (it[at].toInt() xor 1).toByte() }
        for ((name, cipher) in ways) {
            fun refused(what: String, k: ByteArray = key, n: ByteArray = nonce, input: ByteArray = sealed, a: ByteArray? = aad) {
                try {
                    cipher(Cipher.DECRYPT_MODE, k, n, input, a)
                    fail("$name accepted $what")
                } catch (_: AEADBadTagException) {
                }
            }
            refused("a changed byte", input = flipped(sealed, 500))
            refused("a changed tag", input = flipped(sealed, sealed.size - 1))
            refused("a cut chunk", input = sealed.copyOf(sealed.size - 1))
            refused("less than a tag", input = sealed.copyOf(10))
            refused("another key", k = flipped(key, 0))
            refused("another nonce", n = flipped(nonce, 0))
            refused("other data beside it", a = flipped(aad, 0))
            refused("no data beside it", a = null)
        }
    }

    @Test
    fun the_name_the_device_knows_is_used() {
        assertEquals("ChaCha20-Poly1305", ChunkCipher.knownName(listOf("ChaCha20-Poly1305", "ChaCha20/Poly1305/NoPadding")))
        assertEquals("ChaCha20-Poly1305", ChunkCipher.knownName(listOf("NoSuchCipher", "ChaCha20-Poly1305")))
        assertNull(ChunkCipher.knownName(listOf("NoSuchCipher", "Nor/This/One")))
    }
}
