package app.hida.vault.ui.screens.settings

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalDensity
import app.hida.vault.ui.components.PinKeyHeight
import app.hida.vault.ui.components.PinKeyHeightCompact
import app.hida.vault.ui.components.rememberPressShape
import app.hida.vault.ui.components.NoteCard
import app.hida.vault.ui.components.PageIntro
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hida.vault.calculator.convert.RateTable
import app.hida.vault.calculator.convert.Rates
import app.hida.vault.core.SecretKind
import app.hida.vault.core.UnlockStyle
import app.hida.vault.core.Vault
import app.hida.vault.disguise.IconAliasSwitcher
import app.hida.vault.disguise.LauncherDisguiseBranding
import app.hida.vault.ui.components.ConfirmDialog
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.theme.IconHue
import app.hida.vault.ui.components.HidaTopBar
import app.hida.vault.ui.components.Loading
import app.hida.vault.ui.components.PIN_MAX
import app.hida.vault.ui.components.PinDots
import app.hida.vault.ui.components.PinPad
import app.hida.vault.ui.components.RadioRow
import app.hida.vault.ui.components.SecretBox
import app.hida.vault.ui.components.SecretKeyboard
import app.hida.vault.ui.components.SegmentCard
import app.hida.vault.ui.components.SegmentedGroup
import app.hida.vault.ui.components.SwitchRow
import app.hida.vault.ui.components.isWeakPin
import app.hida.vault.ui.components.passphraseHint
import app.hida.vault.ui.theme.ScreenMargin
import app.hida.vault.ui.theme.rememberHaptics
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ───────────────────────── Secrets ─────────────────────────

/**
 * Entering a new secret on a page of its own. It is typed on Hida's own PIN pad or keyboard,
 * never the system keyboard. [onSubmit] returns an error to show, or null once it has saved and
 * left the page. Nothing typed outlives the page.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SecretPage(
    title: String,
    intro: String,
    minLength: Int,
    allowPassphrase: Boolean,
    confirmTwice: Boolean,
    onBack: () -> Unit,
    onSubmit: suspend (String) -> String?,
    startWithPassphrase: Boolean = false,
    onRemove: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var passphrase by remember { mutableStateOf(startWithPassphrase) }
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var shown by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val value = if (confirming) second else first
    val limit = if (passphrase) Vault.SECRET_MAX_LENGTH else PIN_MAX
    fun reject(message: String) {
        error = message
        haptics.error()
    }

    val enter: () -> Unit = enter@{
        if (saving) return@enter
        if (!confirming) {
            when {
                first.length < minLength -> return@enter reject("Use at least $minLength ${if (passphrase) "characters" else "digits"}")
                confirmTwice && !passphrase && isWeakPin(first) -> {
                    first = ""
                    return@enter reject("Too easy to guess. Avoid repeats and runs like 123456.")
                }
                confirmTwice -> {
                    confirming = true
                    error = null
                    return@enter
                }
            }
        } else if (second != first) {
            second = ""
            return@enter reject("They don’t match. Try again.")
        }
        saving = true
        scope.launch {
            val problem = onSubmit(first)
            saving = false
            if (problem != null) {
                confirming = false
                second = ""
                reject(problem)
            }
        }
    }

    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxSize()
            .background(scheme.background)
            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Horizontal)),
    ) {
        HidaTopBar(
            if (confirming) "Enter it again" else title,
            onBack = onBack,
            actions = {
                if (onRemove != null && !confirming) {
                    TextButton(
                        onClick = {
                            haptics.press()
                            onRemove()
                        },
                        shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                        enabled = !saving,
                    ) { Text("Remove", color = scheme.error) }
                }
            },
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val compact = maxHeight - with(LocalDensity.current) { screenEdges.getBottom(this).toDp() } < 600.dp
            Column(Modifier.fillMaxSize().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // With a large font or a short window the introduction gives way and scrolls: the
                // dots, the message under them and the pad always stay on screen.
                Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = ScreenMargin), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (confirming) "Type it once more to be sure." else intro,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).widthIn(max = 360.dp),
                    )
                    Box(Modifier.padding(top = if (compact) 12.dp else 24.dp).widthIn(max = 480.dp)) {
                        if (passphrase) SecretBox(value, shown, { shown = !shown }, error = error != null)
                        else PinDots(value.length)
                    }
                    val hint = error ?: if (passphrase && !confirming) passphraseHint(first) else null
                    Text(
                        hint ?: "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (error != null) scheme.error else scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .heightIn(min = 40.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (allowPassphrase && !confirming) {
                    TextButton(
                        onClick = {
                            haptics.select()
                            passphrase = !passphrase
                            first = ""
                            error = null
                        },
                        shapes = androidx.compose.material3.ButtonDefaults.shapes(),
                        enabled = !saving,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(if (passphrase) "Use a PIN instead" else "Use a passphrase instead", textAlign = TextAlign.Center) }
                }
                val enterLabel = when {
                    saving -> "Saving"
                    confirmTwice && !confirming -> "Next"
                    else -> "Save"
                }
                val type: (Char) -> Unit = { c ->
                    if (value.length < limit) {
                        error = null
                        if (confirming) second += c else first += c
                    }
                }
                val delete = {
                    error = null
                    if (confirming) second = second.dropLast(1) else first = first.dropLast(1)
                }
                if (passphrase) {
                    SecretKeyboard(
                        type, delete, enter, enterLabel,
                        enterIcon = if (confirmTwice && !confirming) HidaIcons.ArrowForward else HidaIcons.Check,
                        enterEnabled = value.length >= minLength, enabled = !saving, busy = saving, secret = !shown,
                    )
                } else {
                    PinPad(
                        type, delete, enter, enterLabel,
                        Modifier
                            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom))
                            .padding(start = ScreenMargin, end = ScreenMargin, bottom = if (compact) 12.dp else 24.dp)
                            .widthIn(max = 400.dp),
                        enterEnabled = value.length >= minLength, enabled = !saving,
                        keyHeight = if (compact) PinKeyHeightCompact else PinKeyHeight,
                    )
                }
            }
        }
    }
}

// ───────────────────────── Choices ─────────────────────────

@Composable
internal fun UnlockStylePage(current: UnlockStyle, secretKind: SecretKind, decoy: Boolean, onBack: () -> Unit, onPick: (UnlockStyle) -> Unit) {
    SettingsPage("Unlock screen", onBack = onBack) {
        PageIntro(if (current == UnlockStyle.KEYPAD) HidaIcons.Dialpad else HidaIcons.Calculate, "What you see when Hida opens, before it is unlocked.", IconHue.Violet)
        SegmentedGroup(Modifier.selectableGroup()) {
            item {
                RadioRow(it, "Calculator", current == UnlockStyle.CALCULATOR, { onPick(UnlockStyle.CALCULATOR) },
                    supporting = "Works like a calculator. Type your PIN, then =.")
            }
            item {
                RadioRow(it, "Keypad", current == UnlockStyle.KEYPAD, { onPick(UnlockStyle.KEYPAD) },
                    supporting = "A plain PIN pad, no disguise.")
            }
        }
        if (secretKind == SecretKind.TEXT) {
            // The decoy is opened with a PIN: there, a "passphrase" would say that this is not the real vault.
            NoteCard(
                if (decoy) "For now Hida opens on its own screen with a keyboard, whichever you pick."
                else "Your secret is a passphrase, which a calculator can’t type, so Hida opens on its own passphrase screen whichever you pick.",
            )
        } else {
            NoteCard("A wrong PIN just stays on the calculator’s display." + if (decoy) "" else " The decoy PIN is typed the same way as yours.")
            NoteCard(
                "After three wrong tries in a row Hida makes you wait, 5 seconds at first and up to 5 minutes. The calculator doesn’t " +
                    "show it: until the wait is over, even the right PIN does nothing.",
            )
        }
    }
}

@Composable
internal fun AutoLockPage(current: Long, onBack: () -> Unit, onPick: (Long) -> Unit) {
    SettingsPage("Auto-lock", onBack = onBack) {
        PageIntro(HidaIcons.LockClock, "Hida locks after this long without a touch, or this long after you leave it.", IconHue.Orange)
        SegmentedGroup(Modifier.selectableGroup()) {
            for ((ms, label) in TIMEOUTS) item { RadioRow(it, label, current == ms, { onPick(ms) }) }
        }
        NoteCard("“When the phone locks” locks Hida as soon as the screen goes off.")
        NoteCard("While Hida is open, playing video or audio counts as a touch, and moving files in or out is finished first.")
    }
}

@Composable
internal fun EraseAfterPage(current: Int, secretNoun: String, calculatorUnlock: Boolean, onBack: () -> Unit, onPick: (Int) -> Unit) {
    var pending by remember { mutableStateOf<Int?>(null) }
    SettingsPage("Erase after wrong tries", onBack = onBack) {
        PageIntro(HidaIcons.AutoDelete, "After this many wrong ${secretNoun}s in a row, every file in the vault is deleted.", IconHue.Red)
        SegmentedGroup(Modifier.selectableGroup()) {
            for ((tries, label) in ERASE_AFTER) item {
                RadioRow(it, label, current == tries, {
                    when {
                        tries == current -> Unit
                        // Turning it off, or making it more forgiving, needs no second question.
                        tries == 0 || (current in 1 until tries) -> onPick(tries)
                        else -> pending = tries
                    }
                })
            }
        }
        NoteCard("Waiting times between tries still apply.")
        if (calculatorUnlock) {
            // The calculator cannot tell a sum from a try: "=" after a bare number is checked as a PIN.
            NoteCard("On the calculator, a plain number of 4 or more digits followed by = counts as a try. Anyone doing that often enough erases the vault.")
        }
    }
    pending?.let { tries ->
        ConfirmDialog(
            icon = HidaIcons.AutoDelete,
            title = "Erase after $tries wrong tries?",
            body = "If a wrong $secretNoun is entered $tries times in a row, every file in the vault is deleted. This cannot be undone, even by you.",
            confirmLabel = "Turn on",
            onConfirm = {
                onPick(tries)
                pending = null
            },
            onDismiss = { pending = null },
        )
    }
}

/** The one thing Hida uses the internet for, the switch that stops it, and how old the saved rates are. */
@Composable
internal fun InternetPage(on: Boolean, onBack: () -> Unit, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { Rates.load(context) }
    SettingsPage("Internet", onBack = onBack) {
        PageIntro(HidaIcons.Internet, "Hida goes online only to fetch currency rates for the calculator’s converter.", IconHue.Blue)
        SegmentedGroup {
            item { SwitchRow(it, HidaIcons.Sync, "Update currency rates", on, onChange, hue = IconHue.Green) }
        }
        NoteCard(
            if (on) "Rates are fetched when you open Currency in the calculator. Nothing about you, your amounts or your files is sent."
            else "Hida does not use the internet. Currency uses the last rates it saved.",
        )
        Rates.table?.let { rates ->
            val age = remember(rates, on) { ratesAge(rates, System.currentTimeMillis(), internet = on) }
            NoteCard(
                "Currency rates: $age. They come from a free public list that is published once a day, so a bank or card can give you a different rate. " +
                    "Without a connection, the calculator uses the last rates it saved.",
            )
        }
    }
}

/** How old the rates are: minutes or hours on the day they were fetched, after that their date. */
internal fun ratesAge(rates: RateTable, now: Long, internet: Boolean): String {
    val minutes = (now - rates.fetchedAt) / 60_000
    val hours = minutes / 60
    return when {
        !internet || rates.fetchedAt == 0L || minutes < 0 || hours >= 24 -> {
            val day = LocalDate.parse(rates.date).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
            "last updated $day"
        }
        minutes < 1 -> "updated just now"
        hours < 1 -> "updated ${minutes}m ago"
        else -> "updated ${hours}h ago"
    }
}

// ───────────────────────── App icon ─────────────────────────

/** The disguise picker: real launcher art, three to a row, with the launcher names. */
@Composable
internal fun AppIconPage(current: String, onBack: () -> Unit, onPick: (String) -> Unit) {
    val haptics = rememberHaptics()
    val scheme = MaterialTheme.colorScheme
    SettingsPage("App icon", onBack = onBack) {
        PageIntro(HidaIcons.Apps, "The icon and name Hida shows on your home screen and in the app list.", IconHue.Pink)
        // Three to a row while "Calculator" fits a third of the card whole.
        val columns = if (LocalDensity.current.fontScale >= 1.5f) 2 else 3
        SegmentCard(Modifier.selectableGroup()) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (row in IconAliasSwitcher.LAUNCHER_ALIASES.chunked(columns)) {
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (alias in row) {
                            val active = alias == current
                            val art = rememberDisguiseIcon(alias)
                            val source = remember { MutableInteractionSource() }
                            Column(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .heightIn(min = 104.dp)
                                    // The chosen one rounds off, any of them tightens under the finger.
                                    .clip(rememberPressShape(source, rest = if (active) 28.dp else 20.dp, pressed = 12.dp))
                                    .background(if (active) scheme.secondaryContainer else Color.Transparent)
                                    .selectable(active, source, LocalIndication.current, role = Role.RadioButton) {
                                        haptics.select()
                                        onPick(alias)
                                    }
                                    .padding(horizontal = 4.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box {
                                    if (art != null) Image(art, null, Modifier.size(48.dp))
                                    else Icon(HidaIcons.Apps, null, Modifier.size(48.dp))
                                    if (active) {
                                        Surface(
                                            shape = CircleShape, color = scheme.primary, contentColor = scheme.onPrimary,
                                            modifier = Modifier.align(Alignment.BottomEnd).size(20.dp),
                                        ) { Icon(HidaIcons.Check, null, Modifier.padding(3.dp)) }
                                    }
                                }
                                Text(
                                    LauncherDisguiseBranding.displayNameForAlias(alias),
                                    modifier = Modifier.padding(top = 8.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = scheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                LauncherDisguiseBranding.variantForAlias(alias)?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
                                }
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        NoteCard("Your phone’s app info page still says Hida.")
    }
}

// ───────────────────────── Licences ─────────────────────────

/**
 * The notices file is hard-wrapped at about 76 columns, which re-wraps raggedly on a phone. This
 * joins a line to the one before it when that one was plainly cut by the wrap (the next word
 * would not have fitted) and both have the same indent; blank lines, headings, copyright lines
 * and the indented blocks of the licence texts stay where they are.
 */
private fun reflowNotices(text: String): String {
    val out = StringBuilder()
    var previous = ""
    for (raw in text.lineSequence()) {
        val line = raw.trimEnd()
        val indent = line.length - line.trimStart().length
        val firstWord = line.trimStart().substringBefore(' ')
        val joins = previous.isNotBlank() && line.isNotBlank() &&
            indent == previous.length - previous.trimStart().length &&
            previous.length + 1 + firstWord.length > 70 &&
            !line.startsWith("---", indent) && !previous.trimStart().startsWith("---")
        if (joins) out.append(' ').append(line, indent, line.length) else {
            if (out.isNotEmpty()) out.append('\n')
            out.append(line)
        }
        previous = line
    }
    return out.toString()
}

/** The open-source notices, read from the APK's assets. */
@Composable
internal fun LicencesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val text by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.assets.open("open_source_licenses.txt").bufferedReader().use { it.readText() } }.getOrElse { "" }
        }
    }
    SettingsPage("Licences", onBack = onBack) {
        val body = text
        if (body == null) {
            Loading(Modifier.fillMaxWidth().height(120.dp))
        } else {
            SegmentCard {
                Text(
                    reflowNotices(body).ifEmpty { "No notices found." },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                )
            }
        }
    }
}
