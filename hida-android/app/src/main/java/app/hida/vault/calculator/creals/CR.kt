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

/*
 * The above license covers additions and changes by AOSP authors.
 * The original code is licensed as follows:
 */

//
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

// Copyright (c) 2001-2004, Hewlett-Packard Development Company, L.P.
//
// Permission is granted free of charge to copy, modify, use and distribute
// this software  provided you include the entirety of this notice in all
// copies made.
//
// THIS SOFTWARE IS PROVIDED ON AN AS IS BASIS, WITHOUT WARRANTY OF ANY
// KIND, EITHER EXPRESSED OR IMPLIED, INCLUDING, WITHOUT LIMITATION,
// WARRANTIES THAT THE SUBJECT SOFTWARE IS FREE OF DEFECTS, MERCHANTABLE, FIT
// FOR A PARTICULAR PURPOSE OR NON-INFRINGING.   HEWLETT-PACKARD ASSUMES
// NO RISK AS TO THE QUALITY AND PERFORMANCE OF THE SOFTWARE.
// SHOULD THE SOFTWARE PROVE DEFECTIVE IN ANY RESPECT,
// HEWLETT-PACKARD ASSUMES NO COST OR LIABILITY FOR ANY
// SERVICING, REPAIR OR CORRECTION.  THIS DISCLAIMER OF WARRANTY CONSTITUTES
// AN ESSENTIAL PART OF THIS LICENSE. NO USE OF ANY SUBJECT SOFTWARE IS
// AUTHORIZED HEREUNDER EXCEPT UNDER THIS DISCLAIMER.
//
// UNDER NO CIRCUMSTANCES AND UNDER NO LEGAL THEORY, WHETHER TORT (INCLUDING,
// WITHOUT LIMITATION, NEGLIGENCE OR STRICT LIABILITY), CONTRACT, OR
// OTHERWISE, SHALL HEWLETT-PACKARD BE LIABLE FOR ANY DIRECT, INDIRECT, SPECIAL,
// INCIDENTAL, OR CONSEQUENTIAL DAMAGES OF ANY CHARACTER WITH RESPECT TO THE
// SOFTWARE INCLUDING, WITHOUT LIMITATION, DAMAGES FOR LOSS OF GOODWILL, WORK
// STOPPAGE, LOSS OF DATA, COMPUTER FAILURE OR MALFUNCTION, OR ANY AND ALL
// OTHER COMMERCIAL DAMAGES OR LOSSES, EVEN IF HEWLETT-PACKARD SHALL
// HAVE BEEN INFORMED OF THE POSSIBILITY OF SUCH DAMAGES.
// THIS LIMITATION OF LIABILITY SHALL NOT APPLY TO LIABILITY RESULTING
// FROM HEWLETT-PACKARD's NEGLIGENCE TO THE EXTENT APPLICABLE
// LAW PROHIBITS SUCH LIMITATION.  SOME JURISDICTIONS DO NOT ALLOW THE
// EXCLUSION OR LIMITATION OF INCIDENTAL OR CONSEQUENTIAL DAMAGES, SO THAT
// EXCLUSION AND LIMITATION MAY NOT APPLY TO YOU.
//

// Added valueOf(string, radix), fixed some documentation comments.
//              Hans_Boehm@hp.com 1/12/2001
// Fixed a serious typo in inv_CR():  For negative arguments it produced
//              the wrong sign.  This affected the sign of divisions.
// Added byteValue and fixed some comments.  Hans.Boehm@hp.com 12/17/2002
// Added toStringFloatRep.      Hans.Boehm@hp.com 4/1/2004
// Added get_appr() synchronization to allow access from multiple threads
// hboehm@google.com 4/25/2014
// Changed cos() prescaling to avoid logarithmic depth tree.
// hboehm@google.com 6/30/2014
// Added explicit asin() implementation.  Remove one.  Add ZERO and ONE and
// make them public.  hboehm@google.com 5/21/2015
// Added Gauss-Legendre PI implementation.  Removed two.
// hboehm@google.com 4/12/2016
// Fix shift operation in doubleValue. That produced incorrect values for
// large negative exponents.
// Don't negate argument and compute inverse for exp(). That causes severe
// performance problems for (-huge).exp()
// hboehm@google.com 8/21/2017
// Have comparison check for interruption. hboehm@google.com 10/31/2017

// Ported to Kotlin for Hida (2026). Changes: Kotlin syntax and camelCase names; AbortedException is a CancellationException; all interruption checks go through checkInterrupted() (Thread.isInterrupted or please_stop); an interrupted GlPiCR stays usable.

package app.hida.vault.calculator.creals

import java.math.BigInteger
import java.util.concurrent.CancellationException

/**
 * Constructive real numbers, also known as recursive, or computable reals.
 * Each recursive real number is represented as an object that provides an
 * approximation function for the real number.
 * The approximation function guarantees that the generated approximation
 * is accurate to the specified precision.
 * Arithmetic operations on constructive reals produce new such objects;
 * they typically do not perform any real computation.
 * In this sense, arithmetic computations are exact: They produce
 * a description which describes the exact answer, and can be used to
 * later approximate it to arbitrary precision.
 *
 * When approximations are generated, e.g. for output, they are
 * accurate to the requested precision; no cumulative rounding errors
 * are visible.
 * In order to achieve this precision, the approximation function will often
 * need to approximate subexpressions to greater precision than was originally
 * demanded.  Thus the approximation of a constructive real number
 * generated through a complex sequence of operations may eventually require
 * evaluation to very high precision.  This usually makes such computations
 * prohibitively expensive for large numerical problems.
 * But it is perfectly appropriate for use in a desk calculator,
 * for small numerical problems, for the evaluation of expressions
 * computated by a symbolic algebra system, for testing of accuracy claims
 * for floating point code on small inputs, or the like.
 *
 * We expect that the vast majority of uses will ignore the particular
 * implementation, and the member functons [approximate] and [getAppr].
 * Such applications will treat [CR] as a conventional numerical type, with an
 * interface modelled on [java.math.BigInteger].  No subclasses of [CR]
 * will be explicitly mentioned by such a program.
 *
 * All standard arithmetic operations, as well as a few algebraic
 * and transcendal functions are provided.  Constructive reals are
 * immutable; thus all of these operations return a new constructive real.
 *
 * A few uses will require explicit construction of approximation functions.
 * The requires the construction of a subclass of [CR] with
 * an overridden [approximate] function.  Note that [approximate]
 * should only be defined, but never called.  [getAppr]
 * provides the same functionality, but adds the caching necessary to obtain
 * reasonable performance.
 *
 * Any operation may throw [AbortedException] if the thread in which it is executing is
 * interrupted, or [pleaseStop] is set. (Hida: [AbortedException] is a
 * [CancellationException], so a coroutine that runs this code under `runInterruptible`
 * sees an interrupted computation as a cancellation.)
 *
 * Any operation may also throw [PrecisionOverflowException]
 * If the precision request generated during any subcalculation overflows
 * a 28-bit integer.  (This should be extremely unlikely, except as an
 * outcome of a division by zero, or other erroneous computation.)
 */
abstract class CR : Number() {
    // CR is the basic representation of a number.
    // Abstractly this is a function for computing an approximation
    // plus the current best approximation.
    // We could do without the latter, but that would
    // be atrociously slow.

    /**
     * Indicates a constructive real operation was interrupted.
     * Most constructive real operations may throw such an exception.
     * This is unchecked, since Number methods may not raise checked
     * exceptions.
     */
    class AbortedException : CancellationException {
        constructor() : super()
        constructor(s: String) : super(s)
    }

    /**
     * Indicates that the number of bits of precision requested by
     * a computation on constructive reals required more than 28 bits,
     * and was thus in danger of overflowing an int.
     * This is likely to be a symptom of a diverging computation,
     * e.g. division by zero.
     */
    class PrecisionOverflowException : RuntimeException {
        constructor() : super()
        constructor(s: String) : super(s)
    }

    /**
     * Must be defined in subclasses of [CR].
     * Most users can ignore the existence of this method, and will
     * not ever need to define a [CR] subclass.
     * Returns value / 2 ** precision rounded to an integer.
     * The error in the result is strictly < 1.
     * Informally, approximate(n) gives a scaled approximation
     * accurate to 2**n.
     * Implementations may safely assume that precision is
     * at least a factor of 8 away from overflow.
     * Called only with the lock on the [CR] object
     * already held.
     */
    protected abstract fun approximate(precision: Int): BigInteger

    @JvmField
    internal var minPrec: Int = 0
    // The smallest precision value with which the above
    // has been called.
    internal lateinit var maxAppr: BigInteger
    // The scaled approximation corresponding to min_prec.
    @JvmField
    internal var apprValid: Boolean = false
    // min_prec and max_val are valid.

    // Identical to approximate(), but maintain and update cache.
    /**
     * Returns value / 2 ** prec rounded to an integer.
     * The error in the result is strictly < 1.
     * Produces the same answer as [approximate], but uses and
     * maintains a cached approximation.
     * Normally not overridden, and called only from [approximate]
     * methods in subclasses.  Not needed if the provided operations
     * on constructive reals suffice.
     */
    @Synchronized
    open fun getAppr(precision: Int): BigInteger {
        checkPrec(precision)
        if (apprValid && precision >= minPrec) {
            return scale(maxAppr, minPrec - precision)
        } else {
            val result = approximate(precision)
            minPrec = precision
            maxAppr = result
            apprValid = true
            return result
        }
    }

    // Return the position of the msd.
    // If x.msd() == n then
    // 2**(n-1) < abs(x) < 2**(n+1)
    // This initial version assumes that max_appr is valid
    // and sufficiently removed from zero
    // that the msd is determined.
    internal fun knownMsd(): Int {
        val length: Int = if (maxAppr.signum() >= 0) {
            maxAppr.bitLength()
        } else {
            maxAppr.negate().bitLength()
        }
        return minPrec + length - 1
    }

    // This version may return Integer.MIN_VALUE if the correct
    // answer is < n.
    internal fun msd(n: Int): Int {
        if (!apprValid ||
            maxAppr <= big1 && maxAppr >= bigm1
        ) {
            getAppr(n - 1)
            if (maxAppr.abs() <= big1) {
                // msd could still be arbitrarily far to the right.
                return Int.MIN_VALUE
            }
        }
        return knownMsd()
    }

    // Functionally equivalent, but iteratively evaluates to higher
    // precision.
    internal fun iterMsd(n: Int): Int {
        var prec = 0
        while (prec > n + 30) {
            val msd = msd(prec)
            if (msd != Int.MIN_VALUE) return msd
            checkPrec(prec)
            checkInterrupted()
            prec = (prec * 3) / 2 - 16
        }
        return msd(n)
    }

    // This version returns a correct answer eventually, except
    // that it loops forever (or throws an exception when the
    // requested precision overflows) if this constructive real is zero.
    internal fun msd(): Int {
        return iterMsd(Int.MIN_VALUE)
    }

    // Natural log of 2.  Needed for some prescaling below.
    // ln(2) = 7ln(10/9) - 2ln(25/24) + 3ln(81/80)
    internal fun simpleLn(): CR {
        return PrescaledLnCR(this.subtract(ONE))
    }

    // Public operations.
    /**
     * Return 0 if x = y to within the indicated tolerance,
     * -1 if x < y, and +1 if x > y.  If x and y are indeed
     * equal, it is guaranteed that 0 will be returned.  If
     * they differ by less than the tolerance, anything
     * may happen.  The tolerance allowed is
     * the maximum of (abs(this)+abs(x))*(2**r) and 2**a
     * @param x The other constructive real
     * @param r Relative tolerance in bits
     * @param a Absolute tolerance in bits
     */
    fun compareTo(x: CR, r: Int, a: Int): Int {
        val thisMsd = iterMsd(a)
        val xMsd = x.iterMsd(if (thisMsd > a) thisMsd else a)
        val maxMsd = if (xMsd > thisMsd) xMsd else thisMsd
        val rel = maxMsd + r
        // This can't approach overflow, since r and a are
        // effectively divided by 2, and msds are checked.
        val absPrec = if (rel > a) rel else a
        return compareTo(x, absPrec)
    }

    /**
     * Approximate comparison with only an absolute tolerance.
     * Identical to the three argument version, but without a relative
     * tolerance.
     * Result is 0 if both constructive reals are equal, indeterminate
     * if they differ by less than 2**a.
     *
     * @param x The other constructive real
     * @param a Absolute tolerance in bits
     */
    fun compareTo(x: CR, a: Int): Int {
        val neededPrec = a - 1
        val thisAppr = getAppr(neededPrec)
        val xAppr = x.getAppr(neededPrec)
        val comp1 = thisAppr.compareTo(xAppr.add(big1))
        if (comp1 > 0) return 1
        val comp2 = thisAppr.compareTo(xAppr.subtract(big1))
        if (comp2 < 0) return -1
        return 0
    }

    /**
     * Return -1 if `this < x`, or +1 if `this > x`.
     * Should be called only if `this != x`.
     * If `this == x`, this will not terminate correctly; typically it
     * will run until it exhausts memory.
     * If the two constructive reals may be equal, the two or 3 argument
     * version of compareTo should be used.
     */
    fun compareTo(x: CR): Int {
        var a = -20
        while (true) {
            checkPrec(a)
            val result = compareTo(x, a)
            if (0 != result) return result
            checkInterrupted()
            a *= 2
        }
    }

    /**
     * Equivalent to `compareTo(CR.valueOf(0), a)`
     */
    fun signum(a: Int): Int {
        if (apprValid) {
            val quickTry = maxAppr.signum()
            if (0 != quickTry) return quickTry
        }
        val neededPrec = a - 1
        val thisAppr = getAppr(neededPrec)
        return thisAppr.signum()
    }

    /**
     * Return -1 if negative, +1 if positive.
     * Should be called only if `this != 0`.
     * In the 0 case, this will not terminate correctly; typically it
     * will run until it exhausts memory.
     * If the two constructive reals may be equal, the one or two argument
     * version of signum should be used.
     */
    fun signum(): Int {
        var a = -20
        while (true) {
            checkPrec(a)
            val result = signum(a)
            if (0 != result) return result
            checkInterrupted()
            a *= 2
        }
    }

    /**
     * Return a textual representation accurate to `n` places
     * to the right of the decimal point.  `n` must be nonnegative.
     *
     * @param n Number of digits (>= 0) included to the right of decimal point
     * @param radix Base ( >= 2, <= 16) for the resulting representation.
     */
    fun toString(n: Int, radix: Int): String {
        val scaledCR: CR = if (16 == radix) {
            shiftLeft(4 * n)
        } else {
            val scaleFactor = BigInteger.valueOf(radix.toLong()).pow(n)
            multiply(IntCR(scaleFactor))
        }
        val scaledInt = scaledCR.getAppr(0)
        var scaledString = scaledInt.abs().toString(radix)
        var result: String
        if (0 == n) {
            result = scaledString
        } else {
            var len = scaledString.length
            if (len <= n) {
                // Add sufficient leading zeroes
                val z = zeroes(n + 1 - len)
                scaledString = z + scaledString
                len = n + 1
            }
            val whole = scaledString.substring(0, len - n)
            val fraction = scaledString.substring(len - n)
            result = "$whole.$fraction"
        }
        if (scaledInt.signum() < 0) {
            result = "-$result"
        }
        return result
    }

    /**
     * Equivalent to `toString(n,10)`
     *
     * @param n Number of digits included to the right of decimal point
     */
    fun toString(n: Int): String {
        return toString(n, 10)
    }

    /**
     * Equivalent to `toString(10, 10)`
     */
    override fun toString(): String {
        return toString(10)
    }

    /**
     * Return a textual scientific notation representation accurate
     * to `n` places to the right of the decimal point.
     * `n` must be nonnegative.  A value smaller than
     * `radix`**-`m` may be displayed as 0.
     * The `mantissa` component of the result is either "0"
     * or exactly `n` digits long.  The `sign`
     * component is zero exactly when the mantissa is "0".
     *
     * @param n Number of digits (> 0) included to the right of decimal point.
     * @param radix Base ( >= 2, <= 16) for the resulting representation.
     * @param m Precision used to distinguish number from zero.
     *          Expressed as a power of m.
     */
    fun toStringFloatRep(n: Int, radix: Int, m: Int): StringFloatRep {
        if (n <= 0) throw ArithmeticException("Bad precision argument")
        val log2Radix = Math.log(radix.toDouble()) / doubleLog2
        val bigRadix = BigInteger.valueOf(radix.toLong())
        val longMsdPrec = (log2Radix * m.toDouble()).toLong()
        if (longMsdPrec > Int.MAX_VALUE.toLong() || longMsdPrec < Int.MIN_VALUE.toLong()) {
            throw PrecisionOverflowException()
        }
        val msdPrec = longMsdPrec.toInt()
        checkPrec(msdPrec)
        val msd = iterMsd(msdPrec - 2)
        if (msd == Int.MIN_VALUE) return StringFloatRep(0, "0", radix, 0)
        var exponent = Math.ceil(msd.toDouble() / log2Radix).toInt()
        // Guess for the exponent.  Try to get it usually right.
        val scaleExp = exponent - n
        val scale: CR = if (scaleExp > 0) {
            valueOf(bigRadix.pow(scaleExp)).inverse()
        } else {
            valueOf(bigRadix.pow(-scaleExp))
        }
        var scaledRes = multiply(scale)
        var scaledInt = scaledRes.getAppr(0)
        var sign = scaledInt.signum()
        var scaledString = scaledInt.abs().toString(radix)
        while (scaledString.length < n) {
            // exponent was too large.  Adjust.
            scaledRes = scaledRes.multiply(valueOf(bigRadix))
            exponent -= 1
            scaledInt = scaledRes.getAppr(0)
            sign = scaledInt.signum()
            scaledString = scaledInt.abs().toString(radix)
        }
        if (scaledString.length > n) {
            // exponent was too small.  Adjust by truncating.
            exponent += (scaledString.length - n)
            scaledString = scaledString.substring(0, n)
        }
        return StringFloatRep(sign, scaledString, radix, exponent)
    }

    /**
     * Return a BigInteger which differs by less than one from the
     * constructive real.
     */
    fun bigIntegerValue(): BigInteger {
        return getAppr(0)
    }

    /**
     * Return an int which differs by less than one from the
     * constructive real.  Behavior on overflow is undefined.
     */
    override fun toInt(): Int {
        return bigIntegerValue().toInt()
    }

    /**
     * Return a byte which differs by less than one from the
     * constructive real.  Behavior on overflow is undefined.
     */
    override fun toByte(): Byte {
        return bigIntegerValue().toByte()
    }

    /** As java.lang.Number.shortValue(): the int value narrowed. */
    override fun toShort(): Short {
        return toInt().toShort()
    }

    /**
     * Return a long which differs by less than one from the
     * constructive real.  Behavior on overflow is undefined.
     */
    override fun toLong(): Long {
        return bigIntegerValue().toLong()
    }

    /**
     * Return a double which differs by less than one in the least
     * represented bit from the constructive real.
     * (We're in fact closer to round-to-nearest than that, but we can't and
     * don't promise correct rounding.)
     */
    override fun toDouble(): Double {
        val myMsd = iterMsd(-1080 /* slightly > exp. range */)
        if (Int.MIN_VALUE == myMsd) return 0.0
        val neededPrec = myMsd - 60
        val scaledInt = getAppr(neededPrec).toDouble()
        val mayUnderflow = neededPrec < -1000
        var scaledIntRep = java.lang.Double.doubleToLongBits(scaledInt)
        val expAdj: Long = if (mayUnderflow) (neededPrec + 96).toLong() else neededPrec.toLong()
        val origExp = (scaledIntRep shr 52) and 0x7ffL
        if (((origExp + expAdj) and 0x7ffL.inv()) != 0L) {
            // Original unbiased exponent is > 50. Exp_adj > -1050.
            // Thus this can overflow the 11 bit exponent only if the result
            // itself overflows.
            return if (scaledInt < 0.0) {
                Double.NEGATIVE_INFINITY
            } else {
                Double.POSITIVE_INFINITY
            }
        }
        scaledIntRep += expAdj shl 52
        val result = java.lang.Double.longBitsToDouble(scaledIntRep)
        return if (mayUnderflow) {
            val two48 = (1L shl 48).toDouble()
            result / two48 / two48
        } else {
            result
        }
    }

    /**
     * Return a float which differs by less than one in the least
     * represented bit from the constructive real.
     */
    override fun toFloat(): Float {
        return toDouble().toFloat()
        // Note that double-rounding is not a problem here, since we
        // cannot, and do not, guarantee correct rounding.
    }

    /**
     * Add two constructive reals.
     */
    fun add(x: CR): CR {
        return AddCR(this, x)
    }

    /**
     * Multiply a constructive real by 2**n.
     * @param n shift count, may be negative
     */
    fun shiftLeft(n: Int): CR {
        checkPrec(n)
        return ShiftedCR(this, n)
    }

    /**
     * Multiply a constructive real by 2**(-n).
     * @param n shift count, may be negative
     */
    fun shiftRight(n: Int): CR {
        checkPrec(n)
        return ShiftedCR(this, -n)
    }

    /**
     * Produce a constructive real equivalent to the original, assuming
     * the original was an integer.  Undefined results if the original
     * was not an integer.  Prevents evaluation of digits to the right
     * of the decimal point, and may thus improve performance.
     */
    fun assumeInt(): CR {
        return AssumedIntCR(this)
    }

    /**
     * The additive inverse of a constructive real
     */
    fun negate(): CR {
        return NegCR(this)
    }

    /**
     * The difference between two constructive reals
     */
    fun subtract(x: CR): CR {
        return AddCR(this, x.negate())
    }

    /**
     * The product of two constructive reals
     */
    fun multiply(x: CR): CR {
        return MultCR(this, x)
    }

    /**
     * The multiplicative inverse of a constructive real.
     * `x.inverse()` is equivalent to `CR.valueOf(1).divide(x)`.
     */
    fun inverse(): CR {
        return InvCR(this)
    }

    /**
     * The quotient of two constructive reals.
     */
    fun divide(x: CR): CR {
        return MultCR(this, x.inverse())
    }

    /**
     * The real number `x` if `this` < 0, or `y` otherwise.
     * Requires `x` = `y` if `this` = 0.
     * Since comparisons may diverge, this is often
     * a useful alternative to conditionals.
     */
    fun select(x: CR, y: CR): CR {
        return SelectCR(this, x, y)
    }

    /**
     * The maximum of two constructive reals.
     */
    fun max(x: CR): CR {
        return subtract(x).select(x, this)
    }

    /**
     * The minimum of two constructive reals.
     */
    fun min(x: CR): CR {
        return subtract(x).select(this, x)
    }

    /**
     * The absolute value of a constructive reals.
     * Note that this cannot be written as a conditional.
     */
    fun abs(): CR {
        return select(negate(), this)
    }

    /**
     * The exponential function, that is e**`this`.
     */
    fun exp(): CR {
        val lowPrec = -10
        val roughAppr = getAppr(lowPrec)
        // Handle negative arguments directly; negating and computing inverse
        // can be very expensive.
        if (roughAppr > big2 || roughAppr < bigm2) {
            val squareRoot = shiftRight(1).exp()
            return squareRoot.multiply(squareRoot)
        } else {
            return PrescaledExpCR(this)
        }
    }

    /**
     * The trigonometric cosine function.
     */
    fun cos(): CR {
        val halfpiMultiples = divide(PI).getAppr(-1)
        val absHalfpiMultiples = halfpiMultiples.abs()
        if (absHalfpiMultiples >= big2) {
            // Subtract multiples of PI
            val piMultiples = scale(halfpiMultiples, -1)
            val adjustment = PI.multiply(valueOf(piMultiples))
            return if (piMultiples.and(big1).signum() != 0) {
                subtract(adjustment).cos().negate()
            } else {
                subtract(adjustment).cos()
            }
        } else if (getAppr(-1).abs() >= big2) {
            // Scale further with double angle formula
            val cosHalf = shiftRight(1).cos()
            return cosHalf.multiply(cosHalf).shiftLeft(1).subtract(ONE)
        } else {
            return PrescaledCosCR(this)
        }
    }

    /**
     * The trigonometric sine function.
     */
    fun sin(): CR {
        return halfPi.subtract(this).cos()
    }

    /**
     * The trignonometric arc (inverse) sine function.
     */
    fun asin(): CR {
        val roughAppr = getAppr(-10)
        if (roughAppr > big750 /* 1/sqrt(2) + a bit */) {
            val newArg = ONE.subtract(multiply(this)).sqrt()
            return newArg.acos()
        } else if (roughAppr < bigm750) {
            return negate().asin().negate()
        } else {
            return PrescaledAsinCR(this)
        }
    }

    /**
     * The trignonometric arc (inverse) cosine function.
     */
    fun acos(): CR {
        return halfPi.subtract(asin())
    }

    /**
     * The natural (base e) logarithm.
     */
    fun ln(): CR {
        val lowPrec = -4
        val roughAppr = getAppr(lowPrec) /* In sixteenths */
        if (roughAppr < big0) {
            throw ArithmeticException("ln(negative)")
        }
        if (roughAppr <= lowLnLimit) {
            return inverse().ln().negate()
        }
        if (roughAppr >= highLnLimit) {
            if (roughAppr <= scaled4) {
                val quarter = sqrt().sqrt().ln()
                return quarter.shiftLeft(2)
            } else {
                val extraBits = roughAppr.bitLength() - 3
                val scaledResult = shiftRight(extraBits).ln()
                return scaledResult.add(valueOf(extraBits).multiply(ln2))
            }
        }
        return simpleLn()
    }

    /**
     * The square root of a constructive real.
     */
    fun sqrt(): CR {
        return SqrtCR(this)
    }

    companion object {
        // First some frequently used constants, so we don't have to
        // recompute these all over the place.
        @JvmField internal val big0: BigInteger = BigInteger.ZERO
        @JvmField internal val big1: BigInteger = BigInteger.ONE
        @JvmField internal val bigm1: BigInteger = BigInteger.valueOf(-1)
        @JvmField internal val big2: BigInteger = BigInteger.valueOf(2)
        @JvmField internal val bigm2: BigInteger = BigInteger.valueOf(-2)
        @JvmField internal val big3: BigInteger = BigInteger.valueOf(3)
        @JvmField internal val big6: BigInteger = BigInteger.valueOf(6)
        @JvmField internal val big8: BigInteger = BigInteger.valueOf(8)
        @JvmField internal val big10: BigInteger = BigInteger.TEN
        @JvmField internal val big750: BigInteger = BigInteger.valueOf(750)
        @JvmField internal val bigm750: BigInteger = BigInteger.valueOf(-750)

        /**
         * Setting this to true requests that  all computations be aborted by
         * throwing AbortedException.  Must be rest to false before any further
         * computation.  Ideally Thread.interrupt() should be used instead, but
         * that doesn't appear to be consistently supported by browser VMs.
         */
        @Volatile
        @JvmField
        var pleaseStop: Boolean = false

        /**
         * Hida: the single interruption check used by every loop in this package (and by
         * BoundedRational / UnifiedReal). Throws [AbortedException] if the current thread has
         * been interrupted or [pleaseStop] is set. The interrupt flag is left set.
         */
        @JvmStatic
        fun checkInterrupted() {
            if (Thread.currentThread().isInterrupted || pleaseStop) {
                throw AbortedException()
            }
        }

        // Helper functions
        @JvmStatic
        internal fun boundLog2(n: Int): Int {
            val absN = Math.abs(n)
            return Math.ceil(Math.log((absN + 1).toDouble()) / Math.log(2.0)).toInt()
        }

        // Check that a precision is at least a factor of 8 away from
        // overflowng the integer used to hold a precision spec.
        // We generally perform this check early on, and then convince
        // ourselves that none of the operations performed on precisions
        // inside a function can generate an overflow.
        @JvmStatic
        internal fun checkPrec(n: Int) {
            val high = n shr 28
            // if n is not in danger of overflowing, then the 4 high order
            // bits should be identical.  Thus high is either 0 or -1.
            // The rest of this is to test for either of those in a way
            // that should be as cheap as possible.
            val highShifted = n shr 29
            if (0 != (high xor highShifted)) {
                throw PrecisionOverflowException()
            }
        }

        /**
         * The constructive real number corresponding to a
         * `BigInteger`.
         */
        @JvmStatic
        fun valueOf(n: BigInteger): CR {
            return IntCR(n)
        }

        /**
         * The constructive real number corresponding to a
         * Java `int`.
         */
        @JvmStatic
        fun valueOf(n: Int): CR {
            return valueOf(BigInteger.valueOf(n.toLong()))
        }

        /**
         * The constructive real number corresponding to a
         * Java `long`.
         */
        @JvmStatic
        fun valueOf(n: Long): CR {
            return valueOf(BigInteger.valueOf(n))
        }

        /**
         * The constructive real number corresponding to a
         * Java `double`.
         * The result is undefined if argument is infinite or NaN.
         */
        @JvmStatic
        fun valueOf(n: Double): CR {
            if (n.isNaN()) throw ArithmeticException("Nan argument")
            if (n.isInfinite()) {
                throw ArithmeticException("Infinite argument")
            }
            val negative = (n < 0.0)
            val bits = java.lang.Double.doubleToLongBits(Math.abs(n))
            var mantissa = (bits and 0xfffffffffffffL)
            val biasedExp = (bits shr 52).toInt()
            val exp = biasedExp - 1075
            if (biasedExp != 0) {
                mantissa += (1L shl 52)
            } else {
                mantissa = mantissa shl 1
            }
            var result = valueOf(mantissa).shiftLeft(exp)
            if (negative) result = result.negate()
            return result
        }

        /**
         * The constructive real number corresponding to a
         * Java `float`.
         * The result is undefined if argument is infinite or NaN.
         */
        @JvmStatic
        fun valueOf(n: Float): CR {
            return valueOf(n.toDouble())
        }

        @JvmField
        val ZERO: CR = valueOf(0)

        @JvmField
        val ONE: CR = valueOf(1)

        // Multiply k by 2**n.
        @JvmStatic
        internal fun shift(k: BigInteger, n: Int): BigInteger {
            if (n == 0) return k
            if (n < 0) return k.shiftRight(-n)
            return k.shiftLeft(n)
        }

        // Multiply by 2**n, rounding result
        @JvmStatic
        internal fun scale(k: BigInteger, n: Int): BigInteger {
            if (n >= 0) {
                return k.shiftLeft(n)
            } else {
                val adjK = shift(k, n + 1).add(big1)
                return adjK.shiftRight(1)
            }
        }

        // A helper function for toString.
        // Generate a String containing n zeroes.
        private fun zeroes(n: Int): String {
            val a = CharArray(n)
            for (i in 0 until n) {
                a[i] = '0'
            }
            return String(a)
        }

        internal val tenNinths: CR = valueOf(10).divide(valueOf(9))
        internal val twentyfiveTwentyfourths: CR = valueOf(25).divide(valueOf(24))
        internal val eightyoneEightyeths: CR = valueOf(81).divide(valueOf(80))
        internal val ln2_1: CR = valueOf(7).multiply(tenNinths.simpleLn())
        internal val ln2_2: CR = valueOf(2).multiply(twentyfiveTwentyfourths.simpleLn())
        internal val ln2_3: CR = valueOf(3).multiply(eightyoneEightyeths.simpleLn())
        internal val ln2: CR = ln2_1.subtract(ln2_2).add(ln2_3)

        // Atan of integer reciprocal.  Used for atan_PI.  Could perhaps be made
        // public.
        internal fun atanReciprocal(n: Int): CR {
            return IntegralAtanCR(n)
        }

        // Other constants used for PI computation.
        internal val four: CR = valueOf(4)

        /**
         * Return the constructive real number corresponding to the given
         * textual representation and radix.
         *
         * @param s [-] digit* [. digit*]
         * @param radix
         */
        @JvmStatic
        fun valueOf(s: String, radix: Int): CR {
            var len = s.length
            var startPos = 0
            var pointPos: Int
            val fraction: String
            while (s[startPos] == ' ') ++startPos
            while (s[len - 1] == ' ') --len
            pointPos = s.indexOf('.', startPos)
            if (pointPos == -1) {
                pointPos = len
                fraction = "0"
            } else {
                fraction = s.substring(pointPos + 1, len)
            }
            val whole = s.substring(startPos, pointPos)
            val scaledResult = BigInteger(whole + fraction, radix)
            val divisor = BigInteger.valueOf(radix.toLong()).pow(fraction.length)
            return valueOf(scaledResult).divide(valueOf(divisor))
        }

        @JvmField
        internal val doubleLog2: Double = Math.log(2.0)

        /**
         * The ratio of a circle's circumference to its diameter.
         */
        @JvmField
        val PI: CR = GlPiCR()

        // Our old PI implementation. Keep this around for now to allow checking.
        // This implementation may also be faster for BigInteger implementations
        // that support only quadratic multiplication, but exhibit high performance
        // for small computations.  (The standard Android 6 implementation supports
        // subquadratic multiplication, but has high constant overhead.) Many other
        // atan-based formulas are possible, but based on superficial
        // experimentation, this is roughly as good as the more complex formulas.
        @JvmField
        val atanPI: CR = four.multiply(
            four.multiply(atanReciprocal(5))
                .subtract(atanReciprocal(239))
        )
        // pi/4 = 4*atan(1/5) - atan(1/239)

        internal val halfPi: CR = PI.shiftRight(1)

        internal val lowLnLimit: BigInteger = big8 /* sixteenths, i.e. 1/2 */
        internal val highLnLimit: BigInteger = BigInteger.valueOf((16 + 8 /* 1.5 */).toLong())
        internal val scaled4: BigInteger = BigInteger.valueOf((4 * 16).toLong())
    }
} // end of CR

//
// A specialization of CR for cases in which approximate() calls
// to increase evaluation precision are somewhat expensive.
// If we need to (re)evaluate, we speculatively evaluate to slightly
// higher precision, miminimizing reevaluations.
// Note that this requires any arguments to be evaluated to higher
// precision than absolutely necessary.  It can thus potentially
// result in lots of wasted effort, and should be used judiciously.
// This assumes that the order of magnitude of the number is roughly one.
//
internal abstract class SlowCR : CR() {
    @Synchronized
    override fun getAppr(precision: Int): BigInteger {
        checkPrec(precision)
        if (apprValid && precision >= minPrec) {
            return scale(maxAppr, minPrec - precision)
        } else {
            val evalPrec = if (precision >= MAX_PREC) {
                MAX_PREC
            } else {
                (precision - PREC_INCR + 1) and (PREC_INCR - 1).inv()
            }
            val result = approximate(evalPrec)
            minPrec = evalPrec
            maxAppr = result
            apprValid = true
            return scale(result, evalPrec - precision)
        }
    }

    companion object {
        const val MAX_PREC = -64
        const val PREC_INCR = 32
    }
}

// Representation of an integer constant.  Private.
internal class IntCR(@JvmField val value: BigInteger) : CR() {
    override fun approximate(precision: Int): BigInteger {
        return scale(value, -precision)
    }
}

// Representation of a number that may not have been completely
// evaluated, but is assumed to be an integer.  Hence we never
// evaluate beyond the decimal point.
internal class AssumedIntCR(@JvmField val value: CR) : CR() {
    override fun approximate(precision: Int): BigInteger {
        return if (precision >= 0) {
            value.getAppr(precision)
        } else {
            scale(value.getAppr(0), -precision)
        }
    }
}

// Representation of the sum of 2 constructive reals.  Private.
internal class AddCR(@JvmField val op1: CR, @JvmField val op2: CR) : CR() {
    override fun approximate(precision: Int): BigInteger {
        // Args need to be evaluated so that each error is < 1/4 ulp.
        // Rounding error from the cale call is <= 1/2 ulp, so that
        // final error is < 1 ulp.
        return scale(op1.getAppr(precision - 2).add(op2.getAppr(precision - 2)), -2)
    }
}

// Representation of a CR multiplied by 2**n
internal class ShiftedCR(@JvmField val op: CR, @JvmField val count: Int) : CR() {
    override fun approximate(precision: Int): BigInteger {
        return op.getAppr(precision - count)
    }
}

// Representation of the negation of a constructive real.  Private.
internal class NegCR(@JvmField val op: CR) : CR() {
    override fun approximate(precision: Int): BigInteger {
        return op.getAppr(precision).negate()
    }
}

// Representation of:
//      op1     if selector < 0
//      op2     if selector >= 0
// Assumes x = y if s = 0
internal class SelectCR(
    @JvmField val selector: CR,
    @JvmField val op1: CR,
    @JvmField val op2: CR,
) : CR() {
    @JvmField
    var selectorSign: Int = 0

    init {
        // As in the original, this sign is computed (which caches an approximation of the
        // selector) into a local variable, not into the selectorSign field.
        @Suppress("UNUSED_VARIABLE")
        val selectorSign = selector.getAppr(-20).signum()
    }

    override fun approximate(precision: Int): BigInteger {
        if (selectorSign < 0) return op1.getAppr(precision)
        if (selectorSign > 0) return op2.getAppr(precision)
        val op1Appr = op1.getAppr(precision - 1)
        val op2Appr = op2.getAppr(precision - 1)
        val diff = op1Appr.subtract(op2Appr).abs()
        if (diff <= big1) {
            // close enough; use either
            return scale(op1Appr, -1)
        }
        // op1 and op2 are different; selector != 0;
        // safe to get sign of selector.
        if (selector.signum() < 0) {
            selectorSign = -1
            return scale(op1Appr, -1)
        } else {
            selectorSign = 1
            return scale(op2Appr, -1)
        }
    }
}

// Representation of the product of 2 constructive reals. Private.
internal class MultCR(x: CR, y: CR) : CR() {
    @JvmField
    var op1: CR = x

    @JvmField
    var op2: CR = y

    override fun approximate(precision: Int): BigInteger {
        val p = precision
        val halfPrec = (p shr 1) - 1
        var msdOp1 = op1.msd(halfPrec)
        var msdOp2: Int

        if (msdOp1 == Int.MIN_VALUE) {
            msdOp2 = op2.msd(halfPrec)
            if (msdOp2 == Int.MIN_VALUE) {
                // Product is small enough that zero will do as an
                // approximation.
                return big0
            } else {
                // Swap them, so the larger operand (in absolute value)
                // is first.
                val tmp: CR = op1
                op1 = op2
                op2 = tmp
                msdOp1 = msdOp2
            }
        }
        // msd_op1 is valid at this point.
        val prec2 = p - msdOp1 - 3 // Precision needed for op2.
        // The appr. error is multiplied by at most
        // 2 ** (msd_op1 + 1)
        // Thus each approximation contributes 1/4 ulp
        // to the rounding error, and the final rounding adds
        // another 1/2 ulp.
        val appr2 = op2.getAppr(prec2)
        if (appr2.signum() == 0) return big0
        msdOp2 = op2.knownMsd()
        val prec1 = p - msdOp2 - 3 // Precision needed for op1.
        val appr1 = op1.getAppr(prec1)
        val scaleDigits = prec1 + prec2 - p
        return scale(appr1.multiply(appr2), scaleDigits)
    }
}

// Representation of the multiplicative inverse of a constructive
// real.  Private.  Should use Newton iteration to refine estimates.
internal class InvCR(@JvmField val op: CR) : CR() {
    override fun approximate(precision: Int): BigInteger {
        val p = precision
        val msd = op.msd()
        val invMsd = 1 - msd
        val digitsNeeded = invMsd - p + 3
        // Number of SIGNIFICANT digits needed for
        // argument, excl. msd position, which may
        // be fictitious, since msd routine can be
        // off by 1.  Roughly 1 extra digit is
        // needed since the relative error is the
        // same in the argument and result, but
        // this isn't quite the same as the number
        // of significant digits.  Another digit
        // is needed to compensate for slop in the
        // calculation.
        // One further bit is required, since the
        // final rounding introduces a 0.5 ulp
        // error.
        val precNeeded = msd - digitsNeeded
        val logScaleFactor = -p - precNeeded
        if (logScaleFactor < 0) return big0
        val dividend = big1.shiftLeft(logScaleFactor)
        val scaledDivisor = op.getAppr(precNeeded)
        val absScaledDivisor = scaledDivisor.abs()
        val adjDividend = dividend.add(absScaledDivisor.shiftRight(1))
        // Adjustment so that final result is rounded.
        val result = adjDividend.divide(absScaledDivisor)
        return if (scaledDivisor.signum() < 0) {
            result.negate()
        } else {
            result
        }
    }
}

// Representation of the exponential of a constructive real.  Private.
// Uses a Taylor series expansion.  Assumes |x| < 1/2.
// Note: this is known to be a bad algorithm for
// floating point.  Unfortunately, other alternatives
// appear to require precomputed information.
internal class PrescaledExpCR(@JvmField val op: CR) : CR() {
    override fun approximate(precision: Int): BigInteger {
        val p = precision
        if (p >= 1) return big0
        val iterationsNeeded = -p / 2 + 2 // conservative estimate > 0.
        //  Claim: each intermediate term is accurate
        //  to 2*2^calc_precision.
        //  Total rounding error in series computation is
        //  2*iterations_needed*2^calc_precision,
        //  exclusive of error in op.
        val calcPrecision = p - boundLog2(2 * iterationsNeeded) - 4 // for error in op, truncation.
        val opPrec = p - 3
        val opAppr = op.getAppr(opPrec)
        // Error in argument results in error of < 3/8 ulp.
        // Sum of term eval. rounding error is < 1/16 ulp.
        // Series truncation error < 1/16 ulp.
        // Final rounding error is <= 1/2 ulp.
        // Thus final error is < 1 ulp.
        val scaled1 = big1.shiftLeft(-calcPrecision)
        var currentTerm = scaled1
        var currentSum = scaled1
        var n = 0
        val maxTruncError = big1.shiftLeft(p - 4 - calcPrecision)
        while (currentTerm.abs() >= maxTruncError) {
            checkInterrupted()
            n += 1
            /* current_term = current_term * op / n */
            currentTerm = scale(currentTerm.multiply(opAppr), opPrec)
            currentTerm = currentTerm.divide(BigInteger.valueOf(n.toLong()))
            currentSum = currentSum.add(currentTerm)
        }
        return scale(currentSum, calcPrecision - p)
    }
}

// Representation of the cosine of a constructive real.  Private.
// Uses a Taylor series expansion.  Assumes |x| < 1.
internal class PrescaledCosCR(@JvmField val op: CR) : SlowCR() {
    override fun approximate(precision: Int): BigInteger {
        val p = precision
        if (p >= 1) return big0
        val iterationsNeeded = -p / 2 + 4 // conservative estimate > 0.
        //  Claim: each intermediate term is accurate
        //  to 2*2^calc_precision.
        //  Total rounding error in series computation is
        //  2*iterations_needed*2^calc_precision,
        //  exclusive of error in op.
        val calcPrecision = p - boundLog2(2 * iterationsNeeded) - 4 // for error in op, truncation.
        val opPrec = p - 2
        val opAppr = op.getAppr(opPrec)
        // Error in argument results in error of < 1/4 ulp.
        // Cumulative arithmetic rounding error is < 1/16 ulp.
        // Series truncation error < 1/16 ulp.
        // Final rounding error is <= 1/2 ulp.
        // Thus final error is < 1 ulp.
        var currentTerm: BigInteger
        var n: Int
        val maxTruncError = big1.shiftLeft(p - 4 - calcPrecision)
        n = 0
        currentTerm = big1.shiftLeft(-calcPrecision)
        var currentSum = currentTerm
        while (currentTerm.abs() >= maxTruncError) {
            checkInterrupted()
            n += 2
            /* current_term = - current_term * op * op / n * (n - 1)   */
            currentTerm = scale(currentTerm.multiply(opAppr), opPrec)
            currentTerm = scale(currentTerm.multiply(opAppr), opPrec)
            val divisor = BigInteger.valueOf((-n).toLong())
                .multiply(BigInteger.valueOf((n - 1).toLong()))
            currentTerm = currentTerm.divide(divisor)
            currentSum = currentSum.add(currentTerm)
        }
        return scale(currentSum, calcPrecision - p)
    }
}

// The constructive real atan(1/n), where n is a small integer
// > base.
// This gives a simple and moderately fast way to compute PI.
internal class IntegralAtanCR(@JvmField val op: Int) : SlowCR() {
    override fun approximate(precision: Int): BigInteger {
        val p = precision
        if (p >= 1) return big0
        val iterationsNeeded = -p / 2 + 2 // conservative estimate > 0.
        //  Claim: each intermediate term is accurate
        //  to 2*base^calc_precision.
        //  Total rounding error in series computation is
        //  2*iterations_needed*base^calc_precision,
        //  exclusive of error in op.
        val calcPrecision = p - boundLog2(2 * iterationsNeeded) - 2 // for error in op, truncation.
        // Error in argument results in error of < 3/8 ulp.
        // Cumulative arithmetic rounding error is < 1/4 ulp.
        // Series truncation error < 1/4 ulp.
        // Final rounding error is <= 1/2 ulp.
        // Thus final error is < 1 ulp.
        val scaled1 = big1.shiftLeft(-calcPrecision)
        val bigOp = BigInteger.valueOf(op.toLong())
        val bigOpSquared = BigInteger.valueOf((op * op).toLong())
        val opInverse = scaled1.divide(bigOp)
        var currentPower = opInverse
        var currentTerm = opInverse
        var currentSum = opInverse
        var currentSign = 1
        var n = 1
        val maxTruncError = big1.shiftLeft(p - 2 - calcPrecision)
        while (currentTerm.abs() >= maxTruncError) {
            checkInterrupted()
            n += 2
            currentPower = currentPower.divide(bigOpSquared)
            currentSign = -currentSign
            currentTerm = currentPower.divide(BigInteger.valueOf((currentSign * n).toLong()))
            currentSum = currentSum.add(currentTerm)
        }
        return scale(currentSum, calcPrecision - p)
    }
}

// Representation for ln(1 + op)
internal class PrescaledLnCR(@JvmField val op: CR) : SlowCR() {
    // Compute an approximation of ln(1+x) to precision
    // prec. This assumes |x| < 1/2.
    // It uses a Taylor series expansion.
    // Unfortunately there appears to be no way to take
    // advantage of old information.
    // Note: this is known to be a bad algorithm for
    // floating point.  Unfortunately, other alternatives
    // appear to require precomputed tabular information.
    override fun approximate(precision: Int): BigInteger {
        val p = precision
        if (p >= 0) return big0
        val iterationsNeeded = -p // conservative estimate > 0.
        //  Claim: each intermediate term is accurate
        //  to 2*2^calc_precision.  Total error is
        //  2*iterations_needed*2^calc_precision
        //  exclusive of error in op.
        val calcPrecision = p - boundLog2(2 * iterationsNeeded) - 4 // for error in op, truncation.
        val opPrec = p - 3
        val opAppr = op.getAppr(opPrec)
        // Error analysis as for exponential.
        var xNth = scale(opAppr, opPrec - calcPrecision)
        var currentTerm = xNth // x**n
        var currentSum = currentTerm
        var n = 1
        var currentSign = 1 // (-1)^(n-1)
        val maxTruncError = big1.shiftLeft(p - 4 - calcPrecision)
        while (currentTerm.abs() >= maxTruncError) {
            checkInterrupted()
            n += 1
            currentSign = -currentSign
            xNth = scale(xNth.multiply(opAppr), opPrec)
            currentTerm = xNth.divide(BigInteger.valueOf((n * currentSign).toLong()))
            // x**n / (n * (-1)**(n-1))
            currentSum = currentSum.add(currentTerm)
        }
        return scale(currentSum, calcPrecision - p)
    }
}

// Representation of the arcsine of a constructive real.  Private.
// Uses a Taylor series expansion.  Assumes |x| < (1/2)^(1/3).
internal class PrescaledAsinCR(@JvmField val op: CR) : SlowCR() {
    override fun approximate(precision: Int): BigInteger {
        val p = precision
        // The Taylor series is the sum of x^(2n+1) * (2n)!/(4^n n!^2 (2n+1))
        // Note that (2n)!/(4^n n!^2) is always less than one.
        // (The denominator is effectively 2n*2n*(2n-2)*(2n-2)*...*2*2
        // which is clearly > (2n)!)
        // Thus all terms are bounded by x^(2n+1).
        // Unfortunately, there's no easy way to prescale the argument
        // to less than 1/sqrt(2), and we can only approximate that.
        // Thus the worst case iteration count is fairly high.
        // But it doesn't make much difference.
        if (p >= 2) return big0 // Never bigger than 4.
        val iterationsNeeded = -3 * p / 2 + 4
        // conservative estimate > 0.
        // Follows from assumed bound on x and
        // the fact that only every other Taylor
        // Series term is present.
        //  Claim: each intermediate term is accurate
        //  to 2*2^calc_precision.
        //  Total rounding error in series computation is
        //  2*iterations_needed*2^calc_precision,
        //  exclusive of error in op.
        val calcPrecision = p - boundLog2(2 * iterationsNeeded) - 4 // for error in op, truncation.
        val opPrec = p - 3 // always <= -2
        val opAppr = op.getAppr(opPrec)
        // Error in argument results in error of < 1/4 ulp.
        // (Derivative is bounded by 2 in the specified range and we use
        // 3 extra digits.)
        // Ignoring the argument error, each term has an error of
        // < 3ulps relative to calc_precision, which is more precise than p.
        // Cumulative arithmetic rounding error is < 3/16 ulp (relative to p).
        // Series truncation error < 2/16 ulp.  (Each computed term
        // is at most 2/3 of last one, so some of remaining series <
        // 3/2 * current term.)
        // Final rounding error is <= 1/2 ulp.
        // Thus final error is < 1 ulp (relative to p).
        val maxLastTerm = big1.shiftLeft(p - 4 - calcPrecision)
        var exp = 1 // Current exponent, = 2n+1 in above expression
        var currentTerm = opAppr.shiftLeft(opPrec - calcPrecision)
        var currentSum = currentTerm
        var currentFactor = currentTerm
        // Current scaled Taylor series term
        // before division by the exponent.
        // Accurate to 3 ulp at calc_precision.
        while (currentTerm.abs() >= maxLastTerm) {
            checkInterrupted()
            exp += 2
            // current_factor = current_factor * op * op * (exp-1) * (exp-2) /
            // (exp-1) * (exp-1), with the two exp-1 factors cancelling,
            // giving
            // current_factor = current_factor * op * op * (exp-2) / (exp-1)
            // Thus the error any in the previous term is multiplied by
            // op^2, adding an error of < (1/2)^(2/3) < 2/3 the original
            // error.
            currentFactor = currentFactor.multiply(BigInteger.valueOf((exp - 2).toLong()))
            currentFactor = scale(currentFactor.multiply(opAppr), opPrec + 2)
            // Carry 2 extra bits of precision forward; thus
            // this effectively introduces 1/8 ulp error.
            currentFactor = currentFactor.multiply(opAppr)
            val divisor = BigInteger.valueOf((exp - 1).toLong())
            currentFactor = currentFactor.divide(divisor)
            // Another 1/4 ulp error here.
            currentFactor = scale(currentFactor, opPrec - 2)
            // Remove extra 2 bits.  1/2 ulp rounding error.
            // Current_factor has original 3 ulp rounding error, which we
            // reduced by 1, plus < 1 ulp new rounding error.
            currentTerm = currentFactor.divide(BigInteger.valueOf(exp.toLong()))
            // Contributes 1 ulp error to sum plus at most 3 ulp
            // from current_factor.
            currentSum = currentSum.add(currentTerm)
        }
        return scale(currentSum, calcPrecision - p)
    }
}

internal class SqrtCR(@JvmField val op: CR) : CR() {
    // Explicitly provide an initial approximation.
    // Useful for arithmetic geometric mean algorithms, where we've previously
    // computed a very similar square root.
    constructor(x: CR, minP: Int, maxA: BigInteger) : this(x) {
        minPrec = minP
        maxAppr = maxA
        apprValid = true
    }

    private val fpPrec = 50 // Conservative estimate of number of
    // significant bits in double precision
    // computation.
    private val fpOpPrec = 60

    override fun approximate(precision: Int): BigInteger {
        val p = precision
        val maxOpPrecNeeded = 2 * p - 1
        val msd = op.iterMsd(maxOpPrecNeeded)
        if (msd <= maxOpPrecNeeded) return big0
        val resultMsd = msd / 2 // +- 1
        val resultDigits = resultMsd - p // +- 2
        if (resultDigits > fpPrec) {
            // Compute less precise approximation and use a Newton iter.
            val apprDigits = resultDigits / 2 + 6
            // This should be conservative.  Is fewer enough?
            val apprPrec = resultMsd - apprDigits
            val prodPrec = 2 * apprPrec
            // First compute the argument to maximal precision, so we don't end up
            // reevaluating it incrementally.
            val opAppr = op.getAppr(prodPrec)
            val lastAppr = getAppr(apprPrec)
            // Compute (last_appr * last_appr + op_appr) / last_appr / 2
            // while adjusting the scaling to make everything work
            val prodPrecScaledNumerator = lastAppr.multiply(lastAppr).add(opAppr)
            val scaledNumerator = scale(prodPrecScaledNumerator, apprPrec - p)
            val shiftedResult = scaledNumerator.divide(lastAppr)
            return shiftedResult.add(big1).shiftRight(1)
        } else {
            // Use a double precision floating point approximation.
            // Make sure all precisions are even
            val opPrec = (msd - fpOpPrec) and 1.inv()
            val workingPrec = opPrec - fpOpPrec
            val scaledBiAppr = op.getAppr(opPrec).shiftLeft(fpOpPrec)
            val scaledAppr = scaledBiAppr.toDouble()
            if (scaledAppr < 0.0) {
                throw ArithmeticException("sqrt(negative)")
            }
            val scaledFpSqrt = Math.sqrt(scaledAppr)
            val scaledSqrt = BigInteger.valueOf(scaledFpSqrt.toLong())
            val shiftCount = workingPrec / 2 - p
            return shift(scaledSqrt, shiftCount)
        }
    }
}

// The constant PI, computed using the Gauss-Legendre alternating
// arithmetic-geometric mean algorithm:
//      a[0] = 1
//      b[0] = 1/sqrt(2)
//      t[0] = 1/4
//      p[0] = 1
//
//      a[n+1] = (a[n] + b[n])/2        (arithmetic mean, between 0.8 and 1)
//      b[n+1] = sqrt(a[n] * b[n])      (geometric mean, between 0.7 and 1)
//      t[n+1] = t[n] - (2^n)(a[n]-a[n+1])^2,  (always between 0.2 and 0.25)
//
//      pi is then approximated as (a[n+1]+b[n+1])^2 / 4*t[n+1].
//
internal class GlPiCR : SlowCR() {
    // In addition to the best approximation kept by the CR base class, we keep
    // the entire sequence b[n], to the extent we've needed it so far.  Each
    // reevaluation leads to slightly different sqrt arguments, but the
    // previous result can be used to avoid repeating low precision Newton
    // iterations for the sqrt approximation.
    private val bPrec = ArrayList<Int?>()
    private val bVal = ArrayList<BigInteger?>()

    init {
        bPrec.add(null) // Zeroth entry unused.
        bVal.add(null)
    }

    override fun approximate(precision: Int): BigInteger {
        val p = precision
        // Rough approximations are easy.
        if (p >= 0) return scale(BigInteger.valueOf(3), -p)
        // We need roughly log2(p) iterations.  Each iteration should
        // contribute no more than 2 ulps to the error in the corresponding
        // term (a[n], b[n], or t[n]).  Thus 2log2(n) bits plus a few for the
        // final calulation and rounding suffice.
        val extraEvalPrec = Math.ceil(Math.log((-p).toDouble()) / Math.log(2.0)).toInt() + 10
        // All our terms are implicitly scaled by eval_prec.
        val evalPrec = p - extraEvalPrec
        var a = BigInteger.ONE.shiftLeft(-evalPrec)
        var b = SQRT_HALF.getAppr(evalPrec)
        var t = BigInteger.ONE.shiftLeft(-evalPrec - 2)
        var n = 0
        while (a.subtract(b).subtract(TOLERANCE).signum() > 0) {
            // Current values correspond to n, next_ values to n + 1
            // b_prec.size() == b_val.size() >= n + 1
            val nextA = a.add(b).shiftRight(1)
            val aDiff = a.subtract(nextA)
            val nextBAsCR: CR
            val bProd = a.multiply(b).shiftRight(-evalPrec)
            // We the compute square root approximations using a nested
            // temporary CR computation, to avoid implementing BigInteger
            // square roots separately.
            val bProdAsCR = valueOf(bProd).shiftRight(-evalPrec)
            if (bPrec.size == n + 1) {
                nextBAsCR = bProdAsCR.sqrt()
            } else {
                // Reuse previous approximation to reduce sqrt iterations,
                // hopefully to one.
                nextBAsCR = SqrtCR(bProdAsCR, bPrec[n + 1]!!, bVal[n + 1]!!)
            }
            val nextB = nextBAsCR.getAppr(evalPrec)
            val nextBVal = scale(nextB, -extraEvalPrec)
            // Only now that nothing can be interrupted any more: a slot left
            // empty would break every later use of this pi.
            if (bPrec.size == n + 1) {
                bPrec.add(p)
                bVal.add(nextBVal)
            } else {
                bPrec[n + 1] = p
                bVal[n + 1] = nextBVal
            }
            // b_prec.size() == b_val.size() >= n + 2
            val nextT = t.subtract(
                aDiff.multiply(aDiff)
                    .shiftLeft(n + evalPrec)
            ) // shift dist. usually neg.
            a = nextA
            b = nextB
            t = nextT
            ++n
        }
        val sum = a.add(b)
        val result = sum.multiply(sum).divide(t).shiftRight(2)
        return scale(result, -extraEvalPrec)
    }

    companion object {
        private val TOLERANCE: BigInteger = BigInteger.valueOf(4)

        // sqrt(1/2)
        private val SQRT_HALF: CR = SqrtCR(ONE.shiftRight(1))
    }
}
