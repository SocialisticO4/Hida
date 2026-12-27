package app.hida.vault.calculator

import androidx.compose.ui.semantics.semantics
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.hida.vault.calculator.engine.ResultText
import app.hida.vault.calculator.engine.UnifiedReal
import app.hida.vault.ui.components.SecurePolicy
import app.hida.vault.ui.theme.CalculatorDisplayStyle
import app.hida.vault.ui.theme.rememberHaptics
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Text on the display: Google Sans Flex, tabular figures so a scrolled result does not jitter. */
private val DisplayStyle = CalculatorDisplayStyle

/** Sizes from Google Calculator's dimension table, in dp: they do not follow the font scale. */
private val FormulaMax = 80.dp
private val PreviewMax = 36.dp
private const val ExponentAlpha = 0.75f
/** The height of a line and of the cursor, for a text size of 1: the font's own. */
internal const val LineHeight = 1.252f

/** Minimums depend on the display's height, as the real app's h320dp / h480dp buckets do. */
private fun formulaMin(screenHeight: Dp) = if (screenHeight >= 480.dp) 28.dp else 20.dp
private fun previewMin(screenHeight: Dp) = if (screenHeight >= 480.dp) 20.dp else 12.dp
private val ErrorMin = 12.dp
/** Under this window height (a phone on its side) the display is one line, with no live result. */
private val OneLineBelow = 500.dp

/**
 * The display: the formula as typed, the live result under it, and after "=" the answer in the
 * formula's place. Long results scroll sideways; long-pressing either line opens the memory,
 * copy and paste toolbar.
 */
@Composable
internal fun CalcDisplay(
    controller: CalcController,
    screenHeight: Dp,
    /** The history is showing: "Current expression" stands above the formula, this opaque. */
    header: Boolean,
    headerAlpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val haptics = rememberHaptics()
    BoxWithConstraints(modifier.padding(horizontal = 21.dp)) {
        // Measured on Google Calculator 10 (large Galaxy phone): the formula stands on the bottom of
        // the display's upper 52 %, the live result on the bottom of the next 35 %, and the rest
        // stays empty above the mode buttons. "=" and AC change the text at once: nothing moves.
        val oneLine = screenHeight < OneLineBelow
        val formulaSlot = if (oneLine) maxHeight else maxHeight * 0.522f
        val previewSlot = if (oneLine) maxHeight else maxHeight * 0.349f
        // On a short or landscape screen the slots are lower than the type is tall: the size
        // follows the slot, or the digits' feet are cut off. A normal phone in portrait has room
        // for the full size.
        val formulaMax = min(FormulaMax, formulaSlot * (if (oneLine) 0.953f else 1f) / LineHeight)
        val previewMax = min(PreviewMax, previewSlot / LineHeight)
        val width = maxWidth
        if (header) {
            Text(
                "Current expression",
                // Small and in the text colour, as in the Play Store pictures.
                // Capped like the display's own digits: larger, it would run into the formula.
                style = MaterialTheme.typography.labelMedium.let {
                    with(LocalDensity.current) { if (it.fontSize.toDp() > 14.dp) it.copy(fontSize = 14.dp.toSp(), lineHeight = 18.dp.toSp()) else it }
                },
                color = scheme.onSurface,
                modifier = Modifier.padding(top = 4.dp).graphicsLayer { alpha = headerAlpha() },
            )
        }
        val showingResult = controller.phase == Phase.RESULT && controller.result != null
        val error = controller.error
        val errorLine = @Composable {
            if (error != null) AutoSizeLine(
                error, width, previewMax, min(ErrorMin, previewMax), scheme.error,
                Modifier.clearAndSetSemantics {
                    contentDescription = error
                    liveRegion = LiveRegionMode.Polite
                },
            )
        }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(formulaSlot), contentAlignment = if (oneLine) Alignment.CenterEnd else Alignment.BottomEnd) {
                val value = controller.result
                when {
                    showingResult && value != null -> ResultLine(
                        controller, value, width, formulaMax, min(formulaMin(screenHeight), formulaMax), scheme.tertiary,
                        onLongPress = { haptics.heavy() },
                        menu = resultMenu(controller, value, context),
                        live = true,
                    )
                    oneLine && error != null -> errorLine()
                    else -> FormulaLine(controller, width, formulaMax, min(formulaMin(screenHeight), formulaMax), context)
                }
            }
            if (!oneLine && !showingResult) {
                Box(Modifier.fillMaxWidth().height(previewSlot), contentAlignment = Alignment.BottomEnd) {
                    if (error != null) errorLine() else PreviewLine(controller, width, previewMax, min(previewMin(screenHeight), previewMax))
                }
            }
        }
    }
}

/** The live result, on its own: it arrives a moment after the key, and only this line follows it. */
@Composable
private fun PreviewLine(controller: CalcController, width: Dp, maxSize: Dp, minSize: Dp) {
    val haptics = rememberHaptics()
    val preview = controller.preview ?: return
    ResultLine(
        controller, preview, width, maxSize, minSize, MaterialTheme.colorScheme.tertiary,
        onLongPress = { haptics.heavy() },
        menu = resultMenu(controller, preview, LocalContext.current),
        live = false,
    )
}

// ───────────────────────── Formula ─────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FormulaLine(controller: CalcController, width: Dp, maxSize: Dp, minSize: Dp, context: Context, weight: FontWeight = FontWeight.Normal) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    var menu by remember { mutableStateOf(false) }
    val text = controller.formulaText
    val spoken = speakable(text).ifEmpty { "No formula" }
    // Shown with its digits grouped, as the real app shows them; spoken and stored plain.
    val grouped = remember(text) { groupDigits(text) }
    Box {
        AutoSizeLine(
            grouped, width, maxSize, minSize, scheme.onSurface,
            Modifier
                .combinedClickable(
                    // The long press vibrates below, as Settings says.
                    hapticFeedbackEnabled = false,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = {
                        haptics.heavy()
                        menu = true
                    },
                )
                .clearAndSetSemantics {
                    contentDescription = spoken
                    onLongClick("Memory and paste") { menu = true; true }
                },
            scrollToEnd = true,
            cursor = true,
            weight = weight,
        )
        if (menu) {
            val items = buildList {
                if (CalcSession.memory != null) add("MR" to { controller.memoryRecall() })
                if (clipboardText(context) != null) {
                    add("Paste" to {
                        clipboardText(context)?.let { controller.paste(it) }
                        Unit
                    })
                }
            }
            FloatingToolbar(items, onDismiss = { menu = false })
        }
    }
}

// ───────────────────────── Result ─────────────────────────

/**
 * A result at the widest the line allows: as many digits as fit at the line's smallest size,
 * then auto-sized up to [maxSize] when it is short. Dragging sideways scrolls through further
 * digits (as many as exist; for 1/3 they never end); an exponent is drawn at 75 % alpha.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ResultLine(
    controller: CalcController,
    value: UnifiedReal,
    width: Dp,
    maxSize: Dp,
    minSize: Dp,
    color: Color,
    onLongPress: () -> Unit,
    menu: List<Pair<String, () -> Unit>>,
    live: Boolean,
    weight: FontWeight = FontWeight.Normal,
    /** Ends in the text cursor: the converter's amount, which typing carries on from. */
    cursor: Boolean = false,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val minStyle = DisplayStyle.copy(fontSize = with(density) { minSize.toSp() })
    val digitPx = remember(minSize) { measurer.measure("0", minStyle).size.width.toFloat().coerceAtLeast(1f) }
    val maxChars = with(density) { floor(width.toPx() / digitPx).toInt() }.coerceAtLeast(4)
    val text = remember(value, maxChars) { controller.lineOf(value, maxChars) }
    var offset by remember(text) { mutableIntStateOf(text.initialOffset) }
    var dragPx by remember(text) { mutableFloatStateOf(0f) }
    val scrollable = text.maxOffset > text.minOffset
    val state = rememberScrollableState { delta ->
        // A finger moving left reveals digits further right.
        val minPx = (text.minOffset.toFloat() - text.initialOffset) * digitPx
        val maxPx = (text.maxOffset.toFloat() - text.initialOffset) * digitPx
        val next = (dragPx - delta).coerceIn(minPx, maxPx)
        val consumed = dragPx - next
        dragPx = next
        offset = text.initialOffset + floor(next / digitPx).toInt()
        consumed
    }
    val shown = remember(text, offset) { text.at(offset) }
    var menuOpen by remember { mutableStateOf(false) }
    val annotated = buildAnnotatedString {
        val exp = shown.exponentStart
        // Digits in threes, as the real app shows them, while the grouped number still fits the
        // line at its smallest size (a result long enough to scroll stays plain).
        fun grouped(s: String) = groupDigits(s).takeIf { it.length <= maxChars } ?: s
        if (exp in 0 until shown.text.length) {
            append(grouped(shown.text.substring(0, exp)))
            withStyle(SpanStyle(color = color.copy(alpha = color.alpha * ExponentAlpha))) { append(shown.text.substring(exp)) }
        } else {
            append(grouped(shown.text))
        }
    }
    val spoken = remember(text) { speakable(text.fullText()) }
    Box {
        FittedLine(
            annotated, width, maxSize, minSize, color, weight,
            Modifier
                .then(if (scrollable) Modifier.scrollable(state, Orientation.Horizontal, flingBehavior = ScrollableDefaults.flingBehavior()) else Modifier)
                .combinedClickable(
                    // The long press vibrates below, as Settings says.
                    hapticFeedbackEnabled = false,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = {
                        onLongPress()
                        menuOpen = true
                    },
                )
                .clearAndSetSemantics {
                    contentDescription = spoken
                    if (live) liveRegion = LiveRegionMode.Polite
                    onLongClick("Memory and copy") { menuOpen = true; true }
                },
            cursorAfter = if (cursor) shown.text else null,
        )
        if (menuOpen) FloatingToolbar(menu, onDismiss = { menuOpen = false })
    }
}

/** The result toolbar: memory store, add and subtract, and Copy. */
internal fun resultMenu(controller: CalcController, value: UnifiedReal, context: Context): List<Pair<String, () -> Unit>> = listOf(
    "MS" to { controller.memoryStore(value) },
    "M+" to { controller.memoryAdd(value) },
    "M−" to { controller.memorySubtract(value) },
    "Copy" to { copyToClipboard(context, ResultText(value, 21).fullText()) },
)

// ───────────────────────── Shared pieces ─────────────────────────

/**
 * One line of display text as large as fits [width], from [maxSize] down to [minSize]. It is set in
 * type once, at the largest size, and drawn scaled: finding the size by setting it again and again
 * was most of the work of a key press. Sizes go in half dp, so that the same few come back and
 * their glyphs are ready. With [cursorAfter], the text the cursor follows, it ends in the cursor.
 */
@Composable
private fun FittedLine(
    text: AnnotatedString,
    width: Dp,
    maxSize: Dp,
    minSize: Dp,
    color: Color,
    weight: FontWeight,
    modifier: Modifier = Modifier,
    cursorAfter: String? = null,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
) {
    val density = LocalDensity.current
    val style = remember(density, maxSize, color, weight) {
        with(density) { DisplayStyle.copy(color = color, fontWeight = weight, fontSize = maxSize.toSp(), lineHeight = (maxSize * LineHeight).toSp()) }
    }
    Layout(
        content = {
            Text(text, style = style, maxLines = 1, softWrap = false, inlineContent = inlineContent)
            if (cursorAfter != null) Cursor(cursorAfter)
        },
        modifier = modifier,
    ) { parts, _ ->
        val line = parts[0].measure(Constraints())
        val cursorWidth = if (parts.size > 1) CursorWidth.roundToPx() else 0
        val room = width.toPx() - cursorWidth
        val scale = if (line.width <= room) 1f else {
            val steps = floor(maxSize.value * 2 * room / line.width) / 2
            (steps / maxSize.value).coerceAtLeast(minSize / maxSize)
        }
        val height = (line.height * scale).roundToInt()
        val end = ceil(line.width * scale).toInt()
        val cursor = parts.getOrNull(1)?.measure(Constraints.fixed(cursorWidth, height))
        layout(end + cursorWidth, height) {
            line.placeWithLayer(0, 0) {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = scale
                scaleY = scale
            }
            cursor?.place(end, 0)
        }
    }
}

/**
 * One line of display text that shrinks from [maxSize] toward [minSize] to fit, and past that
 * scrolls sideways (to its end, where typing happens, when [scrollToEnd]).
 */
@Composable
internal fun AutoSizeLine(
    text: String,
    width: Dp,
    maxSize: Dp,
    minSize: Dp,
    color: Color,
    modifier: Modifier = Modifier,
    scrollToEnd: Boolean = false,
    cursor: Boolean = false,
    weight: FontWeight = FontWeight.Normal,
) {
    val scroll = rememberScrollState()
    // Typing happens at the end: keep it in view whenever the line grows past its width.
    if (scrollToEnd) LaunchedEffect(scroll) { snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) } }
    // π is drawn, not set in type: the font has none.
    val pi = 'π' in text
    FittedLine(
        remember(text) { piText(text) }, width, maxSize, minSize, color, weight,
        modifier.horizontalScroll(scroll),
        cursorAfter = if (cursor) text else null,
        inlineContent = if (pi) piInlineContent(color) else emptyMap(),
    )
}

private val CursorWidth = 2.dp

/** The text cursor at the end of the formula, blinking at the platform's half-second. Only the blink is redrawn. */
@Composable
private fun Cursor(text: String) {
    val color = MaterialTheme.colorScheme.primary
    val on = remember { mutableStateOf(true) }
    LaunchedEffect(text) {
        on.value = true
        while (true) {
            delay(500)
            on.value = !on.value
        }
    }
    Box(Modifier.fillMaxSize().drawBehind { if (on.value) drawRect(color) })
}

/** The small floating bar of text actions over a long-pressed line, like Android's selection toolbar. */
@Composable
private fun FloatingToolbar(items: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val haptics = rememberHaptics()
    val density = LocalDensity.current
    Popup(
        alignment = Alignment.TopEnd,
        offset = with(density) { IntOffset(0, -56.dp.roundToPx()) },
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, securePolicy = SecurePolicy),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 6.dp,
            tonalElevation = 2.dp,
        ) {
            Row(Modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((label, action) in items) {
                    TextButton(
                        onClick = {
                            haptics.press()
                            action()
                            onDismiss()
                        },
                        modifier = Modifier.semantics { contentDescription = spokenAction(label) },
                    ) { Text(label, color = MaterialTheme.colorScheme.onSurface) }
                }
            }
        }
    }
}

private fun clipboardText(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    if (!clipboard.hasPrimaryClip()) return null
    val clip = clipboard.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotBlank() && it.length <= 2000 }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText("Calculator", text)
    // Android 13 shows its own confirmation; nothing here is sensitive, so no flag is set.
    clipboard.setPrimaryClip(clip)
}

/** What TalkBack reads for a toolbar action: the memory keys by name, not letter by letter. */
private fun spokenAction(label: String): String = when (label) {
    "MS" -> "Memory store"
    "M+" -> "Memory add"
    "M−" -> "Memory subtract"
    "MR" -> "Memory recall"
    else -> label
}

private val Inverse = Regex("(sin|cos|tan)⁻¹")
private val Spaces = Regex(" +")

/** What TalkBack reads for display text: symbols as words. */
internal fun speakable(text: String): String = buildString {
    // "sin⁻¹" first: letter by letter its raised signs would be dropped and it would read as "sin".
    for (c in text.replace(Inverse, "inverse $1")) {
        append(
            when (c) {
                '+' -> " plus "
                '−', '-' -> " minus "
                '×' -> " times "
                '÷' -> " divided by "
                '%' -> " percent "
                '^' -> " to the power of "
                '!' -> " factorial "
                '√' -> " square root of "
                '²' -> " squared "
                'π' -> " pi "
                '(' -> " left parenthesis "
                ')' -> " right parenthesis "
                'E' -> " times ten to the "
                '…' -> ""
                else -> c.toString()
            }
        )
    }
}.replace(Spaces, " ").trim()
