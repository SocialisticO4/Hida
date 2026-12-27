package app.hida.vault.core

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultKdfTest {

    /** RFC 9106 section 5.3: proves the Argon2id implementation Hida ships. */
    @Test
    fun argon2id_matches_rfc9106_vector() {
        val generator = Argon2BytesGenerator()
        generator.init(
            Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(ByteArray(16) { 2 })
                .withSecret(ByteArray(8) { 3 })
                .withAdditional(ByteArray(12) { 4 })
                .withMemoryAsKB(32)
                .withIterations(3)
                .withParallelism(4)
                .build()
        )
        val out = ByteArray(32)
        generator.generateBytes(ByteArray(32) { 1 }, out)
        assertEquals("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659", hex(out))
    }

    /** Reference implementation test (phc-winner-argon2 test.c), through Hida's own wrapper at
     *  its real floor of 64 MiB: $argon2id$v=19$m=65536,t=2,p=1$c29tZXNhbHQ$CTFhFdXP... */
    @Test
    fun wrapper_matches_reference_vector_at_64_mib() {
        val out = VaultKdf.argon2id(
            "password".toByteArray(), "somesalt".toByteArray(), KdfParams(65536, 2, 1, 1),
        )
        assertEquals("09316115d5cf24ed5a15a31a3ba326e5cf32edc24702987c02b6566f61913cf7", hex(out))
    }

    @Test
    fun params_round_trip_and_reject_out_of_range() {
        val p = KdfParams(131072, 2, 1, 40)
        assertEquals("argon2id-v13;m=131072;t=2;p=1;hmac-sha256;r=40", p.encode())
        assertEquals(p, KdfParams.decode(p.encode()))
        assertEquals(KdfParams(65536, 3, 4, 12), KdfParams.decode("argon2id-v13;m=65536;t=3;p=4;hmac-sha256;r=12"))
        // Below the floors, above the ceilings, malformed.
        assertNull(KdfParams.decode("argon2id-v13;m=1024;t=1;p=1;hmac-sha256;r=1"))
        assertNull(KdfParams.decode("argon2id-v13;m=65536;t=0;p=1;hmac-sha256;r=1"))
        assertNull(KdfParams.decode("argon2id-v13;m=65536;t=1;p=1;hmac-sha256;r=0"))
        assertNull(KdfParams.decode("argon2id-v13;m=9999999;t=1;p=1;hmac-sha256;r=1"))
        assertNull(KdfParams.decode("argon2id-v13;m=65536;t=999;p=1;hmac-sha256;r=1"))
        assertNull(KdfParams.decode("argon2i;m=65536;t=1;p=1;hmac-sha256;r=1"))
        assertNull(KdfParams.decode("argon2id-v13;m=65536;t=1;p=1;r=1"))
        assertNull(KdfParams.decode(""))
    }

    @Test
    fun calibration_choices() {
        val heap256 = 256L * 1024 * 1024
        val heap512 = 512L * 1024 * 1024
        // Mid-range phone, TEE: 2 ms per HMAC, 400 ms per 64 MiB pass.
        assertEquals(KdfParams(65536, 1, 1, 150), VaultKdf.choose(2_000_000, 400, heap256))
        // Faster phone, default heap: memory cannot grow (a third of 256 MiB < 128 MiB), passes do.
        assertEquals(KdfParams(65536, 3, 1, 150), VaultKdf.choose(2_000_000, 200, heap256))
        // Same phone with a 512 MiB heap: memory doubles before passes are added.
        assertEquals(KdfParams(131072, 1, 1, 150), VaultKdf.choose(2_000_000, 200, heap512))
        // StrongBox: 60 ms per HMAC gives few rounds.
        assertEquals(5, VaultKdf.choose(60_000_000, 400, heap256).pepperRounds)
        // Very slow phone: never below 64 MiB / 1 pass / 1 round.
        assertEquals(KdfParams(65536, 1, 1, 1), VaultKdf.choose(900_000_000, 5000, heap256))
        // Absurdly fast measurements are clamped.
        val fast = VaultKdf.choose(1, 1, 4L * 1024 * 1024 * 1024)
        assertEquals(KdfParams.MAX_MEMORY_KIB, fast.memoryKiB)
        assertEquals(KdfParams.MAX_ITERATIONS, fast.iterations)
        assertEquals(KdfParams.MAX_PEPPER_ROUNDS, fast.pepperRounds)
        // Every choice is one the reader accepts.
        listOf(VaultKdf.choose(2_000_000, 400, heap256), fast).forEach { assertEquals(it, KdfParams.decode(it.encode())) }
    }

    @Test
    fun pepper_chain_depends_on_key_salt_secret_and_rounds() {
        val keys = FakeHardwareKeys()
        keys.generateHmacKey("a"); keys.generateHmacKey("b")
        val secret = "123456".toByteArray(); val salt = ByteArray(16) { 9 }
        val base = VaultKdf.pepperChain(keys, secret, salt, 3, "a")
        assertArrayEquals(base, VaultKdf.pepperChain(keys, secret, salt, 3, "a"))
        assertFalse(base.contentEquals(VaultKdf.pepperChain(keys, secret, salt, 2, "a")))
        assertFalse(base.contentEquals(VaultKdf.pepperChain(keys, secret, salt, 3, "b")))
        assertFalse(base.contentEquals(VaultKdf.pepperChain(keys, secret, ByteArray(16) { 8 }, 3, "a")))
        assertFalse(base.contentEquals(VaultKdf.pepperChain(keys, "123457".toByteArray(), salt, 3, "a")))
        assertEquals(32, base.size)
    }

    @Test
    fun secret_rules() {
        assertFalse(VaultKdf.isValidSecret("12345"))
        assertTrue(VaultKdf.isValidSecret("123456"))
        assertTrue(VaultKdf.isValidSecret("correct horse battery staple"))
        assertTrue(VaultKdf.isValidSecret("x".repeat(128)))
        assertFalse(VaultKdf.isValidSecret("x".repeat(129)))
        assertTrue(VaultKdf.isDigitsOnly("0123456789"))
        assertFalse(VaultKdf.isDigitsOnly("12345a"))
        // Composed and decomposed forms of the same text normalise to one secret.
        assertEquals(VaultKdf.normalize("caf\u00e9-pass"), VaultKdf.normalize("cafe\u0301-pass"))
        assertNotEquals("caf\u00e9-pass", "cafe\u0301-pass")
    }
}
