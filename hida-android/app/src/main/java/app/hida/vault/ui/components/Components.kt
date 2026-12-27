package app.hida.vault.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.font.FontWeight
import app.hida.vault.ui.theme.LocalTitleFaces
import app.hida.vault.ui.theme.balanced
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.hida.vault.ui.theme.rememberHaptics
import app.hida.vault.ui.theme.IconHue
import app.hida.vault.ui.theme.colors
import app.hida.vault.ui.theme.segmentContainerColor
import app.hida.vault.ui.theme.segmentInsetColor
import app.hida.vault.ui.theme.segmentOnColor

// ───────────────────────── Top bar ─────────────────────────

/**
 * The small top bar of the viewers and the PIN pages, where the page has no room to give; the vault's own pages have
 * [PullHeader]. It sits on the page colour, with no tint when scrolled.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HidaTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    fileName: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val fill = MaterialTheme.colorScheme.background
    val colors = TopAppBarDefaults.topAppBarColors(containerColor = fill, scrolledContainerColor = fill)
    val name: @Composable () -> Unit = {
        // Mostly a file's name, which says what it is at its end as well as its start.
        Text(
            title, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            // A page's name looks as it does on the pages whose title is pulled down (PullHeader).
            style = if (fileName) MaterialTheme.typography.titleMedium
            else MaterialTheme.typography.titleLarge.copy(fontFamily = LocalTitleFaces.current[0], fontWeight = FontWeight.Medium),
        )
    }
    val navigation: @Composable () -> Unit = {
        if (onBack != null) IconAction(HidaIcons.ArrowBack, "Back", onBack)
    }
    if (subtitle.isNullOrBlank()) {
        TopAppBar(title = name, modifier = modifier, navigationIcon = navigation, actions = actions, colors = colors)
    } else {
        TopAppBar(
            title = name,
            subtitle = {
                Text(
                    subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = if (fileName) MaterialTheme.typography.bodySmall else LocalTextStyle.current,
                )
            },
            modifier = modifier,
            navigationIcon = navigation,
            actions = actions,
            colors = colors,
        )
    }
}

/** An icon button with the tap click (the heavy one if [heavy]) and a spoken name; its shape squares off while pressed. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun IconAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LocalContentColor.current,
    heavy: Boolean = false,
) {
    val haptics = rememberHaptics()
    IconButton(
        onClick = {
            if (heavy) haptics.heavy() else haptics.press()
            onClick()
        },
        shapes = IconButtonDefaults.shapes(),
        modifier = modifier,
        enabled = enabled,
    ) {
        Icon(icon, contentDescription = label, tint = if (enabled) tint else tint.copy(alpha = 0.38f))
    }
}

// ───────────────────────── Segmented lists ─────────────────────────

/** Where a row sits in its [SegmentedGroup]; decides its corners. */
data class GroupPosition(val index: Int, val count: Int)

/** Collects the rows of a [SegmentedGroup]; `if (x) item { }` keeps conditional rows simple. */
class SegmentScope internal constructor() {
    internal val rows = mutableListOf<@Composable (GroupPosition) -> Unit>()
    fun item(content: @Composable (GroupPosition) -> Unit) {
        rows += content
    }
}

/**
 * A Material 3 Expressive segmented list: each row is its own surface, 2 dp apart, with large
 * outer and small inner corners that round off while pressed.
 */
@Composable
fun SegmentedGroup(modifier: Modifier = Modifier, title: String? = null, content: SegmentScope.() -> Unit) {
    val rows = SegmentScope().apply(content).rows
    if (rows.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        if (title != null) GroupTitle(title)
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            rows.forEachIndexed { index, row -> row(GroupPosition(index, rows.size)) }
        }
    }
}

/** The label above a group, inset to line up with the rows' text. */
@Composable
fun GroupTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 8.dp).semantics { heading() },
    )
}

private val GroupOuterCorner = 24.dp
private val GroupInnerCorner = 4.dp

/** 24 dp outside corners and 4 dp between rows; a pressed row rounds off fully. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun segmentShapes(position: GroupPosition): ListItemShapes {
    val first = position.index == 0
    val last = position.index == position.count - 1
    val shape = RoundedCornerShape(
        topStart = if (first) GroupOuterCorner else GroupInnerCorner,
        topEnd = if (first) GroupOuterCorner else GroupInnerCorner,
        bottomStart = if (last) GroupOuterCorner else GroupInnerCorner,
        bottomEnd = if (last) GroupOuterCorner else GroupInnerCorner,
    )
    val round = RoundedCornerShape(GroupOuterCorner)
    return ListItemDefaults.shapes(shape = shape, selectedShape = round, pressedShape = round)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun segmentColors(on: Boolean = false): ListItemColors {
    val container by animateColorAsState(
        if (on) segmentOnColor else segmentContainerColor, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "row",
    )
    return ListItemDefaults.segmentedColors(containerColor = container, disabledContainerColor = segmentContainerColor)
}

/** What a row keeps free round its content; Material's own 10 dp made every page longer than it had to be. */
internal val SegmentRowPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

/**
 * The least a row stands: comfortably over the 48 dp a finger needs. Naming it also takes away
 * Material's own taller minimum for two and three lines; a row is as tall as what it says.
 */
internal val SegmentRowMinHeight = 56.dp

/**
 * The soft edge under a top bar: a strip of the page's colour just below the bar that thins out to
 * nothing, drawn over the content there, so rows passing under the bar dissolve into it. [strength]
 * is 0 at rest, when nothing is drawn, and is read while drawing.
 */
internal fun Modifier.scrollEdge(color: Color, strength: (depth: Float) -> Float): Modifier = drawWithCache {
    val depth = ScrollEdgeDepth.toPx()
    // An even S-curve, with no step anywhere for the eye to read as a line or a shadow.
    val fade = Brush.verticalGradient(
        0f to color,
        0.15f to color.copy(alpha = 0.94f),
        0.35f to color.copy(alpha = 0.72f),
        0.5f to color.copy(alpha = 0.5f),
        0.65f to color.copy(alpha = 0.28f),
        0.85f to color.copy(alpha = 0.06f),
        1f to color.copy(alpha = 0f),
        startY = 0f, endY = depth,
    )
    onDrawWithContent {
        drawContent()
        val shown = strength(depth).coerceIn(0f, 1f)
        // In a space of its own: a gradient is not drawn as one where the bar itself has no height.
        if (shown > 0f) inset(left = 0f, top = size.height, right = 0f, bottom = -depth) { drawRect(fade, alpha = shown) }
    }
}

/** How far the soft edge reaches: over half a row, long enough that a row dissolves instead of looking shaded. */
internal val ScrollEdgeDepth = 44.dp

/** A soft glow from the top of a first-run or unlock page in the accent container, behind everything; none on pure black, which stays black. */
@Composable
fun Modifier.stageWash(): Modifier {
    val color = MaterialTheme.colorScheme.primaryContainer
    if (MaterialTheme.colorScheme.background == Color.Black) return this
    return drawBehind { drawRect(Brush.verticalGradient(0f to color.copy(alpha = 0.16f), 0.55f to Color.Transparent)) }
}

/** A row's leading symbol: in a round badge of its own colour ([hue]), or plain in [tint] where a menu's rows are all alike. */
@Composable
fun RowIcon(icon: ImageVector, hue: IconHue, enabled: Boolean = true) {
    val colors = hue.colors()
    Box(
        Modifier.size(40.dp).graphicsLayer { alpha = if (enabled) 1f else 0.38f }.background(colors.container, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = colors.ink) }
}

/** A plain 24 dp symbol in the accent, for the rows of a menu or a sheet. */
@Composable
fun RowIcon(icon: ImageVector, tint: Color = MaterialTheme.colorScheme.primary) {
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = tint)
    }
}

/**
 * One setting: icon, name, and at most one control or value at the end. The explanation of a
 * setting lives on its detail page, not under its name.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingRow(
    position: GroupPosition,
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    supporting: String? = null,
    enabled: Boolean = true,
    hue: IconHue = IconHue.Blue,
    titleColor: Color = Color.Unspecified,
    /** A switch that is on: the row takes on some of the accent, so what is on can be told at a glance. */
    on: Boolean = false,
    /** Whether the row leads to a page, which an arrow at its end says. */
    opens: Boolean = value != null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val haptics = rememberHaptics()
    // At a large font size a value beside the name would squeeze both; it goes under the name.
    val stacked = value != null && trailing == null && supporting == null && LocalDensity.current.fontScale >= 1.3f
    SegmentedListItem(
        verticalAlignment = Alignment.CenterVertically,
        onClick = {
            haptics.press()
            onClick()
        },
        modifier = modifier.heightIn(min = SegmentRowMinHeight),
        enabled = enabled,
        shapes = segmentShapes(position),
        colors = segmentColors(on),
        contentPadding = SegmentRowPadding,
        leadingContent = leading ?: { RowIcon(icon, hue, enabled) },
        supportingContent = (if (stacked) value else supporting)?.let { { Text(it) } },
        trailingContent = trailing ?: if (!opens) null else {
            {
                // What the setting is now, in the accent, and an arrow: the row opens a page.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (value != null && !stacked) Text(
                        value,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 132.dp),
                    )
                    Icon(HidaIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    ) { Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor) }
}

/**
 * A setting that is a switch and has a page of its own to explain it: the switch flips it, and the rest of the row,
 * on the other side of a fine line, opens the page ([onOpen]).
 */
@Composable
fun SwitchPageRow(
    position: GroupPosition,
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onOpen: () -> Unit,
    hue: IconHue = IconHue.Blue,
    /** Only for something in the way of the switch, never to explain it. */
    supporting: String? = null,
) {
    SettingRow(
        position, icon, title, onClick = onOpen, supporting = supporting, hue = hue, on = checked,
        trailing = {
            val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
            HidaSwitch(
                checked, onCheckedChange,
                Modifier
                    // Two things to tap, so TalkBack stops at both: the switch has to say what it switches.
                    .semantics { contentDescription = title }
                    // In the gap the row keeps before the switch anyway, so a long name has no less room for it.
                    .drawBehind {
                        val x = if (layoutDirection == LayoutDirection.Ltr) -10.dp.toPx() else size.width + 10.dp.toPx()
                        val half = 16.dp.toPx()
                        drawLine(line, Offset(x, center.y - half), Offset(x, center.y + half), 1.dp.toPx())
                    },
            )
        },
    )
}

/** A setting that is a switch, on the page that explains it: the whole row flips it. */
@Composable
fun SwitchRow(
    position: GroupPosition,
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hue: IconHue = IconHue.Blue,
    /** Only for something in the way of the switch, never to explain it. */
    supporting: String? = null,
) {
    SettingRow(
        position, icon, title, onClick = { onCheckedChange(!checked) }, supporting = supporting,
        // The row takes the tap, not the switch in it, so the row is what tells TalkBack "on" or "off".
        modifier = modifier.semantics(mergeDescendants = true) {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        },
        enabled = enabled,
        hue = hue,
        on = checked && enabled,
        trailing = { HidaSwitch(checked, onCheckedChange = null, enabled = enabled) },
    )
}

/** A setting with a few short answers, all of them on the row: its name, and under it one button for each of [options]. */
@Composable
fun <T> ChoiceRow(
    position: GroupPosition,
    icon: ImageVector,
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onPick: (T) -> Unit,
    hue: IconHue = IconHue.Blue,
    /** Only for something in the way of the choice, never to explain it. */
    supporting: String? = null,
) {
    ChoiceCard(position, icon, title, hue, supporting) { ChoiceButtons(title, options, selected, onPick) }
}

/** The frame of a [ChoiceRow], for a row of a [SegmentedGroup] that holds more than one line. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChoiceCard(position: GroupPosition, icon: ImageVector, title: String, hue: IconHue, supporting: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = segmentShapes(position).shape, color = segmentContainerColor, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RowIcon(icon, hue)
                Column {
                    Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}

/**
 * Connected buttons, one of them pressed in. All are equally wide and their names equally large: as large as the longest
 * has room for. Under each other where that would make them too small to read.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> ChoiceButtons(label: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, enabled: Boolean = true) = BoxWithConstraints {
    val haptics = rememberHaptics()
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val full = MaterialTheme.typography.labelLarge
    val fits = remember(measurer, full, density, options, maxWidth) {
        with(density) {
            val room = (maxWidth - ButtonGroupDefaults.ConnectedSpaceBetween * (options.size - 1)).toPx() / options.size - 2 * ChoicePadding.toPx() - 1f
            room / options.maxOf { measurer.measure(it.second, full, maxLines = 1, softWrap = false).size.width }
        }
    }
    val stacked = density.fontScale >= 1.5f || fits < 0.85f
    val style = if (stacked || fits >= 1f) full else full.copy(fontSize = full.fontSize * fits)
    val colors = ToggleButtonDefaults.colors(containerColor = segmentInsetColor, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
    val button: @Composable (Int, Modifier) -> Unit = { index, modifier ->
        val (value, name) = options[index]
        ToggleButton(
            checked = value == selected,
            onCheckedChange = {
                if (value != selected) {
                    haptics.select()
                    onPick(value)
                }
            },
            modifier = modifier.semantics { role = Role.RadioButton },
            enabled = enabled,
            shapes = when {
                stacked -> ToggleButtonDefaults.shapesFor(ButtonDefaults.MinHeight)
                index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                index == options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            },
            colors = colors,
            contentPadding = PaddingValues(horizontal = ChoicePadding, vertical = 8.dp),
        ) { Text(name, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    val group = Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = label }
    if (stacked) {
        Column(group, verticalArrangement = Arrangement.spacedBy(4.dp)) { for (index in options.indices) button(index, Modifier.fillMaxWidth()) }
    } else {
        Row(group, horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
            for (index in options.indices) button(index, Modifier.weight(1f))
        }
    }
}

private val ChoicePadding = 6.dp

/** The app's switch: a tick in the thumb while on. */
@Composable
fun HidaSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = rememberHaptics()
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { change ->
            { value ->
                haptics.press()
                change(value)
            }
        },
        modifier = modifier,
        thumbContent = if (checked) {
            { Icon(HidaIcons.Check, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
        } else {
            null
        },
        enabled = enabled,
    )
}

/**
 * One option of a single choice, as a row of a [SegmentedGroup]: a radio button at the start, the
 * name and an optional line of explanation. TalkBack hears a radio button and its state.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RadioRow(
    position: GroupPosition,
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
) {
    val haptics = rememberHaptics()
    SegmentedListItem(
        verticalAlignment = Alignment.CenterVertically,
        // The chosen row fills with the accent container and rounds off.
        selected = selected,
        onClick = {
            if (!selected) haptics.select()
            onClick()
        },
        modifier = modifier.heightIn(min = SegmentRowMinHeight).semantics(mergeDescendants = true) {
            role = Role.RadioButton
            this.selected = selected
        },
        enabled = enabled,
        shapes = segmentShapes(position),
        colors = segmentColors(),
        contentPadding = SegmentRowPadding,
        leadingContent = {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { RadioButton(selected = selected, onClick = null) }
        },
        supportingContent = supporting?.let { { Text(it) } },
    ) { Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else Color.Unspecified) }
}

/** Plain explanation under or above a group, inset to line up with the rows' text. */
@Composable
fun GroupNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

/** What a setting's page is about: its symbol on an expressive shape, then what it does. */
@Composable
fun PageIntro(icon: ImageVector, text: String, hue: IconHue) {
    val colors = hue.colors()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HeroBadge(icon, 96.dp, container = colors.container, content = colors.ink)
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge.balanced(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 360.dp),
        )
    }
}

/** Something to know before relying on a setting, on a card of its own. */
@Composable
fun NoteCard(text: String) {
    SegmentCard {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(HidaIcons.Info, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A card that is not a list row (an explanation, a picker), shaped and coloured like one. */
@Composable
fun SegmentCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(GroupOuterCorner),
        color = segmentContainerColor,
        modifier = modifier.fillMaxWidth(),
    ) { Column(content = content) }
}

// ───────────────────────── Buttons ─────────────────────────

enum class ButtonEmphasis { FILLED, TONAL, OUTLINED }

/**
 * A full-width action at the Material 3 Expressive medium size, its shape morphing on press.
 * While [loading] the label gives way to a loading indicator and taps are ignored. [heavy] is for a big moment, such
 * as locking the vault: a tap gives the heavy click.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WideButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    emphasis: ButtonEmphasis = ButtonEmphasis.FILLED,
    enabled: Boolean = true,
    loading: Boolean = false,
    destructive: Boolean = false,
    heavy: Boolean = destructive,
) {
    val haptics = rememberHaptics()
    val click = {
        if (!loading) {
            if (heavy) haptics.heavy() else haptics.press()
            onClick()
        }
    }
    val height = ButtonDefaults.MediumContainerHeight
    val content: @Composable () -> Unit = {
        if (loading) {
            LoadingIndicator(
                Modifier.size(ButtonDefaults.iconSizeFor(height)).semantics { contentDescription = text },
                color = LocalContentColor.current,
            )
        } else {
            if (icon != null) {
                Icon(icon, null, Modifier.size(ButtonDefaults.iconSizeFor(height)))
                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
            }
            // Two lines at most, so a large system font wraps the label instead of cutting it off.
            Text(text, style = ButtonDefaults.textStyleFor(height), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
    val sized = modifier.fillMaxWidth().heightIn(min = height)
    val shapes = ButtonDefaults.shapesFor(height)
    val padding = ButtonDefaults.contentPaddingFor(height)
    val scheme = MaterialTheme.colorScheme
    when (emphasis) {
        ButtonEmphasis.FILLED -> Button(
            click, shapes = shapes, modifier = sized, enabled = enabled, contentPadding = padding,
            colors = if (destructive) ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError)
            else ButtonDefaults.buttonColors(),
        ) { content() }
        ButtonEmphasis.TONAL -> FilledTonalButton(click, shapes = shapes, modifier = sized, enabled = enabled, contentPadding = padding) { content() }
        ButtonEmphasis.OUTLINED -> OutlinedButton(click, shapes = shapes, modifier = sized, enabled = enabled, contentPadding = padding) { content() }
    }
}

// ───────────────────────── States ─────────────────────────

/** The Material 3 Expressive shapes the app's badges use, one per kind of moment. */
object BadgeShapes {
    /** A page's symbol: a setting's page and empty states. */
    val Scallop: Shape
        @OptIn(ExperimentalMaterial3ExpressiveApi::class)
        @Composable get() = MaterialShapes.Cookie9Sided.toShape()

    /** A choice on the first-run pages. */
    val Soft: Shape
        @OptIn(ExperimentalMaterial3ExpressiveApi::class)
        @Composable get() = MaterialShapes.Cookie6Sided.toShape()
}

/** A symbol on a Material 3 Expressive shape: the head of a setting's page, or an empty state. */
@Composable
fun HeroBadge(
    icon: ImageVector,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = BadgeShapes.Scallop,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    content: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    Box(modifier.size(size).background(container, shape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(size * 0.46f), tint = content)
    }
}

/** Empty and error states: a symbol on a soft badge, one line that says what is (not) here, one of help. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StatePanel(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onColor: Color = MaterialTheme.colorScheme.onSurface,
    action: (@Composable () -> Unit)? = null,
) {
    // With little height (a phone on its side, a keyboard, large text) the badge gives way: the words and the buttons come first.
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val low = maxHeight < 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(
            // Scrolls when it does not fit (large font, landscape), so the action stays reachable.
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // On the app's own pages the badge wears the accent; over a black viewer it stays with the viewer's tint.
            val scheme = MaterialTheme.colorScheme
            if (!low) {
                if (tint == scheme.onSurfaceVariant) HeroBadge(icon, 88.dp, container = scheme.secondaryContainer, content = scheme.onSecondaryContainer)
                else HeroBadge(icon, 88.dp, container = tint.copy(alpha = 0.12f), content = tint)
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLargeEmphasized.balanced(),
                color = onColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = if (low) 0.dp else 20.dp).semantics { heading() },
            )
            if (body != null) {
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium.balanced(),
                    color = tint,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp).widthIn(max = 320.dp),
                )
            }
            if (action != null) Box(Modifier.padding(top = if (low) 16.dp else 24.dp)) { action() }
        }
    }
}

/** The Material 3 Expressive loading indicator, centred in whatever it is given. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Loading(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Box(modifier, contentAlignment = Alignment.Center) { LoadingIndicator(color = color) }
}
