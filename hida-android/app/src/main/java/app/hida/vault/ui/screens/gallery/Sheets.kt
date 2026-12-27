package app.hida.vault.ui.screens.gallery

import app.hida.vault.ui.theme.tabularDigits
import app.hida.vault.ui.components.IconAction
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import app.hida.vault.core.VaultFolder
import app.hida.vault.ui.components.DialogButton
import app.hida.vault.ui.components.DialogShell
import app.hida.vault.ui.components.DialogText
import app.hida.vault.ui.components.Choice
import app.hida.vault.ui.components.GroupTitle
import app.hida.vault.ui.components.RadioRow
import app.hida.vault.ui.components.RowIcon
import app.hida.vault.ui.components.SegmentRowMinHeight
import app.hida.vault.ui.components.SegmentRowPadding
import app.hida.vault.ui.components.SegmentedGroup
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.LocalUserActivity
import app.hida.vault.ui.components.SecretKeyboard
import app.hida.vault.ui.components.SecurePolicy
import app.hida.vault.ui.components.SelectableText
import app.hida.vault.ui.components.rememberVaultCopy
import app.hida.vault.ui.components.scrollBlur
import app.hida.vault.ui.theme.ScreenMargin
import app.hida.vault.ui.theme.rememberHaptics
import app.hida.vault.ui.theme.segmentContainerColor

// ───────────────────────── Text entry ─────────────────────────

/** Reports touches in a sheet or menu (its own window) so the idle auto-lock sees them. */
@Composable
internal fun Modifier.reportsActivity(): Modifier {
    val onActivity = LocalUserActivity.current
    return pointerInput(onActivity) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                onActivity()
            }
        }
    }
}

/**
 * Asks for one name, typed on Hida's own keyboard. The name opens selected, so the first key
 * replaces it; with [keepExtension] only the part before the extension is typed and ".jpg"
 * stays. Characters the keyboard cannot type (other scripts, emoji) stay as they are until
 * deleted. [problem] returns why a name cannot be used, or null.
 */
@Composable
internal fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    label: String = "Name",
    keepExtension: Boolean = false,
    problem: (String) -> String? = { null },
) {
    val dot = if (keepExtension) initial.lastIndexOf('.') else -1
    val extension = if (dot > 0) initial.substring(dot) else ""
    var typed by remember { mutableStateOf(if (dot > 0) initial.substring(0, dot) else initial) }
    var selected by remember { mutableStateOf(initial.isNotEmpty()) }
    val name = (typed + extension).trim()
    val issue = if (typed.isBlank()) null else problem(name)
    val usable = typed.isNotBlank() && issue == null
    fun type(c: Char) {
        if (selected) {
            typed = ""
            selected = false
        }
        if (typed.length + extension.length < 120) typed += c
    }
    fun delete() {
        typed = if (selected) "" else dropLastCharacter(typed)
        selected = false
    }
    KeyboardDialog(
        onDismiss, title,
        buttons = {
            DialogButton("Cancel", onDismiss)
            DialogButton(confirmLabel, { onConfirm(name) }, enabled = usable)
        },
        keys = {
            SecretKeyboard(
                onKey = ::type,
                onDelete = ::delete,
                onEnter = { if (usable) onConfirm(name) },
                enterLabel = confirmLabel,
                enterEnabled = usable,
            )
        },
        problem = issue,
    ) {
        TypedLine(label, typed, suffix = extension, selected = selected, problem = issue)
    }
}

// ───────────────────────── Sheets and menus ─────────────────────────

/**
 * A Material bottom sheet in a secure window, with a title and room for the gesture bar. It wears
 * the page's own colour, so its [SheetGroup]s look as the groups of a Settings page do.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HidaSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        // Pure black would leave a black sheet over a black page with no edge; it takes a lifted one there.
        containerColor = if (sheetLifted) scheme.surfaceContainerHigh else scheme.background,
        properties = ModalBottomSheetProperties(securePolicy = SecurePolicy, shouldDismissOnBackPress = true, shouldDismissOnClickOutside = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .reportsActivity()
                .scrollBlur()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            if (title != null) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = ScreenMargin, end = ScreenMargin, bottom = 12.dp).semantics { heading() },
                )
            }
            content()
        }
    }
}

/** Whether sheets sit on a lifted colour (pure black), which their rows then step up from. */
private val sheetLifted: Boolean
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.run { surfaceContainerLow == background }

/** A row's colour inside a sheet: Settings' rows, one step lighter on the lifted pure black sheet. */
internal val sheetRowColor: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.run {
        if (sheetLifted) lerp(surfaceContainerHighest, primaryContainer, 0.28f) else segmentContainerColor
    }

/** Corners of a group, as in Settings: round outside, 4 dp between its rows. */
private val SheetGroupCorner = RoundedCornerShape(24.dp)
private val SheetRowCorner = RoundedCornerShape(4.dp)

/**
 * A run of [SheetRow]s as one segmented group, as on a Settings page: rows 2 dp apart, the group's
 * outer corners round and the inner ones small, under an optional [title].
 */
@Composable
internal fun SheetGroup(modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (title != null) GroupTitle(title)
        Column(
            Modifier.clip(SheetGroupCorner),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            content = content,
        )
    }
}

/**
 * One row of a [SheetGroup]: the symbol in the accent, a label and an optional second line. A row
 * that is one of a choice passes [selected]: the chosen one fills and rounds off, with a tick. An
 * app's own icon goes in as [picture], in place of the symbol.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SheetRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    body: String? = null,
    destructive: Boolean = false,
    selected: Boolean? = null,
    enabled: Boolean = true,
    picture: ImageBitmap? = null,
) {
    val haptics = rememberHaptics()
    val scheme = MaterialTheme.colorScheme
    val fill = sheetRowColor
    val accent = if (destructive) scheme.error else scheme.primary
    val tap = {
        if (destructive) haptics.heavy() else if (selected != null) haptics.select() else haptics.press()
        onClick()
    }
    val shapes = ListItemDefaults.shapes(shape = SheetRowCorner, selectedShape = SheetGroupCorner, pressedShape = SheetGroupCorner)
    val colors = ListItemDefaults.segmentedColors(containerColor = fill, disabledContainerColor = fill)
    val leading: @Composable () -> Unit = {
        if (picture != null) Image(picture, contentDescription = null, modifier = Modifier.size(40.dp).padding(4.dp))
        else RowIcon(icon, if (enabled) accent else scheme.onSurface.copy(alpha = 0.38f))
    }
    val supporting: (@Composable () -> Unit)? = body?.let { { Text(it) } }
    val title: @Composable () -> Unit = {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (destructive && enabled) scheme.error else Color.Unspecified)
    }
    val modifier = Modifier.heightIn(min = SegmentRowMinHeight)
    if (selected == null) {
        SegmentedListItem(
            verticalAlignment = Alignment.CenterVertically,
            onClick = tap, shapes = shapes, modifier = modifier, enabled = enabled, colors = colors,
            contentPadding = SegmentRowPadding, leadingContent = leading, supportingContent = supporting, content = title,
        )
    } else {
        SegmentedListItem(
            verticalAlignment = Alignment.CenterVertically,
            selected = selected, onClick = tap, shapes = shapes, modifier = modifier, enabled = enabled, colors = colors,
            contentPadding = SegmentRowPadding, leadingContent = leading, supportingContent = supporting,
            trailingContent = if (selected) {
                { Icon(HidaIcons.Check, contentDescription = null, modifier = Modifier.size(24.dp), tint = scheme.primary) }
            } else null,
            content = title,
        )
    }
}

/**
 * One choice from a short list, on a sheet: the options are radio rows of a group, as on a Settings
 * page, and the chosen one fills. Picking one closes the sheet.
 */
@Composable
internal fun <T> ChoiceSheet(
    title: String,
    options: List<Choice<T>>,
    selected: T,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    HidaSheet(onDismiss, title) {
        SegmentedGroup(Modifier.padding(horizontal = 16.dp).selectableGroup()) {
            for (option in options) {
                item { RadioRow(it, option.label, option.value == selected, { onPick(option.value) }, supporting = option.body) }
            }
        }
    }
}

/**
 * Label and value lines, as in a file's details, each a row of one group. Empty values are left out. A long press
 * selects in a value, to copy it.
 */
@Composable
internal fun DetailRows(rows: List<Pair<String, String?>>) {
    val fill = sheetRowColor
    val copy = rememberVaultCopy()
    SheetGroup {
        for ((label, value) in rows) {
            if (value.isNullOrBlank()) continue
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(fill, SheetRowCorner)
                    .heightIn(min = SegmentRowMinHeight)
                    .padding(SegmentRowPadding)
                    .semantics(mergeDescendants = true) {
                        // TalkBack has no long press on a word: it copies the whole value.
                        customActions = listOf(CustomAccessibilityAction("Copy") { copy(value); true })
                    },
                verticalArrangement = Arrangement.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectableText {
                    Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** The "more" menu of a top bar, in a secure window: one group of [MenuRow]s. */
@Composable
internal fun OverflowMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    OverflowMenu(expanded, onDismiss, listOf(content))

/**
 * A Material 3 Expressive menu in a secure window: each of [groups] on a surface of its own, a
 * little apart, the outer corners round and the inner ones small, as the rows of Settings are.
 * Things that cannot be undone go in a last group of their own.
 */
@Composable
internal fun OverflowMenu(expanded: Boolean, onDismiss: () -> Unit, groups: List<@Composable ColumnScope.() -> Unit>) {
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, securePolicy = SecurePolicy),
        modifier = Modifier.reportsActivity(),
    ) {
        groups.forEachIndexed { index, group ->
            if (index > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(
                shapes = MenuDefaults.groupShape(index, groups.size),
                // Settings' row colour, so the menu stands out on a pure black page too.
                containerColor = segmentContainerColor,
                modifier = Modifier.fillMaxWidth().widthIn(min = 196.dp),
                content = group,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MenuRow(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true, destructive: Boolean = false) {
    val haptics = rememberHaptics()
    val scheme = MaterialTheme.colorScheme
    DropdownMenuItem(
        onClick = {
            if (destructive) haptics.heavy() else haptics.press()
            onClick()
        },
        text = { Text(label) },
        shape = MenuDefaults.standaloneItemShape,
        leadingIcon = { Icon(icon, null) },
        enabled = enabled,
        colors = if (destructive) MenuDefaults.itemColors(textColor = scheme.error, leadingIconColor = scheme.error)
        else MenuDefaults.itemColors(leadingIconColor = scheme.primary),
    )
}

/** Where to put the chosen files: a folder of the section, out of any folder, or a new one. */
@Composable
internal fun FolderPickerSheet(
    title: String,
    folders: List<FolderCard>,
    current: String?,
    rootLabel: String,
    showRoot: Boolean,
    onPick: (String?) -> Unit,
    onNewFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    HidaSheet(onDismiss, title) {
        SheetGroup {
            SheetRow(MediaIcons.CreateNewFolder, "New folder", onNewFolder)
            if (showRoot) SheetRow(MediaIcons.FolderOff, rootLabel, { onPick(null) }, body = "Not in a folder")
        }
        if (folders.isNotEmpty()) {
            SheetGroup(Modifier.padding(top = 16.dp), title = "Folders") {
                for (card in folders) {
                    val here = card.folder.id == current
                    SheetRow(
                        HidaIcons.Folder, card.folder.name, { onPick(card.folder.id) },
                        body = if (here) "Already here" else if (card.count == 0) "Empty" else countLabel(card.count),
                        enabled = !here,
                    )
                }
            }
        }
    }
}

/** Deleting a folder that holds files asks what happens to them. */
@Composable
internal fun DeleteFolderDialog(
    folder: VaultFolder,
    count: Int,
    rootLabel: String,
    onKeepFiles: () -> Unit,
    onDeleteFiles: () -> Unit,
    onDismiss: () -> Unit,
) {
    DialogShell(
        onDismiss, "Delete “${folder.name}”?",
        icon = HidaIcons.DeleteOutlined, iconTint = MaterialTheme.colorScheme.error,
        buttons = if (count == 0) {
            {
                DialogButton("Cancel", onDismiss)
                DialogButton("Delete", onKeepFiles, destructive = true)
            }
        } else null,
    ) {
        if (count == 0) {
            DialogText("The folder is empty.")
        } else {
            DialogText("It holds ${countLabel(count)}. Choose what happens to ${if (count == 1) "it" else "them"}.")
            val files = if (count == 1) "file" else "files"
            Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.End) {
                DialogButton("Keep the $files in $rootLabel", onKeepFiles)
                DialogButton("Delete the $files too", onDeleteFiles, destructive = true)
                DialogButton("Cancel", onDismiss)
            }
        }
    }
}

// ───────────────────────── Bars over the page ─────────────────────────

/** What stands above an [UndoBar] rises by this much. */
internal val UndoBarSpace = 64.dp

/** "Deleted 3 items · Undo", shown for as long as the delete can still be taken back. */
@Composable
internal fun UndoBar(message: String, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
        modifier = modifier.widthIn(max = 420.dp).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 14.dp))
            TextButton(
                onClick = {
                    haptics.press()
                    onUndo()
                },
                shapes = ButtonDefaults.shapes(),
            ) { Text("Undo", color = MaterialTheme.colorScheme.inversePrimary) }
        }
    }
}

/** A long job in progress ("Adding 12 of 40"), on Material's wavy ring, with a way to stop it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ProgressPill(text: String, fraction: Float, onCancel: (() -> Unit)?, modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 6.dp,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(start = 16.dp, end = if (onCancel != null) 4.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularWavyProgressIndicator(progress = { fraction }, modifier = Modifier.size(32.dp))
            Text(tabularDigits(text), style = MaterialTheme.typography.labelLarge, maxLines = 1)
            if (onCancel != null) {
                IconAction(HidaIcons.Close, "Stop", onCancel)
            }
        }
    }
}
