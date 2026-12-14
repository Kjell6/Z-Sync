package de.kjell.zencompanion

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.BrowserControlsMode
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.TabLayout
import de.kjell.zencompanion.ui.AndroidPreferencesRepository
import de.kjell.zencompanion.ui.PreferencesState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The preferences the Settings redesign adds: their defaults, their stored
 * values, and the migration of the old global "open tabs in default browser"
 * switch into the scoped spaces option.
 */
class SettingsStorageTests {
    private val context = SettingsStoragePrefsContext()

    @Test
    fun defaultsWhenNeverChosen() {
        val state = repository().load()

        assertEquals(BrowserControlsMode.STANDARD, state.controlsMode)
        assertEquals(TabLayout.APP_SWITCHER, state.tabLayout)
        assertEquals(100, state.pageZoom)
        assertFalse(state.requestDesktopSite)
        assertTrue(state.linkPreviews)
        assertFalse(state.openSpaceLinksExternally)
    }

    @Test
    fun newPreferencesPersist() {
        val repository = repository()
        repository.setTabLayout(TabLayout.GRID)
        repository.setPageZoom(150)
        repository.setRequestDesktopSite(true)
        repository.setLinkPreviews(false)
        repository.setOpenSpaceLinksExternally(true)

        val state = repository().load()
        assertEquals(TabLayout.GRID, state.tabLayout)
        assertEquals(150, state.pageZoom)
        assertTrue(state.requestDesktopSite)
        assertFalse(state.linkPreviews)
        assertTrue(state.openSpaceLinksExternally)
    }

    @Test
    fun bookmarkSwitchesDefaultToCustomOnZenOffAndPersist() {
        val fresh = repository().load()
        assertTrue(fresh.bookmarksCustomEnabled)
        assertFalse(fresh.bookmarksZenEnabled)

        repository().setBookmarkSourceEnabled(BookmarksSource.ZEN, true)
        repository().setBookmarkSourceEnabled(BookmarksSource.LOCAL, false)
        val both = repository().load()
        assertFalse(both.bookmarksCustomEnabled)
        assertTrue(both.bookmarksZenEnabled)

        repository().setBookmarkSourceEnabled(BookmarksSource.LOCAL, true)
        assertTrue(repository().load().bookmarksCustomEnabled)
        assertTrue(repository().load().bookmarksZenEnabled)
    }

    @Test
    fun aLegacyZenSourceMigratesToZenOnCustomOff() {
        context.prefs.edit().putString("bookmarks_source", "zen").apply()

        val state = repository().load()
        assertFalse(state.bookmarksCustomEnabled)
        assertTrue(state.bookmarksZenEnabled)
    }

    @Test
    fun aLegacyLocalOrUnknownSourceMigratesToCustomOn() {
        context.prefs.edit().putString("bookmarks_source", "local").apply()
        assertTrue(repository().load().bookmarksCustomEnabled)
        assertFalse(repository().load().bookmarksZenEnabled)

        context.prefs.edit().putString("bookmarks_source", "elsewhere").apply()
        assertTrue(repository().load().bookmarksCustomEnabled)
        assertFalse(repository().load().bookmarksZenEnabled)
    }

    @Test
    fun storedSwitchesWinOverTheLegacySource() {
        context.prefs.edit()
            .putString("bookmarks_source", "zen")
            .putBoolean("bookmarksCustomEnabled", true)
            .putBoolean("bookmarksZenEnabled", false)
            .apply()

        val state = repository().load()
        assertTrue(state.bookmarksCustomEnabled)
        assertFalse(state.bookmarksZenEnabled)
    }

    @Test
    fun aStoredZoomLevelThePickerNoLongerOffersReadsAsHundred() {
        context.prefs.edit().putInt("page_zoom", 110).apply()

        assertEquals(100, repository().load().pageZoom)
    }

    @Test
    fun oldGlobalExternalSwitchBecomesTheSpacesOption() {
        context.prefs.edit().putBoolean("always_open_links_externally", true).apply()

        assertTrue(repository().load().openSpaceLinksExternally)
    }

    @Test
    fun oldGlobalExternalSwitchOffLeavesTheSpacesOptionOff() {
        context.prefs.edit().putBoolean("always_open_links_externally", false).apply()

        assertFalse(repository().load().openSpaceLinksExternally)
    }

    @Test
    fun theStoredSpacesOptionWinsOverTheOldSwitch() {
        context.prefs.edit()
            .putBoolean("always_open_links_externally", true)
            .putBoolean("open_space_links_externally", false)
            .apply()

        assertFalse(repository().load().openSpaceLinksExternally)
    }

    @Test
    fun browserPasskeysAreOffUntilTurnedOn() {
        assertFalse(BrowserSettings.getBrowserPasskeys(context))

        BrowserSettings.setBrowserPasskeys(context, true)
        assertTrue(BrowserSettings.getBrowserPasskeys(context))

        BrowserSettings.setBrowserPasskeys(context, false)
        assertFalse(BrowserSettings.getBrowserPasskeys(context))
    }

    private fun repository() = AndroidPreferencesRepository(context)
}

private class SettingsStoragePrefsContext : ContextWrapper(null) {
    private val values = mutableMapOf<String, Any>()
    val prefs: SharedPreferences = SettingsStoragePrefs(values)

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

private class SettingsStoragePrefs(
    private val values: MutableMap<String, Any>,
) : SharedPreferences {
    override fun getAll(): MutableMap<String, *> = values

    override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues

    override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue

    override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

    override fun contains(key: String?): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = SettingsStoragePrefsEditor(values)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

private class SettingsStoragePrefsEditor(
    private val values: MutableMap<String, Any>,
) : SharedPreferences.Editor {
    override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
        if (key != null && value != null) values[key] = value
    }

    override fun putStringSet(key: String?, defValues: MutableSet<String>?): SharedPreferences.Editor = this

    override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
        if (key != null) values[key] = value
    }

    override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this

    override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this

    override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
        if (key != null) values[key] = value
    }

    override fun remove(key: String?): SharedPreferences.Editor = apply { values.remove(key) }

    override fun clear(): SharedPreferences.Editor = apply { values.clear() }

    override fun commit(): Boolean = true

    override fun apply() = Unit
}
