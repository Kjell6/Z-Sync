package de.kjell.zencompanion

import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.KeptPagesPolicy
import de.kjell.zencompanion.data.LeaveAction
import de.kjell.zencompanion.data.OpenPage
import de.kjell.zencompanion.data.OpenPagesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OpenPagesTests {
    @get:Rule val folder = TemporaryFolder()

    private var clock = 1_000_000L
    private val exit = OpenPagesStore.PageExit(failed = false, pinnedHere = false, browsedAway = false)

    private fun store(dir: java.io.File = folder.root) =
        // Recording is tested on its own: these pages never touch the archive.
        OpenPagesStore(dir, now = { clock }, recordClosedPage = { _, _, _, _ -> })

    private fun sameDocument(a: String, b: String) = a == b

    private val a = "https://a.example/"
    private val b = "https://b.example/"
    private val c = "https://c.example/"

    @Test
    fun aPageTakesItsLatestAddressAcrossARestart() {
        val pages = store()
        val page = pages.open(a, "A")
        pages.promote(page.id) { exit }

        pages.update(page.id, b, "")
        pages.update(page.id, "", "B")

        val reopened = store().pages.value.single()
        assertEquals(b, reopened.url)
        assertEquals("B", reopened.title)
    }

    @Test
    fun aPageKeepsItsOwnZoomAcrossARestart() {
        val pages = store()
        val page = pages.open(a)
        pages.promote(page.id) { exit }
        pages.updateZoom(page.id, 1.25f)

        // The next launch reads the page back at the zoom it was left at, not
        // at the Settings level that would start a new page.
        assertEquals(1.25f, store().pages.value.single().zoom ?: 0f, 0.0001f)
    }

    @Test
    fun aPageFromBeforeStoredZoomsStillLoads() {
        val raw = """[{"id":"a","url":"https://a.example/","title":"A","keptAt":1,"lastUsedAt":1}]"""
        val page = OpenPagesStore.decode(raw).single()
        assertEquals("https://a.example/", page.url)
        assertEquals("A", page.title)
        // No zoom of its own: the reader's setting starts it, as a new page.
        assertNull(page.zoom)
    }

    @Test
    fun aPageKeepsItsOwnDesktopChoiceAcrossARestart() {
        val pages = store()
        val page = pages.open(a)
        pages.promote(page.id) { exit }
        pages.updateDesktop(page.id, true)

        // The next launch reads the page back in desktop mode, whatever the
        // Settings default says then.
        assertEquals(true, store().pages.value.single().desktop)
    }

    @Test
    fun theDesktopChoiceSurvivesTheJsonAndOldPagesStillLoad() {
        val stored = listOf(
            OpenPage(id = "a", url = a, title = "A", keptAt = 1L, lastUsedAt = 1L, desktop = true),
            OpenPage(id = "b", url = b, title = "B", keptAt = 2L, lastUsedAt = 2L, desktop = false),
            OpenPage(id = "c", url = c, title = "C", keptAt = 3L, lastUsedAt = 3L),
        )
        val read = OpenPagesStore.decode(OpenPagesStore.encode(stored))
        assertEquals(listOf<Boolean?>(true, false, null), read.map { it.desktop })

        // A file from before pages kept a choice has no key: it loads, and the
        // Settings default starts it.
        val raw = """[{"id":"a","url":"https://a.example/","title":"A","keptAt":1,"lastUsedAt":1}]"""
        assertNull(OpenPagesStore.decode(raw).single().desktop)
    }

    @Test
    fun thePageOnScreenLastIsTheOneToReopen() {
        val pages = store()
        val first = pages.open(a)
        pages.promote(first.id) { exit }
        clock += 10
        val second = pages.open(b)
        pages.promote(second.id) { exit }
        pages.activate(first.id)
        // Leaving the app marks the page on screen as used then.
        clock += 10
        pages.markActiveUsed()

        assertEquals(first.id, store().lastUsedPage()?.id)
    }

    @Test
    fun nothingToReopenWithoutSavedPages() {
        assertNull(store().lastUsedPage())
    }

    @Test
    fun aNewOrFailedPageIsNotSavedToStay() {
        val pages = store()
        val blank = pages.open("")
        pages.promote(blank.id) { exit }
        assertFalse(pages.page(blank.id)!!.isKept)

        val failed = pages.open(a)
        pages.promote(failed.id) { exit.copy(failed = true) }
        assertFalse(pages.page(failed.id)!!.isKept)
    }

    @Test
    fun anUntouchedTabFromASpaceDoesNotStayButOneBrowsedAwayFromDoes() {
        val pages = store()
        pages.open(a, openedFromSpace = true)
        pages.endSession { exit }
        assertTrue(pages.pages.value.isEmpty())

        val browsed = pages.open(a, openedFromSpace = true)
        pages.endSession { exit.copy(browsedAway = true) }
        assertEquals(listOf(browsed.id), pages.pages.value.map { it.id })
    }

    @Test
    fun leavePolicy() {
        fun action(
            isKept: Boolean = false,
            url: String = a,
            failed: Boolean = false,
            pinned: Boolean = false,
            fromSpace: Boolean = false,
            browsedAway: Boolean = false,
        ) = KeptPagesPolicy.onLeave(isKept, url, failed, pinned, fromSpace, browsedAway)

        assertEquals(LeaveAction.UPDATE, action(isKept = true))
        assertEquals(LeaveAction.KEEP, action())
        assertEquals(LeaveAction.DISCARD, action(url = "about:blank"))
        assertEquals(LeaveAction.DISCARD, action(url = ""))
        assertEquals(LeaveAction.DISCARD, action(failed = true))
        assertEquals(LeaveAction.DISCARD, action(pinned = true))
        assertEquals(LeaveAction.DISCARD, action(fromSpace = true))
        assertEquals(LeaveAction.KEEP, action(fromSpace = true, browsedAway = true))
    }

    @Test
    fun neighboursFollowTheRecencyOrder() {
        val pages = store()
        pages.open(a)
        val second = pages.open(b)
        val third = pages.open(c)

        pages.activate(second.id)

        val (previous, next) = pages.neighbours()
        assertEquals(second.id, pages.recencyOrder().last().id)
        assertEquals(third.id, previous?.id)
        assertEquals(null, next?.id)
    }

    @Test
    fun closingTheActivePageBringsBackTheOneUsedLast() {
        val pages = store()
        val first = pages.open(a)
        clock += 1
        val second = pages.open(b)
        clock += 1
        pages.open(c)
        clock += 1
        pages.activate(first.id)
        clock += 1
        pages.activate(second.id)

        assertEquals(first.id, pages.close(second.id))
    }

    @Test
    fun closingANewPageBringsBackThePageBeforeIt() {
        val pages = store()
        val before = pages.open(a)
        clock += 1
        val blank = pages.open("")

        assertEquals(blank.id, pages.activeId.value)
        assertEquals(before.id, pages.close(blank.id))
        assertEquals(before.id, pages.activeId.value)
    }

    @Test
    fun aPageWithoutAnAddressIsNeverPutBack() {
        val blank = OpenPage(id = "blank", url = "", title = "", keptAt = clock, lastUsedAt = clock)
        java.io.File(folder.root, "pages.json").writeText(OpenPagesStore.encode(listOf(blank)))

        assertTrue(store().pages.value.isEmpty())
    }

    @Test
    fun aPageWithoutAnAddressIsNeverWritten() {
        val blank = OpenPage(id = "blank", url = "", title = "", keptAt = clock, lastUsedAt = clock)
        val kept = OpenPage(id = "kept", url = a, title = "A", keptAt = clock, lastUsedAt = clock)

        assertEquals(listOf("kept"), OpenPagesStore.persisted(listOf(blank, kept)).map { it.id })
    }

    @Test
    fun switchingKeepsTheOrderUntilThePageIsChosen() {
        val pages = store()
        pages.open(a)
        val second = pages.open(b)
        val third = pages.open(c)

        pages.beginSwitching()
        pages.activate(second.id)

        assertEquals(third.id, pages.neighbours().second?.id)
        // The deck shows the same order: the page swiped to is not in front.
        assertEquals(third.id, pages.deckOrder().last().id)

        pages.releaseSwitchingOrder()
        assertEquals(second.id, pages.deckOrder().last().id)
    }

    @Test
    fun aMovedPageKeepsItsPlaceAcrossARestart() {
        val pages = store()
        val first = pages.open(a)
        val second = pages.open(b)
        val third = pages.open(c)
        listOf(first, second, third).forEach { pages.promote(it.id) { exit } }

        pages.move(first.id, third.id)
        assertEquals(listOf(second.id, third.id, first.id), pages.pages.value.map { it.id })

        pages.move(third.id, second.id)
        assertEquals(listOf(third.id, second.id, first.id), pages.pages.value.map { it.id })
        assertEquals(listOf(third.id, second.id, first.id), store().pages.value.map { it.id })
    }

    @Test
    fun aLinkOpensBesideItsOpenerAndClosingReturnsThere() {
        val pages = store()
        val opener = pages.open(a)
        val other = pages.open(b)
        pages.activate(opener.id)
        val link = pages.open(c, openerId = opener.id)

        assertEquals(listOf(a, c, b), pages.pages.value.map { it.url })

        assertEquals(opener.id, pages.close(link.id))
        assertEquals(listOf(opener.id, other.id), pages.pages.value.map { it.id })
    }

    @Test
    fun closingTheLastPageLeavesNothingOnScreen() {
        val pages = store()
        val page = pages.open(a)
        assertNull(pages.close(page.id))
        assertNull(pages.activeId.value)
    }

    @Test
    fun pinningAPageTakesItOutOfTheList() {
        val pages = store()
        val page = pages.open(a)
        pages.promote(page.id) { exit }

        pages.pinned(page.id, a, ::sameDocument)

        assertFalse(pages.page(page.id)!!.isKept)
        assertTrue(store().pages.value.isEmpty())
    }

    @Test
    fun aPinOfAnEarlierAddressLeavesAMovedPageKept() {
        val pages = store()
        val page = pages.open(a)
        pages.promote(page.id) { exit }
        pages.update(page.id, b, "")

        pages.pinned(page.id, a, ::sameDocument)

        assertTrue(pages.page(page.id)!!.isKept)
    }

    @Test
    fun aPagesWayBackEndsWhenItsOpenerGoesWithTheBrowser() {
        val pages = store()
        // A space's untouched tab: it is the one that does not stay.
        val opener = pages.open(a, openedFromSpace = true)
        val linked = pages.open(b, openerId = opener.id)

        pages.endSession { exit }

        assertEquals(listOf(linked.id), pages.pages.value.map { it.id })
        assertEquals(null, pages.page(linked.id)!!.openerId)
    }

    @Test
    fun leavingTheAppCountsAsUseOfThePageOnScreenOnly() {
        val pages = store()
        val idle = pages.open(a)
        val used = pages.open(b)
        val start = clock

        clock += KeptPageLifetime.DAY.millis!!
        pages.markActiveUsed()

        assertEquals(start, pages.page(idle.id)!!.lastUsedAt)
        assertEquals(clock, pages.page(used.id)!!.lastUsedAt)
    }

    @Test
    fun aLoadedPageSurvivesTheAppEndingWithoutWarning() {
        val pages = store()
        val loaded = pages.open(a)
        val blank = pages.open("")

        pages.promote(loaded.id) { exit }
        pages.promote(blank.id) { exit }

        assertEquals(listOf(loaded.id), store().pages.value.map { it.id })
    }

    @Test
    fun aFailedPinLeavesThePageItsOwn() {
        val pages = store()
        val page = pages.open(a)
        pages.markPinned(page.id, a)

        pages.unmarkPinned(page.id)

        assertEquals(null, pages.page(page.id)!!.pinnedUrl)
    }

    @Test
    fun closingTheBrowserOnlyRefreshesThePageOnScreen() {
        val pages = store()
        val idle = pages.open(a)
        val used = pages.open(b)
        val start = clock

        clock += 20 * KeptPageLifetime.DAY.millis!!
        pages.endSession { exit }
        assertEquals(start, pages.page(idle.id)!!.lastUsedAt)
        assertEquals(clock, pages.page(used.id)!!.lastUsedAt)

        clock += 10 * KeptPageLifetime.DAY.millis!!
        pages.closeExpired(KeptPageLifetime.MONTH)
        assertEquals(listOf(used.id), pages.pages.value.map { it.id })
    }

    @Test
    fun pagesCloseAfterTheChosenPeriod() {
        val pages = store()
        pages.open(a)
        pages.endSession { exit }

        clock += KeptPageLifetime.DAY.millis!! - 1
        pages.closeExpired(KeptPageLifetime.DAY)
        assertEquals(1, pages.pages.value.size)

        clock += 1
        pages.closeExpired(KeptPageLifetime.DAY)
        assertTrue(pages.pages.value.isEmpty())
        assertTrue(store().pages.value.isEmpty())
    }

    @Test
    fun pagesCloseAfterTwelveHoursWhenThatIsChosen() {
        val pages = store()
        pages.open(a)
        pages.endSession { exit }

        clock += 12 * 60 * 60 * 1000L - 1
        pages.closeExpired(KeptPageLifetime.TWELVE_HOURS)
        assertEquals(1, pages.pages.value.size)

        clock += 1
        pages.closeExpired(KeptPageLifetime.TWELVE_HOURS)
        assertTrue(pages.pages.value.isEmpty())
        assertTrue(store().pages.value.isEmpty())
    }

    @Test
    fun pagesCloseAfterThreeDaysWhenThatIsChosen() {
        val pages = store()
        pages.open(a)
        pages.endSession { exit }

        clock += 3 * 24 * 60 * 60 * 1000L - 1
        pages.closeExpired(KeptPageLifetime.THREE_DAYS)
        assertEquals(1, pages.pages.value.size)

        clock += 1
        pages.closeExpired(KeptPageLifetime.THREE_DAYS)
        assertTrue(pages.pages.value.isEmpty())
        assertTrue(store().pages.value.isEmpty())
    }

    @Test
    fun theLifetimesAreInTheMenuOrder() {
        assertEquals(
            listOf(
                KeptPageLifetime.TWELVE_HOURS,
                KeptPageLifetime.DAY,
                KeptPageLifetime.THREE_DAYS,
                KeptPageLifetime.WEEK,
                KeptPageLifetime.MONTH,
                KeptPageLifetime.NEVER,
            ),
            KeptPageLifetime.entries,
        )
    }

    @Test
    fun thePageOnScreenNeverExpires() {
        val pages = store()
        val page = pages.open(a)
        pages.promote(page.id) { exit }

        clock += 10 * KeptPageLifetime.DAY.millis!!
        pages.closeExpired(KeptPageLifetime.DAY)

        assertEquals(page.id, pages.activeId.value)
    }

    @Test
    fun pagesStayWhenNoLifetimeIsChosen() {
        val pages = store()
        val page = pages.open(a)
        pages.endSession { exit }

        clock += 365 * KeptPageLifetime.DAY.millis!!
        pages.closeExpired(KeptPageLifetime.NEVER)

        assertEquals(listOf(page.id), pages.pages.value.map { it.id })
    }

    @Test
    fun pagesCloseAfterAMonthUnlessToldOtherwise() {
        assertEquals(KeptPageLifetime.MONTH, KeptPageLifetime.fromStorage(null))
        assertEquals(KeptPageLifetime.MONTH, KeptPageLifetime.fromStorage("nonsense"))
        assertEquals(KeptPageLifetime.TWELVE_HOURS, KeptPageLifetime.fromStorage("twelve_hours"))
        assertEquals(KeptPageLifetime.DAY, KeptPageLifetime.fromStorage("day"))
        assertEquals(KeptPageLifetime.THREE_DAYS, KeptPageLifetime.fromStorage("three_days"))
        assertEquals(KeptPageLifetime.NEVER, KeptPageLifetime.fromStorage("never"))
    }

    @Test
    fun pagesStayWhenTheBrowserClosesLikeInAnyBrowser() {
        val pages = store()
        val page = pages.open(a)
        pages.endSession { exit }

        assertEquals(listOf(page.id), pages.pages.value.map { it.id })
        assertEquals(listOf(a), store().pages.value.map { it.url })
    }

    @Test
    fun aPageThatWasPinnedStaysOnceTheUserBrowsesOn() {
        val pages = store()
        val page = pages.open(a)
        pages.promote(page.id) { exit }

        pages.pinned(page.id, a, ::sameDocument)
        assertFalse(pages.page(page.id)!!.isKept)

        pages.update(page.id, b, "")
        pages.endSession { exit }
        assertEquals(listOf(page.id), pages.pages.value.map { it.id })
    }

    @Test
    fun aDamagedFileLosesTheListNotTheApp() {
        java.io.File(folder.root, "pages.json").writeText("not json")
        assertTrue(store().pages.value.isEmpty())
    }

    @Test
    fun aWriteThatFailsKeepsTheListInMemory() {
        // A file where the store's directory should be: nothing can be written.
        val blocked = java.io.File(folder.root, "blocked")
        blocked.writeText("not a directory")
        val pages = store(blocked)

        val page = pages.open(a)
        pages.promote(page.id) { exit }

        assertTrue(pages.page(page.id)!!.isKept)
        assertEquals(listOf(page.id), pages.pages.value.map { it.id })
    }

    @Test
    fun closeAllLeavesNothingOnDisk() {
        val dir = java.io.File(folder.root, "pages")
        val pages = store(dir)
        val page = pages.open(a)
        pages.promote(page.id) { exit }

        pages.closeAll()

        assertTrue(pages.pages.value.isEmpty())
        assertFalse(dir.exists())
    }

    @Test
    fun privatePagesKeepTheirOwnProfileThroughARestart() {
        val pages = listOf(
            OpenPage(id = "a", url = "https://a.example/", title = "A", keptAt = 1L, lastUsedAt = 1L, privateProfile = "private-1"),
            OpenPage(id = "b", url = "https://b.example/", title = "B", keptAt = 2L, lastUsedAt = 2L, privateProfile = "private-2"),
            OpenPage(id = "c", url = "https://c.example/", title = "C", keptAt = 3L, lastUsedAt = 3L),
        )
        val read = OpenPagesStore.decode(OpenPagesStore.encode(pages))
        assertEquals(listOf("private-1", "private-2", null), read.map { it.privateProfile })
        assertEquals(listOf(true, true, false), read.map { it.isPrivate })
    }

    @Test
    fun aPrivatePageFromBeforeProfilesGetsOneOfItsOwn() {
        val raw = """[{"id":"a","url":"https://a.example/","title":"A","keptAt":1,"lastUsedAt":1,"isPrivate":true}]"""
        assertEquals("private-a", OpenPagesStore.decode(raw).single().privateProfile)
    }
}
