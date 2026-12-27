package app.hida.vault.ui.screens.viewer

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hida.vault.core.MediaFile
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.HidaTopBar
import app.hida.vault.ui.components.IconAction
import app.hida.vault.ui.components.Loading
import app.hida.vault.ui.components.MAX_COPY_CHARS
import app.hida.vault.ui.components.SecretKeyboard
import app.hida.vault.ui.components.SelectableText
import app.hida.vault.ui.components.displayName
import app.hida.vault.ui.components.joinRows
import app.hida.vault.ui.components.markGoesOn
import app.hida.vault.ui.components.rememberVaultCopy
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.screens.gallery.MediaIcons
import app.hida.vault.ui.screens.gallery.MenuRow
import app.hida.vault.ui.screens.gallery.countLabel
import app.hida.vault.ui.screens.gallery.dropLastCharacter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Rows are cut at this many characters, so one endless line (minified JSON) still scrolls. */
private const val MAX_ROW_CHARS = 2000
/** Read this much, then wait until the reader gets near the end before reading on. */
private const val READ_AHEAD_CHARS = 400_000
/** Beyond this the rest is left out and the screen says so. */
private const val MAX_CHARS = 24_000_000

/** Extensions shown in a fixed-width face (code, data, logs). */
private val CODE_EXTENSIONS = setOf(
    "log", "csv", "tsv", "json", "xml", "yaml", "yml", "ini", "conf", "cfg", "properties", "toml", "html", "htm", "css",
    "js", "ts", "kt", "kts", "java", "py", "c", "h", "cpp", "hpp", "cs", "rs", "go", "rb", "php", "swift", "sh", "bat",
    "ps1", "sql", "gradle", "tex", "env", "lua", "dart", "nfo",
)

@Stable
private class TextDoc {
    val rows = mutableStateListOf<String>()
    /** The rows that end in the middle of a line, because it was too long for one. */
    val cut = HashSet<Int>()
    /** How much has been read so far. */
    var chars by mutableLongStateOf(0L)
    var done by mutableStateOf(false)
    var truncated by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var longest by mutableIntStateOf(0)
    var charset by mutableStateOf("UTF-8")
    /** Find and "Copy all" want the whole file, not just what has been scrolled to. */
    var readAll by mutableStateOf(false)
}

/**
 * Picks the text encoding: a byte-order mark if there is one, UTF-8 if the start of the file is
 * valid UTF-8, otherwise Western (Windows-1252), which is what old plain-text files mostly are.
 */
private fun sniffCharset(stream: PushbackInputStream): Charset {
    val head = ByteArray(8192)
    var read = 0
    while (read < head.size) {
        val n = stream.read(head, read, head.size - read)
        if (n <= 0) break
        read += n
    }
    fun starts(vararg bytes: Int) = read >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
    val (charset, skip) = when {
        starts(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
        starts(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
        starts(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
        else -> {
            // A cut-off sequence at the end of the sample is not an error: drop up to 3 bytes.
            val valid = (0..3).any { cut ->
                runCatching {
                    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(head, 0, (read - cut).coerceAtLeast(0)))
                }.isSuccess
            }
            (if (valid) Charsets.UTF_8 else runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)) to 0
        }
    }
    stream.unread(head, skip, read - skip)
    return charset
}

/** Reads the file into [doc] a stretch at a time; [waitForReader] suspends between stretches. */
private suspend fun readText(context: Context, uri: Uri, doc: TextDoc, waitForReader: suspend () -> Unit) {
    val opened: InputStream? = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri) }.getOrNull() }
    if (opened == null) {
        doc.failed = true
        return
    }
    try {
        val stream = PushbackInputStream(opened, 8192)
        val charset = withContext(Dispatchers.IO) { sniffCharset(stream) }
        doc.charset = charset.displayName()
        val reader = InputStreamReader(stream, charset)
        val buffer = CharArray(32 * 1024)
        val pending = StringBuilder()
        var total = 0L
        var sinceWait = 0
        while (true) {
            val batch = ArrayList<String>()
            val firstRow = doc.rows.size
            val n = withContext(Dispatchers.IO) { reader.read(buffer) }
            if (n < 0) {
                if (pending.isNotEmpty() || doc.rows.isEmpty()) batch += pending.toString()
            } else {
                var start = 0
                for (i in 0 until n) {
                    val c = buffer[i]
                    if (c == '\n' || pending.length + (i - start) >= MAX_ROW_CHARS) {
                        pending.append(buffer, start, i - start)
                        if (pending.isNotEmpty() && pending[pending.length - 1] == '\r') pending.setLength(pending.length - 1)
                        if (c != '\n') doc.cut += firstRow + batch.size
                        batch += pending.toString()
                        pending.setLength(0)
                        start = if (c == '\n') i + 1 else i
                    }
                }
                pending.append(buffer, start, n - start)
            }
            if (batch.isNotEmpty()) {
                doc.rows.addAll(batch)
                val widest = batch.maxOf { it.length }
                if (widest > doc.longest) doc.longest = widest
            }
            if (n < 0) break
            total += n
            doc.chars = total
            sinceWait += n
            if (total > MAX_CHARS) {
                doc.truncated = true
                break
            }
            if (sinceWait > READ_AHEAD_CHARS && !doc.readAll) {
                sinceWait = 0
                waitForReader()
            }
        }
        doc.done = true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        if (doc.rows.isEmpty()) doc.failed = true
        doc.done = true
    } finally {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { runCatching { opened.close() } }
    }
}

/**
 * Plain text and code: read a stretch at a time so a huge log opens at once, in a readable face
 * (fixed-width for code and data), wrapped or not, with find, and pinch to change the text size.
 */
@Composable
internal fun TextViewer(file: MediaFile, menu: @Composable (onDismiss: () -> Unit, extra: @Composable () -> Unit) -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val doc = remember(file.path) { TextDoc() }
    val list = rememberLazyListState()
    val code = remember(file.ext) { file.ext.lowercase() in CODE_EXTENSIONS }
    var wrap by remember { mutableStateOf(true) }
    var size by remember { mutableFloatStateOf(if (code) 13f else 16f) }
    var menuOpen by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    // Hida's own keys are up while the find line is being typed; Enter puts them away.
    var typing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Int>>(emptyList()) }
    var hitIndex by remember { mutableIntStateOf(-1) }

    LaunchedEffect(file.path) {
        val uri = runCatching { app.vault.mediaUri(file.path) }.getOrNull()
        if (uri == null) {
            doc.failed = true
            return@LaunchedEffect
        }
        try {
            readText(context, uri, doc) {
                // Reads on when the reader is within a few screens of what is loaded.
                snapshotFlow { doc.readAll || (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > doc.rows.size - 400 }.first { it }
            }
        } finally {
            app.vault.releaseMediaUri(uri)
        }
    }

    // The rows that contain the text being looked for, found again as more of the file arrives.
    val needle = query.trim()
    LaunchedEffect(needle, finding, doc.rows.size, doc.done) {
        if (!finding || needle.isEmpty()) {
            hits = emptyList()
            hitIndex = -1
            return@LaunchedEffect
        }
        doc.readAll = true
        delay(220)
        val rows = doc.rows.toList()
        val found = withContext(Dispatchers.Default) {
            val out = ArrayList<Int>()
            for (i in rows.indices) if (rows[i].contains(needle, ignoreCase = true)) out += i
            out
        }
        val keep = hits.getOrNull(hitIndex)
        hits = found
        hitIndex = when {
            found.isEmpty() -> -1
            keep != null && keep in found -> found.indexOf(keep)
            else -> 0.also { list.scrollToItem(found[0]) }
        }
    }

    fun step(delta: Int) {
        if (hits.isEmpty()) return
        hitIndex = Math.floorMod(hitIndex + delta, hits.size)
        scope.launch { list.scrollToItem(hits[hitIndex]) }
    }

    fun closeFind() {
        finding = false
        typing = false
    }

    val copy = rememberVaultCopy()
    fun copyAll() {
        doc.readAll = true
        scope.launch {
            snapshotFlow { doc.done || doc.chars > MAX_COPY_CHARS }.first { it }
            if (doc.chars > MAX_COPY_CHARS) app.toaster.show("Too long to copy at once. Select a smaller part.")
            else copy(joinRows(doc.rows.indices.map(doc::row)))
        }
    }

    BackHandler(enabled = finding, onBack = ::closeFind)

    Column(Modifier.fillMaxSize().background(scheme.background)) {
        if (finding) {
            FindBar(
                query = query,
                typing = typing,
                onType = { typing = true },
                onClear = {
                    query = ""
                    typing = true
                },
                status = when {
                    needle.isEmpty() -> ""
                    hits.isEmpty() -> if (doc.done) "No matches" else "Searching"
                    else -> "${hitIndex + 1} of ${hits.size}${if (doc.done) "" else "+"}"
                },
                onPrevious = { step(-1) },
                onNext = { step(1) },
                onClose = ::closeFind,
            )
        } else {
            HidaTopBar(
                title = file.displayName,
                fileName = true,
                subtitle = when {
                    doc.failed -> null
                    !doc.done -> if (doc.rows.isEmpty()) "Opening" else "${countLabel(doc.rows.size, "line", "lines")}, more below"
                    doc.truncated -> "First ${countLabel(doc.rows.size, "line", "lines")} only"
                    else -> countLabel(doc.rows.size, "line", "lines")
                },
                onBack = { app.back() },
            ) {
                // Nothing to find in a file that can't be read, and nothing yet in one still opening.
                if (doc.rows.isNotEmpty()) IconAction(HidaIcons.Search, "Find in text", {
                    finding = true
                    typing = true
                })
                Box {
                    IconAction(HidaIcons.MoreVert, "More options", { menuOpen = true })
                    if (menuOpen) {
                        menu({ menuOpen = false }) {
                            MenuRow(MediaIcons.ContentCopy, "Copy all", {
                                menuOpen = false
                                copyAll()
                            }, enabled = doc.rows.isNotEmpty())
                            MenuRow(MediaIcons.WrapText, if (wrap) "Don’t wrap lines" else "Wrap lines", {
                                menuOpen = false
                                wrap = !wrap
                            })
                            MenuRow(MediaIcons.FormatSize, "Larger text", { size = (size + 2f).coerceAtMost(34f) }, enabled = size < 34f)
                            MenuRow(MediaIcons.TextFields, "Smaller text", { size = (size - 2f).coerceAtLeast(9f) }, enabled = size > 9f)
                        }
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
        when {
            doc.failed -> ProblemPanel(MediaIcons.Article, "This file can’t be read as text", "It may be damaged, or not be text at all. Another app may be able to open it.")
            doc.rows.isEmpty() && !doc.done -> Loading(Modifier.fillMaxSize())
            else -> BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    // Two fingers change the text size; one finger scrolls as usual.
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.count { it.pressed } >= 2) {
                                    size = (size * event.calculateZoom()).coerceIn(9f, 34f)
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
            ) {
                val viewportWidth = maxWidth
                val style = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = if (code) FontFamily.Monospace else FontFamily.Default,
                    fontSize = size.sp,
                    lineHeight = (size * if (code) 1.45f else 1.55f).sp,
                    color = scheme.onSurface,
                )
                val insets = screenEdges.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal).asPaddingValues()
                val direction = LocalLayoutDirection.current
                val padding = PaddingValues(
                    start = 16.dp + insets.calculateStartPadding(direction),
                    end = 16.dp + insets.calculateEndPadding(direction),
                    top = 8.dp,
                    // The keys sit below the text and take the bottom inset themselves while they are up.
                    bottom = 32.dp + if (finding && typing) 0.dp else insets.calculateBottomPadding(),
                )
                val highlight = scheme.tertiaryContainer
                val strong = scheme.primaryContainer
                val current = hits.getOrNull(hitIndex)

                val rows: @Composable (Modifier) -> Unit = { modifier ->
                    LazyColumn(state = list, contentPadding = padding, modifier = modifier) {
                        items(doc.rows.size, key = { it }) { index ->
                            val row = doc.rows[index]
                            val text = remember(row, needle, finding, index == current) {
                                if (finding && needle.isNotEmpty()) marked(doc.row(index), needle, if (index == current) strong else highlight) else doc.row(index)
                            }
                            Text(text, style = style, softWrap = wrap, maxLines = if (wrap) Int.MAX_VALUE else 1, modifier = if (wrap) Modifier.fillMaxWidth() else Modifier)
                        }
                        if (doc.truncated) {
                            item(key = "cut") {
                                DisableSelection {
                                    Text(
                                        "The file goes on. Open it in another app to read the rest.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = scheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                SelectableText(onCopyAll = ::copyAll) {
                    if (wrap) {
                        rows(Modifier.fillMaxSize())
                    } else {
                        // Unwrapped: as wide as the longest line, scrolled sideways as one sheet.
                        val measurer = rememberTextMeasurer()
                        val charWidth = remember(style) { measurer.measure("M", style).size.width }
                        val wide = with(LocalDensity.current) { (doc.longest.coerceAtMost(MAX_ROW_CHARS) * charWidth).toDp() } + 32.dp +
                            insets.calculateStartPadding(direction) + insets.calculateEndPadding(direction)
                        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                            rows(Modifier.width(maxOf(wide, viewportWidth)))
                        }
                    }
                }
            }
        }
        }
        if (finding && typing) {
            // Matches show as the letters go in, so Enter only puts the keys away to give the text room.
            SecretKeyboard(
                onKey = { c -> if (query.length < 80) query += c },
                onDelete = { query = dropLastCharacter(query) },
                onEnter = { typing = false },
                enterLabel = "Find",
                enterIcon = HidaIcons.Search,
                onHide = { typing = false },
            )
        }
    }
}

/** A row as it is drawn, and marked for copying if its line goes on in the next. */
private fun TextDoc.row(index: Int): AnnotatedString = buildAnnotatedString {
    append(rows[index])
    if (index in cut) markGoesOn()
}

/** [row] with every occurrence of [needle] on a coloured ground. */
private fun marked(row: AnnotatedString, needle: String, colour: Color): AnnotatedString = buildAnnotatedString {
    append(row)
    var at = row.text.indexOf(needle, ignoreCase = true)
    while (at >= 0) {
        addStyle(SpanStyle(background = colour), at, at + needle.length)
        at = row.text.indexOf(needle, at + needle.length, ignoreCase = true)
    }
}
