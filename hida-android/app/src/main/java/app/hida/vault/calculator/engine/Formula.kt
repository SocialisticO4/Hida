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

// Ported to Kotlin for Hida (2026). Changes: CalculatorExpr with the key handling of Evaluator.append/add10pow/addExponent/exponentEnd and Calculator.addExplicitKeyToExpr/addChars (Copyright (C) 2016 The Android Open Source Project, same licence); values instead of an expression database; no serialization or Android text; e^x as e^, tan via UnifiedReal.tan(), 0^0 and size checks, closing parens before evaluation.

package app.hida.vault.calculator.engine

import java.math.BigInteger

/**
 * The expression being typed: a sequence of "tokens" (port of CalculatorExpr, with the key
 * handling of Evaluator.append/delete and Calculator.addExplicitKeyToExpr/addChars).
 * Number tokens are digit strings as typed; operator tokens are [CalcKey]s; a pre-evaluated value
 * ([appendValue]) is one token shown as its display string.
 * Expressions are parsed only during evaluation; no explicit parse tree is maintained.
 *
 * Not thread-safe: hand a [copy] to a background evaluation.
 */
class Formula private constructor(private val tokens: ArrayList<Token>) {

    constructor() : this(ArrayList())

    val isEmpty: Boolean
        get() = tokens.isEmpty()

    /**
     * The formula exactly as shown: "12+7×sin(30", "√−1", "2π", "arcsin(", "e^", "10^", "5²".
     * No digit grouping; minus is U+2212.
     */
    val text: String
        get() {
            val sb = StringBuilder()
            for (t in tokens) sb.append(t.text)
            return sb.toString()
        }

    /**
     * Append a key press. Returns false, leaving the formula unchanged, if the key would clearly
     * be a syntax error (a binary operator with nothing to apply to, a second decimal point).
     * A binary operator replaces a trailing binary operator; minus after an operator is a sign.
     */
    fun add(key: CalcKey): Boolean {
        return when (key) {
            CalcKey.TEN_POW -> {
                add10pow() // Handled as macro expansion.
                true
            }
            CalcKey.EXP -> {
                // Hida: Google Calculator enters e^x as "e^" followed by the exponent.
                addToken(CalcKey.E)
                addToken(CalcKey.POWER)
                true
            }
            else -> {
                // Calculator.addExplicitKeyToExpr: a typed minus replaces a trailing + or −.
                if (key == CalcKey.SUB) {
                    removeTrailingAdditiveOperators()
                }
                addToken(key)
            }
        }
    }

    /**
     * Undo the last key addition, if any: the last digit or point of a number, or a whole
     * operator token ("sin(" at once), or a pre-evaluated value.
     */
    fun delete() {
        val s = tokens.size
        if (s == 0) {
            return
        }
        val last = tokens[s - 1]
        if (last is Constant) {
            last.delete()
            if (!last.isEmpty()) {
                return
            }
        }
        tokens.removeAt(s - 1)
    }

    /**
     * Remove all tokens from the expression.
     */
    fun clear() {
        tokens.clear()
    }

    /**
     * Is the current expression worth evaluating? False for a bare number (with or without a
     * leading minus) and for an exactly shown value, so "=" does nothing then.
     */
    fun hasInterestingOps(): Boolean {
        val last = trailingBinaryOpsStart()
        var first = 0
        if (last > first && isOperatorUnchecked(tokens, first, CalcKey.SUB)) {
            // Leading minus is not by itself interesting.
            first++
        }
        for (i in first until last) {
            val t1 = tokens[i]
            if (t1 is Operator || t1 is PreEval && t1.hasEllipsis()) {
                return true
            }
        }
        return false
    }

    /**
     * Does the expression contain trig operations?
     */
    fun hasTrigFuncs(): Boolean {
        for (t in tokens) {
            if (t is Operator && t.id.isTrigFunc) {
                return true
            }
        }
        return false
    }

    /** The number of "(" (including those of functions such as "sin(") not yet closed. */
    fun openParens(): Int {
        var depth = 0
        for (t in tokens) {
            if (t is Operator) {
                if (t.id == CalcKey.LPAREN || t.id.isFunc) {
                    depth++
                } else if (t.id == CalcKey.RPAREN && depth > 0) {
                    depth--
                }
            }
        }
        return depth
    }

    /**
     * Does the last token complete a value: a number (also one ending in a point), π, e, ")",
     * "!", "%", "²", or a pre-evaluated value?
     */
    fun endsWithOperand(): Boolean {
        val last = tokens.lastOrNull() ?: return false
        return when (last) {
            is Constant -> !last.isEmpty() && (last.whole.isNotEmpty() || last.fraction.isNotEmpty())
            is PreEval -> true
            is Operator -> when (last.id) {
                CalcKey.PI, CalcKey.E, CalcKey.RPAREN, CalcKey.FACTORIAL, CalcKey.PERCENT,
                CalcKey.SQUARE -> true
                else -> false
            }
        }
    }

    /**
     * The typed digits if the formula is exactly one unsigned whole number (digits only), else
     * null.
     */
    fun digitsOnly(): String? {
        if (tokens.size != 1) return null
        val c = tokens[0] as? Constant ?: return null
        if (c.sawDecimal || c.exponent != 0 || c.whole.isEmpty()) return null
        return c.whole
    }

    /**
     * Returns a logical deep copy of the Formula.
     * Operator and PreEval tokens are immutable, and thus aren't really copied.
     */
    fun copy(): Formula {
        val result = Formula()
        for (t in tokens) {
            if (t is Constant) {
                result.tokens.add(t.clone())
            } else {
                result.tokens.add(t)
            }
        }
        return result
    }

    /**
     * Append a pre-evaluated value (memory recall, a reused result), shown as [display].
     * As in ExactCalculator, a visible "×" is inserted after a number or another value; after
     * π, e, ")", "!", "%" or "²" juxtaposition multiplies.
     */
    fun appendValue(value: UnifiedReal, display: String) {
        val s = tokens.size
        if (s != 0 && tokens[s - 1] !is Operator) {
            // Fudge it by adding an explicit multiplication.  We would have interpreted it as
            // such anyway, and this makes it recognizable to the user.
            tokens.add(Operator(CalcKey.MUL))
        }
        tokens.add(PreEval(value, display, showsExactly(value, display)))
    }

    /**
     * Paste: append text made of digits, ".", + - − × * ÷ / % ^ ! ( ) π e √ ², sin( cos( tan(
     * ln( log( and the inverses (arcsin(, asin(, sin⁻¹( ...), sqrt(, and numbers such as
     * "1.5E23" or "2E−7". Spaces and "," are skipped. Returns false, leaving the formula
     * unchanged, if any part is not understood or would be rejected as a key press.
     */
    fun appendText(text: String): Boolean {
        val work = copy()
        if (!work.addChars(text)) {
            return false
        }
        tokens.clear()
        tokens.addAll(work.tokens)
        return true
    }

    // ───── Internals ─────

    /**
     * Does this expression end with a numeric constant?
     * As opposed to an operator or preevaluated expression.
     */
    private fun hasTrailingConstant(): Boolean {
        val s = tokens.size
        if (s == 0) {
            return false
        }
        return tokens[s - 1] is Constant
    }

    /**
     * Does this expression end with a binary operator?
     */
    private fun hasTrailingBinary(): Boolean {
        val s = tokens.size
        if (s == 0) return false
        val t = tokens[s - 1] as? Operator ?: return false
        return t.id.isBinary
    }

    /**
     * Append press of the given key to expression (CalculatorExpr.add).
     * If the insertion would clearly result in a syntax error, either just return false
     * and do nothing, or make an adjustment to avoid the problem.  We do the latter only
     * for unambiguous consecutive binary operators, in which case we delete the first
     * operator.
     */
    private fun addToken(id: CalcKey): Boolean {
        var s = tokens.size
        val d = id.digVal
        val binary = id.isBinary
        val lastTok = if (s == 0) null else tokens[s - 1]
        val lastOp = (lastTok as? Operator)?.id
        // Quietly replace a trailing binary operator with another one, unless the second
        // operator is minus, in which case we just allow it as a unary minus.
        if (binary && !id.isPrefix) {
            if (s == 0 || lastOp == CalcKey.LPAREN || lastOp?.isFunc == true ||
                lastOp?.isPrefix == true && lastOp != CalcKey.SUB
            ) {
                return false
            }
            // Hida: also refuse when the operators being replaced follow nothing that the new
            // one could apply to ("−" then "×", "(−" then "×"): the original left "×" or "(×".
            val start = trailingBinaryOpsStart()
            if (start < s) {
                val before = if (start == 0) null else tokens[start - 1]
                if (before == null || before is Operator &&
                    (before.id == CalcKey.LPAREN || before.id.isFunc || before.id.isPrefix)
                ) {
                    return false
                }
            }
            while (hasTrailingBinary()) {
                delete()
            }
            // s invalid and not used below.
        }
        val isConstPiece = (d != NOT_DIGIT || id == CalcKey.POINT)
        if (isConstPiece) {
            // Since we treat juxtaposition as multiplication, a constant can appear anywhere.
            if (s == 0) {
                tokens.add(Constant())
                s++
            } else {
                val last = tokens[s - 1]
                if (last !is Constant) {
                    if (last is PreEval) {
                        // Add explicit multiplication to avoid confusing display.
                        tokens.add(Operator(CalcKey.MUL))
                        s++
                    }
                    tokens.add(Constant())
                    s++
                }
            }
            return (tokens[s - 1] as Constant).add(id)
        } else {
            tokens.add(Operator(id))
            return true
        }
    }

    /**
     * Remove trailing op_add and op_sub operators.
     */
    private fun removeTrailingAdditiveOperators() {
        while (true) {
            val s = tokens.size
            if (s == 0) {
                break
            }
            val lastTok = tokens[s - 1] as? Operator ?: break
            val lastOp = lastTok.id
            if (lastOp != CalcKey.ADD && lastOp != CalcKey.SUB) {
                break
            }
            delete()
        }
    }

    /**
     * Add the power of 10 operator to the expression (Evaluator.add10pow).
     * This is treated essentially as a macro expansion.
     */
    private fun add10pow() {
        val s = tokens.size
        if (s != 0 && tokens[s - 1] !is Operator) {
            // As CalculatorExpr.append: don't glue "10" onto a number or a value.
            tokens.add(Operator(CalcKey.MUL))
        }
        val ten = Constant()
        ten.add(CalcKey.D1)
        ten.add(CalcKey.D0)
        tokens.add(ten)
        addToken(CalcKey.POWER)
    }

    /**
     * Add the exponent represented by s[begin..end) to the constant at the end of current
     * expression (Evaluator.addExponent).
     * The end of the current expression must be a constant.  Exponents have the same syntax as
     * for exponentEnd().
     */
    private fun addExponent(s: String, begin: Int, end: Int) {
        var sign = 1
        var exp = 0
        var i = begin + 1
        // We do the decimal conversion ourselves to exactly match exponentEnd() conventions
        // and handle various kinds of digits on input.  Also avoids allocation.
        if (keyForChar(s[i]) == CalcKey.SUB) {
            sign = -1
            ++i
        }
        while (i < end) {
            exp = 10 * exp + Character.digit(s[i], 10)
            ++i
        }
        (tokens[tokens.size - 1] as Constant).addExponent(sign * exp)
    }

    /**
     * Add input characters to the end of the expression (Calculator.addChars, pasted text).
     * Map them to the appropriate key presses when possible. Returns false at the first
     * character that cannot be used.
     */
    private fun addChars(moreChars: String): Boolean {
        var current = 0
        val len = moreChars.length
        var lastWasDigit = false
        while (current < len) {
            val c = moreChars[current]
            if (Character.isSpaceChar(c) || c == ',') {
                ++current
                continue
            }
            val k = keyForChar(c)
            val expEnd = if (lastWasDigit) exponentEnd(moreChars, current) else current
            if (lastWasDigit && current != expEnd) {
                // Process scientific notation with 'E' when pasting, in spite of ambiguity
                // with base of natural log.
                // Otherwise the 10^x key is the user's friend.
                addExponent(moreChars, current, expEnd)
                current = expEnd
                lastWasDigit = false
                continue
            } else {
                val isDigit = k != null && k.digVal != NOT_DIGIT
                if (current == 0 && (isDigit || k == CalcKey.POINT) && hasTrailingConstant()) {
                    // Refuse to concatenate pasted content to trailing constant.
                    // This makes pasting of calculator results more consistent, whether or
                    // not the old calculator instance is still around.
                    addToken(CalcKey.MUL)
                }
                lastWasDigit = (isDigit || lastWasDigit && k == CalcKey.POINT)
            }
            if (k != null) {
                if (!addToken(k)) return false
                ++current
                continue
            }
            val f = funForString(moreChars, current)
            if (f != null) {
                if (!addToken(f)) return false
                if (f == CalcKey.SQRT) {
                    // Square root entered as function; don't lose the parenthesis.
                    addToken(CalcKey.LPAREN)
                }
                current = moreChars.indexOf('(', current) + 1
                continue
            }
            // There are characters left, but we can't convert them to key presses.
            return false
        }
        return true
    }

    /**
     * Return the starting position of the sequence of trailing binary operators.
     */
    private fun trailingBinaryOpsStart(): Int {
        var result = tokens.size
        while (result > 0) {
            val last = tokens[result - 1] as? Operator ?: break
            if (!last.id.isBinary) break
            --result
        }
        return result
    }

    /**
     * The tokens to evaluate: trailing binary operators dropped and unmatched "(" closed, as
     * the live preview needs (Hida; ExactCalculator evaluated a prefix and relied on the parser
     * accepting missing ")").
     */
    internal fun tokensForEvaluation(): List<Token> {
        val end = trailingBinaryOpsStart()
        val result = ArrayList<Token>(end + 4)
        var depth = 0
        for (i in 0 until end) {
            val t = tokens[i]
            result.add(if (t is Constant) t.clone() else t)
            if (t is Operator) {
                if (t.id == CalcKey.LPAREN || t.id.isFunc) {
                    depth++
                } else if (t.id == CalcKey.RPAREN && depth > 0) {
                    depth--
                }
            }
        }
        repeat(depth) { result.add(Operator(CalcKey.RPAREN)) }
        return result
    }

    companion object {
        /**
         * Maximum number of characters in a scientific notation exponent.
         */
        private const val MAX_EXP_CHARS = 8

        /**
         * Return the index of the character after the exponent starting at s[offset].
         * Return offset if there is no exponent at that position.
         * Exponents have syntax E[-]digit* .  "E2" and "E-2" are valid.  "E+2" and "e2" are not.
         * We allow any Unicode digits, and either of the commonly used minus characters.
         */
        internal fun exponentEnd(s: String, offset: Int): Int {
            var i = offset
            val len = s.length
            if (i >= len - 1 || s[i] != 'E') {
                return offset
            }
            ++i
            if (keyForChar(s[i]) == CalcKey.SUB) {
                ++i
            }
            if (i == len || !Character.isDigit(s[i])) {
                return offset
            }
            ++i
            while (i < len && Character.isDigit(s[i])) {
                ++i
                if (i > offset + MAX_EXP_CHARS) {
                    return offset
                }
            }
            return i
        }

        /**
         * Does [display] read back as exactly [value]? Then a formula holding only that value is
         * as uninteresting as a typed number (ExactCalculator's PreEval.hasEllipsis()).
         */
        private fun showsExactly(value: UnifiedReal, display: String): Boolean {
            if (display.contains(ELLIPSIS)) return false
            val rational = value.boundedRationalValue() ?: return false
            val parsed = Formula()
            if (!parsed.addChars(display)) return false
            val t = parsed.tokens
            val negative = t.size == 2 && t[0] is Operator && (t[0] as Operator).id == CalcKey.SUB
            val number = (if (negative) t[1] else t.singleOrNull()) as? Constant ?: return false
            val shown = try {
                number.toRational()
            } catch (e: SyntaxException) {
                return false
            }
            val signed = if (negative) BoundedRational.negate(shown)!! else shown
            return signed.compareTo(rational) == 0
        }
    }
}

// ───── Tokens ─────

internal sealed class Token {
    /**
     * A textual representation of the token, as shown in the formula.
     */
    abstract val text: String
}

/**
 * Representation of an operator token
 */
internal class Operator(val id: CalcKey) : Token() {
    override val text: String
        get() = id.symbol
}

/**
 * Representation of a (possibly incomplete) numerical constant.
 * Supports addition and removal of trailing characters; hence mutable.
 */
internal class Constant : Token() {
    var sawDecimal = false
    var whole = "" // String preceding decimal point.
    var fraction = "" // String after decimal point.
    var exponent = 0 // Explicit exponent, only generated through addExponent.

    // Given a key press, append corresponding digit.
    // We assume id is a digit or decimal point.
    // Just return false if this was the second (or later) decimal point
    // in this constant.
    // Assumes that this constant does not have an exponent.
    fun add(id: CalcKey): Boolean {
        if (id == CalcKey.POINT) {
            if (sawDecimal || exponent != 0) return false
            sawDecimal = true
            return true
        }
        val v = id.digVal
        if (exponent != 0) {
            if (Math.abs(exponent) <= 10000) {
                if (exponent > 0) {
                    exponent = 10 * exponent + v
                } else {
                    exponent = 10 * exponent - v
                }
                return true
            } else { // Too large; refuse
                return false
            }
        }
        if (sawDecimal) {
            fraction += v
        } else {
            whole += v
        }
        return true
    }

    fun addExponent(exp: Int) {
        // Note that adding a 0 exponent is a no-op.  That's OK.
        exponent = exp
    }

    /**
     * Undo the last add or remove last exponent digit.
     * Assumes the constant is nonempty.
     */
    fun delete() {
        if (exponent != 0) {
            exponent /= 10
            // Once zero, it can only be added back with addExponent.
        } else if (fraction.isNotEmpty()) {
            fraction = fraction.substring(0, fraction.length - 1)
        } else if (sawDecimal) {
            sawDecimal = false
        } else {
            whole = whole.substring(0, whole.length - 1)
        }
    }

    fun isEmpty(): Boolean {
        return !sawDecimal && whole.isEmpty()
    }

    /**
     * Produce human-readable string representation of constant, as typed.
     * Hida: no digit grouping.
     */
    override val text: String
        get() {
            var result = whole
            if (sawDecimal) {
                result += '.'
                result += fraction
            }
            if (exponent != 0) {
                result += "E$exponent"
            }
            return translateResult(result)
        }

    /**
     * Return BoundedRational representation of constant, if well-formed.
     * Result is never null.
     */
    fun toRational(): BoundedRational {
        var w = whole
        if (w.isEmpty()) {
            if (fraction.isEmpty()) {
                // Decimal point without digits.
                throw SyntaxException()
            } else {
                w = "0"
            }
        }
        var num = BigInteger(w + fraction)
        var den = BigInteger.TEN.pow(fraction.length)
        if (exponent > 0) {
            num = num.multiply(BigInteger.TEN.pow(exponent))
        }
        if (exponent < 0) {
            den = den.multiply(BigInteger.TEN.pow(-exponent))
        }
        return BoundedRational(num, den)
    }

    fun clone(): Constant {
        val result = Constant()
        result.whole = whole
        result.fraction = fraction
        result.sawDecimal = sawDecimal
        result.exponent = exponent
        return result
    }
}

/**
 * The token for a previously evaluated value (a reused result or memory recall). It holds the
 * value itself and the short text shown for it.
 */
internal class PreEval(
    val value: UnifiedReal,
    private val shortRep: String,
    private val exact: Boolean,
) : Token() {
    override val text: String
        get() = shortRep

    // Hida: "the shown text is not the whole value", which ExactCalculator tested by looking for
    // an ellipsis in its abbreviation.
    fun hasEllipsis(): Boolean = !exact
}

internal class SyntaxException : Exception {
    constructor() : super()
    constructor(s: String) : super(s)
}

// ───── Evaluation (CalculatorExpr.eval and the recursive descent parser) ─────

/**
 * Evaluates a token list (see [Formula.tokensForEvaluation]).
 * The following methods can all throw IndexOutOfBoundsException in the event of a syntax
 * error.  We expect that to be caught in eval below.
 */
internal class FormulaEvaluator(
    private val mExpr: List<Token>,
    private val mDegreeMode: Boolean,
) {
    // Length of prefix to evaluate.
    private val mPrefixLength: Int = mExpr.size

    /**
     * Internal evaluation functions return an EvalRet pair.
     * We compute rational (BoundedRational) results when possible, both as a performance
     * optimization, and to detect errors exactly when we can.
     */
    private class EvalRet(
        var pos: Int, // Next position (expression index) to be parsed.
        val value: UnifiedReal, // Constructive Real result of evaluating subexpression.
    )

    private fun toRadians(x: UnifiedReal): UnifiedReal {
        return if (mDegreeMode) {
            x.multiply(UnifiedReal.RADIANS_PER_DEGREE)
        } else {
            x
        }
    }

    private fun fromRadians(x: UnifiedReal): UnifiedReal {
        return if (mDegreeMode) {
            x.divide(UnifiedReal.RADIANS_PER_DEGREE)
        } else {
            x
        }
    }

    private fun isOperator(i: Int, op: CalcKey): Boolean {
        if (i >= mPrefixLength) {
            return false
        }
        return isOperatorUnchecked(mExpr, i, op)
    }

    // The following functions all evaluate some kind of expression starting at position i in
    // mExpr in a specified evaluation context.  They return both the expression value (as
    // constructive real and, if applicable, as BoundedRational) and the position of the next token
    // that was not used as part of the evaluation.
    // This is essentially a simple recursive descent parser combined with expression evaluation.

    private fun evalUnary(i: Int): EvalRet {
        val t = mExpr[i]
        if (t is Constant) {
            return EvalRet(i + 1, UnifiedReal(t.toRational()))
        }
        if (t is PreEval) {
            return EvalRet(i + 1, t.value)
        }
        when ((t as Operator).id) {
            CalcKey.PI -> return EvalRet(i + 1, UnifiedReal.PI)
            CalcKey.E -> return EvalRet(i + 1, UnifiedReal.E)
            CalcKey.SQRT -> {
                // Seems to have highest precedence.
                // Does not add implicit paren.
                // Does seem to accept a leading minus.
                return if (isOperator(i + 1, CalcKey.SUB)) {
                    val a = evalUnary(i + 2)
                    EvalRet(a.pos, a.value.negate().sqrt())
                } else {
                    val a = evalUnary(i + 1)
                    EvalRet(a.pos, a.value.sqrt())
                }
            }
            CalcKey.LPAREN -> {
                val a = evalExpr(i + 1)
                if (isOperator(a.pos, CalcKey.RPAREN)) {
                    a.pos++
                }
                return EvalRet(a.pos, a.value)
            }
            else -> {}
        }
        val id = t.id
        if (!id.isFunc) {
            throw SyntaxException("Unrecognized token in expression")
        }
        val argVal = evalExpr(i + 1)
        if (isOperator(argVal.pos, CalcKey.RPAREN)) {
            argVal.pos++
        }
        val result = when (id) {
            CalcKey.SIN -> toRadians(argVal.value).sin()
            CalcKey.COS -> toRadians(argVal.value).cos()
            // Hida: UnifiedReal.tan() reports tan 90° as a domain error, as Google Calculator
            // does (ExactCalculator divided sin by cos here, giving "Can't divide by 0").
            CalcKey.TAN -> toRadians(argVal.value).tan()
            CalcKey.LN -> argVal.value.ln()
            CalcKey.LOG -> argVal.value.ln().divide(UnifiedReal.TEN.ln())
            CalcKey.ASIN -> fromRadians(argVal.value.asin())
            CalcKey.ACOS -> fromRadians(argVal.value.acos())
            CalcKey.ATAN -> fromRadians(argVal.value.atan())
            else -> throw SyntaxException("Unrecognized token in expression")
        }
        return EvalRet(argVal.pos, result)
    }

    private fun evalSuffix(i: Int): EvalRet {
        val tmp = evalUnary(i)
        var cpos = tmp.pos
        var value = tmp.value

        var isFact = false
        var isSquared = false
        while (isOperator(cpos, CalcKey.FACTORIAL).also { isFact = it } ||
            isOperator(cpos, CalcKey.SQUARE).also { isSquared = it } ||
            isOperator(cpos, CalcKey.PERCENT)
        ) {
            if (isFact) {
                checkFactorialSize(value)
                value = value.fact()
            } else if (isSquared) {
                value = value.multiply(value)
            } else /* percent */ {
                value = value.multiply(ONE_HUNDREDTH)
            }
            ++cpos
        }
        return EvalRet(cpos, value)
    }

    private fun evalFactor(i: Int): EvalRet {
        val result1 = evalSuffix(i)
        var cpos = result1.pos // current position
        var value = result1.value // value so far
        if (isOperator(cpos, CalcKey.POWER)) {
            val exp = evalSignedFactor(cpos + 1)
            cpos = exp.pos
            checkPower(value, exp.value)
            value = value.pow(exp.value)
        }
        return EvalRet(cpos, value)
    }

    private fun evalSignedFactor(i: Int): EvalRet {
        val negative = isOperator(i, CalcKey.SUB)
        var cpos = if (negative) i + 1 else i
        val tmp = evalFactor(cpos)
        cpos = tmp.pos
        val result = if (negative) tmp.value.negate() else tmp.value
        return EvalRet(cpos, result)
    }

    private fun canStartFactor(i: Int): Boolean {
        if (i >= mExpr.size) return false
        val t = mExpr[i] as? Operator ?: return true
        val id = t.id
        if (id.isBinary) return false
        return when (id) {
            CalcKey.FACTORIAL, CalcKey.RPAREN -> false
            else -> true
        }
    }

    private fun evalTerm(i: Int): EvalRet {
        var tmp = evalSignedFactor(i)
        var isMul = false
        var isDiv = false
        var cpos = tmp.pos // Current position in expression.
        var value = tmp.value // Current value.
        while (isOperator(cpos, CalcKey.MUL).also { isMul = it } ||
            isOperator(cpos, CalcKey.DIV).also { isDiv = it } ||
            canStartFactor(cpos)
        ) {
            if (isMul || isDiv) ++cpos
            tmp = evalSignedFactor(cpos)
            value = if (isDiv) {
                value.divide(tmp.value)
            } else {
                value.multiply(tmp.value)
            }
            cpos = tmp.pos
            isDiv = false
            isMul = false
        }
        return EvalRet(cpos, value)
    }

    /**
     * Is the subexpression starting at pos a simple percent constant?
     * This is used to recognize exppressions like 200+10%, which we handle specially.
     * This is defined as a Constant or PreEval token, followed by a percent sign, and followed
     * by either nothing or an additive operator.
     * Note that we are intentionally far more restrictive in recognizing such expressions than
     * e.g. http://blogs.msdn.com/b/oldnewthing/archive/2008/01/10/7047497.aspx .
     * When in doubt, we fall back to the the naive interpretation of % as 1/100.
     * Note that 100+(10)% yields 100.1 while 100+10% yields 110.  This may be controversial,
     * but is consistent with Google web search.
     */
    private fun isPercent(pos: Int): Boolean {
        if (mExpr.size < pos + 2 || !isOperatorUnchecked(mExpr, pos + 1, CalcKey.PERCENT)) {
            return false
        }
        val number = mExpr[pos]
        if (number is Operator) {
            return false
        }
        if (mExpr.size == pos + 2) {
            return true
        }
        val op = mExpr[pos + 2] as? Operator ?: return false
        return op.id == CalcKey.ADD || op.id == CalcKey.SUB || op.id == CalcKey.RPAREN
    }

    /**
     * Compute the multiplicative factor corresponding to an N% addition or subtraction.
     * @param pos position of Constant or PreEval expression token corresponding to N.
     * @param isSubtraction this is a subtraction, as opposed to addition.
     * @return UnifiedReal value and position, which is pos + 2, i.e. after percent sign
     */
    private fun getPercentFactor(pos: Int, isSubtraction: Boolean): EvalRet {
        val tmp = evalUnary(pos)
        var value = if (isSubtraction) tmp.value.negate() else tmp.value
        value = UnifiedReal.ONE.add(value.multiply(ONE_HUNDREDTH))
        return EvalRet(pos + 2 /* after percent sign */, value)
    }

    private fun evalExpr(i: Int): EvalRet {
        var tmp = evalTerm(i)
        var isPlus = false
        var cpos = tmp.pos
        var value = tmp.value
        while (isOperator(cpos, CalcKey.ADD).also { isPlus = it } ||
            isOperator(cpos, CalcKey.SUB)
        ) {
            if (isPercent(cpos + 1)) {
                tmp = getPercentFactor(cpos + 1, !isPlus)
                value = value.multiply(tmp.value)
            } else {
                tmp = evalTerm(cpos + 1)
                value = if (isPlus) {
                    value.add(tmp.value)
                } else {
                    value.subtract(tmp.value)
                }
            }
            cpos = tmp.pos
        }
        return EvalRet(cpos, value)
    }

    /**
     * Evaluate the whole token list.
     * Errors result in exceptions, most of which are unchecked.  May take a very long time;
     * avoid calling from the UI thread.
     */
    fun eval(): UnifiedReal {
        try {
            val res = evalExpr(0)
            if (res.pos != mPrefixLength) {
                throw SyntaxException("Failed to parse full expression")
            }
            return res.value
        } catch (e: IndexOutOfBoundsException) {
            throw SyntaxException("Unexpected expression end")
        }
    }

    companion object {
        private val ONE_HUNDREDTH: UnifiedReal = UnifiedReal(100).inverse()

        /**
         * Hida: results larger than this many bits are refused before they are computed
         * ("Value too large"), so that 2^100000000 or 9^9^9 fail at once instead of spending
         * many seconds in one uninterruptible BigInteger multiplication. It is 8 times the
         * largest result Evaluate will show, so nothing that could be shown is refused unless
         * an intermediate value is that large.
         */
        internal const val MAX_INTERMEDIATE_BITS = 2_000_000

        /**
         * Hida: 0^0 is "0⁰ is ambiguous" and 0 to a negative power is a division by zero, as in
         * Google Calculator (ExactCalculator returned 1 and 0). Huge exact powers are refused.
         */
        private fun checkPower(base: UnifiedReal, exp: UnifiedReal) {
            if (base.definitelyZero()) {
                if (exp.definitelyZero()) {
                    throw CalcError(Evaluate.ZERO_POWER_ZERO)
                }
                if (exp.signum(UnifiedReal.DEFAULT_COMPARE_TOLERANCE) < 0) {
                    throw UnifiedReal.ZeroDivisionException()
                }
                return
            }
            val rat = base.boundedRationalValue() ?: return
            val n = exp.bigIntegerValue() ?: return
            if (n.signum() == 0) return
            val r = if (n.signum() > 0) rat else BoundedRational.inverse(rat)!!
            val wholeBits = r.wholeNumberBits()
            val log2: Double = if (wholeBits in -1000..1000) {
                Math.log(Math.abs(r.doubleValue())) / Math.log(2.0)
            } else {
                (wholeBits - 1).toDouble()
            }
            if (log2 > 0 && log2 * n.abs().toDouble() > MAX_INTERMEDIATE_BITS) {
                throw CalcError(Evaluate.VALUE_TOO_LARGE)
            }
        }

        /** Hida: refuse factorials whose result would exceed [MAX_INTERMEDIATE_BITS]. */
        private fun checkFactorialSize(value: UnifiedReal) {
            val n = value.bigIntegerValue() ?: return
            if (n.signum() <= 0 || n.bitLength() > 20) return // fact() reports these
            val x = n.toDouble()
            // log2(n!) > n log2(n / e), Stirling's lower bound.
            if (x * (Math.log(x) - 1.0) / Math.log(2.0) > MAX_INTERMEDIATE_BITS) {
                throw CalcError(Evaluate.VALUE_TOO_LARGE)
            }
        }
    }
}

private fun isOperatorUnchecked(tokens: List<Token>, i: Int, op: CalcKey): Boolean {
    val t = tokens[i] as? Operator ?: return false
    return t.id == op
}

/** An evaluation error with the exact message the result line shows. */
internal class CalcError(message: String) : ArithmeticException(message)
