package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.pageRequestedSince
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The drawer asks the browser for a page by counting requests. A cold start
 * that carries a link opens that page from an effect that runs before the
 * browser's collector, so the request was there before the collector read its
 * first value. Taken as the collector's own starting count, it looked like a
 * request the browser already knew, and the app stayed on the tab overview
 * instead of the page. The count read while the screen composes is the
 * baseline, which is what [pageRequestedSince] is told.
 */
class MiniBrowserPageRequestTests {

    @Test
    fun aRequestThatArrivedBeforeTheCollectorCounts() {
        assertTrue(pageRequestedSince(requests = 1, seen = 0))
    }

    @Test
    fun theCountAtCompositionIsTheBaseline() {
        assertFalse(pageRequestedSince(requests = 2, seen = 2))
    }

    @Test
    fun aLaterRequestCounts() {
        assertTrue(pageRequestedSince(requests = 3, seen = 2))
    }
}
