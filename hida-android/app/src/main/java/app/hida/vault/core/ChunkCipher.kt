package app.hida.vault.core

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.security.GeneralSecurityException
import java.security.Key
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec

/**
 * ChaCha20-Poly1305 (RFC 8439) as every Android version Hida runs on can do it. The system's own is the fastest, but
 * its name changed: Android 10 and later know the short one, Android 9 only the long one, and Android 8 has none, so
 * there Bouncy Castle does it. The bytes are the same whichever of them is at work.
 */
internal object ChunkCipher {
    private const val NAME = "ChaCha20-Poly1305"
    private const val NAME_ON_ANDROID_9 = "ChaCha20/Poly1305/NoPadding"
    private const val TAG_BITS = 128

    private val systemName: String? by lazy { knownName(listOf(NAME, NAME_ON_ANDROID_9)) }

    /** The first of [names] this device has a cipher for, null if it has none. */
    fun knownName(names: List<String>): String? = names.firstOrNull { name ->
        try {
            Cipher.getInstance(name)
            true
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    /**
     * Encrypts or decrypts [input] ([mode] as in [Cipher]); the tag is the last 16 bytes of the encrypted side.
     * Throws AEADBadTagException when it does not verify.
     */
    fun run(mode: Int, key: Key, nonce: ByteArray, input: ByteArray, aad: ByteArray?): ByteArray {
        val name = systemName
        return if (name != null) bySystem(name, mode, key, nonce, input, aad) else byBouncyCastle(mode, key, nonce, input, aad)
    }

    /** Whether the cipher takes [key] as it is; some providers only take a key class of their own choice. */
    fun accepts(key: Key, nonceSize: Int): Boolean {
        val name = systemName ?: return true
        return try {
            Cipher.getInstance(name).init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(ByteArray(nonceSize)))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun bySystem(name: String, mode: Int, key: Key, nonce: ByteArray, input: ByteArray, aad: ByteArray?): ByteArray {
        val cipher = Cipher.getInstance(name)
        cipher.init(mode, key, IvParameterSpec(nonce))
        if (aad != null) cipher.updateAAD(aad)
        return cipher.doFinal(input)
    }

    fun byBouncyCastle(mode: Int, key: Key, nonce: ByteArray, input: ByteArray, aad: ByteArray?): ByteArray {
        require(mode == Cipher.ENCRYPT_MODE || mode == Cipher.DECRYPT_MODE) { "Unknown mode $mode" }
        val cipher = ChaCha20Poly1305()
        val keyBytes = key.encoded
        try {
            cipher.init(mode == Cipher.ENCRYPT_MODE, AEADParameters(KeyParameter(keyBytes), TAG_BITS, nonce, aad))
        } finally {
            keyBytes.fill(0)
        }
        val output = ByteArray(cipher.getOutputSize(input.size))
        try {
            val done = cipher.processBytes(input, 0, input.size, output, 0)
            cipher.doFinal(output, done)
        } catch (e: InvalidCipherTextException) {
            // Bouncy Castle hands out what it decrypted before it has checked the tag.
            output.fill(0)
            throw AEADBadTagException(e.message).apply { initCause(e) }
        }
        return output
    }
}
