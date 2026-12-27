package app.hida.vault.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.DynamicScheme
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeMonochrome
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant

/**
 * Material 3 Expressive's tonal-spot scheme (the 2025 colour spec) built from one colour. This is
 * what Google's own apps do with the phone's accent colour: measured on a large Galaxy phone, Google
 * Calculator's page, digit, operator, AC and equals colours are this scheme of the system accent
 * to within a shade, while the role colours One UI hands out (`system_*_dark`) are flat greys.
 * Every role is set, the fixed ones too.
 *
 * That is the calculator. The vault's pages have colours of their own instead: Android's own wallpaper
 * scheme, or this one in the 2021 [spec] that Android 12 to 15 use when it is off (see HidaTheme).
 *
 * [style] picks another of the same spec's recipes, as the phone's own colour style does (see
 * PhoneColors.kt).
 */
fun seedColorScheme(
    seed: Int,
    dark: Boolean,
    style: ColorStyle = ColorStyle.TONAL_SPOT,
    spec: ColorSpec.SpecVersion = ColorSpec.SpecVersion.SPEC_2025,
): ColorScheme {
    val source = Hct.fromInt(seed)
    val phone = DynamicScheme.Platform.PHONE
    val scheme: DynamicScheme = when (style) {
        ColorStyle.TONAL_SPOT -> SchemeTonalSpot(source, dark, 0.0, spec, phone)
        ColorStyle.VIBRANT -> SchemeVibrant(source, dark, 0.0, spec, phone)
        ColorStyle.EXPRESSIVE -> SchemeExpressive(source, dark, 0.0, spec, phone)
        ColorStyle.NEUTRAL -> SchemeNeutral(source, dark, 0.0, spec, phone)
        ColorStyle.MONOCHROME -> SchemeMonochrome(source, dark, 0.0, spec, phone)
    }
    val roles = MaterialDynamicColors()
    fun DynamicColor.color() = Color(getArgb(scheme))
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = roles.primary.color(),
        onPrimary = roles.onPrimary.color(),
        primaryContainer = roles.primaryContainer.color(),
        onPrimaryContainer = roles.onPrimaryContainer.color(),
        inversePrimary = roles.inversePrimary.color(),
        secondary = roles.secondary.color(),
        onSecondary = roles.onSecondary.color(),
        secondaryContainer = roles.secondaryContainer.color(),
        onSecondaryContainer = roles.onSecondaryContainer.color(),
        tertiary = roles.tertiary.color(),
        onTertiary = roles.onTertiary.color(),
        tertiaryContainer = roles.tertiaryContainer.color(),
        onTertiaryContainer = roles.onTertiaryContainer.color(),
        background = roles.background.color(),
        onBackground = roles.onBackground.color(),
        surface = roles.surface.color(),
        onSurface = roles.onSurface.color(),
        surfaceVariant = roles.surfaceVariant.color(),
        onSurfaceVariant = roles.onSurfaceVariant.color(),
        surfaceTint = roles.surfaceTint.color(),
        inverseSurface = roles.inverseSurface.color(),
        inverseOnSurface = roles.inverseOnSurface.color(),
        error = roles.error.color(),
        onError = roles.onError.color(),
        errorContainer = roles.errorContainer.color(),
        onErrorContainer = roles.onErrorContainer.color(),
        outline = roles.outline.color(),
        outlineVariant = roles.outlineVariant.color(),
        scrim = roles.scrim.color(),
        surfaceBright = roles.surfaceBright.color(),
        surfaceDim = roles.surfaceDim.color(),
        surfaceContainer = roles.surfaceContainer.color(),
        surfaceContainerHigh = roles.surfaceContainerHigh.color(),
        surfaceContainerHighest = roles.surfaceContainerHighest.color(),
        surfaceContainerLow = roles.surfaceContainerLow.color(),
        surfaceContainerLowest = roles.surfaceContainerLowest.color(),
        primaryFixed = roles.primaryFixed.color(),
        primaryFixedDim = roles.primaryFixedDim.color(),
        onPrimaryFixed = roles.onPrimaryFixed.color(),
        onPrimaryFixedVariant = roles.onPrimaryFixedVariant.color(),
        secondaryFixed = roles.secondaryFixed.color(),
        secondaryFixedDim = roles.secondaryFixedDim.color(),
        onSecondaryFixed = roles.onSecondaryFixed.color(),
        onSecondaryFixedVariant = roles.onSecondaryFixedVariant.color(),
        tertiaryFixed = roles.tertiaryFixed.color(),
        tertiaryFixedDim = roles.tertiaryFixedDim.color(),
        onTertiaryFixed = roles.onTertiaryFixed.color(),
        onTertiaryFixedVariant = roles.onTertiaryFixedVariant.color(),
    )
}
