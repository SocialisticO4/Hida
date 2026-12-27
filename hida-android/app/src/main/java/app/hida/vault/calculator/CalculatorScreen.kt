package app.hida.vault.calculator

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.PopupProperties
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.hida.vault.calculator.convert.CalcUnit
import app.hida.vault.calculator.convert.Rates
import app.hida.vault.calculator.convert.UnitCategory
import app.hida.vault.calculator.convert.openingPair
import app.hida.vault.calculator.convert.unitsOf
import app.hida.vault.core.BiometricPromptText
import app.hida.vault.core.BiometricResult
import app.hida.vault.core.ThemeMode
import app.hida.vault.core.UnlockResult
import app.hida.vault.core.Vault
import app.hida.vault.disguise.LauncherDisguiseBranding
import app.hida.vault.ui.components.Choice
import app.hida.vault.ui.components.ChoiceDialog
import app.hida.vault.ui.components.DialogButton
import app.hida.vault.ui.components.DialogShell
import app.hida.vault.ui.components.DialogText
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.SecurePolicy
import app.hida.vault.ui.theme.frontPageColor
import app.hida.vault.ui.theme.rememberHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** How the calculator was unlocked: the real vault, or the decoy (the vault stays locked). */
enum class UnlockMode { REAL, DECOY }

/**
 * The calculator: a working calculator, matching Google Calculator's look and behaviour, and the
 * vault's unlock screen.
 *
 * `=` on an entry of 4 to 128 digits is an unlock attempt through [Vault.unlock], which runs the
 * key derivation off the main thread and takes the same time whether the entry is the real secret,
 * the decoy or wrong. Anything else is maths. A wrong attempt does what
 * "=" on a bare number does in a calculator: nothing. The converter is the exception: "=" there is
 * only ever maths. The calculator always opens on the standard keys. On the real secret the session is cleared
 * and [onUnlock] gets [UnlockMode.REAL]; on the decoy, with the vault still locked,
 * [UnlockMode.DECOY]. With biometric unlock on, touching and holding `=` asks for it, so the menu
 * stays exactly a calculator's.
 *
 * Entries that are not digits (passphrases) cannot be typed here; the UI's other unlock style
 * handles those.
 */
@Composable
fun CalculatorScreen(
    theme: ThemeMode,
    onPickTheme: (ThemeMode) -> Unit,
    onUnlock: (UnlockMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Everything on this screen, its dialogs and pages included, wears the calculator's own colours.
    CalculatorTheme { CalculatorContent(theme, onPickTheme, onUnlock, modifier) }
}

@Composable
private fun CalculatorContent(
    theme: ThemeMode,
    onPickTheme: (ThemeMode) -> Unit,
    onUnlock: (UnlockMode) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val vault = remember { Vault.get(context) }
    val activity = LocalActivity.current as? FragmentActivity
    val scope = rememberCoroutineScope()
    var inFlightUnlock by remember { mutableStateOf(false) }
    val (kept, controller) = rememberKeptCalculator(unlocking = { inFlightUnlock })
    val haptics = rememberHaptics()

    var biometricAvailable by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        biometricAvailable = vault.isBiometricEnabled() && vault.isBiometricUnlockEnrolled() && vault.canUseBiometric()
    }

    fun onEquals() {
        // In the converter "=" after a bare amount is an everyday tap, so it is never a try at the PIN:
        // those are counted, and enough wrong ones lock or erase the vault.
        if (controller.mode == CalcMode.CONVERT) {
            controller.equals()
            return
        }
        val attempt = controller.digitsOnly()
        if (attempt == null || attempt.length !in Vault.DECOY_MIN_LENGTH..Vault.SECRET_MAX_LENGTH) {
            controller.equals()
            return
        }
        // A double tap must not queue a second key derivation or race the first one's navigation.
        // A sum has nothing to do with either, so it never waits for one.
        if (inFlightUnlock) return
        inFlightUnlock = true
        scope.launch {
            val result = try {
                vault.unlock(attempt)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // a Keystore failure reads as a wrong entry, not a crash
            } finally {
                inFlightUnlock = false
            }
            // Only an entry known to be wrong may come back on a recreated calculator: any other can be
            // a PIN (one tried during a lockout too), or the one that erased the vault.
            if (result !is UnlockResult.WrongSecret) kept.forget(controller)
            when (result) {
                UnlockResult.Success -> {
                    vault.clearSession()
                    onUnlock(UnlockMode.REAL)
                }
                UnlockResult.Decoy -> onUnlock(UnlockMode.DECOY)
                // Wrong, too soon after the last tries, wiped or failed: a calculator does nothing on "=" after
                // a bare number, so none of it shows. Settings > Unlock screen says that there is a wait.
                else -> Unit
            }
        }
    }

    fun unlockWithBiometric() {
        if (inFlightUnlock || activity == null) return
        inFlightUnlock = true
        scope.launch {
            // The sheet shows the disguise's launcher label, never the vault's name.
            val text = BiometricPromptText(title = LauncherDisguiseBranding.displayNameForAlias(vault.getIconAlias()))
            val result = try {
                vault.unlockWithBiometric(activity, text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                inFlightUnlock = false
            }
            when (result) {
                BiometricResult.Success -> {
                    kept.forget(controller)
                    vault.clearSession()
                    onUnlock(UnlockMode.REAL)
                }
                // The biometric key is gone (new fingerprint enrolled) or was never set up: the
                // long press stops asking; the secret still works. No message: it would name the vault.
                BiometricResult.KeyInvalidated, BiometricResult.NotEnrolled, BiometricResult.NotAvailable -> biometricAvailable = false
                else -> Unit
            }
        }
    }

    val actions = remember(biometricAvailable) {
        PadActions(
            key = controller::key,
            parens = controller::parens,
            delete = controller::delete,
            clear = controller::clear,
            equals = ::onEquals,
            equalsLongClick = if (biometricAvailable) ({ unlockWithBiometric() }) else null,
            toggleInverse = { controller.inverse = !controller.inverse },
            toggleDegrees = controller::toggleDegrees,
        )
    }

    // ───────── Converter ─────────
    var unitPage by remember { mutableStateOf<UnitPage?>(null) }
    var tip by remember { mutableStateOf(!vault.isConverterTipSeen()) }
    fun tipSeen() {
        if (!tip) return
        tip = false
        vault.setConverterTipSeen()
    }
    val category = CalcSession.category
    val converting = controller.mode == CalcMode.CONVERT
    val internet = remember { vault.isInternetAllowed() }
    // Only the converter's currencies need rates, and only converting money fetches any. The unit
    // list, where Currency can be picked from another category, makes do with the saved ones.
    val money = converting && category == UnitCategory.Currency
    if (money || unitPage is UnitPage.Units) {
        LifecycleResumeEffect(internet, money) {
            val job = scope.launch { if (internet && money) Rates.refresh(context) else Rates.load(context) }
            onPauseOrDispose { job.cancel() }
        }
    }
    val converter = if (converting && category != null) rememberConverter(controller, category, onPickUnit = { unitPage = UnitPage.Units(it) }) else null
    val withRates = money && internet
    val menuItems = remember(withRates) { if (withRates) MenuItem.entries else MenuItem.entries - MenuItem.UpdateRates }
    // Whether something is typed, not what: this whole screen must not be composed for every key.
    val nothingTyped by remember(controller) { derivedStateOf { controller.formulaText.isEmpty() } }

    var dialog by remember { mutableStateOf(CalcDialog.None) }
    var ratesFailed by remember { mutableStateOf(false) }

    Box(modifier.fillMaxSize().background(frontPageColor)) {
        CalculatorLayout(
            controller = controller,
            actions = actions,
            category = category,
            converter = converter,
            onMode = { mode ->
                tipSeen()
                // The converter needs a category first; tapped again, it offers the others.
                if (mode == CalcMode.CONVERT && (category == null || converting)) unitPage = UnitPage.Categories
                else controller.pickMode(mode)
            },
            tip = tip && !converting && nothingTyped,
            onTipDone = ::tipSeen,
            menuItems = menuItems,
            onMenu = { item ->
                when (item) {
                    MenuItem.ClearHistory -> dialog = CalcDialog.ClearHistory
                    MenuItem.Theme -> dialog = CalcDialog.Theme
                    MenuItem.UpdateRates -> scope.launch {
                        Rates.refresh(context, force = true)
                        if (Rates.update == Rates.Update.FAILED) ratesFailed = true
                    }
                    MenuItem.Privacy -> openPage(context, PRIVACY_PAGE)
                    MenuItem.Help -> openPage(context, HELP_PAGE)
                }
            },
        )
        AnimatedVisibility(
            visible = unitPage != null,
            enter = slideInVertically(tween(300)) { it / 8 } + fadeIn(tween(250)),
            exit = slideOutVertically(tween(250)) { it / 8 } + fadeOut(tween(150)),
        ) {
            var shown by remember { mutableStateOf<UnitPage>(UnitPage.Categories) }
            unitPage?.let { shown = it }
            when (val open = shown) {
                UnitPage.Categories -> CategoryList(
                    current = category.takeIf { converting },
                    onPick = pick@{
                        // A second tap, while the page is on its way out, is not a choice.
                        if (unitPage == null) return@pick
                        // An amount belongs to what it was typed for: metres do not become kilograms.
                        if (converting && it != category) controller.clear()
                        CalcSession.category = it
                        controller.pickMode(CalcMode.CONVERT)
                        unitPage = null
                    },
                    onClose = { unitPage = null },
                )
                is UnitPage.Units -> if (category != null) UnitList(
                    category = category,
                    selected = if (open.upper) converter?.from?.symbol else converter?.to?.symbol,
                    rates = Rates.table,
                    onPick = pick@{ picked, unit ->
                        if (unitPage == null) return@pick
                        if (picked != category) controller.clear()
                        pickUnit(picked, unit, open.upper)
                        unitPage = null
                    },
                    onClose = { unitPage = null },
                )
            }
        }
    }
    BackHandler(enabled = unitPage != null) { unitPage = null }

    when (dialog) {
        CalcDialog.None -> Unit
        CalcDialog.ClearHistory -> DialogShell(
            onDismiss = { dialog = CalcDialog.None },
            title = "Clear history and memory?",
            buttons = {
                DialogButton("Dismiss", { dialog = CalcDialog.None })
                DialogButton("Clear", {
                    controller.clearHistoryAndMemory()
                    dialog = CalcDialog.None
                })
            },
        ) {}
        CalcDialog.Theme -> ChoiceDialog(
            title = "Choose theme",
            options = listOf(
                Choice(ThemeMode.LIGHT, "Light"),
                Choice(ThemeMode.DARK, "Dark"),
                Choice(ThemeMode.SYSTEM, "System default"),
            ),
            selected = theme,
            onPick = {
                onPickTheme(it)
                dialog = CalcDialog.None
            },
            onDismiss = { dialog = CalcDialog.None },
        )
    }
    if (ratesFailed) {
        DialogShell(
            onDismiss = { ratesFailed = false },
            title = "Can't update exchange rates",
            buttons = { DialogButton("OK", { ratesFailed = false }) },
        ) { DialogText("Showing last saved rates. Reconnect to the internet and try again.") }
    }
    LaunchedEffect(controller) { snapshotFlow { controller.phase }.collect { if (it == Phase.ERROR) haptics.press() } }
}

/** Makes [unit] the converter's upper or lower one; from another category, with that one's usual partner. */
private fun pickUnit(category: UnitCategory, unit: CalcUnit, upper: Boolean) {
    val units = unitsOf(category, Rates.table)
    val (from, to) = CalcSession.pairs[category] ?: openingPair(category, units)
    val picked = unit.symbol
    // Picking the other side's unit makes the two change places: a unit against itself says nothing.
    CalcSession.pairs[category] = if (upper) picked to (if (to == picked) from else to) else (if (from == picked) to else from) to picked
    CalcSession.category = category
}

/** The units in use for [category], kept in step with the controller. Null until there are rates for money. */
@Composable
private fun rememberConverter(controller: CalcController, category: UnitCategory, onPickUnit: (Boolean) -> Unit): ConverterView? {
    val rates = Rates.table
    val units = unitsOf(category, rates)
    if (units.isEmpty()) return null
    val opening = remember(category, rates) { openingPair(category, units) }
    val chosen = CalcSession.pairs[category] ?: opening
    val from = units.firstOrNull { it.symbol == chosen.first } ?: units.first { it.symbol == opening.first }
    val to = units.firstOrNull { it.symbol == chosen.second } ?: units.first { it.symbol == opening.second }
    LaunchedEffect(controller, from, to) { controller.convertBetween(from, to, category) }
    return ConverterView(
        from, to,
        onPickUnit = onPickUnit,
        onSwap = { CalcSession.pairs[category] = to.symbol to from.symbol },
    )
}

private enum class CalcDialog { None, ClearHistory, Theme }

internal enum class MenuItem(val label: String, val icon: ImageVector) {
    ClearHistory("Clear history", HidaIcons.CalcClear),
    UpdateRates("Refresh exchange rate", HidaIcons.Sync),
    Theme("Choose theme", HidaIcons.Palette),
    Privacy("Privacy Policy", HidaIcons.CalcPrivacy),
    Help("Help", HidaIcons.CalcHelp),
}

// ───────────────────────── Layout ─────────────────────────

/** Where everything sits, as fractions of the height under the status bar. */
private class Fractions(val history: Float, val displayEnd: Float, val padTop: Float, val padBottom: Float)

/** [Fractions] with the history closed, partly pulled and open, which lies at t = 0, 0.5 and 1. */
private class Places(val toolbarEnd: Float, val closed: Fractions, val partial: Fractions, val open: Fractions) {
    fun at(t: Float, f: (Fractions) -> Float): Float =
        if (t <= 0.5f) lerp(f(closed), f(partial), t * 2f) else lerp(f(partial), f(open), (t - 0.5f) * 2f)
}

/** Closed is measured on Google Calculator 10 on a large Galaxy phone (December 2026). */
private val Upright = Places(
    toolbarEnd = 0.083f,
    closed = Fractions(history = 0.083f, displayEnd = 0.43f, padTop = 0.5f, padBottom = 1f),
    partial = Fractions(history = 0.22f, displayEnd = 0.57f, padTop = 0.64f, padBottom = 1f),
    open = Fractions(history = 0.653f, displayEnd = 1f, padTop = 1.07f, padBottom = 1.57f),
)

/** On its side, measured on the same phone: a low display over low keys, and a history that opens in one go. */
private val OnItsSide = Places(
    toolbarEnd = 0.16f,
    closed = Fractions(history = 0.16f, displayEnd = 0.384f, padTop = 0.53f, padBottom = 1f),
    partial = Fractions(history = 0.468f, displayEnd = 0.692f, padTop = 0.838f, padBottom = 1.308f),
    open = Fractions(history = 0.776f, displayEnd = 1f, padTop = 1.146f, padBottom = 1.616f),
)

/** Under the last row of keys. */
private val PadBottom = 2.dp

/** The scientific keys' share of the width beside the standard ones, on a phone on its side and on a tablet. */
private const val ScientificShare = 0.368f
private const val ScientificShareTablet = 0.5f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CalculatorLayout(
    controller: CalcController,
    actions: PadActions,
    category: UnitCategory?,
    /** Null outside the converter. */
    converter: ConverterView?,
    onMode: (CalcMode) -> Unit,
    tip: Boolean,
    onTipDone: () -> Unit,
    menuItems: List<MenuItem>,
    onMenu: (MenuItem) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val history = remember { Animatable(0f) }
    // Both movements are read only where things are placed and drawn: composing the keys and the
    // display again on every frame is what made them stutter.
    // The scientific keys start out slowly and end fast, and go back in by the same way.
    val sciTime = animateFloatAsState(if (controller.mode == CalcMode.SCIENTIFIC) 1f else 0f, tween(200, easing = LinearEasing), label = "sci")
    val sci = { EaseIn.transform(sciTime.value) }
    val historyShows by remember { derivedStateOf { history.value > 0f } }
    // The scientific keys are made ready once the first frame is out, so that fx opens at once.
    var sciReady by remember { mutableStateOf(controller.mode == CalcMode.SCIENTIFIC) }
    LaunchedEffect(Unit) {
        delay(300)
        sciReady = true
    }
    var menuOpen by remember { mutableStateOf(false) }
    val statusBars = WindowInsets.statusBars

    fun settleHistory(target: Float) {
        scope.launch { history.animateTo(target, tween(300)) }
    }
    BackHandler(enabled = history.targetValue > 0f) { settleHistory(0f) }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            // The open history runs up behind the status bar, as in Google Calculator.
            .drawBehind {
                if (history.value > 0f) drawRect(scheme.surfaceContainer, size = Size(size.width, statusBars.getTop(this).toFloat()))
            }
            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        val density = LocalDensity.current
        val landscape = maxWidth > maxHeight
        val tablet = minOf(maxWidth, maxHeight) >= 600.dp
        // Beside the standard keys instead of above them.
        val beside = landscape || tablet
        val places = if (landscape) OnItsSide else Upright
        val h = maxHeight
        val hPx = with(density) { h.toPx() }
        // The keys end above the system's navigation area, the gesture handle included, as Google
        // Calculator's do.
        val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
        val dragState = rememberDraggableState { dy ->
            val range = hPx * (places.open.displayEnd - places.closed.displayEnd)
            scope.launch { history.snapTo((history.value + dy / range).coerceIn(0f, 1f)) }
        }
        val drag = Modifier.draggable(
            dragState, Orientation.Vertical,
            onDragStopped = { velocity ->
                val now = history.value
                val target = when {
                    velocity > 1500f -> if (now < 0.5f) 0.5f else 1f
                    velocity < -1500f -> if (now > 0.5f) 0.5f else 0f
                    else -> listOf(0f, 0.5f, 1f).minBy { abs(it - now) }
                }
                if (landscape) settleHistory(if (target >= 0.5f) 1f else 0f) else settleHistory(target)
            },
        )

        val standard = remember(actions, landscape, tablet) { if (landscape && !tablet) wideKeys(actions) else standardKeys(actions) }
        val scientific = remember(actions, controller.inverse, controller.degrees, beside) {
            scientificKeys(actions, controller.inverse, controller.degrees).let { if (beside) turned(it) else it }
        }
        val toolbar = @Composable { height: Dp ->
            Toolbar(
                historyOpen = historyShows,
                // The button opens the part-pulled state, as in the real app; pulling further opens it fully.
                onHistory = { settleHistory(if (history.targetValue > 0f) 0f else if (landscape) 1f else 0.5f) },
                menuOpen = menuOpen,
                onMenuOpen = { menuOpen = it },
                menuItems = menuItems,
                onMenu = onMenu,
                modifier = Modifier.fillMaxWidth().height(height),
            )
        }
        fun at(f: (Fractions) -> Float): Float = hPx * places.at(history.value, f)
        val inset = with(density) { bottomInset.toPx() }
        val gap = with(density) { KeyGap.toPx() }
        val padBottom = with(density) { PadBottom.toPx() }
        val share = if (tablet) ScientificShareTablet else ScientificShare
        // Put away beside the keys, the scientific ones still keep their two edges of 4 dp.
        val closedShare = if (tablet) 0f else KeyGap * 2 / maxWidth
        // Where the standard keys begin with the scientific ones [open]. Above them, all eight rows
        // are the same height in the end, 4 dp apart; beside them, only the width gives way.
        fun standardTop(open: Float): Float {
            val top = at { it.padTop }
            if (beside) return top
            val evenRow = (at { it.padBottom } - inset - top - gap * 8 - padBottom) / 8
            return top + (evenRow + gap) * 3 * open
        }

        // History, behind and above the display.
        if (historyShows) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .band({ 0f }) { at { it.history } }
                    // To both edges of the screen, past a camera at the side.
                    .drawBehind { drawRect(scheme.surfaceContainer, Offset(-size.width, 0f), Size(size.width * 3, size.height)) }
                    .then(drag)
                    .padding(top = h * places.toolbarEnd)
                    .graphicsLayer { alpha = (history.value * 3f).coerceAtMost(1f) },
            ) { HistoryList(CalcSession.history, onPick = { entry ->
                entry.conversion?.let {
                    CalcSession.category = it.category
                    CalcSession.pairs[it.category] = it.from.symbol to it.to.symbol
                    controller.pickMode(CalcMode.CONVERT)
                }
                controller.restore(entry)
                settleHistory(0f)
            }) }
        }

        // The display, a sheet over the history with a handle while history shows.
        Box(
            Modifier
                .fillMaxWidth()
                .band({ if (history.value > 0f) at { it.history } else hPx * places.toolbarEnd }) { at { it.displayEnd } }
                .background(frontPageColor)
                .then(drag),
        ) {
            if (historyShows) SheetHandle(Modifier.align(Alignment.TopCenter)) { (history.value * 2f).coerceAtMost(1f) }
            val displayHeight = h * (places.closed.displayEnd - places.toolbarEnd)
            val place = Modifier.fillMaxWidth().height(displayHeight).padding(top = if (historyShows) 16.dp else 0.dp)
            if (converter != null) {
                ConverterDisplay(controller, converter, place, sideBySide = landscape)
            } else {
                CalcDisplay(controller, screenHeight = h, header = historyShows, headerAlpha = { (history.value * 2f).coerceAtMost(1f) }, modifier = place)
            }
        }

        // The mode buttons, between the display and the keys.
        val modesStart = if (tablet) 22.dp else if (landscape) 14.dp else 13.dp
        Box(Modifier.fillMaxWidth().band({ at { it.displayEnd } }) { at { it.padTop } }) {
            ModeButtons(controller.mode, category, onMode, Modifier.padding(start = modesStart))
        }

        // Scientific keys, folding out above or beside the standard pad. Kept ready, but neither
        // placed nor there for touch and TalkBack, while they are in.
        val low = landscape && !tablet
        if (sciReady || controller.mode == CalcMode.SCIENTIFIC) {
            KeyGrid(
                scientific,
                Modifier
                    .fillMaxWidth()
                    .band({ at { it.padTop } }, shown = { sci() > 0f }, right = { if (beside) share * sci() else 1f }) {
                        if (beside) at { it.padBottom } - inset else standardTop(sci())
                    },
                edgeBottom = if (low) KeyGap else if (beside) PadBottom else 0.dp,
                low = low,
            )
        }
        KeyGrid(
            standard,
            Modifier
                .fillMaxWidth()
                .band({ standardTop(sci()) }, left = { if (beside) lerp(closedShare, share, sci()) else 0f }) { at { it.padBottom } - inset },
            edgeBottom = PadBottom,
            low = low,
        )
        if (tip && !historyShows) {
            Box(Modifier.fillMaxWidth().height(h * places.closed.displayEnd - 6.dp).padding(start = modesStart + 2.dp), contentAlignment = Alignment.BottomStart) {
                ConverterTip(onTipDone)
            }
        }

        toolbar(h * places.toolbarEnd)
    }
}

/** The short bar on the display's top edge while the history shows above it. */
@Composable
private fun SheetHandle(modifier: Modifier, opaque: () -> Float) {
    Box(
        modifier
            .padding(top = 9.dp)
            // Measured on the Play Store pictures: 22 by 4 dp, a muted lilac.
            .size(width = 22.dp, height = 4.dp)
            .graphicsLayer { alpha = opaque() }
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f), CircleShape)
            .clearAndSetSemantics { },
    )
}

/**
 * Fills the height from [top] to [bottom], in pixels from the top of the parent, and the width from
 * [left] to [right], as shares of the parent's. All are read while laying out, so an animation can
 * move them without anything being composed. Not placed at all while [shown] is false, though its
 * content is kept.
 */
private fun Modifier.band(
    top: () -> Float,
    shown: () -> Boolean = { true },
    left: () -> Float = { 0f },
    right: () -> Float = { 1f },
    bottom: () -> Float,
): Modifier = layout { content, parent ->
    val from = top().roundToInt()
    val height = (bottom().roundToInt() - from).coerceAtLeast(0)
    val start = (parent.maxWidth * left()).roundToInt()
    val width = ((parent.maxWidth * right()).roundToInt() - start).coerceAtLeast(0)
    val placed = content.measure(Constraints.fixed(width, height))
    // The parent's own size at most: a taller child would be centred on it.
    layout(parent.maxWidth, height.coerceAtMost(parent.maxHeight)) { if (shown()) placed.place(start, from) }
}

/** History on the left, the overflow menu on the right. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Toolbar(
    historyOpen: Boolean,
    onHistory: () -> Unit,
    menuOpen: Boolean,
    onMenuOpen: (Boolean) -> Unit,
    menuItems: List<MenuItem>,
    onMenu: (MenuItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    Row(modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = {
                haptics.press()
                onHistory()
            },
            shapes = IconButtonDefaults.shapes(),
            colors = if (historyOpen) IconButtonDefaults.filledTonalIconButtonColors() else IconButtonDefaults.iconButtonColors(),
            modifier = Modifier.semantics { contentDescription = if (historyOpen) "History mode on" else "History mode off" },
        ) { Icon(HidaIcons.CalcHistory, null, tint = if (historyOpen) LocalContentColor.current else scheme.onSurfaceVariant) }
        Spacer(Modifier.weight(1f))
        Box {
            IconButton(onClick = {
                haptics.press()
                onMenuOpen(true)
            }, shapes = IconButtonDefaults.shapes(), colors = if (menuOpen) IconButtonDefaults.filledTonalIconButtonColors() else IconButtonDefaults.iconButtonColors()) {
                Icon(HidaIcons.MoreVert, "More options", tint = if (menuOpen) LocalContentColor.current else scheme.onSurfaceVariant)
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { onMenuOpen(false) },
                properties = PopupProperties(focusable = true, securePolicy = SecurePolicy),
                shape = RoundedCornerShape(28.dp),
                // The digit keys' colour, as in the real app.
                containerColor = scheme.surfaceContainerHighest,
            ) {
                for (item in menuItems) {
                    DropdownMenuItem(
                        text = { Text(item.label) },
                        leadingIcon = { Icon(item.icon, null, Modifier.size(20.dp)) },
                        onClick = {
                            haptics.press()
                            onMenuOpen(false)
                            onMenu(item)
                        },
                    )
                }
            }
        }
    }
}

// ───────────────────────── Help and privacy ─────────────────────────

/**
 * Where the menu's Privacy Policy and Help lead, as in Google Calculator 10.0. The first is the address in
 * that app; its Help is a screen of Google Play services with no address, so ours is Google's own help
 * page for the calculator. Hida's own help and privacy texts are in the vault, under Settings > About.
 */
internal const val PRIVACY_PAGE = "https://policies.google.com/privacy"
internal const val HELP_PAGE = "https://support.google.com/pixelphone/answer/18872014"

/**
 * Opens [address] in the phone's browser, with a plain link and nothing added, as the real app does. It is
 * the browser that goes online. Without one nothing happens, as there.
 */
private fun openPage(context: Context, address: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, address.toUri()))
    } catch (_: ActivityNotFoundException) {
    }
}
