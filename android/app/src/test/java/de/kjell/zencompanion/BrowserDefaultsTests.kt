package de.kjell.zencompanion

import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.ui.browser.BrowserDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDefaultsTests {

    @Test
    fun theStoredPercentIsThePageZoom() {
        assertEquals(1f, BrowserDefaults.pageZoom(100), 0.0001f)
        assertEquals(0.5f, BrowserDefaults.pageZoom(50), 0.0001f)
        assertEquals(2f, BrowserDefaults.pageZoom(200), 0.0001f)
        // Every level the picker offers, including the ones off the menu's steps.
        assertEquals(0.75f, BrowserDefaults.pageZoom(75), 0.0001f)
        assertEquals(0.85f, BrowserDefaults.pageZoom(85), 0.0001f)
        assertEquals(1.15f, BrowserDefaults.pageZoom(115), 0.0001f)
        assertEquals(1.25f, BrowserDefaults.pageZoom(125), 0.0001f)
        assertEquals(1.5f, BrowserDefaults.pageZoom(150), 0.0001f)
        assertEquals(1.75f, BrowserDefaults.pageZoom(175), 0.0001f)
    }

    @Test
    fun valuesOutsideThePickerAreHeldToItsRange() {
        assertEquals(0.5f, BrowserDefaults.pageZoom(10), 0.0001f)
        assertEquals(2f, BrowserDefaults.pageZoom(1000), 0.0001f)
    }

    @Test
    fun aPageStartsWithTheStoredDisplayChoices() {
        // The browser seeds itself from Settings, before any effect runs, so a
        // page made during the first composition already has these.
        val defaults = BrowserDefaults.pageDefaults(desktopSite = true, storedZoomPercent = 115)
        assertTrue(defaults.requestsDesktopSite)
        assertEquals(1.15f, defaults.pageZoom, 0.0001f)

        val plain = BrowserDefaults.pageDefaults(desktopSite = false, storedZoomPercent = 100)
        assertFalse(plain.requestsDesktopSite)
        assertEquals(1f, plain.pageZoom, 0.0001f)
    }

    @Test
    fun theZoomPickerOffersOneListOfLevels() {
        assertEquals(BrowserSettings.PAGE_ZOOM_LEVELS, BrowserDefaults.zoomLevels)
        assertEquals(9, BrowserDefaults.zoomLevels.size)
    }

    @Test
    fun aPageOpensAtItsOwnZoomNotTheSettingsLevel() {
        // A kept page comes back at the zoom it was left at...
        assertEquals(1.25f, BrowserDefaults.pageZoom(savedZoom = 1.25f, settingsZoom = 1.5f), 0.0001f)
        // ...even after the reader changed the global Page zoom meanwhile.
        assertEquals(1.25f, BrowserDefaults.pageZoom(savedZoom = 1.25f, settingsZoom = 1f), 0.0001f)
        // A page saved by a build that kept no zoom starts at the setting, as
        // a new page does.
        assertEquals(1.5f, BrowserDefaults.pageZoom(savedZoom = null, settingsZoom = 1.5f), 0.0001f)
        // Nothing a page cannot show: the menu's own range holds.
        assertEquals(0.5f, BrowserDefaults.pageZoom(savedZoom = 0.1f, settingsZoom = 1f), 0.0001f)
        assertEquals(2f, BrowserDefaults.pageZoom(savedZoom = 4f, settingsZoom = 1f), 0.0001f)
    }

    @Test
    fun aPageOpensAtItsOwnDesktopChoiceNotTheSettingsDefault() {
        // A kept page comes back mobile even though Settings now says desktop.
        assertFalse(BrowserDefaults.pageDesktop(savedDesktop = false, settingsDefault = true))
        // And one that chose desktop stays there with the default off.
        assertTrue(BrowserDefaults.pageDesktop(savedDesktop = true, settingsDefault = false))
        // A page saved by a build that kept no choice starts at the setting.
        assertTrue(BrowserDefaults.pageDesktop(savedDesktop = null, settingsDefault = true))
        assertFalse(BrowserDefaults.pageDesktop(savedDesktop = null, settingsDefault = false))
    }
}
