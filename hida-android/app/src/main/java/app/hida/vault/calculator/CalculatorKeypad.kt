package app.hida.vault.calculator

import androidx.compose.ui.semantics.focused
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Indication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.hida.vault.calculator.engine.CalcKey
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.theme.GoogleSansFlex
import app.hida.vault.ui.theme.rememberHaptics
import kotlin.math.roundToInt

/** The colour role a key takes from the Material scheme, as in Google Calculator. */
internal enum class KeyRole { CLEAR, OPERATOR, DIGIT, EQUALS }

/** One key: what it shows, what TalkBack says, and what it does. */
@Immutable
internal class PadKey(
    val label: String,
    val spoken: String,
    val role: KeyRole,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val onLongClick: (() -> Unit)? = null,
    /** A key of the scientific pad: its label is set a step smaller than the standard pad's. */
    val scientific: Boolean = false,
)

/** The handlers the pads call; the screen fills it in. */
internal class PadActions(
    val key: (CalcKey) -> Unit,
    val parens: () -> Unit,
    val delete: () -> Unit,
    val clear: () -> Unit,
    val equals: () -> Unit,
    val equalsLongClick: (() -> Unit)?,
    val toggleInverse: () -> Unit,
    val toggleDegrees: () -> Unit,
)

internal val KeyGap = 4.dp
private val Edge = 4.dp
/** The standard pad: 4 columns by 5 rows, in Google Calculator's order. */
internal fun standardKeys(a: PadActions): List<List<PadKey>> {
    fun d(n: Int) = PadKey("$n", "$n", KeyRole.DIGIT, { a.key(CalcKey.entries[CalcKey.D0.ordinal + n]) })
    fun op(label: String, spoken: String, k: CalcKey) = PadKey(label, spoken, KeyRole.OPERATOR, { a.key(k) })
    return listOf(
        listOf(
            PadKey("AC", "all clear", KeyRole.CLEAR, a.clear),
            PadKey("( )", "left or right parenthesis", KeyRole.OPERATOR, a.parens),
            op("%", "percent", CalcKey.PERCENT),
            op("÷", "divide", CalcKey.DIV),
        ),
        listOf(d(7), d(8), d(9), op("×", "multiply", CalcKey.MUL)),
        listOf(d(4), d(5), d(6), op("−", "minus", CalcKey.SUB)),
        listOf(d(1), d(2), d(3), op("+", "plus", CalcKey.ADD)),
        listOf(
            d(0),
            PadKey(".", "point", KeyRole.DIGIT, { a.key(CalcKey.POINT) }),
            PadKey("", "Delete", KeyRole.DIGIT, a.delete, icon = HidaIcons.Backspace),
            // The long press (biometric unlock, when it is on) has no spoken label of its own:
            // nothing on this screen may say what it is for.
            PadKey("=", "equals", KeyRole.EQUALS, a.equals, onLongClick = a.equalsLongClick),
        ),
    )
}

/** The standard keys on a phone on its side: 5 columns by 4 rows, the digits on the left. */
internal fun wideKeys(a: PadActions): List<List<PadKey>> {
    val (top, seven, four, one, zero) = standardKeys(a)
    val (clear, brackets, percent, divide) = top
    return listOf(
        seven.take(3) + clear + seven.last(),
        four.take(3) + brackets + four.last(),
        one.take(3) + percent + one.last(),
        zero.take(3) + divide + zero.last(),
    )
}

/** The scientific keys on a phone on its side: the same pad turned over its diagonal, 3 columns by 4 rows. */
internal fun turned(keys: List<List<PadKey>>): List<List<PadKey>> = keys[0].indices.map { column -> keys.map { it[column] } }

/** The scientific pad: 4 columns by 3 rows; INV swaps in the inverse functions. */
internal fun scientificKeys(a: PadActions, inverse: Boolean, degrees: Boolean): List<List<PadKey>> {
    fun sci(label: String, spoken: String, k: CalcKey) = PadKey(label, spoken, KeyRole.OPERATOR, { a.key(k) }, scientific = true)
    return listOf(
        listOf(
            if (inverse) sci("x²", "squared", CalcKey.SQUARE) else sci("√", "square root", CalcKey.SQRT),
            sci("π", "pi", CalcKey.PI),
            sci("^", "power", CalcKey.POWER),
            sci("!", "factorial", CalcKey.FACTORIAL),
        ),
        listOf(
            // The key names the mode it switches to, as in the real app.
            PadKey(
                if (degrees) "Rad" else "Deg", if (degrees) "switch to radians" else "switch to degrees",
                KeyRole.OPERATOR, a.toggleDegrees, scientific = true,
            ),
            if (inverse) sci("sin⁻¹", "inverse sine", CalcKey.ASIN) else sci("sin", "sine", CalcKey.SIN),
            if (inverse) sci("cos⁻¹", "inverse cosine", CalcKey.ACOS) else sci("cos", "cosine", CalcKey.COS),
            if (inverse) sci("tan⁻¹", "inverse tangent", CalcKey.ATAN) else sci("tan", "tangent", CalcKey.TAN),
        ),
        listOf(
            PadKey(
                "Inv", if (inverse) "hide inverse functions" else "show inverse functions",
                KeyRole.OPERATOR, a.toggleInverse, scientific = true,
            ),
            sci("e", "Euler's number", CalcKey.E),
            if (inverse) sci("eˣ", "exponential function", CalcKey.EXP) else sci("ln", "natural logarithm", CalcKey.LN),
            if (inverse) sci("10ˣ", "ten to the power of", CalcKey.TEN_POW) else sci("log", "logarithm", CalcKey.LOG),
        ),
    )
}

/**
 * A grid of keys filling its space: equal columns, equal rows, 4 dp apart ([rowGap] between rows)
 * and 4 dp in from the edges. The size is only read while laying out, so the pad can grow and
 * shrink with an animation without any key being composed or its label set again.
 */
@Composable
internal fun KeyGrid(
    rows: List<List<PadKey>>,
    modifier: Modifier = Modifier,
    edgeTop: Dp = Edge,
    edgeBottom: Dp = Edge,
    rowGap: Dp = KeyGap,
    /** The keys of a phone on its side: wide and low, so their labels take more of the height. */
    low: Boolean = false,
) {
    val columns = rows.maxOf { it.size }
    Layout(content = { CalcPressLight { for (row in rows) for (key in row) CalcKeyView(key, low) } }, modifier = modifier) { keys, constraints ->
        val gap = KeyGap.toPx()
        val between = rowGap.toPx()
        val top = edgeTop.toPx()
        // While the scientific pad opens, the grid is briefly shorter than its own gaps.
        val keyWidth = ((constraints.maxWidth - Edge.toPx() * 2 - gap * (columns - 1)) / columns).coerceAtLeast(0f)
        val keyHeight = ((constraints.maxHeight - top - edgeBottom.toPx() - between * (rows.size - 1)) / rows.size).coerceAtLeast(0f)
        // Rounded edge by edge, so no gap comes out a pixel wider than the next.
        fun left(column: Int) = (Edge.toPx() + column * (keyWidth + gap)).roundToInt()
        fun right(column: Int) = (Edge.toPx() + column * (keyWidth + gap) + keyWidth).roundToInt()
        fun upper(row: Int) = (top + row * (keyHeight + between)).roundToInt()
        fun lower(row: Int) = (top + row * (keyHeight + between) + keyHeight).roundToInt()
        val placed = keys.mapIndexed { i, key ->
            key.measure(Constraints.fixed(right(i % columns) - left(i % columns), lower(i / columns) - upper(i / columns)))
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placed.forEachIndexed { i, key -> key.place(left(i % columns), upper(i / columns)) }
        }
    }
}

/** The keys' and mode buttons' light: see [CalcPressLight]. One for all, so that a new colour under it does not end it. */
internal val CalcRipple: Indication = ripple()

/**
 * How [CalcRipple] lights up, as recorded from Google Calculator 10: Android's own touch highlight,
 * a fifth of white in the dark (a little black in the light), from wherever the finger is.
 */
@Composable
internal fun CalcPressLight(content: @Composable () -> Unit) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val light = remember(dark) {
        RippleConfiguration(
            color = if (dark) Color.White else Color.Black,
            rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.1f, hoveredAlpha = 0.08f, pressedAlpha = if (dark) 0.2f else 0.12f),
        )
    }
    CompositionLocalProvider(LocalRippleConfiguration provides light, content = content)
}

/** The size labels are set at, before they are scaled to their key. */
private val LabelSize = 40.dp

/**
 * One round key: a circle, or a pill when wider than tall. It keeps its shape while pressed and
 * lights up, as in Google Calculator 10. The label is sized from the key, in dp, so it neither
 * grows past the key at large font sizes nor shrinks on a big phone. A press and a change of size
 * only draw the key again.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CalcKeyView(key: PadKey, low: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val source = remember { MutableInteractionSource() }
    val isFocused by source.collectIsFocusedAsState()
    // The tap is felt as the finger lands; the key acts as it lifts.
    LaunchedEffect(source) {
        source.interactions.collect { if (it is PressInteraction.Press) haptics.key() }
    }
    val (container, content) = when (key.role) {
        KeyRole.CLEAR -> scheme.primaryContainer to scheme.onPrimaryContainer
        KeyRole.OPERATOR -> scheme.secondaryContainer to scheme.onSecondaryContainer
        KeyRole.DIGIT -> scheme.surfaceContainerHighest to scheme.onSurface
        KeyRole.EQUALS -> scheme.tertiary to scheme.onTertiary
    }
    // Measured on Google Calculator 10 (large Galaxy phone, December 2026), against the key's
    // shorter side: a digit, AC, "( )" and "%" have a cap height of 35 %; every scientific key
    // is set a step smaller; the operator signs and "=" are set larger and thin ("+" and "="
    // 30 % of the key across, "÷" 28 %, "×" and "−" 27 %).
    val sign = when (key.label) {
        "×" -> 0.69f
        "+" -> 0.693f
        "÷" -> 0.673f
        "=" -> 0.69f
        "−" -> 0.62f
        else -> 0f
    }
    // On a phone on its side the keys are low and wide, and the signs fill more of the height
    // (measured on the same phone).
    val raised = remember(key.label) { withRaisedEnd(key.label) }
    val em = when {
        key.icon != null -> if (low) 0.57f else 0.42f
        raised != null -> 0.485f
        key.scientific -> 0.421f
        !low -> if (sign > 0f) sign else 0.485f
        else -> when (key.label) {
            "×", "+" -> 0.71f
            "÷" -> 0.715f
            "−" -> 0.745f
            "=" -> 0.642f
            "." -> 0.624f
            "( )" -> 0.604f
            else -> 0.455f
        }
    }
    Box(
        Modifier
            .clip(CircleShape)
            .background(container)
            .then(
                if (key.onLongClick == null) {
                    Modifier.semantics {
                        contentDescription = key.spoken
                        role = Role.Button
                    }
                } else {
                    // A key with a long press ("=" with biometric unlock on) must sound exactly
                    // like the others: replacing the semantics drops the long-press action that
                    // TalkBack would otherwise announce ("double-tap and hold"), which no
                    // calculator's "=" has. The touch long press itself still works.
                    Modifier.semantics(mergeDescendants = true) {}.clearAndSetSemantics {
                        contentDescription = key.spoken
                        role = Role.Button
                        focused = isFocused
                        onClick {
                            key.onClick()
                            true
                        }
                    }
                },
            )
            .combinedClickable(
                // The long press vibrates below, as Settings says.
                hapticFeedbackEnabled = false,
                interactionSource = source,
                indication = CalcRipple,
                onClick = key.onClick,
                onLongClick = key.onLongClick?.let { long ->
                    {
                        haptics.heavy()
                        long()
                    }
                },
            )
            .scaledToKey(em, least = if (key.icon != null) 16.dp else 0.dp),
    ) {
        if (key.icon != null) {
            Icon(key.icon, null, Modifier.size(LabelSize), tint = content)
        } else if (key.label == "π") {
            PiGlyph(LabelSize, content)
        } else {
            val fontSize = with(LocalDensity.current) { LabelSize.toSp() }
            Text(
                raised ?: AnnotatedString(key.label),
                style = TextStyle(
                    fontFamily = GoogleSansFlex,
                    // Measured from the ink of Google Calculator's labels: its operator signs are
                    // drawn thin, its digits a little lighter than Medium, its functions Medium.
                    fontWeight = FontWeight(if (sign > 0f) 250 else if (key.scientific) 500 else 450),
                    fontSize = fontSize, lineHeight = fontSize,
                    color = content, textAlign = TextAlign.Center,
                ),
                maxLines = 1,
                softWrap = false,
                // The key speaks its name ("multiply"), not its symbol.
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
    }
}

/** "sin⁻¹", "eˣ" and "10ˣ" set as Google Calculator sets them, with a larger end than the font's own raised signs; null for any other label. */
private fun withRaisedEnd(label: String): AnnotatedString? {
    val (base, end) = when {
        label.endsWith("⁻¹") -> label.dropLast(2) to "-1"
        label.endsWith("ˣ") -> label.dropLast(1) to "X"
        else -> return null
    }
    return buildAnnotatedString {
        append(base)
        withStyle(SpanStyle(fontSize = 0.62.em, fontWeight = FontWeight(600), letterSpacing = if (end == "X") 0.em else 0.06.em, baselineShift = BaselineShift(0.35f))) { append(end) }
    }
}

/**
 * Centres a label made at [LabelSize] and draws it at [em] of the key's shorter side, no smaller
 * than [least] while the key has room for that. The label is laid out once, whatever the key does.
 */
private fun Modifier.scaledToKey(em: Float, least: Dp): Modifier = layout { label, key ->
    val made = label.measure(Constraints())
    val side = kotlin.math.min(key.maxWidth, key.maxHeight).toFloat()
    val scale = (side * em).coerceAtLeast(kotlin.math.min(least.toPx(), side)) / LabelSize.toPx()
    layout(key.maxWidth, key.maxHeight) {
        made.placeWithLayer((key.maxWidth - made.width) / 2, (key.maxHeight - made.height) / 2) {
            scaleX = scale
            scaleY = scale
        }
    }
}

/** π on its key, drawn (see PiGlyph.kt). [em] is the size the label's text would be set at. */
@Composable
private fun PiGlyph(em: Dp, color: Color) {
    // An x-height box, set a little below the key's centre, where a lowercase letter sits.
    Canvas(Modifier.offset(y = em * 0.095f).size(width = em * PiWidthEm * 1.11f, height = em * PiHeightEm)) {
        drawPi(color, em.toPx() * 0.1f)
    }
}
