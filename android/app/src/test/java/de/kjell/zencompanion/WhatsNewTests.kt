package de.kjell.zencompanion

import de.kjell.zencompanion.data.UPDATED_FROM_EARLIER_VERSION
import de.kjell.zencompanion.data.shouldPresentWhatsNew
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewTests {
    private fun presents(
        running: String = "2.1",
        firstLaunch: String? = "2.0",
        onboarded: Boolean = true,
        shown: String? = null,
    ) = shouldPresentWhatsNew(running, firstLaunch, onboarded, shown, release = "2.1")

    @Test
    fun readerOfAnEarlierVersionSeesThemOnce() {
        for (firstLaunch in listOf("2.0", UPDATED_FROM_EARLIER_VERSION)) {
            assertTrue(presents(firstLaunch = firstLaunch))
            assertTrue(presents(firstLaunch = firstLaunch, shown = "1.6"))
            assertFalse(presents(firstLaunch = firstLaunch, shown = "2.1"))
            assertFalse(presents(firstLaunch = firstLaunch, shown = "2.1", running = "2.1.1"))
        }
    }

    @Test
    fun aSkippedReleaseStillShowsThem() {
        assertTrue(presents(running = "2.1.1"))
        assertTrue(presents(running = "2.10"))
    }

    @Test
    fun nothingBeforeTheirRelease() = assertFalse(presents(running = "2.0"))

    @Test
    fun freshInstallSkipsThem() {
        assertFalse(presents(firstLaunch = "2.1"))
        assertFalse(presents(firstLaunch = "2.1", running = "2.2"))
        assertFalse(presents(firstLaunch = null))
    }

    @Test
    fun theOnboardingComesFirst() = assertFalse(presents(onboarded = false))
}
