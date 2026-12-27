package app.hida.vault.ui.screens.settings

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.hida.vault.core.ThemeMode
import app.hida.vault.ui.components.BadgeShapes
import app.hida.vault.ui.components.ChoiceCard
import app.hida.vault.ui.components.ChoiceButtons
import app.hida.vault.ui.components.ChoiceRow
import app.hida.vault.ui.components.EffectBudget
import app.hida.vault.ui.components.GlassPolicy
import app.hida.vault.ui.components.GlassTrouble
import app.hida.vault.ui.components.HidaIcons
import app.hida.vault.ui.components.LocalWave
import app.hida.vault.ui.components.SegmentedGroup
import app.hida.vault.ui.components.SwitchPageRow
import app.hida.vault.ui.theme.Accent
import app.hida.vault.ui.theme.ColorStrength
import app.hida.vault.ui.theme.Haptics
import app.hida.vault.ui.theme.IconHue
import app.hida.vault.ui.theme.LocalTouchFeedback
import app.hida.vault.ui.theme.MotionBlur
import app.hida.vault.ui.theme.ThemeSettings
import app.hida.vault.ui.theme.TouchFeedback
import app.hida.vault.ui.theme.accentScheme
import app.hida.vault.ui.theme.dynamicColorAvailable
import app.hida.vault.ui.theme.touchVibrationOff
import app.hida.vault.ui.theme.rememberHaptics
import app.hida.vault.ui.theme.wallpaperScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * How Hida looks and feels, on one page: the options of the Essentials app (sameerasw/essentials) that mean something
 * in a vault. Every change shows at once, on this page and in the bar that floats over it. The calculator, which has to
 * pass for the real one, takes only the theme and the vibration from here.
 */
@Composable
internal fun AppearancePage(
    look: ThemeSettings,
    onBack: () -> Unit,
    /** Opens the page that explains a switch. */
    onOpen: (Page) -> Unit,
    onChange: (ThemeSettings) -> Unit,
    scroll: ScrollState = rememberScrollState(),
) {
    val wave = LocalWave.current
    // New colours come in with a wave, where the ripple is on.
    val recolour: (ThemeSettings) -> Unit = { next ->
        onChange(next)
        wave?.start()
    }
    SettingsPage("Appearance", onBack = onBack, scroll = scroll, bottomBar = true) {
        SegmentedGroup(title = "Colour") {
            item {
                ChoiceRow(
                    it, themeIcon(look.mode), "Theme", THEMES, look.mode, { mode -> recolour(look.copy(mode = mode)) }, hue = IconHue.Yellow,
                )
            }
            item { position ->
                ChoiceCard(position, HidaIcons.Palette, "App colour", hue = IconHue.Pink) {
                    ColourPicker(look, recolour)
                    val wallpaper = look.dynamicColor && dynamicColorAvailable
                    ChoiceButtons(
                        "Colour strength", ColorStrength.entries.map { it to it.name }, look.strength,
                        { recolour(look.copy(strength = it)) },
                        // A mix is a recipe of its own.
                        enabled = wallpaper || !look.accent.mix,
                    )
                }
            }
            item { SwitchPageRow(it, HidaIcons.Contrast, "Pure black", look.pureBlack, { on -> onChange(look.copy(pureBlack = on)) }, { onOpen(Page.PureBlack) }, hue = IconHue.Grey) }
        }
        SegmentedGroup(title = "Bottom bar") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) item {
                SwitchPageRow(
                    it, HidaIcons.BlurOn, "Blur", look.blur, { on -> onChange(look.copy(blur = on)) }, { onOpen(Page.Blur) }, hue = IconHue.Teal,
                    supporting = blurTrouble(look),
                )
            }
            item { SwitchPageRow(it, HidaIcons.BottomBar, "Tab names", look.barNames, { on -> onChange(look.copy(barNames = on)) }, { onOpen(Page.TabNames) }, hue = IconHue.Violet) }
        }
        // Android 13 brought what draws them.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) SegmentedGroup(title = "Motion") {
            item {
                SwitchPageRow(
                    it, HidaIcons.Water, "Ripple animation", look.ripple,
                    { on ->
                        EffectBudget.reset()
                        onChange(look.copy(ripple = on))
                        wave?.start()
                    },
                    { onOpen(Page.Ripple) },
                    hue = IconHue.Blue, supporting = effectTrouble(look.ripple),
                )
            }
            item {
                ChoiceRow(
                    it, HidaIcons.MotionMode, "Motion blur", MotionBlur.entries.map { blur -> blur to blur.name }, look.motionBlur,
                    { blur ->
                        EffectBudget.reset()
                        onChange(look.copy(motionBlur = blur))
                    },
                    hue = IconHue.Green, supporting = effectTrouble(look.motionBlur != MotionBlur.Off),
                )
            }
        }
        SegmentedGroup(title = "Text and touch") {
            item { SwitchPageRow(it, HidaIcons.TextFormat, "Use phone’s font", look.systemFont, { on -> onChange(look.copy(systemFont = on)) }, { onOpen(Page.PhoneFont) }, hue = IconHue.Blue) }
            item {
                // The tap answers at the strength it has just chosen, not at the one before.
                val view = LocalView.current
                CompositionLocalProvider(LocalTouchFeedback provides TouchFeedback.Off) {
                    ChoiceRow(
                        it, HidaIcons.Vibration, "Vibration", TouchChoices, look.touch,
                        { touch ->
                            onChange(look.copy(touch = touch))
                            Haptics(view, touch).press()
                        },
                        hue = IconHue.Orange, supporting = vibrationTrouble(),
                    )
                }
            }
        }
    }
}

/** What keeps the bar from blurring just now. Nothing does while its own switch is off: then that is the reason. */
internal fun blurTrouble(look: ThemeSettings): String? = if (look.blur) phoneTrouble() else null

/** What keeps the phone from drawing any of this just now, whatever is switched on. */
private fun phoneTrouble(): String? = if (GlassPolicy.able) null else troubleText(GlassPolicy.trouble)

/** The reason in words, as short as a row has room for. */
internal fun troubleText(trouble: GlassTrouble?): String = when (trouble) {
    GlassTrouble.PowerSaving -> "Off during power saving"
    GlassTrouble.Hot -> "Off until the phone cools down"
    GlassTrouble.Contrast -> "Off while your phone’s contrast is set to high"
    GlassTrouble.BlursOff -> "Off because blur is off in your phone’s settings"
    GlassTrouble.Phone -> "This phone can’t keep it smooth"
    null -> "Unavailable right now"
}

/** The same for the ripple and the motion blur, each while it is switched [on]. */
internal fun effectTrouble(on: Boolean): String? = when {
    !on -> null
    !EffectBudget.open -> phoneTrouble() ?: "Paused because the phone couldn’t keep it smooth"
    else -> phoneTrouble()
}

/** The phone's own switch for touch vibration, which silences Hida's whatever is chosen here. Looked at again on every return. */
@Composable
private fun vibrationTrouble(): String? {
    val context = LocalContext.current
    var silenced by remember { mutableStateOf(touchVibrationOff(context)) }
    LifecycleResumeEffect(context) {
        silenced = touchVibrationOff(context)
        onPauseOrDispose { }
    }
    return if (silenced) "Touch vibration is off in your phone’s settings" else null
}

/** A stronger click needs Android 13, where an app can set its strength and still leave the phone's setting in charge. */
private val TouchChoices = TouchFeedback.entries
    .filter { it != TouchFeedback.Stronger || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }
    .map { it to it.name }

internal fun themeIcon(mode: ThemeMode) = when (mode) {
    ThemeMode.DARK -> HidaIcons.DarkMode
    ThemeMode.LIGHT -> HidaIcons.LightMode
    ThemeMode.SYSTEM -> HidaIcons.BrightnessAuto
}

/** What a swatch shows: the accent a colour gives in the theme that is on, and for a mix the two beside it. */
private class Swatch(val colors: List<Color>, val on: Color)

/** The wallpaper's colour first, where the phone gives one, then Hida's own; each dot is the accent it gives. */
@Composable
private fun ColourPicker(look: ThemeSettings, onChange: (ThemeSettings) -> Unit) {
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // Null is the wallpaper.
    val choices: List<Accent?> = remember { (if (dynamicColorAvailable) listOf(null) else emptyList()) + Accent.entries }
    // A scheme each: worked out beside the page, not in front of its first frame.
    val swatches by produceState(emptyMap<Accent?, Swatch>(), dark, look.strength) {
        value = withContext(Dispatchers.Default) {
            choices.associateWith { accent ->
                val scheme = when {
                    accent != null -> accentScheme(accent, look.strength, dark)
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> wallpaperScheme(context, look.strength, dark)
                    else -> accentScheme(Accent.Blue, look.strength, dark)
                }
                Swatch(if (accent?.mix == true) listOf(scheme.primary, scheme.secondary, scheme.tertiary) else listOf(scheme.primary), scheme.onPrimary)
            }
        }
    }
    val chosen = if (look.dynamicColor && dynamicColorAvailable) null else look.accent
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in choices.chunked(PerRow)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (accent in row) {
                    Dot(accent, swatches[accent], selected = accent == chosen, Modifier.weight(1f)) {
                        onChange(if (accent == null) look.copy(dynamicColor = true) else look.copy(dynamicColor = false, accent = accent))
                    }
                }
                repeat(PerRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Dot(accent: Accent?, swatch: Swatch?, selected: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val haptics = rememberHaptics()
    val source = remember { MutableInteractionSource() }
    val plain by animateColorAsState(swatch?.colors?.first() ?: Color.Transparent, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "dot")
    val fill = if (swatch != null && swatch.colors.size > 1) Brush.linearGradient(swatch.colors) else SolidColor(plain)
    Box(
        modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .selectable(selected, source, LocalIndication.current, role = Role.RadioButton) {
                haptics.select()
                onPick()
            }
            .semantics { contentDescription = accent?.label ?: "Wallpaper colours" },
        contentAlignment = Alignment.Center,
    ) {
        // The chosen one takes an expressive shape, and fills its place.
        Box(
            Modifier.fillMaxSize().padding(if (selected) 1.dp else 5.dp).background(fill, if (selected) BadgeShapes.Scallop else CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val mark = if (selected) HidaIcons.Check else if (accent == null) HidaIcons.Wallpaper else null
            if (mark != null && swatch != null) Icon(mark, contentDescription = null, modifier = Modifier.size(22.dp), tint = swatch.on)
        }
    }
}

private const val PerRow = 6
