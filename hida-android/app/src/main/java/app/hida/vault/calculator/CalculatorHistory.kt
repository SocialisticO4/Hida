package app.hida.vault.calculator

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.theme.GoogleSansFlex
import app.hida.vault.ui.theme.rememberHaptics
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/**
 * Past calculations, newest at the foot (next to the display they were typed on), a heading
 * over each day. A tap puts one back; a long press copies its formula.
 */
@Composable
internal fun HistoryList(history: List<HistoryEntry>, onPick: (HistoryEntry) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    if (history.isEmpty()) {
        Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(HidaIcons.CalcHistory, null, Modifier.size(24.dp), tint = scheme.onSurfaceVariant)
            Text("No History", style = LineStyle.copy(fontSize = 20.sp, lineHeight = 26.sp), color = scheme.onSurfaceVariant)
        }
        return
    }
    val newestFirst = history.asReversed()
    val state = rememberLazyListState()
    LazyColumn(modifier.fillMaxSize(), state = state, reverseLayout = true, contentPadding = PaddingValues(bottom = 32.dp)) {
        var i = 0
        while (i < newestFirst.size) {
            val day = dayStart(newestFirst[i].time)
            var j = i
            while (j < newestFirst.size && dayStart(newestFirst[j].time) == day) j++
            val group = newestFirst.subList(i, j)
            // Reversed layout: emitted bottom-up, so the day's heading comes after its entries.
            items(group, key = { it.id }) { entry -> HistoryRow(entry, onPick) }
            item(key = "day-$day") { DayHeading(day, first = j >= newestFirst.size) }
            i = j
        }
    }
}

@Composable
private fun DayHeading(day: Long, first: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        if (!first) HorizontalDivider(Modifier.padding(vertical = 14.dp), color = scheme.outlineVariant)
        Text(
            dayLabel(day),
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).semantics { heading() },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(entry: HistoryEntry, onPick: (HistoryEntry) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val context = LocalContext.current
    val copy = {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("Calculator", entry.title))
        Unit
    }
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                // The long press vibrates below, as Settings says.
                hapticFeedbackEnabled = false,
                onClick = {
                    haptics.press()
                    onPick(entry)
                },
                onLongClick = {
                    haptics.heavy()
                    copy()
                },
            )
            .heightIn(min = 48.dp)
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .clearAndSetSemantics {
                contentDescription = "${speakable(entry.title)} equals ${speakable(entry.resultText)}"
                role = Role.Button
                onClick("Use this calculation") { onPick(entry); true }
                onLongClick("Copy") { copy(); true }
            },
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            piText(groupDigits(entry.title)),
            style = LineStyle,
            color = scheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            inlineContent = piInlineContent(scheme.onSurfaceVariant),
        )
        Text(
            groupDigits(entry.resultText),
            style = LineStyle,
            color = scheme.onSurfaceVariant,
            // With large type a long answer shrinks to fit: cut short, it would be a wrong number.
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 22.sp, stepSize = 1.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A sum and its answer are set alike, as in Google Calculator 10. */
private val LineStyle = TextStyle(fontFamily = GoogleSansFlex, fontSize = 22.sp, lineHeight = 28.sp, fontFeatureSettings = "tnum")

private fun dayStart(time: Long): Long = Calendar.getInstance().apply {
    timeInMillis = time
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayLabel(day: Long): String {
    val today = dayStart(System.currentTimeMillis())
    return when {
        day == today -> "Today"
        day == dayStart(today - DateUtils.DAY_IN_MILLIS / 2) -> "Yesterday"
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(day))
    }
}
