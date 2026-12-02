package de.kjell.zencompanion

import de.kjell.zencompanion.ui.motion.DragValue
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The finger's own value: a drag applies its position in the event that moved
 * it, so nothing can be queued out of order, and the bounds of a release are
 * never left.
 */
class DragValueTests {
    @Test
    fun aSnapIsThereAtOnce() {
        val value = DragValue(0f)
        value.snap(0.4f)
        assertEquals(0.4f, value.value, 0f)
    }

    @Test
    fun snapsApplyInTheOrderTheFingerMadeThem() {
        val value = DragValue(0f)
        // Two moves between frames: the last one is what the next frame draws.
        value.snap(0.2f)
        value.snap(0.7f)
        assertEquals(0.7f, value.value, 0f)
    }

    @Test
    fun aSnapStaysInBounds() {
        val drawer = DragValue(0f, min = 0f, max = 1f)
        drawer.snap(1.6f)
        assertEquals(1f, drawer.value, 0f)
        drawer.snap(-0.3f)
        assertEquals(0f, drawer.value, 0f)
    }

    @Test
    fun aBoundedValueStartsInBounds() {
        assertEquals(1f, DragValue(4f, min = 0f, max = 1f).value, 0f)
    }
}
