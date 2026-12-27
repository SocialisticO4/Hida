package app.hida.vault.calculator.engine

import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/**
 * Types [text] key by key, as a user would: digits, ".", + − × ÷ % ( ) ^ ! √ ² π e, and the
 * function keys written as "sin(", "arcsin(", "ln(" ... "e^" is the e^x key, "⏨" the 10^x key.
 */
internal fun typed(text: String): Formula {
    val f = Formula()
    var i = 0
    while (i < text.length) {
        val fn = FUNCTIONS.entries.firstOrNull { text.startsWith(it.key, i) }
        if (fn != null) {
            f.add(fn.value)
            i += fn.key.length
            continue
        }
        val key = when (val c = text[i]) {
            in '0'..'9' -> CalcKey.entries[CalcKey.D0.ordinal + (c - '0')]
            '.' -> CalcKey.POINT
            '+' -> CalcKey.ADD
            '−', '-' -> CalcKey.SUB
            '×' -> CalcKey.MUL
            '÷' -> CalcKey.DIV
            '%' -> CalcKey.PERCENT
            '(' -> CalcKey.LPAREN
            ')' -> CalcKey.RPAREN
            '^' -> CalcKey.POWER
            '!' -> CalcKey.FACTORIAL
            '√' -> CalcKey.SQRT
            '²' -> CalcKey.SQUARE
            'π' -> CalcKey.PI
            'e' -> CalcKey.E
            '⏨' -> CalcKey.TEN_POW
            else -> throw IllegalArgumentException("no key for '$c'")
        }
        f.add(key)
        i++
    }
    return f
}

private val FUNCTIONS = linkedMapOf(
    "arcsin(" to CalcKey.ASIN,
    "arccos(" to CalcKey.ACOS,
    "arctan(" to CalcKey.ATAN,
    "sin(" to CalcKey.SIN,
    "cos(" to CalcKey.COS,
    "tan(" to CalcKey.TAN,
    "ln(" to CalcKey.LN,
    "log(" to CalcKey.LOG,
    "e^" to CalcKey.EXP,
)

internal fun outcome(text: String, degrees: Boolean = true): Outcome =
    Evaluate.evaluate(typed(text), degrees)

internal fun value(text: String, degrees: Boolean = true): UnifiedReal =
    when (val o = outcome(text, degrees)) {
        is Outcome.Value -> o.value
        is Outcome.Error -> {
            fail("\"$text\" gave the error ${o.message}")
            throw AssertionError()
        }
    }

internal fun errorOf(text: String, degrees: Boolean = true): String =
    when (val o = outcome(text, degrees)) {
        is Outcome.Error -> o.message
        is Outcome.Value -> {
            fail("\"$text\" gave a value, not an error")
            throw AssertionError()
        }
    }

/** The live preview line (30 digit widths) at its initial position. */
internal fun preview(text: String, degrees: Boolean = true): String = shown(value(text, degrees), 30)

/** The result line after "=" (21 digit widths) at its initial position. */
internal fun final(text: String, degrees: Boolean = true): String = shown(value(text, degrees), 21)

internal fun shown(v: UnifiedReal, maxChars: Int): String {
    val r = ResultText(v, maxChars)
    return r.at(r.initialOffset).text
}

/** Asserts that [text] evaluates exactly to the rational [num]/[den]. */
internal fun assertExact(text: String, num: Long, den: Long = 1, degrees: Boolean = true) {
    val v = value(text, degrees)
    val r = v.boundedRationalValue()
    assertTrue("\"$text\" is not known rational: $v", r != null)
    assertTrue("\"$text\" = ${r!!.toNiceString()}, not $num/$den", r == BoundedRational(num, den))
}
