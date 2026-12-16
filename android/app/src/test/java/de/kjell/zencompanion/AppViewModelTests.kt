package de.kjell.zencompanion

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.data.AppEvents
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.BrowserControlsMode
import de.kjell.zencompanion.data.BrowserHistory
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.CookieBannerMode
import de.kjell.zencompanion.data.DemoCatalog
import de.kjell.zencompanion.data.EssentialsColumns
import de.kjell.zencompanion.data.ForceDarkSchedule
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.LaunchDestination
import de.kjell.zencompanion.data.OnboardingChoices
import de.kjell.zencompanion.data.OpenPagesStore
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.data.SearchEngine
import de.kjell.zencompanion.data.SnapshotCache
import de.kjell.zencompanion.data.TabLayout
import de.kjell.zencompanion.sync.SpacesSyncService
import de.kjell.zencompanion.sync.ReceivedTab
import de.kjell.zencompanion.sync.SendTabDevice
import de.kjell.zencompanion.sync.SendTabProvider
import de.kjell.zencompanion.sync.SyncError
import de.kjell.zencompanion.sync.sendTabSessionHash
import de.kjell.zencompanion.sync.SyncedActivityService
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.ActivityRepository
import de.kjell.zencompanion.ui.AndroidPreferencesRepository
import de.kjell.zencompanion.ui.AppViewModel
import de.kjell.zencompanion.ui.BrowserRepository
import de.kjell.zencompanion.ui.browser.BrowserPages
import de.kjell.zencompanion.ui.LoginCompleter
import de.kjell.zencompanion.ui.PreferencesRepository
import de.kjell.zencompanion.ui.PreferencesState
import androidx.lifecycle.viewModelScope
import de.kjell.zencompanion.ui.screens.FxAWebLogin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Pure-JVM tests: AppViewModel is constructed directly with fake repositories
 * (the production assembly always goes through `AppViewModel.Factory`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTests {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val context = FakeAppContext()
    private lateinit var secure: FakeSecurePrefsStore
    /** Every VM built here, so its app-wide event collectors cannot leak into
     * a later test class after this class's Main dispatcher is reset. */
    private val createdViewModels = mutableListOf<AppViewModel>()

    @Before
    fun setUp() {
        AccountStore.restoreDefaultFactoriesForTests()
        AccountStore.resetForTests()
        secure = FakeSecurePrefsStore()
        AccountStore.secureStoreFactory = { secure }
        AccountStore.legacyStoreFactory = { EmptyLegacyPlainStore() }
    }

    @After
    fun tearDown() {
        createdViewModels.forEach { it.viewModelScope.cancel() }
        createdViewModels.clear()
        AccountStore.resetForTests()
        AccountStore.restoreDefaultFactoriesForTests()
        SnapshotCache.invalidateMemory()
    }

    private fun snapshot(uid: String = "uid-1", isDemo: Boolean = false) = AccountStore.AccountSnapshot(
        email = "user@example.com",
        uid = uid,
        sessionTokenHex = "aa",
        kBHex = "bb",
        isDemo = isDemo,
    )

    private fun newViewModel(
        login: LoginCompleter = FakeLoginCompleter(snapshot()),
        browser: FakeBrowserRepository = FakeBrowserRepository(),
        preferences: PreferencesRepository = FakePreferencesRepository(),
        activity: ActivityRepository = FakeActivityRepository(),
        revokeSession: suspend (String) -> Unit = {},
        now: () -> Long = { 0L },
        sendTabProvider: SendTabProvider = NoopSendTabProvider(),
    ) = AppViewModel(
        context,
        login,
        browser,
        preferences,
        activity,
        revokeSession = revokeSession,
        now = now,
        sendTabProvider = sendTabProvider,
    ).also { createdViewModels += it }

    @Test
    fun completeWebLoginSuccessSetsSession() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(login = FakeLoginCompleter(snapshot("uid-42")))
        val login = FxAWebLogin("user@example.com", "uid-42", "session", "keyfetch", "unwrap")

        vm.completeWebLogin(login)

        assertEquals("uid-42", vm.session.value?.uid)
    }

    @Test
    fun completeWebLoginFailureRethrowsAndLeavesSessionNull() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(login = FakeLoginCompleter(null, IllegalStateException("boom")))
        val login = FxAWebLogin("user@example.com", "uid-42", "session", "keyfetch", "unwrap")

        var thrown: Exception? = null
        try {
            vm.completeWebLogin(login)
        } catch (e: Exception) {
            thrown = e
        }

        assertEquals("boom", thrown?.message)
        assertNull(vm.session.value)
    }

    @Test
    fun completeSignInStorageFailureThrowsAndKeepsSessionNull() = runTest(mainDispatcherRule.testDispatcher) {
        AccountStore.secureStoreFactory = { null }
        val vm = newViewModel()

        var thrown: Exception? = null
        try {
            vm.completeSignIn(snapshot())
        } catch (e: Exception) {
            thrown = e
        }

        assertTrue(thrown is SyncError.StorageUnavailable)
        assertNull(vm.session.value)
    }

    @Test
    fun completeWebLoginStorageFailureShowsFriendlyErrorAndKeepsSessionNull() = runTest(mainDispatcherRule.testDispatcher) {
        AccountStore.secureStoreFactory = { null }
        val vm = newViewModel(login = FakeLoginCompleter(snapshot("uid-42")))
        val login = FxAWebLogin("user@example.com", "uid-42", "session", "keyfetch", "unwrap")

        var thrown: Exception? = null
        try {
            vm.completeWebLogin(login)
        } catch (e: Exception) {
            thrown = e
        }

        assertTrue(thrown?.cause is SyncError.StorageUnavailable)
        assertNull(vm.session.value)
    }

    @Test
    fun sessionExpirySignsOutAndExplainsWhy() = runTest(mainDispatcherRule.testDispatcher) {
        AccountStore.save(context, snapshot())
        val vm = newViewModel()
        vm.bootstrap()
        runCurrent()
        assertEquals("uid-1", vm.session.value?.uid)

        AppEvents.emitSessionExpired()
        advanceUntilIdle()

        assertNull(vm.session.value)
        assertEquals(R.string.session_expired, vm.sessionNotice.value)
        assertFalse(AccountStore.isSignedIn(context))
    }

    /**
     * The mini-browser belongs to the phone, not to the account: signing out
     * keeps its open pages (kept ones included) and its history.
     */
    @Test
    fun signOutKeepsTheBrowsersHistoryAndOpenPages() = runTest(mainDispatcherRule.testDispatcher) {
        val repository = FakeBrowserRepository()
        val vm = newViewModel(browser = repository)
        vm.completeSignIn(snapshot())
        val pages = BrowserPages.shared(context, repository)
        val address = "https://sign-out-keeps.example/page"
        val page = pages.open(address, "Kept")
        // The browser leaves: the page is stored, not only held in memory.
        pages.saveStayingPages()
        BrowserHistory.record(address, "Kept")

        try {
            vm.signOut()

            assertTrue(BrowserHistory.visits.value.any { it.url == address })
            val stored = pages.store.page(page.id)
            assertEquals(page.id, stored?.id)
            assertTrue(stored?.isKept == true)
            // And a restart reads it back from disk.
            val reopened = OpenPagesStore(File(context.noBackupFilesDir, "open_pages"))
            assertEquals(listOf(page.id), reopened.pages.value.map { it.id })
        } finally {
            pages.closeAll()
            BrowserHistory.clear()
        }
    }

    /**
     * Sign-out clears the account before Send Tab's reset takes the service
     * mutex: a registration already in flight either lands before the reset
     * (which then clears it) or fails its post-network account check.
     */
    /**
     * A demo account never wrote Send Tab state, and an unscoped reset queued
     * by its sign-out could wipe a real account that registers right after.
     */
    @Test
    fun demoSignOutDoesNotResetSendTab() = runTest(mainDispatcherRule.testDispatcher) {
        AccountStore.save(context, snapshot(isDemo = true))
        val provider = FakeSignOutSendTabProvider(context)
        provider.stored = "a real account's state"
        val vm = newViewModel(sendTabProvider = provider)

        vm.signOut()
        advanceUntilIdle()
        val ran = withContext(Dispatchers.Default) {
            withTimeoutOrNull(300) { provider.resetRan.await() }
        }

        assertNull("a demo sign-out must not reset Send Tab", ran)
        assertEquals("a real account's state", provider.stored)
    }

    @Test
    fun signOutClearsTheAccountBeforeSendTabReset() = runTest(mainDispatcherRule.testDispatcher) {
        AccountStore.save(context, snapshot())
        val provider = FakeSignOutSendTabProvider(context)
        provider.stored = "state-from-an-earlier-poll"
        val vm = newViewModel(sendTabProvider = provider)
        val gate = CompletableDeferred<Unit>()
        provider.registrationGate = gate

        // The registration is out on the network when the reader signs out.
        launch { provider.registerIfNeeded() }
        runCurrent()
        assertEquals(listOf("register.start"), provider.order)

        vm.signOut()
        gate.complete(Unit)
        advanceUntilIdle()
        provider.resetRan.await()

        assertFalse("reset ran with the account still signed in", provider.sawAccountAtReset)
        assertEquals("the departing session was captured for the reset", sendTabSessionHash("aa"), provider.resetSession)
        assertTrue(provider.order.contains("reset"))
        assertTrue(provider.order.contains("register.dropped"))
        assertFalse("a late response must not write", "register.commit" in provider.order)
        assertNull("the final store is empty", provider.stored)
    }

    @Test
    fun enterDemoStillEntersMemoryOnlySessionWhenSaveFails() = runTest(mainDispatcherRule.testDispatcher) {
        AccountStore.secureStoreFactory = { null }
        val vm = newViewModel()

        vm.enterDemo()

        assertEquals(DemoCatalog.account.uid, vm.session.value?.uid)
        assertTrue(secure.values.isEmpty())
        assertFalse(AccountStore.isSignedIn(context))
    }

    @Test
    fun refreshWaitsForInFlightReloadThenFetchesAgain() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository()
        val vm = newViewModel(browser = browser)
        vm.completeSignIn(snapshot())
        advanceUntilIdle()
        browser.refreshCalls = 0
        browser.refreshGate = CompletableDeferred()

        vm.reload()
        runCurrent()
        assertEquals(1, browser.refreshCalls)

        vm.refresh()
        advanceTimeBy(1_000)
        runCurrent()
        // The manual refresh must wait for the blocked background reload.
        assertEquals(1, browser.refreshCalls)

        browser.refreshGate?.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, browser.refreshCalls)
    }

    @Test
    fun reloadDuringReloadRunsAgainAfterward() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository()
        val vm = newViewModel(browser = browser)
        vm.completeSignIn(snapshot())
        advanceUntilIdle()
        browser.refreshCalls = 0
        browser.refreshGate = CompletableDeferred()

        vm.reload()
        runCurrent()
        // A write's stale signal lands mid-fetch: it must not be dropped.
        vm.reload()
        runCurrent()
        assertEquals(1, browser.refreshCalls)

        browser.refreshGate?.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, browser.refreshCalls)
    }

    @Test
    fun interruptedRefreshIsRetriedOnce() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository()
        val vm = newViewModel(browser = browser)
        vm.completeSignIn(snapshot())
        advanceUntilIdle()
        browser.refreshCalls = 0
        browser.refreshFailures += java.util.concurrent.CancellationException("request interrupted")

        vm.reload()
        advanceUntilIdle()

        assertEquals(2, browser.refreshCalls)
        assertNull(vm.browser.value.loadErrorRes)
    }

    @Test
    fun signedOutNeverSyncsSpaces() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab())
        val vm = newViewModel(browser = browser)

        vm.bootstrap()
        vm.reload()
        vm.refresh()
        advanceUntilIdle()

        assertNull(vm.session.value)
        assertEquals(0, browser.refreshCalls)
        assertTrue(vm.browser.value.snapshot.spaces.isEmpty())
    }

    @Test
    fun failedDeleteShowsMessageBriefly() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository()
        browser.deleteFailure = SyncError.Conflict()
        val vm = newViewModel(browser = browser)

        vm.deleteTab("t1")
        runCurrent()
        assertEquals(R.string.error_conflict, vm.browser.value.deleteErrorRes)

        advanceTimeBy(5_001)
        runCurrent()
        assertNull(vm.browser.value.deleteErrorRes)
    }

    @Test
    fun saveKindPersistsThroughPreferencesRepository() {
        val repository = AndroidPreferencesRepository(context)

        assertEquals(SaveKind.PINNED, repository.load().saveKind)

        repository.setSaveKind(SaveKind.NORMAL)
        assertEquals(SaveKind.NORMAL, repository.load().saveKind)

        repository.setSaveKind(SaveKind.PINNED)
        assertEquals(SaveKind.PINNED, repository.load().saveKind)
    }

    private fun oneSpaceBrowser() = FakeBrowserRepository(
        snapshot = ZenSpaces.ZenSnapshot(
            listOf(ZenSpaces.ZenSpace("s1", "One", null, null, null, emptyList())),
        ),
    )

    private fun launchPreferences(destination: LaunchDestination) =
        FakePreferencesRepository().apply { state = state.copy(launchDestination = destination) }

    @Test
    fun newSearchAsksOnceOnAColdStart() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(browser = oneSpaceBrowser(), preferences = launchPreferences(LaunchDestination.SEARCH))
        vm.completeSignIn(snapshot())
        advanceUntilIdle()

        vm.appCameToForeground()
        assertEquals(LaunchDestination.SEARCH, vm.launchPending.value)
        vm.consumeLaunchDestination()

        // A config change or a second start without leaving: no new tab.
        vm.appCameToForeground()
        assertNull(vm.launchPending.value)
    }

    @Test
    fun leavingAndReturningDoesNotAskAgain() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(browser = oneSpaceBrowser(), preferences = launchPreferences(LaunchDestination.SEARCH))
        vm.completeSignIn(snapshot())
        advanceUntilIdle()

        vm.appCameToForeground()
        assertEquals(LaunchDestination.SEARCH, vm.launchPending.value)
        vm.consumeLaunchDestination()

        // Back from the background is not a cold start: the app stays where
        // the reader left it.
        vm.appCameToForeground()
        assertNull(vm.launchPending.value)
    }

    @Test
    fun tabsAskForNothing() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(browser = oneSpaceBrowser(), preferences = launchPreferences(LaunchDestination.TABS))
        vm.completeSignIn(snapshot())
        advanceUntilIdle()

        vm.appCameToForeground()
        assertNull(vm.launchPending.value)
    }

    @Test
    fun lastTabAsksForTheLastTab() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(browser = oneSpaceBrowser(), preferences = launchPreferences(LaunchDestination.LAST_TAB))
        vm.completeSignIn(snapshot())
        advanceUntilIdle()

        vm.appCameToForeground()
        assertEquals(LaunchDestination.LAST_TAB, vm.launchPending.value)
        vm.consumeLaunchDestination()

        vm.appCameToForeground()
        assertNull(vm.launchPending.value)
    }

    @Test
    fun lastTabSignedOutAsksForTheLastTab() = runTest(mainDispatcherRule.testDispatcher) {
        // The pages belong to the phone, not the account: the last tab comes
        // back signed out too. No pages is the tab switcher, which is nothing
        // extra to do.
        val vm = newViewModel(preferences = launchPreferences(LaunchDestination.LAST_TAB))

        vm.appCameToForeground()
        assertEquals(LaunchDestination.LAST_TAB, vm.launchPending.value)
    }

    @Test
    fun newSearchOpensSignedOut() = runTest(mainDispatcherRule.testDispatcher) {
        // No account and no spaces: the signed-out home still opens the search
        // tab, once per cold start.
        val vm = newViewModel(preferences = launchPreferences(LaunchDestination.SEARCH))

        vm.appCameToForeground()
        assertEquals(LaunchDestination.SEARCH, vm.launchPending.value)
        vm.consumeLaunchDestination()

        vm.appCameToForeground()
        assertNull(vm.launchPending.value)
    }

    @Test
    fun newSearchWithoutSpacesSignedInAsksForNothing() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository()
        val vm = newViewModel(browser = browser, preferences = launchPreferences(LaunchDestination.SEARCH))
        vm.completeSignIn(snapshot())
        advanceUntilIdle()

        // The launch is considered once: signed in without a space to pin into
        // yet, it stays on the tab switcher rather than opening late.
        vm.appCameToForeground()
        assertNull(vm.launchPending.value)

        browser.snapshot = ZenSpaces.ZenSnapshot(
            listOf(ZenSpaces.ZenSpace("s1", "One", null, null, null, emptyList())),
        )
        vm.reload()
        advanceUntilIdle()
        vm.appCameToForeground()
        assertNull(vm.launchPending.value)
    }

    @Test
    fun spacesAsksForSpacesSignedIn() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(browser = oneSpaceBrowser(), preferences = launchPreferences(LaunchDestination.SPACES))
        vm.completeSignIn(snapshot())
        advanceUntilIdle()

        vm.appCameToForeground()
        assertEquals(LaunchDestination.SPACES, vm.launchPending.value)
        vm.consumeLaunchDestination()

        vm.appCameToForeground()
        assertNull(vm.launchPending.value)
    }

    @Test
    fun spacesFallsBackToTheTabSwitcherSignedOut() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel(preferences = launchPreferences(LaunchDestination.SPACES))

        vm.appCameToForeground()
        assertNull(vm.launchPending.value)
    }

    @Test
    fun incomingLinkOpensWhileSignedOut() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository()
        val vm = newViewModel(browser = browser)

        vm.openLinkFromAnotherApp("https://example.com/from-another-app")

        // No account and no sync: the link is ready for the browser at once,
        // rather than waiting for a sign-in that may never come.
        assertNull(vm.session.value)
        assertEquals("https://example.com/from-another-app", vm.incomingLink.value)
        assertEquals(0, browser.refreshCalls)

        vm.consumeIncomingLink()
        assertNull(vm.incomingLink.value)
    }

    @Test
    fun linksWaitingTogetherAreAllKeptInOrder() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        val first = "https://example.com/1"
        val second = "https://example.com/2"

        listOf(first, second, first).forEach(vm::openLinkFromAnotherApp)

        assertEquals(listOf(first, second), vm.waitingIncomingLinks)
        assertEquals(first, vm.incomingLink.value)
        vm.consumeIncomingLink()
        assertEquals(second, vm.incomingLink.value)
        vm.consumeIncomingLink()
        assertNull(vm.incomingLink.value)
    }

    @Test
    fun incomingLinkDropsWhatIsNotAWebAddress() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()

        for (url in listOf(
            "javascript:alert(1)",
            "file:///etc/hosts",
            "content://com.example/secret",
            "intent://scan/#Intent;scheme=zxing;end",
            "mailto:nobody@example.com",
            "  ",
        )) {
            vm.openLinkFromAnotherApp(url)
            assertNull(url, vm.incomingLink.value)
        }
    }

    @Test
    fun selectSpacePersistsOnlyValidIndex() = runTest(mainDispatcherRule.testDispatcher) {
        val space = ZenSpaces.ZenSpace(
            id = "s1",
            name = "One",
            icon = null,
            containerGuid = null,
            theme = null,
            pinned = emptyList(),
        )
        val browser = FakeBrowserRepository(snapshot = ZenSpaces.ZenSnapshot(listOf(space)))
        val vm = newViewModel(browser = browser)

        vm.completeSignIn(snapshot())
        advanceUntilIdle()
        assertEquals(1, vm.browser.value.snapshot.spaces.size)

        vm.selectSpace(0)
        assertEquals(0, vm.browser.value.selectedIndex)
        assertEquals("s1", browser.lastSpace)

        browser.lastSpace = null
        vm.selectSpace(3)
        assertEquals(0, vm.browser.value.selectedIndex)
        assertNull(browser.lastSpace)
    }

    @Test
    fun theBookmarksPageIsNotPersistedAsTheLastSpace() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository(snapshot = ZenSpaces.ZenSnapshot(threeSpaces()))
        val vm = newViewModel(browser = browser)

        vm.completeSignIn(snapshot())
        advanceUntilIdle()
        // A nonzero index: a reset to 0 in show/hide would otherwise pass.
        vm.selectSpace(2)
        val persisted = browser.lastSpace
        assertEquals("c", persisted)
        assertEquals(2, vm.browser.value.selectedIndex)

        vm.showBookmarks()
        assertTrue(vm.browser.value.showingBookmarks)
        // The space index stays put, and the bookmarks page writes no space id.
        assertEquals(2, vm.browser.value.selectedIndex)
        assertEquals(persisted, browser.lastSpace)

        // A relaunch restores the last space, never the bookmarks page.
        val relaunched = newViewModel(browser = browser)
        assertFalse(relaunched.browser.value.showingBookmarks)
        assertEquals(2, relaunched.browser.value.selectedIndex)

        vm.hideBookmarks()
        assertFalse(vm.browser.value.showingBookmarks)
        assertEquals(2, vm.browser.value.selectedIndex)
    }

    @Test
    fun relaunchRestoresTheLastSpaceFromTheCache() {
        AccountStore.save(context, snapshot())
        val browser = FakeBrowserRepository(snapshot = ZenSpaces.ZenSnapshot(threeSpaces()))
        browser.lastSpace = "c"

        // Constructing the view model is the relaunch: the cache and the
        // persisted id are read before the drawer is ever drawn.
        val vm = newViewModel(browser = browser)

        assertEquals(2, vm.browser.value.selectedIndex)
    }

    @Test
    fun relaunchWithAGoneLastSpaceShowsTheFirst() {
        AccountStore.save(context, snapshot())
        val browser = FakeBrowserRepository(snapshot = ZenSpaces.ZenSnapshot(threeSpaces()))
        browser.lastSpace = "gone"

        val vm = newViewModel(browser = browser)

        assertEquals(0, vm.browser.value.selectedIndex)
    }

    @Test
    fun refreshWithNoCacheYetRestoresTheLastSpace() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository(snapshot = ZenSpaces.ZenSnapshot(threeSpaces()))
        browser.lastSpace = "b"
        val vm = newViewModel(browser = browser)

        vm.completeSignIn(snapshot())
        advanceUntilIdle()

        assertEquals(1, vm.browser.value.selectedIndex)
    }

    private fun threeSpaces() = listOf("a", "b", "c").map { id ->
        ZenSpaces.ZenSpace(
            id = id,
            name = id.uppercase(),
            icon = null,
            containerGuid = null,
            theme = null,
            pinned = emptyList(),
        )
    }

    @Test
    fun renameTabAppliesOptimisticallyAndForwardsRawLabel() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab())
        val vm = newViewModel(browser = browser)
        vm.completeSignIn(snapshot())
        advanceUntilIdle()

        vm.renameTab("tab-1", "  Work  ")

        // Visible name updates synchronously, before the write is confirmed.
        val tab = vm.browser.value.snapshot.spaces.first().pinned
            .filterIsInstance<ZenSpaces.ZenItem.Tab>().first().tab
        assertEquals("Work", tab.staticLabel)

        runCurrent()
        assertEquals("tab-1" to "  Work  ", browser.renamed.single())
    }

    @Test
    fun pinTabMovesRowToPinnedSectionAndForwardsWrite() = runTest(mainDispatcherRule.testDispatcher) {
        val normal = ZenSpaces.ZenTab(id = "n1", url = "https://n.example", title = "Normal", staticLabel = "Keep")
        val pinnedSnapshot = ZenSpaces.ZenSnapshot(
            spaces = listOf(
                ZenSpaces.ZenSpace(
                    id = "s1",
                    name = "One",
                    icon = null,
                    containerGuid = null,
                    theme = null,
                    pinned = emptyList(),
                    tabs = listOf(ZenSpaces.ZenItem.Tab(normal)),
                ),
            ),
        )
        val browser = FakeBrowserRepository(snapshot = pinnedSnapshot)
        val vm = newViewModel(browser = browser)
        vm.completeSignIn(snapshot())
        advanceUntilIdle()

        vm.pinTab("n1", "s1")

        // The row leaves the normal section synchronously, before the write.
        val space = vm.browser.value.snapshot.spaces.first()
        assertTrue(space.tabs.isEmpty())
        assertEquals(listOf("n1"), space.pinned.map { it.id })
        assertEquals("Keep", (space.pinned.single() as ZenSpaces.ZenItem.Tab).tab.staticLabel)

        runCurrent()
        assertEquals("n1" to "s1", browser.pinnedTabs.single())
    }

    @Test
    fun pinTabReloadsAndSnapsBackWhenWriteFails() = runTest(mainDispatcherRule.testDispatcher) {
        val original = ZenSpaces.ZenSnapshot(
            spaces = listOf(
                ZenSpaces.ZenSpace(
                    id = "s1",
                    name = "One",
                    icon = null,
                    containerGuid = null,
                    theme = null,
                    pinned = emptyList(),
                    tabs = listOf(
                        ZenSpaces.ZenItem.Tab(
                            ZenSpaces.ZenTab(id = "n1", url = "https://n.example", title = "Normal"),
                        ),
                    ),
                ),
            ),
        )
        val browser = FakeBrowserRepository(snapshot = original).apply {
            pinError = RuntimeException("boom")
        }
        val vm = newViewModel(browser = browser)
        vm.completeSignIn(snapshot())
        advanceUntilIdle()
        val refreshesBefore = browser.refreshCalls

        vm.pinTab("n1", "s1")

        // The optimistic move happens synchronously...
        assertTrue(vm.browser.value.snapshot.spaces.first().tabs.isEmpty())
        advanceUntilIdle()

        // ...and the failed write reloads, so the row snaps back to normal.
        val space = vm.browser.value.snapshot.spaces.first()
        assertEquals(listOf("n1"), space.tabs.map { it.id })
        assertTrue(space.pinned.isEmpty())
        assertEquals("n1" to "s1", browser.pinnedTabs.single())
        assertTrue(browser.refreshCalls > refreshesBefore)
    }

    private fun snapshotWithPinnedTab(): ZenSpaces.ZenSnapshot {
        val tab = ZenSpaces.ZenTab(id = "tab-1", url = "https://example.com", title = "Example")
        val space = ZenSpaces.ZenSpace(
            id = "s1",
            name = "One",
            icon = null,
            containerGuid = null,
            theme = null,
            pinned = listOf(ZenSpaces.ZenItem.Tab(tab)),
        )
        return ZenSpaces.ZenSnapshot(listOf(space))
    }

    @Test
    fun reviewPromptFiresOnceWhenSyncedTabsAreVisible() = runTest(mainDispatcherRule.testDispatcher) {
        val prefs = FakePreferencesRepository()
        val vm = newViewModel(
            browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab()),
            preferences = prefs,
        )
        val received = mutableListOf<Unit>()
        backgroundScope.launch { vm.reviewRequests.collect { received += it } }

        vm.completeSignIn(snapshot())
        runCurrent()
        vm.requestReviewIfEligible()
        runCurrent()
        assertEquals(1, received.size)
        assertTrue(prefs.reviewRequested)

        vm.requestReviewIfEligible()
        runCurrent()
        assertEquals(1, received.size)
    }

    @Test
    fun reviewPromptSkippedWithoutSyncedTabs() = runTest(mainDispatcherRule.testDispatcher) {
        val space = ZenSpaces.ZenSpace(
            id = "s1",
            name = "One",
            icon = null,
            containerGuid = null,
            theme = null,
            pinned = emptyList(),
        )
        val vm = newViewModel(browser = FakeBrowserRepository(snapshot = ZenSpaces.ZenSnapshot(listOf(space))))
        val received = mutableListOf<Unit>()
        backgroundScope.launch { vm.reviewRequests.collect { received += it } }

        vm.completeSignIn(snapshot())
        advanceUntilIdle()
        vm.requestReviewIfEligible()
        runCurrent()
        assertTrue(received.isEmpty())
        assertFalse(vm.browser.value.snapshot.hasSyncedTabs)
    }

    @Test
    fun reviewPromptSkippedInDemo() = runTest(mainDispatcherRule.testDispatcher) {
        val browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab())
        browser.demo = true
        val vm = newViewModel(browser = browser)
        val received = mutableListOf<Unit>()
        backgroundScope.launch { vm.reviewRequests.collect { received += it } }

        vm.requestReviewIfEligible()
        runCurrent()
        assertTrue(received.isEmpty())
    }

    @Test
    fun reviewPromptWaitsTwelveSecondsOnFirstLook() = runTest(mainDispatcherRule.testDispatcher) {
        val prefs = FakePreferencesRepository()
        val vm = newViewModel(
            browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab()),
            preferences = prefs,
        )
        val received = mutableListOf<Unit>()
        backgroundScope.launch { vm.reviewRequests.collect { received += it } }

        vm.completeSignIn(snapshot())
        runCurrent()
        assertTrue(prefs.reviewArmed)
        assertTrue(received.isEmpty())

        advanceTimeBy(11_999)
        runCurrent()
        assertTrue(received.isEmpty())

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, received.size)
        assertTrue(prefs.reviewRequested)
    }

    @Test
    fun reviewPromptOnNextOpenAfterBouncingEarly() = runTest(mainDispatcherRule.testDispatcher) {
        val prefs = FakePreferencesRepository().apply {
            reviewArmed = true
        }
        val vm = newViewModel(
            browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab()),
            preferences = prefs,
        )
        val received = mutableListOf<Unit>()
        backgroundScope.launch { vm.reviewRequests.collect { received += it } }

        vm.completeSignIn(snapshot())
        runCurrent()
        advanceTimeBy(1_499)
        runCurrent()
        assertTrue(received.isEmpty())

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, received.size)
    }

    @Test
    fun firstReviewPromptRecordsWhenItWasAsked() = runTest(mainDispatcherRule.testDispatcher) {
        val prefs = FakePreferencesRepository()
        val vm = newViewModel(
            browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab()),
            preferences = prefs,
            now = { 42L },
        )
        vm.completeSignIn(snapshot())
        advanceTimeBy(12_000)
        runCurrent()
        assertTrue(prefs.reviewRequested)
        assertEquals(42L, prefs.lastReviewAt)
    }

    @Test
    fun reviewPromptRepeatsAfterTwoWeeks() = runTest(mainDispatcherRule.testDispatcher) {
        var clock = 1_000L + TWO_WEEKS_MS
        val prefs = FakePreferencesRepository().apply {
            reviewArmed = true
            reviewRequested = true
            lastReviewAt = 1_000L
        }
        val vm = newViewModel(
            browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab()),
            preferences = prefs,
            now = { clock },
        )
        val received = mutableListOf<Unit>()
        backgroundScope.launch { vm.reviewRequests.collect { received += it } }

        vm.completeSignIn(snapshot())
        runCurrent()
        advanceTimeBy(11_999)
        runCurrent()
        assertTrue(received.isEmpty())

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, received.size)
        assertEquals(clock, prefs.lastReviewAt)

        // The next two weeks start from this ask.
        clock += TWO_WEEKS_MS - 1
        vm.requestReviewIfEligible()
        runCurrent()
        assertEquals(1, received.size)

        clock += 1
        vm.requestReviewIfEligible()
        runCurrent()
        assertEquals(2, received.size)
    }

    @Test
    fun reviewPromptNotRepeatedBeforeTwoWeeks() = runTest(mainDispatcherRule.testDispatcher) {
        val prefs = FakePreferencesRepository().apply {
            reviewArmed = true
            reviewRequested = true
            lastReviewAt = 1_000L
        }
        val vm = newViewModel(
            browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab()),
            preferences = prefs,
            now = { 1_000L + TWO_WEEKS_MS - 1 },
        )
        val received = mutableListOf<Unit>()
        backgroundScope.launch { vm.reviewRequests.collect { received += it } }

        vm.completeSignIn(snapshot())
        advanceTimeBy(20_000)
        runCurrent()
        vm.requestReviewIfEligible()
        runCurrent()
        assertTrue(received.isEmpty())
        assertEquals(1_000L, prefs.lastReviewAt)
    }

    @Test
    fun repeatClockStartsNowForEarlierAsks() = runTest(mainDispatcherRule.testDispatcher) {
        val prefs = FakePreferencesRepository().apply {
            reviewArmed = true
            reviewRequested = true
        }
        val vm = newViewModel(
            browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab()),
            preferences = prefs,
            now = { 5_000L },
        )
        val received = mutableListOf<Unit>()
        backgroundScope.launch { vm.reviewRequests.collect { received += it } }

        vm.completeSignIn(snapshot())
        advanceTimeBy(20_000)
        runCurrent()
        assertTrue(received.isEmpty())
        assertEquals(5_000L, prefs.lastReviewAt)
    }

    // Onboarding

    @Test
    fun onboardingStartsFromWhatIsSaved() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        vm.setSearchEngine(SearchEngine.ECOSIA)
        vm.setKeptPageLifetime(KeptPageLifetime.THREE_DAYS)
        vm.setLaunchDestination(LaunchDestination.LAST_TAB)

        val choices = vm.onboardingChoices(
            ContentBlockingSettings(trackers = false, cookieBannerMode = CookieBannerMode.ACCEPT),
        )

        assertEquals(
            OnboardingChoices(
                searchEngineId = SearchEngine.ECOSIA.id,
                // Ads and trackers share a switch: on only when both are.
                blocksAdsAndTrackers = false,
                cookies = CookieBannerMode.ACCEPT,
                keptPageLifetime = KeptPageLifetime.THREE_DAYS,
                launchDestination = LaunchDestination.LAST_TAB,
            ),
            choices,
        )
    }

    @Test
    fun onboardingSavesEveryChangedChoice() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        val initial = vm.onboardingChoices(ContentBlockingSettings())

        vm.saveOnboarding(
            initial.copy(
                searchEngineId = SearchEngine.BRAVE.id,
                keptPageLifetime = KeptPageLifetime.TWELVE_HOURS,
                launchDestination = LaunchDestination.SEARCH,
            ),
            initial,
        )

        val saved = vm.preferences.value
        assertEquals(SearchEngine.BRAVE, saved.searchEngine)
        assertEquals(KeptPageLifetime.TWELVE_HOURS, saved.keptPageLifetime)
        assertEquals(LaunchDestination.SEARCH, saved.launchDestination)
    }

    @Test
    fun onboardingLeavesAnUnchangedCustomEngineAlone() = runTest(mainDispatcherRule.testDispatcher) {
        val vm = newViewModel()
        assertNull(vm.addSearchEngine("Mine", "https://example.com/?q={query}"))
        val before = vm.preferences.value
        val initial = vm.onboardingChoices(ContentBlockingSettings())

        vm.saveOnboarding(initial, initial)

        assertEquals(before, vm.preferences.value)
        assertEquals("Mine", vm.preferences.value.searchEngine.displayName)
    }

    @Test
    fun reviewPromptWaitsForALaterLaunchAfterTheOnboarding() = runTest(mainDispatcherRule.testDispatcher) {
        val prefs = FakePreferencesRepository().apply { reviewArmed = true }
        val vm = newViewModel(
            browser = FakeBrowserRepository(snapshot = snapshotWithPinnedTab()),
            preferences = prefs,
        )
        val received = mutableListOf<Unit>()
        backgroundScope.launch { vm.reviewRequests.collect { received += it } }
        vm.noteOnboardingShown()

        vm.completeSignIn(snapshot())
        advanceTimeBy(60_000)
        runCurrent()

        // The tabs are there: only the onboarding holds the question back.
        assertTrue(vm.browser.value.snapshot.hasSyncedTabs)
        assertTrue(received.isEmpty())
        assertFalse(prefs.reviewRequested)
    }
}

private class FakeLoginCompleter(
    private val result: AccountStore.AccountSnapshot?,
    private val failure: Exception? = null,
) : LoginCompleter {
    override suspend fun complete(login: FxAWebLogin): AccountStore.AccountSnapshot {
        failure?.let { throw it }
        return result!!
    }
}

private class FakeBrowserRepository(
    var snapshot: ZenSpaces.ZenSnapshot? = null,
) : BrowserRepository {
    data class AddedTab(
        val url: String,
        val title: String,
        val spaceId: String,
        val folderId: String?,
        val kind: SaveKind = SaveKind.PINNED,
    )

    val added = mutableListOf<AddedTab>()
    val deleted = mutableListOf<String>()
    val renamed = mutableListOf<Pair<String, String>>()
    val pinnedTabs = mutableListOf<Pair<String, String>>()
    var pinError: Throwable? = null
    var lastSpace: String? = null
    var refreshGate: CompletableDeferred<Unit>? = null
    var refreshCalls = 0
    /** Thrown by the next refresh calls, in order, before succeeding. */
    val refreshFailures = mutableListOf<Exception>()
    var deleteFailure: Exception? = null
    var demo = false

    override val cachedSnapshot: ZenSpaces.ZenSnapshot?
        get() = snapshot

    override fun lastSpaceId(): String? = lastSpace

    override fun setLastSpaceId(id: String?) {
        lastSpace = id
    }

    override suspend fun refresh(): ZenSpaces.ZenSnapshot {
        refreshCalls++
        refreshGate?.await()
        if (refreshFailures.isNotEmpty()) throw refreshFailures.removeAt(0)
        return snapshot ?: ZenSpaces.ZenSnapshot(emptyList())
    }

    override suspend fun addTab(
        url: String,
        title: String,
        spaceId: String,
        folderId: String?,
        kind: SaveKind,
    ): SpacesSyncService.AddTabOutcome {
        added += AddedTab(url, title, spaceId, folderId, kind)
        return SpacesSyncService.AddTabOutcome("tab-${added.size}", kind)
    }

    override suspend fun deleteTab(id: String) {
        deleted += id
        deleteFailure?.let { throw it }
    }

    override suspend fun renameTab(id: String, label: String) {
        renamed += id to label
    }

    override suspend fun moveTab(id: String, spaceId: String, folderId: String?) = Unit

    override suspend fun pinTab(id: String, spaceId: String) {
        pinnedTabs += id to spaceId
        pinError?.let { throw it }
    }

    override fun isDemo(): Boolean = demo

    override fun saveKind(): SaveKind = SaveKind.PINNED
}

private const val TWO_WEEKS_MS = 14L * 24 * 60 * 60 * 1000

private class FakePreferencesRepository : PreferencesRepository {
    var state = PreferencesState()
    var syncSetupDismissedFlag = false
    var reviewRequested = false
    var reviewArmed = false
    var lastReviewAt: Long? = null

    override fun load(): PreferencesState = state

    override fun setSearchEngine(engine: SearchEngine) {
        state = state.copy(searchEngine = engine)
    }

    override fun setCustomSearchEngines(engines: List<SearchEngine>) {
        state = state.copy(customSearchEngines = engines)
    }

    override fun setOpenSpaceLinksExternally(enabled: Boolean) {
        state = state.copy(openSpaceLinksExternally = enabled)
    }

    override fun setEssentialsColumns(columns: EssentialsColumns) {
        state = state.copy(essentialsColumns = columns)
    }

    override fun setSaveKind(kind: SaveKind) {
        state = state.copy(saveKind = kind)
    }

    override fun setBookmarksZenToolbarOnly(enabled: Boolean) {
        state = state.copy(bookmarksZenToolbarOnly = enabled)
    }

    override fun setBookmarkSourceEnabled(source: BookmarksSource, enabled: Boolean) {
        state = when (source) {
            BookmarksSource.LOCAL -> state.copy(bookmarksCustomEnabled = enabled)
            BookmarksSource.ZEN -> state.copy(bookmarksZenEnabled = enabled)
        }
    }

    override fun setLaunchDestination(destination: LaunchDestination) {
        state = state.copy(launchDestination = destination)
    }

    override fun setSpacesFullScreen(enabled: Boolean) {
        state = state.copy(spacesFullScreen = enabled)
    }

    override fun setPeekSpaceTabs(enabled: Boolean) {
        state = state.copy(peekSpaceTabs = enabled)
    }

    override fun setKeptPageLifetime(lifetime: KeptPageLifetime) {
        state = state.copy(keptPageLifetime = lifetime)
    }

    override fun setForceDark(enabled: Boolean) {
        state = state.copy(forceDark = enabled)
    }

    override fun setForceDarkSchedule(schedule: ForceDarkSchedule) {
        state = state.copy(forceDarkSchedule = schedule)
    }

    override fun setControlsMode(mode: BrowserControlsMode) {
        state = state.copy(controlsMode = mode)
    }

    override fun setTabLayout(layout: TabLayout) {
        state = state.copy(tabLayout = layout)
    }

    override fun setPageZoom(zoom: Int) {
        state = state.copy(pageZoom = zoom)
    }

    override fun setRequestDesktopSite(enabled: Boolean) {
        state = state.copy(requestDesktopSite = enabled)
    }

    override fun setLinkPreviews(enabled: Boolean) {
        state = state.copy(linkPreviews = enabled)
    }

    override fun syncSetupHintDismissed(): Boolean = syncSetupDismissedFlag

    override fun setSyncSetupHintDismissed(dismissed: Boolean) {
        syncSetupDismissedFlag = dismissed
    }

    override fun didRequestReview(): Boolean = reviewRequested

    override fun setDidRequestReview(requested: Boolean) {
        reviewRequested = requested
    }

    override fun didArmReviewPrompt(): Boolean = reviewArmed

    override fun setDidArmReviewPrompt(armed: Boolean) {
        reviewArmed = armed
    }

    override fun lastReviewRequestedAt(): Long? = lastReviewAt

    override fun setLastReviewRequestedAt(millis: Long) {
        lastReviewAt = millis
    }
}

private class FakeActivityRepository : ActivityRepository {
    override suspend fun load(): SyncedActivityService.Activity =
        SyncedActivityService.Activity(emptyList())
}

private class FakeAppContext : ContextWrapper(null) {
    private val prefs = mutableMapOf<String, String>()
    private val files = File(System.getProperty("java.io.tmpdir"), "zen-appvm-${System.nanoTime()}")

    override fun getApplicationContext(): Context = this

    override fun getFilesDir(): File = files

    override fun getNoBackupFilesDir(): File = files

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        FakePrefsSharedPreferences(prefs)
}

private class FakePrefsSharedPreferences(
    private val values: MutableMap<String, String>,
) : SharedPreferences {
    override fun getAll(): MutableMap<String, *> = values

    override fun getString(key: String?, defValue: String?): String? = values[key] ?: defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues

    override fun getInt(key: String?, defValue: Int): Int = defValue

    override fun getLong(key: String?, defValue: Long): Long = defValue

    override fun getFloat(key: String?, defValue: Float): Float = defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue

    override fun contains(key: String?): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = FakePrefsEditor(values)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

private class FakePrefsEditor(
    private val values: MutableMap<String, String>,
) : SharedPreferences.Editor {
    override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
        if (key != null && value != null) values[key] = value
    }

    override fun putStringSet(key: String?, defValues: MutableSet<String>?): SharedPreferences.Editor = this

    override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this

    override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this

    override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this

    override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this

    override fun remove(key: String?): SharedPreferences.Editor = apply { values.remove(key) }

    override fun clear(): SharedPreferences.Editor = apply { values.clear() }

    override fun commit(): Boolean = true

    override fun apply() = Unit
}

private class FakeSecurePrefsStore : AccountStore.AccountPrefsStore {
    val values = mutableMapOf<String, String>()

    override fun read(key: String): String? = values[key]

    override fun write(key: String, value: String): Boolean {
        values[key] = value
        return true
    }

    override fun remove(key: String) {
        values.remove(key)
    }
}

private class EmptyLegacyPlainStore : AccountStore.LegacyPlainStore {
    override fun read(key: String): String? = null

    override fun delete() = Unit
}

/**
 * Send Tab stand-in for the sign-out test: a registration that is out on the
 * network until the test releases it, and a reset that records whether the
 * account was already gone when it ran. `stored` stands in for the service's
 * persisted state.
 */
private class FakeSignOutSendTabProvider(private val context: Context) : SendTabProvider {
    private val lock = Any()
    private val recorded = mutableListOf<String>()

    val order: List<String>
        get() = synchronized(lock) { recorded.toList() }

    @Volatile
    var stored: String? = null

    @Volatile
    var sawAccountAtReset: Boolean = true

    @Volatile
    var resetSession: String? = null

    var registrationGate: CompletableDeferred<Unit> = CompletableDeferred()
    val resetRan = CompletableDeferred<Unit>()

    private fun note(event: String) {
        synchronized(lock) { recorded += event }
    }

    override suspend fun registerIfNeeded() {
        note("register.start")
        registrationGate.await()
        // The commit after the network: only while the account is still there.
        if (AccountStore.isSignedIn(context)) {
            stored = "state"
            note("register.commit")
        } else {
            note("register.dropped")
        }
    }

    override suspend fun devices(): List<SendTabDevice> = emptyList()

    override suspend fun send(url: String, title: String, to: SendTabDevice) = Unit

    override suspend fun receive() = Unit

    override suspend fun drainInbox(sessionHash: String?): List<ReceivedTab> = emptyList()

    override suspend fun currentSessionHash(): String? = null

    override suspend fun reset(sessionHash: String?) {
        resetSession = sessionHash
        sawAccountAtReset = AccountStore.isSignedIn(context)
        // The state belongs to the session that is leaving.
        if (stored != null && (sessionHash == null || sessionHash == sendTabSessionHash("aa"))) {
            stored = null
        }
        note("reset")
        resetRan.complete(Unit)
    }
}

/** Send Tab with no secure storage and no network, for tests that don't care. */
private class NoopSendTabProvider : SendTabProvider {
    override suspend fun registerIfNeeded() = Unit

    override suspend fun devices(): List<SendTabDevice> = emptyList()

    override suspend fun send(url: String, title: String, to: SendTabDevice) = Unit

    override suspend fun receive() = Unit

    override suspend fun drainInbox(sessionHash: String?): List<ReceivedTab> = emptyList()

    override suspend fun currentSessionHash(): String? = null

    override suspend fun reset(sessionHash: String?) = Unit
}

/** Private pages on a WebView without profiles: see [BrowserPages]'s start. */
class PrivatePagesWithoutProfilesTests {
    @Test
    fun privatePagesThatCannotStayPrivateCloseAtStart() {
        val dir = File(System.getProperty("java.io.tmpdir"), "zen-private-${System.nanoTime()}")
        try {
            val store = de.kjell.zencompanion.data.OpenPagesStore(dir)
            store.open("https://a.example/", privateProfile = "private-a")
            val normal = store.open("https://b.example/")

            // The unit tests' WebView has no profiles, like an old one.
            val pages = BrowserPages(FakeAppContext(), store, FakeBrowserRepository())

            assertEquals(listOf(normal.id), pages.store.pages.value.map { it.id })
            assertTrue(pages.store.privateProfiles().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}

/** The Settings Page zoom starts a new page only: an open page keeps its own. */
class PageZoomLifetimeTests {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun theSettingsZoomDoesNotTouchAPageAlreadyOpen() {
        val dir = File(System.getProperty("java.io.tmpdir"), "zen-zoom-${System.nanoTime()}")
        try {
            val store = OpenPagesStore(dir)
            val pages = BrowserPages(FakeAppContext(), store, FakeBrowserRepository())
            val first = pages.open("https://a.example/")
            assertEquals(1f, pages.session(first.id)!!.viewModel.state.value.pageZoom, 0.0001f)

            pages.updateDisplayDefaults(desktopSite = false, pageZoom = 1.5f)

            // Still at the level it was made at, not the one just chosen.
            assertEquals(1f, pages.session(first.id)!!.viewModel.state.value.pageZoom, 0.0001f)
            // The page opened after the change starts at the new level.
            val second = pages.open("https://b.example/")
            assertEquals(1.5f, pages.session(second.id)!!.viewModel.state.value.pageZoom, 0.0001f)
        } finally {
            dir.deleteRecursively()
        }
    }
}

/** The Settings "Request desktop site" starts a new page only: an open page keeps its own. */
class PageDesktopLifetimeTests {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun theSettingsDesktopDefaultDoesNotFlipAPageAlreadyOpen() {
        val dir = File(System.getProperty("java.io.tmpdir"), "zen-desktop-${System.nanoTime()}")
        try {
            val store = OpenPagesStore(dir)
            val pages = BrowserPages(FakeAppContext(), store, FakeBrowserRepository())
            val first = pages.open("https://a.example/")
            assertFalse(pages.session(first.id)!!.viewModel.state.value.requestsDesktopSite)

            pages.updateDisplayDefaults(desktopSite = true, pageZoom = 1f)

            // The open page stays mobile; only the page opened after the
            // change starts in desktop mode.
            assertFalse(pages.session(first.id)!!.viewModel.state.value.requestsDesktopSite)
            val second = pages.open("https://b.example/")
            assertTrue(pages.session(second.id)!!.viewModel.state.value.requestsDesktopSite)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aKeptPageKeepsItsDesktopChoiceAfterTheGlobalDefaultChanged() {
        val dir = File(System.getProperty("java.io.tmpdir"), "zen-desktop-${System.nanoTime()}")
        try {
            val store = OpenPagesStore(dir)
            val pages = BrowserPages(FakeAppContext(), store, FakeBrowserRepository())
            val page = pages.open("https://a.example/")
            pages.store.promote(page.id) { OpenPagesStore.PageExit(failed = false, pinnedHere = false, browsedAway = false) }

            // The next launch reads the Settings default as on, but the page
            // comes back mobile: the default only starts a page.
            val reopened = BrowserPages(FakeAppContext(), OpenPagesStore(dir), FakeBrowserRepository())
            reopened.updateDisplayDefaults(desktopSite = true, pageZoom = 1f)
            assertFalse(reopened.session(page.id)!!.viewModel.state.value.requestsDesktopSite)
            // A new page still takes the default.
            val fresh = reopened.open("https://b.example/")
            assertTrue(reopened.session(fresh.id)!!.viewModel.state.value.requestsDesktopSite)
        } finally {
            dir.deleteRecursively()
        }
    }
}
