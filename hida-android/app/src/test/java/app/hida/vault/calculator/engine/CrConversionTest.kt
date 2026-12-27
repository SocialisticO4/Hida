/*
 * Copyright (C) 2016 The Android Open Source Project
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

// Ported to Kotlin for Hida (2026). Changes: JUnit 4 test in Kotlin; fixed random seed.

package app.hida.vault.calculator.engine

import app.hida.vault.calculator.creals.CR
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

class CrConversionTest {
    private fun check(x: Boolean, s: String) {
        if (!x) fail(s)
    }

    private val big = CR.valueOf(Double.MAX_VALUE)
    private val hugeCr = big.multiply(big)
    private val tiny = CR.ONE.shiftRight(1078)

    private fun checkDoubleConversion(x: Double) {
        if (!x.isNaN() && !x.isInfinite()) {
            val crValue = CR.valueOf(x)
            check(x == crValue.toDouble(), "double conversion: $x")
        }
    }

    private fun checkFloatConversion(f: Float) {
        if (!f.isNaN() && !f.isInfinite()) {
            val crValue = CR.valueOf(f)
            check(f == crValue.toFloat(), "float conversion: $f")
        }
    }

    private fun checkNearbyConversions(x: Double) {
        checkDoubleConversion(x)
        checkDoubleConversion(Math.nextAfter(x, Double.NEGATIVE_INFINITY))
        checkDoubleConversion(Math.nextAfter(x, Double.POSITIVE_INFINITY))
        val f = x.toFloat()
        checkFloatConversion(f)
        checkFloatConversion(Math.nextAfter(f, Double.NEGATIVE_INFINITY))
        checkFloatConversion(Math.nextAfter(f, Double.POSITIVE_INFINITY))
    }

    @Test
    fun testConversions() {
        check(tiny.toDouble() == 0.0, "Tiny.doubleValue()")
        checkNearbyConversions(0.0)
        checkNearbyConversions(Double.MAX_VALUE)
        checkNearbyConversions(Double.MIN_VALUE)
        check(hugeCr.toDouble() == Double.POSITIVE_INFINITY, "double +infinity")
        check(hugeCr.negate().toDouble() == Double.NEGATIVE_INFINITY, "double -infinity")
        check(hugeCr.toFloat() == Float.POSITIVE_INFINITY, "float +infinity")
        check(hugeCr.negate().toFloat() == Float.NEGATIVE_INFINITY, "float -infinity")
        var x = 1.0
        while (x != 0.0) {
            checkNearbyConversions(x)
            x /= 2.0
        }
        x = -1.0
        while (x != Double.NEGATIVE_INFINITY) {
            checkNearbyConversions(x)
            x *= 2.0
        }
        val r = Random(20261204)
        for (i in 0 until 100) {
            var d = Math.exp(1000.0 * r.nextDouble())
            if (r.nextBoolean()) d = -d
            checkNearbyConversions(d)
        }
    }
}
