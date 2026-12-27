package app.hida.vault.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import app.hida.vault.ui.components.EffectBudget
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.LocalWave
import app.hida.vault.ui.components.NoteCard
import app.hida.vault.ui.components.PageIntro
import app.hida.vault.ui.components.SegmentedGroup
import app.hida.vault.ui.components.SwitchRow
import app.hida.vault.ui.theme.IconHue
import app.hida.vault.ui.theme.ThemeSettings

/*
 * The page behind each switch in Settings: what it does in a sentence, the switch, and what is worth knowing before
 * relying on it. Short and plain: people come here to find out what a name means. The decoy shows the same pages, so
 * nothing here may mention what the decoy leaves out: the rows about the secrets, and the add button.
 */

@Composable
private fun SwitchPage(
    title: String,
    icon: ImageVector,
    hue: IconHue,
    what: String,
    on: Boolean,
    onBack: () -> Unit,
    onChange: (Boolean) -> Unit,
    notes: List<String> = emptyList(),
    bottomBar: Boolean = false,
    supporting: String? = null,
) {
    SettingsPage(title, onBack = onBack, bottomBar = bottomBar) {
        PageIntro(icon, what, hue)
        SegmentedGroup {
            item { SwitchRow(it, icon, title, on, onChange, hue = hue, supporting = supporting) }
        }
        for (note in notes) NoteCard(note)
    }
}

/** [calculatorUnlock]: Hida opens on the calculator, where nothing shows that a fingerprint works. */
@Composable
internal fun BiometricPage(on: Boolean, calculatorUnlock: Boolean, onBack: () -> Unit, onChange: (Boolean) -> Unit) = SwitchPage(
    "Biometric unlock", HidaIcons.Fingerprint, IconHue.Green,
    "Open the vault with your fingerprint or face instead of typing.",
    on, onBack, onChange,
    notes = listOf(
        if (calculatorUnlock) "How to use it: touch and hold = on the calculator, then use your fingerprint or face. The calculator shows no sign of this."
        else "How to use it: tap the fingerprint button on the unlock screen.",
        "Anyone whose fingerprint or face is saved on this phone can open the vault. Adding a new one turns this off.",
    ),
)

@Composable
internal fun BlockCapturePage(on: Boolean, onBack: () -> Unit, onChange: (Boolean) -> Unit) = SwitchPage(
    "Block screenshots", HidaIcons.Screenshot, IconHue.Orange,
    "Stops screenshots of Hida. Screen recordings and screen sharing show it as a black screen.",
    on, onBack, onChange,
    notes = listOf(
        "This covers every screen, also the one where you type your PIN.",
        "While this is off, screenshots of Hida are saved outside the vault, where other apps can open them.",
    ),
)

@Composable
internal fun HideRecentsPage(on: Boolean, onBack: () -> Unit, onChange: (Boolean) -> Unit) = SwitchPage(
    "Hide from recent apps", HidaIcons.VisibilityOff, IconHue.Teal,
    "Keeps Hida off the screen that shows your recently used apps.",
    on, onBack, onChange,
    notes = listOf("To come back to Hida, tap its icon. Even with this off, the recent apps screen never shows what is in the vault."),
)

internal fun soundIcon(on: Boolean) = if (on) HidaIcons.VolumeUp else HidaIcons.VolumeOff

@Composable
internal fun SoundsPage(on: Boolean, onBack: () -> Unit, onChange: (Boolean) -> Unit) = SwitchPage(
    "Sounds", soundIcon(on), IconHue.Green,
    "Plays a short sound when the vault opens.",
    on, onBack, onChange,
    notes = listOf("People near you can hear it. A wrong PIN makes a sound too, but never on the calculator.", "Hida stays silent while your phone is on silent or vibrate."),
)

@Composable
internal fun PureBlackPage(look: ThemeSettings, onBack: () -> Unit, onChange: (ThemeSettings) -> Unit) = SwitchPage(
    "Pure black", HidaIcons.Contrast, IconHue.Grey,
    "Makes the background fully black in the dark theme. On OLED screens this can save battery.",
    look.pureBlack, onBack, { onChange(look.copy(pureBlack = it)) },
    notes = listOf("The light theme and the calculator don’t change."),
)

@Composable
internal fun BlurPage(look: ThemeSettings, onBack: () -> Unit, onChange: (ThemeSettings) -> Unit) = SwitchPage(
    "Blur", HidaIcons.BlurOn, IconHue.Teal,
    "Makes the bottom bar look like glass, with the page showing through it.",
    look.blur, onBack, { onChange(look.copy(blur = it)) },
    notes = listOf("Hida pauses it by itself while the phone is saving power or is very hot."),
    bottomBar = true, supporting = blurTrouble(look),
)

@Composable
internal fun TabNamesPage(look: ThemeSettings, onBack: () -> Unit, onChange: (ThemeSettings) -> Unit) = SwitchPage(
    "Tab names", HidaIcons.BottomBar, IconHue.Violet,
    "Shows the names under the icons in the bottom bar.",
    look.barNames, onBack, { onChange(look.copy(barNames = it)) },
    bottomBar = true,
)

@Composable
internal fun RipplePage(look: ThemeSettings, onBack: () -> Unit, onChange: (ThemeSettings) -> Unit) {
    val wave = LocalWave.current
    SwitchPage(
        "Ripple animation", HidaIcons.Water, IconHue.Blue,
        "Sends a soft wave over the screen, for example when you change a colour or the app icon.",
        look.ripple, onBack,
        { on ->
            EffectBudget.reset()
            onChange(look.copy(ripple = on))
            wave?.start()
        },
        notes = listOf("Hida pauses it by itself when the phone can’t keep it smooth."),
        supporting = effectTrouble(look.ripple),
    )
}

@Composable
internal fun PhoneFontPage(look: ThemeSettings, onBack: () -> Unit, onChange: (ThemeSettings) -> Unit) = SwitchPage(
    "Use phone’s font", HidaIcons.TextFormat, IconHue.Blue,
    "Shows the vault’s text in your phone’s own font instead of Hida’s.",
    look.systemFont, onBack, { onChange(look.copy(systemFont = it)) },
)
