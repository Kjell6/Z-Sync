package de.kjell.zencompanion.ui.browser

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The faint colour cast the browser bar takes from the page right above it.
 *
 * The bar is solid: the page ends where it begins and nothing runs on under
 * it. What it takes from the page is only colour: the page's last visible rows,
 * read off the screen as they are shown (an image, a video, a banner, not the
 * CSS colour of some element), averaged into [Bins] columns from left to
 * right. Only the bar's milky ground leans a few percent towards those
 * colours, with a stroke along its top edge in the stronger cast; the panes on
 * it stay plain.
 *
 * Colours ease towards each new reading instead of jumping, so a page scrolling
 * past at the sampler's rate still reads as a smooth glow.
 */
@Stable
internal class BarGlow {
    private val target = FloatArray(Bins * 3)
    private val shown = FloatArray(Bins * 3)
    /** The target the last redraw was asked for: small steps add up against it. */
    private val requested = FloatArray(Bins * 3)
    private var targetStrength = 0f
    private var shownStrength = 0f

    /** Bumped on every visible change. Read in the draw phase only, so a new
     *  reading redraws the bar without recomposing it. */
    private val frame = mutableIntStateOf(0)

    private val wake = Channel<Unit>(Channel.CONFLATED)

    /**
     * 0 to 1 while the page menu opens: the bar takes on the sheet resting on
     * it. The ground turns [menuGround] and loses its rim, the panes turn
     * [menuPane] like the sheet's rows. Read in the draw phase only.
     */
    var menu by mutableFloatStateOf(0f)

    /** 0 to 1 while the address is edited: the ground steps aside, so only
     *  the address panel's own rounded surface stands over the backdrop. */
    var away by mutableFloatStateOf(0f)
    var menuGround by mutableStateOf(Color.Transparent)
    var menuPane by mutableStateOf(Color.Transparent)

    /** The window x range the readings cover, for placing them under a pane. */
    var sourceLeft = 0f
        private set
    var sourceWidth = 1f
        private set

    fun setSource(left: Float, width: Float) {
        sourceLeft = left
        sourceWidth = width.coerceAtLeast(1f)
    }

    /** A new reading: [Bins] RGB triples in 0..1, or null for no cast at all
     *  (a private page). */
    fun set(colors: FloatArray?) {
        if (colors == null) {
            if (targetStrength == 0f) return
            targetStrength = 0f
        } else {
            val first = shownStrength == 0f && targetStrength == 0f
            var changed = targetStrength != 1f
            for (i in target.indices) {
                if (abs(requested[i] - colors[i]) > ChangeEpsilon) changed = true
                target[i] = colors[i]
            }
            targetStrength = 1f
            // The first reading lands as is: the cast fades in, it does not
            // sweep in from grey.
            if (first) colors.copyInto(shown)
            if (!changed) return
            colors.copyInto(requested)
        }
        wake.trySend(Unit)
    }

    /** Eases the shown colours towards the reading, one step per frame, and
     *  sleeps while they are there. Runs for as long as the bar is composed. */
    suspend fun run(frameClock: suspend () -> Long) {
        while (true) {
            wake.receive()
            var last = frameClock()
            while (true) {
                val now = frameClock()
                val dt = (now - last) / 1_000_000f
                last = now
                val k = 1f - exp(-dt / EaseMs)
                var settled = true
                for (i in shown.indices) {
                    val d = target[i] - shown[i]
                    if (abs(d) > SettleEpsilon) settled = false
                    shown[i] += d * k
                }
                val ds = targetStrength - shownStrength
                if (abs(ds) > SettleEpsilon) settled = false
                shownStrength += ds * k
                if (settled) {
                    target.copyInto(shown)
                    shownStrength = targetStrength
                }
                frame.intValue++
                if (settled) break
            }
        }
    }

    /** The cast at [fraction] (0 left, 1 right) of the readings. Draw phase. */
    fun colorAt(fraction: Float): Color {
        frame.intValue
        val x = (fraction.coerceIn(0f, 1f) * Bins - 0.5f).coerceIn(0f, Bins - 1f)
        val i = x.toInt().coerceAtMost(Bins - 2)
        val t = x - i
        fun ch(c: Int) = shown[i * 3 + c] * (1 - t) + shown[(i + 1) * 3 + c] * t
        return Color(ch(0), ch(1), ch(2))
    }

    /** [base] leaning [amount] towards the cast, as a gradient across the
     *  window span [left]..[right]. Draw phase. */
    fun brush(
        base: Color,
        amount: Float,
        left: Float,
        right: Float,
        width: Float,
        tone: (Color) -> Color = { it },
    ): Brush {
        // Read first, so the drawing follows the cast even while it is none.
        frame.intValue
        val strength = shownStrength * amount
        if (strength <= 0.001f) return Brush.horizontalGradient(listOf(base, base))
        val colors = List(SpanStops) { s ->
            val x = left + (right - left) * s / (SpanStops - 1)
            lerp(base, tone(colorAt((x - sourceLeft) / sourceWidth)), strength)
        }
        return Brush.horizontalGradient(colors, startX = 0f, endX = width)
    }

    companion object {
        /** Columns the bottom rows are averaged into. */
        const val Bins = 12
        /** Stops per gradient: enough for a wide pane to show the run of colours. */
        private const val SpanStops = 6
        private const val EaseMs = 90f
        private const val SettleEpsilon = 0.002f
        private const val ChangeEpsilon = 1.5f / 255f
    }
}

/** The bar's cast while the browser shows a page; null everywhere else, where
 *  the panes keep their plain milky fill (the tab switcher's gear, onboarding). */
internal val LocalBarGlow = compositionLocalOf<BarGlow?> { null }

/** The bar's ground and stroke, and how far they lean towards the page. */
internal object BarGlowLook {
    val GroundLight = Color(0xFFFCFCFC)
    val GroundDark = Color(0xFF131514)
    /** Ink over the tinted ground, so the cast shows through the panes too. */
    val PaneLight = Color.Black.copy(alpha = 0.05f)
    val PaneDark = Color.White.copy(alpha = 0.09f)
    val RimLight = Color(0xFFDDE0DE)
    val RimDark = Color(0xFF3E4341)

    fun ground(dark: Boolean) = if (dark) GroundDark else GroundLight
    fun pane(dark: Boolean) = if (dark) PaneDark else PaneLight
    fun rim(dark: Boolean) = if (dark) RimDark else RimLight

    /** Barely there on the ground; the stroke on its top edge carries more.
     *  Dark leans further, but towards [deepen]ed colours, so it takes the
     *  page's hue without getting lighter. */
    fun groundAmount(dark: Boolean) = if (dark) 0.42f else 0.12f

    /**
     * On the dark bar a page colour mixed in as it is mostly lightens the
     * ground: a bright page reads as grey, not as its hue. This keeps the hue,
     * lifts the chroma a little and caps the lightness, so the dark ground
     * takes on the colour and stays dark.
     */
    fun deepen(c: Color): Color {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(c.toArgb(), hsl)
        hsl[1] = (hsl[1] * 1.25f).coerceAtMost(1f)
        hsl[2] = hsl[2].coerceAtMost(DeepLightness)
        return Color(ColorUtils.HSLToColor(hsl))
    }
    private const val DeepLightness = 0.26f

    fun tone(dark: Boolean): (Color) -> Color = if (dark) ::deepen else { c -> c }
    fun rimAmount(dark: Boolean) = if (dark) 0.55f else 0.5f
}

/**
 * The bar's ground: milky white or black, a breath of the page's colours, and a
 * hairline at its top edge in the stronger cast.
 */
@Composable
internal fun Modifier.barGround(glow: BarGlow, dark: Boolean): Modifier {
    val span = remember { FloatArray(2) }
    return onGloballyPositioned {
        val b = it.boundsInWindow()
        span[0] = b.left
        span[1] = b.right
    }.graphicsLayer { alpha = 1f - glow.away }.drawBehind {
        val ground = glow.brush(
            BarGlowLook.ground(dark), BarGlowLook.groundAmount(dark), span[0], span[1], size.width,
            BarGlowLook.tone(dark),
        )
        drawRect(ground)
        val hair = 1.dp.toPx()
        drawRect(
            glow.brush(BarGlowLook.rim(dark), BarGlowLook.rimAmount(dark), span[0], span[1], size.width),
            size = Size(size.width, hair),
        )
        val menu = glow.menu
        if (menu > 0f) drawRect(glow.menuGround, alpha = menu)
    }
}

/**
 * A pane on the bar (the address bar, a dock button): one plain, see-through
 * fill. It takes no cast and no rim of its own; the page's colour shows only
 * through the ground beneath it. Clipped to [shape], so a ripple stays inside.
 */
@Composable
internal fun Modifier.barPane(shape: () -> Shape, dark: Boolean): Modifier {
    val glow = LocalBarGlow.current
    return drawBehind {
        val outline = shape().createOutline(size, layoutDirection, this)
        drawOutline(outline, BarGlowLook.pane(dark))
        // Under the open menu: the solid fill of the sheet's rows.
        val menu = glow?.menu ?: 0f
        if (menu > 0f) drawOutline(outline, glow!!.menuPane, alpha = menu)
    }.clip(shape())
}

/**
 * Reads the page's last visible rows off the screen for [BarGlow].
 *
 * The copy is the window's own pixels, made by the system on the render thread
 * ([PixelCopy]) and scaled down on the way to a 48 by 2 bitmap: the main thread
 * only reads 96 pixels. It is driven by the window's draws ([poke]): a page
 * that does not change takes no readings, a scrolling or playing one at most
 * one every [GapMs], and a last reading always follows the last change.
 */
internal class BarGlowSampler(private val glow: BarGlow) {
    private val handler = Handler(Looper.getMainLooper())
    private val bitmap = Bitmap.createBitmap(SampleWidth, SampleRows, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(SampleWidth * SampleRows)
    private val bins = FloatArray(BarGlow.Bins * 3)
    private var inFlight = false
    /** A draw asked for a reading while one was still being copied. */
    private var pending = false
    private var scheduled = false
    private var lastMs = Long.MIN_VALUE / 2

    var window: Window? = null
    /** The page's bottom rows, in window pixels. */
    private val source = android.graphics.Rect()

    /** Off while the bar is away, a menu or the address covers the page, or
     *  the page is private: the last cast simply stays (or fades, if private). */
    var enabled = false
        set(value) {
            field = value
            if (value) {
                poke()
            } else {
                // A reading booked before the pause is dropped, and with it
                // the mark that one is booked: else none is ever booked again.
                handler.removeCallbacks(take)
                scheduled = false
            }
        }

    private var groundTop = Float.NaN
    private var controlsTop = Float.NaN
    private var left = 0f
    private var right = 0f
    private var rowsPx = 1

    /** The bar's ground (the page ends at its top), in the window. */
    fun setGround(left: Float, top: Float, right: Float, rowsPx: Int) {
        this.left = left
        this.right = right
        this.rowsPx = rowsPx
        groundTop = top
        updateSource()
    }

    /** The top of the bar's controls, which can reach a little over the page. */
    fun setControlsTop(top: Float) {
        controlsTop = top
        updateSource()
    }

    /** The page's last rows: right above whichever edge is higher, so the
     *  reading never catches the bar itself. */
    private fun updateSource() {
        if (groundTop.isNaN()) return
        val edge = if (controlsTop.isNaN()) groundTop else minOf(groundTop, controlsTop)
        val bottom = edge.roundToInt() - 1
        source.set(left.roundToInt(), max(0, bottom - rowsPx), right.roundToInt(), max(1, bottom))
        glow.setSource(left, right - left)
    }

    private val take = Runnable {
        scheduled = false
        request()
    }

    /** Something in the window is drawing: a reading is due, now or after the gap. */
    fun poke() {
        if (!enabled || scheduled) return
        scheduled = true
        val wait = (lastMs + GapMs - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        handler.postDelayed(take, wait)
    }

    private fun request() {
        val w = window
        if (!enabled || w == null || source.isEmpty) return
        if (inFlight) {
            // Asked again from the copy's own callback, after the gap.
            pending = true
            return
        }
        inFlight = true
        lastMs = SystemClock.uptimeMillis()
        try {
            PixelCopy.request(w, android.graphics.Rect(source), bitmap, { result ->
                inFlight = false
                if (pending) {
                    pending = false
                    poke()
                }
                if (result == PixelCopy.SUCCESS) {
                    failures = 0
                    if (enabled) read()
                } else {
                    retrySoon()
                }
            }, handler)
        } catch (_: IllegalArgumentException) {
            // No surface yet (the window is still being set up).
            inFlight = false
            retrySoon()
        }
    }

    private var failures = 0

    /** A window that is just being set up (a turn, a theme switch) has no frame
     *  to copy yet, and a still page will not draw again to ask: try again a
     *  few times by itself. */
    private fun retrySoon() {
        if (!enabled || failures >= MaxRetries) return
        failures++
        handler.removeCallbacks(take)
        scheduled = true
        handler.postDelayed(take, RetryMs)
    }

    private fun read() {
        bitmap.getPixels(pixels, 0, SampleWidth, 0, 0, SampleWidth, SampleRows)
        bins.fill(0f)
        val perBin = SampleWidth / BarGlow.Bins
        for (row in 0 until SampleRows) {
            for (x in 0 until SampleWidth) {
                val p = pixels[row * SampleWidth + x]
                val b = (x / perBin) * 3
                bins[b] += ((p shr 16) and 0xFF) / 255f
                bins[b + 1] += ((p shr 8) and 0xFF) / 255f
                bins[b + 2] += (p and 0xFF) / 255f
            }
        }
        val n = (perBin * SampleRows).toFloat()
        for (i in bins.indices) bins[i] /= n
        // A soft spread across neighbours: a glow, not a bar code.
        val soft = FloatArray(bins.size)
        for (i in 0 until BarGlow.Bins) {
            val l = (i - 1).coerceAtLeast(0)
            val r = (i + 1).coerceAtMost(BarGlow.Bins - 1)
            for (c in 0 until 3) {
                soft[i * 3 + c] = (bins[l * 3 + c] + 2 * bins[i * 3 + c] + bins[r * 3 + c]) / 4f
            }
        }
        glow.set(soft)
    }

    fun dispose() {
        enabled = false
        handler.removeCallbacksAndMessages(null)
    }

    companion object {
        const val SampleWidth = 48
        const val SampleRows = 2
        /** At most ~12 readings a second; the colours ease between them. */
        const val GapMs = 80L
        private const val RetryMs = 250L
        private const val MaxRetries = 8
    }
}
