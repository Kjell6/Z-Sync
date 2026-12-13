package de.kjell.zencompanion.ui.theme

import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.random.Random
import kotlinx.coroutines.flow.collectLatest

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

/** How much of the fog shows over the base: a light haze in light, a glow in dark. Lighter than iOS, whose blur already pales the green on screen. */
private const val FogAlphaLight = 0.12f
private const val FogAlphaDark = 0.08f

/** The sand: a sharp tile, only a hint of it. Dark mode lifts the grain instead. */
private const val GrainAlphaLight = 0.05f
private const val GrainAlphaDark = 0.03f

/**
 * A strong, even defocus, the same 40 the iOS fog is blurred by
 * (`NebelwaldBackground.blurRadius`). Below API 31 the fog is pre-softened
 * instead; see [SoftFogStops].
 */
private val FogBlurRadius = 40.dp

/**
 * iOS draws the fog 120pt past the visible rect before blurring it, so the
 * blur has fog to sample at the edges and the visible edge never fades into
 * the base. The same bleed here.
 */
private val FogBleed = 120.dp

/** How far the old-API bloom reaches past the normal ramp, and how much of it shows. */
private const val SoftBloomScale = 1.14f
private const val SoftBloomAlpha = 0.45f

private const val GrainSide = 128
private const val GrainSeed = 20_261_127L

/** Where the light core sits and how far it reaches, as a share of the screen. */
private const val LightCentreX = 0.5f
private const val LightCentreY = 0.42f
private const val LightRadius = 0.95f

/**
 * The whole Nebelwald backdrop, edge to edge. It paints and touches nothing:
 * every control above it keeps its own gestures.
 *
 * Base, fog, clouds and grain are separate layers so the fog alone can be
 * blurred: the base stays crisp, the fog is defocused by 40, sage and sand
 * clouds drift slowly over it (the onboarding's backdrop, a touch quieter),
 * and the grain goes on top sharp. [drifts] says when the clouds move; a
 * hidden backdrop should say no, so it costs no frames.
 */
@Composable
fun NebelwaldBackground(
    modifier: Modifier = Modifier,
    dark: Boolean = LocalZenColors.current.isDark,
    drifts: () -> Boolean = { true },
) {
    val grainBrush = rememberGrainBrush(dark)
    val drift = rememberNebelwaldDrift(drifts)
    Box(modifier.fillMaxSize().clipToBounds()) {
        Box(Modifier.fillMaxSize().background(Nebelwald.base(dark)))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BlurredFog(dark)
        } else {
            Canvas(Modifier.fillMaxSize()) { drawFog(dark, Rect(Offset.Zero, size), soft = true) }
        }
        // Its own layer: only the drifting clouds repaint, never the blurred fog.
        Canvas(Modifier.fillMaxSize()) { drawClouds(dark, drift.floatValue) }
        Canvas(Modifier.fillMaxSize()) { drawGrain(dark, grainBrush) }
    }
}

/**
 * The fog layer, drawn past the edges by [FogBleed] and then blurred, so the
 * blur samples fog all the way out instead of the bare base.
 */
@Composable
private fun BlurredFog(dark: Boolean) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .requiredSize(maxWidth + FogBleed * 2, maxHeight + FogBleed * 2)
                .blur(FogBlurRadius, BlurredEdgeTreatment.Unbounded)
                .offset(x = -FogBleed, y = -FogBleed),
        ) {
            val bleed = FogBleed.toPx()
            drawFog(
                dark = dark,
                visible = Rect(bleed, bleed, size.width - bleed * 2, size.height - bleed * 2),
                soft = false,
            )
        }
    }
}

/**
 * The same backdrop as a background, for a surface whose own drawing it lies
 * under: a page's plate, the strip behind the status bar. [alpha] is read in
 * the draw phase, so a backdrop that comes and goes never recomposes the
 * surface it lies on.
 *
 * `Modifier.drawBehind` cannot host a backdrop blur, so this variant always
 * paints the pre-softened fog.
 */
@Composable
fun Modifier.nebelwaldBackground(
    dark: Boolean = LocalZenColors.current.isDark,
    alpha: () -> Float = { 1f },
    drifts: () -> Boolean = { alpha() > 0f },
): Modifier {
    val grainBrush = rememberGrainBrush(dark)
    val drift = rememberNebelwaldDrift(drifts)
    return drawBehind {
        val opacity = alpha()
        if (opacity <= 0f) return@drawBehind
        val faded = opacity < 1f
        if (faded) {
            drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { this.alpha = opacity })
        }
        drawRect(Nebelwald.base(dark))
        drawFog(dark, Rect(Offset.Zero, size), soft = true)
        drawClouds(dark, drift.floatValue)
        drawGrain(dark, grainBrush)
        if (faded) drawContext.canvas.restore()
    }
}

/** One repeated shader over one cached tile, built once, never per frame. */
@Composable
private fun rememberGrainBrush(dark: Boolean): ShaderBrush {
    val grain = if (dark) SandGrainDark else SandGrainLight
    return remember(grain) {
        ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated))
    }
}

/** The fog itself, at its own alpha in [visible]: one piece, so its layers blend inside it. */
private fun DrawScope.drawFog(dark: Boolean, visible: Rect, soft: Boolean) {
    drawContext.canvas.saveLayer(
        Rect(Offset.Zero, size),
        Paint().apply { alpha = if (dark) FogAlphaDark else FogAlphaLight },
    )
    drawRect(Nebelwald.Fog)
    val center = Offset(
        visible.left + visible.width * LightCentreX,
        visible.top + visible.height * LightCentreY,
    )
    val radius = max(visible.width, visible.height) * LightRadius
    drawRect(
        Brush.radialGradient(
            *if (soft) SoftFogStops else FogStops,
            center = center,
            radius = radius,
        ),
    )
    if (soft) {
        // No backdrop blur below API 31: one wider, quieter copy of the same
        // ramp spreads the core outward, so the fog reads defocused instead
        // of banded at the stop edges.
        drawRect(
            Brush.radialGradient(
                *SoftFogStops,
                center = center,
                radius = radius * SoftBloomScale,
            ),
            alpha = SoftBloomAlpha,
        )
    }
    // "Hauch an den Rändern": white middle, green only as a frame, with a
    // little more of it at the top. No corner deepening.
    drawRect(
        Brush.verticalGradient(
            0f to Nebelwald.Light.copy(alpha = 0.35f),
            1f to Nebelwald.Light.copy(alpha = 0f),
            startY = visible.top,
            endY = visible.top + visible.height * 0.22f,
        ),
    )
    drawContext.canvas.restore()
}

/** One drift there and back, in milliseconds (iOS `NebelwaldBackground.period`). */
private const val DriftPeriodMillis = 18_000L

/** How much of the drifting clouds shows: the onboarding's, a touch quieter. */
private const val CloudAlphaLight = 0.36f
private const val CloudAlphaDark = 0.19f

private val Sage = Color(0xFFA9C9B8)
private val Sand = Color(0xFFE8D5BF)

/**
 * Where the drift stands at [millis], 0 to 1 and back, eased at both ends.
 * Read off the wall clock, not started per backdrop: every copy on screen
 * shows the same moment, so one handing over to another never jumps.
 */
internal fun nebelwaldDrift(millis: Long): Float {
    val half = DriftPeriodMillis / 2f
    val t = (millis % DriftPeriodMillis) / half
    val tri = if (t <= 1f) t else 2f - t
    return tri * tri * (3f - 2f * tri)
}

/**
 * The drift as state, written once a frame while [drifts] holds and read in
 * the draw phase, so it repaints the clouds and recomposes nothing. A hidden
 * backdrop stops its frames; with animations switched off in the system it
 * stays still.
 */
@Composable
private fun rememberNebelwaldDrift(drifts: () -> Boolean): FloatState {
    val context = LocalContext.current
    val still = remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val drift = remember { mutableFloatStateOf(if (still) 0f else nebelwaldDrift(System.currentTimeMillis())) }
    val currentDrifts by rememberUpdatedState(drifts)
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        snapshotFlow { currentDrifts() }.collectLatest { on ->
            while (on) {
                withFrameMillis { drift.floatValue = nebelwaldDrift(System.currentTimeMillis()) }
            }
        }
    }
    return drift
}

/** Fog, sage and sand drifting slowly, with a bright cloud in the middle. */
private fun DrawScope.drawClouds(dark: Boolean, drift: Float) {
    val w = size.width
    fun lerp(a: Float, b: Float) = a + (b - a) * drift
    drawContext.canvas.saveLayer(
        Rect(Offset.Zero, size),
        Paint().apply { alpha = if (dark) CloudAlphaDark else CloudAlphaLight },
    )
    cloud(Nebelwald.Fog, w * 0.62f, lerp(0.12f, -0.05f), lerp(0.0f, 0.08f))
    cloud(Sage, w * 0.55f, lerp(0.85f, 1.0f), lerp(0.42f, 0.30f))
    cloud(Sand, w * 0.5f, lerp(0.3f, 0.15f), lerp(0.62f, 0.70f))
    cloud(Nebelwald.Fog, w * 0.6f, lerp(0.75f, 0.95f), lerp(0.92f, 1.02f))
    cloud(Color.White, w * 0.45f, 0.5f, lerp(0.5f, 0.42f))
    drawContext.canvas.restore()
}

private fun DrawScope.cloud(color: Color, radius: Float, x: Float, y: Float) {
    val center = Offset(size.width * x, size.height * y)
    drawCircle(
        Brush.radialGradient(
            0f to color,
            0.55f to color.copy(alpha = color.alpha * 0.6f),
            1f to color.copy(alpha = 0f),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}

private fun DrawScope.drawGrain(dark: Boolean, grainBrush: ShaderBrush) {
    drawRect(
        brush = grainBrush,
        alpha = if (dark) GrainAlphaDark else GrainAlphaLight,
        blendMode = if (dark) BlendMode.Screen else BlendMode.Multiply,
    )
}

/**
 * The ramp as iOS actually shows it on screen. Its code asks for a white core
 * fading to fog at the rim, but on the device the fog comes out as an even
 * green haze with only a faint lift up top (measured in the tab switcher:
 * about #E3EAE5 over the #F8FAF9 base in light mode). Android drew the white
 * core literally and looked bare white, so this ramp matches the iOS screen,
 * not the iOS stops: a pale wash at the core, an even light veil over the rest.
 */
private val FogStops: Array<Pair<Float, Color>> = arrayOf(
    0f to Color.White.copy(alpha = 0.4f),
    0.45f to Color.White.copy(alpha = 0.15f),
    1f to Color.White.copy(alpha = 0.15f),
)

/**
 * [FogStops] sampled every 60th of the radius: the same four keyframes, but a
 * continuous ramp, so no layer band shows where a stop jumps. The pre-softened
 * stand-in for the 40 blur on APIs without `RenderEffect`.
 */
private val SoftFogStops: Array<Pair<Float, Color>> = buildList {
    val keys = FogStops
    val steps = 60
    for (step in 0..steps) {
        val t = step.toFloat() / steps
        var index = 0
        while (index < keys.size - 2 && keys[index + 1].first < t) index++
        val (fromT, fromColor) = keys[index]
        val (toT, toColor) = keys[index + 1]
        val span = (toT - fromT).takeIf { it > 0f } ?: 1f
        add(t to lerp(fromColor, toColor, ((t - fromT) / span).coerceIn(0f, 1f)))
    }
}.toTypedArray()

/**
 * A grey noise tile, one pixel per device pixel, so the grain stays sharp at
 * any density. Generated once for the process from a fixed seed: the same fog
 * every time the view comes back.
 *
 * Dark mode gets the inverted tile, like iOS `noiseTile(inverted: true)`: the
 * same texture, black where light mode is white, so a `.screen` blend at 3%
 * only lifts the dark base by a few thousandths instead of washing it out.
 */
private fun sandGrainTile(inverted: Boolean): ImageBitmap {
    val random = Random(GrainSeed)
    val pixels = IntArray(GrainSide * GrainSide) {
        // Near-white: the grain must read as sand, not as dirt.
        val grey = 200 + random.nextInt(56)
        val tone = if (inverted) 255 - grey else grey
        (0xFF shl 24) or (tone shl 16) or (tone shl 8) or tone
    }
    return Bitmap.createBitmap(pixels, GrainSide, GrainSide, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private val SandGrainLight: ImageBitmap by lazy { sandGrainTile(inverted = false) }
private val SandGrainDark: ImageBitmap by lazy { sandGrainTile(inverted = true) }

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
