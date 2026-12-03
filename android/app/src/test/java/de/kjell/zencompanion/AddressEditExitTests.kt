package de.kjell.zencompanion

import de.kjell.zencompanion.ui.browser.AddressEditClose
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

    /** An ended edit drops the keyboard before the page slides back. */
    @Test
    fun theKeyboardGoesDownBeforeThePageSlidesBack() {
        val events = mutableListOf<String>()

        AddressEditClose.run(
            hideKeyboard = { events += "hide" },
            then = { events += "close" },
        )

        assertEquals(listOf("hide", "close"), events)
    }
}
