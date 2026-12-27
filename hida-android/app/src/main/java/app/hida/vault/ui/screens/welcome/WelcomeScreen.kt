package app.hida.vault.ui.screens.welcome

import androidx.compose.foundation.layout.fillMaxHeight
import app.hida.vault.ui.components.PinKeyHeight
import app.hida.vault.ui.components.PinKeyHeightCompact
import app.hida.vault.ui.theme.balanced
import app.hida.vault.ui.components.rememberPressShape
import app.hida.vault.ui.components.stageWash
import app.hida.vault.ui.components.MarkInk
import app.hida.vault.ui.components.VaultMark
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hida.vault.core.BiometricPromptText
import app.hida.vault.core.BiometricResult
import app.hida.vault.core.SecretKind
import app.hida.vault.core.UnlockStyle
import app.hida.vault.core.Vault
import app.hida.vault.ui.components.BadgeShapes
import app.hida.vault.ui.components.ButtonEmphasis
import app.hida.vault.ui.components.HeroBadge
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.IconAction
import app.hida.vault.ui.components.PIN_MAX
import app.hida.vault.ui.components.PIN_MIN
import app.hida.vault.ui.components.PinDots
import app.hida.vault.ui.components.PinPad
import app.hida.vault.ui.components.SecretBox
import app.hida.vault.ui.components.SecretKeyboard
import app.hida.vault.ui.components.WideButton
import app.hida.vault.ui.components.isWeakPin
import app.hida.vault.ui.components.passphraseHint
import app.hida.vault.ui.findActivity
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.theme.ScreenMargin
import app.hida.vault.ui.theme.LocalTitleFaces
import androidx.compose.ui.text.font.FontWeight
import app.hida.vault.ui.theme.frontKeyColor
import app.hida.vault.ui.theme.frontPageColor
import app.hida.vault.ui.theme.rememberHaptics
import kotlinx.coroutines.launch

private enum class Step { Intro, Style, Secret, Biometric }

/** First run: what Hida is, how it will open, the secret, and biometric unlock. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WelcomeScreen() {
    val app = LocalApp.current
    var step by remember { mutableStateOf(Step.Intro) }
    var style by remember { mutableStateOf(UnlockStyle.CALCULATOR) }

    BackHandler(enabled = step != Step.Intro) { step = Step.entries[step.ordinal - 1] }
    // The header's Back does what the system Back does, so a step that has its own "back"
    // (confirm returns to create) gets it from both.
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher

    Column(
        Modifier
            .fillMaxSize()
            .background(frontPageColor)
            .stageWash()
            .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp)) {
                if (step != Step.Intro) IconAction(HidaIcons.ArrowBack, "Back", { backDispatcher?.onBackPressed() }, tint = MaterialTheme.colorScheme.onSurface)
            }
            StepDots(step.ordinal, Step.entries.size, Modifier.weight(1f))
            Spacer(Modifier.width(48.dp))
        }
        val rise = with(LocalDensity.current) { 24.dp.roundToPx() }
        val motion = MaterialTheme.motionScheme
        // Words are typed on a keyboard that needs the mark's room.
        var words by remember { mutableStateOf(false) }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val stage = heroStage(step, words, maxWidth, maxHeight)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SetupMark(step, stage)
                AnimatedContent(
                    targetState = step,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        // Each step fades in while springing up into place; the old one just fades.
                        (fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { rise }) togetherWith
                            fadeOut(motion.fastEffectsSpec())
                    },
                    label = "step",
                ) { current ->
                    // The keyboard goes down to the window's edge and from side to side; SecretStep keeps its words off them itself.
                    StepFrame(padded = !(current == Step.Secret && words)) {
                        when (current) {
                            Step.Intro -> IntroStep(stage.roomy) { step = Step.Style }
                            Step.Style -> StyleStep { picked ->
                                style = picked
                                app.vault.setUnlockStyle(picked)
                                step = Step.Secret
                            }
                            Step.Secret -> SecretStep(app.vault, style, stage.compact, words, onWords = { words = it }) { step = Step.Biometric }
                            Step.Biometric -> BiometricStep(onDone = { app.finishWelcome() })
                        }
                    }
                }
            }
        }
    }
}

/** The mark's size on a step, the height of the room it stands at the foot of, and whether the step must save height or has some to spare. */
private class HeroStage(val size: Dp, val room: Dp, val compact: Boolean, val roomy: Boolean = false)

/** Large where a step greets, small above the steps that need the page; none where the window or the text leaves no room. */
@Composable
private fun heroStage(step: Step, words: Boolean, width: Dp, height: Dp): HeroStage {
    val density = LocalDensity.current
    val page = height - with(density) { screenEdges.getBottom(density).toDp() } - 24.dp
    // On a phone on its side the words and the buttons take the whole height.
    val large = if (page < 360.dp) 0.dp else minOf(width * 0.52f, page * 0.32f).coerceAtMost(208.dp)
    val room = page >= 620.dp && density.fontScale < 1.3f
    return when (step) {
        // In the middle of the upper half, so the mark, the words and the button spread over the whole page.
        Step.Intro -> HeroStage(large, if (page >= 480.dp) maxOf(page * 0.46f, large) else large, false, roomy = room)
        Step.Biometric -> HeroStage(large * 0.86f, if (page >= 480.dp) maxOf(page * 0.42f, large) else large, false)
        Step.Style -> if (room) HeroStage(88.dp, 96.dp, false) else HeroStage(0.dp, 0.dp, false)
        Step.Secret -> if (room && !words) HeroStage(72.dp, 76.dp, false) else HeroStage(0.dp, 0.dp, compact = page < 560.dp)
    }
}

/**
 * Hida's mark above the steps. It stays while they change under it: from step to step it takes another shape and size,
 * and on the last one the padlock becomes a fingerprint.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SetupMark(step: Step, stage: HeroStage) {
    val motion = MaterialTheme.motionScheme
    val size by animateDpAsState(stage.size, motion.slowSpatialSpec(), label = "mark")
    val room by animateDpAsState(stage.room, motion.slowSpatialSpec(), label = "room")
    val at = animateFloatAsState(step.ordinal.toFloat(), motion.slowSpatialSpec(), label = "shape")
    val finger = animateFloatAsState(if (step == Step.Biometric) 1f else 0f, motion.slowEffectsSpec(), label = "finger")
    Box(Modifier.fillMaxWidth().height(room.coerceAtLeast(0.dp)), contentAlignment = Alignment.BottomCenter) {
        if (size > 1.dp) VaultMark(size, Modifier.riseIn(0), stage = { at.value }, finger = { finger.value }, turning = true)
    }
}

/**
 * Fades in while springing up 20 dp, after [delayMs]. For the handful of parts of the first
 * screen. The movement is the theme's spatial spring, so it lands with a little overshoot; the
 * fade is its effects spring, which never overshoots.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Modifier.riseIn(delayMs: Int): Modifier {
    val fade = remember { Animatable(0f) }
    val rise = remember { Animatable(0f) }
    val spatial = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    LaunchedEffect(Unit) {
        delay(delayMs.toLong())
        launch { fade.animateTo(1f, effects) }
        rise.animateTo(1f, spatial)
    }
    return graphicsLayer {
        alpha = fade.value
        translationY = (1f - rise.value) * 20.dp.toPx()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StepDots(step: Int, total: Int, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.clearAndSetSemantics { contentDescription = "Step ${step + 1} of $total" },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        repeat(total) { i ->
            val width by animateDpAsState(if (i == step) 28.dp else 8.dp, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "dot")
            Box(
                Modifier
                    .size(width = width.coerceAtLeast(8.dp), height = 8.dp)
                    .background(if (i <= step) scheme.primary else scheme.outline, CircleShape),
            )
        }
    }
}

@Composable
private fun StepFrame(padded: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .then(
                if (!padded) Modifier
                else Modifier
                    .windowInsetsPadding(screenEdges.only(WindowInsetsSides.Bottom))
                    .padding(start = ScreenMargin, end = ScreenMargin, top = 8.dp, bottom = 16.dp),
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** Title and supporting line at the top of a step: the same block on every step. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StepHeading(title: String, body: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium.copy(fontFamily = LocalTitleFaces.current[0], fontWeight = FontWeight.Medium).balanced(),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium.balanced(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp).widthIn(max = 340.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ColumnScope.IntroStep(roomy: Boolean, onNext: () -> Unit) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Seen once, on first run, so it can afford a little ceremony: the parts arrive one after
        // another, a few tens of milliseconds apart.
        Text(
            "Hida",
            style = MaterialTheme.typography.displayLarge.copy(fontFamily = LocalTitleFaces.current[3], fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.riseIn(60).semantics { heading() },
        )
        Text(
            "Photos, videos and files stay on this phone, locked behind your PIN.",
            style = MaterialTheme.typography.bodyLarge.balanced(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp).riseIn(110).widthIn(max = 320.dp),
        )
        if (roomy) LockingChips(Modifier.padding(top = 24.dp, bottom = 16.dp).riseIn(160))
    }
    WideButton("Get started", onNext, Modifier.widthIn(max = 480.dp).riseIn(210))
}

/** What Hida keeps, being locked away one kind after another: each chip fills and its symbol turns into a lock. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LockingChips(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    var locked by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        delay(900)
        while (locked < KeptKinds.size) {
            locked++
            delay(260)
        }
    }
    FlowRow(
        modifier.widthIn(max = 340.dp).clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        KeptKinds.forEachIndexed { index, (name, icon) ->
            val shut by animateFloatAsState(if (index < locked) 1f else 0f, motion.defaultSpatialSpec(), label = "chip")
            val full = shut.coerceIn(0f, 1f)
            val ink = lerp(scheme.onSurfaceVariant, scheme.inverseOnSurface, full)
            Row(
                Modifier
                    .graphicsLayer {
                        // A small bounce as it shuts.
                        scaleX = 1f + 0.06f * (4f * full * (1f - full))
                        scaleY = scaleX
                    }
                    .background(lerp(frontKeyColor, scheme.inverseSurface, full), CircleShape)
                    .padding(start = 12.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(18.dp)) {
                    Icon(icon, null, Modifier.fillMaxSize().graphicsLayer { alpha = 1f - full }, tint = ink)
                    Icon(HidaIcons.Lock, null, Modifier.fillMaxSize().graphicsLayer { alpha = full }, tint = ink)
                }
                Text(name, style = MaterialTheme.typography.labelLarge, color = ink)
            }
        }
    }
}

private val KeptKinds = listOf(
    "Photos" to HidaIcons.Image, "Videos" to HidaIcons.Movie, "Audio" to HidaIcons.MusicNote, "Documents" to HidaIcons.Description,
)

@Composable
private fun StyleStep(onPick: (UnlockStyle) -> Unit) {
    // Scrolls, so both choices stay reachable at a large font size or in a short window.
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        StepHeading("How to unlock", "Choose what Hida shows when it opens. You can change this later in Settings.")
        // Not pre-selected: picking one is the action that moves on.
        Column(Modifier.padding(top = 28.dp).widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OptionCard(HidaIcons.Calculate, "Calculator", "Looks and works like a calculator. Type your PIN, then press = to open the vault.") {
                onPick(UnlockStyle.CALCULATOR)
            }
            OptionCard(HidaIcons.Dialpad, "Keypad", "A plain PIN pad, with no disguise.") {
                onPick(UnlockStyle.KEYPAD)
            }
        }
    }
}

/**
 * A large choice on the first-run page: symbol, name, one line of explanation. Its corners
 * tighten under the finger, as Material 3 Expressive's buttons do.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OptionCard(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val source = remember { MutableInteractionSource() }
    Surface(
        onClick = {
            haptics.select()
            onClick()
        },
        shape = rememberPressShape(source, rest = 28.dp, pressed = 12.dp),
        color = frontKeyColor,
        interactionSource = source,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // White with a graphite symbol, like the mark above them.
            HeroBadge(icon, 56.dp, shape = BadgeShapes.Soft, container = Color.White, content = MarkInk)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMediumEmphasized, color = scheme.onSurface)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }
            Icon(HidaIcons.ChevronRight, null, tint = scheme.onSurfaceVariant)
        }
    }
}

/**
 * Creating the secret: a PIN on the in-app pad, or a passphrase on the in-app keyboard. Either
 * way nothing is typed on the system keyboard. Entered twice, then the vault is created.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ColumnScope.SecretStep(
    vault: Vault,
    style: UnlockStyle,
    compact: Boolean,
    passphrase: Boolean,
    onWords: (Boolean) -> Unit,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }

    BackHandler(enabled = confirming && !busy) {
        confirming = false
        second = ""
        error = null
    }

    val value = if (confirming) second else first
    val limit = if (passphrase) Vault.SECRET_MAX_LENGTH else PIN_MAX

    fun fail(message: String) {
        error = message
        haptics.error()
        scope.launch {
            shake.animateTo(0f, keyframes {
                durationMillis = 320
                -8f at 60
                8f at 120
                -6f at 180
                6f at 240
            })
        }
    }

    val next: () -> Unit = next@{
        if (busy) return@next
        if (!confirming) {
            when {
                first.length < PIN_MIN -> fail("Use at least $PIN_MIN ${if (passphrase) "characters" else "digits"}")
                !passphrase && isWeakPin(first) -> {
                    fail("Too easy to guess. Avoid repeats and runs like 123456.")
                    first = ""
                }
                else -> {
                    confirming = true
                    error = null
                }
            }
            return@next
        }
        if (second != first) {
            fail("They don’t match. Try again.")
            second = ""
            return@next
        }
        busy = true
        scope.launch {
            val created = runCatching {
                // Onboarding re-run over a half-made vault: anything left is unreadable under a
                // new key anyway.
                if (vault.isVaultInitialized()) vault.wipeVault()
                // Creates the file key and wraps it under the secret. Takes a second or more, and
                // leaves the vault unlocked so the biometric step can enrol.
                vault.setupVault(first)
            }.isSuccess
            busy = false
            if (created) {
                haptics.confirm()
                onDone()
            } else {
                fail("Couldn’t set up the vault. Try again.")
                second = ""
            }
        }
    }

    val prompt = @Composable { place: Modifier ->
        // With a large font or a short window the heading gives way and scrolls: the dots, the
        // message under them and the pad always stay on screen.
        Column(place, horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val noun = if (passphrase) "passphrase" else "PIN"
                StepHeading(
                    title = if (confirming) "Enter it again" else "Create a $noun",
                    body = when {
                        confirming -> "If you forget this $noun, nobody can open the vault. There is no reset."
                        passphrase -> "Use $PIN_MIN characters or more. A few unrelated words are strong and easy to remember."
                        else -> "Use $PIN_MIN to $PIN_MAX digits. Avoid birthdays and runs like 123456."
                    },
                )
            }

            Box(Modifier.padding(top = if (compact) 12.dp else 20.dp)) {
                if (passphrase) SecretBox(value, shown, { shown = !shown }, error = error != null)
                else PinDots(value.length)
            }

            // Error, or (creating a passphrase) the honest strength hint. A minimum height; never cut short.
            val hint = error ?: if (passphrase && !confirming) passphraseHint(first) else null
            Text(
                hint ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .heightIn(min = 40.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    val otherKind = @Composable {
        if (!confirming) {
            val haptic = rememberHaptics()
            TextButton(
                onClick = {
                    haptic.select()
                    onWords(!passphrase)
                    first = ""
                    error = null
                },
                shapes = ButtonDefaults.shapes(),
                enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(if (passphrase) "Use a PIN instead" else "Use a passphrase instead", textAlign = TextAlign.Center) }
        } else if (passphrase && style == UnlockStyle.CALCULATOR) {
            // A calculator cannot type letters, so say what will happen instead.
            Text(
                "With a passphrase, Hida opens on its own unlock screen, not the calculator.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
        }
    }
    val keys = @Composable {
        val enterLabel = when {
            busy -> "Setting up"
            confirming -> "Done"
            else -> "Next"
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
                type, delete, next, enterLabel,
                enterIcon = if (confirming) HidaIcons.Check else HidaIcons.ArrowForward,
                enterEnabled = value.length >= PIN_MIN, enabled = !busy, busy = busy, secret = !shown, keyColor = frontKeyColor,
            )
        } else {
            PinPad(
                type, delete, next, enterLabel,
                Modifier.widthIn(max = 400.dp),
                enterEnabled = value.length >= PIN_MIN, enabled = !busy,
                keyHeight = if (compact) PinKeyHeightCompact else PinKeyHeight, keyColor = frontKeyColor,
            )
        }
    }

    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val shaken = Modifier.fillMaxSize().graphicsLayer { translationX = shake.value.dp.toPx() }
        // On its side a phone has no height for both: the words and the dots go left, the pad right. The keyboard needs the whole width.
        if (!passphrase && maxWidth > maxHeight && maxHeight < 420.dp) {
            Row(shaken, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ScreenMargin)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    prompt(Modifier.weight(1f, fill = false).fillMaxWidth())
                    otherKind()
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { keys() }
            }
        } else {
            Column(
                Modifier.align(Alignment.TopCenter).widthIn(max = if (passphrase) Dp.Unspecified else 560.dp).then(shaken),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                prompt(
                    Modifier.weight(1f)
                        .then(if (passphrase) Modifier.widthIn(max = 560.dp).padding(start = ScreenMargin, top = 8.dp, end = ScreenMargin) else Modifier)
                        .fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                otherKind()
                keys()
            }
        }
    }
}

@Composable
private fun ColumnScope.BiometricStep(onDone: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val available = remember { app.vault.canUseBiometric() }

    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(8.dp))
        // The calculator shows no sign of it, so this is where people learn how.
        val onCalculator = remember { app.vault.getUnlockStyle() == UnlockStyle.CALCULATOR && app.vault.secretKind() != SecretKind.TEXT }
        StepHeading(
            "Unlock faster",
            if (onCalculator) "Use your fingerprint or face instead of typing your PIN. To open the vault, touch and hold = on the calculator."
            else "Use your fingerprint or face instead of typing each time.",
        )
        Text(
            // A phone with no fingerprint on it is not a mistake, so that is said in the plain colour.
            problem ?: if (available) "" else "No fingerprint or face is set up on this phone. You can turn this on later in Settings.",
            style = MaterialTheme.typography.bodyMedium.balanced(),
            color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp).heightIn(min = 40.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    Column(Modifier.widthIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WideButton(
            "Turn on",
            onClick = {
                val activity = context.findActivity() ?: return@WideButton
                busy = true
                scope.launch {
                    val result = app.vault.enrollBiometric(
                        activity,
                        BiometricPromptText(title = app.disguiseLabel(), subtitle = "Confirm it’s you"),
                    )
                    busy = false
                    when (result) {
                        BiometricResult.Success -> {
                            haptics.confirm()
                            app.vault.setBiometricEnabled(true)
                            onDone()
                        }
                        BiometricResult.Cancelled -> Unit
                        else -> {
                            haptics.error()
                            problem = "Couldn’t turn it on. Add a fingerprint in your phone’s settings, then try in Hida’s Settings."
                        }
                    }
                }
            },
            icon = HidaIcons.Fingerprint,
            enabled = available,
            loading = busy,
        )
        WideButton("Not now", onDone, emphasis = ButtonEmphasis.TONAL, enabled = !busy)
    }
}
