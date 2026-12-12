package de.kjell.zencompanion.data

import android.content.Context

/** Stored instead of a version when the app was in use before this was recorded. */
internal const val UPDATED_FROM_EARLIER_VERSION = "earlier"

/**
 * What [FirstLaunch.record] stores: the running version for a fresh install,
 * or the "earlier" marker when an earlier version had been used.
 */
internal fun firstLaunchValue(usedBefore: Boolean, currentVersion: String): String =
    if (usedBefore) UPDATED_FROM_EARLIER_VERSION else currentVersion

/**
 * Remembers how this reader came to the app: on a fresh install, or on an
 * update of a version they had used before. The onboarding opens on a
 * different first page for the two (see [OnboardingStore]).
 */
class FirstLaunch(private val context: Context) {
    private val preferences = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

    /**
     * Remembers the version the reader started on, once. Called at app start,
     * before anything else writes preferences: on the first launch with this
     * code, an earlier version's footprints (its preferences, a stored
     * account) mark an update rather than a fresh install.
     */
    fun record(currentVersion: String) {
        if (preferences.contains(KEY_VERSION)) return
        val onboardingUsed = EARLIER_ONBOARDING_KEYS.any(preferences::contains)
        val shared = context.getSharedPreferences(SHARED_PREFS_NAME, Context.MODE_PRIVATE)
        val settingsUsed = EARLIER_SHARED_KEYS.any(shared::contains)
        val usedBefore = onboardingUsed || settingsUsed ||
            runCatching { AccountStore.load(context) != null }.getOrDefault(false)
        preferences.edit()
            .putString(KEY_VERSION, firstLaunchValue(usedBefore, currentVersion))
            .apply()
    }

    internal companion object {
        /** Also read by [OnboardingStore]. */
        const val KEY_VERSION = "firstLaunchVersion"
        private const val SHARED_PREFS_NAME = "zen_prefs"

        /** What an earlier version left in "onboarding" once it had been used. */
        private val EARLIER_ONBOARDING_KEYS = listOf(
            // Written by the What's New sheet of the versions up to 1.7.
            "whatsNewShownVersion",
            "didDismissSyncSetupHint",
            "didShowShareExtensionTip",
            "didRequestReview",
            "didArmReviewPrompt",
        )

        /** What an earlier version left in "zen_prefs" once it had been used. */
        private val EARLIER_SHARED_KEYS = listOf(
            "always_open_links_externally",
            "essentials_grouping",
            "essentials_columns",
            "save_tab_kind",
            "toolbar_placement",
            "launch_destination",
            "zen_companion_search_engine",
            "selected_search_engine",
            "zen_companion_custom_search_engines",
            "lastSpaceId",
            "keep_only_chosen_pages",
        )
    }
}
