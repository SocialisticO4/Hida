package app.hida.vault.ui.screens.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.hida.vault.core.MediaFile
import app.hida.vault.ui.components.ButtonEmphasis
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.HidaTopBar
import app.hida.vault.ui.components.IconAction
import app.hida.vault.ui.components.Loading
import app.hida.vault.ui.components.StatePanel
import app.hida.vault.ui.components.WideButton
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.components.formatBytes
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.screens.gallery.MediaIcons
import app.hida.vault.ui.screens.gallery.MenuRow
import app.hida.vault.ui.screens.gallery.OverflowMenu
import app.hida.vault.ui.screens.gallery.TEXT_EXTENSIONS
import app.hida.vault.ui.screens.gallery.symbol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Lets a part of a document screen ask for Rename, Move out, Open with or Details. */
internal val LocalDocActions = compositionLocalOf<(FileAsk) -> Unit> { {} }

private enum class DocKind { Pdf, Text, Other }

/**
 * A document: a PDF in the PDF viewer, text and code in the text viewer, anything else kept
 * safe with "Open in another app" and "Move out". The kind comes from the file's name and, when
 * the name does not say, from its first bytes.
 */
@Composable
fun DocumentScreen(path: String) {
    val app = LocalApp.current
    val ui = app.gallery
    val context = LocalContext.current
    val file = rememberMediaFile(path)
    var ask by remember { mutableStateOf<FileAsk?>(null) }

    if (file == null) {
        LaunchedEffect(Unit) { app.back() }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }

    var kind by remember(path) {
        mutableStateOf(
            when (file.ext.lowercase()) {
                "pdf" -> DocKind.Pdf
                in TEXT_EXTENSIONS -> DocKind.Text
                else -> null
            }
        )
    }
    // An unfamiliar name: the first bytes say whether it is a PDF or readable text after all.
    LaunchedEffect(path) {
        if (kind != null) return@LaunchedEffect
        val uri = runCatching { app.vault.mediaUri(path) }.getOrNull()
        kind = if (uri == null) DocKind.Other else try {
            withContext(Dispatchers.IO) {
                val head = ByteArray(4096)
                val n = runCatching { context.contentResolver.openInputStream(uri)?.use { it.read(head) } ?: -1 }.getOrDefault(-1)
                when {
                    n >= 5 && String(head, 0, 5, Charsets.ISO_8859_1) == "%PDF-" -> DocKind.Pdf
                    n > 0 && looksLikeText(head, n) -> DocKind.Text
                    else -> DocKind.Other
                }
            }
        } finally {
            app.vault.releaseMediaUri(uri)
        }
    }

    // The same last rows in every document menu, after the viewer's own.
    val menu: @Composable (() -> Unit, @Composable () -> Unit) -> Unit = { onDismiss, extra ->
        OverflowMenu(true, onDismiss, listOf(
            {
                extra()
                MenuRow(HidaIcons.Info, "Details", {
                    onDismiss()
                    ask = FileAsk.Details()
                })
                MenuRow(MediaIcons.DriveFileRenameOutline, "Rename", {
                    onDismiss()
                    ask = FileAsk.Rename
                })
                MenuRow(HidaIcons.OpenInNew, "Open in another app", {
                    onDismiss()
                    ask = FileAsk.OpenWith
                })
                MenuRow(MediaIcons.Output, "Move out of the vault", {
                    onDismiss()
                    ask = FileAsk.MoveOut
                })
            },
            // Delete stands apart, last.
            {
                MenuRow(HidaIcons.DeleteOutlined, "Delete", {
                    onDismiss()
                    ui.deleteLater(app, setOf(path))
                    app.back()
                }, destructive = true)
            },
        ))
    }

    CompositionLocalProvider(LocalDocActions provides { ask = it }) {
        when (kind) {
            DocKind.Pdf -> PdfViewer(file, menu)
            DocKind.Text -> TextViewer(file, menu)
            DocKind.Other -> OtherFile(file, menu)
            null -> Loading(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }
    }
    FileDialogs(ask, file, onDismiss = { ask = null }, onGone = { app.back() })
}

/** Readable text: no NUL or stray control bytes, and valid UTF-8 (give or take a cut-off end). */
private fun looksLikeText(bytes: ByteArray, length: Int): Boolean {
    for (i in 0 until length) {
        val b = bytes[i].toInt() and 0xFF
        if (b == 0 || (b < 0x20 && b != 0x09 && b != 0x0A && b != 0x0D && b != 0x0C && b != 0x1B)) return false
    }
    return (0..3).any { cut ->
        runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, 0, (length - cut).coerceAtLeast(0)))
        }.isSuccess
    }
}

/** A file Hida keeps but does not show: what it is, and the two things to do with it. */
@Composable
private fun OtherFile(file: MediaFile, menu: @Composable (() -> Unit, @Composable () -> Unit) -> Unit) {
    val app = LocalApp.current
    val actions = LocalDocActions.current
    var menuOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        HidaTopBar(title = file.displayName, fileName = true, onBack = { app.back() }) {
            Box {
                IconAction(HidaIcons.MoreVert, "More options", { menuOpen = true })
                if (menuOpen) menu({ menuOpen = false }) {}
            }
        }
        StatePanel(
            file.symbol(),
            "${file.typeName()}, ${formatBytes(file.contentSize)}",
            body = "Hida can’t show this kind of file, but it is safe in the vault. Open it in another app, or move it out.",
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                WideButton("Open in another app", { actions(FileAsk.OpenWith) }, Modifier.widthIn(max = 320.dp), icon = HidaIcons.OpenInNew)
                WideButton("Move out of the vault", { actions(FileAsk.MoveOut) }, Modifier.widthIn(max = 320.dp), emphasis = ButtonEmphasis.TONAL)
            }
        }
    }
}
