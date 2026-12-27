package app.hida.vault.calculator

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.hida.vault.calculator.convert.CalcUnit
import app.hida.vault.calculator.convert.Converted
import app.hida.vault.calculator.engine.Evaluate
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.theme.rememberHaptics

/** What the converter's display needs beside the typed amount. */
internal class ConverterView(
    val from: CalcUnit,
    val to: CalcUnit,
    /** Opens the unit list for the upper unit (true) or the lower. */
    val onPickUnit: (upper: Boolean) -> Unit,
    val onSwap: () -> Unit,
)

/**
 * The converter's display, measured on Google Calculator 10: each unit's button above its amount,
 * the typed one over the converted one, and a line with the swap button between. The sizes are in
 * dp and centred in the space there is; a display too low for them shrinks them in step.
 * [sideBySide], for a phone on its side, puts all of it on one line.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConverterDisplay(controller: CalcController, view: ConverterView, modifier: Modifier = Modifier, sideBySide: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val haptics = rememberHaptics()
    BoxWithConstraints(modifier) {
        val full = if (sideBySide) 48.dp else 237.dp
        val scale = ((maxHeight - 4.dp) / full).coerceIn(0.3f, 1f)
        val row = 48.dp * scale
        val gap = 6.dp * scale
        val most = min(AmountSize, row / LineHeight)
        val least = min(20.dp, most)
        val error = controller.error

        val fromButton = @Composable { UnitButton(view.from, "From", row) { view.onPickUnit(true) } }
        val toButton = @Composable { UnitButton(view.to, "To", row) { view.onPickUnit(false) } }
        val typed = @Composable { width: Dp ->
            Box(Modifier.fillMaxWidth().height(row), contentAlignment = Alignment.CenterEnd) {
                val answer = controller.result
                if (answer != null) {
                    // "=" leaves the amount looking as if it had been typed, as in the real app.
                    ResultLine(
                        controller, answer, width, most, least, scheme.onSurface, { haptics.heavy() }, resultMenu(controller, answer, context),
                        live = false, weight = FontWeight.Light, cursor = true,
                    )
                } else {
                    FormulaLine(controller, width, most, least, context, FontWeight.Light)
                }
            }
        }
        val converted = @Composable { width: Dp ->
            Box(Modifier.fillMaxWidth().height(row), contentAlignment = Alignment.CenterEnd) {
                val amount = controller.converted
                when {
                    error != null -> ErrorLine(error, width, most, least)
                    amount is Converted.Value ->
                        ResultLine(controller, amount.value, width, most, least, scheme.tertiary, { haptics.heavy() }, resultMenu(controller, amount.value, context), live = true)
                    amount is Converted.DividesByZero -> ErrorLine(Evaluate.DIVIDE_BY_ZERO, width, most, least)
                }
            }
        }
        val swap = @Composable { place: Modifier ->
            IconButton(
                onClick = {
                    haptics.press()
                    view.onSwap()
                },
                shapes = IconButtonDefaults.shapes(),
                modifier = place.size(48.dp),
            ) { Icon(HidaIcons.SwapVert, "Swap units", Modifier.size(24.dp).rotate(if (sideBySide) 90f else 0f), tint = scheme.onSurfaceVariant) }
        }

        if (sideBySide) {
            // Each unit's button in front of its amount, all on one line.
            Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fromButton()
                    BoxWithConstraints(Modifier.weight(1f)) { typed(maxWidth) }
                }
                swap(Modifier.layout { button, _ ->
                    // Its touch area reaches over the gaps beside it.
                    val placed = button.measure(Constraints.fixed(48.dp.roundToPx(), 48.dp.roundToPx()))
                    layout(32.dp.roundToPx(), placed.height) { placed.place(-8.dp.roundToPx(), 0) }
                })
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    toButton()
                    BoxWithConstraints(Modifier.weight(1f)) { converted(maxWidth) }
                }
            }
        } else {
            val rule = 16.dp * scale
            // 12 dp more above than below, where there is room for it.
            val top = ((maxHeight - full * scale) / 2 + 6.dp).coerceIn(0.dp, maxHeight - full * scale)
            val width = maxWidth - 68.dp
            Column(Modifier.padding(start = 52.dp, end = 16.dp).offsetTo(top), horizontalAlignment = Alignment.End) {
                fromButton()
                Spacer(Modifier.height(gap))
                typed(width)
                Box(Modifier.padding(vertical = rule).fillMaxWidth().height(1.dp).background(scheme.outlineVariant))
                toButton()
                Spacer(Modifier.height(gap))
                converted(width)
            }
            // Beside the line, whose middle it shares.
            swap(Modifier.padding(start = 4.dp).offsetTo(top + (row * 2 + gap + rule) + 0.5.dp - 24.dp))
        }
    }
}

/** The amounts' size, as measured upright and on its side. */
private val AmountSize = 37.dp

@Composable
private fun ErrorLine(message: String, width: Dp, most: Dp, least: Dp) {
    AutoSizeLine(
        message, width, most * 0.7f, min(least, most * 0.7f), MaterialTheme.colorScheme.error,
        Modifier.clearAndSetSemantics {
            contentDescription = message
            liveRegion = LiveRegionMode.Polite
        },
    )
}

@Composable
private fun UnitButton(unit: CalcUnit, side: String, height: Dp, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    Surface(
        onClick = {
            haptics.press()
            onClick()
        },
        shape = CircleShape,
        color = scheme.surfaceContainerHighest,
        contentColor = scheme.onSurface,
        modifier = Modifier.height(height).padding(vertical = height / 24).semantics { contentDescription = "$side ${unit.name} (${unit.symbol}). Change unit" },
    ) {
        Row(Modifier.padding(horizontal = 12.dp).clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            unit.flag?.let { Text(it, style = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.copy(fontSize = 20.dp.toSp()) }, modifier = Modifier.padding(end = 8.dp)) }
            Text(unit.label, style = fixedSize(MaterialTheme.typography.bodyMedium, height * 0.4f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun Modifier.offsetTo(y: Dp): Modifier = offset { IntOffset(0, y.roundToPx()) }
