package app.hida.vault.calculator.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormulaTest {

    @Test
    fun textAsShown() {
        assertEquals("12+7×sin(30", typed("12+7×sin(30").text)
        assertEquals("√−1", typed("√−1").text)
        assertEquals("0^0", typed("0^0").text)
        assertEquals("2π", typed("2π").text)
        assertEquals("100!", typed("100!").text)
        assertEquals("5÷0", typed("5÷0").text)
        assertEquals("−5×−2", typed("−5×−2").text)
        assertEquals("arcsin(arccos(arctan(", typed("arcsin(arccos(arctan(").text)
        assertEquals("ln(log(", typed("ln(log(").text)
        assertEquals("5²", typed("5²").text)
        assertEquals("1234567.25", typed("1234567.25").text) // no digit grouping
    }

    @Test
    fun exponentialKeysInsertTheirBase() {
        assertEquals("e^", typed("e^").text)
        assertEquals("e^2", typed("e^2").text)
        assertEquals("10^", typed("⏨").text)
        assertEquals("10^3", typed("⏨3").text)
        // 10^x after a number does not glue "10" onto it.
        assertEquals("2×10^3", typed("2⏨3").text)
        val f = typed("⏨")
        f.delete()
        assertEquals("10", f.text)
        val g = typed("e^")
        g.delete()
        assertEquals("e", g.text)
    }

    @Test
    fun binaryOperatorReplacesTrailingOperator() {
        assertEquals("5×", typed("5+×").text)
        assertEquals("5−", typed("5+−").text) // a typed minus replaces + or −
        assertEquals("5×−", typed("5×−").text) // minus after × is a sign
        assertEquals("5+", typed("5×−+").text) // both are replaced
        assertEquals("5^", typed("5÷^").text)
    }

    @Test
    fun binaryOperatorRefusedWithNothingToApplyTo() {
        val empty = Formula()
        assertFalse(empty.add(CalcKey.MUL))
        assertTrue(empty.isEmpty)
        assertTrue(empty.add(CalcKey.SUB)) // leading minus is allowed
        assertEquals("−", empty.text)
        assertFalse(empty.add(CalcKey.ADD))
        assertEquals("−", empty.text)
        val paren = typed("(")
        assertFalse(paren.add(CalcKey.DIV))
        assertEquals("(", paren.text)
        val fn = typed("sin(")
        assertFalse(fn.add(CalcKey.POWER))
        assertEquals("sin(", fn.text)
        val parenMinus = typed("(−")
        assertFalse(parenMinus.add(CalcKey.MUL))
        assertEquals("(−", parenMinus.text)
        val root = typed("√")
        assertFalse(root.add(CalcKey.ADD))
    }

    @Test
    fun onePointPerNumber() {
        val f = typed("1.5")
        assertFalse(f.add(CalcKey.POINT))
        assertEquals("1.5", f.text)
        assertTrue(f.add(CalcKey.ADD))
        assertTrue(f.add(CalcKey.POINT))
        assertEquals("1.5+.", f.text)
    }

    @Test
    fun deleteRemovesCharactersAndWholeTokens() {
        val f = typed("12+sin(")
        f.delete()
        assertEquals("12+", f.text)
        f.delete()
        assertEquals("12", f.text)
        f.delete()
        assertEquals("1", f.text)
        f.delete()
        assertTrue(f.isEmpty)
        f.delete() // no-op
        assertTrue(f.isEmpty)
        val g = typed("2.5")
        g.delete()
        assertEquals("2.", g.text)
        g.delete()
        assertEquals("2", g.text)
        val h = typed("arccos(")
        h.delete()
        assertTrue(h.isEmpty)
    }

    @Test
    fun clearAndCopy() {
        val f = typed("12+3")
        val c = f.copy()
        f.add(CalcKey.D4)
        assertEquals("12+34", f.text)
        assertEquals("12+3", c.text)
        f.clear()
        assertTrue(f.isEmpty)
        assertEquals("", f.text)
        assertEquals("12+3", c.text)
    }

    @Test
    fun interestingOps() {
        assertFalse(typed("1234").hasInterestingOps())
        assertFalse(typed("−1234").hasInterestingOps())
        assertFalse(typed("12+").hasInterestingOps()) // trailing operator ignored
        assertFalse(Formula().hasInterestingOps())
        assertTrue(typed("12+3").hasInterestingOps())
        assertTrue(typed("π").hasInterestingOps())
        assertTrue(typed("5!").hasInterestingOps())
        assertTrue(typed("(5").hasInterestingOps())
    }

    @Test
    fun openParensAndOperands() {
        assertEquals(0, Formula().openParens())
        assertEquals(1, typed("(").openParens())
        assertEquals(2, typed("sin((").openParens())
        assertEquals(1, typed("sin((2)").openParens())
        assertEquals(0, typed("(2)").openParens())
        assertEquals(1, typed("12+7×sin(30").openParens())

        assertFalse(Formula().endsWithOperand())
        assertTrue(typed("12").endsWithOperand())
        assertTrue(typed("12.").endsWithOperand())
        assertFalse(typed(".").endsWithOperand())
        assertTrue(typed("π").endsWithOperand())
        assertTrue(typed("e").endsWithOperand())
        assertTrue(typed("(2)").endsWithOperand())
        assertTrue(typed("5!").endsWithOperand())
        assertTrue(typed("5%").endsWithOperand())
        assertTrue(typed("5²").endsWithOperand())
        assertFalse(typed("5+").endsWithOperand())
        assertFalse(typed("sin(").endsWithOperand())
        assertFalse(typed("√").endsWithOperand())
        assertFalse(typed("e^").endsWithOperand())
    }

    @Test
    fun digitsOnly() {
        assertEquals("1234", typed("1234").digitsOnly())
        assertEquals("0012", typed("0012").digitsOnly())
        assertNull(typed("12.3").digitsOnly())
        assertNull(typed("12.").digitsOnly())
        assertNull(typed("−12").digitsOnly())
        assertNull(typed("12+3").digitsOnly())
        assertNull(typed("12π").digitsOnly())
        assertNull(typed("12²").digitsOnly())
        assertNull(Formula().digitsOnly())
        val pasted = Formula()
        assertTrue(pasted.appendText("1.5E3"))
        assertNull(pasted.digitsOnly())
    }

    @Test
    fun pasteText() {
        val f = Formula()
        assertTrue(f.appendText("12+3×(4−1)"))
        assertEquals("12+3×(4−1)", f.text)

        val ascii = Formula()
        assertTrue(ascii.appendText("2*3/4-5^2!%"))
        assertEquals("2×3÷4−5^2!%", ascii.text)

        val fns = Formula()
        assertTrue(fns.appendText("sin(30)+arcsin(1)+asin(1)+sin⁻¹(1)+ln(e)+log(100)+sqrt(4)+√9+π"))
        assertEquals("sin(30)+arcsin(1)+arcsin(1)+arcsin(1)+ln(e)+log(100)+√(4)+√9+π", fns.text)

        val sci = Formula()
        assertTrue(sci.appendText("1.5E23"))
        assertEquals("1.5E23", sci.text)
        assertTrue(sci.hasInterestingOps().not())
        val neg = Formula()
        assertTrue(neg.appendText("2E-7+1"))
        assertEquals("2E−7+1", neg.text)

        val spaced = Formula()
        assertTrue(spaced.appendText(" 1,234 + 5 "))
        assertEquals("1234+5", spaced.text)

        // A pasted number after a typed number is multiplied, not glued on.
        val after = typed("5")
        assertTrue(after.appendText("12"))
        assertEquals("5×12", after.text)
    }

    @Test
    fun pasteRejectsUnknownTextAndLeavesFormulaUnchanged() {
        val f = typed("7+")
        assertFalse(f.appendText("2x3"))
        assertEquals("7+", f.text)
        assertFalse(f.appendText("hello"))
        assertFalse(f.appendText("2=3"))
        assertFalse(f.appendText("exp(1)"))
        assertEquals("7+", f.text)
        // A paste that types an impossible key fails as a whole.
        val g = Formula()
        assertFalse(g.appendText("×5"))
        assertTrue(g.isEmpty)
    }

    @Test
    fun appendedValues() {
        val third = value("1÷3")
        val f = Formula()
        f.appendValue(third, "0.3333333333333333")
        assertEquals("0.3333333333333333", f.text)
        // The shown text is not the whole value, so "=" has something to do.
        assertTrue(f.hasInterestingOps())
        f.add(CalcKey.D2) // a digit after a value multiplies, visibly
        assertEquals("0.3333333333333333×2", f.text)
        assertTrue(value(f) .definitelyEquals(value("2÷3")))

        val half = Formula()
        half.appendValue(value("1÷2"), "0.5")
        assertFalse(half.hasInterestingOps()) // shown exactly: like a typed number
        val two = typed("2")
        two.appendValue(value("3"), "3")
        assertEquals("2×3", two.text)
        val pi = typed("π")
        pi.appendValue(value("3"), "3")
        assertEquals("π3", pi.text) // juxtaposition multiplies
        assertTrue(value(pi).definitelyEquals(value("3π")))
        pi.delete()
        assertEquals("π", pi.text)
    }

    private fun value(f: Formula): UnifiedReal = (Evaluate.evaluate(f, true) as Outcome.Value).value
}
