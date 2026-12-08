package de.kjell.zencompanion

import androidx.compose.ui.text.input.TextFieldValue
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BrowserHistory
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.data.SearchEngine
import de.kjell.zencompanion.data.SearchEngines
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarkSaveResult
import de.kjell.zencompanion.sync.BookmarksReadOnlyException
import de.kjell.zencompanion.sync.ZEN_BOOKMARKS_READ_ONLY_MESSAGE
import de.kjell.zencompanion.sync.SpacesSyncService
import de.kjell.zencompanion.sync.SyncError
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.BrowserRepository
import de.kjell.zencompanion.ui.browser.BookmarkStore
import de.kjell.zencompanion.ui.browser.MiniBrowserViewModel
import de.kjell.zencompanion.ui.browser.MiniBrowserZoom
import de.kjell.zencompanion.ui.browser.SearchSuggestionClient
import de.kjell.zencompanion.ui.components.BookmarkDraft
import de.kjell.zencompanion.ui.components.PinDestination
import de.kjell.zencompanion.ui.screens.BrowserPageError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MiniBrowserViewModelTests {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Before
    fun setUp() {
        SearchEngines.invalidateCache()
    }

    private fun testSpace(id: String): ZenSpaces.ZenSpace = ZenSpaces.ZenSpace(
        id = id,
        name = id,
        icon = null,
        containerGuid = null,
        theme = null,
        pinned = emptyList(),
    )

    private fun newViewModel(
        repository: FakeMiniBrowserRepository = FakeMiniBrowserRepository(),
        initialUrl: String? = "https://start.example/",
        spaces: List<ZenSpaces.ZenSpace> = listOf(testSpace("s1"), testSpace("s2")),
        suggestionClient: SearchSuggestionClient = ForbiddenSuggestionClient(),
        suggestionDebounceMs: Long = 200,
        readerParseDispatcher: CoroutineDispatcher = mainDispatcherRule.testDispatcher,
        bookmarkDispatcher: CoroutineDispatcher = mainDispatcherRule.testDispatcher,
        isSignedIn: () -> Boolean = { true },
        initialDesktopSite: Boolean = false,
        initialPageZoom: Float = MiniBrowserZoom.default,
    ) = MiniBrowserViewModel(
        repository = repository,
        initialUrl = initialUrl,
        initialTitle = "Start",
        spaces = spaces,
        currentSpaceId = "s1",
        suggestionClient = suggestionClient,
        suggestionDebounceMs = suggestionDebounceMs,
        readerParseDispatcher = readerParseDispatcher,
        bookmarkDispatcher = bookmarkDispatcher,
        isSignedIn = isSignedIn,
        initialDesktopSite = initialDesktopSite,
        initialPageZoom = initialPageZoom,
    )

    @Test
    fun theSaveTileReadsWhetherThePageIsSaved() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore()
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()

        assertFalse(vm.state.value.bookmarked)

        store.marked = true
        vm.refreshBookmarkState()
        runCurrent()

        assertTrue(vm.state.value.bookmarked)
    }

    @Test
    fun aDraftStartsAtThePlaceThePageIsSaved() = runTest(mainDispatcherRule.testDispatcher) {
        val savedAt = BookmarkDestination(BookmarksSource.ZEN, "folder-1")
        val store = FakeBookmarkStore(
            sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN),
        )
        store.marked = true
        store.destinationBySource = mapOf(BookmarksSource.ZEN to savedAt)
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()

        val draft = vm.makeBookmarkDraft()

        assertEquals("Start", draft?.title)
        assertEquals("https://start.example/", draft?.url)
        assertEquals(savedAt, draft?.destination)
        assertEquals(savedAt, draft?.existing)
        assertEquals(listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN), draft?.sources)
    }

    /** After sign-in, Save can open before the bookmarks page ever cached Zen. */
    @Test
    fun aDraftLoadsZenFoldersWhenNothingIsCached() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore(sources = listOf(BookmarksSource.ZEN))
        store.treesBySource = mapOf(BookmarksSource.ZEN to emptyList())
        store.fetchedTrees = mapOf(
            BookmarksSource.ZEN to listOf(
                BookmarkNode(id = "folder-1", kind = BookmarkNodeKind.FOLDER, title = "Work"),
            ),
        )
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()

        val draft = vm.makeBookmarkDraft()

        assertEquals("the cache miss costs one read", 1, store.treeFetches)
        assertEquals(listOf("folder-1"), draft?.trees?.get(BookmarksSource.ZEN)?.map { it.id })
    }

    /**
     * F38: the fetch can bring a bookmark the cache missed. The draft must see
     * it as saved, or Save would make a second copy instead of moving it.
     */
    @Test
    fun aDraftFindsASavedPageTheFetchBrought() = runTest(mainDispatcherRule.testDispatcher) {
        val savedAt = BookmarkDestination(BookmarksSource.ZEN, "folder-1")
        val store = FakeBookmarkStore(sources = listOf(BookmarksSource.ZEN))
        store.treesBySource = mapOf(BookmarksSource.ZEN to emptyList())
        store.fetchedTrees = mapOf(
            BookmarksSource.ZEN to listOf(
                BookmarkNode(id = "folder-1", kind = BookmarkNodeKind.FOLDER, title = "Work"),
            ),
        )
        store.destinationBySource = mapOf(BookmarksSource.ZEN to savedAt)
        store.destinationNeededFetch = true
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()

        val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")

        assertEquals("the page the fetch brought is saved already", savedAt, draft.existing)
        assertEquals(savedAt, draft.destination)
        assertNull(vm.commitBookmark(draft.copy(destination = BookmarkDestination(BookmarksSource.ZEN, "folder-1"))))
        assertTrue("a saved page is moved, never saved again", store.saved.isEmpty())
        assertTrue(store.moves.isEmpty())
        assertEquals("the matching place is confirmed", listOf(savedAt), store.confirmations)
    }

    /**
     * F39: the fallback title belongs to the URL captured beside it. A page
     * that navigates while the trees read waits must not name the draft with
     * the new page's title.
     */
    @Test
    fun aDraftKeepsTheTitleOfTheUrlItCaptured() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore()
        store.treesGate = CompletableDeferred()
        val vm = newViewModel(initialUrl = "https://a.example/")
        vm.installBookmarks(store)
        runCurrent()

        var draft: BookmarkDraft? = null
        val job = launch { draft = vm.makeBookmarkDraft() }
        runCurrent()
        assertEquals("the draft waits for the trees read", 1, store.treeFetches)

        // The page moves on while the draft is still waiting.
        vm.onCurrentUrlChange("https://b.example/")
        vm.onCurrentTitleChange("Page B")
        store.treesGate?.complete(Unit)
        runCurrent()
        job.join()

        assertEquals("https://a.example/", draft?.url)
        assertEquals("Start", draft?.title)
    }

    /** F40: an ALREADY_SAVED answer still lands the copy in the chosen place. */
    @Test
    fun aSaveThatWasAlreadySavedConfirmsThePlacement() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore(result = BookmarkSaveResult.ALREADY_SAVED)
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()
        val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")
        val chosen = BookmarkDestination(BookmarksSource.LOCAL, "folder-1")

        assertNull(vm.commitBookmark(draft.copy(destination = chosen)))

        assertEquals(listOf(chosen), store.confirmations)
        assertEquals("the save itself still ran once", 1, store.saved.size)
        assertTrue("a write to the chosen place is not a move", store.moves.isEmpty())
    }

    /** F40: a placement that cannot be confirmed keeps the sheet's error. */
    @Test
    fun aFailedPlacementConfirmationReturnsTheError() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore(result = BookmarkSaveResult.ALREADY_SAVED)
        store.confirmFailure = IllegalStateException("copy is gone")
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()
        val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")

        val failure = vm.commitBookmark(draft)

        assertEquals("copy is gone", failure)
        assertFalse(vm.state.value.bookmarkBusy)
    }

    /** A matching saved place is confirmed against the source, never assumed. */    @Test
    fun aDraftWhosePlaceMatchesIsConfirmed() = runTest(mainDispatcherRule.testDispatcher) {
        val savedAt = BookmarkDestination(BookmarksSource.ZEN, "folder-1")
        val store = FakeBookmarkStore(sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN))
        store.marked = true
        store.destinationBySource = mapOf(BookmarksSource.ZEN to savedAt)
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()
        val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")

        assertNull(vm.commitBookmark(draft.copy(destination = savedAt)))

        assertEquals(listOf(savedAt), store.confirmations)
        assertTrue("a matching place is not moved", store.moves.isEmpty())
    }

    @Test
    fun aDraftFallsBackToTheLastUsedPlace() = runTest(mainDispatcherRule.testDispatcher) {
        val last = BookmarkDestination(BookmarksSource.ZEN, "folder-2")
        val store = FakeBookmarkStore(
            sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN),
        )
        store.lastDestination = last
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()

        val draft = vm.makeBookmarkDraft()

        assertEquals(last, draft?.destination)
        assertNull("a new bookmark has no existing place", draft?.existing)
    }

    @Test
    fun aDraftNeedsAPageAndASource() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore(sources = emptyList())
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()

        assertNull(vm.makeBookmarkDraft())

        val blank = newViewModel(initialUrl = "about:blank")
        blank.installBookmarks(FakeBookmarkStore())
        runCurrent()

        assertNull("only http(s) pages can be bookmarked", blank.makeBookmarkDraft())
    }

    @Test
    fun committingANewBookmarkSavesTheEditedTitleTrimmed() =
        runTest(mainDispatcherRule.testDispatcher) {
            val store = FakeBookmarkStore()
            val vm = newViewModel()
            vm.installBookmarks(store)
            runCurrent()
            val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")

            val failure = vm.commitBookmark(
                draft.copy(title = "  Edited Title  ", destination = BookmarkDestination(BookmarksSource.LOCAL)),
            )

            assertNull(failure)
            assertEquals(listOf("https://start.example/" to "Edited Title"), store.saved)
            assertEquals(listOf(BookmarkDestination(BookmarksSource.LOCAL)), store.destinations)
            assertTrue(vm.state.value.bookmarked)
            assertFalse(vm.state.value.bookmarkBusy)
            assertTrue("a save never moves", store.moves.isEmpty())
        }

    @Test
    fun committingASavedPageMovesItInsteadOfSavingAgain() =
        runTest(mainDispatcherRule.testDispatcher) {
            val local = BookmarkDestination(BookmarksSource.LOCAL)
            val zenFolder = BookmarkDestination(BookmarksSource.ZEN, "folder-1")
            val store = FakeBookmarkStore(
                sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN),
            )
            store.marked = true
            store.destinationBySource = mapOf(BookmarksSource.LOCAL to local)
            val vm = newViewModel()
            vm.installBookmarks(store)
            runCurrent()

            val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")
            assertEquals(local, draft.existing)

            val failure = vm.commitBookmark(draft.copy(destination = zenFolder))

            assertNull(failure)
            assertEquals(listOf(Triple("https://start.example/", local, zenFolder)), store.moves)
            assertTrue("a moved bookmark is never saved again", store.saved.isEmpty())
            assertTrue(vm.state.value.bookmarked)
            assertFalse(vm.state.value.bookmarkBusy)
        }

    @Test
    fun committingASavedPageInTheSamePlaceWritesNothing() =
        runTest(mainDispatcherRule.testDispatcher) {
            val local = BookmarkDestination(BookmarksSource.LOCAL)
            val store = FakeBookmarkStore()
            store.marked = true
            store.destinationBySource = mapOf(BookmarksSource.LOCAL to local)
            val vm = newViewModel()
            vm.installBookmarks(store)
            runCurrent()

            val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")
            val failure = vm.commitBookmark(draft)

            assertNull(failure)
            assertTrue(store.saved.isEmpty())
            assertTrue(store.moves.isEmpty())
            assertTrue(vm.state.value.bookmarked)
        }

    /** A saved page keeps its own name: moving it must not save the page title. */
    @Test
    fun aDraftForASavedPageKeepsItsSavedTitle() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore(sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN))
        store.marked = true
        store.destinationBySource = mapOf(BookmarksSource.LOCAL to BookmarkDestination(BookmarksSource.LOCAL))
        store.titlesBySource = mapOf(BookmarksSource.LOCAL to "Custom name")
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()

        val draft = vm.makeBookmarkDraft()

        assertEquals("Custom name", draft?.title)
        assertTrue("the page is saved, so the sheet only moves it", draft?.existing != null)
    }

    /** A recreation cancels the replaceable composition's commit; the shared
     * page must not stay blocked on a busy flag it never clears. */
    @Test
    fun aCancelledCommitClearsTheBusyFlag() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore()
        store.saveGate = CompletableDeferred()
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()
        val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")

        val job = launch { vm.commitBookmark(draft) }
        runCurrent()
        assertTrue(vm.state.value.bookmarkBusy)

        job.cancel()
        runCurrent()

        assertFalse(vm.state.value.bookmarkBusy)
    }

    @Test
    fun aFailedSaveReturnsTheErrorText() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore(failure = BookmarksReadOnlyException())
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()
        val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")

        val failure = vm.commitBookmark(draft)

        assertEquals(ZEN_BOOKMARKS_READ_ONLY_MESSAGE, failure)
        assertFalse(vm.state.value.bookmarked)
        assertFalse(vm.state.value.bookmarkBusy)
    }

    @Test
    fun noEffectiveSourceMeansNoBookmarking() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore(sources = emptyList())
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()

        assertFalse(vm.canBookmark)
        assertNull(vm.makeBookmarkDraft())
    }

    /** A save whose post-write Zen refresh fails keeps the saved flag set. */
    @Test
    fun aFailedPostWriteRefreshKeepsTheSavedFlag() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore(refreshSucceeds = false, staleAfterWrite = true)
        val vm = newViewModel()
        vm.installBookmarks(store)
        runCurrent()
        val draft = vm.makeBookmarkDraft() ?: error("a draft is expected")

        val failure = vm.commitBookmark(draft)

        assertNull(failure)
        assertEquals(listOf("https://start.example/" to "Start"), store.saved)
        assertTrue("a failed refresh must not flip the Save tile back", vm.state.value.bookmarked)
        assertFalse(vm.state.value.bookmarkBusy)
    }

    @Test
    fun aNewPageReadsItsOwnBookmarkState() = runTest(mainDispatcherRule.testDispatcher) {
        val store = FakeBookmarkStore()
        val vm = newViewModel()
        vm.installBookmarks(store)
        store.marked = true

        vm.onCurrentUrlChange("https://other.example/page")
        runCurrent()

        assertTrue(vm.state.value.bookmarked)
    }

    @Test
    fun signedOutNeverOpensThePinBanner() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository = repository, isSignedIn = { false })

        vm.triggerPinBanner()

        assertFalse(vm.state.value.showPinBanner)
        assertFalse(vm.allowsNormalTabs)
        vm.commitPendingPinSave()
        advanceTimeBy(10_000)
        runCurrent()
        assertTrue(repository.added.isEmpty())
    }

    @Test
    fun aFailedLoadShowsThePanelForTheFailedAddress() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        vm.onPageLoadFailed(BrowserPageError.HOST_NOT_FOUND, "https://wikipeida.org/")

        assertEquals(BrowserPageError.HOST_NOT_FOUND, vm.state.value.pageError)
        assertEquals("https://wikipeida.org/", vm.state.value.failedUrl)
        // WebView's own error page title never becomes the page title.
        vm.onCurrentTitleChange("Webpage not available")
        assertEquals("Start", vm.state.value.currentTitle)
    }

    @Test
    fun aNewLoadClearsThePanel() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        vm.onPageLoadFailed(BrowserPageError.NOT_RESPONDING, "https://slow.example/")
        vm.clearPageError()

        assertNull(vm.state.value.pageError)
        assertEquals("", vm.state.value.failedUrl)
    }

    @Test
    fun theAddressFieldShowsTheFailedAddressWhileThePanelIsUp() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(initialUrl = "https://start.example/")
        vm.onPageLoadFailed(BrowserPageError.HOST_NOT_FOUND, "https://bad.example/")

        // Opening the field hands over the address that failed, not the page
        // underneath it.
        vm.onAddressFocusChange(true)
        assertEquals("https://bad.example/", vm.state.value.addressText.text)

        vm.clearPageError()
        vm.endAddressEdit()
        vm.onAddressFocusChange(true)
        assertEquals("https://start.example/", vm.state.value.addressText.text)
    }

    @Test
    fun revealingThePageUnderneathRestoresItsAddress() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        vm.onPageLoadFailed(BrowserPageError.INSECURE, "https://expired.badssl.com/")
        vm.onCurrentUrlChange("https://expired.badssl.com/")

        vm.revealPage("https://example.com/")

        assertNull(vm.state.value.pageError)
        assertEquals("https://example.com/", vm.state.value.currentUrl)
    }

    @Test
    fun searchUsesTheHostThatCouldNotBeFound() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        assertEquals("", vm.searchForFailedHost())

        vm.onPageLoadFailed(BrowserPageError.HOST_NOT_FOUND, "https://wikipeida.org/wiki/Aurora")

        assertEquals(SearchEngines.current.formatQuery("wikipeida.org"), vm.searchForFailedHost())
    }

    @Test
    fun submitAddressResolvesUrlsAndSearchQueries() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()

        assertEquals("https://example.com", vm.submitAddress("example.com"))
        assertEquals("https://example.com", vm.submitAddress("https://example.com"))
        assertEquals("", vm.submitAddress("   "))
        assertEquals(
            SearchEngine.DUCKDUCKGO.formatQuery("hello world"),
            vm.submitAddress("hello world"),
        )
    }

    @Test
    fun bannerTimerCommitsAndHidesAfterFiveSeconds() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository)

        vm.triggerPinBanner()
        assertTrue(vm.state.value.showPinBanner)

        advanceTimeBy(4_999)
        runCurrent()
        assertTrue(repository.added.isEmpty())

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, repository.added.size)
        assertFalse(vm.state.value.showPinBanner)
        assertEquals("https://start.example/", repository.added[0].url)
        assertEquals("s1", repository.added[0].spaceId)
    }

    @Test
    fun menuOpenCancelsTimerAndDismissRestartsWith1500ms() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository)

        vm.triggerPinBanner()
        vm.onMenuWillOpen()

        advanceTimeBy(10_000)
        runCurrent()
        assertTrue(repository.added.isEmpty())
        assertTrue(vm.state.value.showPinBanner)

        vm.onMenuDidDismiss()
        advanceTimeBy(1_499)
        runCurrent()
        assertTrue(repository.added.isEmpty())

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, repository.added.size)
        assertFalse(vm.state.value.showPinBanner)
    }

    @Test
    fun destinationChangeRestartsWith1200ms() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository)

        vm.triggerPinBanner()
        vm.changePinDestination(PinDestination(spaceId = "s2"))

        advanceTimeBy(1_200)
        runCurrent()
        assertEquals(1, repository.added.size)
        assertEquals("s2", repository.added[0].spaceId)
    }

    @Test
    fun backPrecedenceHandlesMenusFocusHistoryThenDismiss() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository)
        vm.onAddressFocusChange(true)
        vm.triggerPinBanner()
        vm.onSpaceMenuOpenChange(true)

        assertEquals(MiniBrowserViewModel.BackAction.Handled, vm.onBackPressed(webViewCanGoBack = false))
        assertFalse(vm.state.value.isSpaceMenuOpen)

        assertEquals(MiniBrowserViewModel.BackAction.ClearAddressFocus, vm.onBackPressed(webViewCanGoBack = false))
        assertFalse(vm.state.value.isAddressFocused)

        assertEquals(MiniBrowserViewModel.BackAction.GoBack, vm.onBackPressed(webViewCanGoBack = true))

        assertEquals(MiniBrowserViewModel.BackAction.Dismiss, vm.onBackPressed(webViewCanGoBack = false))
        assertEquals(1, repository.added.size)

        // Drain the banner timer still scheduled from the trigger.
        advanceTimeBy(1_000)
        runCurrent()
    }

    @Test
    fun pinSaveUsesDocumentTitleInsteadOfTheUrl() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository)
        vm.onCurrentTitleChange("https://start.example/")
        vm.documentTitle = { "Real Page" }

        vm.triggerPinBanner()
        vm.commitPendingPinSave()
        runCurrent()

        assertEquals("Real Page", repository.added.first().title)
        advanceTimeBy(5_000)
        runCurrent()
    }

    @Test
    fun urlShapedTitleDoesNotReplaceARealTitle() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        vm.onCurrentTitleChange("Real Page")
        vm.onCurrentTitleChange("https://start.example/")
        assertEquals("Real Page", vm.state.value.currentTitle)
    }

    @Test
    fun emptySpacesNeverTriggerBannerOrWrite() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository, spaces = emptyList())

        vm.triggerPinBanner()
        assertFalse(vm.state.value.showPinBanner)

        vm.commitPendingPinSave()
        advanceTimeBy(10_000)
        runCurrent()
        assertTrue(repository.added.isEmpty())
    }

    @Test
    fun normalSaveTargetsSpaceRootAndShowsFallbackNotice() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository(
            saveKind = SaveKind.NORMAL,
            fallBackToPinned = true,
            capability = ZenSpaces.NormalTabsCapability.ENABLED,
        )
        val vm = newViewModel(repository)

        assertTrue(vm.state.value.hideFolders)
        vm.changePinDestination(PinDestination(spaceId = "s2", folderId = "folder-1"))
        assertEquals(PinDestination(spaceId = "s2"), vm.state.value.pinnedDestination)

        vm.triggerPinBanner()
        vm.commitPendingPinSave()
        runCurrent()

        assertEquals(1, repository.added.size)
        assertEquals(SaveKind.NORMAL, repository.added[0].kind)
        assertEquals("s2", repository.added[0].spaceId)
        assertNull(repository.added[0].folderId)
        assertEquals(MiniBrowserViewModel.Notice(R.string.save_fallback_normal_off), vm.state.value.notice)

        advanceTimeBy(6_000)
        runCurrent()
        assertNull(vm.state.value.notice)

        // Drain the banner timer still scheduled from the trigger.
        advanceTimeBy(5_000)
        runCurrent()
    }

    @Test
    fun navigatingAwayCommitsThePinnedPage() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository, initialUrl = "https://pin.example/a")
        vm.onCurrentTitleChange("Page A")

        vm.triggerPinBanner()
        vm.onCurrentTitleChange("Page B")
        vm.onCurrentUrlChange("https://pin.example/b")
        runCurrent()

        assertEquals(listOf("https://pin.example/a"), repository.added.map { it.url })
        assertEquals("Page A", repository.added[0].title)
        assertFalse(vm.state.value.showPinBanner)

        // The banner timer must not save a second time.
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(1, repository.added.size)
    }

    @Test
    fun pinFailureShowsNotice() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository(failure = SyncError.Conflict())
        val vm = newViewModel(repository)

        vm.triggerPinBanner()
        vm.commitPendingPinSave()
        runCurrent()

        assertEquals(
            MiniBrowserViewModel.Notice(R.string.browser_pin_failed, R.string.error_conflict),
            vm.state.value.notice,
        )
        advanceTimeBy(6_000)
        runCurrent()
    }

    @Test
    fun pinKindStartsFromTheSettingAndCanChange() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository)

        vm.triggerPinBanner()
        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)

        vm.selectPinSaveKind(SaveKind.NORMAL)
        assertEquals(SaveKind.NORMAL, vm.state.value.saveKind)

        vm.commitPendingPinSave()
        runCurrent()

        assertEquals(SaveKind.NORMAL, repository.added.single().kind)
    }

    @Test
    fun normalKindNeedsTheCapability() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository(
            saveKind = SaveKind.NORMAL,
            capability = ZenSpaces.NormalTabsCapability.DISABLED,
        )
        val vm = newViewModel(repository)

        vm.triggerPinBanner()
        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)

        vm.selectPinSaveKind(SaveKind.NORMAL)
        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)
    }

    @Test
    fun pinKindIsNotPersisted() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository)

        vm.triggerPinBanner()
        vm.selectPinSaveKind(SaveKind.NORMAL)
        vm.commitPendingPinSave()

        // The next save starts from the setting again.
        vm.triggerPinBanner()
        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)

        advanceTimeBy(5_000)
        runCurrent()
    }

    @Test
    fun aSavedPinReportsItsAddress() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository)
        val started = mutableListOf<String>()
        val pinned = mutableListOf<String>()
        vm.onPinStarted = { started += it }
        vm.onPinned = { pinned += it }

        vm.triggerPinBanner()
        vm.commitPendingPinSave()
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(1, started.size)
        assertEquals(started, pinned)
    }

    @Test
    fun aNewAddressAndTitleReachTheOpenPages() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(FakeMiniBrowserRepository())
        val changes = mutableListOf<Pair<String, String>>()
        vm.onPageChange = { url, title -> changes += url to title }

        vm.onCurrentUrlChange("https://next.example/")
        vm.onCurrentTitleChange("Next page")

        assertEquals(
            listOf("https://next.example/" to "", "https://next.example/" to "Next page"),
            changes,
        )
    }

    @Test
    fun deferredPinSaveRunsOnlyOnce() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeMiniBrowserRepository()
        val vm = newViewModel(repository)

        vm.triggerPinBanner()
        vm.commitPendingPinSave()
        vm.commitPendingPinSave()

        assertEquals(1, repository.added.size)

        // Drain the banner timer still scheduled from the trigger.
        advanceTimeBy(5_000)
        runCurrent()
    }

    @Test
    fun urlInputDoesNotRequestSuggestions() = runTest(mainDispatcherRule.testDispatcher) {
        val client = RecordingSuggestionClient()
        val vm = newViewModel(initialUrl = null, suggestionClient = client)
        vm.onAddressFocusChange(true)

        listOf(
            "https://example.com/private",
            "http://example.com/foo bar",
            "example.com",
            "   ",
        ).forEach { text ->
            vm.onAddressTextChange(TextFieldValue(text))
            advanceTimeBy(1_000)
            runCurrent()
        }

        assertTrue(client.requested.isEmpty())
        assertTrue(vm.state.value.suggestions.isEmpty())
    }

    @Test
    fun searchQueryRequestsSuggestionsAfterDebounce() = runTest(mainDispatcherRule.testDispatcher) {
        val client = RecordingSuggestionClient("""["zen",["zen browser","zen browser download"]]""")
        val vm = newViewModel(initialUrl = null, suggestionClient = client)
        vm.onAddressFocusChange(true)
        vm.onAddressTextChange(TextFieldValue("zen browser"))

        advanceTimeBy(199)
        runCurrent()
        assertTrue(client.requested.isEmpty())

        advanceTimeBy(20)
        runCurrent()
        assertEquals(1, client.requested.size)
        assertTrue(client.requested.single().contains("q=zen+browser"))
        assertEquals(listOf("zen browser", "zen browser download"), vm.state.value.suggestions)
    }

    @Test
    fun theAnswerAddsToTheHistoryInsteadOfReplacingIt() = runTest(mainDispatcherRule.testDispatcher) {
        BrowserHistory.clear()
        BrowserHistory.record("https://news.ycombinator.com", "Hacker News")
        // The engine names the page the history already has: one row, not two.
        val client = RecordingSuggestionClient("""["news",["news today","hacker news","news live"]]""")
        val vm = newViewModel(initialUrl = null, suggestionClient = client)
        vm.onAddressFocusChange(true)
        vm.onAddressTextChange(TextFieldValue("news"))

        assertEquals(
            listOf("history:https://news.ycombinator.com"),
            vm.state.value.suggestionRows.map { it.id },
        )

        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(
            listOf("Hacker News", "news today", "news live"),
            vm.state.value.suggestionRows.map { it.text },
        )
        assertEquals(
            "https://news.ycombinator.com",
            vm.state.value.suggestionRows.first().visit?.url,
        )

        // The next keystroke's answer must not push the page out either.
        vm.onAddressTextChange(TextFieldValue("news y"))
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("https://news.ycombinator.com", vm.state.value.suggestionRows.first().visit?.url)

        BrowserHistory.clear()
    }

    @Test
    fun changingToAUrlCancelsThePendingQuery() = runTest(mainDispatcherRule.testDispatcher) {
        val client = RecordingSuggestionClient()
        val vm = newViewModel(
            initialUrl = null,
            suggestionClient = client,
            suggestionDebounceMs = 30_000,
        )
        vm.onAddressFocusChange(true)
        vm.onAddressTextChange(TextFieldValue("hello"))
        advanceTimeBy(100)
        vm.onAddressTextChange(TextFieldValue("https://secret.example/path"))
        advanceTimeBy(30_000)
        runCurrent()

        assertTrue(client.requested.isEmpty())
        assertTrue(vm.state.value.suggestions.isEmpty())
    }

    @Test
    fun customEngineDoesNotRequestSuggestions() = runTest(mainDispatcherRule.testDispatcher) {
        SearchEngines.current = SearchEngine(
            id = "kagi",
            displayName = "Kagi",
            template = "https://kagi.com/search?q={query}",
            isBuiltIn = false,
        )
        val client = RecordingSuggestionClient()
        val vm = newViewModel(initialUrl = null, suggestionClient = client)
        vm.onAddressFocusChange(true)
        vm.onAddressTextChange(TextFieldValue("hello"))
        advanceTimeBy(1_000)
        runCurrent()

        assertTrue(client.requested.isEmpty())
    }

    @Test
    fun closingTheFieldDropsTheList() = runTest(mainDispatcherRule.testDispatcher) {
        val client = RecordingSuggestionClient("""["zen",["zen browser"]]""")
        val vm = newViewModel(initialUrl = null, suggestionClient = client)
        vm.onAddressFocusChange(true)
        vm.onAddressTextChange(TextFieldValue("zen"))

        advanceTimeBy(500)
        runCurrent()
        assertEquals(listOf("zen browser"), vm.state.value.suggestions)

        vm.endAddressEdit()
        assertTrue(vm.state.value.suggestions.isEmpty())
    }

    @Test
    fun selectedSuggestionSearchesAndClosesTheList() = runTest(mainDispatcherRule.testDispatcher) {
        val client = RecordingSuggestionClient("""["zen",["zen browser"]]""")
        val vm = newViewModel(initialUrl = null, suggestionClient = client)
        vm.onAddressFocusChange(true)
        vm.onAddressTextChange(TextFieldValue("zen"))
        advanceTimeBy(500)
        runCurrent()

        val target = vm.selectSuggestion("node.js")
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(SearchEngine.DUCKDUCKGO.searchURL("node.js"), target)
        assertTrue(vm.state.value.suggestions.isEmpty())
        // The text write that follows a pick must not start another lookup.
        assertEquals(1, client.requested.size)
    }

    @Test
    fun aNewPageStartsWithTheSettingsDisplayChoices() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(initialDesktopSite = true, initialPageZoom = 1.15f)

        assertTrue(vm.state.value.requestsDesktopSite)
        assertEquals(1.15f, vm.state.value.pageZoom, 0.001f)
    }

    @Test
    fun theZoomReadoutResetsBackToOneHundredPercent() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()

        vm.zoomIn()
        vm.zoomIn()
        assertEquals(1.2f, vm.state.value.pageZoom, 0.001f)

        vm.resetPageZoom()
        assertEquals(MiniBrowserZoom.default, vm.state.value.pageZoom, 0.001f)
        assertFalse(MiniBrowserZoom.canReset(vm.state.value.pageZoom))
    }

    @Test
    fun aReaderAnswerForThePageOnScreenOpensTheReader() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        val payload = CompletableDeferred<String?>()
        var requests = 0
        vm.readerPayload = {
            requests++
            payload.await()
        }

        vm.toggleReader()
        assertTrue(vm.state.value.readerLoading)

        payload.complete("""{"title":"Old page","blocks":[{"kind":"p","text":"Body"}]}""")
        runCurrent()

        assertEquals(1, requests)
        assertEquals("Old page", vm.state.value.readerArticle?.title)
        assertEquals("Body", vm.state.value.readerArticle?.blocks?.single()?.text)
        assertFalse(vm.state.value.readerLoading)
    }

    @Test
    fun aReaderAnswerForAnOldPageIsDropped() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(initialUrl = "https://start.example/")
        val payload = CompletableDeferred<String?>()
        var requests = 0
        vm.readerPayload = {
            requests++
            payload.await()
        }

        vm.toggleReader()
        assertTrue(vm.state.value.readerLoading)

        // The page moves on while the extraction is still under way.
        vm.onCurrentUrlChange("https://next.example/")
        payload.complete("""{"title":"Old page","blocks":[{"kind":"p","text":"Body"}]}""")
        runCurrent()

        assertEquals(1, requests)
        assertNull(vm.state.value.readerArticle)
        assertFalse(vm.state.value.readerLoading)
        // Not even the "no article" notice belongs to a page that is gone.
        assertNull(vm.state.value.notice)
    }

    @Test
    fun aReaderAnswerAfterTheReaderClosedStaysClosed() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        val payload = CompletableDeferred<String?>()
        var requests = 0
        vm.readerPayload = {
            requests++
            payload.await()
        }

        vm.toggleReader()
        assertTrue(vm.state.value.readerLoading)
        vm.closeReader()
        assertFalse(vm.state.value.readerLoading)
        payload.complete("""{"title":"Old page","blocks":[{"kind":"p","text":"Body"}]}""")
        runCurrent()

        assertEquals(1, requests)
        assertNull(vm.state.value.readerArticle)
        assertFalse(vm.state.value.readerLoading)
        assertNull(vm.state.value.notice)
    }
}

private class RecordingSuggestionClient(
    private val body: String = "[]",
) : SearchSuggestionClient {
    val requested = mutableListOf<String>()

    override suspend fun fetch(url: String): String {
        requested += url
        return body
    }
}

private class ForbiddenSuggestionClient : SearchSuggestionClient {
    override suspend fun fetch(url: String): String {
        error("suggest request was not allowed: $url")
    }
}

private class FakeMiniBrowserRepository(
    var saveKind: SaveKind = SaveKind.PINNED,
    var fallBackToPinned: Boolean = false,
    var failure: Exception? = null,
    var capability: ZenSpaces.NormalTabsCapability = ZenSpaces.NormalTabsCapability.ENABLED,
) : BrowserRepository {
    data class AddedTab(
        val url: String,
        val title: String,
        val spaceId: String,
        val folderId: String?,
        val kind: SaveKind,
    )

    val added = mutableListOf<AddedTab>()

    override val cachedSnapshot: ZenSpaces.ZenSnapshot?
        get() = ZenSpaces.ZenSnapshot(emptyList()).copy(normalTabsCapability = capability)

    override fun lastSpaceId(): String? = null

    override fun setLastSpaceId(id: String?) = Unit

    override suspend fun refresh(): ZenSpaces.ZenSnapshot = ZenSpaces.ZenSnapshot(emptyList())

    override suspend fun addTab(
        url: String,
        title: String,
        spaceId: String,
        folderId: String?,
        kind: SaveKind,
    ): SpacesSyncService.AddTabOutcome {
        added += AddedTab(url, title, spaceId, folderId, kind)
        failure?.let { throw it }
        val effective = if (fallBackToPinned) SaveKind.PINNED else kind
        return SpacesSyncService.AddTabOutcome(
            recordId = "tab-${added.size}",
            kind = effective,
            fellBackToPinned = fallBackToPinned,
        )
    }

    override suspend fun deleteTab(id: String) = Unit

    override suspend fun renameTab(id: String, label: String) = Unit

    override suspend fun moveTab(id: String, spaceId: String, folderId: String?) = Unit

    override suspend fun pinTab(id: String, spaceId: String) = Unit

    override fun isDemo(): Boolean = false

    override fun saveKind(): SaveKind = saveKind
}

/** The Save tile's bookmarks, in memory: no Context, no files. */
private class FakeBookmarkStore(
    var result: BookmarkSaveResult = BookmarkSaveResult.SAVED,
    var failure: Exception? = null,
    /** False makes the post-write refresh fail, as a Zen fetch error does. */
    var refreshSucceeds: Boolean = true,
    /** True models the Zen cache: a write does not update it, only a refresh does. */
    var staleAfterWrite: Boolean = false,
    var sources: List<BookmarksSource> = listOf(BookmarksSource.LOCAL),
) : BookmarkStore {
    var marked = false
    /** Where each source holds the page, as a real store's cache would say. */
    var destinationBySource: Map<BookmarksSource, BookmarkDestination> = emptyMap()
    /** The saved title each source holds the page under, for a move-only sheet. */
    var titlesBySource: Map<BookmarksSource, String> = emptyMap()
    /** The place the last save used, handed back as the default. */
    var lastDestination: BookmarkDestination? = null
    /** Holds [save] until a test releases it (or cancels the write). */
    var saveGate: CompletableDeferred<Unit>? = null
    val saved = mutableListOf<Pair<String, String>>()
    val destinations = mutableListOf<BookmarkDestination>()
    val moves = mutableListOf<Triple<String, BookmarkDestination, BookmarkDestination>>()
    /** Destinations whose placement the sheet confirmed rather than moved to. */
    val confirmations = mutableListOf<BookmarkDestination>()
    /** The cache-only trees: an empty Zen list models "nothing cached yet". */
    var treesBySource: Map<BookmarksSource, List<BookmarkNode>> = emptyMap()
    /** What the network read hands back when the cache had no Zen tree. */
    var fetchedTrees: Map<BookmarksSource, List<BookmarkNode>> = emptyMap()
    var treeFetches = 0
    /** Holds [treesFetched] until a test releases it, to move the page meanwhile. */
    var treesGate: CompletableDeferred<Unit>? = null
    /** True models a page the cache misses: only a fetch makes it visible. */
    var destinationNeededFetch = false
    /** Thrown by [confirmPlacement] instead of confirming, when set. */
    var confirmFailure: Exception? = null

    override fun effectiveSources(): List<BookmarksSource> = sources

    override fun isBookmarked(url: String): Boolean = marked

    override fun defaultDestination(): BookmarkDestination? =
        lastDestination ?: sources.firstOrNull()?.let { BookmarkDestination(it) }

    override fun destination(url: String, source: BookmarksSource): BookmarkDestination? =
        destinationBySource[source]?.takeIf { !destinationNeededFetch || treeFetches > 0 }

    override fun storedTitle(url: String, source: BookmarksSource): String? =
        titlesBySource[source]

    override suspend fun save(url: String, title: String, destination: BookmarkDestination): BookmarkSaveResult {
        saveGate?.await()
        failure?.let { throw it }
        saved += url to title
        destinations += destination
        if (!staleAfterWrite) marked = true
        return result
    }

    override suspend fun move(url: String, title: String, from: BookmarkDestination, to: BookmarkDestination) {
        failure?.let { throw it }
        moves += Triple(url, from, to)
        if (!staleAfterWrite) destinationBySource = destinationBySource + (to.source to to)
    }

    override fun trees(): Map<BookmarksSource, List<BookmarkNode>> = treesBySource

    override suspend fun treesFetched(): Map<BookmarksSource, List<BookmarkNode>> {
        treeFetches++
        treesGate?.await()
        return fetchedTrees.ifEmpty { trees() }
    }

    override suspend fun confirmPlacement(
        url: String,
        title: String,
        destination: BookmarkDestination,
    ) {
        confirmFailure?.let { throw it }
        failure?.let { throw it }
        confirmations += destination
    }

    override suspend fun refresh(): Boolean {
        if (!refreshSucceeds) return false
        // A successful re-read is what brings a cached tree up to date.
        if (staleAfterWrite) marked = saved.isNotEmpty()
        return true
    }
}
