package app.hida.vault.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.hida.vault.ui.theme.rememberHaptics
import app.hida.vault.ui.theme.screenEdges
import app.hida.vault.ui.theme.segmentContainerColor
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// ───────────────────────── What is on it ─────────────────────────

/** What a key does. */
@Immutable
internal sealed interface KeyAction {
    /** Types [char], or [held] when the finger stays on it. */
    data class Type(val char: Char, val held: Char? = null) : KeyAction
    data object Shift : KeyAction
    data object Delete : KeyAction

    /** Shows page [to]: 0 has the letters, the others the signs. [label] stands on the key. */
    data class Page(val to: Int, val label: String, val spoken: String) : KeyAction
    data object Enter : KeyAction
}

/** A key's place in its row, in columns of which ten fill the width. */
internal class PlacedKey(val action: KeyAction, val at: Float, val wide: Float = 1f)

private const val DIGITS = "1234567890"
private val LETTERS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

/** What a letter types when it is held, in the places where the phone's own keyboard has them. */
private val HELD = listOf("+×÷=/_<>[]", "!@#₹%&*()", "-'\":;,?")

/** The signs that names and passphrases need most, in reach on every page where there is room for them. */
private const val HANDY = "-_()&@#!'+"

/** The pages of signs: below [HANDY] and the digits, below the digits alone, and with the digits as their first row. */
private val SIGNS_BELOW_HANDY = listOf(listOf("?$%^*=/\\|~", "\":;<>[]{}`", "€£¥₹°•…–"))
private val SIGNS_BELOW_DIGITS = listOf(
    listOf("!@#$%^&*()", "-_=+[]{}?/", "'\":;<>\\"),
    listOf("|~`€£¥₹°•–", "…×÷§©®™«»¬", "¡¿“”‘’¢"),
)
private val SIGNS_WITH_DIGITS = listOf(
    listOf(DIGITS, "!@#$%^&*()", "-_'\"?/+"),
    listOf("=[]{}<>\\|~", "`:;€£¥₹°•–", "…×÷§©“”"),
)

/** The rows of [page], from the top. [handy] and [digits] say whether those two rows have room. */
internal fun keyboardRows(page: Int, handy: Boolean, digits: Boolean): List<List<PlacedKey>> = buildList {
    fun row(chars: String, held: String? = null, at: Float = (10 - chars.length) / 2f) =
        chars.mapIndexed { i, c -> PlacedKey(KeyAction.Type(c, held?.get(i)), at + i) }

    if (handy) add(row(HANDY))
    if (digits) add(row(DIGITS))
    val signs = if (handy) SIGNS_BELOW_HANDY else if (digits) SIGNS_BELOW_DIGITS else SIGNS_WITH_DIGITS
    val delete = PlacedKey(KeyAction.Delete, 8.5f, 1.5f)
    if (page == 0) {
        for (i in 0..1) add(row(LETTERS[i], HELD[i]))
        add(listOf(PlacedKey(KeyAction.Shift, 0f, 1.5f)) + row(LETTERS[2], HELD[2]) + delete)
    } else {
        val shown = signs[(page - 1).coerceIn(signs.indices)]
        for (i in 0..1) add(row(shown[i]))
        if (signs.size == 1) {
            add(row(shown[2], at = 0.5f) + delete)
        } else {
            val other = if (page == 1) KeyAction.Page(2, "1/2", "More signs") else KeyAction.Page(1, "2/2", "First signs")
            add(listOf(PlacedKey(other, 0f, 1.5f)) + row(shown[2]) + delete)
        }
    }
    add(
        listOf(
            PlacedKey(if (page == 0) KeyAction.Page(1, if (digits) "!#=" else "?123", "Numbers and signs") else KeyAction.Page(0, "abc", "Letters"), 0f, 1.5f),
            PlacedKey(KeyAction.Type(','), 1.5f),
            PlacedKey(KeyAction.Type(' '), 2.5f, 5f),
            PlacedKey(KeyAction.Type('.'), 7.5f),
            PlacedKey(KeyAction.Enter, 8.5f, 1.5f),
        ),
    )
}

/**
 * How a keyboard [height] tall is shared out, as the phone's own does it: a strip above the keys, the digits in a
 * slightly lower row, four rows, and a foot below that the thumb and the home gesture have to themselves.
 */
internal class KeyboardPlan(height: Dp, navigationBar: Dp) {
    /** Below the keys: the navigation bar, or the strip a tall keyboard keeps free there without one. */
    val foot: Dp = if (height >= 300.dp) navigationBar.coerceAtLeast(48.dp) else navigationBar.coerceAtLeast(4.dp)
    private val room = height - foot

    /** The row of signs above the digits, where a phone's keyboard has its toolbar. */
    val handy: Boolean = room >= 340.dp
    val top: Dp = if (handy) 0.dp else 4.dp
    private val handyRow: Dp = if (handy) 44.dp else 0.dp
    private val keys = room - top - handyRow - 4.dp

    /** The digits stay on the letters' page as long as every row is still high enough to hit. */
    val digits: Boolean = keys >= 36.dp * (4 + DIGIT_ROW)

    /** The height of an ordinary row, the gap under it included. */
    val row: Dp = keys / (if (digits) 4 + DIGIT_ROW else 4f)

    /** The rows' heights from the top, gaps included. */
    val rows: List<Dp> = buildList {
        if (handy) add(handyRow)
        if (digits) add(row * DIGIT_ROW)
        repeat(4) { add(row) }
    }

    private companion object {
        /** The digits' row against the others, as measured on Samsung's keyboard. */
        const val DIGIT_ROW = 0.86f
    }
}

// ───────────────────────── The keyboard ─────────────────────────

/**
 * How tall [SecretKeyboard] is here: as tall as the phone's own keyboard ([PhoneKeyboard]). Read once for a window, so
 * a keyboard never changes its size under the fingers; what was learned since counts the next time one opens.
 */
@Composable
fun rememberKeyboardHeight(): Dp {
    val phone = LocalPhoneKeyboard.current
    val here = currentWindow()
    val window = LocalAppWindow.current ?: here
    val height = remember(phone, window) { phone.height(window) }
    // A dialog's window can end above the navigation bar, which the height includes.
    return height - window.toDp((window.navigationBar - here.navigationBar).coerceAtLeast(0))
}

/** Capitals: off, for the next letter, or until they are switched off. */
internal enum class Shift { Off, Once, Lock }

/**
 * Hida's own keyboard, for names, searches and passphrases. Nothing typed here reaches the system keyboard, so there
 * is nothing for a keyboard app to learn, suggest, sync or log. It takes the place the phone's own keyboard takes, just
 * as tall and with its keys where that one has them: put it at the window's bottom edge, at full width, with no padding
 * under it.
 *
 * It types as people expect of a keyboard: there is no dead gap between two keys, a finger that slides changes the key,
 * the next finger may come down before the last one is up, a held letter types the sign in its corner, held delete goes
 * on, and two taps on shift lock the capitals. Each touch is felt as the finger lands.
 *
 * [secret] keeps the letter under the finger from being shown large above it. [onHide], where the keyboard can be put
 * away, gets a button where the phone's keyboard has it.
 */
@Composable
fun SecretKeyboard(
    onKey: (Char) -> Unit,
    onDelete: () -> Unit,
    onEnter: () -> Unit,
    enterLabel: String,
    modifier: Modifier = Modifier,
    enterIcon: ImageVector = HidaIcons.Check,
    enterEnabled: Boolean = true,
    enabled: Boolean = true,
    busy: Boolean = false,
    secret: Boolean = false,
    onHide: (() -> Unit)? = null,
    keyColor: Color = segmentContainerColor,
) {
    val haptics = rememberHaptics()
    val height = rememberKeyboardHeight()
    val here = currentWindow()
    val bar = here.toDp(here.navigationBar)
    val plan = remember(height, bar) { KeyboardPlan(height, bar) }
    val board = remember { Board() }
    val rows = remember(board.page, plan) { keyboardRows(board.page, plan.handy, plan.digits) }

    board.onKey = onKey
    board.onDelete = onDelete
    board.onEnter = onEnter
    board.feel = haptics::key
    board.enabled = enabled
    board.enterEnabled = enterEnabled
    board.secret = secret

    Column(
        modifier.fillMaxWidth().windowInsetsPadding(screenEdges.only(WindowInsetsSides.Horizontal)).height(height),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // On a tablet, or a phone on its side, ten keys across the whole width would be further apart than fingers are.
        val width = Modifier.widthIn(max = 640.dp).fillMaxWidth()
        Layout(
            content = {
                var i = 0
                rows.forEachIndexed { r, row ->
                    for (key in row) {
                        BoardKey(
                            board, key.action, board.pressed(i++), plan.row, keyColor,
                            usable = enabled && (key.action != KeyAction.Enter || enterEnabled),
                            flat = plan.handy && r == 0,
                            // Only what the capitals change is drawn again with them.
                            shift = if (key.action == KeyAction.Shift || (key.action as? KeyAction.Type)?.char?.isLetter() == true) board.shift else Shift.Off,
                            enter = if (key.action == KeyAction.Enter) EnterFace(enterLabel, enterIcon, busy) else null,
                        )
                    }
                }
                KeyBubble(board, plan.row)
            },
            modifier = width
                .height(height - plan.foot)
                .pointerInput(board) { coroutineScope { board.listen(this@pointerInput, this) } },
        ) { measurables, constraints ->
            val grid = KeyGrid(rows, constraints.maxWidth.toFloat(), plan.top.toPx(), plan.rows.map { it.toPx() })
            board.grid = grid
            val placed = grid.spots.mapIndexed { i, spot ->
                val left = spot.left.roundToInt()
                val top = spot.top.roundToInt()
                val size = Constraints.fixed((spot.right.roundToInt() - left).coerceAtLeast(0), (spot.bottom.roundToInt() - top).coerceAtLeast(0))
                Triple(measurables[i].measure(size), left, top)
            }
            val bubbleWidth = (grid.column * 1.4f).roundToInt()
            val bubbleHeight = (plan.row.toPx() * 1.1f).roundToInt()
            val bubble = measurables.last().measure(Constraints.fixed(bubbleWidth, bubbleHeight))
            layout(constraints.maxWidth, constraints.maxHeight) {
                // Not placeRelative: the letters go from left to right in every language.
                for ((key, x, y) in placed) key.place(x, y)
                board.bubble?.spot?.let { spot ->
                    val x = ((spot.left + spot.right - bubbleWidth) / 2).roundToInt()
                    val y = (spot.top - bubbleHeight - 4.dp.toPx()).roundToInt()
                    bubble.place(x.coerceIn(0, (constraints.maxWidth - bubbleWidth).coerceAtLeast(0)), y, zIndex = 1f)
                }
            }
        }
        // Three buttons in the navigation bar leave no room for it, and one of them does the same.
        if (onHide != null && plan.foot >= 48.dp && bar < 40.dp) {
            Box(width.height(plan.foot).padding(end = 24.dp), contentAlignment = Alignment.CenterEnd) {
                IconAction(HidaIcons.KeyboardDown, "Hide the keyboard", onHide, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ───────────────────────── Touch ─────────────────────────

/** Where a key stands on the glass, in pixels. */
internal class KeySpot(val index: Int, val row: Int, val action: KeyAction, val left: Float, val top: Float, val right: Float, val bottom: Float)

/** The places of all keys of [rows] in a board [width] wide, its rows [heights] high from [top] down. */
internal class KeyGrid(rows: List<List<PlacedKey>>, width: Float, top: Float, private val heights: List<Float>) {
    /** From one key to the next: the margins and the gaps are the same share of it as on the phone's keyboard. */
    val column: Float = width / 10.28f
    private val gap = column * 0.16f
    private val tops = heights.runningFold(top) { y, h -> y + h }

    val spots: List<KeySpot> = buildList {
        rows.forEachIndexed { r, row ->
            val inset = heights[r] * 0.085f
            for (key in row) {
                val left = column * (0.22f + key.at)
                add(KeySpot(size, r, key.action, left, tops[r] + inset, left + column * key.wide - gap, tops[r + 1] - inset))
            }
        }
    }

    /** The key nearest to [at]: there is no place on the board that belongs to none. Null once the finger is well off it. */
    fun nearest(at: Offset): KeySpot? {
        if (at.y < tops.first() - heights.first() || at.y > tops.last() + heights.last()) return null
        val row = heights.indices.lastOrNull { at.y >= tops[it] } ?: 0
        return spots.filter { it.row == row }.minByOrNull { maxOf(it.left - at.x, at.x - it.right, 0f) }
    }

    /** True while [at] is on [spot] or so little beside it that the finger has not chosen another key. */
    fun holds(spot: KeySpot, at: Offset): Boolean {
        val slip = column * 0.3f
        return at.x in spot.left - slip..spot.right + slip && at.y in spot.top - slip..spot.bottom + slip
    }
}

/** The large copy of the key under a finger: [text] as it would be typed now. */
internal class Bubble(val spot: KeySpot, val text: String)

/** One finger on the board. */
private class Finger(var spot: KeySpot) {
    /** What is to happen if the finger stays: the sign in the corner, or the next delete. */
    var waiting: Job? = null
    var held = false

    /** False once the key was typed early, or left. */
    var live = true
}

/** The keyboard's state, and what its keys do. The callbacks are set again with every composition. */
@Stable
internal class Board {
    var page by mutableIntStateOf(0)
        private set
    var shift by mutableStateOf(Shift.Off)
        private set
    var bubble by mutableStateOf<Bubble?>(null)
        private set

    var onKey: (Char) -> Unit = {}
    var onDelete: () -> Unit = {}
    var onEnter: () -> Unit = {}
    var feel: () -> Unit = {}
    var enabled = true
    var enterEnabled = true
    var secret = false
    var grid: KeyGrid? = null

    private val pressed = ArrayList<MutableState<Boolean>>()
    private val fingers = LinkedHashMap<PointerId, Finger>()
    private var shiftAt = 0L
    private var typedUnderShift = false

    fun pressed(index: Int): MutableState<Boolean> {
        while (pressed.size <= index) pressed += mutableStateOf(false)
        return pressed[index]
    }

    private fun usable(action: KeyAction) = enabled && (action != KeyAction.Enter || enterEnabled)

    /** A key pressed without a finger on it: by TalkBack, a switch or a real keyboard's Enter. */
    fun tap(action: KeyAction): Boolean {
        if (!usable(action)) return false
        feel()
        act(action)
        return true
    }

    fun shown(char: Char): Char = if (shift == Shift.Off) char else char.uppercaseChar()

    private fun act(action: KeyAction, held: Boolean = false) {
        when (action) {
            is KeyAction.Type -> {
                onKey(if (held && action.held != null) action.held else shown(action.char))
                typedUnderShift = true
                if (shift == Shift.Once && fingers.values.none { it.live && it.spot.action == KeyAction.Shift }) shift = Shift.Off
            }
            KeyAction.Shift -> {
                val now = SystemClock.uptimeMillis()
                shift = when (shift) {
                    Shift.Off -> Shift.Once
                    // TalkBack's double taps are slow, and it has said "Shift, on" in between.
                    Shift.Once -> if (now - shiftAt < DOUBLE_TAP_MS || fingers.isEmpty()) Shift.Lock else Shift.Off
                    Shift.Lock -> Shift.Off
                }
                shiftAt = now
            }
            is KeyAction.Page -> page = action.to
            KeyAction.Delete -> onDelete()
            KeyAction.Enter -> onEnter()
        }
    }

    suspend fun listen(input: PointerInputScope, scope: CoroutineScope) = input.awaitPointerEventScope {
        try {
            while (true) {
                for (change in awaitPointerEvent().changes) {
                    val finger = fingers[change.id]
                    when {
                        change.changedToDown() -> {
                            val spot = grid?.nearest(change.position) ?: continue
                            change.consume()
                            if (!usable(spot.action)) continue
                            // Fast typing: the last letter is typed as the next finger lands, so they come in order.
                            for (other in fingers.values) if (other.spot.action is KeyAction.Type) release(other, type = true)
                            val down = Finger(spot)
                            fingers[change.id] = down
                            feel()
                            press(down, scope)
                        }
                        finger == null -> Unit
                        // A touch the system has taken over (a call, the home gesture) comes up consumed, and types nothing.
                        !change.pressed -> {
                            release(finger, type = change.changedToUp())
                            fingers -= change.id
                            change.consume()
                        }
                        else -> {
                            change.consume()
                            slide(finger, change.position, scope)
                        }
                    }
                }
            }
        } finally {
            for (finger in fingers.values) release(finger, type = false)
            fingers.clear()
        }
    }

    private fun press(finger: Finger, scope: CoroutineScope) {
        val spot = finger.spot
        finger.held = false
        pressed(spot.index).value = true
        when (val action = spot.action) {
            is KeyAction.Type -> {
                if (!secret && action.char != ' ') bubble = Bubble(spot, shown(action.char).toString())
                if (action.held != null) finger.waiting = scope.launch {
                    delay(HOLD_MS)
                    finger.held = true
                    if (!secret) bubble = Bubble(spot, action.held.toString())
                }
            }
            KeyAction.Delete -> {
                act(action)
                finger.waiting = scope.launch {
                    delay(HOLD_MS)
                    while (isActive && usable(action)) {
                        act(action)
                        delay(REPEAT_MS)
                    }
                }
            }
            KeyAction.Shift -> {
                act(action)
                typedUnderShift = false
            }
            // These act as the finger lifts, so it can still slide off them.
            is KeyAction.Page, KeyAction.Enter -> Unit
        }
    }

    private fun release(finger: Finger, type: Boolean) {
        if (!finger.live) return
        leave(finger)
        val action = finger.spot.action
        when {
            action == KeyAction.Shift -> if (typedUnderShift && shift == Shift.Once) shift = Shift.Off
            action == KeyAction.Delete || !type || !usable(action) -> Unit
            else -> act(action, finger.held)
        }
    }

    private fun leave(finger: Finger) {
        finger.live = false
        finger.waiting?.cancel()
        pressed(finger.spot.index).value = false
        if (bubble?.spot === finger.spot) bubble = null
    }

    private fun slide(finger: Finger, at: Offset, scope: CoroutineScope) {
        val action = finger.spot.action
        val grid = grid ?: return
        if (!finger.live || action == KeyAction.Shift || action == KeyAction.Delete || grid.holds(finger.spot, at)) return
        if (action !is KeyAction.Type) return leave(finger)
        val next = grid.nearest(at)
        if (next == null) {
            leave(finger)
        } else if (next.index != finger.spot.index && next.action is KeyAction.Type) {
            leave(finger)
            finger.live = true
            finger.spot = next
            press(finger, scope)
        }
    }
}

/** Two taps on shift this close together lock the capitals. */
private const val DOUBLE_TAP_MS = 400L

/** How long a finger stays before a key does its second thing. */
private const val HOLD_MS = 350L
private const val REPEAT_MS = 50L

// ───────────────────────── Drawing ─────────────────────────

/** What the confirm key shows. */
@Immutable
private data class EnterFace(val label: String, val icon: ImageVector, val busy: Boolean)

/**
 * One key: it rounds off and lights up under the finger. The board sees the touches, so here is only what is drawn and
 * what TalkBack and a real keyboard get. Sizes go with the key and not with the phone's font size, or a letter would
 * grow out of it.
 */
@Composable
private fun BoardKey(
    board: Board,
    action: KeyAction,
    pressed: MutableState<Boolean>,
    row: Dp,
    keyColor: Color,
    usable: Boolean,
    flat: Boolean,
    shift: Shift,
    enter: EnterFace?,
) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when {
        !usable -> scheme.onSurface.copy(alpha = if (flat) 0f else 0.12f) to scheme.onSurface.copy(alpha = 0.38f)
        flat -> Color.Transparent to scheme.onSurfaceVariant
        action is KeyAction.Type -> keyColor to scheme.onSurface
        action == KeyAction.Enter -> scheme.tertiary to scheme.onTertiary
        action == KeyAction.Shift && shift != Shift.Off -> scheme.primary to scheme.onPrimary
        else -> scheme.secondaryContainer to scheme.onSecondaryContainer
    }
    val light = if (content.luminance() > 0.5f) Color.White else Color.Black
    val press = animateFloatAsState(if (pressed.value) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "key")
    val inputMode = LocalInputModeManager.current
    var focused by remember { mutableStateOf(false) }
    val spoken = when (action) {
        is KeyAction.Type -> if (action.char == ' ') "Space" else (if (shift == Shift.Off) action.char else action.char.uppercaseChar()).toString()
        KeyAction.Shift -> when (shift) {
            Shift.Off -> "Shift, off"
            Shift.Once -> "Shift, on"
            Shift.Lock -> "Capitals, locked"
        }
        KeyAction.Delete -> "Delete"
        is KeyAction.Page -> action.spoken
        KeyAction.Enter -> enter?.label.orEmpty()
    }
    Box(
        Modifier
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = spoken
                if (usable) onClick { board.tap(action) } else disabled()
            }
            // Only for a real keyboard's arrows and Tab: under a finger no key has the focus.
            .focusProperties { canFocus = usable && inputMode.inputMode == InputMode.Keyboard }
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent {
                val enters = it.key == Key.Enter || it.key == Key.NumPadEnter || it.key == Key.DirectionCenter
                if (enters && it.type == KeyEventType.KeyUp) board.tap(action)
                enters
            }
            .focusable()
            .drawBehind {
                val amount = press.value.coerceIn(0f, 1f)
                val corner = CornerRadius(size.minDimension * lerp(0.28f, 0.5f, amount))
                if (container.alpha > 0f) drawRoundRect(container, cornerRadius = corner)
                if (amount > 0f) drawRoundRect(light, alpha = 0.18f * amount, cornerRadius = corner)
                if (focused) drawRoundRect(scheme.primary, cornerRadius = corner, style = Stroke(2.dp.toPx()))
            },
        contentAlignment = Alignment.Center,
    ) {
        val key = row * 0.83f
        when (action) {
            is KeyAction.Type -> {
                // The sign a held letter types stands in its corner, where the key has room for both.
                val corner = action.held != null && key >= 40.dp
                if (corner) {
                    Text(
                        action.held.toString(), style = keyText(11.dp), color = if (usable) scheme.onSurfaceVariant else content,
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 5.dp),
                    )
                }
                Text(
                    if (action.char == ' ') "space" else (if (shift == Shift.Off) action.char else action.char.uppercaseChar()).toString(),
                    style = keyText(if (action.char == ' ') 14.dp else if (flat) 19.dp else min(23.dp, key * 0.56f)),
                    color = if (action.char == ' ' && usable) scheme.onSurfaceVariant else content,
                    maxLines = 1,
                    softWrap = false,
                    modifier = if (corner) Modifier.offset(y = 3.dp) else Modifier,
                )
            }
            KeyAction.Shift -> Icon(
                when (shift) {
                    Shift.Off -> HidaIcons.Shift
                    Shift.Once -> HidaIcons.ShiftOn
                    Shift.Lock -> HidaIcons.ShiftLock
                },
                null, Modifier.size(24.dp), tint = content,
            )
            KeyAction.Delete -> Icon(HidaIcons.Backspace, null, Modifier.size(22.dp), tint = content)
            is KeyAction.Page -> Text(action.label, style = keyText(16.dp), color = content, maxLines = 1, softWrap = false)
            KeyAction.Enter -> when {
                enter == null -> Unit
                enter.busy -> CircularProgressIndicator(Modifier.size(20.dp), color = content, strokeWidth = 2.dp)
                else -> Icon(enter.icon, null, Modifier.size(24.dp), tint = content)
            }
        }
    }
}

/** The theme's label face, [size] high on the glass whatever the phone's font size. */
@Composable
private fun keyText(size: Dp): TextStyle {
    val sp = with(LocalDensity.current) { size.toSp() }
    return MaterialTheme.typography.titleLarge.copy(fontSize = sp, lineHeight = sp * 1.2f, letterSpacing = 0.sp)
}

/** The letter under the finger once more, large and above it, where the finger doesn't cover it. */
@Composable
private fun KeyBubble(board: Board, row: Dp) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().clearAndSetSemantics {}.background(scheme.primaryContainer, RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(board.bubble?.text.orEmpty(), style = keyText(min(32.dp, row * 0.6f)), color = scheme.onPrimaryContainer, maxLines = 1, softWrap = false)
    }
}
