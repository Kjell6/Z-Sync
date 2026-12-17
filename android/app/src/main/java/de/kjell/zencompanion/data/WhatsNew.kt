package de.kjell.zencompanion.data

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.ui.graphics.vector.ImageVector
import de.kjell.zencompanion.R

/** One change in the What's New sheet: a symbol, its name and one line. */
class WhatsNewItem(val icon: ImageVector, @StringRes val title: Int, @StringRes val detail: Int)

/**
 * The notes on the What's New sheet, replaced as a whole for a release that
 * has something to show. [VERSION] is the store release they belong to, not
 * the running build.
 */
object WhatsNewRelease {
    const val VERSION = "2.1"

    /** This release's notes on GitHub, every change and fix. */
    const val changelogURL = "https://github.com/Kjell6/Tara-Browser/releases/tag/v$VERSION"

    val items: List<WhatsNewItem>
        get() = listOf(
            WhatsNewItem(Icons.Outlined.Widgets, R.string.whats_new_widgets, R.string.whats_new_widgets_detail),
            WhatsNewItem(Icons.Outlined.Lock, R.string.whats_new_private_lock, R.string.whats_new_private_lock_detail),
            WhatsNewItem(Icons.Outlined.AddToHomeScreen, R.string.whats_new_home_screen, R.string.whats_new_home_screen_detail),
            WhatsNewItem(Icons.Outlined.VerifiedUser, R.string.whats_new_https, R.string.whats_new_https_detail),
        )
}

/**
 * Whether the notes of [release] still have to be shown: once, when the app
 * has reached their release, and only to readers of an earlier version, since
 * to a fresh install nothing is new. While the onboarding is due it comes
 * first, and counts as the notes.
 */
internal fun shouldPresentWhatsNew(
    currentVersion: String,
    firstLaunchVersion: String?,
    onboardingCompleted: Boolean,
    shownVersion: String?,
    release: String = WhatsNewRelease.VERSION,
): Boolean = when {
    isVersionBefore(currentVersion, release) -> false
    !onboardingCompleted || firstLaunchVersion == null -> false
    firstLaunchVersion != UPDATED_FROM_EARLIER_VERSION && !isVersionBefore(firstLaunchVersion, release) -> false
    else -> shownVersion == null || isVersionBefore(shownVersion, release)
}

private fun isVersionBefore(version: String, other: String): Boolean {
    fun parts(value: String) = value.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val left = parts(version)
    val right = parts(other)
    for (i in 0 until maxOf(left.size, right.size)) {
        val difference = left.getOrElse(i) { 0 } - right.getOrElse(i) { 0 }
        if (difference != 0) return difference < 0
    }
    return false
}

/** Remembers the release whose notes were shown; kept next to the first-launch record. */
class WhatsNewStore(context: Context, private val currentVersion: String) {
    private val preferences = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)
    private val onboarding = OnboardingStore(context)

    fun shouldPresent(): Boolean = shouldPresentWhatsNew(
        currentVersion = currentVersion,
        firstLaunchVersion = preferences.getString(FirstLaunch.KEY_VERSION, null),
        onboardingCompleted = onboarding.isCompleted,
        shownVersion = preferences.getString(KEY_SHOWN_VERSION, null),
    )

    /**
     * Call when the sheet comes up, not when it goes: an app killed under it
     * must not show it at every launch. A build older than the notes has not
     * shown them, whatever its onboarding told.
     */
    fun markPresented() {
        if (isVersionBefore(currentVersion, WhatsNewRelease.VERSION)) return
        preferences.edit().putString(KEY_SHOWN_VERSION, WhatsNewRelease.VERSION).apply()
    }

    internal companion object {
        const val KEY_SHOWN_VERSION = "whatsNewShownVersion"
    }
}
