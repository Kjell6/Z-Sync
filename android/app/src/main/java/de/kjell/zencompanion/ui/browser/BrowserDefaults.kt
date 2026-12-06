package de.kjell.zencompanion.ui.browser

import de.kjell.zencompanion.data.BrowserSettings

/**
 * The browser display choices stored in Settings, resolved into what a page
 * uses. Kept away from the settings sheet and the storage so both can change
 * without the browser knowing how they are written.
 */
object BrowserDefaults {
    /** The zoom picker offers whole percents from 50 to 200. */
    const val minZoomPercent = 50
    const val maxZoomPercent = 200

    /**
     * The levels the zoom picker offers, in percent: one list for Settings and
     * the pages, so a level added there is a level the browser reads.
     */
    val zoomLevels: List<Int> get() = BrowserSettings.PAGE_ZOOM_LEVELS

    /**
     * A page's zoom as a fraction of 1.0: 115% is 1.15 and stays 1.15, not
     * rounded to the per-page menu's 10% steps, so every level the picker
     * offers takes effect exactly as named. Anything outside the picker's
     * range is held to it.
     */
    fun pageZoom(percent: Int): Float =
        percent.coerceIn(minZoomPercent, maxZoomPercent) / 100f

    /** The display choices a page starts with, before the reader changes them. */
    data class PageDisplayDefaults(
        val requestsDesktopSite: Boolean,
        val pageZoom: Float,
    )

    /**
     * The Settings choices a page starts with. Read when the browser is made,
     * not only from the settings flow: a page can be created during the first
     * composition, before any effect has had a chance to run.
     */
    fun pageDefaults(desktopSite: Boolean, storedZoomPercent: Int): PageDisplayDefaults =
        PageDisplayDefaults(
            requestsDesktopSite = desktopSite,
            pageZoom = pageZoom(storedZoomPercent),
        )

    /**
     * The zoom a page opens at: its own when it has one, the Settings level for
     * a page that never had one. The global Page zoom starts a new page only —
     * it never retargets a page already open, and a kept page brings its own
     * zoom back with it after a restart.
     */
    fun pageZoom(savedZoom: Float?, settingsZoom: Float): Float =
        (savedZoom ?: settingsZoom).coerceIn(minZoomPercent / 100f, maxZoomPercent / 100f)

    /**
     * Whether a page opens in desktop mode: its own choice when it has one, the
     * Settings default for a page that never had one. The global "Request
     * desktop site" starts a new page only — it never flips a page already
     * open, and a kept page brings its own choice back after a restart.
     */
    fun pageDesktop(savedDesktop: Boolean?, settingsDefault: Boolean): Boolean =
        savedDesktop ?: settingsDefault
}
