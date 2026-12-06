package de.kjell.zencompanion.ui.browser

import kotlin.math.abs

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
     * The zoom a page moves to when the global level changes from [previous]
     * to [next], or null when the page keeps its own. Only a page still sitting
     * on the old global level was following it; a page the reader zoomed from
     * its own menu has an override to keep.
     */
    fun pageZoomFollowing(previous: Float, next: Float, page: Float): Float? =
        if (abs(page - previous) <= 0.001f) next else null

    /**
     * The "Request desktop site" a page moves to when the global default
     * changes from [previous] to [next], or null when the page keeps its own:
     * same rule as [pageZoomFollowing], for a page the reader toggled on its
     * own.
     */
    fun desktopSiteFollowing(previous: Boolean, next: Boolean, page: Boolean): Boolean? =
        if (page == previous) next else null
}
