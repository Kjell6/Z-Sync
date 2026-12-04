package de.kjell.zencompanion.ui.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.webkit.WebView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import de.kjell.zencompanion.ui.components.GlassBackdrop
import de.kjell.zencompanion.ui.screens.activity
import kotlin.math.roundToInt

/**
 * The page band behind the chrome, captured from the WebView's own drawing and
 * blurred by the surfaces that show it.
 *
 * A WebView draws in its own coordinates, so the capture is a downscaled
 * software bitmap of the visible viewport; below the page's edge the bottom
 * strip is mirrored, which is the little that is needed to make the bar look
 * as though the page runs on under it. The same technique already ships for
 * tab pictures (`BrowserPages.drawShot`).
 */
internal class ChromeBandCapture {
    /** How much smaller the capture is than the view. The 31+ blur does the
     *  rest; below 31 the heavy downscale is the blur. */
    private fun downscale(): Float =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) 0.125f else 0.0625f

    /** Captures the page under [view], or null when nothing usable came back. */
    fun capture(view: WebView, fillColor: Int, extensionPx: Int): ImageBitmap? {
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0) return null
        val started = System.nanoTime()
        val scale = downscale()
        val captureWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val captureHeight = (height * scale).roundToInt().coerceAtLeast(1)
        val extension = (extensionPx * scale).roundToInt().coerceIn(1, captureHeight)
        val bitmap = runCatching {
            Bitmap.createBitmap(
                captureWidth,
                captureHeight + extension,
                Bitmap.Config.ARGB_8888,
            )
        }.getOrNull() ?: return null
        val canvas = Canvas(bitmap)
        // A transparent page must not composite as the bar's own colour.
        canvas.drawColor(fillColor)
        canvas.save()
        canvas.scale(scale, scale)
        canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
        val drawn = runCatching { view.draw(canvas) }.isSuccess
        canvas.restore()
        record((System.nanoTime() - started) / 1_000_000.0)
        if (!drawn) return null
        val pixels = IntArray(captureWidth * captureHeight)
        bitmap.getPixels(pixels, 0, captureWidth, 0, 0, captureWidth, captureHeight)
        if (captureIsBlank(pixels)) {
            Log.d(TAG, "capture blank")
            return null
        }
        mirrorBottom(bitmap, captureHeight, extension)
        return bitmap.asImageBitmap()
    }

    /** Timings for the evidence file: one line per capture, p50/p95 every 32. */
    private fun record(ms: Double) {
        samples.add(ms)
        Log.d(TAG, "captureMs=%.2f".format(ms))
        if (samples.size % 32 == 0) {
            val sorted = samples.sorted()
            Log.d(
                TAG,
                "timing n=${samples.size} p50=%.2f p95=%.2f".format(
                    percentile(sorted, 0.50),
                    percentile(sorted, 0.95),
                ),
            )
        }
    }

    private val samples = ArrayList<Double>()

    private companion object {
        const val TAG = "GlassCapture"

        /**
         * Fills the strip below the page's edge with a mirror of the page's
         * bottom rows, so the seam continues instead of stopping on a line.
         */
        fun mirrorBottom(bitmap: Bitmap, bandRows: Int, extensionRows: Int) {
            val width = bitmap.width
            val rows = extensionRows.coerceAtMost(bandRows)
            val pixels = IntArray(width * rows)
            bitmap.getPixels(pixels, 0, width, 0, bandRows - rows, width, rows)
            val mirrored = IntArray(width * rows)
            for (row in 0 until rows) {
                System.arraycopy(pixels, (rows - 1 - row) * width, mirrored, row * width, width)
            }
            bitmap.setPixels(mirrored, 0, width, 0, bandRows, width, rows)
        }
    }
}

/** Where the capture's top-left falls relative to an element's top-left: the
 *  offset that makes every surface sample its own slice of the page. */
internal fun backdropOffset(frame: Rect, element: Rect): Offset =
    Offset(frame.left - element.left, frame.top - element.top)

/** Where [GlassBackdrop.image] belongs on screen, including the mirrored strip
 *  below the page. */
internal fun glassBackdropFrame(view: WebView, extensionPx: Int): Rect {
    val location = IntArray(2)
    view.getLocationInWindow(location)
    return Rect(
        left = location[0].toFloat(),
        top = location[1].toFloat(),
        right = (location[0] + view.width).toFloat(),
        bottom = (location[1] + view.height + extensionPx).toFloat(),
    )
}

/**
 * Whether a band captured at [frame] is the page as the window shows it. A
 * page sliding in the pager sits outside the window, and a WebView that has not
 * been laid out at its new size after a turn is bigger than it: both would put
 * their pixels under the wrong part of the chrome.
 */
internal fun bandFrameFitsWindow(
    frame: Rect,
    viewWidth: Int,
    window: IntSize,
    extensionPx: Int,
): Boolean {
    if (viewWidth <= 0 || window.width <= 0 || window.height <= 0) return false
    if (frame.left < 0f || frame.top < 0f) return false
    if (frame.right > window.width + 1f) return false
    return frame.bottom - extensionPx <= window.height + 1f
}

/** The window forbids its own pixels being copied (FLAG_SECURE): no capture. */
internal fun WebView.hasSecureWindow(): Boolean =
    context.activity()?.window?.let { window ->
        window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    } == true

/**
 * Whether a capture is one flat colour or fully transparent: GPU-composited
 * content (WebGL, a video surface) comes back blank, and the chrome must fall
 * back to its tint rather than show it.
 */
internal fun captureIsBlank(pixels: IntArray): Boolean {
    if (pixels.isEmpty()) return true
    val first = pixels[0]
    if (first ushr 24 < 0x10) {
        return pixels.all { it ushr 24 < 0x10 }
    }
    return pixels.all { it == first }
}

/** p in [0, 1] over an ascending list. */
internal fun percentile(sorted: List<Double>, p: Double): Double {
    if (sorted.isEmpty()) return 0.0
    val index = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.lastIndex)
    return sorted[index]
}

/**
 * The rate limit for glass captures: at most one every [MinGapMs]. A pause
 * capture can follow an event capture closely, so this keeps two from landing
 * in the same few frames. It is a guard, not the scroll rate: the pump does
 * not capture mid-scroll at all (see [GlassCapturePump.onScroll]).
 */
internal class GlassRefresh(private val minGapMs: Long = MinGapMs) {
    private var lastMs = Long.MIN_VALUE / 2

    fun canCapture(nowMs: Long): Boolean = nowMs - lastMs >= minGapMs

    /** Marks this instant as captured, and says whether it was allowed. */
    fun take(nowMs: Long): Boolean {
        if (!canCapture(nowMs)) return false
        lastMs = nowMs
        return true
    }

    fun reset() {
        lastMs = Long.MIN_VALUE / 2
    }

    companion object {
        /** 15 fps: enough to follow a finger, few enough to stay off the frame. */
        const val MinGapMs = 66L
        /** The existing read-after-scroll pause, reused for the capture. */
        const val PauseMs = 250L
    }
}

/**
 * Drives [capture] from the page's scroll and load events: one capture on the
 * pause after a scroll, one on a load, a page switch or the menu opening, and
 * nothing at all while the bar is tucked away (the page is then the whole
 * screen and there is no glass to keep in sync). Mid-scroll refreshes are
 * deliberately skipped: see [onScroll].
 */
internal class GlassCapturePump(
    private val handler: Handler,
    private val refresh: GlassRefresh = GlassRefresh(),
    /** Told when the page is moving: the glass drops to its tint while it does. */
    private val onScrolling: (Boolean) -> Unit = {},
    private val capture: () -> Unit,
) {
    var barVisible: Boolean = false
        private set

    private var scrolling = false

    private val onPause = Runnable { endScroll() }

    fun setBarVisible(visible: Boolean) {
        barVisible = visible
        if (!visible) {
            handler.removeCallbacks(onPause)
            refresh.reset()
            if (scrolling) {
                scrolling = false
                onScrolling(false)
            }
        }
    }

    /**
     * A finger is moving the page. Capturing the band mid-scroll costs too much
     * main-thread time on the measured device (p95 well over 4 ms), so the
     * glass shows its tint and colour ramp instead; one capture is booked for
     * the pause, when the page is still again.
     */
    fun onScroll() {
        if (!barVisible) return
        if (!scrolling) {
            scrolling = true
            onScrolling(true)
        }
        handler.removeCallbacks(onPause)
        handler.postDelayed(onPause, GlassRefresh.PauseMs)
    }

    /** A load, a page switch, the menu opening or the bar coming back. */
    fun refreshNow() {
        handler.removeCallbacks(onPause)
        // An event capture is single, not a stream: no throttle, so a switch
        // or a finished load is never skipped because a scroll just captured.
        if (barVisible) capture()
    }

    private fun endScroll() {
        if (!scrolling) return
        scrolling = false
        onScrolling(false)
        if (barVisible && refresh.take(SystemClock.uptimeMillis())) capture()
    }

    fun dispose() {
        handler.removeCallbacks(onPause)
    }

    companion object {
        /** How many times a refresh retries while the page still has no band. */
        const val RETRIES = 10
        /** The gap between those retries: two seconds in all. */
        const val RETRY_MS = 200L
    }
}
