package app.hida.vault.core

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/**
 * What the wrap logic needs from the secure hardware. The production implementation is
 * [KeystoreKeys]; unit tests substitute software keys so setup, unlock and the format 2 -> 3
 * re-wrap can run on a desktop JVM.
 */
internal interface HardwareKeys {
    /** Creates (replacing) a non-exportable HMAC-SHA256 key. True if it is StrongBox-backed. */
    fun generateHmacKey(alias: String): Boolean
    fun hasKey(alias: String): Boolean
    /** A Mac initialised with the key under [alias], or null if there is none. */
    fun mac(alias: String): Mac?
    fun delete(alias: String)
    fun aliasesWithPrefix(prefix: String): List<String>
    val unlockedDeviceRequiredSupported: Boolean
}

/**
 * Android Keystore helpers shared by the pepper, decoy and biometric keys.
 *
 * Every key is requested in StrongBox (the separate security chip, Titan M2 on Pixels) first
 * and falls back to the TEE when the device has no StrongBox or StrongBox refuses the spec.
 *
 * `setUnlockedDeviceRequired(true)` is applied only on Android 15 (API 35) and later. On
 * Android 12 to 14 the platform deleted such keys when the user removed their screen lock and
 * refused them on devices without one (documented on KeyGenParameterSpec.Builder); for the
 * pepper key that would destroy the vault, so older releases do not get the flag.
 */
internal object KeystoreKeys : HardwareKeys {

    private const val PROVIDER = "AndroidKeyStore"

    fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    fun secretKey(alias: String): SecretKey? =
        runCatching { keyStore().getKey(alias, null) as? SecretKey }.getOrNull()

    override fun delete(alias: String) {
        try {
            val ks = keyStore()
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        } catch (_: Exception) {
            // Nothing to do: a key that cannot be deleted is simply left unused.
        }
    }

    override fun aliasesWithPrefix(prefix: String): List<String> =
        runCatching { keyStore().aliases().toList().filter { it.startsWith(prefix) } }
            .getOrDefault(emptyList())

    /** True when locked-device protection is safe to request on this Android release. */
    override val unlockedDeviceRequiredSupported: Boolean
        get() = Build.VERSION.SDK_INT >= 35

    /**
     * Generates an HMAC-SHA256 key under [alias]. Returns true if it landed in StrongBox.
     * Any existing entry under the alias is replaced.
     */
    override fun generateHmacKey(alias: String): Boolean {
        val spec = { strongBox: Boolean ->
            harden(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setKeySize(256),
                strongBox,
            ).build()
        }
        if (generate(alias, KeyProperties.KEY_ALGORITHM_HMAC_SHA256, spec = spec)) {
            // A StrongBox that accepts the key but cannot run it would lock the user out of a
            // vault wrapped under it. Prove one HMAC works before anything depends on the key.
            if (hmacWorks(alias)) return true
            generate(alias, KeyProperties.KEY_ALGORITHM_HMAC_SHA256, allowStrongBox = false, spec = spec)
        }
        return false
    }

    private fun hmacWorks(alias: String): Boolean = runCatching {
        (mac(alias) ?: return false).doFinal(ByteArray(1)).size == 32
    }.getOrDefault(false)

    override fun hasKey(alias: String): Boolean = secretKey(alias) != null

    override fun mac(alias: String): Mac? {
        val key = secretKey(alias) ?: return null
        return Mac.getInstance("HmacSHA256").apply { init(key) }
    }

    /**
     * Generates a key with [algorithm] from [spec], trying StrongBox first. Returns true if the
     * key is StrongBox-backed.
     */
    fun generate(
        alias: String,
        algorithm: String,
        allowStrongBox: Boolean = true,
        spec: (strongBox: Boolean) -> KeyGenParameterSpec,
    ): Boolean {
        delete(alias)
        if (allowStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                KeyGenerator.getInstance(algorithm, PROVIDER).run {
                    init(spec(true))
                    generateKey()
                }
                return true
            } catch (_: ProviderException) {
                // StrongBoxUnavailableException is a ProviderException; so is a StrongBox that
                // rejects one of the parameters. Either way, fall back to the TEE.
                delete(alias)
            }
        }
        KeyGenerator.getInstance(algorithm, PROVIDER).run {
            init(spec(false))
            generateKey()
        }
        return false
    }

    /** Applies StrongBox and, where safe, unlocked-device-required to a key spec builder. */
    fun harden(builder: KeyGenParameterSpec.Builder, strongBox: Boolean): KeyGenParameterSpec.Builder {
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) builder.setIsStrongBoxBacked(true)
        if (unlockedDeviceRequiredSupported) builder.setUnlockedDeviceRequired(true)
        return builder
    }

    /** Best-effort: is the key under [alias] held by StrongBox? False when unknown. */
    fun isStrongBoxBacked(alias: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return runCatching {
            val key = secretKey(alias) ?: return false
            val info = SecretKeyFactory.getInstance(key.algorithm, PROVIDER)
                .getKeySpec(key, KeyInfo::class.java) as KeyInfo
            info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
        }.getOrDefault(false)
    }
}
