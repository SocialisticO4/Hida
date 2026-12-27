package app.hida.vault.calculator

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.hida.vault.calculator.convert.CalcUnit
import app.hida.vault.calculator.convert.Converted
import app.hida.vault.calculator.convert.UnitCategory
import app.hida.vault.calculator.convert.convert
import app.hida.vault.calculator.convert.shown
import app.hida.vault.calculator.creals.CR
import app.hida.vault.calculator.engine.CalcKey
import app.hida.vault.calculator.engine.Evaluate
import app.hida.vault.calculator.engine.Formula
import app.hida.vault.calculator.engine.Outcome
import app.hida.vault.calculator.engine.ResultText
import app.hida.vault.calculator.engine.UnifiedReal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/** One finished calculation, as the history shows it and can put it back. */
internal class HistoryEntry(
    val id: Long,
    val formula: Formula,
    val formulaText: String,
    val value: UnifiedReal,
    val time: Long,
    /** The units, when it was made in the converter. */
    val conversion: Conversion? = null,
) {
    /** The upper line: the sum, or in the converter what it came to, "5 m". */
    val title: String by lazy { if (conversion == null) formulaText else "${ResultText(value, HISTORY_RESULT_CHARS).short} ${conversion.from.symbol}" }

    /** The short form for the list, at a generous width; the list's own text auto-sizes. */
    val resultText: String by lazy {
        if (conversion == null) ResultText(value, HISTORY_RESULT_CHARS).short else conversion.text(value)
    }
}

/** What an amount was converted between. */
internal class Conversion(val category: UnitCategory, val from: CalcUnit, val to: CalcUnit) {
    /** "16.4041994750656167979 ft": as many digits as the line after "=" has, where the display stops at ten. */
    fun text(value: UnifiedReal): String = try {
        when (val amount = convert(value, from, to)) {
            Converted.DividesByZero -> Evaluate.DIVIDE_BY_ZERO
            is Converted.Value -> {
                val number = if (to.money) shown(amount.value, money = true) else amount.value
                val line = ResultText(number, HISTORY_CONVERTED_CHARS)
                "${line.at(line.initialOffset).text} ${to.symbol}"
            }
        }
    } catch (e: ArithmeticException) {
        Evaluate.CANT_CALCULATE
    } catch (e: CR.PrecisionOverflowException) {
        Evaluate.VALUE_TOO_LARGE
    }
}

private const val HISTORY_CONVERTED_CHARS = 22
private const val HISTORY_RESULT_CHARS = 21
private const val MAX_HISTORY = 100

/**
 * What the calculator keeps for as long as the process lives: history and memory, like the real
 * app between visits. Never written to storage, so nothing typed here (a PIN included) survives
 * a restart, and an unlock attempt is never added (it is not a calculation: "=" on a bare number
 * does nothing in a calculator).
 */
internal object CalcSession {
    val history = mutableStateListOf<HistoryEntry>()
    var memory by mutableStateOf<UnifiedReal?>(null)
    // Degrees to begin with, as in the real app: the angle key then reads "Rad", the mode it switches to.
    var degrees by mutableStateOf(true)
    /** The converter's category, and the pair of units (by symbol) last used in each. */
    var category by mutableStateOf<UnitCategory?>(null)
    val pairs = mutableStateMapOf<UnitCategory, Pair<String, String>>()
    private var nextId = 0L
    fun newId(): Long = nextId++
}

internal enum class Phase { INPUT, RESULT, ERROR }

/** The three buttons above the keys: the standard keys, the scientific ones too, and unit conversion. */
internal enum class CalcMode { BASIC, SCIENTIFIC, CONVERT }

/**
 * The calculator's state: the formula, the live preview, the result after "=", INV and DEG/RAD,
 * and the evaluations that run off the main thread. Follows ExactCalculator's state machine:
 * after a result, an operator or suffix continues from it and anything else starts afresh.
 */
@Stable
internal class CalcController(private val scope: CoroutineScope) {
    private var formula = Formula()
    /** What stands on the other display while this one is in use: the converter has an amount of its own. */
    private var aside = Entry(Formula(), Phase.INPUT, null, null)

    var formulaText by mutableStateOf("")
        private set
    var phase by mutableStateOf(Phase.INPUT)
        private set
    /** The live result while typing; null when there is nothing worth showing. */
    var preview by mutableStateOf<UnifiedReal?>(null)
        private set
    /** The result after "=". */
    var result by mutableStateOf<UnifiedReal?>(null)
        private set
    /** The error after "=", in the result line. */
    var error by mutableStateOf<String?>(null)
        private set
    var inverse by mutableStateOf(false)
    val degrees: Boolean get() = CalcSession.degrees
    /** True while "=" is being worked out. */
    var evaluating by mutableStateOf(false)
        private set

    /** Always the basic keys to begin with, where "=" also tries a PIN. */
    var mode by mutableStateOf(CalcMode.BASIC)
        private set
    /** What the typed amount comes to in the converter's lower unit; null when there is none. */
    var converted by mutableStateOf<Converted?>(null)
        private set
    private var units: Conversion? = null
    private var convertJob: Job? = null

    private var previewJob: Job? = null
    private var equalsJob: Job? = null

    /** The digits typed, when the formula is exactly one whole number: an unlock attempt. */
    fun digitsOnly(): String? = if (phase == Phase.INPUT) formula.digitsOnly() else null

    fun hasInterestingOps(): Boolean = formula.hasInterestingOps()

    // ───────── Modes ─────────

    fun pickMode(next: CalcMode) {
        if (mode == next) return
        cancelEquals()
        val swaps = (mode == CalcMode.CONVERT) != (next == CalcMode.CONVERT)
        mode = next
        if (!swaps) return
        val shown = Entry(formula, phase, result, error)
        formula = aside.formula
        phase = aside.phase
        result = aside.result
        error = aside.error
        aside = shown
        changed()
    }

    private class Entry(val formula: Formula, val phase: Phase, val result: UnifiedReal?, val error: String?)

    /** The converter's units, from the one typed in to the one shown under it. */
    fun convertBetween(from: CalcUnit, to: CalcUnit, category: UnitCategory) {
        if (units?.from === from && units?.to === to) return
        units = Conversion(category, from, to)
        updateConversion()
    }

    /**
     * Works out the converted amount in the background, a bare number included. Only while
     * converting: a number typed on the other pads can be a PIN and is left alone.
     */
    private fun updateConversion() {
        convertJob?.cancel()
        val units = units
        if (mode != CalcMode.CONVERT || units == null || phase == Phase.ERROR) {
            converted = null
            return
        }
        val answer = result
        val snapshot = formula.copy()
        val degrees = degrees
        convertJob = scope.launch {
            val amount = withTimeoutOrNull(PREVIEW_TIMEOUT_MS) {
                runInterruptible(Dispatchers.Default) {
                    val value = answer ?: (Evaluate.evaluate(snapshot, degrees) as? Outcome.Value)?.value
                    value?.let { conversionOf(it, units.from, units.to) }
                }
            }
            if (amount is Converted.Value) makeReady(amount.value)
            converted = amount
        }
    }

    private fun conversionOf(value: UnifiedReal, from: CalcUnit, to: CalcUnit): Converted? = try {
        when (val amount = convert(value, from, to)) {
            // Rounded here, off the main thread: working out the digits is what can take long or fail.
            is Converted.Value -> Converted.Value(shown(amount.value, to.money))
            Converted.DividesByZero -> amount
        }
    } catch (_: ArithmeticException) {
        null
    } catch (_: CR.PrecisionOverflowException) {
        null
    }

    // ───────── Keys ─────────

    fun key(key: CalcKey) {
        cancelEquals()
        when (phase) {
            Phase.ERROR -> {
                error = null
                phase = Phase.INPUT
            }
            Phase.RESULT -> {
                val value = result
                formula = Formula()
                // An operator or a suffix carries on from the answer; anything else starts afresh.
                if (value != null && continuesFromResult(key)) formula.appendValue(value, ResultText(value, HISTORY_RESULT_CHARS).short)
                result = null
                phase = Phase.INPUT
            }
            Phase.INPUT -> Unit
        }
        formula.add(key)
        changed()
    }

    /** The "( )" key: closes a bracket when one is open and something to close it on was typed. */
    fun parens() {
        val close = phase == Phase.INPUT && formula.openParens() > 0 && formula.endsWithOperand()
        key(if (close) CalcKey.RPAREN else CalcKey.LPAREN)
    }

    fun delete() {
        cancelEquals()
        when (phase) {
            // The answer goes; what was typed comes back to be edited.
            Phase.RESULT, Phase.ERROR -> {
                result = null
                error = null
                phase = Phase.INPUT
            }
            Phase.INPUT -> formula.delete()
        }
        changed()
    }

    fun clear() {
        cancelEquals()
        formula.clear()
        result = null
        error = null
        phase = Phase.INPUT
        changed()
    }

    fun toggleDegrees() {
        CalcSession.degrees = !CalcSession.degrees
        if (phase == Phase.RESULT) phase = Phase.INPUT.also { result = null }
        changed()
    }

    // ───────── Evaluation ─────────

    /**
     * "=": works the formula out in the background. Does nothing for a bare number, as the real
     * calculator does; the unlock check runs before this (see CalculatorScreen).
     */
    fun equals() {
        if (phase != Phase.INPUT || evaluating || !formula.hasInterestingOps()) return
        val snapshot = formula.copy()
        val text = formulaText
        val degrees = degrees
        val between = units.takeIf { mode == CalcMode.CONVERT }
        evaluating = true
        equalsJob = scope.launch {
            val outcome = withTimeoutOrNull(EQUALS_TIMEOUT_MS) {
                runInterruptible(Dispatchers.Default) { Evaluate.evaluate(snapshot, degrees) }
            }
            val entry = (outcome as? Outcome.Value)?.let { HistoryEntry(CalcSession.newId(), snapshot, text, it.value, System.currentTimeMillis(), between) }
            if (entry != null) makeReady(entry.value, entry)
            evaluating = false
            when (outcome) {
                is Outcome.Value -> {
                    previewJob?.cancel()
                    preview = null
                    result = outcome.value
                    phase = Phase.RESULT
                    if (entry != null) CalcSession.history.add(entry)
                    while (CalcSession.history.size > MAX_HISTORY) CalcSession.history.removeAt(0)
                }
                is Outcome.Error -> {
                    error = outcome.message
                    phase = Phase.ERROR
                }
                null -> {
                    error = "Can't calculate"
                    phase = Phase.ERROR
                }
            }
            updateConversion()
        }
    }

    // ───────── Digits for the display ─────────

    /** Lines whose digits are worked out, newest first, and the widths (in digits) lines were asked for in. */
    private var ready = emptyList<ResultText>()
    private var widths = emptySet<Int>()

    /** The text of a line [maxChars] digits wide showing [value]; made here only if it isn't ready. */
    fun lineOf(value: UnifiedReal, maxChars: Int): ResultText {
        ready.firstOrNull { it.value === value && it.maxChars == maxChars }?.let { return it }
        widths = (widths + maxChars).toList().takeLast(MAX_WIDTHS).toSet()
        return ResultText(value, maxChars)
    }

    /**
     * Works out the digits a line will show and read aloud, away from the screen's own thread, before
     * the value is shown. One that takes too long is left for the line to do.
     */
    private suspend fun makeReady(value: UnifiedReal, entry: HistoryEntry? = null) {
        val asked = widths
        val lines = withTimeoutOrNull(READY_TIMEOUT_MS) {
            runInterruptible(Dispatchers.Default) {
                entry?.run { title; resultText }
                asked.map { width -> ResultText(value, width).also { it.at(it.initialOffset); it.fullText() } }
            }
        } ?: return
        ready = (lines + ready).take(MAX_READY)
    }

    private fun changed() {
        formulaText = formula.text
        updateConversion()
        previewJob?.cancel()
        if (phase != Phase.INPUT || !formula.hasInterestingOps()) {
            preview = null
            return
        }
        val snapshot = formula.copy()
        val degrees = degrees
        previewJob = scope.launch {
            val outcome = withTimeoutOrNull(PREVIEW_TIMEOUT_MS) {
                runInterruptible(Dispatchers.Default) { Evaluate.evaluate(snapshot, degrees) }
            }
            val value = (outcome as? Outcome.Value)?.value
            if (value != null) makeReady(value)
            preview = value
        }
    }

    /** Gives up any sum still being worked out: the calculator has left the screen. */
    fun stop() {
        previewJob?.cancel()
        equalsJob?.cancel()
        convertJob?.cancel()
    }

    private fun cancelEquals() {
        equalsJob?.cancel()
        evaluating = false
    }

    private fun continuesFromResult(key: CalcKey): Boolean = when (key) {
        CalcKey.ADD, CalcKey.SUB, CalcKey.MUL, CalcKey.DIV, CalcKey.POWER,
        CalcKey.PERCENT, CalcKey.FACTORIAL, CalcKey.SQUARE -> true
        else -> false
    }

    // ───────── History, memory, clipboard ─────────

    /** Puts a past calculation back to be edited, with its live result. */
    fun restore(entry: HistoryEntry) {
        cancelEquals()
        formula = entry.formula.copy()
        result = null
        error = null
        phase = Phase.INPUT
        changed()
    }

    /** The value the result line shows now: the answer after "=", else the live preview. */
    fun shownValue(): UnifiedReal? = result ?: preview

    fun memoryStore(value: UnifiedReal) {
        CalcSession.memory = value
    }

    fun memoryAdd(value: UnifiedReal) {
        CalcSession.memory = CalcSession.memory?.add(value) ?: value
    }

    fun memorySubtract(value: UnifiedReal) {
        CalcSession.memory = CalcSession.memory?.subtract(value) ?: value.negate()
    }

    fun memoryRecall() {
        val value = CalcSession.memory ?: return
        insertValue(value)
    }

    private fun insertValue(value: UnifiedReal) {
        cancelEquals()
        if (phase != Phase.INPUT) {
            formula = Formula()
            result = null
            error = null
            phase = Phase.INPUT
        }
        formula.appendValue(value, ResultText(value, HISTORY_RESULT_CHARS).short)
        changed()
    }

    /** Pastes text; false when it is not something the calculator can read. */
    fun paste(text: String): Boolean {
        cancelEquals()
        if (phase != Phase.INPUT) {
            formula = Formula()
            result = null
            error = null
            phase = Phase.INPUT
        }
        val ok = formula.appendText(text.trim())
        changed()
        return ok
    }

    fun clearHistoryAndMemory() {
        CalcSession.history.clear()
        CalcSession.memory = null
    }

    companion object {
        const val PREVIEW_TIMEOUT_MS = 2_000L
        private const val READY_TIMEOUT_MS = 300L
        private const val MAX_WIDTHS = 4
        private const val MAX_READY = 8
        const val EQUALS_TIMEOUT_MS = 3_500L
    }
}
