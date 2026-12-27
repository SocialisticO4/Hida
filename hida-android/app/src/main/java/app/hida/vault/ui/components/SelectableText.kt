package app.hida.vault.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import app.hida.vault.ui.nav.LocalApp

/** The most that is copied at once. The clipboard belongs to the system, which takes about twice this and no more. */
internal const val MAX_COPY_CHARS = 200_000

/** Marks the last character of a row that was cut for drawing: the next row goes on with the same line. */
private const val GOES_ON = "goes on"

internal fun AnnotatedString.Builder.markGoesOn() = addStringAnnotation(GOES_ON, "", length - 1, length)

/** [rows] as the text they were cut from: a line break after each, but not inside a line that was cut. */
internal fun joinRows(rows: List<AnnotatedString>): String = buildString {
    rows.forEachIndexed { index, row ->
        append(row.text)
        if (index < rows.lastIndex && row.getStringAnnotations(GOES_ON, 0, row.length).isEmpty()) append('\n')
    }
}

/**
 * Puts [text] from the vault on the phone's clipboard, where other apps can read it. It is marked as sensitive, so
 * Android 13 and later leave it out of the preview they show and keyboards can keep it out of their history. False
 * when it is too long for the clipboard.
 */
internal fun copyFromVault(context: Context, text: String): Boolean {
    if (text.length > MAX_COPY_CHARS) return false
    val clip = ClipData.newPlainText("", text)
    // ClipDescription.EXTRA_IS_SENSITIVE, by its value: the name exists from Android 13, keyboards read it before that.
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    return runCatching { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip) }.isSuccess
}

/** [copyFromVault] with a word about how it went. */
@Composable
internal fun rememberVaultCopy(): (String) -> Unit {
    val toaster = LocalApp.current.toaster
    val context = LocalContext.current
    return remember(toaster, context) {
        { text ->
            if (!copyFromVault(context, text)) toaster.show("Too long to copy at once. Select a smaller part")
            // From Android 13 on the system says so itself.
            else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toaster.show("Copied")
        }
    }
}

/**
 * Text from the vault that can be selected with a long press and copied; Back takes the selection away.
 *
 * The menu over a selection holds only Copy and Select all: what other apps add to it (translate, search, share) would
 * hand them vault text in one tap. Where only a part of the text is laid out at a time, "Select all" would select just
 * that part, so [onCopyAll] takes its place and copies everything.
 */
@Composable
internal fun SelectableText(modifier: Modifier = Modifier, onCopyAll: (() -> Unit)? = null, content: @Composable () -> Unit) {
    // Not rememberSelectionState: that one saves the selected text with the activity, outside the vault.
    val state = remember { SelectionState() }
    val copy = rememberVaultCopy()
    val before = LocalClipboard.current
    val clipboard = remember(before, state, copy) {
        object : Clipboard by before {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                // The selection itself, not the entry made of it, which has a line break after every row.
                if (clipEntry != null) copy(joinRows(state.selectedTexts))
            }
        }
    }
    BackHandler(enabled = state.selectedTexts.isNotEmpty()) { state.clear() }
    CompositionLocalProvider(LocalClipboard provides clipboard) {
        SelectionContainer(
            state = state,
            modifier = modifier
                .filterTextContextMenuComponents {
                    it.key == TextContextMenuKeys.CopyKey || it.key == CopyAllKey ||
                        (it.key == TextContextMenuKeys.SelectAllKey && onCopyAll == null)
                }
                .then(
                    if (onCopyAll == null) Modifier
                    else Modifier.appendTextContextMenuComponents {
                        item(CopyAllKey, "Copy all") {
                            onCopyAll()
                            state.clear()
                            close()
                        }
                    },
                ),
            content = content,
        )
    }
}

private data object CopyAllKey
