package de.kjell.zencompanion

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.ui.AndroidPreferencesRepository
import de.kjell.zencompanion.ui.PreferencesState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Show spaces full screen": off when never chosen, so the strip of browser
 * stays, and the choice survives a restart once it is made.
 */
class SpacesFullScreenTests {
    private val context = SpacesFullScreenPrefsContext()

    @Test
    fun offWhenNeverChosen() {
        assertFalse(PreferencesState().spacesFullScreen)
        assertFalse(repository().load().spacesFullScreen)
    }

    @Test
    fun theChoicePersists() {
        repository().setSpacesFullScreen(true)

        assertTrue(context.prefs.getBoolean("spaces_full_screen", false))
        assertTrue(repository().load().spacesFullScreen)

        repository().setSpacesFullScreen(false)

        assertFalse(context.prefs.getBoolean("spaces_full_screen", true))
        assertFalse(repository().load().spacesFullScreen)
    }

    @Test
    fun theChoiceHasItsOwnKey() {
        repository().setSpacesFullScreen(true)

        assertEquals(setOf("spaces_full_screen"), context.prefs.getAll().keys)
    }

    private fun repository() = AndroidPreferencesRepository(context)
}

private class SpacesFullScreenPrefsContext : ContextWrapper(null) {
    private val values = mutableMapOf<String, Any>()
    val prefs: SharedPreferences = SpacesFullScreenPrefs(values)

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

private class SpacesFullScreenPrefs(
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

    override fun edit(): SharedPreferences.Editor = SpacesFullScreenPrefsEditor(values)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

private class SpacesFullScreenPrefsEditor(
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
