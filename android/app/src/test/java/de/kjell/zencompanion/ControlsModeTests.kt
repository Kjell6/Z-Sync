package de.kjell.zencompanion

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.data.BrowserControlsMode
import de.kjell.zencompanion.ui.AndroidPreferencesRepository
import de.kjell.zencompanion.ui.PreferencesState
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * "Controls": Standard when never chosen, Minimal after the old minimal-mode
 * switch was on, and the choice survives a restart once it is made.
 */
class ControlsModeTests {
    private val context = ControlsModePrefsContext()

    @Test
    fun standardWhenNeverChosen() {
        assertEquals(BrowserControlsMode.STANDARD, PreferencesState().controlsMode)
        assertEquals(BrowserControlsMode.STANDARD, repository().load().controlsMode)
    }

    @Test
    fun theChoicePersists() {
        repository().setControlsMode(BrowserControlsMode.MINIMAL)

        assertEquals("minimal", context.prefs.getString("browser_controls_mode", null))
        assertEquals(BrowserControlsMode.MINIMAL, repository().load().controlsMode)

        repository().setControlsMode(BrowserControlsMode.STANDARD)

        assertEquals("standard", context.prefs.getString("browser_controls_mode", null))
        assertEquals(BrowserControlsMode.STANDARD, repository().load().controlsMode)
    }

    @Test
    fun oldMinimalSwitchOnBecomesMinimal() {
        context.prefs.edit().putBoolean("browser_minimal_mode", true).apply()

        assertEquals(BrowserControlsMode.MINIMAL, repository().load().controlsMode)
    }

    @Test
    fun oldMinimalSwitchOffBecomesStandard() {
        context.prefs.edit().putBoolean("browser_minimal_mode", false).apply()

        assertEquals(BrowserControlsMode.STANDARD, repository().load().controlsMode)
    }

    private fun repository() = AndroidPreferencesRepository(context)
}

private class ControlsModePrefsContext : ContextWrapper(null) {
    private val values = mutableMapOf<String, Any>()
    val prefs: SharedPreferences = ControlsModePrefs(values)

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

private class ControlsModePrefs(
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

    override fun edit(): SharedPreferences.Editor = ControlsModePrefsEditor(values)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

private class ControlsModePrefsEditor(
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
