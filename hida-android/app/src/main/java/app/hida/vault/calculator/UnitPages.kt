package app.hida.vault.calculator

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.hida.vault.calculator.convert.CalcUnit
import app.hida.vault.calculator.convert.RateTable
import app.hida.vault.calculator.convert.UnitCategory
import app.hida.vault.calculator.convert.unitsOf
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.theme.frontPageColor
import app.hida.vault.ui.theme.rememberHaptics

/** The two full-page lists of the converter. */
internal sealed interface UnitPage {
    data object Categories : UnitPage
    data class Units(val upper: Boolean) : UnitPage
}

private val PageInset = 24.dp

/** "Choose a category": every category with the units in it, the one in use marked. */
@Composable
internal fun CategoryList(current: UnitCategory?, onPick: (UnitCategory) -> Unit, onClose: () -> Unit) {
    ListPage("Choose a category", onClose, barHeight = 64.dp) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(top = 5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(UnitCategory.entries) { category ->
                ListRow(
                    title = category.label, detail = category.summary, selected = category == current,
                    leading = { Icon(category.icon, null, Modifier.size(24.dp), tint = it) }, strongTitle = true,
                    onClick = { onPick(category) },
                )
            }
        }
    }
}

/**
 * "Choose a unit": the units of a category, with the other categories a tap away and a search
 * over all of them.
 */
@Composable
internal fun UnitList(
    category: UnitCategory,
    selected: String?,
    rates: RateTable?,
    onPick: (UnitCategory, CalcUnit) -> Unit,
    onClose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var shown by remember { mutableStateOf(category) }
    var query by remember { mutableStateOf("") }
    val searching = query.isNotBlank()
    val rows = remember(shown, query, rates) {
        if (!searching) unitsOf(shown, rates).map { shown to it }
        else UnitCategory.entries.flatMap { c -> unitsOf(c, rates).filter { it.matches(query.trim()) }.map { c to it } }
    }
    val list = rememberLazyListState()
    LaunchedEffect(shown, query) { list.scrollToItem(0) }
    ListPage("Choose a unit", onClose) {
        SearchUnits(query, { query = it })
        CategoryChips(if (searching) null else shown) {
            query = ""
            shown = it
        }
        if (rows.isEmpty()) {
            Text(
                if (searching) "No Result for ${query.trim()}" else "Rates aren't available yet",
                style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = PageInset + 18.dp, vertical = 24.dp),
            )
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = listPadding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows, key = { (c, unit) -> c.name + unit.symbol }) { (c, unit) ->
                ListRow(
                    title = unit.name, detail = unit.symbol, selected = c == category && unit.symbol == selected,
                    leading = if (unit.money) ({
                        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                            val flag = unit.flag
                            if (flag != null) Text(flag, style = with(LocalDensity.current) { MaterialTheme.typography.titleLarge.copy(fontSize = 24.dp.toSp()) })
                            else Icon(UnitCategory.Currency.icon, null, Modifier.size(24.dp), tint = it)
                        }
                    }) else null,
                    onClick = { onPick(c, unit) },
                )
            }
        }
    }
}

private fun CalcUnit.matches(query: String) = name.contains(query, ignoreCase = true) || symbol.contains(query, ignoreCase = true)

@Composable
private fun listPadding(top: Dp): PaddingValues {
    val bottom = WindowInsets.navigationBars.union(WindowInsets.ime).asPaddingValues().calculateBottomPadding()
    return PaddingValues(start = PageInset, end = PageInset, top = top, bottom = bottom + 8.dp)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ListPage(title: String, onClose: () -> Unit, barHeight: Dp = 56.dp, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    Column(
        Modifier
            .fillMaxSize()
            .background(frontPageColor)
            // The page covers the calculator: a tap that hits no row must not reach the keys below.
            .clickable(interactionSource = null, indication = null, onClick = {})
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp).heightIn(min = barHeight), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                haptics.press()
                onClose()
            }, shapes = IconButtonDefaults.shapes()) { Icon(HidaIcons.Close, "Close", tint = scheme.onSurface) }
            Text(
                title, style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface,
                modifier = Modifier.padding(start = 12.dp).semantics { heading() },
            )
        }
        content()
    }
}

/** One row of either list; the one in use is a filled pill with a tick. */
@Composable
private fun ListRow(title: String, detail: String, selected: Boolean, leading: (@Composable (Color) -> Unit)?, strongTitle: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val strong = if (selected) scheme.onPrimaryContainer else scheme.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 80.dp)
            .clip(CircleShape)
            .background(if (selected) scheme.primaryContainer else Color.Transparent)
            .selectable(selected, role = Role.RadioButton) {
                haptics.select()
                onClick()
            }
            .padding(start = if (leading != null) 16.dp else 20.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) Box(Modifier.padding(end = 16.dp)) { leading(strong) }
        // The category list keeps the tick's place free in every row.
        Column(Modifier.weight(1f).padding(end = if (strongTitle && !selected) 36.dp else 0.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (strongTitle) FontWeight.Medium else FontWeight.Normal), color = strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                detail, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = if (strongTitle) 1.dp else 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
            )
        }
        if (selected) Icon(HidaIcons.Check, null, Modifier.padding(start = 12.dp).size(24.dp), tint = strong)
    }
}

@Composable
private fun SearchUnits(query: String, onChange: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    Row(
        Modifier
            .padding(horizontal = PageInset, vertical = 8.dp)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(scheme.surfaceContainerHighest, CircleShape)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(HidaIcons.Search, null, Modifier.size(24.dp), tint = scheme.onSurfaceVariant)
        BasicTextField(
            query, onChange,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 12.dp).semantics { contentDescription = "Search units" },
            singleLine = true,
            textStyle = style.copy(color = scheme.onSurface),
            cursorBrush = SolidColor(scheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("Search units", style = style, color = scheme.onSurfaceVariant)
                    field()
                }
            },
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onChange("") }) { Icon(HidaIcons.Close, "Clear search", Modifier.size(20.dp), tint = scheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun CategoryChips(current: UnitCategory?, onPick: (UnitCategory) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val scroll = rememberScrollState()
    val inset = with(LocalDensity.current) { PageInset.roundToPx() }
    var currentX by remember { mutableStateOf<Int?>(null) }
    // Opens with the category in use in view.
    LaunchedEffect(currentX != null) { currentX?.let { scroll.scrollTo((it - inset * 4).coerceAtLeast(0)) } }
    Row(
        Modifier.padding(horizontal = PageInset, vertical = 12.dp).clip(RoundedCornerShape(10.dp)).horizontalScroll(scroll).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (category in UnitCategory.entries) {
            val selected = category == current
            val content = if (selected) scheme.onPrimary else scheme.onSurface
            Row(
                Modifier
                    .then(if (selected) Modifier.onPlaced { if (currentX == null) currentX = it.positionInParent().x.toInt() } else Modifier)
                    .heightIn(min = 40.dp)
                    .clip(if (selected) CircleShape else RoundedCornerShape(10.dp))
                    .background(if (selected) scheme.primary else scheme.surfaceContainerHigh)
                    .selectable(selected, role = Role.Tab) {
                        haptics.select()
                        onPick(category)
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(category.icon, null, Modifier.size(20.dp), tint = content)
                Text(category.label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
            }
        }
    }
}
