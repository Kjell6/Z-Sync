package de.kjell.zencompanion

import de.kjell.zencompanion.data.BrowserDownloadRecord
import de.kjell.zencompanion.data.DownloadOutcome
import de.kjell.zencompanion.data.MAX_DOWNLOAD_RECORDS
import de.kjell.zencompanion.data.addDownloadRecord
import de.kjell.zencompanion.data.decodeDownloadRecords
import de.kjell.zencompanion.data.encodeDownloadRecords
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDownloadHistoryTests {
    private fun record(
        id: String,
        fileName: String = "report.pdf",
        pageUrl: String? = "https://example.com/page",
        fileUrl: String? = "https://example.com/files/report.pdf",
        finishedAt: Long = 1L,
        bytes: Long = 1_024L,
        outcome: DownloadOutcome = DownloadOutcome.SAVED,
        failure: String? = null,
        documentUri: String? = "content://downloads/1",
    ) = BrowserDownloadRecord(
        id = id,
        fileName = fileName,
        pageUrl = pageUrl,
        fileUrl = fileUrl,
        finishedAt = finishedAt,
        bytes = bytes,
        outcome = outcome,
        failure = failure,
        documentUri = documentUri,
    )

    @Test
    fun theNewestDownloadComesFirst() {
        val records = addDownloadRecord(emptyList(), record("older"))
        val withNewer = addDownloadRecord(records, record("newer"))
        assertEquals(listOf("newer", "older"), withNewer.map { it.id })
    }

    @Test
    fun theListStopsAtFiveHundredAndTheOldestGoes() {
        val full = (0 until MAX_DOWNLOAD_RECORDS).fold(emptyList<BrowserDownloadRecord>()) { list, index ->
            addDownloadRecord(list, record(index.toString()))
        }
        val trimmed = addDownloadRecord(full, record("newest"))
        assertEquals(MAX_DOWNLOAD_RECORDS, trimmed.size)
        assertEquals("newest", trimmed.first().id)
        assertEquals("1", trimmed.last().id)
        assertTrue(trimmed.none { it.id == "0" })
    }

    @Test
    fun everyFieldSurvivesTheFile() {
        val records = listOf(
            record("saved"),
            record(
                id = "failed",
                pageUrl = null,
                fileUrl = "https://files.example.org/a.zip",
                finishedAt = 2L,
                bytes = -1L,
                outcome = DownloadOutcome.FAILED,
                failure = "NETWORK",
                documentUri = null,
            ),
            record(
                id = "cancelled",
                pageUrl = "https://www.example.com/start",
                fileUrl = null,
                finishedAt = 3L,
                bytes = 0L,
                outcome = DownloadOutcome.CANCELLED,
                documentUri = null,
            ),
        )
        assertEquals(records, decodeDownloadRecords(encodeDownloadRecords(records)))
    }

    @Test
    fun aCorruptFileReadsAsEmpty() {
        assertTrue(decodeDownloadRecords("").isEmpty())
        assertTrue(decodeDownloadRecords("{not a list").isEmpty())
    }

    @Test
    fun anEntryThatCannotBeReadIsSkipped() {
        val valid = JSONObject()
            .put("id", "kept")
            .put("fileName", "kept.pdf")
            .put("finishedAt", 4L)
            .put("bytes", 10L)
            .put("outcome", "SAVED")
        val unknownOutcome = JSONObject()
            .put("id", "unknown")
            .put("fileName", "unknown.pdf")
            .put("finishedAt", 5L)
            .put("bytes", 10L)
            .put("outcome", "PAUSED")
        // No fileName: only half an entry.
        val broken = JSONObject().put("id", "broken").put("outcome", "SAVED")
        val text = JSONArray().put(unknownOutcome).put(broken).put(valid).toString()
        assertEquals(
            listOf(
                record(
                    id = "kept",
                    fileName = "kept.pdf",
                    pageUrl = null,
                    fileUrl = null,
                    finishedAt = 4L,
                    bytes = 10L,
                    documentUri = null,
                ),
            ),
            decodeDownloadRecords(text),
        )
    }

    @Test
    fun theHostFallsBackFromThePageToTheFile() {
        assertEquals("example.com", record("a", pageUrl = "https://www.example.com/page").host)
        assertEquals(
            "files.example.org",
            record("b", pageUrl = null, fileUrl = "https://files.example.org/a.zip").host,
        )
        assertEquals(
            "example.com",
            record("c", pageUrl = "https://example.com/one", fileUrl = "https://cdn.example.org/two").host,
        )
        assertNull(record("d", pageUrl = null, fileUrl = null).host)
        assertNull(record("e", pageUrl = "about:blank", fileUrl = "data:text/plain,hi").host)
    }

    @Test
    fun theHostLeavesOutThePort() {
        assertEquals("10.0.2.2", record("a", pageUrl = "http://10.0.2.2:8765/").host)
        assertEquals("[::1]", record("b", pageUrl = "http://[::1]:8080/x").host)
    }
}
