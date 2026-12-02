package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.showsPageOnFirstFrame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A configuration change (a system theme flip, a font-size change) recreates
 * the activity. The browser is then composed again with its launch
 * destination's "overview first" request, while the saved overview state says
 * what was on screen. The first frame follows the saved state: a page wears
 * its chrome, and only a deck that is actually showing has none. Reading the
 * launch request instead left the page's chrome invisible after a theme flip.
 */
class MiniBrowserChromeRestoreTests {

    @Test
    fun aDeckLeftOpenShowsNoPageChrome() {
        assertFalse(showsPageOnFirstFrame(overviewShowing = true))
    }

    @Test
    fun aRecreatedActivityOnAPageShowsItsChrome() {
        assertTrue(showsPageOnFirstFrame(overviewShowing = false))
    }
}
