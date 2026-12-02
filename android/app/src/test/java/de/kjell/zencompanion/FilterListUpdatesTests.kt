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
            listOf("easylist", "easyprivacy", "peterlowe", "hagezi-light"),
            FilterList.all.map { it.id },
        )
        assertEquals(FilterList.all.size, FilterList.all.map { it.id }.toSet().size)
        assertEquals(
            listOf(BlockCategory.ADS, BlockCategory.TRACKERS, BlockCategory.ADS, BlockCategory.ADS),
            FilterList.all.map { it.category },
        )
        FilterList.all.forEach { list ->
            assertTrue(list.url.startsWith("https://"))
            assertEquals("${list.id}.txt", list.fileName)
        }
        // The two new lists are fetched at runtime only, never shipped.
        assertEquals(listOf("easylist", "easyprivacy"), FilterList.all.filterNot { it.isRuntimeOnly }.map { it.id })
        assertEquals(listOf("peterlowe", "hagezi-light"), FilterList.all.filter { it.isRuntimeOnly }.map { it.id })
        assertEquals("easylist.txt", FilterList.byId.getValue("easylist").assetName)
        assertNull(FilterList.byId.getValue("peterlowe").assetName)
    }

    /** One category can hold several lists; each has its own row in the table. */
    @Test
    fun severalListsShareOneCategory() {
        val ads = FilterList.all.filter { it.category == BlockCategory.ADS }.map { it.id }
        assertEquals(listOf("easylist", "peterlowe", "hagezi-light"), ads)
        assertEquals(FilterList.all.size, FilterList.byId.size)
    }
}
