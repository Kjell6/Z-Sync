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
 * Whether tapping a tab opens the URL in the system default browser
 * instead of the in-app mini-browser, plus the essentials grid columns and
 * the pinned/normal save kind.
 */
object BrowserSettings {
    const val PREFS_NAME = "zen_prefs"
    const val KEY_ALWAYS_OPEN_EXTERNALLY = "always_open_links_externally"
    const val KEY_ESSENTIALS_COLUMNS = "essentials_columns"
    const val KEY_SAVE_KIND = "save_tab_kind"
    const val KEY_LAUNCH_DESTINATION = "launch_destination"
    const val KEY_SPACES_FULL_SCREEN = "spaces_full_screen"

    /** Where the earlier "open into search" switch left its answer; read, never written. */
    private const val KEY_LEGACY_OPEN_INTO_SEARCH = "open_into_search"
    const val KEY_KEEP_ONLY_CHOSEN_PAGES = "keep_only_chosen_pages"
    const val KEY_PEEK_SPACE_TABS = "peek_space_tabs"
    const val KEY_KEPT_PAGE_LIFETIME = "kept_page_lifetime"
    const val KEY_FORCE_DARK = "force_dark"
    const val KEY_FORCE_DARK_SCHEDULE = "force_dark_schedule"
    const val KEY_ASK_BEFORE_APPS = "ask_before_opening_apps"
    const val KEY_MINIMAL_MODE = "browser_minimal_mode"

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
     * Whether the browser shows only its lower bar, with back, forward,
     * reload and the address in the page menu. Off when never chosen.
     */
    fun minimalMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_MINIMAL_MODE, false)

    fun setMinimalMode(context: Context, minimal: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MINIMAL_MODE, minimal)
            .apply()
    }

    fun get(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ALWAYS_OPEN_EXTERNALLY, false)

    fun set(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ALWAYS_OPEN_EXTERNALLY, enabled)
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

    /** Whether only the pages the user keeps stay open; off when never chosen. */
    fun getKeepOnlyChosenPages(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_KEEP_ONLY_CHOSEN_PAGES, false)

    fun setKeepOnlyChosenPages(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_KEEP_ONLY_CHOSEN_PAGES, enabled)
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
