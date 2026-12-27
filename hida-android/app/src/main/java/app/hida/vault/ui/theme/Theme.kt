package app.hida.vault.ui.theme

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.LineBreak
import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.hida.vault.R
import app.hida.vault.core.ThemeMode
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.hct.Hct

// ───────────────────────── Settings ─────────────────────────

/** What the user chose under Settings → Appearance. */
@Immutable
data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    /** Colours from the phone's accent colour (Android 12 and later). Off, or on an older phone: [accent]. */
    val dynamicColor: Boolean = true,
    val accent: Accent = Accent.Blue,
    val strength: ColorStrength = ColorStrength.Soft,
    /** In the dark theme, a true black page for OLED screens. */
    val pureBlack: Boolean = true,
    /** The phone's own font instead of Google Sans Flex. */
    val systemFont: Boolean = false,
    /** Glass that blurs the page behind the bottom bar, on a phone that can (GlassPolicy). */
    val blur: Boolean = true,
    /** The names under the bottom bar's symbols. */
    val barNames: Boolean = true,
    /** The wave a few buttons send over the page (Wave). */
    val ripple: Boolean = true,
    /** Lists drawn out as they move (scrollBlur). */
    val motionBlur: MotionBlur = MotionBlur.Medium,
    val touch: TouchFeedback = TouchFeedback.On,
)

/**
 * The colours the vault can take instead of the wallpaper's, each one seed for a whole scheme. The last four are
 * mixes: their scheme sets two other colours beside the first, and [ColorStrength] does not change them.
 */
enum class Accent(val seed: Int, val label: String, val mix: Boolean = false) {
    Blue(FixedSeed, "Blue"),
    Indigo(0xFF5B6BD5.toInt(), "Indigo"),
    Violet(0xFF7C4DFF.toInt(), "Violet"),
    Purple(0xFFB54BD6.toInt(), "Purple"),
    Pink(0xFFE0407B.toInt(), "Pink"),
    Red(0xFFE53935.toInt(), "Red"),
    Orange(0xFFF4702A.toInt(), "Orange"),
    Amber(0xFFFFAB00.toInt(), "Amber"),
    Yellow(0xFFFFD600.toInt(), "Yellow"),
    Lime(0xFFA4C639.toInt(), "Lime"),
    Green(0xFF2FA84F.toInt(), "Green"),
    Teal(0xFF00A79D.toInt(), "Teal"),
    Cyan(0xFF00A8D6.toInt(), "Cyan"),
    BlueMix(0xFF2979FF.toInt(), "Blue mix", mix = true),
    GreenMix(0xFF00C853.toInt(), "Green mix", mix = true),
    OrangeMix(0xFFFF6D00.toInt(), "Orange mix", mix = true),
    PinkMix(0xFFF50057.toInt(), "Pink mix", mix = true),
}

/** How much of its colour a scheme shows. Soft is what Android itself makes of a wallpaper. */
enum class ColorStrength(val style: ColorStyle) { Soft(ColorStyle.TONAL_SPOT), Bright(ColorStyle.VIBRANT), Neutral(ColorStyle.NEUTRAL) }

/** How far a moving page is drawn out, as a share of what Essentials does. */
enum class MotionBlur(val strength: Float) { Off(0f), Low(0.5f), Medium(1f), High(2f) }

@Composable
@ReadOnlyComposable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

/** True where the phone can derive colours from its wallpaper. */
val dynamicColorAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

// ───────────────────────── Colour ─────────────────────────

/** The seed when wallpaper colours are off or the phone is older than Android 12: a calm blue. */
private const val FixedSeed = 0xFF4A7AB5.toInt()

/** The vault's scheme from one colour, for phones or settings without wallpaper colours. */
internal fun vaultSeedScheme(seed: Int, dark: Boolean, style: ColorStyle = ColorStyle.TONAL_SPOT): ColorScheme =
    seedColorScheme(seed, dark, style, ColorSpec.SpecVersion.SPEC_2021)

/** The vault's scheme in [accent], as strong as [strength] says. */
internal fun accentScheme(accent: Accent, strength: ColorStrength, dark: Boolean): ColorScheme {
    if (!accent.mix) return vaultSeedScheme(accent.seed, dark, strength.style)
    // The expressive recipe takes its first colour two thirds of the wheel on from the seed: start as far before it.
    val named = Hct.fromInt(accent.seed)
    return vaultSeedScheme(Hct.from((named.hue + 120.0) % 360.0, named.chroma, named.tone).toInt(), dark, ColorStyle.EXPRESSIVE)
}

/** The vault's scheme from the wallpaper: Android's own as it stands, or its colour made stronger or greyer. */
@RequiresApi(Build.VERSION_CODES.S)
internal fun wallpaperScheme(context: Context, strength: ColorStrength, dark: Boolean): ColorScheme = when (strength) {
    ColorStrength.Soft -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    else -> vaultSeedScheme(phoneColors(context).seed, dark, strength.style)
}

/**
 * Surfaces laid out as in another app by the same developer: every page sits on surfaceContainer and every
 * row or card on surfaceBright above it, so groups read as raised tiles in light, dark and pure
 * black alike.
 */
internal fun ColorScheme.layered(): ColorScheme = copy(background = surfaceContainer, surface = surfaceContainer)

/**
 * Pure black for OLED screens: the page and the lowest containers go black, while rows, cards,
 * dialogs and menus keep their lift, so their edges still show. Text and accents are untouched.
 */
internal fun ColorScheme.pureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainer = Color.Black,
    surfaceContainerLow = Color.Black,
    surfaceContainerLowest = Color.Black,
)

/** The surface every row and card uses, one step above the page. */
val segmentContainerColor: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.run {
        // In the dark surfaceBright is a plain grey in every palette; the card takes a share of the accent
        // container instead, so the theme's colour shows in every card. A palette whose accent container is
        // light even in the dark would cost the text its contrast, so there the card stays grey.
        if (background.luminance() > 0.5f || primaryContainer.luminance() > 0.12f) surfaceBright
        else lerp(surfaceContainerHigh, primaryContainer, 0.28f)
    }

/** A row whose switch is on: a good part of the accent container, on top of [segmentContainerColor]. */
val segmentOnColor: Color
    @Composable @ReadOnlyComposable get() =
        lerp(segmentContainerColor, MaterialTheme.colorScheme.primaryContainer, if (MaterialTheme.colorScheme.background.luminance() > 0.5f) 0.62f else 0.42f)

/** The fill of a control set into a row or card (a key on a card, an unselected chip). */
val segmentInsetColor: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.run {
        if (background.luminance() > 0.5f) surfaceContainerHighest else surfaceContainer
    }

/**
 * The page behind the lock screens and first run. It is the colour the window opens with
 * (`@color/window_background`), so nothing changes colour between the splash and the first frame.
 */
val frontPageColor: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.run {
        // Material's own `surface`, which the layered pages replace: surfaceDim is the same tone
        // in the dark scheme and surfaceBright in the light one.
        if (background.luminance() > 0.5f) surfaceBright else surfaceDim
    }

/** The fill of a key on [frontPageColor]: the calculator's digit keys. */
val frontKeyColor: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainerHighest

/** The photo and video viewers are black with white controls whatever the theme. */
object ViewerColors {
    val bg = Color.Black
    val fg = Color.White
    val muted = Color(0xFFC4C7C5)
    /** The bars over the picture. */
    val bar = Color(0x99000000)
    /** A control's own fill, so it stays readable over a bright picture. */
    val control = Color(0x66000000)
}

// ───────────────────────── Shape ─────────────────────────

/** Material 3 Expressive corners: 8 / 12 / 16 / 24 / 28 dp. */
private val HidaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Screen margin, and the gap between groups. */
val ScreenMargin = 16.dp
val GroupGap = 20.dp

// ───────────────────────── Type ─────────────────────────

/**
 * One face of the bundled Google Sans Flex (SIL OFL 1.1; the public release from google/fonts,
 * notice in assets/open_source_licenses.txt). It is a variable font: weight, width and roundness
 * are axes of the one file.
 */
private fun flexFont(weight: Int, width: Float = 100f, name: FontWeight = FontWeight(weight)) = Font(
    R.font.google_sans_flex,
    name,
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight),
        FontVariation.width(width),
        FontVariation.Setting("ROND", 100f),
    ),
)

/**
 * Google Sans Flex at full roundness, for all text. Each entry is its own typeface built from the
 * one file, made the first time a text asks for that weight, so the list is kept short: 250 and
 * 450 for the calculator's operator signs and key labels, 400 and 500 for Material's roles, 600
 * for the bottom bar's names, 700 for bold.
 */
val GoogleSansFlex: FontFamily = FontFamily(flexFont(250), flexFont(400), flexFont(450), flexFont(500), flexFont(600), flexFont(700))

/**
 * The faces of a page's large title, from its rest to pulled all the way down (`PullHeader`): each a little wider and
 * heavier than the one before, as in Essentials. The weights are the axis's own; to Compose each is one plain face.
 */
val TitleFaces: List<FontFamily> = List(6) { step ->
    FontFamily(flexFont(560 + step * 36, width = 110f + step * 5f, name = FontWeight.Medium))
}

/** The faces a page's large title goes through; the phone's font has only weights to offer. */
val LocalTitleFaces = staticCompositionLocalOf { TitleFaces }
private val SystemTitleFaces: List<FontFamily> = List(TitleFaces.size) { FontFamily.Default }

/** Material's own sizes, weights and spacing, set in Google Sans Flex with its 'ss02' forms. */
/** For a heading or a few words in the middle of a page: lines of about the same length, so no word is left alone on the last one. */
fun TextStyle.balanced(): TextStyle = copy(lineBreak = LineBreak.Heading)

/** For a number that changes while it is looked at (a time, a count): every digit is equally wide, so nothing beside it moves. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = listOfNotNull(fontFeatureSettings, "tnum").joinToString())

/** The same for a number inside a sentence: only its digits, because the face's spaces grow with them. */
fun tabularDigits(text: String): AnnotatedString = buildAnnotatedString {
    append(text)
    for (run in DigitRuns.findAll(text)) addStyle(TabularDigits, run.range.first, run.range.last + 1)
}

private val DigitRuns = Regex("[0-9]+")
private val TabularDigits = SpanStyle(fontFeatureSettings = "ss02, tnum")

private fun TextStyle.flex() = copy(fontFamily = GoogleSansFlex, fontFeatureSettings = "ss02")

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val HidaTypography = Typography().run {
    copy(
        displayLarge = displayLarge.flex(),
        displayMedium = displayMedium.flex(),
        displaySmall = displaySmall.flex(),
        headlineLarge = headlineLarge.flex(),
        headlineMedium = headlineMedium.flex(),
        headlineSmall = headlineSmall.flex(),
        titleLarge = titleLarge.flex(),
        titleMedium = titleMedium.flex(),
        titleSmall = titleSmall.flex(),
        bodyLarge = bodyLarge.flex(),
        bodyMedium = bodyMedium.flex(),
        bodySmall = bodySmall.flex(),
        labelLarge = labelLarge.flex(),
        labelMedium = labelMedium.flex(),
        labelSmall = labelSmall.flex(),
        displayLargeEmphasized = displayLargeEmphasized.flex(),
        displayMediumEmphasized = displayMediumEmphasized.flex(),
        displaySmallEmphasized = displaySmallEmphasized.flex(),
        headlineLargeEmphasized = headlineLargeEmphasized.flex(),
        headlineMediumEmphasized = headlineMediumEmphasized.flex(),
        headlineSmallEmphasized = headlineSmallEmphasized.flex(),
        titleLargeEmphasized = titleLargeEmphasized.flex(),
        titleMediumEmphasized = titleMediumEmphasized.flex(),
        titleSmallEmphasized = titleSmallEmphasized.flex(),
        bodyLargeEmphasized = bodyLargeEmphasized.flex(),
        bodyMediumEmphasized = bodyMediumEmphasized.flex(),
        bodySmallEmphasized = bodySmallEmphasized.flex(),
        labelLargeEmphasized = labelLargeEmphasized.flex(),
        labelMediumEmphasized = labelMediumEmphasized.flex(),
        labelSmallEmphasized = labelSmallEmphasized.flex(),
    )
}

/** The same sizes in the phone's own font. */
private val SystemTypography = Typography()

/**
 * The calculator display's text, as measured on Google Calculator: Display Large metrics, weight
 * 400 (260 for the amount typed in the converter, as Light), full roundness, width 70, no font padding. Tabular figures keep a scrolled result steady.
 * The display sets its own size per line. The font has no π: the
 * calculator draws its own (calculator/PiGlyph.kt).
 */
val CalculatorDisplayStyle = TextStyle(
    fontFamily = FontFamily(flexFont(260, width = 70f, name = FontWeight.Light), flexFont(400, width = 70f)),
    fontWeight = FontWeight.Normal,
    fontSize = 57.sp,
    lineHeight = 64.sp,
    fontFeatureSettings = "ss02, tnum",
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

// ───────────────────────── Theme ─────────────────────────

/**
 * Material 3 Expressive for the whole app, as the user has set it up ([ThemeSettings]): dynamic colour where the phone
 * has it and the user keeps it on, else the chosen accent; light, dark or pure black; Google Sans Flex or the phone's
 * font.
 * [lightBars] forces light system-bar icons (the black photo and video viewers).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HidaTheme(
    settings: ThemeSettings = ThemeSettings(),
    lightBars: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = settings.mode.isDark()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val useWallpaper = settings.dynamicColor && dynamicColorAvailable
    // A new wallpaper palette arrives while the app is away; pick it up on return.
    var revision by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(useWallpaper) {
        if (useWallpaper) revision++
        onPauseOrDispose { }
    }
    // ColorScheme compares by identity and is handed down through a static composition local, so a
    // new one recomposes the whole app: a rebuilt scheme with unchanged colours gives way to the
    // one in use.
    val current = remember { arrayOfNulls<ColorScheme>(1) }
    val scheme = remember(context, configuration, dark, useWallpaper, settings.accent, settings.strength, settings.pureBlack, revision) {
        // The same colours as another app by the same developer: Android's own wallpaper scheme, or the
        // chosen accent through the recipe Android 12 to 15 use. Both have a stronger accent than the
        // 2025 recipe, which left the bar and the switches a greyish blue.
        val base = if (useWallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            wallpaperScheme(context, settings.strength, dark)
        } else {
            accentScheme(settings.accent, settings.strength, dark)
        }
        val layered = base.layered()
        val built = if (dark && settings.pureBlack) layered.pureBlack() else layered
        current[0]?.takeIf { it.toString() == built.toString() } ?: built
    }
    SideEffect { current[0] = scheme }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            val darkIcons = !dark && !lightBars
            controller.isAppearanceLightStatusBars = darkIcons
            controller.isAppearanceLightNavigationBars = darkIcons
        }
    }
    CompositionLocalProvider(
        LocalTouchFeedback provides settings.touch,
        // What Compose vibrates by itself (selecting text, for one) keeps to the choice too.
        LocalHapticFeedback provides rememberChosenHapticFeedback(settings.touch),
        LocalTitleFaces provides if (settings.systemFont) SystemTitleFaces else TitleFaces,
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            shapes = HidaShapes,
            typography = if (settings.systemFont) SystemTypography else HidaTypography,
            motionScheme = MotionScheme.expressive(),
            content = content,
        )
    }
}

/**
 * What every screen of the vault keeps clear of: the system bars and the camera's cut-out. Compose's `safeDrawing` has
 * the phone's keyboard in it as well, and no vault screen uses that one: Hida asks for it unseen, to learn its size
 * (ui/components/PhoneKeyboard.kt), and nothing on screen may move then.
 */
val screenEdges: WindowInsets
    @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)
