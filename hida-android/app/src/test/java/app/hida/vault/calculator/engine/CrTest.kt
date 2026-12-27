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

// Superficial sanity test for the constructive reals package.

// Added test for division by negative number.  Hans_Boehm@hp.com, 8/13/01
// Modified to use AssertionFailedError. hboehm@google.com, 6/6/14
// Modified further for Android/JUnit testing framework, 12/15/14
// Added basic asin and acos tests, improved messages,
//        hboehm@google.com, 5/22/15

// Ported to Kotlin for Hida (2026). Changes: crcalc's CRTest as a JUnit 4 test, plus a shorter run of SlowCRTest's pi check and a test of an interrupted pi.

package app.hida.vault.calculator.engine

import app.hida.vault.calculator.creals.CR
import app.hida.vault.calculator.creals.GlPiCR
import app.hida.vault.calculator.creals.UnaryCRFunction
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger

class CrTest {
    private fun check(x: Boolean, s: String) {
        if (!x) fail(s)
    }

    private fun checkEq(x: CR, y: CR, s: String) {
        if (x.compareTo(y, -50) != 0) {
            fail("$s($x vs. $y)")
        }
    }

    private fun checkApprEq(x: Double, y: Double, s: String) {
        if (Math.abs(x - y) > 0.000001) {
            fail("$s($x vs. $y)")
        }
    }

    @Test
    fun testCR() {
        val zero = CR.valueOf(0)
        val one = CR.valueOf(1)
        val two = CR.valueOf(2)
        check(one.signum() == 1, "signum(1) failed")
        check(one.negate().signum() == -1, "signum(-1) failed")
        check(zero.signum(-100) == 0, "signum(0) failed")
        check(one.compareTo(two, -10) == -1, "comparison failed")
        check(two.toString(4).compareTo("2.0000") == 0, "toString failed")
        checkEq(one.shiftLeft(1), two, "shiftLeft failed")
        checkEq(two.shiftRight(1), one, "shiftRight failed")
        checkEq(one.add(one), two, "add failed 1")
        checkEq(one.max(two), two, "max failed")
        checkEq(one.min(two), one, "min failed")
        checkEq(one.abs(), one, "abs failed 1")
        checkEq(one.negate().abs(), one, "abs failed 2")
        val three = two.add(one)
        val four = two.add(two)
        checkEq(CR.valueOf(4), four, "2 + 2 failed")
        checkEq(CR.valueOf(3), three, "2 + 1 failed")
        checkEq(one.negate().add(two), one, "negate failed")
        check(one.negate().signum() == -1, "signum(-1) failed")
        checkEq(two.multiply(two), four, "multiply failed")
        checkEq(one.divide(four).shiftLeft(4), four, "divide failed 1")
        checkEq(two.divide(one.negate()), two.negate(), "divide(neg) failed")
        val thirteen = CR.valueOf(13)
        checkEq(one.divide(thirteen).multiply(thirteen), one, "divide failed 2")
        check(thirteen.toFloat() == 13.0f, "floatValue failed")
        check(thirteen.toInt() == 13, "intValue failed")
        check(thirteen.toLong() == 13L, "longValue failed")
        check(thirteen.toDouble() == 13.0, "doubleValue failed")
        checkEq(zero.exp(), one, "exp(0) failed")
        val e = one.exp()
        check(
            e.toString(20).substring(0, 17).compareTo("2.718281828459045") == 0,
            "exp(1) failed"
        )
        checkEq(e.ln(), one, "ln(e) failed")
        val halfPi = CR.PI.divide(two)
        val half = one.divide(two)
        val million = BigInteger.valueOf(1000L * 1000L)
        val thousand = BigInteger.valueOf(1000)
        val huge = CR.valueOf(million.multiply(million).multiply(thousand))
        val asin = UnaryCRFunction.asinFunction
        val acos = UnaryCRFunction.acosFunction
        val atan = UnaryCRFunction.atanFunction
        val tan = UnaryCRFunction.tanFunction
        checkEq(halfPi.sin(), one, "sin(pi/2) failed")
        checkEq(asin.execute(one), halfPi, "asin(1) failed")
        checkEq(asin.execute(one.negate()), halfPi.negate(), "asin(-1) failed")
        checkEq(asin.execute(zero), zero, "asin(0) failed")
        checkEq(asin.execute(half.sin()), half, "asin(sin(0.5)) failed")
        val cosine = UnaryCRFunction.sinFunction.monotoneDerivative(zero, CR.PI)
        checkEq(cosine.execute(one), one.cos(), "monotoneDerivative failed")
        checkEq(cosine.execute(three), three.cos(), "monotoneDerivative failed 2")
        checkEq(asin.execute(one.sin()), one, "asin(sin(1) failed")
        checkEq(acos.execute(one.cos()), one, "acos(cos(1) failed")
        checkEq(atan.execute(tan.execute(one)), one, "atan(tan(1) failed")
        checkEq(atan.execute(tan.execute(one.negate())), one.negate(), "atan(tan(-1) failed")
        checkEq(tan.execute(atan.execute(huge)), huge, "tan(atan(10**15)) failed")
        val sqrt13 = thirteen.sqrt()
        checkEq(sqrt13.multiply(sqrt13), thirteen, "sqrt(13)*sqrt(13) failed")
        val tmp = CR.PI.add(CR.valueOf(-123).exp())
        val tmp2 = tmp.subtract(CR.PI)
        check(tmp2.ln().toInt() == -123, "intValue(...) failed")
        check(tmp2.ln().toLong() == -123L, "longValue(...) failed")
        check(tmp2.ln().toFloat() == -123.0f, "floatValue(...) failed")
        check(tmp2.ln().toDouble() == -123.0, "doubleValue(...) failed")
        var n = -10.0
        while (n < 10.0) {
            checkApprEq(Math.sin(n), CR.valueOf(n).sin().toDouble(), "sin failed at $n")
            checkApprEq(Math.cos(n), CR.valueOf(n).cos().toDouble(), "cos failed at $n")
            checkApprEq(Math.exp(n), CR.valueOf(n).exp().toDouble(), "exp failed at $n")
            checkApprEq(
                Math.asin(0.1 * n), CR.valueOf(0.1 * n).asin().toDouble(),
                "asin failed at " + 0.1 * n
            )
            checkApprEq(
                Math.acos(0.1 * n), CR.valueOf(0.1 * n).acos().toDouble(),
                "acos failed at " + 0.1 * n
            )
            if (n > 0.0) {
                checkApprEq(Math.log(n), CR.valueOf(n).ln().toDouble(), "ln failed at $n")
            }
            n += 2.0
        }
        checkApprEq(
            Math.cos(12345678.0), CR.valueOf(12345678).cos().toDouble(),
            "cos failed at " + 12345678
        )
    }

    @Test
    fun piImplementationsAgree() {
        // From SlowCRTest.testSlowBasic, over a shorter range.
        for (i in 100 downTo -500) {
            assertEquals("pi($i)", 0, CR.PI.compareTo(CR.atanPI, i))
        }
    }

    @Test
    fun piSurvivesAnInterruptedCalculation() {
        // Works out the square root of 1/2, which every pi shares, so that the next one is interrupted later than that.
        val expected = GlPiCR().getAppr(-300)
        val pi = GlPiCR()
        Thread.currentThread().interrupt()
        try {
            pi.getAppr(-300)
            fail("the interrupt was not noticed")
        } catch (e: CR.AbortedException) {
            // As the calculator does with every sum that is typed over.
        } finally {
            Thread.interrupted()
        }
        assertEquals(expected, pi.getAppr(-300))
    }
}
