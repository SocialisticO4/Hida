package app.hida.vault.calculator.convert

import app.hida.vault.calculator.engine.BoundedRational
import app.hida.vault.calculator.engine.ResultText
import app.hida.vault.calculator.engine.UnifiedReal
import java.math.BigDecimal
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The converter's arithmetic: exact definitions, rounded only for the display. */
class UnitsTest {
    private fun number(decimal: String): UnifiedReal {
        val d = BigDecimal(decimal)
        return UnifiedReal(BoundedRational(d.movePointRight(maxOf(d.scale(), 0)).toBigIntegerExact(), BigInteger.TEN.pow(maxOf(d.scale(), 0))))
    }

    private fun text(value: UnifiedReal) = ResultText(value, 21).short.replace('−', '-')

    private fun result(category: UnitCategory, amount: String, from: String, to: String): String {
        fun unit(symbol: String) = category.units.first { it.symbol == symbol }
        return when (val r = convert(number(amount), unit(from), unit(to))) {
            is Converted.Value -> text(shown(r.value, money = false))
            Converted.DividesByZero -> "÷0"
        }
    }

    @Test
    fun lengths_as_google_calculator_shows_them() {
        // Read off Google Calculator 10 on a large Galaxy phone, December 2026.
        assertEquals("39.37007874", result(UnitCategory.Length, "12", "m", "ft"))
        assertEquals("cut off, not rounded", "16.40419947", result(UnitCategory.Length, "5", "m", "ft"))
        assertEquals("-16.40419947", result(UnitCategory.Length, "-5", "m", "ft"))
        assertEquals("1.609344", result(UnitCategory.Length, "1", "mi", "km"))
        assertEquals("2.54", result(UnitCategory.Length, "1", "in", "cm"))
        assertEquals("3.261563777", result(UnitCategory.Length, "1", "pc", "ly"))
    }

    @Test
    fun temperatures_with_their_offsets() {
        assertEquals("212", result(UnitCategory.Temperature, "100", "°C", "°F"))
        assertEquals("-40", result(UnitCategory.Temperature, "-40", "°F", "°C"))
        assertEquals("-273.15", result(UnitCategory.Temperature, "0", "K", "°C"))
        assertEquals("37", result(UnitCategory.Temperature, "98.6", "°F", "°C"))
    }

    @Test
    fun fuel_economy_turns_over_and_never_divides_by_zero() {
        val mpg = UnitCategory.Fuel.units.first { it.symbol == "mi/gal" }
        val per100 = UnitCategory.Fuel.units.first { it.symbol == "L/100km" }
        val there = convert(number("30"), mpg, per100) as Converted.Value
        assertEquals(235.214583 / 30, there.value.doubleValue(), 1e-6)
        val back = convert(there.value, per100, mpg) as Converted.Value
        assertEquals("30", text(shown(back.value, money = false)))
        assertEquals(Converted.DividesByZero, convert(number("0"), mpg, per100))
        assertEquals(Converted.DividesByZero, convert(number("0"), per100, mpg))
    }

    @Test
    fun every_unit_converts_to_every_other_and_back() {
        for (category in UnitCategory.entries) for (from in category.units) for (to in category.units) {
            val there = convert(number("7.25"), from, to) as Converted.Value
            val back = convert(there.value, to, from) as Converted.Value
            assertEquals("${from.symbol} to ${to.symbol}", 7.25, back.value.doubleValue(), 1e-9)
        }
    }

    /** These are not the exact definitions but Google Calculator's figures, read in version 10.0. */
    @Test
    fun a_year_and_a_therm_are_what_google_calculator_takes_them_for() {
        fun one(category: UnitCategory, from: String, to: String): String {
            fun unit(symbol: String) = category.units.first { it.symbol == symbol }
            return text(shown((convert(number("1"), unit(from), unit(to)) as Converted.Value).value, money = false))
        }
        assertEquals("365", one(UnitCategory.Time, "yr", "day"))
        assertEquals("105500", one(UnitCategory.Energy, "thm", "kJ"))
    }

    @Test
    fun symbols_are_unique_in_a_category() {
        for (category in UnitCategory.entries) {
            val symbols = category.units.map { it.symbol }
            assertEquals(category.label, symbols.distinct(), symbols)
        }
    }

    @Test
    fun amounts_are_rounded_for_the_display_but_whole_digits_never_are() {
        assertEquals("0.3333333333", text(shown(number("1").divide(number("3")), money = false)))
        assertEquals("123456789012", text(shown(number("123456789012"), money = false)))
        assertEquals("92.86", text(shown(number("92.8551"), money = true)))
        assertEquals("-92.86", text(shown(number("-92.8551"), money = true)))
        // Less than a cent still says something.
        assertEquals("0.0012", text(shown(number("0.0012345"), money = true)))
        assertTrue(shown(number("0"), money = true).definitelyZero())
    }
}
