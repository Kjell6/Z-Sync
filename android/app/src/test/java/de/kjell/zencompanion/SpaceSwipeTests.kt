package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.spaceSwipePosition
import de.kjell.zencompanion.ui.screens.swipeEssentialsAreDark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The swipe blend feeds both the space background and the Essentials' lift,
 * so these are the two rules that keep them on the same step.
 */
class SpaceSwipeTests {
    @Test
    fun positionAtRestStaysOnOneSpace() {
        val swipe = spaceSwipePosition(1f, 3)
        assertEquals(1, swipe.fromIndex)
        assertEquals(2, swipe.toIndex)
        assertEquals(0f, swipe.fraction, 0.0001f)
    }

    @Test
    fun positionBetweenSpacesBlendsThem() {
        val swipe = spaceSwipePosition(1.25f, 3)
        assertEquals(1, swipe.fromIndex)
        assertEquals(2, swipe.toIndex)
        assertEquals(0.25f, swipe.fraction, 0.0001f)
    }

    @Test
    fun lastSpaceHasNoNextNeighbour() {
        val swipe = spaceSwipePosition(2f, 3)
        assertEquals(2, swipe.fromIndex)
        assertEquals(2, swipe.toIndex)
        assertEquals(0f, swipe.fraction, 0.0001f)
    }

    @Test
    fun positionIsClampedToTheSpaces() {
        assertEquals(0f, spaceSwipePosition(-0.4f, 3).fraction, 0.0001f)
        assertEquals(0, spaceSwipePosition(-0.4f, 3).fromIndex)
        assertEquals(2, spaceSwipePosition(2.6f, 3).fromIndex)
    }

    @Test
    fun noSpacesIsEmpty() {
        val swipe = spaceSwipePosition(0f, 0)
        assertEquals(0, swipe.fromIndex)
        assertEquals(0, swipe.toIndex)
        assertEquals(0f, swipe.fraction, 0.0001f)
    }

    @Test
    fun essentialsFlipWhereTheBackgroundCrosses() {
        // The backdrop is a straight blend of the two spaces, so its luminance
        // crosses at half a page: the tiles switch polarity on that fraction.
        assertTrue(swipeEssentialsAreDark(fromDark = true, toDark = false, fraction = 0.49f))
        assertFalse(swipeEssentialsAreDark(fromDark = true, toDark = false, fraction = 0.5f))
        assertFalse(swipeEssentialsAreDark(fromDark = false, toDark = true, fraction = 0.49f))
        assertTrue(swipeEssentialsAreDark(fromDark = false, toDark = true, fraction = 0.5f))
    }

    @Test
    fun samePolarityNeverFlips() {
        assertTrue(swipeEssentialsAreDark(fromDark = true, toDark = true, fraction = 0.99f))
        assertFalse(swipeEssentialsAreDark(fromDark = false, toDark = false, fraction = 0.99f))
    }
}
