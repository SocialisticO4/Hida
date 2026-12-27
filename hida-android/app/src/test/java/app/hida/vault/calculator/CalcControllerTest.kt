package app.hida.vault.calculator

import app.hida.vault.calculator.convert.Converted
import app.hida.vault.calculator.convert.UnitCategory
import app.hida.vault.calculator.engine.BoundedRational
import app.hida.vault.calculator.engine.CalcKey
import app.hida.vault.calculator.engine.ResultText
import app.hida.vault.calculator.engine.UnifiedReal
import app.hida.vault.calculator.engine.errorOf
import app.hida.vault.calculator.engine.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The calculator's state machine (CalcController), which follows ExactCalculator: after "=" an
 * operator or suffix carries on from the answer and anything else starts afresh; delete after "="
 * brings the typed formula back; an unlock attempt (a bare number) never reaches the history.
 * Evaluations run on Dispatchers.Default, so the tests wait for the state to change.
 *
 * The controller's own coroutines run on one thread, as they do in the app (the main thread), so
 * a preview that is cancelled by "=" can never write after the answer: with a multi-threaded
 * dispatcher that interleaving became possible and made one test fail now and then.
 */
class CalcControllerTest {

    private lateinit var executor: ExecutorService
    private lateinit var scope: CoroutineScope
    private lateinit var c: CalcController

    @Before
    fun setUp() {
        executor = Executors.newSingleThreadExecutor()
        scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
        resetSession()
        c = CalcController(scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
        // A coroutine past its last cancellation point still finishes (and may add a history
        // entry): wait for them all, so nothing leaks into the next test's CalcSession.
        runBlocking { scope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() } }
        executor.shutdown()
        resetSession()
    }

    // ───────── helpers ─────────

    /** CalcSession lives for the whole process; every test starts from the app's first launch. */
    private fun resetSession() {
        CalcSession.history.clear()
        CalcSession.memory = null
        CalcSession.degrees = true
    }

    private fun press(vararg keys: CalcKey) = keys.forEach { c.key(it) }

    /** Presses digits and the operators used below: + − × ÷ . ( ) % ! ^ ² √ π e. */
    private fun type(text: String) {
        for (ch in text) {
            c.key(
                when (ch) {
                    in '0'..'9' -> CalcKey.entries[CalcKey.D0.ordinal + (ch - '0')]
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
                    '²' -> CalcKey.SQUARE
                    '√' -> CalcKey.SQRT
                    'π' -> CalcKey.PI
                    else -> throw IllegalArgumentException("no key for '$ch'")
                },
            )
        }
    }

    private fun <T : Any> await(what: String, read: () -> T?): T {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            read()?.let { return it }
            Thread.sleep(2)
        }
        fail("timed out waiting for $what")
        throw AssertionError()
    }

    private fun awaitPhase(phase: Phase) = await("phase $phase") { if (c.phase == phase) true else null }

    /** Types [text] and presses "=", waiting until the answer is shown. */
    private fun calculate(text: String) {
        val before = CalcSession.history.size
        type(text)
        c.equals()
        awaitPhase(Phase.RESULT)
        // The controller shows the answer, then adds it to the history, so wait for both.
        await("the history entry") { if (CalcSession.history.size > before) true else null }
    }

    private fun shortText(v: UnifiedReal?): String? = v?.let { ResultText(it, 21).short }

    private fun assertWhole(expected: Long, v: UnifiedReal?) {
        assertNotNull(v)
        assertEquals(BoundedRational(expected, 1), v!!.boundedRationalValue())
    }

    // ───────── typing and the live preview ─────────

    @Test
    fun typing_shows_the_formula_and_a_live_preview() {
        type("12+7")
        assertEquals("12+7", c.formulaText)
        assertEquals(Phase.INPUT, c.phase)
        assertWhole(19, await("the live preview") { c.preview })
        assertNull(c.result)
    }

    @Test
    fun a_bare_number_has_no_preview_and_equals_does_nothing_so_nothing_is_recorded() {
        type("1234")
        assertEquals("1234", c.formulaText)
        assertFalse(c.hasInterestingOps())
        assertNull(c.preview)
        c.equals()
        assertFalse(c.evaluating)
        assertEquals(Phase.INPUT, c.phase)
        assertNull(c.result)
        assertNull(c.error)
        assertTrue(CalcSession.history.isEmpty())
    }

    @Test
    fun digitsOnly_is_the_unlock_attempt_and_only_while_typing() {
        assertNull(c.digitsOnly())            // nothing typed
        type("4829")
        assertEquals("4829", c.digitsOnly())
        type("+1")
        assertNull(c.digitsOnly())            // a calculation is not an unlock attempt
        c.clear()
        type("12.5")
        assertNull(c.digitsOnly())            // a decimal is not one either
        c.clear()
        calculate("2+2")
        assertNull(c.digitsOnly())            // an answer on screen is not one
    }

    @Test
    fun the_preview_goes_when_the_formula_is_no_longer_a_calculation() {
        type("2+3")
        assertWhole(5, await("the live preview") { c.preview })
        c.delete()
        c.delete()                            // "2"
        assertEquals("2", c.formulaText)
        assertNull(c.preview)
    }

    // ───────── "=" ─────────

    @Test
    fun equals_shows_the_answer_and_adds_it_to_the_history() {
        calculate("12+7")
        assertWhole(19, c.result)
        assertNull(c.preview)
        assertNull(c.error)
        assertWhole(19, c.shownValue())
        assertEquals(1, CalcSession.history.size)
        val entry = CalcSession.history.single()
        assertEquals("12+7", entry.formulaText)
        assertEquals("19", entry.resultText)
        assertWhole(19, entry.value)
    }

    @Test
    fun an_error_is_shown_as_the_engine_words_it_and_is_not_recorded() {
        type("5÷0")
        c.equals()
        awaitPhase(Phase.ERROR)
        assertEquals(errorOf("5÷0"), c.error)
        assertNull(c.result)
        assertTrue(CalcSession.history.isEmpty())
    }

    @Test
    fun equals_does_nothing_once_an_answer_is_showing() {
        calculate("6×7")
        c.equals()
        assertEquals(Phase.RESULT, c.phase)
        assertEquals(1, CalcSession.history.size)
    }

    // ───────── what a key does after "=" ─────────

    @Test
    fun after_an_answer_an_operator_carries_on_from_it() {
        calculate("12+7")
        type("+1")
        assertEquals("19+1", c.formulaText)
        assertEquals(Phase.INPUT, c.phase)
        assertNull(c.result)
        assertWhole(20, await("the live preview") { c.preview })
    }

    @Test
    fun after_an_answer_a_suffix_carries_on_from_it() {
        calculate("2+3")
        press(CalcKey.FACTORIAL)
        assertEquals("5!", c.formulaText)
        c.equals()
        awaitPhase(Phase.RESULT)
        assertWhole(120, c.result)
    }

    @Test
    fun after_an_answer_a_digit_starts_afresh() {
        calculate("12+7")
        type("5")
        assertEquals("5", c.formulaText)
        assertEquals(Phase.INPUT, c.phase)
        assertNull(c.result)
    }

    @Test
    fun after_an_answer_a_function_or_bracket_starts_afresh() {
        calculate("12+7")
        press(CalcKey.SQRT)
        assertEquals("√", c.formulaText)
        c.clear()
        calculate("1+1")
        press(CalcKey.LPAREN)
        assertEquals("(", c.formulaText)
        c.clear()
        calculate("1+1")
        press(CalcKey.PI)
        assertEquals("π", c.formulaText)
    }

    @Test
    fun a_key_after_an_error_goes_on_typing_the_same_formula() {
        type("5÷0")
        c.equals()
        awaitPhase(Phase.ERROR)
        type("3")
        assertEquals(Phase.INPUT, c.phase)
        assertEquals("5÷03", c.formulaText)
    }

    // ───────── delete, clear, restore ─────────

    @Test
    fun delete_after_an_answer_brings_the_typed_formula_back() {
        calculate("12+7")
        c.delete()
        assertEquals(Phase.INPUT, c.phase)
        assertNull(c.result)
        assertEquals("12+7", c.formulaText)
        assertEquals(1, CalcSession.history.size)   // the calculation stays in the history
    }

    @Test
    fun delete_after_an_error_clears_the_error_and_keeps_the_formula() {
        type("5÷0")
        c.equals()
        awaitPhase(Phase.ERROR)
        c.delete()
        assertEquals(Phase.INPUT, c.phase)
        assertNull(c.error)
        assertEquals("5÷0", c.formulaText)
    }

    @Test
    fun delete_while_typing_takes_one_character() {
        type("123")
        c.delete()
        assertEquals("12", c.formulaText)
        c.delete(); c.delete(); c.delete()           // one more than there is: harmless
        assertEquals("", c.formulaText)
        assertEquals(Phase.INPUT, c.phase)
    }

    @Test
    fun clear_empties_the_formula_but_keeps_history_and_memory() {
        calculate("3×3")
        c.memoryStore(value("42"))
        type("9")
        c.clear()
        assertEquals("", c.formulaText)
        assertEquals(Phase.INPUT, c.phase)
        assertNull(c.preview)
        assertEquals(1, CalcSession.history.size)
        assertNotNull(CalcSession.memory)
    }

    @Test
    fun restore_puts_a_past_calculation_back_to_be_edited() {
        calculate("12+7")
        val entry = CalcSession.history.single()
        c.clear()
        c.restore(entry)
        assertEquals("12+7", c.formulaText)
        assertEquals(Phase.INPUT, c.phase)
        assertNull(c.result)
        assertWhole(19, await("the live preview") { c.preview })
        // The stored formula is not shared with the one being edited.
        type("+1")
        assertEquals("12+7+1", c.formulaText)
        assertEquals("12+7", entry.formulaText)
        assertEquals("12+7", entry.formula.text)
    }

    // ───────── brackets, angles, paste ─────────

    @Test
    fun the_bracket_key_opens_then_closes_after_an_operand() {
        c.parens()
        assertEquals("(", c.formulaText)       // nothing to close
        type("2")
        c.parens()
        assertEquals("(2)", c.formulaText)     // an operand to close on
        c.clear()
        type("(2+")
        c.parens()
        assertEquals("(2+(", c.formulaText)    // an operator before it: opens another
    }

    @Test
    fun degrees_and_radians_change_the_answer_and_drop_a_shown_one() {
        assertTrue(c.degrees)
        press(CalcKey.SIN)
        type("30")
        c.equals()
        awaitPhase(Phase.RESULT)
        assertEquals("0.5", shortText(c.result))
        c.toggleDegrees()
        assertFalse(c.degrees)
        assertEquals(Phase.INPUT, c.phase)     // the old answer is no longer true
        assertNull(c.result)
        assertEquals("sin(30", c.formulaText)
        c.equals()
        awaitPhase(Phase.RESULT)
        assertTrue(shortText(c.result)!!, shortText(c.result)!!.startsWith("−0.988"))
    }

    @Test
    fun paste_adds_text_the_calculator_can_read_and_refuses_the_rest() {
        assertTrue(c.paste(" 2×3 "))
        assertEquals("2×3", c.formulaText)
        assertFalse(c.paste("hello"))
        assertEquals("2×3", c.formulaText)     // unchanged
    }

    @Test
    fun paste_after_an_answer_starts_afresh() {
        calculate("12+7")
        assertTrue(c.paste("8"))
        assertEquals("8", c.formulaText)
        assertEquals(Phase.INPUT, c.phase)
        assertNull(c.result)
    }

    // ───────── memory ─────────

    @Test
    fun memory_add_and_subtract_start_from_nothing() {
        c.memorySubtract(value("5"))
        assertEquals(BoundedRational(-5, 1), CalcSession.memory!!.boundedRationalValue())
        CalcSession.memory = null
        c.memoryAdd(value("5"))
        assertWhole(5, CalcSession.memory)
        c.memoryAdd(value("3"))
        assertWhole(8, CalcSession.memory)
        c.memorySubtract(value("2"))
        assertWhole(6, CalcSession.memory)
        c.memoryStore(value("100"))
        assertWhole(100, CalcSession.memory)
    }

    @Test
    fun memory_recall_inserts_the_value_and_does_nothing_when_empty() {
        c.memoryRecall()
        assertEquals("", c.formulaText)
        c.memoryStore(value("6"))
        c.memoryRecall()
        assertEquals("6", c.formulaText)
        c.clear()
        type("5")
        c.memoryRecall()
        assertEquals("5×6", c.formulaText)     // juxtaposition shows its multiplication
    }

    @Test
    fun memory_recall_after_an_answer_starts_afresh() {
        c.memoryStore(value("6"))
        calculate("2+2")
        c.memoryRecall()
        assertEquals("6", c.formulaText)
        assertEquals(Phase.INPUT, c.phase)
        assertNull(c.result)
    }

    @Test
    fun clearing_history_and_memory_empties_both() {
        calculate("1+1")
        c.memoryStore(value("9"))
        c.clearHistoryAndMemory()
        assertTrue(CalcSession.history.isEmpty())
        assertNull(CalcSession.memory)
    }

    // ───────── history ─────────

    @Test
    fun history_keeps_the_last_hundred_oldest_dropped_first() {
        for (n in 0 until 105) {
            c.clear()
            type("1+$n")
            c.equals()
            // Wait for this very answer: the history grows by one each time until it is full.
            await("answer to 1+$n") { if (c.phase == Phase.RESULT && CalcSession.history.lastOrNull()?.formulaText == "1+$n") true else null }
        }
        assertEquals(100, CalcSession.history.size)
        assertEquals("1+5", CalcSession.history.first().formulaText)
        assertEquals("1+104", CalcSession.history.last().formulaText)
        assertEquals(100, CalcSession.history.map { it.id }.toSet().size)
        val ids = CalcSession.history.map { it.id }
        assertEquals(ids.sorted(), ids)         // oldest first, ids ever increasing
    }

    // ───────── the converter ─────────

    private fun awaitConverted(expected: String) = await("$expected converted") {
        if (shortText((c.converted as? Converted.Value)?.value) == expected) true else null
    }

    private fun length(symbol: String) = UnitCategory.Length.units.first { it.symbol == symbol }

    /** As on a real phone: neither display takes over what was typed on the other. */
    @Test
    fun the_converter_keeps_an_amount_of_its_own() {
        type("12+3")
        c.equals()
        awaitPhase(Phase.RESULT)
        c.pickMode(CalcMode.CONVERT)
        assertEquals("", c.formulaText)
        assertEquals(Phase.INPUT, c.phase)
        c.convertBetween(length("in"), length("cm"), UnitCategory.Length)
        type("10")
        awaitConverted("25.4")
        c.pickMode(CalcMode.SCIENTIFIC)
        assertEquals("the answer is back", Phase.RESULT, c.phase)
        assertEquals("12+3", c.formulaText)
        c.clear()
        type("7")
        c.pickMode(CalcMode.BASIC)
        assertEquals("123 and fx share theirs", "7", c.formulaText)
        c.pickMode(CalcMode.CONVERT)
        assertEquals("10", c.formulaText)
        awaitConverted("25.4")
    }

    @Test
    fun the_converter_follows_what_is_typed_a_bare_number_or_a_sum() {
        c.pickMode(CalcMode.CONVERT)
        c.convertBetween(length("in"), length("cm"), UnitCategory.Length)
        type("10")
        awaitConverted("25.4")
        type("+2")
        awaitConverted("30.48")
        c.convertBetween(length("cm"), length("in"), UnitCategory.Length)
        awaitConverted("4.724409448")
        c.equals()
        awaitPhase(Phase.RESULT)
        awaitConverted("4.724409448")
        c.clear()
        await("the amount to go") { if (c.converted == null) true else null }
    }

    /** What Google's calculator wrote for the same keys on a real phone. */
    @Test
    fun a_sum_in_the_converter_goes_into_the_history_with_its_units() {
        c.pickMode(CalcMode.CONVERT)
        c.convertBetween(length("m"), length("ft"), UnitCategory.Length)
        calculate("2+3")
        val entry = CalcSession.history.single()
        assertEquals("5 m", entry.title)
        assertEquals("16.4041994750656167979 ft", entry.resultText)
        assertEquals(UnitCategory.Length, entry.conversion?.category)
        c.pickMode(CalcMode.BASIC)
        calculate("1+1")
        assertEquals("a plain sum has no units", listOf("5 m", "1+1"), CalcSession.history.map { it.title }.sortedDescending())
    }

    @Test
    fun a_bare_number_in_the_converter_stays_out_of_the_history() {
        c.pickMode(CalcMode.CONVERT)
        c.convertBetween(length("m"), length("ft"), UnitCategory.Length)
        type("12")
        c.equals()
        Thread.sleep(200)
        assertTrue(CalcSession.history.isEmpty())
        assertEquals("12", c.formulaText)
    }

    @Test
    fun outside_the_converter_a_number_is_not_worked_on() {
        c.convertBetween(length("in"), length("cm"), UnitCategory.Length)
        type("482915")
        Thread.sleep(100)
        assertNull(c.converted)
    }

    @Test
    fun the_next_key_takes_the_error_away() {
        type("1÷0")
        c.equals()
        awaitPhase(Phase.ERROR)
        assertNotNull(c.error)
        type("1")
        assertNull(c.error)
    }
}
