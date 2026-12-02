package de.kjell.zencompanion.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R

/**
 * Android system font (Roboto / device default). Everything iOS draws with a
 * bare `zenFont(_:)` — its body copy — keeps this face.
 */
val SystemFont: FontFamily = FontFamily.Default

/**
 * The app's rounded voice, the counterpart of iOS's SF Rounded (`.rounded`):
 * Nunito, bundled under the SIL Open Font License (see
 * `assets/licenses/Nunito-OFL.txt`). One variable font pinned to the four
 * weights the app uses, so each weight renders from the real `wght` axis
 * instead of a synthesised bold.
 */
val RoundedFont: FontFamily = FontFamily(
    roundedFont(FontWeight.Normal, 400),
    roundedFont(FontWeight.Medium, 500),
    roundedFont(FontWeight.SemiBold, 600),
    roundedFont(FontWeight.Bold, 700),
)

private fun roundedFont(weight: FontWeight, axisWeight: Int): Font = Font(
    resId = R.font.nunito,
    weight = weight,
    style = FontStyle.Normal,
    variationSettings = FontVariation.Settings(FontVariation.weight(axisWeight)),
)

/**
 * Title lines for tab, folder and space rows: one by design, two once the
 * system font scale would otherwise truncate nearly every title (iOS parity
 * with accessibility text sizes).
 */
@Composable
@ReadOnlyComposable
fun rowTitleMaxLines(): Int = if (LocalDensity.current.fontScale >= 1.5f) 2 else 1

@Immutable
object ZenType {
    /** App name: 32 semibold, tracking -0.5. */
    val appName = TextStyle(
        fontFamily = RoundedFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp,
        letterSpacing = (-0.5).sp,
    )

    /** Space title: 20 bold, tracking -0.3. */
    val spaceTitle = TextStyle(
        fontFamily = RoundedFont,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = (-0.3).sp,
    )

    /** Tab rows: 17 medium. */
    val tabTitle = TextStyle(
        fontFamily = RoundedFont,
        fontWeight = FontWeight.Medium,
        fontSize = 17.sp,
    )

    /** Folder names: 17 bold. */
    val folderName = TextStyle(
        fontFamily = RoundedFont,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
    )

    fun rounded(size: Int, weight: FontWeight): TextStyle = rounded(size.toFloat(), weight)

    /** iOS `zenFont` carries fractional sizes (13.5, 15.5); keep them as written. */
    fun rounded(size: Float, weight: FontWeight): TextStyle = TextStyle(
        fontFamily = RoundedFont,
        fontWeight = weight,
        fontSize = size.sp,
    )

    /** Device headers: 11 semibold uppercase tracking +0.6. */
    val deviceHeader = TextStyle(
        fontFamily = RoundedFont,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 0.6.sp,
    )
}

/**
 * The Material type scale, kept from the library defaults (sizes, line
 * heights, platform text metrics) but drawn in the app's rounded face with the
 * weights the rest of the app already uses: semibold headings, medium titles
 * and labels. This is what `MaterialTheme.typography` resolves to, so native
 * components (list items, menus, buttons) share one voice with [ZenType].
 * Body copy stays on the system face, exactly like the iOS styles that call
 * `zenFont` without `design: .rounded`.
 */
val ZenTypography: Typography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = RoundedFont, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        displayMedium = displayMedium.copy(fontFamily = RoundedFont, fontWeight = FontWeight.SemiBold),
        displaySmall = displaySmall.copy(fontFamily = RoundedFont, fontWeight = FontWeight.SemiBold),
        headlineLarge = headlineLarge.copy(fontFamily = RoundedFont, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
        headlineMedium = headlineMedium.copy(fontFamily = RoundedFont, fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.copy(fontFamily = RoundedFont, fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontFamily = RoundedFont, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontFamily = RoundedFont, fontWeight = FontWeight.Medium),
        titleSmall = titleSmall.copy(fontFamily = RoundedFont, fontWeight = FontWeight.Medium),
        bodyLarge = bodyLarge.copy(fontFamily = SystemFont),
        bodyMedium = bodyMedium.copy(fontFamily = SystemFont),
        bodySmall = bodySmall.copy(fontFamily = SystemFont),
        labelLarge = labelLarge.copy(fontFamily = RoundedFont, fontWeight = FontWeight.Medium),
        labelMedium = labelMedium.copy(fontFamily = RoundedFont, fontWeight = FontWeight.Medium),
        labelSmall = labelSmall.copy(fontFamily = RoundedFont, fontWeight = FontWeight.Medium),
    )
}
