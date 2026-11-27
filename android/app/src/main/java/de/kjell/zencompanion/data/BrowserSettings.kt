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
    const val KEY_OPEN_INTO_SEARCH = "open_into_search"
    const val KEY_KEEP_ONLY_CHOSEN_PAGES = "keep_only_chosen_pages"
    const val KEY_KEPT_PAGE_LIFETIME = "kept_page_lifetime"
    const val KEY_FORCE_DARK = "force_dark"
    const val KEY_FORCE_DARK_SCHEDULE = "force_dark_schedule"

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

    /** Whether the app opens into a new search tab; off when never chosen. */
    fun getOpenIntoSearch(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_OPEN_INTO_SEARCH, false)

    fun setOpenIntoSearch(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_OPEN_INTO_SEARCH, enabled)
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
