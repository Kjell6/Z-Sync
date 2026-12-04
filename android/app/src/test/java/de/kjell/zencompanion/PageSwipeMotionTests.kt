package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.PageSwipeMotion
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When a swipe on the address bar turns the page, without a gesture: the same
 * question iOS's `swipeGesture` asks (half the bar, or the predicted end past
 * it) from the finger's speed instead of a raw pixel-per-second threshold.
 */
class PageSwipeMotionTests {
    /** A 1000px page: a full swipe is 1000, half is 500. */
    private val span = 1000f

    @Test
    fun passingHalfTurnsThePage() {
        assertTrue(PageSwipeMotion.leaves(movedPx = -501f, velocityPx = 0f, spanPx = span))
        assertTrue(PageSwipeMotion.leaves(movedPx = 501f, velocityPx = 0f, spanPx = span))
        assertFalse(PageSwipeMotion.leaves(movedPx = -499f, velocityPx = 0f, spanPx = span))
    }

    @Test
    fun aFlickTurnsItBeforeTheHalfwayPoint() {
        // 300px of travel at 1200px/s projects another 600px: 900px, past half.
        assertTrue(PageSwipeMotion.leaves(movedPx = -300f, velocityPx = -1200f, spanPx = span))
    }

    @Test
    fun aSlowReleaseBeforeTheHalfwayPointGoesBack() {
        // 300px of travel at 200px/s projects only another 100px.
        assertFalse(PageSwipeMotion.leaves(movedPx = -300f, velocityPx = -200f, spanPx = span))
    }

    @Test
    fun aFlickTheOtherWayNeverTurnsThePage() {
        // Moved toward the next page, let go back toward the previous one.
        assertFalse(PageSwipeMotion.leaves(movedPx = -300f, velocityPx = 1500f, spanPx = span))
        // Moved toward the previous page, let go back toward the next one.
        assertFalse(PageSwipeMotion.leaves(movedPx = 300f, velocityPx = -1500f, spanPx = span))
    }

    @Test
    fun aPageWithNoSpanNeverTurns() {
        assertFalse(PageSwipeMotion.leaves(movedPx = -900f, velocityPx = -3000f, spanPx = 0f))
    }
}
