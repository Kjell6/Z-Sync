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
        assertEquals(0, pagerPageFor(selectedIndex = 0, showingBookmarks = true))
        assertEquals(1, pagerPageFor(selectedIndex = 0, showingBookmarks = false))
        assertEquals(3, pagerPageFor(selectedIndex = 2, showingBookmarks = false))
        // Bookmarks never move the space index: it stays where it was.
        assertEquals(0, pagerPageFor(selectedIndex = 7, showingBookmarks = true))
    }

    @Test
    fun pagerPagesMapBackToSpaces() {
        assertNull(pagerTarget(0))
        assertEquals(0, pagerTarget(1))
        assertEquals(2, pagerTarget(3))
    }

    @Test
    fun settledPageComparesPagesNotSpaces() {
        // On the bookmarks page, settling on the first space (page 1) selects
        // space 0; settling on page 0 again changes nothing.
        val bookmarksPage = pagerPageFor(selectedIndex = 0, showingBookmarks = true)
        assertTrue(shouldApplySettledPage(settledPage = 1, selectedPage = bookmarksPage, programmaticTarget = null))
        assertFalse(shouldApplySettledPage(settledPage = 0, selectedPage = bookmarksPage, programmaticTarget = null))
    }

    @Test
    fun backdropTreatsTheBookmarksPageAsNeutral() {
        // Page 0 has no space theme: index -1 reads as the app's own ground.
        val atBookmarks = spaceSwipePositionForPager(position = 0f, spacesCount = 3)
        assertEquals(-1, atBookmarks.fromIndex)
        assertEquals(0, atBookmarks.toIndex)
        assertEquals(0f, atBookmarks.fraction)

        // Half-way into the first space the first space's theme comes in.
        val halfWay = spaceSwipePositionForPager(position = 0.5f, spacesCount = 3)
        assertEquals(-1, halfWay.fromIndex)
        assertEquals(0, halfWay.toIndex)
        assertEquals(0.5f, halfWay.fraction)

        // Between spaces 2 and 3 the indices are the spaces themselves.
        val betweenLastTwo = spaceSwipePositionForPager(position = 2f, spacesCount = 3)
        assertEquals(1, betweenLastTwo.fromIndex)
        assertEquals(2, betweenLastTwo.toIndex)
        assertEquals(0f, betweenLastTwo.fraction)
    }
}
