package de.kjell.zencompanion.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.ui.browser.backdropOffset
import de.kjell.zencompanion.ui.theme.LocalZenColors
import kotlin.math.roundToInt

/**
 * The page's own pixels behind the floating chrome, captured into a small
 * bitmap. [frame] is where those pixels sit in window coordinates, so every
 * glass surface can draw the slice that belongs under it and the page looks
 * see-through.
 */
@Immutable
internal data class GlassBackdrop(
    val image: ImageBitmap,
    val frame: Rect,
)

/**
 * What the floating chrome samples. A private page or a blank capture carries
 * no [backdrop]: the tint, dome and rim alone still read as glass.
 */
@Immutable
internal data class ChromeGlassLook(
    val dark: Boolean,
    /** The page's colour, for the weak ramp under the tint when there is no capture. */
    val pageColor: Color,
    val backdrop: GlassBackdrop?,
)

/** Null outside the browser's bar (the onboarding picture, for one). */
internal val LocalChromeGlass = compositionLocalOf<ChromeGlassLook?> { null }

/** The blur on the captured band: the strong one iOS's material gives the bar. */
internal val ChromeBlur: Dp = 22.dp
/** The menu sits a little further back, as iOS blurs its panel harder. */
internal val MenuChromeBlur: Dp = 28.dp
/** How much white (light) or chrome surface (dark) veils the page pixels. Keeps
 *  the 80 %-alpha ink readable over photos and saturated pages. */
private const val LightTintAlpha = 0.62f
private const val DarkTintAlpha = 0.70f

/** Whether the glass under the current chrome wears the dark scheme. */
@Composable
internal fun glassIsDark(): Boolean =
    LocalChromeGlass.current?.dark ?: LocalZenColors.current.isDark

/** The white-to-black rim that makes a flat fill read as a curved surface,
 *  light from the top-left. */
@Composable
internal fun glassRim(dark: Boolean = glassIsDark()): BorderStroke = BorderStroke(
    width = 1.dp,
    brush = Brush.linearGradient(
        0f to Color.White.copy(alpha = if (dark) 0.38f else 0.55f),
        0.45f to Color.White.copy(alpha = 0.10f),
        1f to Color.Black.copy(alpha = if (dark) 0.35f else 0.12f),
    ),
)

/** The soft dome over the tint: white at the top, black at the bottom, nothing
 *  in the middle. Ported from iOS `DomedFill`. */
private fun domeBrush(dark: Boolean): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (dark) 0.075f else 0.105f),
    0.24f to Color.White.copy(alpha = 0f),
    0.76f to Color.Black.copy(alpha = 0f),
    1f to Color.Black.copy(alpha = if (dark) 0.075f else 0.052f),
)

/**
 * The glass ground of a floating surface: clip, the tier-0 tint when there is
 * no capture, and the gradient rim. When a capture is present the tint and the
 * dome are drawn by [GlassBackdropLayer], which each surface places as its
 * first child, so they land on top of the page pixels and under the content.
 *
 * [onGlass] marks a pane that sits on the menu's own glass (the minimal-mode
 * navigation row): it keeps the lift fill and takes no capture, so glass never
 * stacks on glass.
 */
@Composable
internal fun Modifier.glassFill(
    shape: Shape,
    pageColor: Color? = null,
    onGlass: Boolean = false,
    /** An opaque fill for a surface that floats over the live page (the menu):
     *  without a capture its glass would be see-through to sharp page text. */
    fallback: Color? = null,
): Modifier {
    val look = LocalChromeGlass.current
    val zen = LocalZenColors.current
    val dark = look?.dark ?: zen.isDark
    val page = pageColor ?: look?.pageColor ?: zen.background
    val captured = look?.backdrop != null && !onGlass
    return this
        .clip(shape)
        .drawBehind {
            if (!captured) {
                drawTierZero(fallback ?: zen.lift, page, dark)
            }
        }
        .border(glassRim(dark), shape)
}

/** The glass without a capture: the lift fill, a breath of the page's colour
 *  bleeding in at the top, and the dome. Still reads as a curved surface. */
private fun DrawScope.drawTierZero(lift: Color, page: Color, dark: Boolean) {
    drawRect(lift)
    drawRect(
        Brush.verticalGradient(
            0f to page.copy(alpha = 0.10f),
            1f to Color.Transparent,
        ),
    )
    drawRect(domeBrush(dark))
}

/** The veil and dome over the captured band, mirroring the tint the surfaces
 *  use when there is no capture. */
internal fun DrawScope.drawGlassTint(page: Color, dark: Boolean, background: Color) {
    drawRect(
        if (dark) {
            background.copy(alpha = DarkTintAlpha)
        } else {
            Color.White.copy(alpha = LightTintAlpha)
        },
    )
    // A breath of the page's own colour, so a white plate still belongs to the
    // page under it.
    drawRect(
        Brush.verticalGradient(
            0f to page.copy(alpha = 0.06f),
            1f to Color.Transparent,
        ),
    )
    drawRect(domeBrush(dark))
}

/**
 * The captured page band, blurred and saturated like a material, drawn under
 * the tint. It draws only the part of the capture that falls inside this
 * element, offset from its window position, so the page looks continuous
 * through the glass.
 *
 * [tint] adds the glass veil and dome over the band (false for the page-bottom
 * dissolve, which only wants the blur); [mask] fades the result.
 */
@Composable
internal fun GlassBackdropLayer(
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = LocalChromeGlass.current?.backdrop,
    blur: Dp = ChromeBlur,
    opacity: Float = 1f,
    saturation: Float = 1.3f,
    tint: Boolean = true,
    mask: Brush? = null,
) {
    if (backdrop == null) return
    val look = LocalChromeGlass.current
    val zen = LocalZenColors.current
    val dark = look?.dark ?: zen.isDark
    val page = look?.pageColor ?: zen.background
    val density = LocalDensity.current
    val blurPx = with(density) { blur.toPx() }
    val effect = remember(blurPx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BlurEffect(blurPx, blurPx, TileMode.Mirror)
        } else {
            null
        }
    }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Canvas(
        modifier
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .clipToBounds()
            .graphicsLayer {
                alpha = opacity
                if (effect != null) renderEffect = effect
                if (mask != null) compositingStrategy = CompositingStrategy.Offscreen
            },
    ) {
        drawBackdrop(backdrop, bounds, saturation)
        if (tint) drawGlassTint(page, dark, zen.background)
        if (mask != null) {
            drawRect(brush = mask, blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
        }
    }
}

/** Draws [backdrop] at the place it occupies in the window, relative to
 *  [elementBounds]. Shared by the chrome surfaces and the page-bottom fade. */
internal fun DrawScope.drawBackdrop(
    backdrop: GlassBackdrop,
    elementBounds: Rect,
    saturation: Float,
) {
    val frame = backdrop.frame
    val offset = backdropOffset(frame, elementBounds)
    val dx = offset.x.roundToInt()
    val dy = offset.y.roundToInt()
    if (frame.width <= 0f || frame.height <= 0f) return
    drawImage(
        image = backdrop.image,
        dstOffset = IntOffset(dx, dy),
        dstSize = IntSize(frame.width.roundToInt(), frame.height.roundToInt()),
        colorFilter = ColorFilter.colorMatrix(
            ColorMatrix().apply { setToSaturation(saturation) },
        ),
        filterQuality = FilterQuality.High,
    )
}

