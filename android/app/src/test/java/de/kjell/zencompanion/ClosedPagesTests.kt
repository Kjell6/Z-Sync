package de.kjell.zencompanion

import de.kjell.zencompanion.data.CLOSED_PAGE_MAX_AGE_MS
import de.kjell.zencompanion.data.ClosedPageReason
import de.kjell.zencompanion.data.ClosedPages
import de.kjell.zencompanion.data.MAX_CLOSED_PAGES
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClosedPagesTests {
    private val directories = mutableListOf<File>()

    @After
    fun removeFiles() {
        directories.forEach { it.deleteRecursively() }
    }

    private fun makeFile(): File {
        val directory = Files.createTempDirectory("closed-pages").toFile()
        directories += directory
        return File(directory, "closed-pages.json")
    }

    /** A store reading [file], and empty at the start of every test. */
    private fun start(file: File = makeFile()): File {
        ClosedPages.start(file)
        return file
    }

    private val urls: List<String>
        get() = ClosedPages.entries.value.map { it.url }

    private val titles: List<String?>
        get() = ClosedPages.entries.value.map { it.title }

    private val currentTime: Long
        get() = System.currentTimeMillis()

    @Test
    fun theNewestCloseComesFirst() {
        start()
        ClosedPages.record("https://a.example", "A", ClosedPageReason.MANUAL, at = 1_000)
        ClosedPages.record("https://b.example", "B", ClosedPageReason.AUTOMATIC, at = 2_000)
        assertEquals(listOf("https://b.example", "https://a.example"), urls)
        assertEquals(listOf("B", "A"), titles)
        assertEquals(
            listOf(ClosedPageReason.AUTOMATIC, ClosedPageReason.MANUAL),
            ClosedPages.entries.value.map { it.reason },
        )
        assertEquals(listOf(2_000L, 1_000L), ClosedPages.entries.value.map { it.closedAt })
    }

    @Test
    fun onlyWebPagesAreKept() {
        start()
        ClosedPages.record("about:blank", "", ClosedPageReason.MANUAL)
        ClosedPages.record("blob:https://example.com/1", "", ClosedPageReason.MANUAL)
        ClosedPages.record(null, "Nothing", ClosedPageReason.AUTOMATIC)
        assertTrue(ClosedPages.entries.value.isEmpty())
    }

    @Test
    fun anAddressNeverKeepsItsPassword() {
        start()
        ClosedPages.record("https://reader:secret@example.com/private", "Private", ClosedPageReason.MANUAL)
        assertEquals(listOf("https://example.com/private"), urls)
    }

    @Test
    fun aSecondCloseOfTheSamePageReplacesTheOneOnTop() {
        start()
        ClosedPages.record("https://a.example", "A", ClosedPageReason.MANUAL, at = 1_000)
        val first = ClosedPages.entries.value.first().id
        ClosedPages.record("https://a.example", null, ClosedPageReason.AUTOMATIC, at = 1_500)
        assertEquals(1, ClosedPages.entries.value.size)
        val entry = ClosedPages.entries.value.first()
        assertEquals(first, entry.id)
        assertEquals("A", entry.title)
        assertEquals(ClosedPageReason.AUTOMATIC, entry.reason)
        assertEquals(1_500L, entry.closedAt)
    }

    @Test
    fun aRepeatCloseAfterTwoSecondsIsANewEntry() {
        start()
        ClosedPages.record("https://a.example", "A", ClosedPageReason.MANUAL, at = 1_000)
        ClosedPages.record("https://a.example", "A", ClosedPageReason.MANUAL, at = 3_001)
        assertEquals(2, ClosedPages.entries.value.size)
    }

    @Test
    fun aRepeatOfAnOlderPageIsANewEntry() {
        start()
        ClosedPages.record("https://a.example", "A", ClosedPageReason.MANUAL, at = 1_000)
        ClosedPages.record("https://b.example", "B", ClosedPageReason.MANUAL, at = 2_000)
        ClosedPages.record("https://a.example", "A", ClosedPageReason.MANUAL, at = 2_500)
        assertEquals(listOf("https://a.example", "https://b.example", "https://a.example"), urls)
    }

    @Test
    fun theListStopsAtTheCapAndTheOldestGoes() {
        start()
        for (index in 0..MAX_CLOSED_PAGES) {
            ClosedPages.record("https://example.com/$index", "$index", ClosedPageReason.MANUAL, at = index.toLong())
        }
        assertEquals(MAX_CLOSED_PAGES, ClosedPages.entries.value.size)
        assertEquals("https://example.com/$MAX_CLOSED_PAGES", urls.first())
        assertFalse(urls.contains("https://example.com/0"))
    }

    @Test
    fun pruneDropsWhatIsOlderThanThirtyDays() {
        start()
        ClosedPages.record("https://old.example", "Old", ClosedPageReason.MANUAL, at = 0)
        ClosedPages.record("https://new.example", "New", ClosedPageReason.MANUAL, at = 29 * DAY)
        assertEquals(2, ClosedPages.entries.value.size)
        ClosedPages.prune(now = 30 * DAY + 1)
        assertEquals(listOf("New"), titles)
        ClosedPages.prune(now = 29 * DAY + 31 * DAY)
        assertTrue(ClosedPages.entries.value.isEmpty())
    }

    @Test
    fun theListIsPrunedAsItIsRead() {
        val file = start()
        ClosedPages.record(
            "https://old.example",
            "Old",
            ClosedPageReason.MANUAL,
            at = currentTime - CLOSED_PAGE_MAX_AGE_MS - 1_000,
        )
        ClosedPages.saveNow()
        assertTrue(file.readText().contains("old.example"))
        ClosedPages.start(file)
        assertTrue(ClosedPages.entries.value.isEmpty())
        assertFalse(file.readText().contains("old.example"))
    }

    @Test
    fun aStoredFileLosesItsLoginsAndNonWebPages() {
        val file = makeFile()
        file.writeText(
            """
            [
              {"id":"1","url":"https://reader:secret@example.com/private","title":"Private","closedAt":$currentTime,"reason":"manual"},
              {"id":"2","url":"about:blank","title":null,"closedAt":$currentTime,"reason":"manual"}
            ]
            """.trimIndent(),
        )
        ClosedPages.start(file)
        assertEquals(listOf("https://example.com/private"), urls)
        assertFalse(file.readText().contains("secret"))
    }

    @Test
    fun removeHandsBackThePageAndLeavesTheOthers() {
        start()
        ClosedPages.record("https://a.example", "A", ClosedPageReason.MANUAL, at = 1_000)
        ClosedPages.record("https://b.example", "B", ClosedPageReason.MANUAL, at = 2_000)
        val removed = ClosedPages.remove(ClosedPages.entries.value.first().id)
        assertEquals("B", removed?.title)
        assertEquals(listOf("A"), titles)
        assertNull(ClosedPages.remove(UUID.randomUUID().toString()))
        assertEquals(listOf("A"), titles)
    }

    @Test
    fun removeAllEmptiesTheListAndTheFile() {
        val file = start()
        ClosedPages.record("https://a.example", "A", ClosedPageReason.MANUAL)
        ClosedPages.saveNow()
        assertTrue(file.exists())
        ClosedPages.removeAll()
        assertTrue(ClosedPages.entries.value.isEmpty())
        assertFalse(file.exists())
        // Nothing is waiting to bring the list back.
        ClosedPages.saveNow()
        assertFalse(file.exists())
        ClosedPages.start(file)
        assertTrue(ClosedPages.entries.value.isEmpty())
    }

    @Test
    fun closedPagesSurviveARelaunchAndGoAwayWithRemoveAll() {
        val file = start()
        ClosedPages.record("https://example.com", "Example", ClosedPageReason.AUTOMATIC, at = currentTime)
        ClosedPages.saveNow()
        ClosedPages.start(file)
        assertEquals(listOf("Example"), titles)
        assertEquals(ClosedPageReason.AUTOMATIC, ClosedPages.entries.value.first().reason)
        ClosedPages.removeAll()
        ClosedPages.start(file)
        assertTrue(ClosedPages.entries.value.isEmpty())
    }

    @Test
    fun theReasonIsStoredAsItsName() {
        val file = start()
        ClosedPages.record("https://example.com", null, ClosedPageReason.AUTOMATIC, at = 1_000)
        ClosedPages.saveNow()
        val text = file.readText()
        assertTrue(text.contains("\"automatic\""))
        assertEquals("manual", ClosedPageReason.MANUAL.wire)
        assertEquals("automatic", ClosedPageReason.AUTOMATIC.wire)
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1_000
    }
}
