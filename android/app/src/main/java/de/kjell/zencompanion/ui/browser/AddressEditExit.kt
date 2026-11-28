package de.kjell.zencompanion.ui.browser

/**
 * What ending the address edit of a page does.
 *
 * A page that never had an address is only a new page: when its edit ends it
 * ends too, and the page that was on screen before it comes back. Without one,
 * the tab switcher is where the browser goes instead of leaving a blank tab
 * behind. A page that loaded something, or one the field was sending
 * somewhere, keeps its place.
 */
internal enum class AddressEditExit {
    KEEP_PAGE,
    REACTIVATE_PREVIOUS,
    SHOW_TAB_SWITCHER,
    ;

    companion object {
        fun of(submitted: Boolean, loaded: Boolean, previousExists: Boolean): AddressEditExit = when {
            // The load reports its address a moment after Go: a submitted
            // field is never a page to throw away.
            submitted || loaded -> KEEP_PAGE
            previousExists -> REACTIVATE_PREVIOUS
            else -> SHOW_TAB_SWITCHER
        }
    }
}
