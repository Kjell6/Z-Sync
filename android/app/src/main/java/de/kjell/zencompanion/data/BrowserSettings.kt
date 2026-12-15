package de.kjell.zencompanion.data

import android.content.Context

/**
 * How a tab captured by the share target or the mini browser is saved into
 * Zen: a pinned tab (default) or a normal (unpinned) tab.
 */
enum class SaveKind(val storageValue: String) {
    PINNED("pinned"),
    NORMAL("normal"),
    ;

    companion object {
        fun fromStorage(value: String?): SaveKind =
            entries.firstOrNull { it.storageValue == value } ?: PINNED
    }
}

/**
 * What a cold start of the app opens: a new search tab, the tab switcher
 * (default), the page that was on screen last, or the spaces.
 */
enum class LaunchDestination(val key: String) {
    SEARCH("search"),
    TABS("tabs"),
    LAST_TAB("last_tab"),
    SPACES("spaces"),
    ;

    companion object {
        fun fromStorage(value: String?): LaunchDestination =
            entries.firstOrNull { it.key == value } ?: TABS
    }
}

/**
 * How many essentials sit on one row of the start-page grid.
 *
 * A local layout preference stored under [BrowserSettings.KEY_ESSENTIALS_COLUMNS]
 * and edited in the settings sheet (Advanced).
 */
enum class EssentialsColumns(val storageValue: String) {
    /** Adaptive default: 1–4 items fill one row, 5–6 use three columns, 7+ use four. */
    AUTOMATIC("automatic"),
    ONE("1"),
    TWO("2"),
    THREE("3"),
    FOUR("4"),
    FIVE("5"),
    ;

    /**
     * Columns for a grid holding [count] essentials. A fixed choice is capped
     * at the item count so a short final row never leaves an empty column
     * behind — it stretches to fill the width instead. Never below one.
     */
    fun columnCountFor(count: Int): Int = when (this) {
        AUTOMATIC -> when {
            count <= 0 -> 1
            count <= 4 -> count
            count <= 6 -> 3
            else -> 4
        }
        ONE -> 1
        TWO -> count.coerceIn(1, 2)
        THREE -> count.coerceIn(1, 3)
        FOUR -> count.coerceIn(1, 4)
        FIVE -> count.coerceIn(1, 5)
    }

    companion object {
        fun fromStorage(value: String?): EssentialsColumns =
            entries.firstOrNull { it.storageValue == value } ?: AUTOMATIC
    }
}

/**
 * When "Force dark mode" applies to a page in the mini browser: always (the
 * default), or only while the device itself is in dark mode.
 */
enum class ForceDarkSchedule(val storageValue: String) {
    ALWAYS("always"),
    WHEN_DEVICE_DARK("device_dark"),
    ;

    companion object {
        fun fromStorage(value: String?): ForceDarkSchedule =
            entries.firstOrNull { it.storageValue == value } ?: ALWAYS
    }
}

/**
 * How much browser chrome the mini browser shows: both bars (the default) or
 * only the lower dock.
 */
enum class BrowserControlsMode(val storageValue: String) {
    STANDARD("standard"),
    MINIMAL("minimal"),
    ;

    companion object {
        fun fromStorage(value: String?): BrowserControlsMode =
            entries.firstOrNull { it.storageValue == value } ?: STANDARD
    }
}

/** How open tabs are arranged in the tab switcher: app switcher (default) or grid. */
enum class TabLayout(val storageValue: String) {
    APP_SWITCHER("app_switcher"),
    GRID("grid"),
    ;

    companion object {
        fun fromStorage(value: String?): TabLayout =
            entries.firstOrNull { it.storageValue == value } ?: APP_SWITCHER
    }
}

/**
 * Whether tapping a tab opens the URL in the system default browser
 * instead of the in-app mini-browser, plus the essentials grid columns and
 * the pinned/normal save kind.
 */
object BrowserSettings {
    const val PREFS_NAME = "zen_prefs"

    /** The page zoom levels the picker offers, in percent: the one list of them. */
    val PAGE_ZOOM_LEVELS = listOf(50, 75, 85, 100, 115, 125, 150, 175, 200)

    /** 100%: the zoom before anything was chosen, and of a stray stored level. */
    const val DEFAULT_PAGE_ZOOM = 100

    /** Where the earlier global "open tabs in default browser" left its answer; read, never written. */
    private const val KEY_LEGACY_ALWAYS_OPEN_EXTERNALLY = "always_open_links_externally"
    const val KEY_OPEN_SPACE_LINKS_EXTERNALLY = "open_space_links_externally"
    const val KEY_ESSENTIALS_COLUMNS = "essentials_columns"
    const val KEY_SAVE_KIND = "save_tab_kind"
    /** The single source choice before the two switches; read only to seed them. */
    const val KEY_BOOKMARKS_SOURCE = "bookmarks_source"
    const val KEY_BOOKMARKS_CUSTOM_ENABLED = "bookmarksCustomEnabled"
    const val KEY_BOOKMARKS_ZEN_ENABLED = "bookmarksZenEnabled"
    const val KEY_BOOKMARKS_ZEN_TOOLBAR_ONLY = "bookmarksZenToolbarOnly"
    const val KEY_BOOKMARKS_LAST_DESTINATION = "bookmarksLastDestination"
    /** The share sheet's last save: a bookmark opened the next share there. */
    const val KEY_SHARE_LAST_WAS_BOOKMARK = "share_last_was_bookmark"
    const val KEY_LAUNCH_DESTINATION = "launch_destination"
    const val KEY_SPACES_FULL_SCREEN = "spaces_full_screen"

    /** Where the earlier "open into search" switch left its answer; read, never written. */
    private const val KEY_LEGACY_OPEN_INTO_SEARCH = "open_into_search"
    const val KEY_PEEK_SPACE_TABS = "peek_space_tabs"
    const val KEY_LOCK_PRIVATE_TABS = "lock_private_tabs"
    const val KEY_UNLOCK_PRIVATE_TABS_MANUALLY = "unlock_private_tabs_manually"
    const val KEY_KEPT_PAGE_LIFETIME = "kept_page_lifetime"
    const val KEY_FORCE_DARK = "force_dark"
    const val KEY_FORCE_DARK_SCHEDULE = "force_dark_schedule"
    const val KEY_ASK_BEFORE_APPS = "ask_before_opening_apps"
    const val KEY_HTTPS_ONLY = "https_only"
    const val KEY_BROWSER_CONTROLS_MODE = "browser_controls_mode"
    const val KEY_TAB_LAYOUT = "tab_layout"
    const val KEY_PAGE_ZOOM = "page_zoom"
    const val KEY_REQUEST_DESKTOP_SITE = "request_desktop_site"
    const val KEY_LINK_PREVIEWS = "link_previews"
    const val KEY_BROWSER_PASSKEYS = "browser_passkeys"

    /** Where the earlier minimal-mode switch left its answer; read, never written. */
    private const val KEY_LEGACY_MINIMAL_MODE = "browser_minimal_mode"

    /**
     * Whether a tapped link asks before it opens another app. Off (the
     * default) opens the app at once, as Safari and Chrome do.
     */
    fun askBeforeOpeningApps(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ASK_BEFORE_APPS, false)

    fun setAskBeforeOpeningApps(context: Context, ask: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ASK_BEFORE_APPS, ask)
            .apply()
    }

    /**
     * HTTPS-only mode: a page on `http://` is loaded over `https://` instead,
     * and a site with no HTTPS is only opened after the reader says so. Off
     * by default.
     */
    fun httpsOnly(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HTTPS_ONLY, false)

    fun setHttpsOnly(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HTTPS_ONLY, on)
            .apply()
    }

    /**
     * How much chrome the browser shows. A stored choice wins; before the
     * enum, the old minimal-mode switch on meant [BrowserControlsMode.MINIMAL].
     */
    fun getControlsMode(context: Context): BrowserControlsMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_BROWSER_CONTROLS_MODE, null)?.let {
            return BrowserControlsMode.fromStorage(it)
        }
        return if (prefs.getBoolean(KEY_LEGACY_MINIMAL_MODE, false)) {
            BrowserControlsMode.MINIMAL
        } else {
            BrowserControlsMode.STANDARD
        }
    }

    fun setControlsMode(context: Context, mode: BrowserControlsMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BROWSER_CONTROLS_MODE, mode.storageValue)
            .apply()
    }

    /** How open tabs are arranged; the app switcher when never chosen. */
    fun getTabLayout(context: Context): TabLayout =
        TabLayout.fromStorage(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_TAB_LAYOUT, null),
        )

    fun setTabLayout(context: Context, layout: TabLayout) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TAB_LAYOUT, layout.storageValue)
            .apply()
    }

    /** Global page zoom in percent; 100 when never chosen. */
    fun getPageZoom(context: Context): Int =
        pageZoomFromStorage(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_PAGE_ZOOM, DEFAULT_PAGE_ZOOM),
        )

    /**
     * The zoom a stored percent means: one of the picker's [PAGE_ZOOM_LEVELS],
     * or 100% when the stored value is no level the picker still offers.
     */
    fun pageZoomFromStorage(stored: Int?): Int =
        stored?.takeIf { it in PAGE_ZOOM_LEVELS } ?: DEFAULT_PAGE_ZOOM

    fun setPageZoom(context: Context, zoom: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_PAGE_ZOOM, zoom)
            .apply()
    }

    /** Whether pages load the desktop version of a site; off when never chosen. */
    fun getRequestDesktopSite(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_REQUEST_DESKTOP_SITE, false)

    fun setRequestDesktopSite(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_REQUEST_DESKTOP_SITE, enabled)
            .apply()
    }

    /** Whether a long-press shows a link preview; on when never chosen. */
    fun getLinkPreviews(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LINK_PREVIEWS, true)

    fun setLinkPreviews(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LINK_PREVIEWS, enabled)
            .apply()
    }

    /**
     * Whether pages may use passkeys through the phone's password manager; off
     * when never chosen. Read when a page's WebView is created, so a change
     * reaches pages opened afterwards.
     */
    fun getBrowserPasskeys(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BROWSER_PASSKEYS, false)

    fun setBrowserPasskeys(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BROWSER_PASSKEYS, enabled)
            .apply()
    }

    /**
     * Whether links opened from the synced spaces drawer leave Tara Browser. Before
     * this scoped option, a global switch carried the same answer; its value is
     * read until the new one is stored, so nobody loses the behaviour.
     */
    fun getOpenSpaceLinksExternally(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_OPEN_SPACE_LINKS_EXTERNALLY)) {
            return prefs.getBoolean(KEY_OPEN_SPACE_LINKS_EXTERNALLY, false)
        }
        return prefs.getBoolean(KEY_LEGACY_ALWAYS_OPEN_EXTERNALLY, false)
    }

    fun setOpenSpaceLinksExternally(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_OPEN_SPACE_LINKS_EXTERNALLY, enabled)
            .apply()
    }

    /** How many essentials share a grid row; adaptive when never chosen. */
    fun getEssentialsColumns(context: Context): EssentialsColumns =
        EssentialsColumns.fromStorage(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ESSENTIALS_COLUMNS, null),
        )

    fun setEssentialsColumns(context: Context, columns: EssentialsColumns) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ESSENTIALS_COLUMNS, columns.storageValue)
            .apply()
    }

    /** How shared/mini-browser tabs are saved; pinned when never chosen. */
    fun getSaveKind(context: Context): SaveKind =
        SaveKind.fromStorage(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SAVE_KIND, null),
        )

    fun setSaveKind(context: Context, kind: SaveKind) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SAVE_KIND, kind.storageValue)
            .apply()
    }

    /**
     * The two bookmark source switches: Custom on and Zen off by default; a
     * phone that used the old single choice keeps what it had.
     */
    fun getBookmarkSourceSwitches(context: Context): BookmarkSourceSwitches {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return BookmarkSourceSwitches.resolve(
            storedCustom = if (prefs.contains(KEY_BOOKMARKS_CUSTOM_ENABLED)) {
                prefs.getBoolean(KEY_BOOKMARKS_CUSTOM_ENABLED, true)
            } else {
                null
            },
            storedZen = if (prefs.contains(KEY_BOOKMARKS_ZEN_ENABLED)) {
                prefs.getBoolean(KEY_BOOKMARKS_ZEN_ENABLED, false)
            } else {
                null
            },
            legacySource = prefs.getString(KEY_BOOKMARKS_SOURCE, null),
        )
    }

    /**
     * Turns one source on or off. The other switch is written too, from its
     * current (possibly migrated) value, so a later read never falls back to
     * the legacy choice for it.
     */
    fun setBookmarkSourceEnabled(context: Context, source: BookmarksSource, enabled: Boolean) {
        val current = getBookmarkSourceSwitches(context)
        val next = when (source) {
            BookmarksSource.LOCAL -> current.copy(customEnabled = enabled)
            BookmarksSource.ZEN -> current.copy(zenEnabled = enabled)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BOOKMARKS_CUSTOM_ENABLED, next.customEnabled)
            .putBoolean(KEY_BOOKMARKS_ZEN_ENABLED, next.zenEnabled)
            .apply()
    }

    /** The Zen page shows only the Bookmarks Toolbar's contents. Off by default. */
    fun getBookmarksZenToolbarOnly(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BOOKMARKS_ZEN_TOOLBAR_ONLY, false)

    fun setBookmarksZenToolbarOnly(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BOOKMARKS_ZEN_TOOLBAR_ONLY, enabled)
            .apply()
    }

    /** The last place a bookmark was saved to, as stored; null when never. */
    fun getBookmarksLastDestination(context: Context): BookmarkDestination? =
        BookmarkDestination.fromStorage(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_BOOKMARKS_LAST_DESTINATION, null),
        )

    /** Whether the last share was saved as a bookmark; false when never chosen. */
    fun getShareLastWasBookmark(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHARE_LAST_WAS_BOOKMARK, false)

    fun setShareLastWasBookmark(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHARE_LAST_WAS_BOOKMARK, value)
            .apply()
    }

    fun setBookmarksLastDestination(context: Context, destination: BookmarkDestination) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BOOKMARKS_LAST_DESTINATION, destination.storageValue)
            .apply()
    }

    /**
     * What the app opens on a cold start; tabs when never chosen. An earlier
     * version's "open into search" switch is read as [LaunchDestination.SEARCH]
     * until the new choice is stored.
     */
    fun getLaunchDestination(context: Context): LaunchDestination {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_LAUNCH_DESTINATION, null)?.let {
            return LaunchDestination.fromStorage(it)
        }
        return if (prefs.getBoolean(KEY_LEGACY_OPEN_INTO_SEARCH, false)) {
            LaunchDestination.SEARCH
        } else {
            LaunchDestination.TABS
        }
    }

    fun setLaunchDestination(context: Context, destination: LaunchDestination) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAUNCH_DESTINATION, destination.key)
            .apply()
    }

    /**
     * Whether the spaces open over the whole width, the browser card moved
     * fully aside; off when never chosen, where a strip of it stays.
     */
    fun getSpacesFullScreen(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SPACES_FULL_SCREEN, false)

    fun setSpacesFullScreen(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SPACES_FULL_SCREEN, enabled)
            .apply()
    }

    /** Whether a tab tapped in a space floats over the spaces as a preview; off when never chosen. */
    fun getPeekSpaceTabs(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PEEK_SPACE_TABS, false)

    fun setPeekSpaceTabs(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PEEK_SPACE_TABS, enabled)
            .apply()
    }

    /** Private tabs open only after biometrics or the screen lock. Off by default. */
    fun getLockPrivateTabs(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_LOCK_PRIVATE_TABS, false)

    fun getUnlockPrivateTabsManually(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_UNLOCK_PRIVATE_TABS_MANUALLY, false)

    fun setUnlockPrivateTabsManually(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_UNLOCK_PRIVATE_TABS_MANUALLY, on)
            .apply()
    }

    fun setLockPrivateTabs(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_LOCK_PRIVATE_TABS, enabled)
            .apply()
    }

    /** How long an unused page stays; a month when never chosen. */
    fun getKeptPageLifetime(context: Context): KeptPageLifetime =
        KeptPageLifetime.fromStorage(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_KEPT_PAGE_LIFETIME, null),
        )

    fun setKeptPageLifetime(context: Context, lifetime: KeptPageLifetime) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_KEPT_PAGE_LIFETIME, lifetime.storageValue)
            .apply()
    }

    /** Whether pages are darkened through Dark Reader; off when never chosen. */
    fun getForceDark(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_FORCE_DARK, false)

    fun setForceDark(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FORCE_DARK, enabled)
            .apply()
    }

    /** When the forcing applies; always when never chosen. */
    fun getForceDarkSchedule(context: Context): ForceDarkSchedule =
        ForceDarkSchedule.fromStorage(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_FORCE_DARK_SCHEDULE, null),
        )

    fun setForceDarkSchedule(context: Context, schedule: ForceDarkSchedule) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FORCE_DARK_SCHEDULE, schedule.storageValue)
            .apply()
    }
}
