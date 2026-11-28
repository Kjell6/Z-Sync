package de.kjell.zencompanion

import de.kjell.zencompanion.ui.browser.AddressEditExit
import org.junit.Assert.assertEquals
import org.junit.Test

/** Ending a new page's address edit never leaves a blank tab behind. */
class AddressEditExitTests {
    @Test
    fun aNewPageLeftWithoutAnAddressGoesBackToThePageBefore() {
        assertEquals(
            AddressEditExit.REACTIVATE_PREVIOUS,
            AddressEditExit.of(submitted = false, loaded = false, previousExists = true),
        )
    }

    @Test
    fun aNewPageWithNoPageBeforeItShowsTheTabSwitcher() {
        assertEquals(
            AddressEditExit.SHOW_TAB_SWITCHER,
            AddressEditExit.of(submitted = false, loaded = false, previousExists = false),
        )
    }

    @Test
    fun aLoadedPageKeepsItsPlace() {
        assertEquals(
            AddressEditExit.KEEP_PAGE,
            AddressEditExit.of(submitted = false, loaded = true, previousExists = true),
        )
    }

    @Test
    fun aSubmittedAddressKeepsThePageBeforeTheLoadReportsIt() {
        assertEquals(
            AddressEditExit.KEEP_PAGE,
            AddressEditExit.of(submitted = true, loaded = false, previousExists = true),
        )
    }
}
