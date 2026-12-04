package de.kjell.zencompanion

import de.kjell.zencompanion.ui.browser.pictureMatches
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which deck pictures belong to which card shape, without a view: this is what
 * keeps a page's picture in place when the screen turns while it is asleep and
 * cannot be drawn again.
 */
class PictureShapeTests {
    // The Pixel 8's numbers: a page pane 1080×1958 in portrait, 2400×696 in
    // landscape, captured at most 720 wide.
    private val portraitShot = 720f to 1305f
    private val landscapeShot = 720f to 208f

    @Test
    fun aPictureOfTheCardsShapeMatches() {
        assertTrue(pictureMatches(portraitShot.first, portraitShot.second, 742.5f, 1346.3f))
        assertTrue(pictureMatches(landscapeShot.first, landscapeShot.second, 1650f, 478.7f))
    }

    @Test
    fun aPictureOfTheOtherShapeDoesNotMatch() {
        assertFalse(pictureMatches(portraitShot.first, portraitShot.second, 1650f, 478.7f))
        assertFalse(pictureMatches(landscapeShot.first, landscapeShot.second, 742.5f, 1346.3f))
    }

    @Test
    fun aPictureWithNoAreaMatchesNothing() {
        assertFalse(pictureMatches(0f, 1305f, 742.5f, 1346.3f))
        assertFalse(pictureMatches(720f, 0f, 742.5f, 1346.3f))
        assertFalse(pictureMatches(720f, 1305f, 0f, 1346.3f))
        assertFalse(pictureMatches(720f, 1305f, 742.5f, 0f))
    }
}
