package app.hida.vault.ui.components

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hida.vault.ui.theme.rememberHaptics
import app.hida.vault.ui.theme.segmentContainerColor
import kotlinx.coroutines.launch

// ───────────────────────── Keys ─────────────────────────

/**
 * A round tonal key, the one the calculator, the PIN pad and the keyboard share: a circle (or a
 * pill when it is wider than tall) that squares off under the finger, Material 3 Expressive's
 * press morph, with the ripple and the tap click.
 */
@Composable
fun TonalKey(
    onClick: () -> Unit,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    label: String? = null,
    enabled: Boolean = true,
    /** Corner, in percent of the shorter side, at rest (50 is a circle or pill) and pressed. */
    restCorner: Int = 50,
    pressedCorner: Int = 26,
    /** Given by a parent that reacts to the press too, as a Material button group does. */
    source: MutableInteractionSource = remember { MutableInteractionSource() },
    face: @Composable () -> Unit,
) {
    val haptics = rememberHaptics()
    val pressed by source.collectIsPressedAsState()
    val corner by animateIntAsState(
        if (pressed) pressedCorner else restCorner, MaterialTheme.motionScheme.fastSpatialSpec(), label = "key",
    )
    Surface(
        onClick = {
            haptics.press()
            onClick()
        },
        modifier = modifier.semantics {
            role = Role.Button
            if (label != null) contentDescription = label
        },
        enabled = enabled,
        shape = RoundedCornerShape(percent = corner.coerceIn(0, 100)),
        // Disabled, as Material's buttons are: onSurface at 12 % for the fill, 38 % for the label.
        color = if (enabled) container else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
        contentColor = if (enabled) content else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        interactionSource = source,
    ) {
        Box(contentAlignment = Alignment.Center) { face() }
    }
}

// ───────────────────────── PIN pad ─────────────────────────

/** PIN length limits. The calculator and the pad take digits; longer secrets use a passphrase. */
const val PIN_MIN = 6
const val PIN_MAX = 10
const val DECOY_MIN = 4

/**
 * True for PINs an attacker tries first: one digit repeated, a straight run up or down
 * (123456, 987654), or a short block repeated (121212, 123123).
 */
fun isWeakPin(pin: String): Boolean {
    if (pin.length < 2 || !pin.all { it.isDigit() }) return false
    if (pin.all { it == pin[0] }) return true
    var up = true
    var down = true
    for (i in 1 until pin.length) {
        val step = (pin[i] - pin[i - 1] + 10) % 10
        if (step != 1) up = false
        if (step != 9) down = false
    }
    if (up || down) return true
    for (block in 2..3) {
        if (pin.length % block != 0 || pin.length == block) continue
        if (pin.chunked(block).all { it == pin.substring(0, block) }) return true
    }
    return false
}

/** An honest, short word on how hard a passphrase is to guess. Null while it is too short. */
fun passphraseHint(text: String): String? {
    if (text.length < PIN_MIN) return null
    val kinds = listOf(
        text.any { it.isLowerCase() }, text.any { it.isUpperCase() },
        text.any { it.isDigit() }, text.any { !it.isLetterOrDigit() },
    ).count { it }
    return when {
        text.toSet().size <= 2 -> "Easy to guess: it is nearly one character repeated."
        text.length >= 16 -> "Strong. Long passphrases are the hardest to guess."
        text.length >= 12 || (text.length >= 10 && kinds >= 3) -> "Good. Longer is stronger still."
        else -> "Fair. A few more characters would make it much stronger."
    }
}

/** The keys of every PIN pad, so a PIN is typed in the same place wherever it is asked for. */
val PinKeyHeight = 68.dp

/** The same where the window is short. */
val PinKeyHeightCompact = 56.dp

/**
 * The one PIN pad: onboarding, the keypad unlock screen and the secret dialogs in Settings. A
 * PIN is never typed on the system keyboard, which keyboard apps can record. Layout: 1 to 9,
 * then delete, 0 and the filled confirm key, where the calculator keeps "=".
 */
@Composable
fun PinPad(
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    onEnter: () -> Unit,
    enterLabel: String,
    modifier: Modifier = Modifier,
    enterEnabled: Boolean = true,
    enabled: Boolean = true,
    keyHeight: Dp = PinKeyHeight,
    keyColor: Color = segmentContainerColor,
) {
    val scheme = MaterialTheme.colorScheme
    val digitStyle = KeyDigit.fitKey(keyHeight)
    val digit: @Composable RowScope.(Char) -> Unit = { c ->
        TonalKey({ onDigit(c) }, keyColor, scheme.onSurface, Modifier.weight(1f).height(keyHeight), enabled = enabled) {
            Text(c.toString(), style = digitStyle)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in listOf("123", "456", "789")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (c in row) digit(c) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TonalKey(onDelete, scheme.secondaryContainer, scheme.onSecondaryContainer, Modifier.weight(1f).height(keyHeight), label = "Delete", enabled = enabled) {
                Icon(HidaIcons.Backspace, null, Modifier.size(26.dp))
            }
            digit('0')
            TonalKey(onEnter, scheme.tertiary, scheme.onTertiary, Modifier.weight(1f).height(keyHeight), enabled = enabled && enterEnabled) {
                KeyLabel(enterLabel, MaterialTheme.typography.titleMedium.fitKey(keyHeight, 0.4f))
            }
        }
    }
}

/**
 * [this], no taller than [fraction] of a key [height] high. The keys have fixed sizes, so a
 * large system font would otherwise push a label out of its key.
 */
@Composable
private fun TextStyle.fitKey(height: Dp, fraction: Float = 0.5f): TextStyle {
    val density = LocalDensity.current
    val limit = height * fraction
    if (!fontSize.isSp || with(density) { fontSize.toDp() } <= limit) return this
    val capped = with(density) { limit.toSp() }
    return copy(fontSize = capped, lineHeight = capped * 1.15f)
}

/** A word on a key ("Enter", "Checking"): one line that shrinks to the key's width before it would be cut. */
@Composable
private fun KeyLabel(text: String, style: TextStyle) {
    // The floor is a size on the glass, not in sp: at a 200 % font 8 sp would already be too wide.
    val floor = with(LocalDensity.current) { 9.dp.toSp() }
    Text(
        text,
        style = style,
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = floor, maxFontSize = style.fontSize, stepSize = 0.5.sp),
        modifier = Modifier.padding(horizontal = 6.dp),
    )
}

/** Digits on round keys: the size Google Calculator sets them at, in the system face. */
val KeyDigit = TextStyle(fontSize = 28.sp, lineHeight = 32.sp)

/** Dots that fill as digits are typed during setup. Never shown on an unlock screen. */
@Composable
fun PinDots(count: Int, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val slots = count.coerceIn(PIN_MIN, PIN_MAX)
    Row(
        modifier
            .fillMaxWidth()
            .height(20.dp)
            .clearAndSetSemantics {
                contentDescription = "$count ${if (count == 1) "digit" else "digits"} entered"
                liveRegion = LiveRegionMode.Polite
            },
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(slots) { i ->
            val filled = i < count
            Box(
                Modifier
                    .size(14.dp)
                    .background(if (filled) scheme.primary else Color.Transparent, CircleShape)
                    .border(2.dp, if (filled) scheme.primary else scheme.outline, CircleShape),
            )
        }
    }
}

/**
 * The field showing a secret as it is typed on the in-app pad or keyboard: dots by default, the
 * characters while the eye is open. There is no text field behind it, so no keyboard app,
 * clipboard or autofill service ever sees the secret.
 */
@Composable
fun SecretBox(
    value: String,
    shown: Boolean,
    onToggleShown: () -> Unit,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    placeholder: String = "",
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .border(if (error) 2.dp else 1.dp, if (error) scheme.error else scheme.outline, MaterialTheme.shapes.small)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val text = when {
            value.isEmpty() -> placeholder
            shown -> value
            else -> "\u2022".repeat(value.length)
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontFamily = if (shown) FontFamily.Monospace else FontFamily.Default,
                letterSpacing = if (shown || value.isEmpty()) 0.sp else 3.sp,
            ),
            color = if (value.isEmpty()) scheme.onSurfaceVariant else scheme.onSurface,
            maxLines = 1,
            modifier = Modifier
                .weight(1f)
                .clearAndSetSemantics {
                    contentDescription = "${value.length} ${if (value.length == 1) "character" else "characters"} entered"
                    liveRegion = LiveRegionMode.Polite
                },
        )
        IconAction(
            if (shown) HidaIcons.VisibilityOff else HidaIcons.Visibility,
            if (shown) "Hide" else "Show",
            onToggleShown,
            tint = scheme.onSurfaceVariant,
        )
    }
}

// ───────────────────────── Zoom ─────────────────────────

/** Zoom and pan of one photo or video. Scale 1 is fitted to the screen. */
@Stable
class ZoomState(private val maxScale: Float = 5f) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    internal var size by mutableStateOf(IntSize.Zero)

    val isZoomed: Boolean get() = scale > 1.01f

    private fun clamp(o: Offset, s: Float): Offset {
        val maxX = size.width * (s - 1f) / 2f
        val maxY = size.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    /** Zooms by [zoom] about [centroid] (the fingers stay over the same part of the picture) and pans. */
    internal fun transform(centroid: Offset, pan: Offset, zoom: Float) {
        val next = (scale * zoom).coerceIn(1f, maxScale)
        val focal = centroid - Offset(size.width / 2f, size.height / 2f)
        val moved = focal - (focal - offset) * (next / scale) + pan
        scale = next
        offset = if (next <= 1f) Offset.Zero else clamp(moved, next)
    }

    /** Double tap: zoom in on the tapped spot, or back out. Eases in and out over 240 ms. */
    internal suspend fun toggle(tap: Offset) {
        val fromScale = scale
        val fromOffset = offset
        val toScale = if (isZoomed) 1f else 2.5f
        val focal = tap - Offset(size.width / 2f, size.height / 2f)
        val toOffset = if (toScale == 1f) Offset.Zero else clamp(focal * -(toScale - 1f), toScale)
        Animatable(0f).animateTo(1f, tween(240)) {
            scale = fromScale + (toScale - fromScale) * value
            offset = fromOffset + (toOffset - fromOffset) * value
        }
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }
}

/**
 * Pinch to zoom about the fingers, drag to pan while zoomed, double tap to zoom on a spot,
 * single tap for [onTap]. At scale 1 a one-finger drag is left alone, so a pager or a
 * pull-to-close around this still gets it.
 */
@Composable
fun Modifier.zoomable(state: ZoomState, onTap: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val currentOnTap by rememberUpdatedState(onTap)
    return this
        .onSizeChanged { state.size = it }
        .pointerInput(state) {
            detectTapGestures(
                onTap = { currentOnTap() },
                onDoubleTap = { position -> scope.launch { state.toggle(position) } },
            )
        }
        .pointerInput(state) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                do {
                    val event = awaitPointerEvent()
                    val fingers = event.changes.count { it.pressed }
                    if (fingers >= 2 || state.isZoomed) {
                        state.transform(event.calculateCentroid(useCurrent = false), event.calculatePan(), event.calculateZoom())
                        event.changes.forEach { if (it.pressed) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }
        .graphicsLayer {
            scaleX = state.scale
            scaleY = state.scale
            translationX = state.offset.x
            translationY = state.offset.y
        }
}
