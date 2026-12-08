package de.kjell.zencompanion.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Port of `Shared/ZenTheme.swift` `Palette`: surfaces, ink and the one
 * accent, the same values as iOS. No dynamic color, no generated palette:
 * every Material role below is set from these values, so native Material 3
 * components draw in the app's colors.
 */

// ---- Accent (the one brand colour) ----------------------------------------
// Change the brand colour here and nowhere else. It feeds `ZenColors.accent`
// and Material's `colorScheme.primary`, so switches, checkmarks, selected
// options, loading indicators, text-field cursors, the filled primary buttons
// and the onboarding wash all follow it. iOS mirrors these values in
// `ios/Shared/UI/ZenTheme.swift` (`Palette.accentLight` …); keep the two in step.

/** The app has no brand colour. Material's components still need a primary
 *  (switches, checkboxes, the cursor), so each mode takes the other's ground:
 *  the dark background in light mode, the light grouped background in dark.
 *  No dynamic colour: the wallpaper's would not sit with the Nebelwald. */
val AccentLight = Color(0xFF161917)
val AccentDark = Color(0xFFF2F4F3)
/** Text and glyphs on a filled accent surface in light mode. Never a surface. */
val OnAccentLight = Color(0xFFFFFFFF)
/** Text and glyphs on a filled accent surface in dark mode. Never a surface. */
val OnAccentDark = Color(0xFF000000)

// ---- Surfaces and ink (iOS `Palette`) ---------------------------------------
// Change a surface here and nowhere else: the Material color scheme below and
// `ZenColors` both read these. iOS keeps the same values in `ZenTheme.swift`.

/** The normal surface for chrome and pages (iOS `background`). */
val BackgroundLight = Color(0xFFF8FAF9)
val BackgroundDark = Color(0xFF1A1D1B)
/** The ground under a space without its own colour (iOS `paper`). */
val SpaceLight = Color(0xFFF3F5F4)
val SpaceDark = Color(0xFF161917)
/** A grouped page behind its cards: settings, history, downloads (iOS `groupedBackground`). */
val GroupedLight = Color(0xFFF2F4F3)
val GroupedDark = Color(0xFF161917)
/** An opaque plain sheet (iOS `sheet`). */
val SheetLight = Color(0xFFFFFFFF)
val SheetDark = Color(0xFF1A1D1B)
/** One card or cell on a grouped page (iOS `cell`). */
val CellLight = Color(0xFFFFFFFF)
val CellDark = Color(0xFF1E2220)
/** Text and glyphs: plain black and white (iOS `ink`). */
val InkLight = Color(0xFF000000)
val InkDark = Color(0xFFFFFFFF)
/** A tonal tile or button: ink at 6 % / 7 % over whatever is behind (iOS `lift`). */
val LiftLight = Color.Black.copy(alpha = 0.06f)
val LiftDark = Color.White.copy(alpha = 0.07f)
/** The chrome's buttons and bar: dock, gear, address bar. A milky white over
 *  the fog in light mode and a light veil in dark mode, the colour iOS's
 *  Liquid Glass buttons come out at over the same fog. Opaque, because the
 *  bar also sits right over page text (white 70 % / 10 % over the fog). */
val ChromeLight = Color(0xFFF6F8F7)
val ChromeDark = Color(0xFF323835)
/** A hairline the app draws itself (iOS `separator`). */
val SeparatorLight = Color.Black.copy(alpha = 0.07f)
val SeparatorDark = Color.White.copy(alpha = 0.08f)
val ErrorLight = Color(0xFFBA1A1A)
val ErrorDark = Color(0xFFFFB4AB)

// ---- Neutral container steps --------------------------------------------------
// Material asks for more surface steps than iOS names. They are neutral greys
// stepped off the iOS background, never green: an opaque lift (ink 6 % / 7 %
// over the background), one step stronger for the highest container, and the
// quiet ink for secondary text.

private val LiftOpaqueLight = Color(0xFFE9EBEA)
private val LiftOpaqueDark = Color(0xFF2A2C2B)
private val HighestLight = Color(0xFFDFE1E0)
private val HighestDark = Color(0xFF353836)
/** Secondary text and icons: ink at 60 % over the background. */
private val InkQuietLight = Color(0xFF636464)
private val InkQuietDark = Color(0xFFA3A5A4)
private val OutlineLight = Color(0xFF8A8C8B)
private val OutlineDark = Color(0xFF8A8C8B)
private val OutlineVariantLight = Color(0xFFE7E9E8)
private val OutlineVariantDark = Color(0xFF2C2F2D)

// ---- Elsewhere ----------------------------------------------------------------

/** The private page's near-black plate. A surface only, never text or a glyph. */
val PrivatePageDark = Color(0xFF1F1F1F)
/** Quiet text on a private page's dark surface: the system's white, dimmed. */
val PrivateInk = Color.White.copy(alpha = 0.6f)
/** Placeholder gray for missing favicons (iOS `systemGray5`). */
val FaviconPlaceholder = Color(0xFFE4E4E9)
val FaviconPlaceholderDark = Color(0xFF2C2C2E)

// ---- Material color schemes ---------------------------------------------------

val ZenLightScheme: ColorScheme = lightColorScheme(
    primary = AccentLight,
    onPrimary = OnAccentLight,
    primaryContainer = LiftOpaqueLight,
    onPrimaryContainer = InkLight,
    inversePrimary = AccentDark,
    secondary = InkQuietLight,
    onSecondary = OnAccentLight,
    // Tonal buttons: the iOS lift with plain ink, neutral on any ground.
    secondaryContainer = LiftLight,
    onSecondaryContainer = InkLight,
    tertiary = InkQuietLight,
    onTertiary = OnAccentLight,
    tertiaryContainer = LiftOpaqueLight,
    onTertiaryContainer = InkLight,
    background = BackgroundLight,
    onBackground = InkLight,
    surface = BackgroundLight,
    onSurface = InkLight,
    surfaceVariant = LiftOpaqueLight,
    onSurfaceVariant = InkQuietLight,
    // No tonal tint on elevated surfaces: they stay neutral.
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFF2B2D2C),
    inverseOnSurface = GroupedLight,
    error = ErrorLight,
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
    scrim = Color.Black,
    surfaceBright = CellLight,
    surfaceDim = SpaceLight,
    surfaceContainerLowest = CellLight,
    surfaceContainerLow = SheetLight,
    surfaceContainer = GroupedLight,
    surfaceContainerHigh = LiftOpaqueLight,
    surfaceContainerHighest = HighestLight,
)

val ZenDarkScheme: ColorScheme = darkColorScheme(
    primary = AccentDark,
    onPrimary = OnAccentDark,
    primaryContainer = LiftOpaqueDark,
    onPrimaryContainer = InkDark,
    inversePrimary = AccentLight,
    secondary = InkQuietDark,
    onSecondary = OnAccentDark,
    secondaryContainer = LiftDark,
    onSecondaryContainer = InkDark,
    tertiary = InkQuietDark,
    onTertiary = OnAccentDark,
    tertiaryContainer = LiftOpaqueDark,
    onTertiaryContainer = InkDark,
    background = BackgroundDark,
    onBackground = InkDark,
    surface = BackgroundDark,
    onSurface = InkDark,
    surfaceVariant = LiftOpaqueDark,
    onSurfaceVariant = InkQuietDark,
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFFE2E4E3),
    inverseOnSurface = BackgroundDark,
    error = ErrorDark,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    scrim = Color.Black,
    surfaceBright = CellDark,
    surfaceDim = SpaceDark,
    surfaceContainerLowest = SpaceDark,
    surfaceContainerLow = SheetDark,
    surfaceContainer = GroupedDark,
    surfaceContainerHigh = LiftOpaqueDark,
    surfaceContainerHighest = HighestDark,
)

// ---- Zen color names ------------------------------------------------------------

class ZenColors(
    /** The ink that sits on the accent or a filled ink pill. Never a surface. */
    val paper: Color,
    val background: Color,
    val ink: Color,
    val lift: Color,
    /** The brand accent; see `AccentLight` / `AccentDark` above. */
    val accent: Color,
    val isDark: Boolean,
    /** Opaque fill of a plain sheet (What's New, sign-in help, sync setup). */
    val sheet: Color,
    /** The page behind the cards of a grouped page: settings, history, downloads. */
    val grouped: Color,
    /** One card or cell on a grouped page. */
    val cell: Color,
    /** The hairline between the cells of one card; never a card's rim or a button's. */
    val separator: Color,
    /** The ground under a space: its plate when themed, its page when not. */
    val space: Color,
) {
    /** iOS `.opacity()` variants used across the app. */
    val ink60: Color get() = ink.copy(alpha = 0.6f)
    val ink48: Color get() = ink.copy(alpha = 0.48f)
    val ink45: Color get() = ink.copy(alpha = 0.45f)
    val ink40: Color get() = ink.copy(alpha = 0.4f)
    val ink38: Color get() = ink.copy(alpha = 0.38f)
    val ink35: Color get() = ink.copy(alpha = 0.35f)
    val ink28: Color get() = ink.copy(alpha = 0.28f)
    val ink6: Color get() = ink.copy(alpha = 0.06f)
    val ink85: Color get() = ink.copy(alpha = 0.85f)
    val ink50: Color get() = ink.copy(alpha = 0.5f)
    val ink62: Color get() = ink.copy(alpha = 0.62f)
    val ink55: Color get() = ink.copy(alpha = 0.55f)
    val ink70: Color get() = ink.copy(alpha = 0.7f)
}

fun zenColors(isDark: Boolean): ZenColors = if (isDark) {
    ZenColors(
        paper = OnAccentDark,
        background = BackgroundDark,
        ink = InkDark,
        lift = LiftDark,
        accent = AccentDark,
        isDark = true,
        sheet = SheetDark,
        grouped = GroupedDark,
        cell = CellDark,
        separator = SeparatorDark,
        space = SpaceDark,
    )
} else {
    ZenColors(
        paper = OnAccentLight,
        background = BackgroundLight,
        ink = InkLight,
        lift = LiftLight,
        accent = AccentLight,
        isDark = false,
        sheet = SheetLight,
        grouped = GroupedLight,
        cell = CellLight,
        separator = SeparatorLight,
        space = SpaceLight,
    )
}

val LocalZenColors = compositionLocalOf { zenColors(false) }

/** The chrome's button and bar fill; see `ChromeLight` / `ChromeDark`. */
val ZenColors.chrome: Color get() = if (isDark) ChromeDark else ChromeLight

@Composable
fun ZenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    /** The colors change at once, on this very frame, instead of blending over. */
    jumps: Boolean = false,
    /** Dark, with the system's white for text and glyphs: a private page.
     *  The dark-mode ink is pure white too now, so this only names the intent. */
    @Suppress("UNUSED_PARAMETER") systemInk: Boolean = false,
    content: @Composable () -> Unit,
) {
    val targetScheme = if (darkTheme) ZenDarkScheme else ZenLightScheme
    val targetZen = zenColors(darkTheme)
    val spec: AnimationSpec<Color> = if (jumps) {
        snap()
    } else {
        tween(durationMillis = 280, easing = FastOutSlowInEasing)
    }

    @Composable
    fun blend(color: Color, label: String): Color =
        if (jumps) color else animateColorAsState(color, spec, label = label).value

    val zen = ZenColors(
        paper = blend(targetZen.paper, "paper"),
        background = blend(targetZen.background, "background"),
        ink = blend(targetZen.ink, "ink"),
        lift = blend(targetZen.lift, "lift"),
        accent = blend(targetZen.accent, "accent"),
        isDark = darkTheme,
        sheet = blend(targetZen.sheet, "sheet"),
        grouped = blend(targetZen.grouped, "grouped"),
        cell = blend(targetZen.cell, "cell"),
        separator = blend(targetZen.separator, "separator"),
        space = blend(targetZen.space, "space"),
    )

    // The roles that fill large areas blend over a theme flip; the rest follow at once.
    val colorScheme = targetScheme.copy(
        primary = zen.accent,
        onPrimary = zen.paper,
        background = zen.background,
        onBackground = zen.ink,
        surface = zen.background,
        onSurface = zen.ink,
        onSurfaceVariant = blend(targetScheme.onSurfaceVariant, "onSurfaceVariant"),
        secondaryContainer = zen.lift,
        onSecondaryContainer = zen.ink,
        surfaceBright = zen.cell,
        surfaceContainerLow = zen.sheet,
        surfaceContainer = zen.grouped,
        surfaceContainerHigh = blend(targetScheme.surfaceContainerHigh, "surfaceContainerHigh"),
        surfaceContainerHighest = blend(targetScheme.surfaceContainerHighest, "surfaceContainerHighest"),
    )

    CompositionLocalProvider(LocalZenColors provides zen) {
        // Material 3 Expressive: its motion scheme, default shapes and type
        // scale. The colors are the iOS palette above.
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            typography = ZenTypography,
            content = content,
        )
    }
}
