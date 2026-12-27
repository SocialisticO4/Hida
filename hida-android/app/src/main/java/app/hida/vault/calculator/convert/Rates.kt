package app.hida.vault.calculator.convert

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.hida.vault.calculator.engine.BoundedRational
import app.hida.vault.calculator.engine.UnifiedReal
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.math.BigDecimal
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.util.Currency
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/**
 * Currency rates: how much of each currency one US dollar buys on [date] ("2026-12-26").
 * [fetchedAt] is when this phone fetched them, or 0 for the list that came with the app.
 */
internal class RateTable(val date: String, val fetchedAt: Long, val perDollar: Map<String, BigDecimal>) {
    /** Every currency with a rate and a name, by name, as the unit list shows them. */
    val units: List<CalcUnit> by lazy {
        CurrencyCodes.mapNotNull { code ->
            val rate = perDollar[code] ?: return@mapNotNull null
            CalcUnit(currencyName(code), code, dollarsFor(rate), flag = flagOf(code), money = true)
        }.sortedBy { it.name }
    }
}

/** What one unit of a currency is worth in dollars, exactly the inverse of the published rate. */
private fun dollarsFor(rate: BigDecimal): UnifiedReal {
    val top = rate.unscaledValue()
    val scale = rate.scale()
    val perDollar = if (scale <= 0) BoundedRational(top.multiply(BigInteger.TEN.pow(-scale)))
    else BoundedRational(top, BigInteger.TEN.pow(scale))
    return UnifiedReal(perDollar).inverse()
}

/**
 * Fetches and keeps the rates: the only code in Hida that uses the internet.
 *
 * It asks one of two public addresses for the same small file, a daily list of rates that is the
 * same for everyone (github.com/fawazahmed0/exchange-api, CC0). The request says nothing about
 * the phone, the user or the amounts typed, and `res/xml/network_security_config.xml` makes a
 * connection to any other address fail. The last list fetched is kept for when the phone is
 * offline or the user has switched the internet off in Settings; before the first one there is
 * the list that came with the app, so a conversion always has an answer. How old the list is stands in Settings > Internet.
 */
internal object Rates {
    enum class Update { IDLE, RUNNING, FAILED }

    var table by mutableStateOf<RateTable?>(null)
        private set
    var update by mutableStateOf(Update.IDLE)
        private set

    val Addresses = listOf(
        "https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@latest/v1/currencies/usd.min.json",
        "https://latest.currency-api.pages.dev/v1/currencies/usd.min.json",
    )

    /** Replaced in tests. */
    internal var fetch: (String) -> String = ::download

    private const val FILE = "currency_rates.json"
    private const val BUILT_IN = "currency_rates.json"
    private const val MAX_BYTES = 256 * 1024
    private const val TIMEOUT_MS = 10_000
    /** Rates are published once a day; asking again within the hour would bring nothing new. */
    private const val FRESH_FOR_MS = 60 * 60_000L

    /** Reads the saved list, or the built-in one. Never touches the network. */
    suspend fun load(context: Context) {
        if (table != null) return
        val app = context.applicationContext
        val read = withContext(Dispatchers.IO) {
            val saved = runCatching {
                val json = JSONObject(File(app.noBackupFilesDir, FILE).readText())
                parse(json.getString("rates"), json.getLong("fetchedAt"))
            }.getOrNull()
            // An app update can bring a newer list than the one saved long ago.
            val builtIn = runCatching { parse(app.assets.open(BUILT_IN).use { it.readBytes().decodeToString() }, 0) }.getOrNull()
            if (saved != null && (builtIn == null || saved.date >= builtIn.date)) saved else builtIn ?: saved
        }
        if (table == null) table = read
    }

    /**
     * Fetches today's list unless the one at hand is less than an hour old ([force] asks anyway).
     * Call it only while the user allows the internet.
     */
    suspend fun refresh(context: Context, force: Boolean = false, now: Long = System.currentTimeMillis()) {
        load(context)
        if (update == Update.RUNNING) return
        val age = now - (table?.fetchedAt ?: 0)
        if (!force && age in 0 until FRESH_FOR_MS) return
        val app = context.applicationContext
        update = Update.RUNNING
        try {
            val fresh = withContext(Dispatchers.IO) {
                Addresses.firstNotNullOfOrNull { address ->
                    try {
                        val text = fetch(address)
                        parse(text, now).also { save(app, text, now) }
                    } catch (_: IOException) {
                        null
                    } catch (_: JSONException) {
                        null
                    }
                }
            }
            if (fresh != null) table = fresh
            update = if (fresh != null) Update.IDLE else Update.FAILED
        } catch (e: CancellationException) {
            update = Update.IDLE
            throw e
        }
    }

    /** Reads the published file, and turns down one without a usable rate for the common currencies. */
    internal fun parse(text: String, fetchedAt: Long): RateTable {
        val json = JSONObject(text)
        val usd = json.getJSONObject("usd")
        val rates = HashMap<String, BigDecimal>()
        for (code in CurrencyCodes) {
            val rate = usd.opt(code.lowercase(Locale.ROOT))?.toString()?.toBigDecimalOrNull() ?: continue
            if (rate.signum() > 0 && rate < Highest && rate > Lowest) rates[code] = rate
        }
        rates["USD"] = BigDecimal.ONE
        if (rates.size < 100 || "EUR" !in rates) throw JSONException("Not a list of rates")
        val date = json.getString("date")
        if (!DatePattern.matches(date)) throw JSONException("No date")
        return RateTable(date, fetchedAt, rates)
    }

    private val Highest = BigDecimal("1e12")
    private val Lowest = BigDecimal("1e-12")
    private val DatePattern = Regex("\\d{4}-\\d{2}-\\d{2}")

    private fun save(app: Context, text: String, fetchedAt: Long) {
        // Written beside the old list and moved over it, so a kill half-way loses nothing. A full
        // disk must not cost the user the rates just fetched.
        runCatching {
            val part = File(app.noBackupFilesDir, "$FILE.part")
            part.writeText(JSONObject().put("fetchedAt", fetchedAt).put("rates", text).toString())
            if (!part.renameTo(File(app.noBackupFilesDir, FILE))) part.delete()
        }
    }

    private fun download(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            // Android's own default names the phone's model and build.
            connection.setRequestProperty("User-Agent", "Mozilla/5.0")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use { readLimited(it) }
        } finally {
            connection.disconnect()
        }
    }

    internal fun readLimited(input: InputStream, limit: Int = MAX_BYTES): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray().decodeToString()
            out.write(buffer, 0, n)
            if (out.size() > limit) throw IOException("Too long")
        }
    }

    /** Back to nothing loaded, for tests. */
    internal fun reset() {
        table = null
        update = Update.IDLE
        fetch = ::download
    }
}

/** The converter's units for a category; currencies need [rates]. */
internal fun unitsOf(category: UnitCategory, rates: RateTable?): List<CalcUnit> =
    if (category == UnitCategory.Currency) rates?.units.orEmpty() else category.units

/** The pair a category opens with. For money: dollars and the phone's own currency. */
internal fun openingPair(category: UnitCategory, units: List<CalcUnit>, locale: Locale = Locale.getDefault()): Pair<String, String> {
    if (category == UnitCategory.Volume) return "gal" to "mL"
    if (category != UnitCategory.Currency) return units[0].symbol to units[1].symbol
    val home = runCatching { Currency.getInstance(locale).currencyCode }.getOrNull()
    val other = home?.takeIf { code -> code != "USD" && units.any { it.symbol == code } } ?: "EUR"
    return "USD" to other
}

private fun currencyName(code: String): String {
    // Old phones do not know the newest codes.
    val known = runCatching { Currency.getInstance(code).getDisplayName(Locale.US) }.getOrNull()
    return known?.takeIf { it != code } ?: NewNames[code] ?: code
}

private val NewNames = mapOf(
    "MRU" to "Mauritanian Ouguiya",
    "SLE" to "Sierra Leonean Leone",
    "STN" to "São Tomé & Príncipe Dobra",
    "VED" to "Bolívar Soberano",
    "VES" to "Venezuelan Bolívar",
    "XCG" to "Caribbean guilder",
    "ZWG" to "Zimbabwean Gold",
)

/** The flag of the country a code starts with; the codes shared by several countries have none. */
private fun flagOf(code: String): String? {
    if (code[0] == 'X') return null
    return String(Character.toChars(0x1F1E6 + (code[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (code[1] - 'A')))
}

/** The currencies in use (ISO 4217, December 2026), without metals, funds and coins. */
internal val CurrencyCodes: List<String> = (
    "AED AFN ALL AMD AOA ARS AUD AWG AZN BAM BBD BDT BHD BIF BMD BND BOB BRL BSD BTN BWP BYN BZD CAD CDF CHF CLP " +
        "CNY COP CRC CUP CVE CZK DJF DKK DOP DZD EGP ERN ETB EUR FJD FKP GBP GEL GHS GIP GMD GNF GTQ GYD HKD HNL HTG " +
        "HUF IDR ILS INR IQD IRR ISK JMD JOD JPY KES KGS KHR KMF KPW KRW KWD KYD KZT LAK LBP LKR LRD LSL LYD MAD MDL " +
        "MGA MKD MMK MNT MOP MRU MUR MVR MWK MXN MYR MZN NAD NGN NIO NOK NPR NZD OMR PAB PEN PGK PHP PKR PLN PYG QAR " +
        "RON RSD RUB RWF SAR SBD SCR SDG SEK SGD SHP SLE SOS SRD SSP STN SYP SZL THB TJS TMT TND TOP TRY TTD TWD TZS " +
        "UAH UGX USD UYU UZS VES VND VUV WST XAF XCD XCG XOF XPF YER ZAR ZMW ZWG"
    ).split(" ")
