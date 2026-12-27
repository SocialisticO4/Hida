package app.hida.vault.calculator

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.hida.vault.ui.theme.ColorStyle
import app.hida.vault.ui.theme.HidaTypography
import app.hida.vault.ui.theme.PhoneColors
import app.hida.vault.ui.theme.phoneColors
import app.hida.vault.ui.theme.seedColorScheme

/**
 * The colours of Google Calculator's Play Store pictures (measured December 2026): Material's
 * vibrant scheme of this indigo. For phones with no wallpaper colours of their own (Android 11
 * and older).
 */
internal val PlayStoreColors = PhoneColors(seed = 0xFF6371C4.toInt(), style = ColorStyle.VIBRANT)

/** The calculator's colours on this phone. */
internal fun calculatorColors(context: Context, dark: Boolean): ColorScheme = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> phoneColors(context).let { seedColorScheme(it.seed, dark, it.style) }
    else -> seedColorScheme(PlayStoreColors.seed, dark, PlayStoreColors.style)
}

/**
 * The calculator's colours, taken from the wallpaper as Google Calculator takes them, light or
 * dark as the app is. Google's app gives each part the same Material role on every phone measured
 * (Pixels, a large Galaxy phone, the Play Store pictures): page `surface`, history
 * `surfaceContainer`, digits and menu `surfaceContainerHighest`, operators `secondaryContainer`,
 * AC `primaryContainer`, "=" and results `tertiary`.
 *
 * From Android 14 on, the phone publishes those roles ready made, and Google's version 10 uses
 * them as they are. They need not follow from the accent palettes: a large Galaxy phone with an
 * orange accent has blue roles (looked up on the phone, 26 December 2026). Android 12 and 13 have
 * only the palettes, so there the roles are worked out in the phone's own colour style.
 *
 * The app's "Colours from wallpaper" and "Pure black" switches are for the vault and do not reach
 * here: the real calculator has neither, so one in other colours would stand out, and the window
 * opens on the real page colour (`@color/window_background`).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CalculatorTheme(content: @Composable () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    // A new wallpaper palette arrives while the app is away; pick it up on return.
    var revision by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        revision++
        onPauseOrDispose { }
    }
    // As in HidaTheme: a rebuilt scheme with unchanged colours gives way to the one in use, or every
    // start and return would compose the whole calculator a second time.
    val current = remember { arrayOfNulls<ColorScheme>(1) }
    val scheme = remember(dark, context, configuration, revision) {
        val built = calculatorColors(context, dark)
        current[0]?.takeIf { it.toString() == built.toString() } ?: built
    }
    SideEffect { current[0] = scheme }
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = MaterialTheme.motionScheme,
        shapes = MaterialTheme.shapes,
        // Its font too is its own: "Phone's font" is for the vault.
        typography = HidaTypography,
        content = content,
    )
}
