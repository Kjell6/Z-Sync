package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.MenuLargeTextFontScale
import de.kjell.zencompanion.ui.screens.menuAdaptsToLargeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The page menu's large-text switch, without a screen: up to the first scale
 * where a label and its control stop fitting on one line the menu keeps its
 * single-line rows, so the resting look does not move; from there it stacks
 * the control into the label's slot.
 */
class MenuLargeTextTests {
    @Test
    fun theDefaultSizeAndTheSmallerRungsKeepEveryRowOnOneLine() {
        listOf(0.85f, 1.0f, 1.15f).forEach { scale ->
            assertFalse("fontScale $scale", menuAdaptsToLargeText(scale))
        }
    }

    @Test
    fun theLargeRungsStackTheControls() {
        listOf(1.3f, 1.5f, 2.0f, 2.5f, 3.0f).forEach { scale ->
            assertTrue("fontScale $scale", menuAdaptsToLargeText(scale))
        }
    }

    @Test
    fun theSwitchSitsOnTheFirstLargeRung() {
        assertEquals(1.3f, MenuLargeTextFontScale)
        assertFalse(menuAdaptsToLargeText(MenuLargeTextFontScale - 0.01f))
        assertTrue(menuAdaptsToLargeText(MenuLargeTextFontScale))
    }
}
