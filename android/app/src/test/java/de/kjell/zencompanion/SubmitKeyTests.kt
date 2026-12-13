package de.kjell.zencompanion

import androidx.compose.ui.input.key.Key
import de.kjell.zencompanion.ui.browser.submitOnEnter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A hardware keyboard's Enter stands in for the soft keyboard's Go, and one
 * press submits once.
 */
class SubmitKeyTests {
    @Test
    fun enterSubmits() {
        assertTrue(submitOnEnter(Key.Enter, keyDown = true))
        assertTrue(submitOnEnter(Key.NumPadEnter, keyDown = true))
    }

    @Test
    fun theReleaseDoesNotSubmit() {
        assertFalse(submitOnEnter(Key.Enter, keyDown = false))
        assertFalse(submitOnEnter(Key.NumPadEnter, keyDown = false))
    }

    @Test
    fun otherKeysDoNotSubmit() {
        assertFalse(submitOnEnter(Key.Spacebar, keyDown = true))
        assertFalse(submitOnEnter(Key.Escape, keyDown = true))
        assertFalse(submitOnEnter(Key.Backspace, keyDown = true))
        assertFalse(submitOnEnter(Key.Unknown, keyDown = true))
    }
}
