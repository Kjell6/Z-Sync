package de.kjell.zencompanion

import de.kjell.zencompanion.ui.browser.pictureIsFlat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A picture that came out one colour is the page not drawn yet, not the page:
 * it must never take the place of a good picture when the screen turns.
 */
class PictureBlankTests {
    private val white = 0xFFFFFFFF.toInt()

    @Test
    fun oneColourOverAllOfItIsBlank() {
        assertTrue(pictureIsFlat(IntArray(720) { white }, white))
    }

    @Test
    fun onePixelOfContentIsNotBlank() {
        val pixels = IntArray(720) { white }
        pixels[400] = 0xFF000000.toInt()
        assertFalse(pictureIsFlat(pixels, white))
    }

    @Test
    fun aFullyColouredPageIsNotBlank() {
        assertFalse(pictureIsFlat(IntArray(720) { 0xFF123456.toInt() }, white))
    }
}
