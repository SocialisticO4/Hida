package app.hida.vault.core

import android.app.Application
import android.content.pm.ApplicationInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Hida 2.2.0 ran Argon2id in native memory, so on a fast phone it could pick up to 256 MiB and
 * four lanes. Here the same work needs the Java heap. The wraps below were made outside Hida, with
 * the reference C implementation of Argon2 that 2.2.0 used, and must open as they are.
 */
class OldVaultMemoryTest {

    @Test
    fun the_largest_vault_2_2_0_could_make_opens_in_the_heap_the_app_asks_for() {
        // 512 MiB is the large heap Android phones usually have (dalvik.vm.heapsize).
        assertEquals("REAL", unlockWithHeap(512, LARGEST))
    }

    /** Why the app asks for a large heap. The failure must also stay harmless: not a wrong try. */
    @Test
    fun the_largest_vault_does_not_fit_in_a_normal_heap_and_that_is_not_counted() {
        assertEquals("UNAVAILABLE", unlockWithHeap(256, LARGEST))
    }

    @Test
    fun a_128_mib_vault_opens_in_a_normal_heap() {
        assertEquals("REAL", unlockWithHeap(256, MIDDLE))
    }

    /** Unlocks in a process of its own, whose Java heap can grow to [heapMiB] and no further. */
    private fun unlockWithHeap(heapMiB: Int, wrap: OldWrap): String {
        val process = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path,
            "-Xmx${heapMiB}m",
            "-cp", System.getProperty("java.class.path"),
            OldVaultUnlock::class.java.name, wrap.params, wrap.wrapped,
        ).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertTrue(output, process.waitFor(1, TimeUnit.MINUTES))
        assertEquals(output, 0, process.exitValue())
        return output.trim().lines().last()
    }

    private class OldWrap(val params: String, val wrapped: String)

    private companion object {
        val LARGEST = OldWrap(
            "argon2id-v13;m=262144;t=3;p=4;hmac-sha256;r=40",
            "2kwrImFpXhdMeOQHQLvY+AzJW3Z03410MPEGaNnZ+aaL1RtNuU7urqjRgn1N9TpcaN458tu67CrgLFDu",
        )
        val MIDDLE = OldWrap(
            "argon2id-v13;m=131072;t=4;p=4;hmac-sha256;r=40",
            "2kwrImFpXhdMeOQHgWcA+9DmMKpqUTyFYatoCqTull3wzHN9oh9fZYt6lgVjoFE6S7f6hZwWFLQfipyc",
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LargeHeapTest {
    @Test
    fun the_app_asks_for_the_large_heap() {
        val flags = RuntimeEnvironment.getApplication().applicationInfo.flags
        assertTrue(flags and ApplicationInfo.FLAG_LARGE_HEAP != 0)
    }
}

/** The process [OldVaultMemoryTest] starts: opens one 2.2.0 vault and prints the outcome. */
internal object OldVaultUnlock {
    private const val PIN = "482915"
    private const val ALIAS = CryptoManager.PEPPER_ALIAS_PREFIX_V3 + "0123456789ab"
    private val PEPPER_KEY = b64("YaaFh0a9uulYNy6SZlPdhH6i7JYRivtaP+xxaevtXCM=")
    private val FILE_KEY = b64("SzKfT6ofvk6uCAqToFfS4gDe4O3EA7umUvb0NQvpuWg=")

    @JvmStatic
    fun main(args: Array<String>) {
        val f = Fixture()
        f.keys.store[ALIAS] = PEPPER_KEY
        val vault = mapOf(
            "pin_salt_v2" to "dLVHiK8So8CudV+aUDO+Fw==",
            "wrapped_chacha_key_v2" to args[1],
            "kdf_params_v3" to args[0],
            "pepper_alias_v3" to ALIAS,
            "secret_kind" to "digits",
            "wrap_format_version" to 3,
        )
        f.store.map.putAll(vault)

        val crypto = f.crypto()
        val result = crypto.attemptUnlock(PIN)

        // Opened or not, the stored vault is as it was and nothing was counted or erased.
        assertEquals(vault, f.store.map.filterKeys { it in vault })
        assertArrayEquals(PEPPER_KEY, f.keys.store[ALIAS])
        assertEquals(0, result.failedAttempts)
        assertEquals(0, f.filesDeleted)
        if (result.outcome == CryptoManager.UnlockOutcome.REAL) {
            // The key it gave is the one the files were encrypted with.
            val nonce = ByteArray(12) { 7 }
            val cipher = Cipher.getInstance("ChaCha20-Poly1305")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(FILE_KEY, "ChaCha20"), IvParameterSpec(nonce))
            assertArrayEquals("photo".toByteArray(), crypto.decryptChunk(cipher.doFinal("photo".toByteArray()), nonce, 0))
        } else {
            assertFalse(crypto.isVaultUnlocked())
        }
        println(result.outcome)
    }

    private fun b64(text: String): ByteArray = Base64.getDecoder().decode(text)
}
