package app.hida.vault.safety

import android.security.keystore.KeyGenParameterSpec
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreException
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * An "AndroidKeyStore" security provider that keeps its keys in a map. With it the app's own
 * settings file (EncryptedSharedPreferences) and Keystore code run unchanged on the JVM, so a
 * test can take the keys away, as an uninstall does, and see what the app makes of it.
 */
internal object SoftwareAndroidKeyStore {
    val keys: MutableMap<String, SecretKey> = Collections.synchronizedMap(HashMap())

    /** While true every question to the Keystore fails, like a keystore service that is down. */
    @Volatile var broken = false

    fun install() {
        keys.clear()
        broken = false
        Security.removeProvider("AndroidKeyStore")
        Security.addProvider(SoftwareProvider())
    }

    fun uninstall() = Security.removeProvider("AndroidKeyStore")

    @Suppress("DEPRECATION") // The constructor with a text version is newer than minSdk.
    private class SoftwareProvider : Provider("AndroidKeyStore", 1.0, "Test keys in memory") {
        init {
            put("KeyStore.AndroidKeyStore", Store::class.java.name)
            put("KeyGenerator.AES", AesGenerator::class.java.name)
            put("KeyGenerator.HmacSHA256", HmacGenerator::class.java.name)
        }
    }

    class Store : KeyStoreSpi() {
        private fun check() {
            if (broken) throw KeyStoreException("Keystore is not answering")
        }
        override fun engineGetKey(alias: String, password: CharArray?): Key? {
            if (broken) throw java.security.UnrecoverableKeyException("Keystore is not answering")
            return keys[alias]
        }
        override fun engineDeleteEntry(alias: String) {
            check()
            keys.remove(alias)
        }
        override fun engineAliases(): Enumeration<String> {
            if (broken) throw IllegalStateException("Keystore is not answering")
            return Collections.enumeration(keys.keys.toList())
        }
        override fun engineContainsAlias(alias: String): Boolean {
            if (broken) throw IllegalStateException("Keystore is not answering")
            return alias in keys
        }
        override fun engineIsKeyEntry(alias: String) = alias in keys
        override fun engineSize() = keys.size
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCreationDate(alias: String): Date? = null
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) = throw UnsupportedOperationException()
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) = throw UnsupportedOperationException()
        override fun engineSetCertificateEntry(alias: String, cert: Certificate?) = throw UnsupportedOperationException()
    }

    abstract class Generator(private val algorithm: String) : KeyGeneratorSpi() {
        private var alias: String? = null
        override fun engineInit(random: SecureRandom?) = Unit
        override fun engineInit(keySize: Int, random: SecureRandom?) = Unit
        override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
            alias = (params as KeyGenParameterSpec).keystoreAlias
        }
        override fun engineGenerateKey(): SecretKey {
            if (broken) throw java.security.ProviderException("Keystore is not answering")
            val key = SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, algorithm)
            keys[alias!!] = key
            return key
        }
    }

    class AesGenerator : Generator("AES")
    class HmacGenerator : Generator("HmacSHA256")
}
