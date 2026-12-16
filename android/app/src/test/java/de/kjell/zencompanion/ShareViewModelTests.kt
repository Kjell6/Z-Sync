package de.kjell.zencompanion

import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.data.SavedPage
import de.kjell.zencompanion.share.SharePhase
import de.kjell.zencompanion.share.ShareRepository
import de.kjell.zencompanion.share.ShareViewModel
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarkSaveResult
import de.kjell.zencompanion.sync.BookmarksReadOnlyException
import de.kjell.zencompanion.sync.SpacesSyncService
import de.kjell.zencompanion.sync.SyncError
import de.kjell.zencompanion.sync.ZEN_BOOKMARKS_READ_ONLY_MESSAGE
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.components.PinDestination
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShareViewModelTests {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun cachedSnapshotStartsInPick() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val vm = ShareViewModel(
            repository = FakeShareRepository(
                signedIn = true,
                cached = ZenSpaces.ZenSnapshot(listOf(space)),
                fresh = ZenSpaces.ZenSnapshot(listOf(space)),
            ),
            initialUrl = "https://example.com",
            initialPageTitle = "Example",
        )

        assertEquals(SharePhase.pick, vm.state.value.phase)
        assertEquals(listOf(space), vm.state.value.spaces)
        assertEquals(PinDestination(spaceId = "s1"), vm.state.value.destination)
    }

    @Test
    fun emptyFreshSnapshotIsIgnored() = runTest(mainDispatcherRule.testDispatcher) {
        val cachedSpace = testSpace("s1")
        val vm = ShareViewModel(
            repository = FakeShareRepository(
                signedIn = true,
                cached = ZenSpaces.ZenSnapshot(listOf(cachedSpace)),
                fresh = ZenSpaces.ZenSnapshot(emptyList()),
            ),
            initialUrl = "https://example.com",
            initialPageTitle = "Example",
        )

        assertEquals(listOf(cachedSpace), vm.state.value.spaces)
        assertEquals(SharePhase.pick, vm.state.value.phase)
    }

    @Test
    fun noCacheAndNoSpacesFailsInsteadOfSpinning() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = ShareViewModel(
            repository = FakeShareRepository(
                signedIn = true,
                cached = null,
                fresh = ZenSpaces.ZenSnapshot(emptyList()),
            ),
            initialUrl = "https://example.com",
            initialPageTitle = "Example",
        )
        runCurrent()

        assertEquals(SharePhase.failed, vm.state.value.phase)
        assertEquals("no spaces", vm.state.value.errorText)
    }

    @Test
    fun refreshAndSecondTapDuringSaveDoNotSaveTwice() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        val vm = ShareViewModel(repository = repository, initialUrl = "https://example.com", initialPageTitle = "Example")
        runCurrent()

        var phaseAfterRefresh: SharePhase? = null
        repository.duringAddTab = {
            vm.refreshSpaces()
            phaseAfterRefresh = vm.state.value.phase
            vm.save()
        }
        vm.save()
        runCurrent()

        assertEquals(SharePhase.saving, phaseAfterRefresh)
        assertEquals(1, repository.added.size)
        assertEquals(SharePhase.saved, vm.state.value.phase)
        advanceUntilIdle()
    }

    @Test
    fun refreshAfterAFailedSaveKeepsTheError() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
            failure = SyncError.Conflict(),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com",
            initialPageTitle = "Example",
        )
        runCurrent()

        vm.save()
        runCurrent()
        assertEquals(SharePhase.failed, vm.state.value.phase)

        // The cached snapshot shows the picker before the bootstrap refresh
        // returns, so a refresh can land after the write already failed. It
        // must not replace the failure with the picker.
        vm.refreshSpaces()
        runCurrent()

        assertEquals(SharePhase.failed, vm.state.value.phase)
        assertNotNull(vm.state.value.errorText)
        advanceUntilIdle()
    }

    @Test
    fun vanishedFolderFallsBackToSpaceRoot() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val vm = ShareViewModel(
            repository = FakeShareRepository(
                signedIn = true,
                cached = ZenSpaces.ZenSnapshot(listOf(space)),
                fresh = ZenSpaces.ZenSnapshot(listOf(space)),
            ),
            initialUrl = "https://example.com",
            initialPageTitle = "Example",
        )

        vm.selectDestination(PinDestination(spaceId = "s1", folderId = "gone"))
        vm.refreshSpaces()

        assertEquals(PinDestination(spaceId = "s1"), vm.state.value.destination)
    }

    @Test
    fun saveAddsTabAndEmitsFinishedAfterAutoCloseDelay() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        val events = mutableListOf<ShareViewModel.Event>()
        backgroundScope.launch { vm.events.collect { events += it } }

        vm.save()
        assertEquals(SharePhase.saved, vm.state.value.phase)
        assertEquals(1, repository.added.size)
        assertEquals("https://example.com/page", repository.added[0].url)
        assertEquals("Page", repository.added[0].title)
        assertEquals("s1", repository.added[0].spaceId)
        assertEquals("s1", repository.lastSpace)
        assertTrue(events.isEmpty())

        advanceUntilIdle()
        assertEquals(listOf(ShareViewModel.Event.Finished), events)
    }

    @Test
    fun normalSaveIgnoresFolderAndShowsFallbackNotice() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space), emptyMap(), 0L, normalTabsCapability = ZenSpaces.NormalTabsCapability.ENABLED),
            fresh = ZenSpaces.ZenSnapshot(listOf(space), emptyMap(), 0L, normalTabsCapability = ZenSpaces.NormalTabsCapability.ENABLED),
            saveKind = SaveKind.NORMAL,
            fallBackToPinned = true,
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        val events = mutableListOf<ShareViewModel.Event>()
        backgroundScope.launch { vm.events.collect { events += it } }

        assertTrue(vm.state.value.hideFolders)
        vm.selectDestination(PinDestination(spaceId = "s1", folderId = "folder-1"))
        assertEquals(PinDestination(spaceId = "s1"), vm.state.value.destination)

        vm.save()
        assertEquals(SharePhase.saved, vm.state.value.phase)
        assertTrue(vm.state.value.savedAsPinnedFallback)
        assertEquals(1, repository.added.size)
        assertEquals(SaveKind.NORMAL, repository.added[0].kind)
        assertNull(repository.added[0].folderId)

        // The fallback notice stays up for 2.4s before the sheet closes.
        advanceTimeBy(2_399)
        runCurrent()
        assertTrue(events.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(ShareViewModel.Event.Finished), events)
    }

    @Test
    fun saveReplacesUrlShapedTitleWithResolvedPageTitle() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://pin.example/page",
            initialPageTitle = "https://pin.example/page/",
            titleResolver = { _, _ -> "Pinned Page" },
        )

        assertEquals("Pinned Page", vm.state.value.pageTitle)
        vm.save()
        assertEquals("Pinned Page", repository.added.first().title)
    }

    @Test
    fun saveFallsBackToHostWhenTheOnlyNameIsTheUrl() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://pin.example/page",
            initialPageTitle = "https://pin.example/page",
        )

        vm.save()
        assertEquals("pin.example", repository.added.first().title)
    }

    @Test
    fun perShareNormalChoiceSavesNormalAndLeavesTheSavedDefaultAlone() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = testSnapshot(space, ZenSpaces.NormalTabsCapability.ENABLED),
            fresh = testSnapshot(space, ZenSpaces.NormalTabsCapability.ENABLED),
            saveKind = SaveKind.PINNED,
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        assertTrue(vm.state.value.allowsNormalTabs)
        vm.selectDestination(PinDestination(spaceId = "s1", folderId = "folder-1"))
        vm.selectSaveKind(SaveKind.NORMAL)

        assertEquals(SaveKind.NORMAL, vm.state.value.saveKind)
        assertEquals(PinDestination(spaceId = "s1"), vm.state.value.destination)

        vm.save()
        runCurrent()

        assertEquals(1, repository.added.size)
        assertEquals(SaveKind.NORMAL, repository.added[0].kind)
        assertNull(repository.added[0].folderId)

        // The next share starts from the persisted setting again.
        val next = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        assertEquals(SaveKind.PINNED, next.state.value.saveKind)
        advanceUntilIdle()
    }

    @Test
    fun pinnedOverrideForOneShareDoesNotChangeTheSavedDefault() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = testSnapshot(space, ZenSpaces.NormalTabsCapability.ENABLED),
            fresh = testSnapshot(space, ZenSpaces.NormalTabsCapability.ENABLED),
            saveKind = SaveKind.NORMAL,
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        assertEquals(SaveKind.NORMAL, vm.state.value.saveKind)

        vm.selectSaveKind(SaveKind.PINNED)
        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)

        vm.save()
        runCurrent()

        assertEquals(SaveKind.PINNED, repository.added.first().kind)
        val next = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        assertEquals(SaveKind.NORMAL, next.state.value.saveKind)
        advanceUntilIdle()
    }

    /** Without a proven normal-tabs capability the sheet must not offer or
     * write normal records, even if the stored default says normal. */
    @Test
    fun capabilityDisabledForcesPinnedAndHidesTheChoice() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = testSnapshot(space, ZenSpaces.NormalTabsCapability.DISABLED),
            fresh = testSnapshot(space, ZenSpaces.NormalTabsCapability.DISABLED),
            saveKind = SaveKind.NORMAL,
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        assertFalse(vm.state.value.allowsNormalTabs)
        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)

        vm.selectSaveKind(SaveKind.NORMAL)
        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)

        vm.save()
        runCurrent()
        assertEquals(SaveKind.PINNED, repository.added.first().kind)
        advanceUntilIdle()
    }

    /** The common older-browser case: no readable prefs record at all still
     * writes pinned, even when the stored default says normal. */
    @Test
    fun absentCapabilitySavesPinnedEvenWhenTheSavedDefaultIsNormal() =
        runTest(mainDispatcherRule.testDispatcher) {
            val space = testSpace("s1")
            val repository = FakeShareRepository(
                signedIn = true,
                cached = testSnapshot(space, ZenSpaces.NormalTabsCapability.ABSENT),
                fresh = testSnapshot(space, ZenSpaces.NormalTabsCapability.ABSENT),
                saveKind = SaveKind.NORMAL,
            )
            val vm = ShareViewModel(
                repository = repository,
                initialUrl = "https://example.com/page",
                initialPageTitle = "Page",
            )
            runCurrent()

            assertFalse(vm.state.value.allowsNormalTabs)
            assertEquals(SaveKind.PINNED, vm.state.value.saveKind)

            vm.save()
            runCurrent()
            assertEquals(SaveKind.PINNED, repository.added.first().kind)
            advanceUntilIdle()
        }

    /** A capability that arrives with the fresh snapshot applies the saved
     * default, but never replaces a choice the user already made. */
    @Test
    fun freshCapabilityAppliesTheSavedDefaultUnlessTheUserChose() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = testSnapshot(space, ZenSpaces.NormalTabsCapability.ABSENT),
            fresh = testSnapshot(space, ZenSpaces.NormalTabsCapability.ABSENT),
            saveKind = SaveKind.NORMAL,
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        assertFalse(vm.state.value.allowsNormalTabs)
        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)

        repository.fresh = testSnapshot(space, ZenSpaces.NormalTabsCapability.ENABLED)
        vm.refreshSpaces()
        runCurrent()

        assertTrue(vm.state.value.allowsNormalTabs)
        assertEquals(SaveKind.NORMAL, vm.state.value.saveKind)

        vm.selectSaveKind(SaveKind.PINNED)
        vm.refreshSpaces()
        runCurrent()

        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)
        advanceUntilIdle()
    }

    /** A capability downgrade must not throw away a folder the user picked
     * while normal tabs were still allowed. */
    @Test
    fun capabilityDowngradeKeepsThePickedFolder() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1", folderId = "folder-1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = testSnapshot(space, ZenSpaces.NormalTabsCapability.ENABLED),
            fresh = testSnapshot(space, ZenSpaces.NormalTabsCapability.ENABLED),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.selectDestination(PinDestination(spaceId = "s1", folderId = "folder-1"))
        assertEquals("folder-1", vm.state.value.destination?.folderId)

        repository.fresh = testSnapshot(space, ZenSpaces.NormalTabsCapability.DISABLED)
        vm.refreshSpaces()
        runCurrent()

        assertFalse(vm.state.value.allowsNormalTabs)
        assertEquals(SaveKind.PINNED, vm.state.value.saveKind)
        assertEquals(
            PinDestination(spaceId = "s1", folderId = "folder-1"),
            vm.state.value.destination,
        )
        advanceUntilIdle()
    }

    @Test
    fun saveWithNoSpacesFailsWithoutRepositoryWrite() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = true,
            cached = null,
            fresh = ZenSpaces.ZenSnapshot(emptyList()),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com",
            initialPageTitle = "Example",
        )

        vm.save()
        advanceUntilIdle()

        assertEquals(SharePhase.failed, vm.state.value.phase)
        assertEquals("no spaces", vm.state.value.errorText)
        assertTrue(repository.added.isEmpty())
        assertNull(repository.lastSpace)
    }

    @Test
    fun bookmarkSaveConfirmsThenCloses() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        val events = mutableListOf<ShareViewModel.Event>()
        backgroundScope.launch { vm.events.collect { events += it } }

        vm.saveBookmark()
        runCurrent()

        assertEquals(listOf("https://example.com/page" to "Page"), repository.bookmarked)
        assertEquals(SharePhase.saved, vm.state.value.phase)
        assertTrue(vm.state.value.bookmarkSaved)
        assertFalse(vm.state.value.bookmarkAlreadySaved)
        assertTrue(repository.added.isEmpty())
        assertTrue(events.isEmpty())

        advanceUntilIdle()
        assertEquals(listOf(ShareViewModel.Event.Finished), events)
    }

    @Test
    fun aBookmarkThatWasAlreadySavedSaysSo() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
            fresh = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
        )
        repository.bookmarkResult = BookmarkSaveResult.ALREADY_SAVED
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )

        vm.saveBookmark()
        runCurrent()

        assertEquals(SharePhase.saved, vm.state.value.phase)
        assertTrue(vm.state.value.bookmarkSaved)
        assertTrue(vm.state.value.bookmarkAlreadySaved)
        advanceUntilIdle()
    }

    /** A bookmark is the app's own list: it works signed out, where save cannot. */
    @Test
    fun bookmarkSaveWorksSignedOut() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = false,
            cached = null,
            fresh = ZenSpaces.ZenSnapshot(emptyList()),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        assertEquals(SharePhase.signedOut, vm.state.value.phase)

        vm.saveBookmark()
        runCurrent()

        assertEquals(1, repository.bookmarked.size)
        assertEquals(SharePhase.saved, vm.state.value.phase)
        assertTrue(vm.state.value.bookmarkSaved)
        advanceUntilIdle()
    }

    @Test
    fun aFailedBookmarkSaveShowsTheMessage() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
            fresh = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
        )
        repository.bookmarkFailure = BookmarksReadOnlyException()
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )

        vm.saveBookmark()
        runCurrent()

        assertEquals(SharePhase.failed, vm.state.value.phase)
        assertEquals(ZEN_BOOKMARKS_READ_ONLY_MESSAGE, vm.state.value.errorText)
        assertFalse(vm.state.value.bookmarkSaved)
        advanceUntilIdle()
    }

    @Test
    fun addToBookmarksOpensTheBookmarkFormAtTheRememberedDestination() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        repository.sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN)
        repository.lastBookmarkDestination = BookmarkDestination(BookmarksSource.ZEN, "folder-1")
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        assertTrue(vm.state.value.canBookmark)
        vm.enterBookmarkMode()
        runCurrent()

        assertTrue(vm.state.value.bookmarkMode)
        assertEquals(BookmarkDestination(BookmarksSource.ZEN, "folder-1"), vm.state.value.bookmarkDestination)

        val custom = BookmarkDestination(BookmarksSource.LOCAL)
        vm.selectBookmarkDestination(custom)
        vm.saveBookmark()
        runCurrent()

        assertEquals(listOf(custom), repository.bookmarkDestinations)
        assertEquals(SharePhase.saved, vm.state.value.phase)
        assertTrue(repository.added.isEmpty())
        advanceUntilIdle()
    }

    /** No cached Zen tree must not hold back Custom's folders and the remembered place. */
    @Test
    fun cachedBookmarkPlacesAreReadyBeforeTheZenRead() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        repository.sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN)
        repository.cachedTrees = mapOf(
            BookmarksSource.LOCAL to listOf(
                BookmarkNode(id = "custom-folder", kind = BookmarkNodeKind.FOLDER, title = "Recipes"),
            ),
        )
        repository.lastBookmarkDestination = BookmarkDestination(BookmarksSource.LOCAL, "custom-folder")
        repository.trees = mapOf(
            BookmarksSource.ZEN to listOf(
                BookmarkNode(id = "zen-folder", kind = BookmarkNodeKind.FOLDER, title = "Work"),
            ),
        )
        // The Zen read (bookmarkTrees) is held; the cached form must still open.
        repository.treesGate = CompletableDeferred()
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.enterBookmarkMode()
        runCurrent()

        assertTrue(vm.state.value.bookmarkMode)
        assertEquals(BookmarkDestination(BookmarksSource.LOCAL, "custom-folder"), vm.state.value.bookmarkDestination)
        assertEquals(listOf("custom-folder"), vm.state.value.bookmarkTrees[BookmarksSource.LOCAL]?.map { it.id })

        // A place picked while the read is in flight survives it.
        val picked = BookmarkDestination(BookmarksSource.LOCAL)
        vm.selectBookmarkDestination(picked)
        repository.treesGate?.complete(Unit)
        runCurrent()

        assertEquals(picked, vm.state.value.bookmarkDestination)
        assertEquals(listOf("zen-folder"), vm.state.value.bookmarkTrees[BookmarksSource.ZEN]?.map { it.id })
        advanceUntilIdle()
    }

    /** F33: the remembered Zen folder only the fetch knows is restored after it. */
    @Test
    fun theRememberedZenFolderIsRestoredAfterTheFetch() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        repository.sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN)
        // Before the read nothing is cached, so the remembered `Work` reads as
        // the Zen root; the read is what makes it visible.
        repository.defaultAnswers.addLast(BookmarkDestination(BookmarksSource.ZEN))
        repository.defaultAnswers.addLast(BookmarkDestination(BookmarksSource.ZEN, "f-work"))
        repository.trees = mapOf(
            BookmarksSource.ZEN to listOf(
                BookmarkNode(id = "f-work", kind = BookmarkNodeKind.FOLDER, title = "Work"),
            ),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.enterBookmarkMode()
        runCurrent()

        val work = BookmarkDestination(BookmarksSource.ZEN, "f-work")
        assertEquals(work, vm.state.value.bookmarkDestination)

        vm.saveBookmark()
        runCurrent()
        assertEquals("the restored place is the one saved to", listOf(work), repository.bookmarkDestinations)
        advanceUntilIdle()
    }

    @Test
    fun backLeavesTheBookmarkFormForThePinForm() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.enterBookmarkMode()
        runCurrent()
        vm.exitBookmarkMode()

        assertFalse(vm.state.value.bookmarkMode)
        assertEquals(SharePhase.pick, vm.state.value.phase)
        assertTrue(repository.bookmarked.isEmpty())
    }

    @Test
    fun signedOutTheBookmarkSheetStillOpens() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = false,
            cached = null,
            fresh = ZenSpaces.ZenSnapshot(emptyList()),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.enterBookmarkMode()
        runCurrent()

        assertTrue(vm.state.value.bookmarkMode)
    }

    @Test
    fun noEffectiveSourceHidesAddToBookmarks() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = false,
            cached = null,
            fresh = ZenSpaces.ZenSnapshot(emptyList()),
        )
        repository.sources = emptyList()
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        assertFalse(vm.state.value.canBookmark)
        vm.enterBookmarkMode()
        assertFalse(vm.state.value.bookmarkMode)
    }

    /** The bookmark form's field starts on the page's name. */
    @Test
    fun theBookmarkFormStartsOnThePageTitle() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
            fresh = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.enterBookmarkMode()
        assertEquals("Page", vm.state.value.bookmarkTitle)
        advanceUntilIdle()
    }

    /** A title the user typed is the name the bookmark is saved under. */
    @Test
    fun anEditedBookmarkTitleIsSavedAsTyped() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
            fresh = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.enterBookmarkMode()
        vm.updateBookmarkTitle("  My name  ")
        vm.saveBookmark()
        runCurrent()

        assertEquals(listOf("https://example.com/page" to "My name"), repository.bookmarked)
        advanceUntilIdle()
    }

    /** Opened on the bookmarks before the page title came in, the untouched
     * field takes the title once it arrives; an edited one keeps the edit. */
    @Test
    fun theBookmarkTitleFieldFollowsALateTitleUntilEdited() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = false,
            cached = null,
            fresh = ZenSpaces.ZenSnapshot(emptyList()),
        )
        // The lookup is still in flight when the share opens on the bookmarks.
        val pendingTitle = CompletableDeferred<String>()
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "",
            titleResolver = { _, _ -> pendingTitle.await() },
        )

        vm.enterBookmarkMode()
        assertEquals("example.com", vm.state.value.bookmarkTitle)

        pendingTitle.complete("Late Title")
        runCurrent()

        assertEquals("Late Title", vm.state.value.bookmarkTitle)

        // Once the field belongs to the user, a late title no longer moves it.
        val second = FakeShareRepository(
            signedIn = false,
            cached = null,
            fresh = ZenSpaces.ZenSnapshot(emptyList()),
        )
        val secondPendingTitle = CompletableDeferred<String>()
        val edited = ShareViewModel(
            repository = second,
            initialUrl = "https://example.com/page",
            initialPageTitle = "",
            titleResolver = { _, _ -> secondPendingTitle.await() },
        )
        edited.enterBookmarkMode()
        edited.updateBookmarkTitle("Mine")
        secondPendingTitle.complete("Late Title")
        runCurrent()

        assertEquals("Mine", edited.state.value.bookmarkTitle)
        advanceUntilIdle()
    }

    /** A bookmark save remembers its mode: the next share opens there too. */
    @Test
    fun aBookmarkSaveMakesTheNextShareOpenInBookmarkMode() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
            fresh = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        assertFalse(vm.state.value.bookmarkMode)

        vm.enterBookmarkMode()
        vm.saveBookmark()
        runCurrent()
        assertTrue(vm.state.value.bookmarkSaved)
        assertTrue(repository.lastWasBookmark)

        val next = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/other",
            initialPageTitle = "Other",
        )
        runCurrent()
        assertTrue(next.state.value.bookmarkMode)
        advanceUntilIdle()
    }

    /** A place the reader picks while the remembered one is still being looked
     * up must survive: the lookup only fills an empty draft. */
    @Test
    fun aPlacePickedDuringTheDefaultLookupSurvives() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
            fresh = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
        )
        repository.sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN)
        repository.lastBookmarkDestination = BookmarkDestination(BookmarksSource.ZEN, "folder-1")
        repository.trees = mapOf(
            BookmarksSource.LOCAL to listOf(
                BookmarkNode(id = "f-local", kind = de.kjell.zencompanion.sync.BookmarkNodeKind.FOLDER, title = "Reading"),
            ),
        )
        repository.treesGate = CompletableDeferred()
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.enterBookmarkMode()
        runCurrent()
        // The trees are still loading; the reader picks the app's own list.
        val custom = BookmarkDestination(BookmarksSource.LOCAL)
        vm.selectBookmarkDestination(custom)

        repository.treesGate?.complete(Unit)
        runCurrent()

        assertEquals(custom, vm.state.value.bookmarkDestination)
        assertEquals(repository.trees, vm.state.value.bookmarkTrees)
        advanceUntilIdle()
    }

    /** The spaces read owns the Pin view; it never replaces a bookmark write. */
    @Test
    fun aSpacesRefreshDoesNotReplaceABookmarkWrite() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = false,
            cached = null,
            fresh = ZenSpaces.ZenSnapshot(emptyList()),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        assertEquals(SharePhase.signedOut, vm.state.value.phase)

        vm.enterBookmarkMode()
        runCurrent()
        repository.bookmarkGate = CompletableDeferred()
        vm.saveBookmark()
        runCurrent()
        assertEquals(SharePhase.bookmarkSaving, vm.state.value.phase)

        vm.refreshSpaces()
        runCurrent()
        // The empty spaces answer is kept aside, not applied over the write.
        assertEquals(SharePhase.bookmarkSaving, vm.state.value.phase)
        assertNull(vm.state.value.errorText)

        repository.bookmarkGate?.complete(Unit)
        runCurrent()
        assertEquals(SharePhase.saved, vm.state.value.phase)
        advanceUntilIdle()
    }

    /** Leaving the form for Pin shows a spaces failure held back while the
     * bookmark form owned the screen. */
    @Test
    fun aHeldSpacesFailureShowsWhenReturningToPin() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = false,
            cached = null,
            fresh = ZenSpaces.ZenSnapshot(emptyList()),
        )
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.enterBookmarkMode()
        runCurrent()
        vm.refreshSpaces()
        runCurrent()

        // Still in the form: no sign of the Pin failure.
        assertNull(vm.state.value.errorText)

        vm.exitBookmarkMode()
        assertEquals(SharePhase.failed, vm.state.value.phase)
        assertEquals("no spaces", vm.state.value.errorText)
        assertFalse(vm.state.value.bookmarkMode)
    }

    /** A failed bookmark draft leaves the Pin form reachable, error cleared. */
    @Test
    fun backFromAFailedBookmarkDraftReturnsToPin() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
            fresh = ZenSpaces.ZenSnapshot(listOf(testSpace("s1"))),
        )
        repository.bookmarkFailure = BookmarksReadOnlyException()
        val vm = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()

        vm.enterBookmarkMode()
        runCurrent()
        vm.saveBookmark()
        runCurrent()
        assertEquals(SharePhase.failed, vm.state.value.phase)
        assertNotNull(vm.state.value.errorText)

        vm.exitBookmarkMode()

        assertFalse(vm.state.value.bookmarkMode)
        assertEquals(SharePhase.pick, vm.state.value.phase)
        assertNull(vm.state.value.errorText)
        advanceUntilIdle()
    }

    /** Pinning again makes Pin the start of the share after it. */
    @Test
    fun pinningAfterABookmarkMakesPinTheStartAgain() = runTest(mainDispatcherRule.testDispatcher) {
        val space = testSpace("s1")
        val repository = FakeShareRepository(
            signedIn = true,
            cached = ZenSpaces.ZenSnapshot(listOf(space)),
            fresh = ZenSpaces.ZenSnapshot(listOf(space)),
        )
        val first = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        first.enterBookmarkMode()
        first.saveBookmark()
        runCurrent()
        assertTrue(repository.lastWasBookmark)

        val second = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        assertTrue(second.state.value.bookmarkMode)

        // "Pin Tab" in the corner menu: back to the spaces, then save.
        second.exitBookmarkMode()
        second.save()
        runCurrent()
        assertFalse(repository.lastWasBookmark)
        assertEquals(1, repository.added.size)

        val third = ShareViewModel(
            repository = repository,
            initialUrl = "https://example.com/page",
            initialPageTitle = "Page",
        )
        runCurrent()
        assertFalse(third.state.value.bookmarkMode)
        advanceUntilIdle()
    }

    // MARK: - Already saved

    private val link = "https://example.com/a"

    private fun pinnedSpace(id: String, url: String? = null) = ZenSpaces.ZenSpace(
        id = id,
        name = id,
        icon = null,
        containerGuid = null,
        theme = null,
        pinned = listOfNotNull(url?.let { ZenSpaces.ZenItem.Tab(ZenSpaces.ZenTab("t-$id", it, "T")) }),
    )

    private fun bookmark(url: String) =
        BookmarkNode(id = "b", kind = BookmarkNodeKind.BOOKMARK, title = "B", url = url)

    @Test
    fun onlyTheChosenSpacesPinIsMentioned() = runTest(mainDispatcherRule.testDispatcher) {
        val snapshot = ZenSpaces.ZenSnapshot(listOf(pinnedSpace("s1"), pinnedSpace("s2", "$link/?utm_source=x")))
        val vm = ShareViewModel(FakeShareRepository(true, snapshot, snapshot), link, "A")
        runCurrent()

        assertNull(vm.state.value.alreadySaved)
        vm.selectDestination(PinDestination(spaceId = "s2"))
        assertEquals(SavedPage.PINNED, vm.state.value.alreadySaved)
        vm.selectDestination(PinDestination(spaceId = "s1"))
        assertNull(vm.state.value.alreadySaved)
    }

    @Test
    fun theFreshSpacesCorrectTheCachedHint() = runTest(mainDispatcherRule.testDispatcher) {
        val with = ZenSpaces.ZenSnapshot(listOf(pinnedSpace("s1", link)))
        val without = ZenSpaces.ZenSnapshot(listOf(pinnedSpace("s1")))
        val repository = FakeShareRepository(true, without, with)
        val vm = ShareViewModel(repository, link, "A")
        runCurrent()
        assertEquals(SavedPage.PINNED, vm.state.value.alreadySaved)

        repository.fresh = without
        vm.refreshSpaces()
        assertNull(vm.state.value.alreadySaved)
    }

    /** The refreshed spaces may hold the very tab being saved. */
    @Test
    fun aRefreshMidSaveDoesNotCallTheNewTabADuplicate() = runTest(mainDispatcherRule.testDispatcher) {
        val before = ZenSpaces.ZenSnapshot(listOf(pinnedSpace("s1")))
        val repository = FakeShareRepository(true, before, before)
        val vm = ShareViewModel(repository, link, "A")
        runCurrent()
        repository.duringAddTab = {
            repository.fresh = ZenSpaces.ZenSnapshot(listOf(pinnedSpace("s1", link)))
            vm.refreshSpaces()
            assertNull(vm.state.value.alreadySaved)
        }
        vm.save()
        advanceUntilIdle()
        assertEquals(1, repository.added.size)
        assertNull(vm.state.value.alreadySaved)
    }

    @Test
    fun theChosenSourcesBookmarkIsMentioned() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(false, null, ZenSpaces.ZenSnapshot(emptyList()))
        repository.sources = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN)
        val folder = BookmarkNode(
            id = "f", kind = BookmarkNodeKind.FOLDER, title = "F", children = listOf(bookmark(link)),
        )
        repository.trees = mapOf(BookmarksSource.LOCAL to emptyList(), BookmarksSource.ZEN to listOf(folder))
        val vm = ShareViewModel(repository, link, "A")
        vm.enterBookmarkMode()
        runCurrent()

        assertNull(vm.state.value.alreadySaved)
        vm.selectBookmarkDestination(BookmarkDestination(BookmarksSource.ZEN))
        assertEquals(SavedPage.BOOKMARKED, vm.state.value.alreadySaved)
        assertEquals("a tree fetched just now is not read again", 0, repository.zenRefreshes)
    }

    @Test
    fun aSlowerOlderOpeningDoesNotReplaceTheNewerTree() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(false, null, ZenSpaces.ZenSnapshot(emptyList()))
        repository.sources = listOf(BookmarksSource.ZEN)
        val slow = CompletableDeferred<Unit>()
        repository.treesGate = slow
        val vm = ShareViewModel(repository, link, "A")
        vm.enterBookmarkMode()
        runCurrent()
        vm.exitBookmarkMode()

        repository.treesGate = null
        repository.trees = mapOf(BookmarksSource.ZEN to listOf(bookmark(link)))
        vm.enterBookmarkMode()
        runCurrent()
        assertEquals(SavedPage.BOOKMARKED, vm.state.value.alreadySaved)

        repository.trees = mapOf(BookmarksSource.ZEN to emptyList())
        slow.complete(Unit)
        runCurrent()
        assertEquals(listOf(bookmark(link)), vm.state.value.bookmarkTrees[BookmarksSource.ZEN])
        assertEquals(SavedPage.BOOKMARKED, vm.state.value.alreadySaved)
    }

    @Test
    fun aCachedZenTreeIsReadAgain() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeShareRepository(false, null, ZenSpaces.ZenSnapshot(emptyList()))
        repository.sources = listOf(BookmarksSource.ZEN)
        val gone = BookmarkNode(id = "gone", kind = BookmarkNodeKind.FOLDER, title = "Gone")
        repository.cachedTrees = mapOf(BookmarksSource.ZEN to listOf(gone))
        repository.trees = repository.cachedTrees
        repository.refreshedZenTree = listOf(bookmark(link))
        repository.zenRefreshGate = CompletableDeferred()
        val vm = ShareViewModel(repository, link, "A")
        vm.enterBookmarkMode()
        runCurrent()
        vm.selectBookmarkDestination(BookmarkDestination(BookmarksSource.ZEN, "gone"))
        assertNull(vm.state.value.alreadySaved)

        repository.zenRefreshGate?.complete(Unit)
        runCurrent()
        assertEquals(listOf(bookmark(link)), vm.state.value.bookmarkTrees[BookmarksSource.ZEN])
        assertNull("the folder is gone: a new choice is needed", vm.state.value.bookmarkDestination)
        vm.selectBookmarkDestination(BookmarkDestination(BookmarksSource.ZEN))
        assertEquals(SavedPage.BOOKMARKED, vm.state.value.alreadySaved)
    }
}

private fun testSpace(id: String, folderId: String? = null): ZenSpaces.ZenSpace = ZenSpaces.ZenSpace(
    id = id,
    name = id,
    icon = null,
    containerGuid = null,
    theme = null,
    pinned = folderId?.let {
        listOf(
            ZenSpaces.ZenItem.Folder(
                ZenSpaces.ZenFolder(
                    id = it,
                    name = it,
                    icon = null,
                    tabs = emptyList(),
                ),
            ),
        )
    } ?: emptyList(),
)

private fun testSnapshot(
    space: ZenSpaces.ZenSpace,
    capability: ZenSpaces.NormalTabsCapability,
): ZenSpaces.ZenSnapshot = ZenSpaces.ZenSnapshot(
    spaces = listOf(space),
    essentials = emptyMap(),
    fetchedAtMillis = 0L,
    normalTabsCapability = capability,
)

private class FakeShareRepository(
    private val signedIn: Boolean,
    private val cached: ZenSpaces.ZenSnapshot?,
    var fresh: ZenSpaces.ZenSnapshot,
    private val saveKind: SaveKind = SaveKind.PINNED,
    private val fallBackToPinned: Boolean = false,
    /** When set, [addTab] fails instead of saving. */
    private val failure: Exception? = null,
) : ShareRepository {
    data class AddedTab(
        val url: String,
        val title: String,
        val spaceId: String,
        val folderId: String?,
        val kind: SaveKind,
    )

    val added = mutableListOf<AddedTab>()
    var lastSpace: String? = null

    /** Runs inside [addTab], before it returns, to simulate work landing mid-save. */
    var duringAddTab: (suspend () -> Unit)? = null

    /** Holds [bookmarkTrees] until a test releases it, to pick a place mid-lookup. */
    var treesGate: CompletableDeferred<Unit>? = null

    /** Holds [saveBookmark] until a test releases it (or cancels the write). */
    var bookmarkGate: CompletableDeferred<Unit>? = null

    /** The folder trees [bookmarkTrees] hands back. */
    var trees: Map<BookmarksSource, List<BookmarkNode>> = emptyMap()

    override fun isSignedIn(): Boolean = signedIn

    override val cachedSnapshot: ZenSpaces.ZenSnapshot?
        get() = cached

    override fun lastSpaceId(): String? = lastSpace

    override fun setLastSpaceId(id: String?) {
        lastSpace = id
    }

    override suspend fun refresh(): ZenSpaces.ZenSnapshot = fresh

    override suspend fun addTab(
        url: String,
        title: String,
        spaceId: String,
        folderId: String?,
        kind: SaveKind,
    ): SpacesSyncService.AddTabOutcome {
        failure?.let { throw it }
        added += AddedTab(url, title, spaceId, folderId, kind)
        duringAddTab?.let { hook ->
            duringAddTab = null
            hook()
        }
        val effective = if (fallBackToPinned) SaveKind.PINNED else kind
        return SpacesSyncService.AddTabOutcome(
            recordId = "tab-${added.size}",
            kind = effective,
            fellBackToPinned = fallBackToPinned,
        )
    }

    override fun errorText(error: Exception): String = error.message ?: "error"

    override fun noSpacesErrorText(): String = "no spaces"

    override fun saveKind(): SaveKind = saveKind

    /** What [saveBookmark] answers; tests can flip either one. */
    var bookmarkResult: BookmarkSaveResult = BookmarkSaveResult.SAVED
    var bookmarkFailure: Exception? = null

    val bookmarked = mutableListOf<Pair<String, String>>()
    val bookmarkDestinations = mutableListOf<BookmarkDestination>()
    var sources: List<BookmarksSource> = listOf(BookmarksSource.LOCAL)
    var lastBookmarkDestination: BookmarkDestination? = null
    /** Scripted answers for [defaultBookmarkDestination]: one per call. */
    var defaultAnswers: ArrayDeque<BookmarkDestination?> = ArrayDeque()

    override fun bookmarkSources(): List<BookmarksSource> = sources

    override suspend fun defaultBookmarkDestination(): BookmarkDestination? {
        if (defaultAnswers.isNotEmpty()) return defaultAnswers.removeFirst()
        return lastBookmarkDestination?.takeIf { it.source in sources }
            ?: sources.firstOrNull()?.let { BookmarkDestination(it) }
    }

    override suspend fun bookmarkTrees(sources: List<BookmarksSource>): Map<BookmarksSource, List<BookmarkNode>> {
        treesGate?.await()
        return trees.filterKeys { it in sources }
    }

    /** The cache-only answer; defaults to empty, so [trees] is the network. */
    var cachedTrees: Map<BookmarksSource, List<BookmarkNode>> = emptyMap()

    override suspend fun cachedBookmarkTrees(
        sources: List<BookmarksSource>,
    ): Map<BookmarksSource, List<BookmarkNode>> = cachedTrees.filterKeys { it in sources }

    /** What the server answers once a cached Zen tree is read again; null fails. */
    var refreshedZenTree: List<BookmarkNode>? = null

    /** Holds [refreshZenBookmarks] until a test releases it. */
    var zenRefreshGate: CompletableDeferred<Unit>? = null
    var zenRefreshes = 0

    override suspend fun refreshZenBookmarks(): List<BookmarkNode>? {
        zenRefreshes += 1
        zenRefreshGate?.await()
        return refreshedZenTree
    }

    override suspend fun saveBookmark(
        url: String,
        title: String,
        destination: BookmarkDestination,
    ): BookmarkSaveResult {
        bookmarkGate?.await()
        bookmarkFailure?.let { throw it }
        bookmarked += url to title
        bookmarkDestinations += destination
        return bookmarkResult
    }

    /** The share sheet's remembered mode; survives from one VM to the next. */
    var lastWasBookmark: Boolean = false

    override fun lastShareWasBookmark(): Boolean = lastWasBookmark

    override fun setLastShareWasBookmark(value: Boolean) {
        lastWasBookmark = value
    }
}
