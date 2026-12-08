package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.pagerPageFor
import de.kjell.zencompanion.ui.screens.pagerTarget
import de.kjell.zencompanion.ui.screens.shouldApplySettledPage
import de.kjell.zencompanion.ui.screens.spaceSwipePositionForPager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpacesPagerTests {
    @Test
    fun swipeSettleUpdatesSelection() {
        assertTrue(shouldApplySettledPage(settledPage = 1, selectedPage = 0, programmaticTarget = null))
    }

    @Test
    fun alreadySelectedSettleIsIgnored() {
        assertFalse(shouldApplySettledPage(settledPage = 2, selectedPage = 2, programmaticTarget = null))
    }

    @Test
    fun farJumpIgnoresOriginSettle() {
        // Tap space 3 while still visually on 0: pager may report settled 0
        // (failed/no-op animation or pre-jump). Must not revert selection.
        assertFalse(shouldApplySettledPage(settledPage = 0, selectedPage = 3, programmaticTarget = 3))
    }

    @Test
    fun farJumpIgnoresIntermediateSettle() {
        assertFalse(shouldApplySettledPage(settledPage = 1, selectedPage = 3, programmaticTarget = 3))
    }

    @Test
    fun farJumpAppliesOnceLanded() {
        assertFalse(
            shouldApplySettledPage(settledPage = 3, selectedPage = 3, programmaticTarget = 3),
        )
    }

    @Test
    fun userSwipeDuringIdleStillApplies() {
        assertTrue(shouldApplySettledPage(settledPage = 2, selectedPage = 0, programmaticTarget = null))
    }

    @Test
    fun bookmarksSitOnPageZeroBeforeTheFirstSpace() {
        assertEquals(0, pagerPageFor(selectedIndex = 0, bookmarksPage = 0, bookmarkPages = 1))
        assertEquals(1, pagerPageFor(selectedIndex = 0, bookmarksPage = null, bookmarkPages = 1))
        assertEquals(3, pagerPageFor(selectedIndex = 2, bookmarksPage = null, bookmarkPages = 1))
        // Bookmarks never move the space index: it stays where it was.
        assertEquals(0, pagerPageFor(selectedIndex = 7, bookmarksPage = 0, bookmarkPages = 1))
    }

    @Test
    fun twoBookmarkPagesComeBeforeTheSpacesInOrder() {
        assertEquals(0, pagerPageFor(selectedIndex = 0, bookmarksPage = 0, bookmarkPages = 2))
        assertEquals(1, pagerPageFor(selectedIndex = 0, bookmarksPage = 1, bookmarkPages = 2))
        assertEquals(2, pagerPageFor(selectedIndex = 0, bookmarksPage = null, bookmarkPages = 2))
        // A page past the last source (a source just turned off) clamps.
        assertEquals(1, pagerPageFor(selectedIndex = 0, bookmarksPage = 4, bookmarkPages = 2))
    }

    @Test
    fun noBookmarkPagesMeansSpacesStartAtZero() {
        assertEquals(0, pagerPageFor(selectedIndex = 0, bookmarksPage = null, bookmarkPages = 0))
        // A stale bookmarks page with no source left shows the space instead.
        assertEquals(2, pagerPageFor(selectedIndex = 2, bookmarksPage = 0, bookmarkPages = 0))
        assertEquals(0, pagerTarget(0, bookmarkPages = 0))
    }

    @Test
    fun pagerPagesMapBackToSpaces() {
        assertNull(pagerTarget(0, bookmarkPages = 1))
        assertEquals(0, pagerTarget(1, bookmarkPages = 1))
        assertEquals(2, pagerTarget(3, bookmarkPages = 1))
        assertNull(pagerTarget(1, bookmarkPages = 2))
        assertEquals(0, pagerTarget(2, bookmarkPages = 2))
    }

    @Test
    fun settledPageComparesPagesNotSpaces() {
        // On the bookmarks page, settling on the first space (page 1) selects
        // space 0; settling on page 0 again changes nothing.
        val bookmarksPage = pagerPageFor(selectedIndex = 0, bookmarksPage = 0, bookmarkPages = 1)
        assertTrue(shouldApplySettledPage(settledPage = 1, selectedPage = bookmarksPage, programmaticTarget = null))
        assertFalse(shouldApplySettledPage(settledPage = 0, selectedPage = bookmarksPage, programmaticTarget = null))
    }

    @Test
    fun backdropTreatsTheBookmarksPageAsNeutral() {
        // Page 0 has no space theme: index -1 reads as the app's own ground.
        val atBookmarks = spaceSwipePositionForPager(position = 0f, spacesCount = 3, bookmarkPages = 1)
        assertEquals(-1, atBookmarks.fromIndex)
        assertEquals(0, atBookmarks.toIndex)
        assertEquals(0f, atBookmarks.fraction)

        // Half-way into the first space the first space's theme comes in.
        val halfWay = spaceSwipePositionForPager(position = 0.5f, spacesCount = 3, bookmarkPages = 1)
        assertEquals(-1, halfWay.fromIndex)
        assertEquals(0, halfWay.toIndex)
        assertEquals(0.5f, halfWay.fraction)

        // Between spaces 2 and 3 the indices are the spaces themselves.
        val betweenLastTwo = spaceSwipePositionForPager(position = 2f, spacesCount = 3, bookmarkPages = 1)
        assertEquals(1, betweenLastTwo.fromIndex)
        assertEquals(2, betweenLastTwo.toIndex)
        assertEquals(0f, betweenLastTwo.fraction)

        // With two bookmark pages both read as neutral.
        val twoPages = spaceSwipePositionForPager(position = 1f, spacesCount = 3, bookmarkPages = 2)
        assertTrue(twoPages.fromIndex < 0)
    }
}
