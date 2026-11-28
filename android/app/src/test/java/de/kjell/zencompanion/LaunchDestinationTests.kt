package de.kjell.zencompanion

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.data.LaunchDestination
import de.kjell.zencompanion.ui.AndroidPreferencesRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the app opens on a cold start: the stored choice, and an earlier
 * version's "open into search" switch read once as a search tab.
 */
class LaunchDestinationTests {
    private val context = LaunchPrefsContext()

    @Test
    fun storedValuesMapToTheirChoices() {
        LaunchDestination.entries.forEach { destination ->
            assertEquals(destination, LaunchDestination.fromStorage(destination.key))
        }
    }

    @Test
    fun tabsWhenNeverChosen() {
        assertEquals(LaunchDestination.TABS, LaunchDestination.fromStorage(null))
        assertEquals(LaunchDestination.TABS, LaunchDestination.fromStorage("elsewhere"))
        assertEquals(LaunchDestination.TABS, repository().load().launchDestination)
    }

    @Test
    fun theOldSearchSwitchReadsAsSearch() {
        context.prefs.edit().putBoolean("open_into_search", true).apply()

        assertEquals(LaunchDestination.SEARCH, repository().load().launchDestination)
    }

    @Test
    fun theOldSwitchOffReadsAsTabs() {
        context.prefs.edit().putBoolean("open_into_search", false).apply()

        assertEquals(LaunchDestination.TABS, repository().load().launchDestination)
    }

    @Test
    fun theNewChoiceWinsOverTheOldSwitch() {
        context.prefs.edit().putBoolean("open_into_search", true).apply()
        repository().setLaunchDestination(LaunchDestination.LAST_TAB)

        assertEquals(LaunchDestination.LAST_TAB, repository().load().launchDestination)
    }

    @Test
    fun everyChoicePersists() {
        val repository = repository()

        LaunchDestination.entries.forEach { destination ->
            repository.setLaunchDestination(destination)
            assertEquals(destination, repository().load().launchDestination)
            assertEquals(destination.key, context.prefs.getString("launch_destination", null))
        }
    }

    @Test
    fun theNewChoiceNoLongerWritesTheOldKey() {
        repository().setLaunchDestination(LaunchDestination.SPACES)

        assertTrue(context.prefs.contains("launch_destination"))
        assertFalse(context.prefs.contains("open_into_search"))
    }

    private fun repository() = AndroidPreferencesRepository(context)
}

private class LaunchPrefsContext : ContextWrapper(null) {
    private val values = mutableMapOf<String, Any>()
    val prefs: SharedPreferences = LaunchPrefs(values)

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

private class LaunchPrefs(
    private val values: MutableMap<String, Any>,
) : SharedPreferences {
    override fun getAll(): MutableMap<String, *> = values

    override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues

    override fun getInt(key: String?, defValue: Int): Int = defValue

    override fun getLong(key: String?, defValue: Long): Long = defValue

    override fun getFloat(key: String?, defValue: Float): Float = defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

    override fun contains(key: String?): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = LaunchPrefsEditor(values)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

private class LaunchPrefsEditor(
    private val values: MutableMap<String, Any>,
) : SharedPreferences.Editor {
    override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
        if (key != null && value != null) values[key] = value
    }

    override fun putStringSet(key: String?, defValues: MutableSet<String>?): SharedPreferences.Editor = this

    override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this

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
