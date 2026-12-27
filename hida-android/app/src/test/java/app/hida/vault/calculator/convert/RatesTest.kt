package app.hida.vault.calculator.convert

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import app.hida.vault.R
import app.hida.vault.ui.screens.settings.ratesAge
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Currency rates: where they come from, what is kept, and what is turned down. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RatesTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val asked = mutableListOf<String>()
    private val hour = 60 * 60_000L
    private val now = 1_900_000_000_000L

    @Before
    fun setUp() {
        Rates.reset()
        saved().delete()
        answer { list("2030-03-17", eur = "0.5") }
    }

    @After fun tearDown() = Rates.reset()

    private fun saved() = File(app.noBackupFilesDir, "currency_rates.json")

    private fun answer(body: (String) -> String) {
        Rates.fetch = {
            asked += it
            body(it)
        }
    }

    private fun list(date: String, eur: String) = CurrencyCodes.joinToString(",", "{\"date\":\"$date\",\"usd\":{", "}}") { code ->
        "\"${code.lowercase(Locale.ROOT)}\":" + if (code == "EUR") eur else "2.5"
    }

    private fun eur() = Rates.table!!.perDollar.getValue("EUR").toPlainString()

    @Test
    fun without_the_internet_the_built_in_list_answers_and_nothing_is_asked() = runBlocking {
        Rates.load(app)
        assertTrue(asked.isEmpty())
        assertEquals(0L, Rates.table!!.fetchedAt)
        assertTrue(Rates.table!!.units.size > 140)
        assertEquals(emptyList<String>(), Rates.table!!.units.filter { it.name == it.symbol }.map { it.symbol })
    }

    @Test
    fun fetched_rates_are_saved_and_used_offline_after_a_restart() = runBlocking {
        Rates.refresh(app, now = now)
        assertEquals("0.5", eur())
        Rates.reset()
        answer { throw AssertionError("asked while offline") }
        Rates.load(app)
        assertEquals("0.5", eur())
        assertEquals(now, Rates.table!!.fetchedAt)
    }

    @Test
    fun a_fresh_list_is_not_fetched_again_within_the_hour_unless_asked_for() = runBlocking {
        Rates.refresh(app, now = now)
        Rates.refresh(app, now = now + hour / 2)
        assertEquals(1, asked.size)
        Rates.refresh(app, force = true, now = now + hour / 2)
        assertEquals(2, asked.size)
        Rates.refresh(app, now = now + 2 * hour)
        assertEquals(3, asked.size)
    }

    @Test
    fun the_second_address_stands_in_for_the_first() = runBlocking {
        answer { if (it == Rates.Addresses[0]) throw IOException("down") else list("2030-03-17", eur = "0.75") }
        Rates.refresh(app, now = now)
        assertEquals(Rates.Addresses, asked)
        assertEquals("0.75", eur())
        assertEquals(Rates.Update.IDLE, Rates.update)
    }

    @Test
    fun a_failed_update_keeps_the_last_rates() = runBlocking {
        Rates.refresh(app, now = now)
        for (body in listOf("", "<html>", "{\"date\":\"2030-03-18\",\"usd\":{\"eur\":9}}", list("tomorrow", "9"), list("2030-03-18", "-1"))) {
            answer { body }
            Rates.refresh(app, force = true, now = now + 2 * hour)
            assertEquals(body.take(40), "0.5", eur())
            assertEquals(Rates.Update.FAILED, Rates.update)
        }
        Rates.reset()
        Rates.load(app)
        assertEquals("the saved list was spoiled", "0.5", eur())
    }

    @Test
    fun a_spoiled_file_falls_back_to_the_built_in_list() = runBlocking {
        saved().writeText("{")
        Rates.load(app)
        assertNotNull(Rates.table)
        assertEquals(0L, Rates.table!!.fetchedAt)
    }

    @Test
    fun an_endless_answer_is_cut_off() {
        assertEquals("abc", Rates.readLimited(ByteArrayInputStream("abc".toByteArray()), limit = 3))
        assertThrows(IOException::class.java) { Rates.readLimited(ByteArrayInputStream(ByteArray(20_000)), limit = 10_000) }
        assertThrows(JSONException::class.java) { Rates.parse("{}", 0) }
    }

    @Test
    fun money_converts_through_the_dollar() = runBlocking {
        Rates.refresh(app, now = now)
        val units = Rates.table!!.units
        fun unit(code: String) = units.first { it.symbol == code }
        val r = convert(unit("EUR").factor, unit("USD"), unit("GBP")) as Converted.Value
        assertEquals(5.0, r.value.doubleValue(), 1e-12)
        assertEquals("USD" to "INR", openingPair(UnitCategory.Currency, units, Locale.forLanguageTag("en-IN")))
        assertEquals("USD" to "EUR", openingPair(UnitCategory.Currency, units, Locale.US))
        assertEquals("USD" to "EUR", openingPair(UnitCategory.Currency, units, Locale.forLanguageTag("en")))
    }

    @Test
    fun the_age_of_the_rates_is_told() = runBlocking {
        Rates.refresh(app, now = now)
        val table = Rates.table!!
        assertEquals("updated just now", ratesAge(table, now, internet = true))
        assertEquals("updated 1m ago", ratesAge(table, now + 60_000, internet = true))
        assertEquals("updated 5h ago", ratesAge(table, now + 5 * hour, internet = true))
        assertTrue(ratesAge(table, now + 25 * hour, internet = true).startsWith("last updated "))
        assertTrue(ratesAge(table, now, internet = false).startsWith("last updated "))
    }

    /**
     * Android's own reading of the network security config: every other address has no certificate
     * authority to vouch for it, so a connection there fails, and plain HTTP is off everywhere.
     */
    @Test
    fun only_the_two_rate_addresses_can_be_reached() {
        val source = Class.forName("android.security.net.config.XmlConfigSource")
            .getConstructor(Context::class.java, Int::class.java, ApplicationInfo::class.java)
            .newInstance(app, R.xml.network_security_config, app.applicationInfo)
        val config = Class.forName("android.security.net.config.ApplicationConfig")
        val rules = config.getConstructor(Class.forName("android.security.net.config.ConfigSource")).newInstance(source)
        fun authorities(host: String): Int {
            val rule = config.getMethod("getConfigForHostname", String::class.java).invoke(rules, host)!!
            assertEquals(host, false, rule.javaClass.getMethod("isCleartextTrafficPermitted").invoke(rule))
            val sources = rule.javaClass.getDeclaredField("mCertificatesEntryRefs").apply { isAccessible = true }.get(rule)
            return (sources as List<*>).size
        }
        for (address in Rates.Addresses) assertEquals(address, 1, authorities(URI(address).host))
        for (host in listOf("example.com", "jsdelivr.net", "a.cdn.jsdelivr.net", "pages.dev", "google.com")) assertEquals(host, 0, authorities(host))
        assertTrue(Rates.Addresses.all { it.startsWith("https://") })
    }
}
