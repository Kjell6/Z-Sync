package de.kjell.zencompanion.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Port of `Shared/ZenTheme.swift` `Palette` — surfaces, ink and the one
 * accent, never the Material 3 default look. No dynamic color.
 */

// ---- Accent (the one brand colour) ----------------------------------------
// Change the brand colour here and nowhere else. It feeds `ZenColors.accent`
// and Material's `colorScheme.primary`, so switches, checkmarks, selected
// options, loading indicators, text-field cursors, the filled primary buttons
// and the onboarding wash all follow it. iOS mirrors these values in
// `ios/Shared/UI/ZenTheme.swift` (`Palette.accentLight` …); keep the two in step.

/** The accent in light mode: a deep green. */
val AccentLight = Color(0xFF264540)
/** The accent in dark mode: a pale green that holds contrast on near-black. */
val AccentDark = Color(0xFFA3CCC6)
/** Text and glyphs on a filled accent surface in light mode. Never a surface. */
val OnAccentLight = Color(0xFFFFFFFF)
/** Text and glyphs on a filled accent surface in dark mode. Never a surface. */
val OnAccentDark = Color(0xFF000000)

// ---- Surfaces and ink -------------------------------------------------------

/** The private page's near-black plate. A surface only, never text or a glyph. */
val PrivatePageDark = Color(0xFF1F1F1F)
/** The ground under a space (iOS `Palette.paper`): the near-white a space
 *  without its own colour shows, and the plate every theme sits on. Not the
 *  white above — that one is foreground only. */
val SpaceLight = Color(0xFFF3F5F4)
val SpaceDark = Color(0xFF111412)
/** The normal surface for chrome and pages: clean white with a faint green tint. */
val BackgroundLight = Color(0xFFF8FAF9)
val BackgroundDark = Color(0xFF1A1D1B)
/** A grouped page — settings, history, downloads — behind its cards: a very
 *  light, faint green-white, so the white cards read as the only bright block. */
val GroupedLight = Color(0xFFF2F4F3)
val GroupedDark = Color(0xFF111412)
/** An opaque plain sheet, with no cards of its own. */
val SheetLight = Color(0xFFFFFFFF)
val SheetDark = Color(0xFF1A1D1B)
/** One card or cell on a grouped page. */
val CellLight = Color(0xFFFFFFFF)
val CellDark = Color(0xFF1E2220)
/** Text and glyphs on light surfaces: plain black, not a tinted near-black. */
val InkLight = Color(0xFF000000)
/** Text and glyphs on dark surfaces: plain white, not the old warm cream. */
val InkDark = Color(0xFFFFFFFF)
/** Quiet text on a private page's dark surface: the system's white, dimmed. */
val PrivateInk = Color.White.copy(alpha = 0.6f)
val ErrorLight = Color(0xFFBA1A1A)
val ErrorDark = Color(0xFFFFB4AB)

/** Placeholder gray for missing favicons (iOS `systemGray5`). */
val FaviconPlaceholder = Color(0xFFE4E4E9)
val FaviconPlaceholderDark = Color(0xFF2C2C2E)

class ZenColors(
    /** The ink that sits on the brand green or a filled ink pill: white in light
     *  mode, black on the pale dark-mode green. Never a surface. */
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
        lift = Color.White.copy(alpha = 0.07f),
        accent = AccentDark,
        isDark = true,
        sheet = SheetDark,
        grouped = GroupedDark,
        cell = CellDark,
        separator = Color.White.copy(alpha = 0.08f),
        space = SpaceDark,
    )
} else {
    ZenColors(
        paper = OnAccentLight,
        background = BackgroundLight,
        ink = InkLight,
        lift = Color.Black.copy(alpha = 0.06f),
        accent = AccentLight,
        isDark = false,
        sheet = SheetLight,
        grouped = GroupedLight,
        cell = CellLight,
        separator = Color.Black.copy(alpha = 0.07f),
        space = SpaceLight,
    )
}

val LocalZenColors = compositionLocalOf { zenColors(false) }

/**
 * The Expressive shape scale the app draws with (4 / 8 / 12 / 16 / 28), so
 * buttons, cards, menus and list items all round off the same way.
 */
val ZenShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ZenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    /** The colors change at once, on this very frame, instead of blending over. */
    jumps: Boolean = false,
    /** Dark, with the system's white for text and glyphs: a private page.
     *  The dark-mode ink is pure white too now, so this only names the intent. */
    systemInk: Boolean = false,
    content: @Composable () -> Unit,
) {
    val darkInk = if (systemInk) Color.White else InkDark
    val targetZen = zenColors(darkTheme).let { colors ->
        if (darkTheme && systemInk) {
            ZenColors(
                paper = colors.paper,
                background = colors.background,
                ink = darkInk,
                lift = colors.lift,
                accent = colors.accent,
                isDark = true,
                sheet = colors.sheet,
                grouped = colors.grouped,
                cell = colors.cell,
                separator = colors.separator,
                space = colors.space,
            )
        } else {
            colors
        }
    }
    val animSpec: AnimationSpec<Color> = if (jumps) {
        snap()
    } else {
        tween(durationMillis = 280, easing = FastOutSlowInEasing)
    }

    val animatedPaper by animateColorAsState(targetZen.paper, animSpec, label = "paperColor")
    val animatedBackground by animateColorAsState(targetZen.background, animSpec, label = "background")
    val animatedInk by animateColorAsState(targetZen.ink, animSpec, label = "inkColor")
    val animatedLift by animateColorAsState(targetZen.lift, animSpec, label = "liftColor")
    val animatedAccent by animateColorAsState(targetZen.accent, animSpec, label = "accentColor")
    val animatedSheet by animateColorAsState(targetZen.sheet, animSpec, label = "sheetColor")
    val animatedGrouped by animateColorAsState(targetZen.grouped, animSpec, label = "groupedColor")
    val animatedCell by animateColorAsState(targetZen.cell, animSpec, label = "cellColor")
    val animatedSeparator by animateColorAsState(targetZen.separator, animSpec, label = "separatorColor")
    val animatedSpace by animateColorAsState(targetZen.space, animSpec, label = "spaceColor")

    val zen = if (jumps) {
        targetZen
    } else {
        ZenColors(
            paper = animatedPaper,
            background = animatedBackground,
            ink = animatedInk,
            lift = animatedLift,
            accent = animatedAccent,
            isDark = darkTheme,
            sheet = animatedSheet,
            grouped = animatedGrouped,
            cell = animatedCell,
            separator = animatedSeparator,
            space = animatedSpace,
        )
    }

    val targetColorScheme = if (darkTheme) {
        darkColorScheme(
            primary = AccentDark,
            onPrimary = OnAccentDark,
            background = BackgroundDark,
            onBackground = darkInk,
            surface = BackgroundDark,
            onSurface = darkInk,
            surfaceVariant = Color(0xFF2A2A2A),
            onSurfaceVariant = darkInk.copy(alpha = 0.7f),
            surfaceContainer = Color(0xFF282828),
            surfaceContainerHigh = Color(0xFF323232),
            error = ErrorDark,
            onError = Color(0xFF690005),
        )
    } else {
        lightColorScheme(
            primary = AccentLight,
            // iOS `onAccent`.
            onPrimary = OnAccentLight,
            background = BackgroundLight,
            onBackground = InkLight,
            surface = BackgroundLight,
            onSurface = InkLight,
            surfaceVariant = Color(0xFFE8E8EA),
            onSurfaceVariant = InkLight.copy(alpha = 0.7f),
            surfaceContainer = Color(0xFFF2F3F6),
            surfaceContainerHigh = Color(0xFFE6E7EB),
            error = ErrorLight,
            onError = Color.White,
        )
    }

    val animatedPrimary by animateColorAsState(targetColorScheme.primary, animSpec, label = "primary")
    val animatedOnPrimary by animateColorAsState(targetColorScheme.onPrimary, animSpec, label = "onPrimary")
    val animatedOnBackground by animateColorAsState(targetColorScheme.onBackground, animSpec, label = "onBackground")
    val animatedSurface by animateColorAsState(targetColorScheme.surface, animSpec, label = "surface")
    val animatedOnSurface by animateColorAsState(targetColorScheme.onSurface, animSpec, label = "onSurface")
    val animatedSurfaceVariant by animateColorAsState(targetColorScheme.surfaceVariant, animSpec, label = "surfaceVariant")
    val animatedOnSurfaceVariant by animateColorAsState(targetColorScheme.onSurfaceVariant, animSpec, label = "onSurfaceVariant")
    val animatedSurfaceContainer by animateColorAsState(targetColorScheme.surfaceContainer, animSpec, label = "surfaceContainer")
    val animatedSurfaceContainerHigh by animateColorAsState(targetColorScheme.surfaceContainerHigh, animSpec, label = "surfaceContainerHigh")

    val colorScheme = targetColorScheme.copy(
        primary = animatedPrimary,
        onPrimary = animatedOnPrimary,
        background = animatedBackground,
        onBackground = animatedOnBackground,
        surface = animatedSurface,
        onSurface = animatedOnSurface,
        surfaceVariant = animatedSurfaceVariant,
        onSurfaceVariant = animatedOnSurfaceVariant,
        surfaceContainer = animatedSurfaceContainer,
        surfaceContainerHigh = animatedSurfaceContainerHigh,
    )

    CompositionLocalProvider(LocalZenColors provides zen) {
        // Expressive theme so components (buttons, lists, menus, sheets) pick
        // up the Expressive motion scheme, the shared shape scale and the
        // app's type voice. Colors stay the app's own palette: no dynamic
        // color, no expressive color tokens.
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = ZenShapes,
            typography = ZenTypography,
            content = content,
        )
    }
}
