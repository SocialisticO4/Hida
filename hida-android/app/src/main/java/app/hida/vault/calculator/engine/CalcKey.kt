/*
 * Copyright (C) 2015 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Ported to Kotlin for Hida (2026). Changes: the key/character mapping of KeyMaps.java only, for the CalcKey enum instead of Android button ids; Google Calculator's symbols (arcsin(, e^, 10^); no localisation.

package app.hida.vault.calculator.engine

/**
 * The calculator keys a [Formula] understands (ExactCalculator's button ids).
 * [EXP] (e^x) and [TEN_POW] (10^x) are entered as "e^" and "10^": the exponent is typed after them.
 */
enum class CalcKey {
    D0, D1, D2, D3, D4, D5, D6, D7, D8, D9, POINT,
    ADD, SUB, MUL, DIV, PERCENT, LPAREN, RPAREN, POWER, FACTORIAL, SQRT, SQUARE,
    SIN, COS, TAN, ASIN, ACOS, ATAN, LN, LOG,
    EXP /* e^x */, TEN_POW /* 10^x */, PI, E,
}

// KeyMaps: mappings between keys, characters and their roles. Hida shows the formula exactly as
// Google Calculator does: no digit grouping, "−" (U+2212), "×", "÷", "arcsin(" etc.

internal const val NOT_DIGIT = 10

internal const val ELLIPSIS = "…"

internal const val MINUS_SIGN = '−'

/** The text a key adds to the formula (KeyMaps.toString). */
internal val CalcKey.symbol: String
    get() = when (this) {
        CalcKey.D0 -> "0"
        CalcKey.D1 -> "1"
        CalcKey.D2 -> "2"
        CalcKey.D3 -> "3"
        CalcKey.D4 -> "4"
        CalcKey.D5 -> "5"
        CalcKey.D6 -> "6"
        CalcKey.D7 -> "7"
        CalcKey.D8 -> "8"
        CalcKey.D9 -> "9"
        CalcKey.POINT -> "."
        CalcKey.ADD -> "+"
        CalcKey.SUB -> "−"
        CalcKey.MUL -> "×"
        CalcKey.DIV -> "÷"
        CalcKey.PERCENT -> "%"
        CalcKey.LPAREN -> "("
        CalcKey.RPAREN -> ")"
        CalcKey.POWER -> "^"
        CalcKey.FACTORIAL -> "!"
        CalcKey.SQRT -> "√"
        CalcKey.SQUARE -> "²"
        CalcKey.SIN -> "sin("
        CalcKey.COS -> "cos("
        CalcKey.TAN -> "tan("
        CalcKey.ASIN -> "arcsin("
        CalcKey.ACOS -> "arccos("
        CalcKey.ATAN -> "arctan("
        CalcKey.LN -> "ln("
        CalcKey.LOG -> "log("
        CalcKey.EXP -> "e^"
        CalcKey.TEN_POW -> "10^"
        CalcKey.PI -> "π"
        CalcKey.E -> "e"
    }

/**
 * Does a key correspond to a binary operator?
 */
internal val CalcKey.isBinary: Boolean
    get() = when (this) {
        CalcKey.POWER, CalcKey.MUL, CalcKey.DIV, CalcKey.ADD, CalcKey.SUB -> true
        else -> false
    }

/**
 * Does a key correspond to a trig function?
 */
internal val CalcKey.isTrigFunc: Boolean
    get() = when (this) {
        CalcKey.SIN, CalcKey.COS, CalcKey.TAN, CalcKey.ASIN, CalcKey.ACOS, CalcKey.ATAN -> true
        else -> false
    }

/**
 * Does a key correspond to a function that introduces an implicit lparen?
 */
internal val CalcKey.isFunc: Boolean
    get() = isTrigFunc || this == CalcKey.LN || this == CalcKey.LOG

/**
 * Does a key correspond to a prefix operator?
 */
internal val CalcKey.isPrefix: Boolean
    get() = this == CalcKey.SQRT || this == CalcKey.SUB

/**
 * Does a key correspond to a suffix operator?
 */
internal val CalcKey.isSuffix: Boolean
    get() = this == CalcKey.FACTORIAL || this == CalcKey.PERCENT || this == CalcKey.SQUARE

/**
 * Map key to digit or NOT_DIGIT.
 */
internal val CalcKey.digVal: Int
    get() = when (this) {
        CalcKey.D0 -> 0
        CalcKey.D1 -> 1
        CalcKey.D2 -> 2
        CalcKey.D3 -> 3
        CalcKey.D4 -> 4
        CalcKey.D5 -> 5
        CalcKey.D6 -> 6
        CalcKey.D7 -> 7
        CalcKey.D8 -> 8
        CalcKey.D9 -> 9
        else -> NOT_DIGIT
    }

/**
 * Map digit to corresponding key.  Inverse of above.
 */
internal fun keyForDigVal(v: Int): CalcKey? = when (v) {
    0 -> CalcKey.D0
    1 -> CalcKey.D1
    2 -> CalcKey.D2
    3 -> CalcKey.D3
    4 -> CalcKey.D4
    5 -> CalcKey.D5
    6 -> CalcKey.D6
    7 -> CalcKey.D7
    8 -> CalcKey.D8
    9 -> CalcKey.D9
    else -> null
}

/**
 * Return the key corresponding to the supplied (typed or pasted) character, or null.
 * Hida also maps the "√", "²" and "π" characters the formula itself shows.
 */
internal fun keyForChar(c: Char): CalcKey? {
    if (c in '0'..'9') {
        return keyForDigVal(c - '0')
    }
    return when (c) {
        '.' -> CalcKey.POINT
        '-', MINUS_SIGN -> CalcKey.SUB
        '+' -> CalcKey.ADD
        '*', '×' -> CalcKey.MUL // MULTIPLICATION SIGN
        '/', '÷' -> CalcKey.DIV // DIVISION SIGN
        // We no longer localize function names, so they can't start with an 'e' or 'p'.
        'e', 'E' -> CalcKey.E
        'p', 'P', 'π' -> CalcKey.PI
        '^' -> CalcKey.POWER
        '!' -> CalcKey.FACTORIAL
        '%' -> CalcKey.PERCENT
        '(' -> CalcKey.LPAREN
        ')' -> CalcKey.RPAREN
        '√' -> CalcKey.SQRT
        '²' -> CalcKey.SQUARE
        else -> null
    }
}

/**
 * Map typed function name strings to corresponding keys.
 * We include both the names shown on the keys and standard English names.
 */
private val keyForFun: Map<String, CalcKey> = mapOf(
    "sin" to CalcKey.SIN,
    "cos" to CalcKey.COS,
    "tan" to CalcKey.TAN,
    "arcsin" to CalcKey.ASIN,
    "arccos" to CalcKey.ACOS,
    "arctan" to CalcKey.ATAN,
    "asin" to CalcKey.ASIN,
    "acos" to CalcKey.ACOS,
    "atan" to CalcKey.ATAN,
    "sin⁻¹" to CalcKey.ASIN,
    "cos⁻¹" to CalcKey.ACOS,
    "tan⁻¹" to CalcKey.ATAN,
    "ln" to CalcKey.LN,
    "log" to CalcKey.LOG,
    "sqrt" to CalcKey.SQRT, // special treatment
)

/**
 * Return function key for the substring of s starting at pos and ending with
 * the next "(".  Return null if there is none.
 */
internal fun funForString(s: String, pos: Int): CalcKey? {
    val parenPos = s.indexOf('(', pos)
    if (parenPos != -1) {
        return keyForFun[s.substring(pos, parenPos)]
    }
    return null
}

/**
 * Return the display form of the string s representing a numeric answer
 * (KeyMaps.translateResult): "-" becomes "−", the exponent marker is "E".
 */
internal fun translateResult(s: String): String {
    val result = StringBuilder()
    val len = s.length
    for (i in 0 until len) {
        val c = s[i]
        if (i < len - 1 || c != 'e') {
            when (c) {
                '-' -> result.append(MINUS_SIGN)
                'e' -> result.append('E')
                ' ' -> result.append(' ') // CHAR_DIGIT_UNKNOWN
                else -> result.append(c)
            }
        }
    }
    return result.toString()
}
