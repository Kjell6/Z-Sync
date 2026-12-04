package de.kjell.zencompanion

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import de.kjell.zencompanion.ui.browser.GlassRefresh
import de.kjell.zencompanion.ui.browser.backdropOffset
import de.kjell.zencompanion.ui.browser.bandFrameFitsWindow
import de.kjell.zencompanion.ui.browser.captureIsBlank
import de.kjell.zencompanion.ui.browser.percentile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The glass chrome's pure parts, without a screen or a WebView: where an
 * element samples the captured band, how often a capture may run, and when a
 * capture is blank enough to fall back to the tint.
 */
class GlassChromeTests {

    @Test
    fun anElementSamplesTheCaptureWhereItSitsOnScreen() {
        // The page band starts at y=100; the dock sits at y=300, so the image
        // is drawn 200 px above the dock's top to land under it.
        val frame = Rect(left = 10f, top = 100f, right = 1010f, bottom = 2400f)
        val dock = Rect(left = 0f, top = 300f, right = 1080f, bottom = 500f)
        assertEquals(Offset(10f, -200f), backdropOffset(frame, dock))
    }

    @Test
    fun anElementHigherUpTheBandGetsANegativeTopOffset() {
        val frame = Rect(left = 0f, top = 100f, right = 100f, bottom = 400f)
        val menu = Rect(left = 0f, top = 150f, right = 100f, bottom = 300f)
        assertEquals(Offset(0f, -50f), backdropOffset(frame, menu))
    }

    @Test
    fun capturesAreThrottledToAboutFifteenFramesASecond() {
        val refresh = GlassRefresh()
        assertTrue(refresh.take(1_000))
        assertFalse(refresh.canCapture(1_020))
        assertFalse(refresh.take(1_065))
        assertTrue(refresh.take(1_066))
        // A long idle gap never blocks the next capture.
        assertTrue(refresh.canCapture(9_000))
    }

    @Test
    fun thePauseCaptureReusesTheScrollDebounce() {
        assertEquals(250L, GlassRefresh.PauseMs)
        assertEquals(66L, GlassRefresh.MinGapMs)
    }

    @Test
    fun aTransparentCaptureIsBlank() {
        assertTrue(captureIsBlank(intArrayOf(0x00000000, 0x00000000, 0x00000000)))
        assertTrue(captureIsBlank(IntArray(0)))
    }

    @Test
    fun aFlatCaptureIsBlank() {
        // A WebGL or video surface comes back one colour, usually filled with
        // the page's theme colour by the capture itself.
        assertTrue(captureIsBlank(IntArray(64) { 0xFFFFFFFF.toInt() }))
        assertTrue(captureIsBlank(IntArray(64) { 0xFF1A1D1B.toInt() }))
    }

    @Test
    fun anyRealContentIsNotBlank() {
        val pixels = IntArray(16) { 0xFFFFFFFF.toInt() }
        pixels[7] = 0xFF3366CC.toInt()
        assertFalse(captureIsBlank(pixels))
        // A translucent capture that still shows colour is real content.
        assertFalse(captureIsBlank(intArrayOf(0x80FFFFFF.toInt(), 0x00000000, 0x80FFFFFF.toInt())))
    }

    @Test
    fun aBandIsOnlyUsedWhenTheWindowShowsThePageThere() {
        val window = IntSize(1080, 2400)
        val extension = 250
        // The page fills the window: the captured band belongs behind the chrome.
        assertTrue(
            bandFrameFitsWindow(
                frame = Rect(0f, 132f, 1080f, 2400f + extension),
                viewWidth = 1080,
                window = window,
                extensionPx = extension,
            ),
        )
        // A page sliding in the pager is outside the window, so its band would
        // land where the page is not.
        assertFalse(
            bandFrameFitsWindow(
                frame = Rect(-1111f, 132f, -31f, 2400f + extension),
                viewWidth = 1080,
                window = window,
                extensionPx = extension,
            ),
        )
        // A WebView still laid out at the old landscape size cannot cover the
        // portrait window; its band is stale, not a capture of this page.
        assertFalse(
            bandFrameFitsWindow(
                frame = Rect(0f, 0f, 2400f, 1080f + extension),
                viewWidth = 2400,
                window = window,
                extensionPx = extension,
            ),
        )
        assertFalse(
            bandFrameFitsWindow(
                frame = Rect(0f, 132f, 1080f, 2600f + extension),
                viewWidth = 1080,
                window = window,
                extensionPx = extension,
            ),
        )
        // Nothing measured yet: no band.
        assertFalse(
            bandFrameFitsWindow(
                frame = Rect(0f, 0f, 0f, 0f),
                viewWidth = 0,
                window = IntSize.Zero,
                extensionPx = extension,
            ),
        )
    }

    @Test
    fun percentilesPickTheExpectedRung() {
        val sorted = (1..100).map { it.toDouble() }
        assertEquals(51.0, percentile(sorted, 0.50), 0.0)
        assertEquals(95.0, percentile(sorted, 0.95), 0.0)
        assertEquals(0.0, percentile(emptyList(), 0.95), 0.0)
    }
}
