package app.hida.vault.core

import android.content.SharedPreferences
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** In-memory SharedPreferences. [failCommits] makes the next N commit() calls fail untouched. */
internal class FakeSharedPreferences : SharedPreferences {
    val map = HashMap<String, Any?>()
    var failCommits = 0

    override fun getAll(): MutableMap<String, *> = HashMap(map)
    override fun getString(key: String, defValue: String?): String? = map[key] as String? ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        map[key] as MutableSet<String>? ?: defValues
    override fun getInt(key: String, defValue: Int): Int = map[key] as Int? ?: defValue
    override fun getLong(key: String, defValue: Long): Long = map[key] as Long? ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = map[key] as Float? ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key] as Boolean? ?: defValue
    override fun contains(key: String): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val puts = HashMap<String, Any?>()
        private val removes = HashSet<String>()
        private var clear = false
        private fun put(k: String, v: Any?) = apply { puts[k] = v; removes.remove(k) }
        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?) = put(key, values)
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun remove(key: String) = apply { removes.add(key); puts.remove(key) }
        override fun clear() = apply { clear = true }
        private fun write() {
            if (clear) map.clear()
            removes.forEach { map.remove(it) }
            map.putAll(puts)
        }
        override fun commit(): Boolean {
            if (failCommits > 0) { failCommits--; return false }
            write()
            return true
        }
        override fun apply() = write()
    }
}

/** Software HMAC keys standing in for the Android Keystore. */
internal class FakeHardwareKeys : HardwareKeys {
    val store = HashMap<String, ByteArray>()
    var hmacCalls = 0
    /** Making a key whose alias starts with this fails, as a Keystore does that is out of room or out of order. */
    var refuse: String? = null
    override fun generateHmacKey(alias: String): Boolean {
        refuse?.let { if (alias.startsWith(it)) throw java.security.ProviderException("no key for $alias") }
        store[alias] = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return false
    }
    override fun hasKey(alias: String): Boolean = store.containsKey(alias)
    override fun mac(alias: String): Mac? {
        val key = store[alias] ?: return null
        hmacCalls++
        return Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
    }
    override fun delete(alias: String) { store.remove(alias) }
    override fun aliasesWithPrefix(prefix: String): List<String> = store.keys.filter { it.startsWith(prefix) }
    override val unlockedDeviceRequiredSupported: Boolean = false
}

/** A vault wired to fakes, with a clock and boot counter the test controls. */
internal class Fixture {
    val store = FakeSharedPreferences()
    var now = 5_000_000L
    var boot = 7
    val prefs = PreferencesManager(store, { now }, { boot })
    val keys = FakeHardwareKeys()
    var filesDeleted = 0
    var locks = 0
    var calibrations = 0
    var failCalibration = false

    /** A new instance over the same storage and keys = the app process restarted. */
    fun crypto() = CryptoManager(
        prefs = prefs,
        keys = keys,
        calibrate = {
            calibrations++
            if (failCalibration) throw IllegalStateException("calibration failed")
            KdfParams(KdfParams.MIN_MEMORY_KIB, 1, 1, 3)
        },
        deleteVaultFiles = { filesDeleted++ },
        onLock = { locks++ },
    )
}

internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
