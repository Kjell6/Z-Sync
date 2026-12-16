package de.kjell.zencompanion

import de.kjell.zencompanion.data.BlockCategory
import de.kjell.zencompanion.data.FilterList
import de.kjell.zencompanion.data.FilterListDownload
import de.kjell.zencompanion.data.FilterListState
import de.kjell.zencompanion.data.FilterListUpdates
import de.kjell.zencompanion.data.FilterListValidators
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The daily check and its "only if changed" requests, one list at a time. */
class FilterListUpdatesTests {
    @Test
    fun listsAreCheckedOnceADay() {
        assertEquals(24L * 60 * 60 * 1000, FilterListUpdates.INTERVAL_MS)
    }

    @Test
    fun aCheckIsDueAfterADayOrWhenTheClockMovesBack() {
        val now = 1_800_000_000_000L
        assertTrue(FilterListUpdates.isDue(0L, now))
        assertFalse(FilterListUpdates.isDue(now - FilterListUpdates.INTERVAL_MS + 1, now))
        assertTrue(FilterListUpdates.isDue(now - FilterListUpdates.INTERVAL_MS, now))
        assertTrue(FilterListUpdates.isDue(now + 60_000, now))
    }

    @Test
    fun validatorsBecomeConditionalHeaders() {
        assertEquals(
            mapOf("If-None-Match" to "\"abc\""),
            FilterListValidators(etag = "\"abc\"").requestHeaders,
        )
        assertEquals(
            mapOf("If-Modified-Since" to "Fri, 27 Nov 2026 03:04:05 GMT"),
            FilterListValidators(lastModified = "Fri, 27 Nov 2026 03:04:05 GMT").requestHeaders,
        )
        assertEquals(
            mapOf(
                "If-None-Match" to "\"abc\"",
                "If-Modified-Since" to "Fri, 27 Nov 2026 03:04:05 GMT",
            ),
            FilterListValidators("\"abc\"", "Fri, 27 Nov 2026 03:04:05 GMT").requestHeaders,
        )
        assertTrue(FilterListValidators.NONE.isEmpty)
        assertTrue(FilterListValidators.NONE.requestHeaders.isEmpty())
    }

    /** 304 keeps the file, 200 replaces it, anything else is retried. */
    @Test
    fun theAnswerDecidesKeepReplaceOrRetry() {
        assertEquals(FilterListDownload.NotModified, FilterListUpdates.outcome(304, null, null, null))
        assertEquals(
            FilterListDownload.Downloaded("[Adblock Plus 2.0]\n", FilterListValidators("\"new\"", "Fri")),
            FilterListUpdates.outcome(200, "[Adblock Plus 2.0]\n", "\"new\"", "Fri"),
        )
        // A 200 without a body is as useless as a failure.
        assertEquals(FilterListDownload.Failed, FilterListUpdates.outcome(200, null, null, null))
        assertEquals(FilterListDownload.Failed, FilterListUpdates.outcome(500, "oops", null, null))
        assertEquals(FilterListDownload.Failed, FilterListUpdates.outcome(404, null, null, null))
        assertEquals(FilterListDownload.Failed, FilterListUpdates.outcome(429, null, null, null))
    }

    @Test
    fun eachListKeepsItsOwnState() {
        val state = FilterListState(FilterListValidators("\"abc\"", "Fri"), checkedAt = 1_800_000_000_000L)
        assertEquals(FilterListValidators("\"abc\"", "Fri"), state.validators)
        assertFalse(FilterListUpdates.isDue(state.checkedAt, state.checkedAt + 60_000))
        // Never checked: due at once.
        assertTrue(FilterListUpdates.isDue(FilterListState().checkedAt, 1_800_000_000_000L))
    }

    @Test
    fun theListTableNamesEachListOnce() {
        assertEquals(
            listOf(
                "easylist", "easyprivacy", "peterlowe", "hagezi-light", "adguard-mobile", "ublock-filters",
                "easylist-de", "easylist-fr", "easylist-es", "easylist-cn", "ruadlist",
            ),
            FilterList.all.map { it.id },
        )
        assertEquals(FilterList.all.size, FilterList.all.map { it.id }.toSet().size)
        FilterList.all.forEach { list ->
            assertTrue(list.url.startsWith("https://"))
            assertEquals("${list.id}.txt", list.fileName)
        }
        assertEquals(listOf("easylist", "easyprivacy"), FilterList.all.filterNot { it.isRuntimeOnly }.map { it.id })
        assertEquals(listOf("easylist-de", "easylist-fr", "easylist-es", "easylist-cn", "ruadlist"), FilterList.regional.map { it.id })
        assertTrue(FilterList.regional.all { it.isOptional && it.isRuntimeOnly })
        assertEquals("easylist.txt", FilterList.byId.getValue("easylist").assetName)
        assertNull(FilterList.byId.getValue("peterlowe").assetName)
    }

    @Test
    fun acceptsAdGuardAndUBlockHeaders() {
        val rules = (1..120).joinToString("\n") { "||ad$it.example^" }
        assertTrue(FilterListUpdates.accept("! Title: AdGuard Mobile Ads filter\n$rules", minRules = 100) != null)
        assertTrue(FilterListUpdates.accept("[uBlock Origin 1.0]\n! Title: RU AdList\n$rules", minRules = 100) != null)
        assertNull(FilterListUpdates.accept("<html>Not a list</html>\n$rules", minRules = 100))
    }

    /** One category can hold several lists; each has its own row in the table. */
    @Test
    fun severalListsShareOneCategory() {
        val coreAds = FilterList.all.filter { it.category == BlockCategory.ADS && !it.isOptional }.map { it.id }
        assertEquals(listOf("easylist", "peterlowe", "hagezi-light", "adguard-mobile", "ublock-filters"), coreAds)
        assertEquals(FilterList.all.size, FilterList.byId.size)
    }
}
