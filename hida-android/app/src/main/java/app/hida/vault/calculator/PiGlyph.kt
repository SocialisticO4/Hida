package app.hida.vault.calculator

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.em

/*
 * π, drawn. Google Sans Flex has no π, and the face a phone falls back to differs from maker to
 * maker; this one has the font's rounded ends and regular stem on every phone, on the key and in
 * the display alike.
 */

/** The glyph's box in ems of the text it stands in: a lowercase letter's width and x-height. */
internal const val PiWidthEm = 0.58f
internal const val PiHeightEm = 0.52f

/** The room π takes in a line of text: the glyph and a hair of space either side. */
private const val PiAdvanceEm = 0.68f
private const val PiId = "pi"

/** Draws π across the whole of this scope, with a stem of [stroke] pixels. */
internal fun DrawScope.drawPi(color: Color, stroke: Float) {
    val w = size.width
    val h = size.height
    val half = stroke / 2
    drawLine(color, Offset(half, half), Offset(w - half, half), stroke, StrokeCap.Round)
    drawLine(color, Offset(w * 0.28f, half), Offset(w * 0.28f, h - half), stroke, StrokeCap.Round)
    // The right leg ends in a short foot turned outward.
    val leg = Path().apply {
        moveTo(w * 0.68f, half)
        lineTo(w * 0.68f, h * 0.70f)
        quadraticTo(w * 0.68f, h - half, w - half, h - half)
    }
    drawPath(leg, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private val PiPlaceholder = Placeholder(PiAdvanceEm.em, PiHeightEm.em, PlaceholderVerticalAlign.AboveBaseline)

/**
 * [text] for a `Text` that draws its π through [piInlineContent]. The string keeps the real
 * character (one π, one position), so lengths, offsets and what is read aloud do not change.
 */
internal fun piText(text: String): AnnotatedString =
    if ('π' !in text) AnnotatedString(text) else buildAnnotatedString {
        for (c in text) if (c == 'π') appendInlineContent(PiId, "π") else append(c)
    }

/** Where the drawn π stands in [text], for measuring it as the `Text` will lay it out. */
internal fun piPlaceholders(text: String): List<AnnotatedString.Range<Placeholder>> =
    if ('π' !in text) emptyList() else text.indices.filter { text[it] == 'π' }.map { AnnotatedString.Range(PiPlaceholder, it, it + 1) }

/** The drawn π in [color], for the `inlineContent` of a `Text` showing [piText]. */
internal fun piInlineContent(color: Color): Map<String, InlineTextContent> = mapOf(
    PiId to InlineTextContent(PiPlaceholder) {
        Canvas(Modifier.fillMaxSize()) {
            // The box is PiAdvanceEm wide and PiHeightEm tall: centre the glyph in it.
            val em = size.height / PiHeightEm
            val glyphWidth = em * PiWidthEm
            inset(horizontal = (size.width - glyphWidth) / 2, vertical = 0f) { drawPi(color, em * 0.078f) }
        }
    },
)
