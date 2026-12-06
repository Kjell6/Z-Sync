package de.kjell.zencompanion

import de.kjell.zencompanion.ui.browser.BrowserDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun onlyAPageStillOnTheOldGlobalZoomFollowsTheNewOne() {
        // A page still on the previous global level was following it.
        assertEquals(1.5f, BrowserDefaults.pageZoomFollowing(1f, 1.5f, 1f))
        // A page the reader zoomed from its own menu keeps that zoom.
        assertNull(BrowserDefaults.pageZoomFollowing(1f, 1.5f, 0.5f))
        // The level is taken as it is, not snapped to the menu's steps.
        assertEquals(0.85f, BrowserDefaults.pageZoomFollowing(1f, 0.85f, 1f))
        // Nothing changes when the level did not: an activity recreated with
        // the same settings touches no page.
        assertEquals(1f, BrowserDefaults.pageZoomFollowing(1f, 1f, 1f))
        assertNull(BrowserDefaults.pageZoomFollowing(1f, 1f, 0.5f))
    }

    @Test
    fun onlyAPageStillOnTheOldDesktopDefaultFollowsTheNewOne() {
        assertEquals(true, BrowserDefaults.desktopSiteFollowing(false, true, false))
        assertNull(BrowserDefaults.desktopSiteFollowing(false, true, true))
        assertEquals(false, BrowserDefaults.desktopSiteFollowing(true, false, true))
        assertNull(BrowserDefaults.desktopSiteFollowing(true, false, false))
    }
}
