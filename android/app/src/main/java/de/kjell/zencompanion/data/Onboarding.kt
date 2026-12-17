package de.kjell.zencompanion.data

import android.content.Context

/** The page the onboarding starts on. Everything after it is the same. */
enum class OnboardingOpening {
    /** A fresh install: "Welcome to Tara Browser". */
    WELCOME,

    /** A reader who had the app before: its new name, and what changed. */
    UPDATE,
}

/**
 * Everyone sees the onboarding once: a fresh install as a welcome, a reader of
 * an earlier version with the news that the app is now a browser first. Null
 * once it was finished, and without a recorded first launch, where nothing is
 * known. [finishedOldOnboarding]: 1.7 had a short onboarding of its own, so who
 * finished it has used the app, although that version recorded itself.
 */
internal fun pendingOnboarding(
    firstLaunchVersion: String?,
    finishedOldOnboarding: Boolean,
    completed: Boolean,
): OnboardingOpening? = when {
    completed || firstLaunchVersion == null -> null
    firstLaunchVersion == UPDATED_FROM_EARLIER_VERSION || finishedOldOnboarding -> OnboardingOpening.UPDATE
    else -> OnboardingOpening.WELCOME
}

/** Whether the onboarding still has to run; kept next to the first-launch record. */
class OnboardingStore(context: Context) {
    private val preferences = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

    fun pending(): OnboardingOpening? = pendingOnboarding(
        firstLaunchVersion = preferences.getString(FirstLaunch.KEY_VERSION, null),
        finishedOldOnboarding = preferences.getBoolean(KEY_COMPLETED_OLD, false),
        completed = isCompleted,
    )

    val isCompleted: Boolean get() = preferences.getBoolean(KEY_COMPLETED, false)

    /** Call when the reader finishes it. An app killed halfway shows it again. */
    fun markCompleted() {
        preferences.edit().putBoolean(KEY_COMPLETED, true).apply()
    }

    private companion object {
        /** The short onboarding of 1.7; only read now. */
        const val KEY_COMPLETED_OLD = "didCompleteOnboarding"
        const val KEY_COMPLETED = "didCompleteBrowserOnboarding"
    }
}

/**
 * The settings the onboarding asks about. It starts from what is saved, so an
 * earlier reader and a replay from Settings see their own choices, and only
 * what the reader changed is written back when it ends.
 */
data class OnboardingChoices(
    val searchEngineId: String = SearchEngine.DUCKDUCKGO.id,
    /** Ads and trackers share one switch in the onboarding. */
    val blocksAdsAndTrackers: Boolean = true,
    val cookies: CookieBannerMode = CookieBannerMode.DECLINE,
    val keptPageLifetime: KeptPageLifetime = KeptPageLifetime.MONTH,
    val launchDestination: LaunchDestination = LaunchDestination.TABS,
) {
    /**
     * The start the page marks. Signed out, the spaces are not offered: it
     * stands on the tabs then, but a saved "Spaces" stays saved until the
     * reader picks something else.
     */
    fun shownLaunchDestination(signedIn: Boolean): LaunchDestination =
        launchDestination.reachable(signedIn)

    /** [settings] with what differs from [initial]; the rest stays as it is. */
    fun blocking(settings: ContentBlockingSettings, initial: OnboardingChoices): ContentBlockingSettings {
        var result = settings
        if (blocksAdsAndTrackers != initial.blocksAdsAndTrackers) {
            result = result.copy(ads = blocksAdsAndTrackers, trackers = blocksAdsAndTrackers)
        }
        if (cookies != initial.cookies) result = result.copy(cookieBannerMode = cookies)
        return result
    }
}

/** Where a start can go: signed out there are no spaces, so it goes to the tabs. */
fun LaunchDestination.reachable(signedIn: Boolean): LaunchDestination =
    if (!signedIn && this == LaunchDestination.SPACES) LaunchDestination.TABS else this
