package app.hida.vault.core

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.text.Normalizer

/**
 * Wrap format 3 key derivation:
 *
 *   h_1     = HMAC-SHA256(pepperKey, "Hida-v3-pepper" || 0x00 || salt || UTF-8(NFC(secret)))
 *   h_i     = HMAC-SHA256(pepperKey, h_{i-1})                       for i = 2 .. pepperRounds
 *   wrapKey = Argon2id(password = h_r, salt, t, m, p, 32 bytes)     (Argon2 v1.3)
 *
 * The pepper key is a non-exportable Android Keystore HMAC key, StrongBox when the device has
 * one. The HMAC chain is the part only this phone can compute; running it
 * [KdfParams.pepperRounds] times makes each guess cost real time inside the secure hardware,
 * which no amount of attacker hardware can parallelise. Argon2id then makes every guess
 * memory-hard on whatever hardware the attacker moves the HMAC outputs to.
 *
 * Argon2id comes from Bouncy Castle (`org.bouncycastle:bcprov-jdk18on`,
 * [Argon2BytesGenerator]): pure Java, so the APK carries no native library. It runs on one
 * thread and is several times slower than C, which is why the pass count is calibrated from 1
 * upward and p is fixed at 1 (lanes are computed one after another here, so p > 1 would only
 * help an attacker who does run them in parallel). The output depends only on the parameters,
 * never on the implementation.
 */
internal data class KdfParams(
    val memoryKiB: Int,
    val iterations: Int,
    val parallelism: Int,
    val pepperRounds: Int,
) {
    /** Stored beside the salt in secure_prefs and bound into the wrap's AES-GCM AAD. */
    fun encode(): String =
        "argon2id-v13;m=$memoryKiB;t=$iterations;p=$parallelism;hmac-sha256;r=$pepperRounds"

    companion object {
        fun decode(raw: String): KdfParams? {
            val parts = raw.split(';')
            if (parts.size != 6 || parts[0] != "argon2id-v13" || parts[4] != "hmac-sha256") return null
            fun field(s: String, name: String): Int? =
                s.takeIf { it.startsWith("$name=") }?.substringAfter('=')?.toIntOrNull()
            val m = field(parts[1], "m") ?: return null
            val t = field(parts[2], "t") ?: return null
            val p = field(parts[3], "p") ?: return null
            val r = field(parts[5], "r") ?: return null
            // Floors stop a tampered prefs file from steering the next re-wrap to weak values;
            // ceilings stop it from turning an unlock into a hang or an out-of-memory crash.
            if (m !in MIN_MEMORY_KIB..MAX_MEMORY_KIB || t !in MIN_ITERATIONS..MAX_ITERATIONS ||
                p !in 1..MAX_PARALLELISM || r !in 1..MAX_PEPPER_ROUNDS
            ) return null
            return KdfParams(m, t, p, r)
        }

        const val MIN_MEMORY_KIB = 64 * 1024
        const val MAX_MEMORY_KIB = 256 * 1024
        const val MIN_ITERATIONS = 1
        const val MAX_ITERATIONS = 12
        const val MAX_PARALLELISM = 4
        const val MAX_PEPPER_ROUNDS = 512

        /** Used before calibration has run (dummy KDF on a device with no vault yet). */
        val DEFAULT = KdfParams(MIN_MEMORY_KIB, MIN_ITERATIONS, 1, 1)
    }
}

internal object VaultKdf {

    private val PEPPER_LABEL = "Hida-v3-pepper".toByteArray(Charsets.US_ASCII) + 0.toByte()
    const val KEY_SIZE = 32

    // Calibration targets for one unlock on the phone doing the setup. Argon2id in pure Java
    // buys less per millisecond than C, so more of the budget goes to the Keystore HMAC chain,
    // which an attacker cannot run anywhere but on this phone.
    const val TARGET_ARGON_MS = 600L
    const val TARGET_PEPPER_MS = 300L

    const val MIN_SECRET_LENGTH = 6
    const val MAX_SECRET_LENGTH = 128

    /** Unicode NFC so the same passphrase typed on different keyboards derives the same key. */
    fun normalize(secret: String): String = Normalizer.normalize(secret, Normalizer.Form.NFC)

    fun isValidSecret(normalized: String): Boolean {
        val codePoints = normalized.codePointCount(0, normalized.length)
        return codePoints in MIN_SECRET_LENGTH..MAX_SECRET_LENGTH && normalized.none { it == '\u0000' }
    }

    fun isDigitsOnly(normalized: String): Boolean = normalized.isNotEmpty() && normalized.all { it in '0'..'9' }

    /** Full derivation. Returns 32 key bytes; the caller zeroes them. */
    fun deriveWrapKey(
        keys: HardwareKeys,
        secretUtf8: ByteArray,
        salt: ByteArray,
        params: KdfParams,
        pepperAlias: String,
    ): ByteArray {
        val peppered = pepperChain(keys, secretUtf8, salt, params.pepperRounds, pepperAlias)
        try {
            return argon2id(peppered, salt, params)
        } finally {
            peppered.fill(0)
        }
    }

    fun pepperChain(keys: HardwareKeys, secretUtf8: ByteArray, salt: ByteArray, rounds: Int, alias: String): ByteArray {
        val mac = keys.mac(alias) ?: throw IllegalStateException("Pepper key missing")
        mac.update(PEPPER_LABEL)
        mac.update(salt)
        var h = mac.doFinal(secretUtf8)
        repeat(rounds - 1) {
            val next = mac.doFinal(h)
            h.fill(0)
            h = next
        }
        return h
    }

    fun argon2id(password: ByteArray, salt: ByteArray, params: KdfParams): ByteArray =
        try {
            runArgon2(password, salt, params)
        } catch (_: OutOfMemoryError) {
            // The memory lives on the Java heap. One retry after a collection; a second failure
            // surfaces as a failed unlock, never as a crash.
            System.gc()
            try {
                runArgon2(password, salt, params)
            } catch (_: OutOfMemoryError) {
                throw IllegalStateException("Not enough memory for key derivation")
            }
        }

    private fun runArgon2(password: ByteArray, salt: ByteArray, params: KdfParams): ByteArray {
        val generator = Argon2BytesGenerator()
        generator.init(
            Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(params.memoryKiB)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)
                .build()
        )
        val out = ByteArray(KEY_SIZE)
        // generateBytes zeroes the generator's memory blocks before it returns.
        generator.generateBytes(password, out)
        return out
    }

    /**
     * Measures this phone and picks parameters: about [TARGET_ARGON_MS] of Argon2id and about
     * [TARGET_PEPPER_MS] of Keystore HMAC rounds. Never below 64 MiB and one pass, so a slow
     * phone gets a slower unlock, not weaker parameters. [maxHeapBytes] is the heap an app gets
     * without asking for a large one.
     */
    fun calibrate(keys: HardwareKeys, pepperAlias: String, maxHeapBytes: Long): KdfParams {
        // Keystore HMAC latency: about 1-3 ms in a TEE, tens of ms in StrongBox.
        val probeSalt = ByteArray(16)
        val pepperStart = System.nanoTime()
        pepperChain(keys, ByteArray(8), probeSalt, 4, pepperAlias).fill(0)
        val perHmacNs = (System.nanoTime() - pepperStart) / 4

        // Warm the JIT on a small instance first; an interpreted first run would measure several
        // times slower than every later unlock and push the choice down to the floor.
        argon2id(ByteArray(32), probeSalt, KdfParams(8 * 1024, 1, 1, 1)).fill(0)
        val argonStart = System.nanoTime()
        argon2id(ByteArray(32), probeSalt, KdfParams(KdfParams.MIN_MEMORY_KIB, 1, 1, 1)).fill(0)
        val perPass64Ms = (System.nanoTime() - argonStart) / 1_000_000

        return choose(perHmacNs, perPass64Ms, maxHeapBytes)
    }

    /**
     * The decision itself, separated from the measurements so it can be unit-tested.
     * Memory is raised before passes (memory is what hurts GPU attackers) but only to a third of
     * the normal Java heap limit: Argon2's memory is ordinary heap here and must leave room for
     * the rest of the app.
     */
    fun choose(perHmacNs: Long, perPass64Ms: Long, maxHeapBytes: Long): KdfParams {
        val rounds = (TARGET_PEPPER_MS * 1_000_000L / perHmacNs.coerceAtLeast(1))
            .coerceIn(1, KdfParams.MAX_PEPPER_ROUNDS.toLong()).toInt()

        val pass64 = perPass64Ms.coerceAtLeast(1)
        val heapCapKiB = (maxHeapBytes / 3 / 1024).coerceAtMost(KdfParams.MAX_MEMORY_KIB.toLong())
        var memoryKiB = KdfParams.MIN_MEMORY_KIB
        while (memoryKiB * 2L <= heapCapKiB &&
            pass64 * (memoryKiB * 2L / KdfParams.MIN_MEMORY_KIB) <= TARGET_ARGON_MS
        ) {
            memoryKiB *= 2
        }
        val perPassMs = pass64 * (memoryKiB / KdfParams.MIN_MEMORY_KIB)
        val iterations = (TARGET_ARGON_MS / perPassMs)
            .coerceIn(KdfParams.MIN_ITERATIONS.toLong(), KdfParams.MAX_ITERATIONS.toLong()).toInt()

        return KdfParams(memoryKiB, iterations, 1, rounds)
    }
}
