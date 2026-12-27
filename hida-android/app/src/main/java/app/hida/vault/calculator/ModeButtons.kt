package app.hida.vault.calculator

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.hida.vault.calculator.convert.UnitCategory
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.theme.rememberHaptics

/** The height of the mode buttons, and the width of one that shows its icon alone. */
internal val ModeButtonSize = 48.dp

/**
 * Google Calculator 10's three buttons above the keys: the standard keys, the scientific ones, and
 * the converter, which shows its category while it is on.
 */
@Composable
internal fun ModeButtons(mode: CalcMode, category: UnitCategory?, onPick: (CalcMode) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .height(ModeButtonSize)
            .background(scheme.surfaceContainerHigh, CircleShape)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CalcPressLight {
            ModeButton(HidaIcons.ModeBasic, 28.dp, "Basic mode", mode == CalcMode.BASIC, { onPick(CalcMode.BASIC) })
            ModeButton(HidaIcons.ModeScientific, 20.dp, "Scientific mode", mode == CalcMode.SCIENTIFIC, { onPick(CalcMode.SCIENTIFIC) })
            val shown = category.takeIf { mode == CalcMode.CONVERT }
            ModeButton(
                // Once a category has been picked, its icon stays when another mode is on.
                category?.icon ?: HidaIcons.ModeConvert, 20.dp,
                if (shown != null) "Unit conversion mode, ${shown.label}" else "Unit conversion mode",
                mode == CalcMode.CONVERT, { onPick(CalcMode.CONVERT) }, label = shown?.label,
            )
        }
    }
}

@Composable
private fun ModeButton(icon: ImageVector, iconSize: Dp, spoken: String, selected: Boolean, onClick: () -> Unit, label: String? = null) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val source = remember { MutableInteractionSource() }
    // The highlight jumps to the mode picked: seen frame by frame, the real app has no fade here.
    val fill = if (selected) scheme.secondary else Color.Transparent
    val content = if (selected) scheme.onSecondary else scheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxHeight()
            .widthIn(min = ModeButtonSize)
            .clip(CircleShape)
            .background(fill)
            .selectable(selected, source, CalcRipple, role = Role.Tab) {
                haptics.press()
                onClick()
            }
            .semantics { contentDescription = spoken }
            .animateContentSize(tween(150, easing = FastOutSlowInEasing))
            .padding(horizontal = if (label != null) 14.dp else 0.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(if (label == null) Modifier.size(ModeButtonSize) else Modifier, contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(iconSize), tint = content)
        }
        if (label != null) {
            Text(
                label, style = fixedSize(MaterialTheme.typography.labelLarge, 20.dp).copy(letterSpacing = 0.04.em), color = content, maxLines = 1,
                modifier = Modifier.padding(start = 8.dp).clearAndSetSemantics { },
            )
        }
    }
}

/** [style], but never larger than [most]: these controls sit in the display's measured space. */
@Composable
internal fun fixedSize(style: TextStyle, most: Dp): TextStyle = with(LocalDensity.current) {
    if (style.fontSize.toDp() > most) style.copy(fontSize = most.toSp(), lineHeight = (most * 1.35f).toSp()) else style
}

/** The note that points out the converter, until "Done" or the first key. */
@Composable
internal fun ConverterTip(onDone: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    Column(modifier) {
        Column(
            Modifier
                .widthIn(max = 296.dp)
                .background(scheme.tertiary, RoundedCornerShape(28.dp))
                .padding(start = 18.dp, top = 16.dp, end = 16.dp, bottom = 10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(HidaIcons.ModeConvert, null, Modifier.padding(top = 2.dp).size(26.dp), tint = scheme.onTertiary)
                Text(
                    "Convert units and currency instantly.",
                    style = fixedSize(MaterialTheme.typography.bodyMedium, 16.dp), color = scheme.onTertiary,
                )
            }
            TextButton(
                onClick = {
                    haptics.press()
                    onDone()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.onTertiary),
                modifier = Modifier.align(Alignment.End),
            ) { Text("Done", style = fixedSize(MaterialTheme.typography.labelLarge, 16.dp)) }
        }
        // The tail, over the converter's button.
        Spacer(
            Modifier
                .offset(x = 104.dp)
                .size(width = 16.dp, height = 8.dp)
                .background(scheme.tertiary, GenericShape { size, _ ->
                    lineTo(size.width, 0f)
                    lineTo(size.width / 2, size.height)
                    close()
                }),
        )
    }
}
