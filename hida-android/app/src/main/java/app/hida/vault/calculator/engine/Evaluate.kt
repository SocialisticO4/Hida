/*
 * Copyright (C) 2016 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Ported to Kotlin for Hida (2026). Changes: the initial evaluation and error mapping of Evaluator.AsyncEvaluator, run synchronously, with Google Calculator's error wording.

package app.hida.vault.calculator.engine

import app.hida.vault.calculator.creals.CR

/** The result of [Evaluate.evaluate]. */
sealed interface Outcome {
    data class Value(val value: UnifiedReal) : Outcome
    data class Error(val message: String) : Outcome
}

/**
 * Evaluation of a [Formula] (the initial evaluation of Evaluator.AsyncEvaluator, run
 * synchronously; the caller runs it off the main thread with a timeout).
 */
object Evaluate {
    // Error messages, worded as Google Calculator shows them.
    const val DIVIDE_BY_ZERO = "Can't divide by 0"
    const val NOT_REAL = "Keep it real"
    const val ZERO_POWER_ZERO = "0⁰ is ambiguous"
    const val DOMAIN_ERROR = "Domain error"
    const val VALUE_TOO_LARGE = "Value too large"
    const val FORMAT_ERROR = "Format error"
    const val CANT_CALCULATE = "Can't calculate"

    /**
     * The maximum number of bits in the whole part of a result we show
     * (Evaluator.getMaxResultBits for the normal timeout). Larger ones are "Value too large".
     */
    const val MAX_RESULT_BITS = 240000

    /**
     * Blocking. Ignores trailing binary operators and closes unmatched "(" first, as the live
     * preview needs. Honours thread interruption: an interrupted evaluation throws
     * [CR.AbortedException], which is a CancellationException.
     */
    fun evaluate(formula: Formula, degrees: Boolean): Outcome {
        val tokens = formula.tokensForEvaluation()
        return try {
            val res = FormulaEvaluator(tokens, degrees).eval()
            if (isTooBig(res)) {
                // Avoid starting a long uninterruptible decimal conversion.
                Outcome.Error(VALUE_TOO_LARGE)
            } else {
                // Compute the first digits now, as AsyncEvaluator did: errors that only show
                // when digits are computed (the square root of a negative irrational) surface here.
                ResultText.initialDigits(res)
                Outcome.Value(res)
            }
        } catch (e: SyntaxException) {
            Outcome.Error(FORMAT_ERROR)
        } catch (e: StackOverflowError) {
            // Absurdly large integer exponents can cause this. There might be other
            // examples as well. Treat it as a timeout.
            Outcome.Error(CANT_CALCULATE)
        } catch (e: ArithmeticException) {
            Outcome.Error(messageFor(e))
        } catch (e: CR.PrecisionOverflowException) {
            // Extremely unlikely unless we're actually dividing by zero or the like.
            Outcome.Error(VALUE_TOO_LARGE)
        }
    }

    /**
     * Is a computed result too big for decimal conversion?
     */
    private fun isTooBig(res: UnifiedReal): Boolean {
        return res.approxWholeNumberBitsGreaterThan(MAX_RESULT_BITS)
    }

    /**
     * Google Calculator's message for an arithmetic error (ExactCalculator showed "Not a number"
     * for all but division by zero).
     */
    internal fun messageFor(e: ArithmeticException): String = when {
        e is CalcError -> e.message ?: DOMAIN_ERROR
        e is UnifiedReal.ZeroDivisionException || e is BoundedRational.ZeroDivisionException ->
            DIVIDE_BY_ZERO
        e.message == "sqrt(negative)" ||
            e.message == "Negative base for pow() with non-integer exponent" -> NOT_REAL
        e.message == "Factorial argument too big" -> VALUE_TOO_LARGE
        else -> DOMAIN_ERROR
    }
}
