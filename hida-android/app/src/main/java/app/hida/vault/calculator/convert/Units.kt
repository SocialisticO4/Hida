package app.hida.vault.calculator.convert

import androidx.compose.ui.graphics.vector.ImageVector
import app.hida.vault.calculator.engine.BoundedRational
import app.hida.vault.calculator.engine.UnifiedReal
import app.hida.vault.ui.components.HidaIcons
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max

/**
 * One unit of the converter. A value in it is worth `(value + offset) × factor` of its category's
 * base unit, or `factor ÷ value` when [reciprocal] (miles per gallon against litres per 100 km).
 * Factors are exact wherever the unit's definition is, so 1 mile is 1.609344 km to the last digit;
 * the few Google Calculator rounds itself (year, therm) are rounded the same way.
 */
internal class CalcUnit(
    val name: String,
    val symbol: String,
    val factor: UnifiedReal,
    val offset: UnifiedReal = UnifiedReal.ZERO,
    val reciprocal: Boolean = false,
    /** A currency's flag, or null. */
    val flag: String? = null,
    /** Money is shown to the cent. */
    val money: Boolean = false,
) {
    /** "Megabyte (MB)" on the converter's button; for a currency its code alone. */
    val label: String get() = if (money) symbol else "$name ($symbol)"
}

/** What a conversion comes to. */
internal sealed interface Converted {
    data class Value(val value: UnifiedReal) : Converted
    data object DividesByZero : Converted
}

/** Digits shown of an amount that has more: enough for any use, few enough to read. */
private const val SIGNIFICANT_DIGITS = 10

/** [value] as the converter shows it: rounded to the cent for money, else cut off after [SIGNIFICANT_DIGITS], as Google Calculator does. Whole digits all stay. */
internal fun shown(value: UnifiedReal, money: Boolean): UnifiedReal {
    if (value.definitelyZero()) return value
    val size = abs(value.doubleValue())
    if (size == 0.0 || !size.isFinite()) return value // too small or too large for a decimal: the display uses an exponent
    val first = floor(log10(size)).toInt()
    // Less than one: the zeros after the point do not count as digits.
    val decimals = if (money) max(2, if (first < 0) 1 - first else 0) else max(0, SIGNIFICANT_DIGITS - 1 - first)
    val short = BigDecimal(value.toStringTruncated(decimals + 3)).setScale(decimals, if (money) RoundingMode.HALF_UP else RoundingMode.DOWN)
    return exact(short.stripTrailingZeros().toPlainString())
}

/** [value], counted in [from], in units of [to]. */
internal fun convert(value: UnifiedReal, from: CalcUnit, to: CalcUnit): Converted {
    if (from === to) return Converted.Value(value)
    if (from.reciprocal && value.definitelyZero()) return Converted.DividesByZero
    val base = if (from.reciprocal) from.factor.divide(value) else value.add(from.offset).multiply(from.factor)
    if (to.reciprocal && base.definitelyZero()) return Converted.DividesByZero
    return Converted.Value(if (to.reciprocal) to.factor.divide(base) else base.divide(to.factor).subtract(to.offset))
}

/** "Metre" and "litre", as Google Calculator writes them on a phone that is not set to US English. */
private fun spelled(us: String): String =
    if (Locale.getDefault().country == "US") us else us.replace("eter", "etre").replace("Liter", "Litre").replace("liter", "litre")

/** The converter's categories, in Google Calculator's order. [Currency]'s units are loaded (Rates.kt). */
internal enum class UnitCategory(val label: String, private val iconOf: () -> ImageVector, private val list: () -> List<CalcUnit>) {
    Currency("Currency", { HidaIcons.UnitCurrency }, { emptyList<CalcUnit>() }),
    Length("Length", { HidaIcons.UnitLength }, ::lengthUnits),
    Weight("Weight", { HidaIcons.UnitWeight }, ::weightUnits),
    Temperature("Temperature", { HidaIcons.UnitTemperature }, ::temperatureUnits),
    Volume("Volume", { HidaIcons.UnitVolume }, ::volumeUnits),
    Speed("Speed", { HidaIcons.UnitSpeed }, ::speedUnits),
    Time("Time", { HidaIcons.UnitTime }, ::timeUnits),
    Area("Area", { HidaIcons.UnitArea }, ::areaUnits),
    Data("Data", { HidaIcons.UnitData }, ::dataUnits),
    Fuel("Fuel", { HidaIcons.UnitFuel }, ::fuelUnits),
    Power("Power", { HidaIcons.UnitPower }, ::powerUnits),
    Energy("Energy", { HidaIcons.UnitEnergy }, ::energyUnits),
    Pressure("Pressure", { HidaIcons.UnitPressure }, ::pressureUnits),
    Angle("Angle", { HidaIcons.UnitAngle }, ::angleUnits),
    Force("Force", { HidaIcons.UnitForce }, ::forceUnits),
    ;

    val icon: ImageVector get() = iconOf()

    /** The units in the order they are listed, as on a real phone (Google Calculator 10). */
    val units: List<CalcUnit> by lazy(list)

    /** The line under the category's name: "km/h, mi/hr, kt, m/s, ft/s, and c". */
    val summary: String by lazy {
        if (this == Currency) "130+ currencies"
        else units.joinToString(", ") { it.symbol }.let { all ->
            val last = all.lastIndexOf(", ")
            all.substring(0, last) + (if (Locale.getDefault().country == "US") ", and " else " and ") + all.substring(last + 2)
        }
    }
}

private fun exact(decimal: String): UnifiedReal {
    val d = BigDecimal(decimal)
    return if (d.scale() <= 0) UnifiedReal(BoundedRational(d.toBigIntegerExact()))
    else UnifiedReal(BoundedRational(d.unscaledValue(), BigInteger.TEN.pow(d.scale())))
}

private fun unit(name: String, symbol: String, factor: String) = CalcUnit(name, symbol, exact(factor))
private fun ratio(name: String, symbol: String, over: String, under: String) =
    CalcUnit(name, symbol, exact(over).divide(exact(under)))

private const val AU = "149597870700"
private const val GALLON = "3.785411784"
private const val MILE_KM = "1.609344"
private const val POUND = "0.45359237"
private const val GRAVITY = "9.80665"

// Base: metre.
private fun lengthUnits() = listOf(
    unit(spelled("Meter"), "m", "1"),
    unit("Foot", "ft", "0.3048"),
    unit(spelled("Decimeter"), "dm", "0.1"),
    unit(spelled("Kilometer"), "km", "1000"),
    unit("Light year", "ly", "9460730472580800"),
    unit("Nautical mile", "nmi", "1852"),
    unit(spelled("Millimeter"), "mm", "0.001"),
    unit(spelled("Centimeter"), "cm", "0.01"),
    unit("Yard", "yd", "0.9144"),
    // The distance at which one AU spans one arcsecond: 648000 / π AU.
    CalcUnit("Parsec", "pc", exact(AU).multiply(exact("648000")).divide(UnifiedReal.PI)),
    unit("Astronomical unit", "AU", AU),
    unit("Inch", "in", "0.0254"),
    unit("Mile", "mi", "1609.344"),
    unit("Micron", "µm", "0.000001"),
    unit(spelled("Nanometer"), "nm", "0.000000001"),
    unit("Mil", "mil", "0.0000254"),
)

// Base: kilogram.
private fun weightUnits() = listOf(
    unit("Kilogram", "kg", "1"),
    unit("Pound", "lb", POUND),
    unit("Gram", "g", "0.001"),
    unit("US short ton", "ton", "907.18474"),
    unit("Metric tonne", "t", "1000"),
    unit("Milligram", "mg", "0.000001"),
    unit("Stone", "st", "6.35029318"),
    unit("Ounce", "oz", "0.028349523125"),
    unit("Troy ounce", "ozt", "0.0311034768"),
)

// Base: kelvin.
private fun temperatureUnits() = listOf(
    CalcUnit("Celsius", "°C", exact("1"), offset = exact("273.15")),
    CalcUnit("Fahrenheit", "°F", exact("5").divide(exact("9")), offset = exact("459.67")),
    unit("Kelvin", "K", "1"),
)

// Base: litre.
private fun volumeUnits() = listOf(
    unit("US gallon", "gal", GALLON),
    unit(spelled("Liter"), "L", "1"),
    unit("US quart", "qt", "0.946352946"),
    unit("US pint", "pt", "0.473176473"),
    unit("US cup", "c", "0.2365882365"),
    unit("US fluid ounce", "fl oz", "0.0295735295625"),
    unit("Teaspoon", "tsp", "0.00492892159375"),
    unit(spelled("Milliliter"), "mL", "0.001"),
    unit(spelled("Centiliter"), "cL", "0.01"),
    unit(spelled("Cubic centimeter"), "cm³", "0.001"),
    unit(spelled("Cubic meter"), "m³", "1000"),
    unit("Cubic foot", "ft³", "28.316846592"),
    unit("Metric cup", "cup", "0.25"),
    unit("Tablespoon", "tbsp", "0.01478676478125"),
    unit("UK gallon", "UK gal", "4.54609"),
    unit("UK quart", "UK qt", "1.1365225"),
    unit("UK pint", "UK pt", "0.56826125"),
    unit("UK fluid ounce", "UK fl oz", "0.0284130625"),
)

// Base: metre per second.
private fun speedUnits() = listOf(
    ratio(spelled("Kilometer per hour"), "km/h", "1000", "3600"),
    unit("Mile per hour", "mi/hr", "0.44704"),
    ratio("Knot", "kt", "1852", "3600"),
    unit(spelled("Meter per second"), "m/s", "1"),
    unit("Feet per second", "ft/s", "0.3048"),
    unit("Speed of light", "c", "299792458"),
)

// Base: second.
private fun timeUnits() = listOf(
    unit("Hour", "hr", "3600"),
    unit("Minute", "min", "60"),
    unit("Millisecond", "msec", "0.001"),
    unit("Second", "sec", "1"),
    unit("Nanosecond", "nsec", "0.000000001"),
    unit("Day", "day", "86400"),
    unit("Microsecond", "μsec", "0.000001"),
    unit("Week", "week", "604800"),
    // 365 days, as Google Calculator counts it.
    unit("Year", "yr", "31536000"),
)

// Base: square metre.
private fun areaUnits() = listOf(
    unit(spelled("Square meter"), "m²", "1"),
    unit("Square foot", "ft²", "0.09290304"),
    unit("Hectare", "ha", "10000"),
    unit(spelled("Square kilometer"), "km²", "1000000"),
    unit(spelled("Square millimeter"), "mm²", "0.000001"),
    unit(spelled("Square centimeter"), "cm²", "0.0001"),
    unit("Square yard", "yd²", "0.83612736"),
    unit("Square inch", "in²", "0.00064516"),
    unit("Square mile", "mi²", "2589988.110336"),
    unit("Acre", "ac", "4046.8564224"),
)

// Base: bit.
private fun dataUnits(): List<CalcUnit> {
    fun decimal(power: Int) = exact("8").multiply(exact("1000".toBigInteger().pow(power).toString()))
    fun binary(power: Int) = exact("8").multiply(exact("1024".toBigInteger().pow(power).toString()))
    return listOf(
        CalcUnit("Megabyte", "MB", decimal(2)),
        CalcUnit("Gigabyte", "GB", decimal(3)),
        unit("Bit", "bit", "1"),
        unit("Byte", "B", "8"),
        CalcUnit("Gibibyte", "GiB", binary(3)),
        CalcUnit("Petabyte", "PB", decimal(5)),
        CalcUnit("Pebibyte", "PiB", binary(5)),
        CalcUnit("Kilobyte", "KB", decimal(1)),
        CalcUnit("Kibibyte", "KiB", binary(1)),
        CalcUnit("Terabyte", "TB", decimal(4)),
        CalcUnit("Tebibyte", "TiB", binary(4)),
        CalcUnit("Mebibyte", "MiB", binary(2)),
    )
}

// Base: litres per 100 km. US gallons.
private fun fuelUnits(): List<CalcUnit> {
    val litresPer100KmAtOne = exact(GALLON).divide(exact(MILE_KM))
    return listOf(
        unit(spelled("Liters per 100 kilometers"), "L/100km", "1"),
        CalcUnit("Miles per gallon", "mi/gal", litresPer100KmAtOne.multiply(exact("100")), reciprocal = true),
        CalcUnit("Gallons per 100 miles", "gal/100mi", litresPer100KmAtOne),
        CalcUnit(spelled("Kilometers per liter"), "km/L", exact("100"), reciprocal = true),
    )
}

private const val BTU = "1055.05585262"

// Base: watt.
private fun powerUnits() = listOf(
    unit("Kilowatt", "kW", "1000"),
    // 550 foot-pounds of force a second.
    CalcUnit("Horsepower", "HP", exact("550").multiply(exact("0.3048")).multiply(exact(POUND)).multiply(exact(GRAVITY))),
    ratio("British thermal unit per minute", "BTU/min", BTU, "60"),
    unit("Watt", "W", "1"),
)

// Base: joule.
private fun energyUnits() = listOf(
    unit("Joule", "J", "1"),
    unit("Calorie", "cal", "4.184"),
    unit("Kilojoule", "kJ", "1000"),
    unit("Kilocalorie", "kcal", "4184"),
    unit("Kilowatt-hour", "kWh", "3600000"),
    unit("British thermal unit", "BTU", BTU),
    // Google Calculator's own rounding of the therm; the exact one is 105505585.262.
    unit("Therm", "thm", "105500000"),
)

// Base: pascal.
private fun pressureUnits() = listOf(
    unit("Bar", "bar", "100000"),
    CalcUnit("Pound-force per square inch", "PSI", exact(POUND).multiply(exact(GRAVITY)).divide(exact("0.00064516"))),
    unit("Pascal", "Pa", "1"),
    unit("Atmosphere", "atm", "101325"),
    unit("Kilopascal", "kPa", "1000"),
    unit("Inch of mercury", "inHg", "3386.388640341"),
)

// Base: radian.
private fun angleUnits(): List<CalcUnit> {
    fun ofHalfTurn(parts: String) = UnifiedReal.PI.divide(exact(parts))
    return listOf(
        CalcUnit("Degree", "deg", ofHalfTurn("180")),
        unit("Radian", "rad", "1"),
        unit("Milliradian", "mrad", "0.001"),
        CalcUnit("Milliarcsecond", "masec", ofHalfTurn("648000000")),
        CalcUnit("Arcminute", "amin", ofHalfTurn("10800")),
        CalcUnit("Arcsecond", "asec", ofHalfTurn("648000")),
        unit("Microradian", "μrad", "0.000001"),
        CalcUnit("Microarcsecond", "μasec", ofHalfTurn("648000000000")),
    )
}

// Base: newton.
private fun forceUnits() = listOf(
    unit("Newton", "N", "1"),
    CalcUnit("Pound-force", "lbf", exact(POUND).multiply(exact(GRAVITY))),
    unit("Kilogram-force", "kgf", GRAVITY),
    unit("Dyne", "dyn", "0.00001"),
    CalcUnit("Poundal", "pdl", exact(POUND).multiply(exact("0.3048"))),
)
