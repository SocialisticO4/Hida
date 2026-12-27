package app.hida.vault.ui.screens.settings

import app.hida.vault.ui.theme.balanced
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hida.vault.core.MediaFile
import app.hida.vault.core.Vault
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.SegmentCard
import app.hida.vault.ui.components.WideButton
import app.hida.vault.ui.components.formatBytes
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.theme.IconHue
import app.hida.vault.ui.theme.colors
import app.hida.vault.ui.theme.rememberHaptics
import java.text.NumberFormat

/**
 * The head of Settings: the state in bold in the middle of an
 * accent card with the one action under it, then what the vault holds in one large number.
 *
 * The second card is there only when the vault holds something. That is also what keeps the decoy, which is always empty,
 * looking like any other empty vault.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VaultCard(timeout: Long, onAutoLock: () -> Unit) {
    val app = LocalApp.current
    val haptics = rememberHaptics()
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(CardGap)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = scheme.primaryContainer, contentColor = scheme.onPrimaryContainer) {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "Vault open",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    lockLine(timeout),
                    style = MaterialTheme.typography.bodyLarge.balanced(),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    WideButton("Lock now", { app.lock() }, Modifier.weight(1f), icon = HidaIcons.Lock, heavy = true)
                    FilledTonalIconButton(
                        onClick = {
                            haptics.press()
                            onAutoLock()
                        },
                        shapes = IconButtonDefaults.shapes(),
                        modifier = Modifier.size(56.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = scheme.onPrimaryContainer.copy(alpha = 0.12f),
                            contentColor = scheme.onPrimaryContainer,
                        ),
                    ) { Icon(HidaIcons.Timer, "Change auto-lock", Modifier.size(24.dp)) }
                }
            }
        }
        val hidden = app.gallery.hidden
        val held = remember(app.media, hidden) { vaultContents(app.media.filter { it.path !in hidden }) }
        if (held.count > 0) ContentsCard(held)
    }
}

/** What the vault holds: how many files, how large they are together, and their kinds as shares of one bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContentsCard(held: VaultContents) {
    val scheme = MaterialTheme.colorScheme
    val number = NumberFormat.getIntegerInstance()
    SegmentCard {
        Column(Modifier.padding(20.dp)) {
            // The words go under the number where large text would squeeze them between it and the size.
            val narrow = LocalDensity.current.fontScale >= 1.3f
            val words = @Composable { place: Modifier ->
                Text(
                    if (held.count == 1) "file locked away" else "files locked away",
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface,
                    modifier = place,
                )
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    number.format(held.count),
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Bold,
                    color = scheme.primary,
                    modifier = Modifier.alignByBaseline(),
                )
                if (narrow) Spacer(Modifier.weight(1f)) else words(Modifier.weight(1f).alignByBaseline())
                Text(
                    formatBytes(held.bytes),
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.alignByBaseline(),
                )
            }
            if (narrow) words(Modifier)
            // The kinds, by their number. A kind of a few files still gets a piece wide enough to see.
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 14.dp).height(12.dp).clearAndSetSemantics { },
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                for ((kind, count) in held.kinds) Box(
                    Modifier
                        .weight((count.toFloat() / held.count).coerceAtLeast(0.05f))
                        .fillMaxHeight()
                        .background(kind.hue.colors().container, CircleShape),
                )
            }
            // One line of chips where all fit, two even pairs where the fourth would be left alone under the others.
            BoxWithConstraints {
                val room = maxWidth / LocalDensity.current.fontScale
                val pairs = held.kinds.size == 4 && room > 250.dp && room < 380.dp
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    maxItemsInEachRow = if (pairs) 2 else Int.MAX_VALUE,
                ) {
                    for ((kind, count) in held.kinds) {
                        val colors = kind.hue.colors()
                        Row(
                            (if (pairs) Modifier.weight(1f) else Modifier)
                                .background(colors.container, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                        ) {
                            Text(number.format(count), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colors.ink)
                            Text(if (count == 1) kind.one else kind.many, style = MaterialTheme.typography.labelLarge, color = colors.ink, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

private val CardGap = 8.dp

internal enum class VaultKind(val one: String, val many: String, val hue: IconHue) {
    Photos("photo", "photos", IconHue.Green),
    Videos("video", "videos", IconHue.Pink),
    Audio("audio", "audio", IconHue.Violet),
    Documents("document", "documents", IconHue.Blue),
}

/** The files of the vault, counted. [kinds] has only those there are any of. */
internal class VaultContents(val count: Int, val bytes: Long, val kinds: List<Pair<VaultKind, Int>>)

internal fun vaultContents(files: List<MediaFile>): VaultContents {
    val counts = files.groupingBy {
        when {
            it.isAudio -> VaultKind.Audio
            it.isDocument -> VaultKind.Documents
            it.isVideo -> VaultKind.Videos
            else -> VaultKind.Photos
        }
    }.eachCount()
    return VaultContents(files.size, files.sumOf { it.contentSize }, VaultKind.entries.mapNotNull { kind -> counts[kind]?.let { kind to it } })
}

/** When the open vault will lock without being told to. */
internal fun lockLine(timeout: Long): String =
    if (timeout == Vault.SESSION_TIMEOUT_LOCK_ON_DEVICE) "Locks itself when the phone locks"
    else "Locks itself after ${timeoutLabel(timeout)}"
