package de.kjell.zencompanion.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.tooling.preview.Preview
import kotlin.math.max
import kotlin.random.Random

/**
 * The "Nebelwald" backdrop of the normal browser view: green fog with a light
 * core, over a quiet base, with fine sand grain on top. One place for the
 * colors, so the overview and its dock cannot drift apart.
 *
 * The fog is composed opaque as one piece and only then laid over the base at
 * its own alpha: the light core, the fog and the deepened corners blend inside
 * the layer instead of stacking their alphas on the base.
 */
object Nebelwald {
    val Fog = Color(0xFF6C987B)
    val Light = Color(0xFFDFECDF)
    val Accent = Color(0xFF528163)
    val BaseLight = Color(0xFFF8FAF9)
    val BaseDark = Color(0xFF0F1411)

    fun base(dark: Boolean): Color = if (dark) BaseDark else BaseLight
}

/** How much of the fog shows over the base: a full haze in light, a glow in dark. */
private const val FogAlphaLight = 0.18f
private const val FogAlphaDark = 0.08f

/** The sand: a sharp tile, only a hint of it. Dark mode lifts the grain instead. */
private const val GrainAlphaLight = 0.05f
private const val GrainAlphaDark = 0.03f

private const val GrainSide = 128
private const val GrainSeed = 20_261_127L

/** Where the light core sits and how far it reaches, as a share of the screen. */
private const val LightCentreX = 0.5f
private const val LightCentreY = 0.42f
private const val LightRadius = 0.95f


/**
 * The whole Nebelwald backdrop, edge to edge. It paints and touches nothing:
 * every control above it keeps its own gestures.
 */
@Composable
fun NebelwaldBackground(
    modifier: Modifier = Modifier,
    dark: Boolean = LocalZenColors.current.isDark,
) {
    val grainBrush = rememberGrainBrush()
    Canvas(modifier.fillMaxSize()) { drawNebelwald(dark, grainBrush) }
}

/**
 * The same backdrop as a background, for a surface whose own drawing it lies
 * under: a page's plate, the strip behind the status bar. [alpha] is read in
 * the draw phase, so a backdrop that comes and goes never recomposes the
 * surface it lies on.
 */
@Composable
fun Modifier.nebelwaldBackground(
    dark: Boolean = LocalZenColors.current.isDark,
    alpha: () -> Float = { 1f },
): Modifier {
    val grainBrush = rememberGrainBrush()
    return drawBehind { drawNebelwald(dark, grainBrush, alpha()) }
}

/** One repeated shader over one cached tile, built once, never per frame. */
@Composable
private fun rememberGrainBrush(): ShaderBrush {
    val grain = remember { SandGrain }
    return remember(grain) {
        ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated))
    }
}

/** The backdrop itself, at [opacity]: one piece, so its own layers blend inside it. */
private fun DrawScope.drawNebelwald(dark: Boolean, grainBrush: ShaderBrush, opacity: Float = 1f) {
    if (opacity <= 0f) return
    val faded = opacity < 1f
    if (faded) {
        drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = opacity })
    }
    val width = size.width
    val height = size.height
    drawRect(Nebelwald.base(dark))

    // The fog in one layer at its own alpha, so nothing inside it stacks.
    drawContext.canvas.saveLayer(
        Rect(Offset.Zero, size),
        Paint().apply { alpha = if (dark) FogAlphaDark else FogAlphaLight },
    )
    drawRect(Nebelwald.Fog)
    drawRect(
        Brush.radialGradient(
            0f to Color.White,
            0.5f to Color.White,
            0.75f to Color(0xFFEEF5EF),
            0.9f to Nebelwald.Light,
            1f to Nebelwald.Fog,
            center = Offset(width * LightCentreX, height * LightCentreY),
            radius = max(width, height) * LightRadius,
        ),
    )
    // "Hauch an den Rändern": white middle, green only as a frame, with a
    // little more of it at the top. No corner deepening.
    drawRect(
        Brush.verticalGradient(
            0f to Nebelwald.Light.copy(alpha = 0.35f),
            1f to Nebelwald.Light.copy(alpha = 0f),
            startY = 0f,
            endY = height * 0.22f,
        ),
    )
    drawContext.canvas.restore()

    drawRect(
        brush = grainBrush,
        alpha = if (dark) GrainAlphaDark else GrainAlphaLight,
        blendMode = if (dark) BlendMode.Screen else BlendMode.Multiply,
    )
    if (faded) drawContext.canvas.restore()
}

/**
 * A grey noise tile, one pixel per device pixel, so the grain stays sharp at
 * any density. Generated once for the process from a fixed seed: the same fog
 * every time the view comes back.
 */
private fun sandGrainTile(): ImageBitmap {
    val random = Random(GrainSeed)
    val pixels = IntArray(GrainSide * GrainSide) {
        // Near-white: the grain must read as sand, not as dirt.
        val grey = 200 + random.nextInt(56)
        (0xFF shl 24) or (grey shl 16) or (grey shl 8) or grey
    }
    return Bitmap.createBitmap(pixels, GrainSide, GrainSide, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private val SandGrain: ImageBitmap by lazy { sandGrainTile() }

@Preview(name = "Nebelwald light", widthDp = 390, heightDp = 700)
@Composable
private fun NebelwaldLightPreview() {
    NebelwaldBackground(Modifier.fillMaxSize(), dark = false)
}

@Preview(name = "Nebelwald dark", widthDp = 390, heightDp = 700)
@Composable
private fun NebelwaldDarkPreview() {
    NebelwaldBackground(Modifier.fillMaxSize(), dark = true)
}
