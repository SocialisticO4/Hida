package app.hida.vault.ui.screens.gallery

import app.hida.vault.ui.theme.balanced
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.hida.vault.ui.components.SecurePolicy
import kotlinx.coroutines.delay
import java.text.BreakIterator

// Text typed inside the vault (names, searches, a PDF's password) goes through Hida's own keys,
// never the system keyboard: there is nothing for a keyboard app to learn, suggest, sync or log.
// There is no text field either, so no clipboard or autofill service sees it.

/**
 * [text] without its last character as a person sees it: a whole emoji, or a letter with its
 * accents, even where Hida's keyboard could not have typed it.
 */
internal fun dropLastCharacter(text: String): String {
    if (text.isEmpty()) return text
    val breaks = BreakIterator.getCharacterInstance()
    breaks.setText(text)
    val start = breaks.preceding(text.length)
    return if (start == BreakIterator.DONE) "" else text.substring(0, start)
}

/** Key height for the number pad: a little lower when the screen is short (a phone on its side). */
@Composable
internal fun keyHeightFor(normal: Dp, compact: Dp): Dp =
    if (LocalConfiguration.current.screenHeightDp < 560) compact else normal

/** Whether the window is so low, a phone on its side, that [KeyboardDialog]'s keys leave room for a title and one line. */
internal val roomForOneLine: Boolean
    @Composable @ReadOnlyComposable get() = LocalConfiguration.current.screenHeightDp < 480

/** The blinking caret where the next key will type. */
@Composable
internal fun Caret(active: Boolean, modifier: Modifier = Modifier) {
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(active) {
        on = true
        while (active) {
            delay(530)
            on = !on
        }
    }
    if (active) {
        Box(
            modifier
                .padding(horizontal = 1.dp)
                .size(width = 2.dp, height = 22.dp)
                .graphicsLayer { alpha = if (on) 1f else 0f }
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

/**
 * A line typed on Hida's keys, drawn like a focused text field: [text], the caret, then a
 * [suffix] that stays as it is (a file's extension). While [selected], the text shows as
 * selected and the next key replaces it, as a field that opens with its text selected does.
 * [problem] says why the text cannot be used, under the line. In a low window the line stands alone:
 * the dialog's title says what it is for, and [KeyboardDialog] shows the problem.
 */
@Composable
internal fun TypedLine(
    label: String,
    text: String,
    modifier: Modifier = Modifier,
    suffix: String = "",
    placeholder: String = "",
    selected: Boolean = false,
    problem: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    val alone = roomForOneLine
    Column(modifier.fillMaxWidth()) {
        if (!alone) Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = if (problem != null) scheme.error else scheme.primary,
            modifier = Modifier.padding(start = 16.dp, bottom = 4.dp),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (alone) 48.dp else 56.dp)
                .border(2.dp, if (problem != null) scheme.error else scheme.primary, MaterialTheme.shapes.small)
                .padding(horizontal = 16.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = "$label: ${(text + suffix).ifEmpty { placeholder }}"
                    if (problem != null) error(problem)
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (text.isNotEmpty()) {
                Text(
                    text,
                    style = style,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .then(if (selected) Modifier.background(scheme.primary.copy(alpha = 0.24f)) else Modifier),
                )
            }
            Caret(active = !selected)
            if (text.isEmpty() && suffix.isEmpty() && placeholder.isNotEmpty()) {
                Text(placeholder, style = style, color = scheme.onSurfaceVariant, maxLines = 1)
            }
            if (suffix.isNotEmpty()) Text(suffix, style = style, color = scheme.onSurfaceVariant, maxLines = 1)
        }
        if (problem != null && !alone) {
            Text(
                problem,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.error,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            )
        }
    }
}

/**
 * A dialog for typing inside the vault: the dialog's card in the free space and Hida's own keys
 * ([keys]) along the bottom, so neither ever covers the other. They keep clear of the
 * window's edges themselves. A tap beside the card cancels.
 *
 * On a phone on its side the keys leave little. The buttons move up beside the title there, and what is typed gets its
 * room before both: the title is [lowTitle], and gives way to the [problem] with what was typed, if there is one.
 * Looks like DialogShell: the same card, title and buttons, in a secure window.
 */
@Composable
internal fun KeyboardDialog(
    onDismiss: () -> Unit,
    title: String,
    buttons: @Composable RowScope.() -> Unit,
    keys: @Composable () -> Unit,
    icon: ImageVector? = null,
    lowTitle: String = title,
    problem: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val low = roomForOneLine
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecurePolicy),
    ) {
        Column(Modifier.fillMaxSize().reportsActivity()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Cancel", onClick = onDismiss),
                )
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = scheme.surfaceContainerHigh,
                    modifier = Modifier
                        .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 24.dp, vertical = if (low) 8.dp else 16.dp)
                        .widthIn(max = if (low) 560.dp else 400.dp)
                        .fillMaxWidth(),
                ) {
                    if (low) {
                        Column(Modifier.padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                            // A weight is measured last, so this row gets what the line being typed leaves.
                            Row(
                                Modifier.weight(1f, fill = false),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    problem ?: lowTitle,
                                    style = if (problem != null) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleLargeEmphasized,
                                    color = if (problem != null) scheme.error else scheme.onSurface,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).semantics { if (problem == null) heading() },
                                )
                                buttons()
                            }
                            Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp, end = 8.dp)) { content() }
                        }
                    } else {
                        Column(Modifier.padding(vertical = 24.dp)) {
                            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                                if (icon != null) {
                                    Icon(icon, null, Modifier.align(Alignment.CenterHorizontally).size(24.dp), tint = scheme.secondary)
                                }
                                Text(
                                    title,
                                    style = MaterialTheme.typography.headlineSmallEmphasized.balanced(),
                                    color = scheme.onSurface,
                                    textAlign = if (icon != null) TextAlign.Center else TextAlign.Start,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = if (icon != null) 16.dp else 0.dp, bottom = 16.dp)
                                        .semantics { heading() },
                                )
                                content()
                            }
                            FlowRow(
                                Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) { buttons() }
                        }
                    }
                }
            }
            // The page's own colour, as under the keyboard everywhere else.
            Box(Modifier.fillMaxWidth().background(scheme.background)) { keys() }
        }
    }
}
