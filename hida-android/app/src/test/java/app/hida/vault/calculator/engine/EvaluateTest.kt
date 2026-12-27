package app.hida.vault.calculator.engine

import app.hida.vault.calculator.creals.CR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CancellationException

class EvaluateTest {

    @Test
    fun percentIsRelativeToTheLeftOperand() {
        assertExact("50+10%", 55)
        assertExact("50−10%", 45)
        assertExact("50×10%", 5)
        assertExact("100÷10%", 1000)
        assertExact("10%", 1, 10)
        assertExact("2×50+10%", 110)
        assertExact("1+2+10%", 33, 10)
        assertExact("(50+10%)×2", 110)
        assertEquals("55", preview("50+10%"))
    }

    @Test
    fun implicitMultiplication() {
        assertExact("2(3", 6)
        assertEquals("6", preview("2(3"))
        assertEquals("6.2831853071795864769252867665", preview("2π"))
        assertExact("2sin(30", 1)
        assertExact("(2)(3)", 6)
        assertExact("5!2", 240)
        assertExact("5²2", 50)
        assertEquals("50", preview("5²2"))
        assertExact("10%2", 1, 5)
        assertTrue(value("π2").definitelyEquals(value("2π")))
    }

    @Test
    fun degreesAndRadians() {
        assertExact("sin(30", 1, 2)
        assertEquals("0.5", preview("sin(30"))
        assertExact("12+7×sin(30", 31, 2)
        assertEquals("15.5", preview("12+7×sin(30"))
        assertExact("cos(60", 1, 2)
        assertExact("tan(45", 1)
        assertExact("arcsin(1", 90)
        assertExact("arccos(0", 90)
        assertExact("arctan(1", 45)
        assertTrue(value("sin(π", degrees = false).definitelyZero())
        assertExact("cos(π", -1, degrees = false)
        assertEquals("0.8414709848078965066525023216", preview("sin(1", degrees = false))
    }

    @Test
    fun knownExactResults() {
        assertExact("1÷3+1÷6", 1, 2)
        assertExact("√2²", 2)
        assertExact("e^ln(5", 5)
        assertExact("0.1+0.2", 3, 10)
        assertExact("⏨−3", 1, 1000)
        assertExact("⏨3", 1000)
        assertExact("log(1000", 3)
        assertExact("ln(e", 1)
        assertExact("2^10", 1024)
        assertExact("−5×−2", 10)
        assertExact("((2+3)×(4−1))÷5", 3)
        assertExact("5!", 120)
        assertExact("2^−2", 1, 4)
        assertExact("4^0.5", 2)
        assertExact("√(9÷4", 3, 2)
        assertEquals("1.4142135623730950488016887242", preview("2^0.5"))
        assertEquals("7.3890560989306502272304274605", preview("e^2"))
        assertEquals("1000", preview("⏨3"))
        assertEquals("120", preview("5!"))
    }

    @Test
    fun trailingOperatorsAndOpenParensAreIgnored() {
        assertExact("12+", 12)
        assertExact("(5+3", 8)
        assertExact("(5+3×", 8)
        assertExact("2×(3+(4", 14)
    }

    @Test
    fun namedErrors() {
        assertEquals("Can't divide by 0", errorOf("5÷0"))
        assertEquals("Can't divide by 0", errorOf("1÷(2−2)"))
        assertEquals("Can't divide by 0", errorOf("0^−1"))
        assertEquals("Keep it real", errorOf("√−1"))
        assertEquals("Keep it real", errorOf("(−4)^0.5"))
        assertEquals("0⁰ is ambiguous", errorOf("0^0"))
        assertEquals("Domain error", errorOf("ln(0"))
        assertEquals("Domain error", errorOf("log(−1"))
        assertEquals("Domain error", errorOf("arcsin(2"))
        assertEquals("Domain error", errorOf("tan(90"))
        assertEquals("Domain error", errorOf("2.5!"))
        assertEquals("Value too large", errorOf("2^100000000"))
        assertEquals("Value too large", errorOf("9^9^9"))
        assertEquals("Value too large", errorOf("1000000!"))
        assertEquals("Value too large", errorOf("10000000!"))
    }

    @Test
    fun syntaxProblemsAreFormatErrors() {
        assertEquals("Format error", errorOf("arcsin("))
        assertEquals("Format error", errorOf("√"))
        assertEquals("Format error", errorOf("()"))
        assertEquals("Format error", errorOf("5)"))
        assertEquals("Format error", errorOf("."))
    }

    @Test
    fun largeButShownResults() {
        // 2^65536 has 65537 bits, below the limit.
        val v = value("2^2^2^2^2")
        assertEquals("2.003529930406846464979072351560255750447E19728", shown(v, 46))
        // 0.5 to a huge power is tiny, not an error.
        assertTrue(outcome("0.5^100000000") is Outcome.Value)
    }

    @Test
    fun valuesCanBeCompared() {
        // Compose state compares values with equals(); it must not throw.
        val a = value("1÷3")
        val b = value("1÷3")
        assertFalse(Outcome.Value(a) == Outcome.Value(b))
        assertTrue(Outcome.Value(a) == Outcome.Value(a))
        assertTrue(a.definitelyEquals(b))
    }

    @Test
    fun interruptionStopsAHugeEvaluation() {
        val f = typed("e^1000000")
        var thrown: Throwable? = null
        var result: Outcome? = null
        val t = Thread {
            try {
                result = Evaluate.evaluate(f, true)
            } catch (e: Throwable) {
                thrown = e
            }
        }
        t.start()
        Thread.sleep(300)
        assertTrue("e^1000000 finished too fast to test interruption: $result", t.isAlive)
        val start = System.nanoTime()
        t.interrupt()
        t.join(5000)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertFalse("still running ${ms}ms after the interrupt", t.isAlive)
        assertTrue("stopped after ${ms}ms", ms < 1000)
        assertTrue("threw $thrown", thrown is CR.AbortedException)
        assertTrue(thrown is CancellationException)
    }

    @Test
    fun pleaseStopAlsoStopsAnEvaluation() {
        val f = typed("e^1000000")
        var thrown: Throwable? = null
        val t = Thread {
            try {
                Evaluate.evaluate(f, true)
            } catch (e: Throwable) {
                thrown = e
            }
        }
        try {
            t.start()
            Thread.sleep(200)
            CR.pleaseStop = true
            t.join(5000)
        } finally {
            CR.pleaseStop = false
        }
        if (t.isAlive) fail("pleaseStop did not stop the evaluation")
        assertTrue("threw $thrown", thrown is CR.AbortedException)
    }
}
