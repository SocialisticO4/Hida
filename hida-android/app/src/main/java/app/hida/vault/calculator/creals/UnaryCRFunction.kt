// Copyright (c) 1999, Silicon Graphics, Inc. -- ALL RIGHTS RESERVED
//
// Permission is granted free of charge to copy, modify, use and distribute
// this software  provided you include the entirety of this notice in all
// copies made.
//
// THIS SOFTWARE IS PROVIDED ON AN AS IS BASIS, WITHOUT WARRANTY OF ANY
// KIND, EITHER EXPRESSED OR IMPLIED, INCLUDING, WITHOUT LIMITATION,
// WARRANTIES THAT THE SUBJECT SOFTWARE IS FREE OF DEFECTS, MERCHANTABLE, FIT
// FOR A PARTICULAR PURPOSE OR NON-INFRINGING.   SGI ASSUMES NO RISK AS TO THE
// QUALITY AND PERFORMANCE OF THE SOFTWARE.   SHOULD THE SOFTWARE PROVE
// DEFECTIVE IN ANY RESPECT, SGI ASSUMES NO COST OR LIABILITY FOR ANY
// SERVICING, REPAIR OR CORRECTION.  THIS DISCLAIMER OF WARRANTY CONSTITUTES
// AN ESSENTIAL PART OF THIS LICENSE. NO USE OF ANY SUBJECT SOFTWARE IS
// AUTHORIZED HEREUNDER EXCEPT UNDER THIS DISCLAIMER.
//
// UNDER NO CIRCUMSTANCES AND UNDER NO LEGAL THEORY, WHETHER TORT (INCLUDING,
// WITHOUT LIMITATION, NEGLIGENCE OR STRICT LIABILITY), CONTRACT, OR
// OTHERWISE, SHALL SGI BE LIABLE FOR ANY DIRECT, INDIRECT, SPECIAL,
// INCIDENTAL, OR CONSEQUENTIAL DAMAGES OF ANY CHARACTER WITH RESPECT TO THE
// SOFTWARE INCLUDING, WITHOUT LIMITATION, DAMAGES FOR LOSS OF GOODWILL, WORK
// STOPPAGE, LOSS OF DATA, COMPUTER FAILURE OR MALFUNCTION, OR ANY AND ALL
// OTHER COMMERCIAL DAMAGES OR LOSSES, EVEN IF SGI SHALL HAVE BEEN INFORMED OF
// THE POSSIBILITY OF SUCH DAMAGES.  THIS LIMITATION OF LIABILITY SHALL NOT
// APPLY TO LIABILITY RESULTING FROM SGI's NEGLIGENCE TO THE EXTENT APPLICABLE
// LAW PROHIBITS SUCH LIMITATION.  SOME JURISDICTIONS DO NOT ALLOW THE
// EXCLUSION OR LIMITATION OF INCIDENTAL OR CONSEQUENTIAL DAMAGES, SO THAT
// EXCLUSION AND LIMITATION MAY NOT APPLY TO YOU.
//
// These license terms shall be governed by and construed in accordance with
// the laws of the United States and the State of California as applied to
// agreements entered into and to be performed entirely within California
// between California residents.  Any litigation relating to these license
// terms shall be subject to the exclusive jurisdiction of the Federal Courts
// of the Northern District of California (or, absent subject matter
// jurisdiction in such courts, the courts of the State of California), with
// venue lying exclusively in Santa Clara County, California.
//
// 5/2014 Added Strings to ArithmeticExceptions.
// 5/2015 Added support for direct asin() implementation in CR.

// Ported to Kotlin for Hida (2026). Changes: Kotlin syntax and camelCase names; one-element arrays became properties; trace messages are built lazily; interruption goes through CR.checkInterrupted().

package app.hida.vault.calculator.creals

import java.math.BigInteger

/**
 * Unary functions on constructive reals implemented as objects.
 * The [execute] member computes the function result.
 * Unary function objects on constructive reals inherit from
 * [UnaryCRFunction].
 */
// Naming vaguely follows ObjectSpace JGL convention.
abstract class UnaryCRFunction {
    abstract fun execute(x: CR): CR

    /**
     * Compose this function with `f2`.
     */
    fun compose(f2: UnaryCRFunction): UnaryCRFunction {
        return ComposeUnaryCRFunction(this, f2)
    }

    /**
     * Compute the inverse of this function, which must be defined
     * and strictly monotone on the interval [`low`, `high`].
     * The resulting function is defined only on the image of
     * [`low`, `high`].
     * The original function may be either increasing or decreasing.
     */
    fun inverseMonotone(low: CR, high: CR): UnaryCRFunction {
        return InverseMonotoneUnaryCRFunction(this, low, high)
    }

    /**
     * Compute the derivative of a function.
     * The function must be defined on the interval [`low`, `high`],
     * and the derivative must exist, and must be continuous and
     * monotone in the open interval [`low`, `high`].
     * The result is defined only in the open interval.
     */
    fun monotoneDerivative(low: CR, high: CR): UnaryCRFunction {
        return MonotoneDerivativeUnaryCRFunction(this, low, high)
    }

    companion object {
        /**
         * The function object corresponding to the identity function.
         */
        @JvmField
        val identityFunction: UnaryCRFunction = IdentityUnaryCRFunction()

        /**
         * The function object corresponding to the `negate` method of CR.
         */
        @JvmField
        val negateFunction: UnaryCRFunction = NegateUnaryCRFunction()

        /**
         * The function object corresponding to the `inverse` method of CR.
         */
        @JvmField
        val inverseFunction: UnaryCRFunction = InverseUnaryCRFunction()

        /**
         * The function object corresponding to the `abs` method of CR.
         */
        @JvmField
        val absFunction: UnaryCRFunction = AbsUnaryCRFunction()

        /**
         * The function object corresponding to the `exp` method of CR.
         */
        @JvmField
        val expFunction: UnaryCRFunction = ExpUnaryCRFunction()

        /**
         * The function object corresponding to the `cos` method of CR.
         */
        @JvmField
        val cosFunction: UnaryCRFunction = CosUnaryCRFunction()

        /**
         * The function object corresponding to the `sin` method of CR.
         */
        @JvmField
        val sinFunction: UnaryCRFunction = SinUnaryCRFunction()

        /**
         * The function object corresponding to the tangent function.
         */
        @JvmField
        val tanFunction: UnaryCRFunction = TanUnaryCRFunction()

        /**
         * The function object corresponding to the inverse sine (arcsine) function.
         * The argument must be between -1 and 1 inclusive.  The result is between
         * -PI/2 and PI/2.
         */
        @JvmField
        val asinFunction: UnaryCRFunction = AsinUnaryCRFunction()
        // The following also works, but is slower:
        // CR half_pi = CR.PI.divide(CR.valueOf(2));
        // UnaryCRFunction.sinFunction.inverseMonotone(half_pi.negate(),
        //                                             half_pi);

        /**
         * The function object corresponding to the inverse cosine (arccosine) function.
         * The argument must be between -1 and 1 inclusive.  The result is between
         * 0 and PI.
         */
        @JvmField
        val acosFunction: UnaryCRFunction = AcosUnaryCRFunction()

        /**
         * The function object corresponding to the inverse cosine (arctangent) function.
         * The result is between -PI/2 and PI/2.
         */
        @JvmField
        val atanFunction: UnaryCRFunction = AtanUnaryCRFunction()

        /**
         * The function object corresponding to the `ln` method of CR.
         */
        @JvmField
        val lnFunction: UnaryCRFunction = LnUnaryCRFunction()

        /**
         * The function object corresponding to the `sqrt` method of CR.
         */
        @JvmField
        val sqrtFunction: UnaryCRFunction = SqrtUnaryCRFunction()
    }
}

// Subclasses of UnaryCRFunction for various built-in functions.
internal class SinUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.sin()
    }
}

internal class CosUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.cos()
    }
}

internal class TanUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.sin().divide(x.cos())
    }
}

internal class AsinUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.asin()
    }
}

internal class AcosUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.acos()
    }
}

// This uses the identity (sin x)^2 = (tan x)^2/(1 + (tan x)^2)
// Since we know the tangent of the result, we can get its sine,
// and then use the asin function.  Note that we don't always
// want the positive square root when computing the sine.
internal class AtanUnaryCRFunction : UnaryCRFunction() {
    private val one: CR = CR.valueOf(1)
    override fun execute(x: CR): CR {
        val x2 = x.multiply(x)
        val absSinAtan = x2.divide(one.add(x2)).sqrt()
        val sinAtan = x.select(absSinAtan.negate(), absSinAtan)
        return sinAtan.asin()
    }
}

internal class ExpUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.exp()
    }
}

internal class LnUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.ln()
    }
}

internal class IdentityUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x
    }
}

internal class NegateUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.negate()
    }
}

internal class InverseUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.inverse()
    }
}

internal class AbsUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.abs()
    }
}

internal class SqrtUnaryCRFunction : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return x.sqrt()
    }
}

internal class ComposeUnaryCRFunction(
    private val f1: UnaryCRFunction,
    private val f2: UnaryCRFunction,
) : UnaryCRFunction() {
    override fun execute(x: CR): CR {
        return f1.execute(f2.execute(x))
    }
}

internal class InverseMonotoneUnaryCRFunction(func: UnaryCRFunction, l: CR, h: CR) :
    UnaryCRFunction() {
    // The Java original kept these in one-element arrays so that the inner class could
    // reference them; in Kotlin they are plain properties of the outer instance.
    private val f: UnaryCRFunction
    // Monotone increasing.
    // If it was monotone decreasing, we
    // negate it.
    private val fNegated: Boolean
    private val low: CR = l
    private val high: CR = h
    private val fLow: CR
    private val fHigh: CR
    private val maxMsd: Int
    // Bound on msd of both f(high) and f(low)
    private val maxArgPrec: Int
    // base**max_arg_prec is a small fraction
    // of low - high.
    private val derivMsd: Int
    // Rough approx. of msd of first
    // derivative.

    init {
        val tmpFLow = func.execute(l)
        val tmpFHigh = func.execute(h)
        // Since func is monotone and low < high, the following test
        // converges.
        if (tmpFLow.compareTo(tmpFHigh) > 0) {
            f = negateFunction.compose(func)
            fNegated = true
            fLow = tmpFLow.negate()
            fHigh = tmpFHigh.negate()
        } else {
            f = func
            fNegated = false
            fLow = tmpFLow
            fHigh = tmpFHigh
        }
        maxMsd = low.abs().max(high.abs()).msd()
        maxArgPrec = high.subtract(low).msd() - 4
        derivMsd = fHigh.subtract(fLow)
            .divide(high.subtract(low)).msd()
    }

    internal inner class InverseIncreasingCR(x: CR) : CR() {
        private val arg: CR = if (fNegated) x.negate() else x

        // Comparison with a difference of one treated as equality.
        private fun sloppyCompare(x: BigInteger, y: BigInteger): Int {
            val difference = x.subtract(y)
            if (difference > big1) {
                return 1
            }
            if (difference < bigm1) {
                return -1
            }
            return 0
        }

        override fun approximate(precision: Int): BigInteger {
            val p = precision
            val extraArgPrec = 4
            val fn = f
            var smallStepDeficit = 0 // Number of ineffective steps not
            // yet compensated for by a binary
            // search step.
            val digitsNeeded = maxMsd - p
            if (digitsNeeded < 0) return big0
            var workingArgPrec = p - extraArgPrec
            if (workingArgPrec > maxArgPrec) {
                workingArgPrec = maxArgPrec
            }
            var workingEvalPrec = workingArgPrec + derivMsd - 20
            // initial guess
            // We use a combination of binary search and something like
            // the secant method.  This always converges linearly,
            // and should converge quadratically under favorable assumptions.
            // F_l and f_h are always the approximate images of l and h.
            // At any point, arg is between f_l and f_h, or no more than
            // one outside [f_l, f_h].
            // L and h are implicitly scaled by working_arg_prec.
            // The scaled values of l and h are strictly between low and high.
            // If at_left is true, then l is logically at the left
            // end of the interval.  We approximate this by setting l to
            // a point slightly inside the interval, and letting f_l
            // approximate the function value at the endpoint.
            // If at_right is true, r and f_r are set correspondingly.
            // At the endpoints of the interval, f_l and f_h may correspond
            // to the endpoints, even if l and h are slightly inside.
            // F_l and f_u are scaled by working_eval_prec.
            // Working_eval_prec may need to be adjusted depending
            // on the derivative of f.
            var atLeft: Boolean
            var atRight: Boolean
            var l: BigInteger
            var fL: BigInteger
            var h: BigInteger
            var fH: BigInteger
            val lowAppr = low.getAppr(workingArgPrec).add(big1)
            val highAppr = high.getAppr(workingArgPrec).subtract(big1)
            var argAppr = arg.getAppr(workingEvalPrec)
            val haveGoodAppr = (apprValid && minPrec < maxMsd)
            if (digitsNeeded < 30 && !haveGoodAppr) {
                trace { "Setting interval to entire domain" }
                h = highAppr
                fH = fHigh.getAppr(workingEvalPrec)
                l = lowAppr
                fL = fLow.getAppr(workingEvalPrec)
                // Check for clear out-of-bounds case.
                // Close cases may fail in other ways.
                if (fH < argAppr.subtract(big1) || fL > argAppr.add(big1)) {
                    throw ArithmeticException("inverse(out-of-bounds)")
                }
                atLeft = true
                atRight = true
                smallStepDeficit = 2 // Start with bin search steps.
            } else {
                var roughPrec = p + digitsNeeded / 2

                if (haveGoodAppr &&
                    (digitsNeeded < 30 || minPrec < p + 3 * digitsNeeded / 4)
                ) {
                    roughPrec = minPrec
                }
                val roughAppr = getAppr(roughPrec)
                trace { "Setting interval based on prev. appr" }
                trace { "prev. prec = $roughPrec appr = $roughAppr" }
                h = roughAppr.add(big1).shiftLeft(roughPrec - workingArgPrec)
                l = roughAppr.subtract(big1).shiftLeft(roughPrec - workingArgPrec)
                if (h > highAppr) {
                    h = highAppr
                    fH = fHigh.getAppr(workingEvalPrec)
                    atRight = true
                } else {
                    val hCr = valueOf(h).shiftLeft(workingArgPrec)
                    fH = fn.execute(hCr).getAppr(workingEvalPrec)
                    atRight = false
                }
                if (l < lowAppr) {
                    l = lowAppr
                    fL = fLow.getAppr(workingEvalPrec)
                    atLeft = true
                } else {
                    val lCr = valueOf(l).shiftLeft(workingArgPrec)
                    fL = fn.execute(lCr).getAppr(workingEvalPrec)
                    atLeft = false
                }
            }
            var difference = h.subtract(l)
            var i = 0
            while (true) {
                checkInterrupted()
                trace { "***Iteration: $i" }
                trace {
                    "Arg prec = $workingArgPrec eval prec = $workingEvalPrec arg appr. = $argAppr"
                }
                trace { "l = $l" }
                trace { "h = $h" }
                trace { "f(l) = $fL" }
                trace { "f(h) = $fH" }
                if (difference < big6) {
                    // Answer is less than 1/2 ulp away from h.
                    return scale(h, -extraArgPrec)
                }
                val fDifference = fH.subtract(fL)
                // Narrow the interval by dividing at a cleverly
                // chosen point (guess) in the middle.
                run {
                    var guess: BigInteger
                    val binaryStep = (smallStepDeficit > 0 || fDifference.signum() == 0)
                    if (binaryStep) {
                        // Do a binary search step to guarantee linear
                        // convergence.
                        trace { "binary step" }
                        guess = l.add(h).shiftRight(1)
                        --smallStepDeficit
                    } else {
                        // interpolate.
                        // f_difference is nonzero here.
                        trace { "interpolating" }
                        val argDifference = argAppr.subtract(fL)
                        val t = argDifference.multiply(difference)
                        var adj = t.divide(fDifference)
                        // tentative adjustment to l to compute guess
                        // If we are within 1/1024 of either end, back off.
                        // This greatly improves the odds of bounding
                        // the answer within the smaller interval.
                        // Note that interpolation will often get us
                        // MUCH closer than this.
                        if (adj < difference.shiftRight(10)) {
                            adj = adj.shiftLeft(8)
                            trace { "adjusting left" }
                        } else if (adj > difference.multiply(BIG1023).shiftRight(10)) {
                            adj = difference.subtract(difference.subtract(adj).shiftLeft(8))
                            trace { "adjusting right" }
                        }
                        if (adj.signum() <= 0) {
                            adj = big2
                        }
                        if (adj >= difference) {
                            adj = difference.subtract(big2)
                        }
                        guess = if (adj.signum() <= 0) l.add(big2) else l.add(adj)
                    }
                    var outcome: Int
                    var tweak = big2
                    var fGuess: BigInteger
                    var adjPrec = false
                    while (true) {
                        val guessCr = valueOf(guess).shiftLeft(workingArgPrec)
                        trace { "Evaluating at $guessCr with precision $workingEvalPrec" }
                        val fGuessCr = fn.execute(guessCr)
                        trace { "fn value = $fGuessCr" }
                        fGuess = fGuessCr.getAppr(workingEvalPrec)
                        outcome = sloppyCompare(fGuess, argAppr)
                        if (outcome != 0) break
                        // Alternately increase evaluation precision
                        // and adjust guess slightly.
                        // This should be an unlikely case.
                        if (adjPrec) {
                            // adjust working_eval_prec to get enough
                            // resolution.
                            var adjustment = -fGuess.bitLength() / 4
                            if (adjustment > -20) adjustment = -20
                            val lCr = valueOf(l).shiftLeft(workingArgPrec)
                            val hCr = valueOf(h).shiftLeft(workingArgPrec)
                            workingEvalPrec += adjustment
                            trace {
                                "New eval prec = $workingEvalPrec" +
                                    (if (atLeft) "(at left)" else "") +
                                    (if (atRight) "(at right)" else "")
                            }
                            fL = if (atLeft) {
                                fLow.getAppr(workingEvalPrec)
                            } else {
                                fn.execute(lCr).getAppr(workingEvalPrec)
                            }
                            fH = if (atRight) {
                                fHigh.getAppr(workingEvalPrec)
                            } else {
                                fn.execute(hCr).getAppr(workingEvalPrec)
                            }
                            argAppr = arg.getAppr(workingEvalPrec)
                        } else {
                            // guess might be exactly right; tweak it
                            // slightly.
                            trace { "tweaking guess" }
                            val newGuess = guess.add(tweak)
                            if (newGuess >= h) {
                                guess = guess.subtract(tweak)
                            } else {
                                guess = newGuess
                            }
                            // If we keep hitting the right answer, it's
                            // important to alternate which side we move it
                            // to, so that the interval shrinks rapidly.
                            tweak = tweak.negate()
                        }
                        adjPrec = !adjPrec
                    }
                    if (outcome > 0) {
                        h = guess
                        fH = fGuess
                        atRight = false
                    } else {
                        l = guess
                        fL = fGuess
                        atLeft = false
                    }
                    val newDifference = h.subtract(l)
                    if (!binaryStep) {
                        if (newDifference >= difference.shiftRight(1)) {
                            ++smallStepDeficit
                        } else {
                            --smallStepDeficit
                        }
                    }
                    difference = newDifference
                }
                ++i
            }
        }
    }

    override fun execute(x: CR): CR {
        return InverseIncreasingCR(x)
    }

    companion object {
        private val BIG1023: BigInteger = BigInteger.valueOf(1023)
        private const val ENABLE_TRACE = false // Change to generate trace

        // Hida: the message is built lazily, so a disabled trace costs nothing (the Java
        // original concatenated, and thus evaluated CRs to 10 digits, even when disabled).
        private inline fun trace(s: () -> String) {
            if (ENABLE_TRACE) {
                println(s())
            }
        }
    }
}

internal class MonotoneDerivativeUnaryCRFunction(func: UnaryCRFunction, l: CR, h: CR) :
    UnaryCRFunction() {
    // The Java original kept these in one-element arrays so that the inner class could
    // reference them; in Kotlin they are plain properties of the outer instance.
    private val f: UnaryCRFunction = func
    // Monotone increasing.
    // If it was monotone decreasing, we
    // negate it.
    private val low: CR = l // endpoints and mispoint of interval
    private val mid: CR
    private val high: CR = h
    private val fLow: CR // Corresponding function values.
    private val fMid: CR
    private val fHigh: CR
    private val differenceMsd: Int // msd of interval len.
    private var deriv2Msd: Int
    // Rough approx. of msd of second
    // derivative.
    // This is increased to be an appr. bound
    // on the msd of |(f'(y)-f'(x))/(x-y)|
    // for any pair of points x and y
    // we have considered.
    // It may be better to keep a copy per
    // derivative value.

    init {
        mid = l.add(h).shiftRight(1)
        fLow = func.execute(l)
        fMid = func.execute(mid)
        fHigh = func.execute(h)
        val difference = h.subtract(l)
        // compute approximate msd of
        // ((f_high - f_mid) - (f_mid - f_low))/(high - low)
        // This should be a very rough appr to the second derivative.
        // We add a little slop to err on the high side, since
        // a low estimate will cause extra iterations.
        val apprDiff2 = fHigh.subtract(fMid.shiftLeft(1)).add(fLow)
        differenceMsd = difference.msd()
        deriv2Msd = apprDiff2.msd() - differenceMsd + 4
    }

    internal inner class MonotoneDerivativeCR(x: CR) : CR() {
        private val arg: CR = x
        private val fArg: CR = f.execute(x)
        private val maxDeltaMsd: Int

        init {
            // The following must converge, since arg must be in the
            // open interval.
            val leftDiff = arg.subtract(low)
            val maxDeltaLeftMsd = leftDiff.msd()
            val rightDiff = high.subtract(arg)
            val maxDeltaRightMsd = rightDiff.msd()
            if (leftDiff.signum() < 0 || rightDiff.signum() < 0) {
                throw ArithmeticException("fn not monotone")
            }
            maxDeltaMsd = if (maxDeltaLeftMsd < maxDeltaRightMsd) {
                maxDeltaLeftMsd
            } else {
                maxDeltaRightMsd
            }
        }

        override fun approximate(precision: Int): BigInteger {
            val p = precision
            val extraPrec = 4
            var logDelta = p - deriv2Msd
            // Ensure that we stay within the interval.
            if (logDelta > maxDeltaMsd) logDelta = maxDeltaMsd
            logDelta -= extraPrec
            val delta = ONE.shiftLeft(logDelta)

            val left = arg.subtract(delta)
            val right = arg.add(delta)
            val fLeft = f.execute(left)
            val fRight = f.execute(right)
            val leftDeriv = fArg.subtract(fLeft).shiftRight(logDelta)
            val rightDeriv = fRight.subtract(fArg).shiftRight(logDelta)
            val evalPrec = p - extraPrec
            val apprLeftDeriv = leftDeriv.getAppr(evalPrec)
            val apprRightDeriv = rightDeriv.getAppr(evalPrec)
            val derivDifference = apprRightDeriv.subtract(apprLeftDeriv).abs()
            if (derivDifference < big8) {
                return scale(apprLeftDeriv, -extraPrec)
            } else {
                checkInterrupted()
                deriv2Msd = evalPrec + derivDifference.bitLength() + 4 /*slop*/
                deriv2Msd -= logDelta
                return approximate(p)
            }
        }
    }

    override fun execute(x: CR): CR {
        return MonotoneDerivativeCR(x)
    }
}
