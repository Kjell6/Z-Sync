package de.kjell.zencompanion

import androidx.compose.runtime.saveable.SaverScope
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.CookieBannerMode
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.LaunchDestination
import de.kjell.zencompanion.data.OnboardingChoices
import de.kjell.zencompanion.data.OnboardingOpening
import de.kjell.zencompanion.data.firstLaunchValue
import de.kjell.zencompanion.data.pendingOnboarding
import de.kjell.zencompanion.ui.onboarding.OnboardingChoicesSaver
import de.kjell.zencompanion.ui.onboarding.OnboardingStep
import de.kjell.zencompanion.ui.onboarding.onboardingPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingTests {
    private val fresh = firstLaunchValue(usedBefore = false, "1.8")
    private val updated = firstLaunchValue(usedBefore = true, "1.8")

    // Who sees it, and how it opens

    @Test
    fun freshInstallOpensOnTheWelcome() {
        assertEquals(OnboardingOpening.WELCOME, pendingOnboarding(fresh, finishedOldOnboarding = false, completed = false))
    }

    @Test
    fun readerOfAnEarlierVersionOpensOnTheNews() {
        assertEquals(OnboardingOpening.UPDATE, pendingOnboarding(updated, finishedOldOnboarding = false, completed = false))
    }

    @Test
    fun readerWhoInstalled17AndFinishedItsOnboardingOpensOnTheNews() {
        assertEquals(OnboardingOpening.UPDATE, pendingOnboarding("1.7", finishedOldOnboarding = true, completed = false))
    }

    @Test
    fun itRunsOnceForEveryone() {
        assertNull(pendingOnboarding(fresh, finishedOldOnboarding = false, completed = true))
        assertNull(pendingOnboarding(updated, finishedOldOnboarding = true, completed = true))
    }

    @Test
    fun unrecordedFirstLaunchStaysQuiet() {
        assertNull(pendingOnboarding(null, finishedOldOnboarding = false, completed = false))
    }

    // Which pages it has

    @Test
    fun defaultBrowserPageComesAfterTheZenPagesAndBeforeTheStart() {
        val late = listOf(OnboardingStep.DEFAULT_BROWSER, OnboardingStep.START, OnboardingStep.MORE)
        assertEquals(
            listOf(OnboardingStep.FORK) + late,
            onboardingPath(usesZen = false, offersDefaultBrowser = true).takeLast(4),
        )
        assertEquals(
            listOf(OnboardingStep.FORK, OnboardingStep.SPACES) + late,
            onboardingPath(usesZen = true, offersDefaultBrowser = true).takeLast(5),
        )
    }

    @Test
    fun theDefaultBrowserIsNotAskedForAgain() {
        for (usesZen in listOf(false, true)) {
            val pages = onboardingPath(usesZen, offersDefaultBrowser = false)
            assertFalse(OnboardingStep.DEFAULT_BROWSER in pages)
            assertEquals(onboardingPath(usesZen, offersDefaultBrowser = true) - OnboardingStep.DEFAULT_BROWSER, pages)
        }
    }

    // What it writes to the blocker

    @Test
    fun unchangedChoicesLeaveTheBlockerAlone() {
        // Trackers off, ads on: the one switch reads off, and must not turn ads off.
        val saved = ContentBlockingSettings(trackers = false, cookieBannerMode = CookieBannerMode.ACCEPT)
        val initial = OnboardingChoices(blocksAdsAndTrackers = false, cookies = CookieBannerMode.ACCEPT)
        assertEquals(saved, initial.blocking(saved, initial))
    }

    @Test
    fun changedChoicesReachTheBlocker() {
        val initial = OnboardingChoices()
        val off = initial.copy(blocksAdsAndTrackers = false, cookies = CookieBannerMode.ACCEPT)
            .blocking(ContentBlockingSettings(), initial)
        assertFalse(off.ads)
        assertFalse(off.trackers)
        assertEquals(CookieBannerMode.ACCEPT, off.cookieBannerMode)

        val start = OnboardingChoices(blocksAdsAndTrackers = false)
        val on = start.copy(blocksAdsAndTrackers = true).blocking(off, start)
        assertTrue(on.ads && on.trackers)
    }

    @Test
    fun savedSpacesStartStaysWhileSignedOut() {
        val choices = OnboardingChoices(launchDestination = LaunchDestination.SPACES)
        assertEquals(LaunchDestination.TABS, choices.shownLaunchDestination(signedIn = false))
        assertEquals(LaunchDestination.SPACES, choices.shownLaunchDestination(signedIn = true))
        assertEquals(LaunchDestination.SPACES, choices.launchDestination)
    }

    @Test
    fun choicesSurviveTheProcessEnding() {
        val choices = OnboardingChoices(
            searchEngineId = "custom-1",
            blocksAdsAndTrackers = false,
            cookies = CookieBannerMode.OFF,
            keptPageLifetime = KeptPageLifetime.NEVER,
            launchDestination = LaunchDestination.SPACES,
        )
        val saved = with(OnboardingChoicesSaver) { SaverScope { true }.save(choices) }
        assertEquals(choices, OnboardingChoicesSaver.restore(saved!!))
    }
}
