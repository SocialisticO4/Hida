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

// Ported to Kotlin for Hida (2026). Changes: Evaluator's digit cache and precision logic plus CalculatorResult.java's positioning and formatting (Copyright (C) 2016 The Android Open Source Project, same licence), synchronous, one character per digit width, no digit grouping.

package app.hida.vault.calculator.engine

import app.hida.vault.calculator.creals.CR
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * One rendering of a result line: [text] as shown, and the index of its "E" ([exponentStart],
 * or -1 when there is no exponent).
 */
data class Shown(val text: String, val exponentStart: Int)

/**
 * The result-line text for [value] in a display [maxChars] digit-widths wide: the digit cache and
 * precision logic of Evaluator (getString, getPreferredPrec, getLsdOffset, getMsdIndexOf,
 * unflipZeroes) plus CalculatorResult's scrolling and formatting (initPositions, formatResult,
 * getFullCopyText), with one character standing for one digit width.
 *
 * Offsets count digits relative to the decimal point, as in ExactCalculator: the offset of the
 * rightmost digit shown, 1 = tenths, 0 = up to the point, -1 = units, -2 = tens. Scrolling to the
 * right means a larger offset.
 *
 * Hida shows no digit grouping, so [decimalCredit] and [noEllipsisCredit] (CalculatorResult's
 * widths of a point and of the absent ellipsis, as fractions of a digit) only matter if they are 1
 * or more; the defaults never change a result. The live preview of Google Calculator is 30 digit
 * widths wide, the result line after "=" 21, a history entry 18 (see [short]).
 *
 * Digits are computed when needed, blocking, and kept (the cache grows like Evaluator's);
 * computing digits honours thread interruption. All public members are thread-safe.
 */
class ResultText(
    val value: UnifiedReal,
    val maxChars: Int,
    decimalCredit: Float = DEFAULT_DECIMAL_CREDIT,
    noEllipsisCredit: Float = DEFAULT_NO_ELLIPSIS_CREDIT,
) {
    private val mDecimalCredit = decimalCredit
    private val mNoEllipsisCredit = noEllipsisCredit

    // Fraction of digit width saved by avoiding scientific notation. CalculatorResult measures it
    // separately; it equals the no-ellipsis credit whenever an ellipsis is no wider than a minus.
    private val mNoExponentCredit = noEllipsisCredit

    // ── Evaluator's cache for this value ──
    // We cache the best known decimal result in mResultString.  It is computed to exactly
    // mResultStringOffset, which is always > 0.
    private var mResultString: String
    private var mResultStringOffset: Int

    // Position of most significant digit in current cached result, if determined.  This is just
    // the index in mResultString holding the msd.
    private var mMsdIndex: Int = INVALID_MSD

    // ── CalculatorResult's state; positions are digit offsets (one character per digit) ──
    private var mScrollable = false // A scrollable result is currently displayed.
    private var mCurrentPos = 0 // Position of right of display relative to decimal point.
    private var mMinPos = 0 // Minimum position to avoid unnecessary blanks on the left.
    private var mMaxPos = 0 // Maximum position before we start displaying the infinite
    // sequence of trailing zeroes on the right.
    private var mWholeLen = 0 // Length of the whole part of current result.
    private var mMaxCharOffset = 0 // Character offset from decimal point of rightmost digit
    // that should be displayed, plus the length of any exponent
    // needed to display that digit.
    // Limited to MAX_RIGHT_SCROLL. Often the same as:
    private var mLsdOffset = 0 // Position of least-significant digit in result
    private var mLastDisplayedOffset = 0 // Offset of last digit actually displayed after adding
    // exponent.
    private var mLastText: String? = null // The text most recently returned by at().
    private var mWholePartFits = false // Scientific notation not needed for initial display.
    private var mAppendExponent = false
    // The result fits entirely in the display, even with an exponent,
    // but not with grouping separators. Since the result is not
    // scrollable, and we do not add the exponent to max. scroll position,
    // append an exponent insteadd of replacing trailing digits.

    /** The offset shown first (CalculatorResult's initial position). */
    val initialOffset: Int

    /** The smallest offset [at] scrolls to. */
    val minOffset: Int
        get() = mMinPos

    /** The largest offset [at] scrolls to; Int.MAX_VALUE when the digits never end. */
    val maxOffset: Int
        get() = if (mMaxPos >= MAX_RIGHT_SCROLL) Int.MAX_VALUE else mMaxPos

    /** True when the value has a finite decimal expansion that is known completely. */
    val exact: Boolean

    init {
        // AsyncEvaluator.doInBackground
        var (initResult, precOffset) = initialDigits(value)
        val msd = getMsdIndexOf(initResult)
        val lsdOffset = getLsdOffset(value, initResult, initResult.indexOf('.'))
        val initDisplayOffset = getPreferredPrec(initResult, msd, lsdOffset)
        val newPrecOffset = initDisplayOffset + EXTRA_DIGITS
        if (newPrecOffset > precOffset) {
            precOffset = newPrecOffset
            initResult = value.toStringTruncated(precOffset)
        }
        // AsyncEvaluator.onPostExecute
        mResultString = initResult
        mResultStringOffset = precOffset
        val dotIndex = mResultString.indexOf('.')
        val truncatedWholePart = mResultString.substring(0, dotIndex)
        var initPrecOffset = initDisplayOffset
        mMsdIndex = getMsdIndexOf(mResultString)
        val leastDigOffset = getLsdOffset(value, mResultString, dotIndex)
        val newInitPrecOffset = getPreferredPrec(mResultString, mMsdIndex, leastDigOffset)
        if (newInitPrecOffset < initPrecOffset) {
            initPrecOffset = newInitPrecOffset
        }
        // CalculatorResult.onEvaluate
        initPositions(initPrecOffset, mMsdIndex, leastDigOffset, truncatedWholePart)
        initialOffset = mCurrentPos
        exact = mLsdOffset != Int.MAX_VALUE
    }

    /**
     * The text with the display scrolled to [offset] (clamped to [minOffset]..[maxOffset]; a
     * result that is not scrollable always shows [initialOffset]). Blocks while digits are
     * computed, so scroll far into a never-ending result off the main thread.
     */
    @Synchronized
    fun at(offset: Int): Shown {
        if (maxChars < 4) {
            // Display currently too small to display a reasonable result. Punt to avoid crash.
            return Shown("", -1)
        }
        if (mScrollable) {
            mCurrentPos = offset.coerceIn(mMinPos, mMaxPos)
        }
        return try {
            val (shown, lastDisplayedOffset) = render(mCurrentPos)
            mLastDisplayedOffset = lastDisplayedOffset
            mLastText = shown.text
            shown
        } catch (e: ArithmeticException) {
            // Extremely rare: a domain error found only while computing more digits.
            Shown(Evaluate.messageFor(e), -1)
        } catch (e: CR.PrecisionOverflowException) {
            Shown(Evaluate.VALUE_TOO_LARGE, -1)
        }
    }

    /**
     * The value as a history entry shows it: the result line of an 18-digit-wide display at its
     * initial position ("9.99998998000002E23"), whatever [maxChars] is.
     * (Hida: chosen to match Google Calculator's history, not Evaluator.getShortString, whose
     * abbreviations end in "…".)
     */
    val short: String by lazy {
        if (maxChars == HISTORY_CHARS) {
            renderSafely(initialOffset)
        } else {
            val history = ResultText(value, HISTORY_CHARS, mDecimalCredit, mNoEllipsisCredit)
            history.renderSafely(history.initialOffset)
        }
    }

    /**
     * Evaluator.getShortString: an abbreviation of at most about 8 characters ("0.33333…",
     * "9.999…E23"), for embedding a value in a formula. Not internationalized; no grouping.
     */
    val abbreviated: String by lazy {
        synchronized(this) {
            val dotIndex = mResultString.indexOf('.')
            getShortString(
                mResultString, getMsdIndexOf(mResultString),
                getLsdOffset(value, mResultString, dotIndex)
            )
        }
    }

    /**
     * What Copy puts on the clipboard (CalculatorResult.getFullCopyText): the whole result up to
     * the digits currently shown (the last [at] call, or the initial position), or the exact
     * value when that takes at most 100 more digits.
     */
    @Synchronized
    fun fullText(): String {
        if (mLastText == null) {
            at(mCurrentPos)
        }
        return getFullCopyText()
    }

    // ───── Rendering (CalculatorResult) ─────

    private fun renderSafely(pos: Int): String = synchronized(this) {
        if (maxChars < 4) return@synchronized ""
        try {
            render(pos).first.text
        } catch (e: ArithmeticException) {
            Evaluate.messageFor(e)
        } catch (e: CR.PrecisionOverflowException) {
            Evaluate.VALUE_TOO_LARGE
        }
    }

    /** CalculatorResult.redisplay, returning the text instead of showing it. */
    private fun render(pos: Int): Pair<Shown, Int> {
        val currentCharOffset = pos
        val lastDisplayedOffset = IntArray(1)
        var result = getFormattedResult(
            currentCharOffset, maxChars, lastDisplayedOffset,
            mAppendExponent /* forcePrecision; preserve entire result */,
            !mWholePartFits && currentCharOffset == mMinPos /* forceSciNotation */,
            mWholePartFits /* insertCommas */
        )
        val expIndex = result.indexOf('E')
        result = translateResult(result)
        return Shown(result, expIndex) to lastDisplayedOffset[0]
    }

    /**
     * Set up scroll bounds (mMinPos, mMaxPos, etc.) and determine whether the result is
     * scrollable, based on the supplied information about the result.
     * This is unfortunately complicated because we need to predict whether trailing digits
     * will eventually be replaced by an exponent.
     * Just appending the exponent during formatting would be simpler, but would produce
     * jumpier results during transitions.
     */
    private fun initPositions(
        initPrecOffset: Int,
        msdIndex0: Int,
        lsdOffset: Int,
        truncatedWholePart: String,
    ) {
        var msdIndex = msdIndex0
        mWholeLen = truncatedWholePart.length
        // Allow a tiny amount of slop for associativity/rounding differences in length
        // calculation.  If getPreferredPrec() decided it should fit, we want to make it fit, too.
        // We reserved one extra pixel, so the extra length is OK.
        val nSeparatorChars = ceil(
            separatorChars(truncatedWholePart, truncatedWholePart.length) -
                mNoEllipsisCredit - 0.0001f
        ).toInt()
        mWholePartFits = mWholeLen + nSeparatorChars <= maxChars
        mLsdOffset = lsdOffset
        mAppendExponent = false
        // Prevent scrolling past initial position, which is calculated to show leading digits.
        mMinPos = initPrecOffset
        mCurrentPos = mMinPos
        if (msdIndex == INVALID_MSD) {
            // Possible zero value
            if (lsdOffset == Int.MIN_VALUE) {
                // Definite zero value.
                mMaxPos = mMinPos
                mMaxCharOffset = mMaxPos
                mScrollable = false
            } else {
                // May be very small nonzero value.  Allow user to find out.
                mMaxPos = MAX_RIGHT_SCROLL
                mMaxCharOffset = MAX_RIGHT_SCROLL
                mMinPos -= 1 // Allow for future minus sign.
                mScrollable = true
            }
            return
        }
        val negative = if (truncatedWholePart[0] == '-') 1 else 0
        if (msdIndex > mWholeLen && msdIndex <= mWholeLen + 3) {
            // Avoid tiny negative exponent; pretend msdIndex is just to the right of decimal point.
            msdIndex = mWholeLen - 1
        }
        // Set to position of leftmost significant digit relative to dec. point. Usually negative.
        var minCharOffset = msdIndex - mWholeLen
        if (minCharOffset > -1 && minCharOffset < MAX_LEADING_ZEROES + 2) {
            // Small number of leading zeroes, avoid scientific notation.
            minCharOffset = -1
        }
        if (lsdOffset < MAX_RIGHT_SCROLL) {
            mMaxCharOffset = lsdOffset
            if (mMaxCharOffset < -1 && mMaxCharOffset > -(MAX_TRAILING_ZEROES + 2)) {
                mMaxCharOffset = -1
            }
            // lsdOffset is positive or negative, never 0.
            var currentExpLen = 0 // Length of required standard scientific notation exponent.
            if (mMaxCharOffset < -1) {
                currentExpLen = expLen(-minCharOffset - 1)
            } else if (minCharOffset > -1 || mMaxCharOffset >= maxChars) {
                // Number is either entirely to the right of decimal point, or decimal point is
                // not visible when scrolled to the right.
                currentExpLen = expLen(-minCharOffset)
            }
            // Exponent length does not included added decimal point.  But whenever we add a
            // decimal point, we allow an extra character (SCI_NOTATION_EXTRA).
            val separatorLength = if (mWholePartFits && minCharOffset < -3) nSeparatorChars else 0
            mScrollable = (mMaxCharOffset + currentExpLen + separatorLength - minCharOffset +
                negative >= maxChars)
            // Now adjust mMaxCharOffset for any required exponent.
            val newMaxCharOffset: Int
            if (currentExpLen > 0) {
                newMaxCharOffset = if (mScrollable) {
                    // We'll use exponent corresponding to leastDigPos when scrolled to right.
                    mMaxCharOffset + expLen(-lsdOffset)
                } else {
                    mMaxCharOffset + currentExpLen
                }
                if (mMaxCharOffset <= -1 && newMaxCharOffset > -1) {
                    // Very unlikely; just drop exponent.
                    mMaxCharOffset = -1
                } else {
                    mMaxCharOffset = min(newMaxCharOffset, MAX_RIGHT_SCROLL)
                }
                mMaxPos = min(mMaxCharOffset, MAX_RIGHT_SCROLL)
            } else if (!mWholePartFits && !mScrollable) {
                // Corner case in which entire number fits, but not with grouping separators.  We
                // will use an exponent in un-scrolled position, which may hide digits.  Scrolling
                // by one character will remove the exponent and reveal the last digits.  Note
                // that in the forced scientific notation case, the exponent length is not
                // factored into mMaxCharOffset, since we do not want such an increase to impact
                // scrolling behavior.  In the unscrollable case, we thus have to append the
                // exponent at the end using the forcePrecision argument to formatResult, in order
                // to ensure that we get the entire result.
                mScrollable = (mMaxCharOffset + expLen(-minCharOffset - 1) - minCharOffset +
                    negative >= maxChars)
                if (mScrollable) {
                    mMaxPos = mMinPos + 1
                    // Single character scroll will remove exponent and show remaining piece.
                } else {
                    mMaxPos = mMinPos
                    mAppendExponent = true
                }
            } else {
                mMaxPos = min(mMaxCharOffset, MAX_RIGHT_SCROLL)
            }
            if (!mScrollable) {
                // Position the number consistently with our assumptions to make sure it
                // actually fits.
                mCurrentPos = mMaxPos
            }
        } else {
            mMaxPos = MAX_RIGHT_SCROLL
            mMaxCharOffset = MAX_RIGHT_SCROLL
            mScrollable = true
        }
    }

    // Hida shows no digit grouping, so separators take no room (CalculatorResult.separatorChars).
    @Suppress("UNUSED_PARAMETER")
    private fun separatorChars(s: String, len: Int): Float = 0f

    /**
     * Format a result returned by getString() into a single line containing ellipses
     * (if appropriate) and an exponent (if appropriate).
     * We add two distinct kinds of exponents:
     * (1) If the final result contains the leading digit we use standard scientific notation.
     * (2) If not, we add an exponent corresponding to an interpretation of the final result as
     *     an integer.
     * We add an ellipsis on the left if the result was truncated.
     * We add ellipses and exponents in a way that leaves most digits in the position they
     * would have been in had we not done so. This minimizes jumps as a result of scrolling.
     * Result is NOT internationalized, uses "E" for exponent.
     * @param precOffset The value that was passed to getString. Identifies the significance of
     *            the rightmost digit. A value of 1 means the rightmost digits corresponds to tenths.
     * @param maxDigs The maximum number of characters in the result
     * @param truncated The in parameter was already truncated, beyond possibly removing the
     *            minus sign.
     * @param negative The in parameter represents a negative result. (Minus sign may be removed
     *            without setting truncated.)
     * @param lastDisplayedOffset  If not null, we set lastDisplayedOffset[0] to the offset of
     *            the last digit actually appearing in the display.
     * @param forcePrecision If true, we make sure that the last displayed digit corresponds to
     *            precOffset, and allow maxDigs to be exceeded in adding the exponent and commas.
     * @param forceSciNotation Force scientific notation. May be set because we don't have
     *            space for grouping separators, but whole number otherwise fits.
     * @param insertCommas In ExactCalculator, insert digit separators; Hida inserts none but
     *            keeps this path, which also trims the number on the left to fit.
     */
    private fun formatResult(
        input: String,
        precOffset: Int,
        maxDigs: Int,
        truncated: Boolean,
        negative: Boolean,
        lastDisplayedOffset: IntArray?,
        forcePrecision: Boolean,
        forceSciNotation: Boolean,
        insertCommas: Boolean,
    ): String {
        val minusSpace = if (negative) 1 else 0
        val msdIndex = if (truncated) -1 else getNaiveMsdIndexOf(input) // INVALID_MSD is OK.
        var result = input
        var needEllipsis = false
        if (truncated || (negative && result[0] != '-')) {
            needEllipsis = true
            result = ELLIPSIS + result.substring(1, result.length)
            // Ellipsis may be removed again in the type(1) scientific notation case.
        }
        val decIndex = result.indexOf('.')
        if (lastDisplayedOffset != null) {
            lastDisplayedOffset[0] = precOffset
        }
        if (forceSciNotation || (decIndex == -1 || msdIndex != INVALID_MSD &&
                msdIndex - decIndex > MAX_LEADING_ZEROES + 1) && precOffset != -1
        ) {
            // Either:
            // 1) No decimal point displayed, and it's not just to the right of the last digit, or
            // 2) we are at the front of a number whos integral part is too large to allow
            // comma insertion, or
            // 3) we should suppress leading zeroes.
            // Add an exponent to let the user track which digits are currently displayed.
            // Start with type (2) exponent if we dropped no digits. -1 accounts for decimal point.
            // We currently never show digit separators together with an exponent.
            val initExponent = if (precOffset > 0) -precOffset else -precOffset - 1
            var exponent = initExponent
            var hasPoint = false
            if (!truncated && msdIndex < maxDigs - 1 &&
                result.length - msdIndex + 1 + minusSpace <= maxDigs + SCI_NOTATION_EXTRA
            ) {
                // Type (1) exponent computation and transformation:
                // Leading digit is in display window. Use standard calculator scientific notation
                // with one digit to the left of the decimal point. Insert decimal point and
                // delete leading zeroes.
                // We try to keep leading digits roughly in position, and never
                // lengthen the result by more than SCI_NOTATION_EXTRA.
                if (decIndex > msdIndex) {
                    // In the forceSciNotation, we can have a decimal point in the relevant digit
                    // range. Remove it.
                    result = result.substring(0, decIndex) +
                        result.substring(decIndex + 1, result.length)
                    // msdIndex and precOffset unaffected.
                }
                val resLen = result.length
                val fraction = result.substring(msdIndex + 1, resLen)
                result = (if (negative) "-" else "") + result.substring(msdIndex, msdIndex + 1) +
                    "." + fraction
                // Original exp was correct for decimal point at right of fraction.
                // Adjust by length of fraction.
                exponent = initExponent + resLen - msdIndex - 1
                hasPoint = true
            }
            // Exponent can't be zero.
            // Actually add the exponent of either type:
            if (!forcePrecision) {
                var dropDigits: Int // Digits to drop to make room for exponent.
                if (hasPoint) {
                    // Type (1) exponent.
                    // Drop digits even if there is room. Otherwise the scrolling gets jumpy.
                    dropDigits = expLen(exponent)
                    if (dropDigits >= result.length - 1) {
                        // Jumpy is better than no mantissa.  Probably impossible anyway.
                        dropDigits = max(result.length - 2, 0)
                    }
                } else {
                    // Type (2) exponent.
                    // Exponent depends on the number of digits we drop, which depends on
                    // exponent ...
                    dropDigits = 2
                    while (expLen(initExponent + dropDigits) > dropDigits) {
                        ++dropDigits
                    }
                    exponent = initExponent + dropDigits
                    if (precOffset - dropDigits > mLsdOffset) {
                        // This can happen if e.g. result = 10^40 + 10^10
                        // It turns out we would otherwise display ...10e9 because it takes
                        // the same amount of space as ...1e10 but shows one more digit.
                        // But we don't want to display a trailing zero, even if it's free.
                        ++dropDigits
                        ++exponent
                    }
                }
                if (dropDigits >= result.length - 1) {
                    // Display too small to show meaningful result.
                    return ELLIPSIS + "E" + ELLIPSIS
                }
                result = result.substring(0, result.length - dropDigits)
                if (lastDisplayedOffset != null) {
                    lastDisplayedOffset[0] -= dropDigits
                }
            }
            result = result + "E" + exponent.toString()
        } else if (insertCommas) {
            // Truncate on left to fit. (ExactCalculator first added commas to the whole number
            // section, counting them as a fractional digit; Hida shows none.)
            val wholeStart = if (needEllipsis) 1 else 0
            var origLength = result.length
            val nCommaChars: Float = if (decIndex != -1) {
                separatorChars(result, decIndex)
            } else {
                separatorChars(result, origLength)
            }
            // StringUtils.addCommas(result, wholeStart, ...) returns the text from wholeStart.
            result = result.substring(wholeStart)
            if (needEllipsis) {
                origLength -= 1 // Exclude ellipsis.
            }
            val len = origLength + nCommaChars
            var deletedChars = 0
            val effectiveLen = len - (if (decIndex == -1) 0f else mDecimalCredit)
            val ellipsisAdjustment = if (needEllipsis) mNoExponentCredit else mNoEllipsisCredit
            // As above, we allow for a tiny amount of extra length here, for consistency with
            // getPreferredPrec().
            if (effectiveLen - ellipsisAdjustment > (maxDigs - wholeStart).toFloat() + 0.0001f &&
                !forcePrecision
            ) {
                var deletedWidth = 0.0f
                while (effectiveLen - mNoExponentCredit - deletedWidth >
                    (maxDigs - 1 /* for ellipsis */).toFloat()
                ) {
                    deletedWidth += 1.0f // A separator would count as its width ratio.
                    deletedChars++
                }
            }
            if (deletedChars > 0) {
                result = ELLIPSIS + result.substring(deletedChars, result.length)
            } else if (needEllipsis) {
                result = ELLIPSIS + result
            }
        }
        return result
    }

    /**
     * Get formatted, but not internationalized, result.
     * @param precOffset requested position (1 = tenths) of last included digit
     * @param maxSize maximum number of characters (more or less) in result
     * @param lastDisplayedOffset zeroth entry is set to actual offset of last included digit,
     *                            after adjusting for exponent, etc.  May be null.
     * @param forcePrecision Ensure that last included digit is at pos, at the expense
     *                       of treating maxSize as a soft limit.
     * @param forceSciNotation Force scientific notation, even if not required by maxSize.
     * @param insertCommas Insert commas as digit separators.
     */
    private fun getFormattedResult(
        precOffset: Int,
        maxSize: Int,
        lastDisplayedOffset: IntArray?,
        forcePrecision: Boolean,
        forceSciNotation: Boolean,
        insertCommas: Boolean,
    ): String {
        val truncated = BooleanArray(1)
        val negative = BooleanArray(1)
        val requestedPrecOffset = intArrayOf(precOffset)
        val rawResult = getString(requestedPrecOffset, mMaxCharOffset, maxSize, truncated, negative)
        return formatResult(
            rawResult, requestedPrecOffset[0], maxSize, truncated[0], negative[0],
            lastDisplayedOffset, forcePrecision, forceSciNotation, insertCommas
        )
    }

    /**
     * Return entire result (within reason) up to current displayed precision.
     */
    private fun getFullText(): String {
        if (!mScrollable) return mLastText ?: ""
        return translateResult(
            getFormattedResult(
                mLastDisplayedOffset, MAX_COPY_SIZE,
                null, true /* forcePrecision */, false /* forceSciNotation */, false
            )
        )
    }

    /**
     * Did the above produce a correct result?
     */
    private fun fullTextIsExact(): Boolean {
        return !mScrollable || (mMaxPos == mCurrentPos && mMaxCharOffset != MAX_RIGHT_SCROLL)
    }

    /**
     * Get entire result up to current displayed precision, or up to MAX_COPY_EXTRA additional
     * digits, if it will lead to an exact result.
     */
    private fun getFullCopyText(): String {
        if (mLsdOffset == Int.MAX_VALUE ||
            fullTextIsExact() ||
            mWholeLen > MAX_RECOMPUTE_DIGITS ||
            mWholeLen + mLsdOffset > MAX_RECOMPUTE_DIGITS ||
            mLsdOffset - mLastDisplayedOffset > MAX_COPY_EXTRA
        ) {
            return getFullText()
        }
        // It's reasonable to compute and copy the exact result instead.
        var fractionLsdOffset = max(0, mLsdOffset)
        var rawResult = value.toStringTruncated(fractionLsdOffset)
        if (mLsdOffset <= -1) {
            // Result has trailing decimal point. Remove it.
            rawResult = rawResult.substring(0, rawResult.length - 1)
            fractionLsdOffset = -1
        }
        val formattedResult = formatResult(
            rawResult, fractionLsdOffset, MAX_COPY_SIZE,
            false, rawResult[0] == '-', null, true /* forcePrecision */,
            false /* forceSciNotation */, false /* insertCommas */
        )
        return translateResult(formattedResult)
    }

    // ───── Digits (Evaluator) ─────

    /**
     * Return result to precOffset[0] digits to the right of the decimal point.
     * PrecOffset[0] is updated if the original value is out of range.  No exponent or other
     * indication of precision is added.  Digits are computed first if the cache does not
     * already hold them, with EXTRA_DIGITS more beyond them, so (unlike the asynchronous
     * original) the result never contains placeholder blanks.
     * PrecOffset[0] may be negative to only retrieve digits to the left of the decimal point.
     * (precOffset[0] = 0 means we include the decimal point, but nothing to the right.
     * precOffset[0] = -1 means we drop the decimal point and start at the ones position.
     * This essentially just returns a substring of the full result; a leading minus sign or
     * leading digits can be dropped.
     * Result uses US conventions; is NOT internationalized.
     *
     * @param precOffset Zeroth element indicates desired and actual precision
     * @param maxPrecOffset Maximum adjusted precOffset[0]
     * @param maxDigs Maximum length of result
     * @param truncated Zeroth element is set if leading nonzero digits were dropped
     * @param negative Zeroth element is set of the result is negative.
     */
    private fun getString(
        precOffset: IntArray,
        maxPrecOffset: Int,
        maxDigs: Int,
        truncated: BooleanArray,
        negative: BooleanArray,
    ): String {
        var currentPrecOffset = precOffset[0]
        // Make sure we get a complete answer. (Hida: digits beyond maxPrecOffset are never shown,
        // so they are not requested.)
        ensureCachePrec(
            min(currentPrecOffset, maxPrecOffset) + EXTRA_DIGITS +
                mResultString.length / EXTRA_DIVISOR
        )
        // Compute an appropriate substring of mResultString.  Pad if necessary.
        val len = mResultString.length
        val myNegative = mResultString[0] == '-'
        negative[0] = myNegative
        // Don't scroll left past leftmost digits in mResultString unless that still leaves an
        // integer.
        var integralDigits = len - mResultStringOffset
        // includes 1 for dec. pt
        if (myNegative) {
            --integralDigits
        }
        val minPrecOffset = min(MIN_DISPLAYED_DIGS - integralDigits, -1)
        currentPrecOffset = min(max(currentPrecOffset, minPrecOffset), maxPrecOffset)
        precOffset[0] = currentPrecOffset
        var extraDigs = mResultStringOffset - currentPrecOffset // trailing digits to drop
        var deficit = 0 // The number of digits we're short
        if (extraDigs < 0) {
            extraDigs = 0
            deficit = min(currentPrecOffset - mResultStringOffset, maxDigs)
        }
        val endIndex = len - extraDigs
        if (endIndex < 1) {
            return " "
        }
        val startIndex = max(endIndex + deficit - maxDigs, 0)
        truncated[0] = (startIndex > getMsdIndex())
        var result = mResultString.substring(startIndex, endIndex)
        if (deficit > 0) {
            result += " ".repeat(deficit)
            // Blank character is replaced during translation.
        }
        return result
    }

    /**
     * If necessary, compute digits to precOffset (Evaluator.ensureCachePrec, synchronously):
     * then PRECOMPUTE_DIGITS + 1/PRECOMPUTE_DIVISOR more, to minimize reevaluation.
     */
    private fun ensureCachePrec(precOffset: Int) {
        if (mResultStringOffset >= precOffset) return
        var req = precOffset + PRECOMPUTE_DIGITS
        req += req / PRECOMPUTE_DIVISOR
        val newString = value.toStringTruncated(req)
        mResultString = unflipZeroes(mResultString, mResultStringOffset, newString, req)
        mResultStringOffset = req
    }

    /**
     * Return most significant digit index for the result.
     * Returns an index in the result character array.  Return INVALID_MSD if the current result
     * is too close to zero to determine the result.
     * Result is almost consistent through reevaluations: It may increase by one, once.
     */
    private fun getMsdIndex(): Int {
        if (mMsdIndex != INVALID_MSD) {
            // 0.100000... can change to 0.0999999...  We may have to correct once by one digit.
            if (mResultString[mMsdIndex] == '0') {
                mMsdIndex++
            }
            return mMsdIndex
        }
        if (value.definitelyZero()) {
            return INVALID_MSD // None exists
        }
        mMsdIndex = getMsdIndexOf(mResultString)
        return mMsdIndex
    }

    /**
     * Retrieve the preferred precision "offset" for the currently displayed result.
     * @param cache Current approximation as string.
     * @param msd0 Position of most significant digit in result.  Index in cache.
     *            Can be INVALID_MSD if we haven't found it yet.
     * @param lastDigitOffset0 Position of least significant digit (1 = tenths digit)
     *                  or Integer.MAX_VALUE.
     */
    private fun getPreferredPrec(cache: String, msd0: Int, lastDigitOffset0: Int): Int {
        var msd = msd0
        var lastDigitOffset = lastDigitOffset0
        val lineLength = maxChars
        val wholeSize = cache.indexOf('.')
        val rawSepChars = separatorChars(cache, wholeSize)
        val rawSepCharsNoDecimal = rawSepChars - mNoEllipsisCredit
        val rawSepCharsWithDecimal = rawSepCharsNoDecimal - mDecimalCredit
        val sepCharsNoDecimal = ceil(max(rawSepCharsNoDecimal, 0.0f)).toInt()
        val sepCharsWithDecimal = ceil(max(rawSepCharsWithDecimal, 0.0f)).toInt()
        val negative = if (cache[0] == '-') 1 else 0
        // Don't display decimal point if result is an integer.
        if (lastDigitOffset == 0) {
            lastDigitOffset = -1
        }
        if (lastDigitOffset != Int.MAX_VALUE) {
            if (wholeSize <= lineLength - sepCharsNoDecimal && lastDigitOffset <= 0) {
                // Exact integer.  Prefer to display as integer, without decimal point.
                return -1
            }
            if (lastDigitOffset >= 0 &&
                wholeSize + lastDigitOffset + 1 /* decimal pt. */ <=
                lineLength - sepCharsWithDecimal
            ) {
                // Display full exact number without scientific notation.
                return lastDigitOffset
            }
        }
        if (msd > wholeSize && msd <= wholeSize + EXP_COST + 1) {
            // Display number without scientific notation.  Treat leading zero as msd.
            msd = wholeSize - 1
        }
        if (msd > QUICK_MAX_RESULT_BITS) {
            // Display a probable but uncertain 0 as "0.000000000", without exponent.  That's a
            // judgment call, but less likely to confuse naive users.  A more informative and
            // confusing option would be to use a large negative exponent.
            // Treat extremely large msd values as unknown to avoid slow computations.
            return lineLength - 2
        }
        // Return position corresponding to having msd at left, effectively presuming scientific
        // notation that preserves the left part of the result.
        // After adjustment for the space required by an exponent, evaluating to the resulting
        // precision should not overflow the display.
        var result = msd - wholeSize + lineLength - negative - 1
        if (wholeSize <= lineLength - sepCharsNoDecimal) {
            // Fits without scientific notation; will need space for separators.
            if (wholeSize < lineLength - sepCharsWithDecimal) {
                result -= sepCharsWithDecimal
            } else {
                result -= sepCharsNoDecimal
            }
        }
        return result
    }

    companion object {
        /** Width of a history entry's result, in digits (Google Calculator, observed). */
        const val HISTORY_CHARS = 18

        /** Default credits; with no digit grouping any value below 1 gives the same text. */
        const val DEFAULT_DECIMAL_CREDIT = 0.5f
        const val DEFAULT_NO_ELLIPSIS_CREDIT = 0.5f

        internal const val INVALID_MSD = Int.MAX_VALUE

        // The minimum number of extra digits we always try to compute to improve the chance of
        // producing a correctly-rounded-towards-zero result.  The extra digits can be displayed to
        // avoid generating placeholder digits, but should only be displayed briefly while computing.
        private const val EXTRA_DIGITS = 20

        // We adjust EXTRA_DIGITS by adding the length of the previous result divided by
        // EXTRA_DIVISOR.  This helps hide recompute latency when long results are requested;
        // We start the recomputation substantially before the need is likely to be visible.
        private const val EXTRA_DIVISOR = 5

        // In addition to insisting on extra digits (see above), we minimize reevaluation
        // frequency by precomputing an extra PRECOMPUTE_DIGITS
        // + <current_precision_offset>/PRECOMPUTE_DIVISOR digits, whenever we are forced to
        // reevaluate.  The last term is dropped if prec < 0.
        private const val PRECOMPUTE_DIGITS = 30
        private const val PRECOMPUTE_DIVISOR = 5

        // Initial evaluation precision.  Enough to guarantee that we can compute the short
        // representation, and that we rarely have to evaluate nonzero results to MAX_MSD_PREC_OFFSET.
        // It also helps if this is at least EXTRA_DIGITS + display width, so that we don't
        // immediately need a second evaluation.
        private const val INIT_PREC = 50

        // The largest number of digits to the right of the decimal point to which we will evaluate to
        // compute proper scientific notation for values close to zero.  Chosen to ensure that we
        // always to better than IEEE double precision at identifying nonzeros. And then some.
        // This is used only when we cannot a priori determine the most significant digit position, as
        // we always can if we have a rational representation.
        private const val MAX_MSD_PREC_OFFSET = 1100

        // If we can replace an exponent by this many leading zeroes, we do so.  Also used in
        // estimating exponent size for truncating short representation.
        private const val EXP_COST = 3

        /**
         * Maximum result bit length for unrequested, speculative evaluations.
         * Also used to bound evaluation precision for small non-zero fractions.
         */
        private const val QUICK_MAX_RESULT_BITS = 150000

        // Refuse to scroll past the point at which this many digits from the whole number
        // part of the result are still displayed.  Avoids sily displays like 1E1.
        private const val MIN_DISPLAYED_DIGS = 5

        private const val SHORT_TARGET_LENGTH = 8
        private const val SHORT_UNCERTAIN_ZERO = "0.00000$ELLIPSIS"

        // CalculatorResult
        internal const val MAX_RIGHT_SCROLL = 10000000

        // Maximum number of leading zeroes after decimal point before we
        // switch to scientific notation with negative exponent.
        internal const val MAX_LEADING_ZEROES = 6

        // Maximum number of trailing zeroes before the decimal point before
        // we switch to scientific notation with positive exponent.
        internal const val MAX_TRAILING_ZEROES = 6

        // Extra digits for standard scientific notation.  In this case we
        // have a decimal point and no ellipsis.
        // We assume that we do not drop digits to make room for the decimal
        // point in ordinary scientific notation. Thus >= 1.
        private const val SCI_NOTATION_EXTRA = 1

        // The number of extra digits we are willing to compute to copy
        // a result as an exact number.
        private const val MAX_COPY_EXTRA = 100

        // The maximum number of digits we're willing to recompute in the UI
        // thread.  We only do this for known rational results, where we
        // can bound the computation cost.
        private const val MAX_RECOMPUTE_DIGITS = 2000

        private const val MAX_COPY_SIZE = 1000000

        /**
         * The first digits of a value (AsyncEvaluator.doInBackground): enough to find its most
         * significant digit. Returns the digit string and its precision offset.
         */
        internal fun initialDigits(res: UnifiedReal): Pair<String, Int> {
            var precOffset = INIT_PREC
            var initResult = res.toStringTruncated(precOffset)
            var msd = getMsdIndexOf(initResult)
            if (msd == INVALID_MSD) {
                val leadingZeroBits = res.leadingBinaryZeroes()
                if (leadingZeroBits < QUICK_MAX_RESULT_BITS) {
                    // Enough initial nonzero digits for most displays.
                    precOffset = 30 +
                        ceil(Math.log(2.0) / Math.log(10.0) * leadingZeroBits).toInt()
                    initResult = res.toStringTruncated(precOffset)
                    msd = getMsdIndexOf(initResult)
                    if (msd == INVALID_MSD) {
                        throw AssertionError("Impossible zero result")
                    }
                } else {
                    // Just try once more at higher fixed precision.
                    precOffset = MAX_MSD_PREC_OFFSET
                    initResult = res.toStringTruncated(precOffset)
                }
            }
            return initResult to precOffset
        }

        /**
         * Check whether a new higher precision result flips previously computed trailing 9s
         * to zeroes.  If so, flip them back.  Return the adjusted result.
         * Assumes newPrecOffset >= oldPrecOffset > 0.
         * Since our results are accurate to < 1 ulp, this can only happen if the true result
         * is less than the new result with trailing zeroes, and thus appending 9s to the
         * old result must also be correct.  Such flips are impossible if the newly computed
         * digits consist of anything other than zeroes.
         * It is unclear that there are real cases in which this is necessary,
         * but we have failed to prove there aren't such cases.
         */
        internal fun unflipZeroes(
            oldDigs: String,
            oldPrecOffset: Int,
            newDigs: String,
            newPrecOffset: Int,
        ): String {
            val oldLen = oldDigs.length
            if (oldDigs[oldLen - 1] != '9') {
                return newDigs
            }
            val newLen = newDigs.length
            val precDiff = newPrecOffset - oldPrecOffset
            val oldLastInNew = newLen - 1 - precDiff
            if (newDigs[oldLastInNew] != '0') {
                return newDigs
            }
            // Earlier digits could not have changed without a 0 to 9 or 9 to 0 flip at end.
            // The former is OK.
            if (newDigs.substring(newLen - precDiff) != "0".repeat(precDiff)) {
                throw AssertionError("New approximation invalidates old one!")
            }
            return oldDigs + "9".repeat(precDiff)
        }

        /**
         * Return the rightmost nonzero digit position, if any.
         * @param value UnifiedReal value of result.
         * @param cache Current cached decimal string representation of result.
         * @param decIndex Index of decimal point in cache.
         * @return Position of rightmost nonzero digit relative to decimal point.
         *         Integer.MIN_VALUE if we cannot determine.  Integer.MAX_VALUE if there is no lsd,
         *         or we cannot determine it.
         */
        internal fun getLsdOffset(value: UnifiedReal, cache: String, decIndex: Int): Int {
            if (value.definitelyZero()) return Int.MIN_VALUE
            var result = value.digitsRequired()
            if (result == 0) {
                var i = -1
                while (decIndex + i > 0 && cache[decIndex + i] == '0') {
                    --i
                }
                result = i
            }
            return result
        }

        /**
         * Return the most significant digit index in the given numeric string.
         * Return INVALID_MSD if there are not enough digits to prove the numeric value is
         * different from zero.  As usual, we assume an error of strictly less than 1 ulp.
         */
        internal fun getMsdIndexOf(s: String): Int {
            val len = s.length
            var nonzeroIndex = -1
            for (i in 0 until len) {
                val c = s[i]
                if (c != '-' && c != '.' && c != '0') {
                    nonzeroIndex = i
                    break
                }
            }
            return if (nonzeroIndex >= 0 && (nonzeroIndex < len - 1 || s[nonzeroIndex] != '1')) {
                nonzeroIndex
            } else {
                INVALID_MSD
            }
        }

        /*
         * Return the most significant digit position in the given string or INVALID_MSD.
         * Unlike getMsdIndexOf, we treat a final 1 as significant.
         */
        internal fun getNaiveMsdIndexOf(s: String): Int {
            val len = s.length
            for (i in 0 until len) {
                val c = s[i]
                if (c != '-' && c != '.' && c != '0') {
                    return i
                }
            }
            return INVALID_MSD
        }

        // Return the length of the exponent representation for the given exponent, in
        // characters.
        internal fun expLen(exp: Int): Int {
            if (exp == 0) return 0
            val absExpDigits = ceil(
                Math.log10(Math.abs(exp.toDouble())) +
                    0.0000000001 /* Round whole numbers to next integer */
            ).toInt()
            return absExpDigits + (if (exp >= 0) 1 else 2)
        }

        /**
         * Get a short representation of the value represented by the string cache
         * (Evaluator.getShortString, without digit grouping).
         * We try to match the CalculatorResult code when the result is finite
         * and small enough to suit our needs.
         * The result is not internationalized.
         * @param cache String approximation of value.  Assumed to be long enough
         *              that if it doesn't contain enough significant digits, we can
         *              reasonably abbreviate as SHORT_UNCERTAIN_ZERO.
         * @param msdIndex0 Index of most significant digit in cache, or INVALID_MSD.
         * @param lsdOffset0 Position of least significant digit in finite representation,
         *            relative to decimal point, or MAX_VALUE.
         */
        internal fun getShortString(cache: String, msdIndex0: Int, lsdOffset0: Int): String {
            var msdIndex = msdIndex0
            var lsdOffset = lsdOffset0
            // This somewhat mirrors the display formatting code, but
            // - The constants are different, since we don't want to use the whole display.
            // - This is an easier problem, since we don't support scrolling and the length
            //   is a bit flexible.
            val dotIndex = cache.indexOf('.')
            val negative = if (cache[0] == '-') 1 else 0
            val negativeSign = if (negative == 1) "-" else ""

            // Ensure we don't have to worry about running off the end of cache.
            if (msdIndex >= cache.length - SHORT_TARGET_LENGTH) {
                msdIndex = INVALID_MSD
            }
            if (msdIndex == INVALID_MSD) {
                return if (lsdOffset < INIT_PREC) {
                    "0"
                } else {
                    SHORT_UNCERTAIN_ZERO
                }
            }
            // Avoid scientific notation for small numbers of zeros.
            // Instead stretch significant digits to include decimal point.
            if (lsdOffset < -1 && dotIndex - msdIndex + negative <= SHORT_TARGET_LENGTH &&
                lsdOffset >= -MAX_TRAILING_ZEROES - 1
            ) {
                // Whole number that fits in allotted space.
                // CalculatorResult would not use scientific notation either.
                lsdOffset = -1
            }
            if (msdIndex > dotIndex) {
                if (msdIndex <= dotIndex + EXP_COST + 1) {
                    // Preferred display format in this case is with leading zeroes, even if
                    // it doesn't fit entirely.  Replicate that here.
                    msdIndex = dotIndex - 1
                } else if (lsdOffset <= SHORT_TARGET_LENGTH - negative - 2 &&
                    lsdOffset <= MAX_LEADING_ZEROES + 1
                ) {
                    // Fraction that fits entirely in allotted space.
                    // CalculatorResult would not use scientific notation either.
                    msdIndex = dotIndex - 1
                }
            }
            var exponent = dotIndex - msdIndex
            if (exponent > 0) {
                // Adjust for the fact that the decimal point itself takes space.
                exponent--
            }
            if (lsdOffset != Int.MAX_VALUE) {
                val lsdIndex = dotIndex + lsdOffset
                val totalDigits = lsdIndex - msdIndex + negative + 1
                if (totalDigits <= SHORT_TARGET_LENGTH && dotIndex > msdIndex && lsdOffset >= -1) {
                    // Fits, no exponent needed.
                    return negativeSign + cache.substring(msdIndex, dotIndex) +
                        cache.substring(dotIndex, lsdIndex + 1)
                }
                if (totalDigits <= SHORT_TARGET_LENGTH - 3) {
                    return negativeSign + cache[msdIndex] + "." +
                        cache.substring(msdIndex + 1, lsdIndex + 1) + "E" + exponent
                }
            }
            // We need to abbreviate.
            if (dotIndex > msdIndex && dotIndex < msdIndex + SHORT_TARGET_LENGTH - negative - 1) {
                return negativeSign + cache.substring(msdIndex, dotIndex) +
                    cache.substring(dotIndex, msdIndex + SHORT_TARGET_LENGTH - negative - 1) +
                    ELLIPSIS
            }
            // Need abbreviation + exponent
            return negativeSign + cache[msdIndex] + "." +
                cache.substring(msdIndex + 1, msdIndex + SHORT_TARGET_LENGTH - negative - 4) +
                ELLIPSIS + "E" + exponent
        }
    }
}
