package app.hida.vault.ui.screens.unlock

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import app.hida.vault.ui.components.PinKeyHeight
import app.hida.vault.ui.components.PinKeyHeightCompact
import app.hida.vault.ui.theme.tabularDigits
import app.hida.vault.ui.theme.balanced
import app.hida.vault.ui.components.stageWash
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import app.hida.vault.ui.theme.screenEdges
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.hida.vault.calculator.CalculatorScreen
import app.hida.vault.calculator.UnlockMode
import app.hida.vault.core.BiometricPromptText
import app.hida.vault.core.BiometricResult
import app.hida.vault.core.SecretKind
import app.hida.vault.core.UnlockResult
import app.hida.vault.core.UnlockStyle
import app.hida.vault.core.Vault
import app.hida.vault.ui.components.VaultMark
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.PIN_MAX
import app.hida.vault.ui.components.PinPad
import app.hida.vault.ui.components.SecretBox
import app.hida.vault.ui.components.SecretKeyboard
import app.hida.vault.ui.components.rememberKeyboardHeight
import app.hida.vault.ui.findActivity
import app.hida.vault.ui.nav.LocalApp
import app.hida.vault.ui.nav.Sound
import app.hida.vault.ui.theme.ScreenMargin
import app.hida.vault.ui.theme.LocalTitleFaces
import androidx.compose.ui.text.font.FontWeight
import app.hida.vault.ui.theme.frontKeyColor
import app.hida.vault.ui.theme.frontPageColor
import app.hida.vault.ui.theme.rememberHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The lock screen: the calculator disguise (`calculator/CalculatorScreen`, which makes its own
 * unlock attempts on "=" and offers biometric unlock from its menu), the plain keypad, or the
 * passphrase screen when the secret has letters in it, which neither of the others can type.
 */
@Composable
fun UnlockScreen() {
    val app = LocalApp.current
    val vault = app.vault
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val toaster = app.toaster

    // Read once per visit: Settings changes these and a lock always brings a fresh visit.
    val kind = remember { vault.secretKind() }
    val style = remember { vault.getUnlockStyle() }
    var biometric by remember { mutableStateOf(false) }
    var prompting by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        biometric = vault.isBiometricEnabled() && vault.isBiometricUnlockEnrolled() && vault.canUseBiometric()
        app.sounds.prime()
    }

    val requestBiometric: () -> Unit = request@{
        val activity = context.findActivity() ?: return@request
        if (prompting) return@request
        prompting = true
        scope.launch {
            // The sheet is titled with the disguise's name, never "vault".
            val result = vault.unlockWithBiometric(activity, BiometricPromptText(title = app.disguiseLabel()))
            prompting = false
            when (result) {
                BiometricResult.Success -> {
                    haptics.confirm()
                    app.sounds.play(Sound.Unlock)
                    app.enterVault()
                }
                BiometricResult.Cancelled -> Unit
                BiometricResult.KeyInvalidated, BiometricResult.NotEnrolled, BiometricResult.NotAvailable -> {
                    biometric = false
                    haptics.error()
                    app.sounds.play(Sound.Error)
                    toaster.show("Use your PIN this time. Turn biometric unlock on again in Settings.")
                }
                BiometricResult.Lockout -> toaster.show("Too many tries. Use your PIN.")
                else -> {
                    haptics.error()
                    app.sounds.play(Sound.Error)
                    toaster.show("Couldn’t confirm it’s you. Try again.")
                }
            }
        }
    }

    when {
        kind == SecretKind.TEXT -> SecretUnlock(vault, passphrase = true, biometric, requestBiometric)
        style == UnlockStyle.CALCULATOR -> CalculatorScreen(
            theme = app.themeSettings.mode,
            onPickTheme = { app.restyle(app.themeSettings.copy(mode = it)) },
            onUnlock = { mode ->
                haptics.confirm()
                app.sounds.play(Sound.Unlock)
                if (mode == UnlockMode.REAL) app.enterVault() else app.enterDecoy()
            },
        )
        else -> SecretUnlock(vault, passphrase = false, biometric, requestBiometric)
    }
}

/** Holds the attempt logic for both plain unlock screens: submit, wrong-secret feedback, lockout. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SecretUnlock(
    vault: Vault,
    passphrase: Boolean,
    biometric: Boolean,
    onBiometric: () -> Unit,
) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var lockoutMs by remember { mutableLongStateOf(vault.getRemainingLockoutTime()) }
    var triesLeft by remember { mutableStateOf<Int?>(null) }
    val shake = remember { Animatable(0f) }
    val pulse = remember { Animatable(0f) }
    val pulseSpring = MaterialTheme.motionScheme.fastSpatialSpec<Float>()

    // Counts the lockout down on screen; restarts whenever a new lockout begins.
    val locked = lockoutMs > 0
    LaunchedEffect(locked) {
        while (locked) {
            delay(500)
            lockoutMs = vault.getRemainingLockoutTime()
            if (lockoutMs <= 0) break
        }
    }

    fun rejected() {
        haptics.error()
        app.sounds.play(Sound.Error)
        secret = ""
        scope.launch {
            shake.animateTo(0f, keyframes {
                durationMillis = 320
                -10f at 60
                10f at 120
                -8f at 180
                8f at 240
            })
        }
    }

    val submit: () -> Unit = submit@{
        if (busy || locked || secret.isEmpty()) return@submit
        busy = true
        val attempt = secret
        scope.launch {
            // One call decides everything, with the same timing for a real, decoy or wrong
            // secret: lockout check, key derivation, attempt count, erase threshold.
            val result = try {
                vault.unlock(attempt)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // The phone could not check it (a Keystore error, no memory). Not a wrong try:
                // nothing was counted, and the same entry can simply be sent again.
                busy = false
                haptics.error()
                app.toaster.show("Couldn’t check that just now. Try again.")
                return@launch
            }
            busy = false
            if (result == UnlockResult.Success || result == UnlockResult.Decoy) haptics.confirm()
            if (app.handleUnlock(result)) return@launch
            when (result) {
                is UnlockResult.WrongSecret -> {
                    lockoutMs = result.lockoutMs
                    triesLeft = result.attemptsBeforeErase
                }
                is UnlockResult.LockedOut -> lockoutMs = result.remainingMs
                else -> Unit
            }
            rejected()
        }
    }

    val eraseWarning = triesLeft?.takeIf { it in 1..3 }?.let {
        "$it ${if (it == 1) "try" else "tries"} left before the vault is erased."
    }
    val message = when {
        locked -> "Too many wrong tries. Try again in ${(lockoutMs + 999) / 1000} s." +
            (eraseWarning?.let { " $it" } ?: "")
        else -> eraseWarning
    }

    UnlockContent(
        passphrase = passphrase,
        secret = secret,
        message = message,
        enabled = !locked && !busy,
        busy = busy,
        biometric = biometric,
        shake = shake.value,
        pulse = pulse.value,
        onKey = { c ->
            val limit = if (passphrase) Vault.SECRET_MAX_LENGTH else PIN_MAX
            if (secret.length < limit) {
                secret += c
                scope.launch {
                    // Out quickly, then back on the theme's spring, so each digit lands with a bounce.
                    pulse.snapTo(0f)
                    pulse.animateTo(1f, tween(90))
                    pulse.animateTo(0f, pulseSpring)
                }
            }
        },
        onDelete = { secret = secret.dropLast(1) },
        onEnter = submit,
        onBiometric = onBiometric,
    )
}

/**
 * The plain unlock screen, stateless so it can be previewed. Deliberately:
 *  - a PIN shows one pulse dot, never a row of dots: a count would tell anyone watching how
 *    long the PIN is;
 *  - nothing is typed on the system keyboard;
 *  - nothing is tried until the confirm key is pressed, so random taps cannot burn attempts.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UnlockContent(
    passphrase: Boolean,
    secret: String,
    message: String?,
    enabled: Boolean,
    busy: Boolean,
    biometric: Boolean,
    shake: Float,
    pulse: Float,
    onKey: (Char) -> Unit,
    onDelete: () -> Unit,
    onEnter: () -> Unit,
    onBiometric: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    var shown by remember { mutableStateOf(false) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(frontPageColor)
            .stageWash()
            // The keyboard goes down to the window's edge, as the phone's own does.
            .windowInsetsPadding(if (passphrase) screenEdges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal) else screenEdges),
    ) {
        val onItsSide = maxWidth > maxHeight
        // What the keyboard leaves for the words, and for the fingerprint button under them.
        val above = if (passphrase) maxHeight - rememberKeyboardHeight() - (if (biometric && !onItsSide) 72.dp else 0.dp) else maxHeight
        val compact = if (passphrase) above < 330.dp else maxHeight < 640.dp
        // On its side a phone has no height for both: what is asked goes left, the keys right. The keyboard needs the whole width.
        val sideBySide = !passphrase && onItsSide && maxHeight < 480.dp
        // With a large font or a short window the heading gives way first, and scrolls: the
        // message (it may be the warning before an erase) and the keys always stay on screen.
        val largeText = LocalDensity.current.fontScale >= 1.3f
        val prompt = @Composable { place: Modifier ->
            Column(
                place,
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (!(passphrase && above < 280.dp) && !(largeText && message != null)) {
                        VaultMark(if (compact) 64.dp else 96.dp)
                    }
                    Text(
                        if (passphrase) "Enter passphrase" else "Enter PIN",
                        style = MaterialTheme.typography.headlineMedium.copy(fontFamily = LocalTitleFaces.current[0], fontWeight = FontWeight.Medium),
                        color = scheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = if (compact) 12.dp else 20.dp).semantics { heading() },
                    )
                }
                if (passphrase) {
                    SecretBox(secret, shown, { shown = !shown }, Modifier.padding(top = 16.dp).widthIn(max = 480.dp))
                } else {
                    // One fixed dot that pulses as each digit lands. It does not count them.
                    Box(
                        Modifier.padding(top = if (compact) 8.dp else 16.dp).size(28.dp).clearAndSetSemantics { },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .graphicsLayer {
                                    val s = (1f + pulse * 0.6f).coerceAtLeast(0.5f)
                                    scaleX = s
                                    scaleY = s
                                }
                                .size(12.dp)
                                .background(if (secret.isNotEmpty()) scheme.primary else scheme.outline, CircleShape),
                        )
                    }
                }
                // A minimum height, so the keys do not move when a message appears. Never cut
                // short: it may be the warning that the vault is about to be erased.
                Text(
                    // Counts down, and its digits must not push the words about.
                    tabularDigits(message ?: ""),
                    style = MaterialTheme.typography.bodyMedium.balanced(),
                    color = scheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(top = if (compact) 4.dp else 8.dp)
                        .heightIn(min = 40.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        val fingerprint = @Composable { place: Modifier ->
            FilledTonalIconButton(
                onClick = {
                    haptics.press()
                    onBiometric()
                },
                shapes = IconButtonDefaults.shapes(),
                modifier = place.size(56.dp),
            ) { Icon(HidaIcons.Fingerprint, "Unlock with fingerprint or face", Modifier.size(28.dp)) }
        }
        val shaken = Modifier.graphicsLayer { translationX = shake.dp.toPx() }
        val keys = @Composable { place: Modifier ->
            Column(place.widthIn(max = 400.dp).then(shaken), horizontalAlignment = Alignment.CenterHorizontally) {
                PinPad(
                    onKey, onDelete, onEnter, if (busy) "Checking" else "Enter",
                    // The confirm key waits for input: an empty try would only burn an attempt.
                    enterEnabled = secret.isNotEmpty(), enabled = enabled,
                    keyHeight = if (compact) PinKeyHeightCompact else PinKeyHeight, keyColor = frontKeyColor,
                )
                if (biometric) fingerprint(Modifier.padding(top = 16.dp))
            }
        }
        val margins = Modifier.fillMaxSize().padding(horizontal = ScreenMargin, vertical = if (compact) 12.dp else 24.dp)
        if (passphrase) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val words = Modifier.weight(1f).fillMaxWidth().padding(horizontal = ScreenMargin)
                if (onItsSide) {
                    Row(words, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ScreenMargin)) {
                        prompt(Modifier.weight(1f))
                        if (biometric) fingerprint(Modifier)
                    }
                } else {
                    prompt(words.padding(top = if (compact) 8.dp else 24.dp))
                    // Above the keyboard: under it the thumb would meet it by accident.
                    if (biometric) fingerprint(Modifier.padding(bottom = 16.dp))
                }
                SecretKeyboard(
                    onKey, onDelete, onEnter, if (busy) "Checking" else "Unlock", shaken,
                    enterIcon = HidaIcons.LockOpen,
                    enterEnabled = secret.isNotEmpty(), enabled = enabled, busy = busy, secret = !shown, keyColor = frontKeyColor,
                )
            }
        } else if (sideBySide) {
            Row(margins, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ScreenMargin)) {
                prompt(Modifier.weight(1f).fillMaxHeight())
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { keys(Modifier) }
            }
        } else {
            Column(margins, horizontalAlignment = Alignment.CenterHorizontally) {
                prompt(Modifier.weight(1f).fillMaxWidth())
                keys(Modifier)
            }
        }
    }
}
