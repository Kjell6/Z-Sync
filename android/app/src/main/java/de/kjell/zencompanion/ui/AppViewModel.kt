package de.kjell.zencompanion.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.data.AppEvents
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.BookmarksSaving
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.BrowserControlsMode
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.DemoCatalog
import de.kjell.zencompanion.data.EssentialsColumns
import de.kjell.zencompanion.data.ForceDarkSchedule
import de.kjell.zencompanion.data.LaunchDestination
import de.kjell.zencompanion.data.OnboardingChoices
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.data.SearchEngine
import de.kjell.zencompanion.data.SearchEngines
import de.kjell.zencompanion.data.SearchEngineTemplate
import de.kjell.zencompanion.data.SearchEngineValidation
import de.kjell.zencompanion.data.TabLayout
import de.kjell.zencompanion.data.SnapshotCache
import de.kjell.zencompanion.data.SpacesSyncCacheOps
import de.kjell.zencompanion.favicon.FaviconLoader
import de.kjell.zencompanion.sync.FxAClient
import de.kjell.zencompanion.sync.FxACrypto
import de.kjell.zencompanion.sync.BookmarksSyncService
import de.kjell.zencompanion.sync.SendTabProvider
import de.kjell.zencompanion.sync.SendTabProviders
import de.kjell.zencompanion.sync.sendTabSessionHash
import de.kjell.zencompanion.sync.SpacesSyncService
import de.kjell.zencompanion.sync.SyncError
import de.kjell.zencompanion.sync.SyncedActivityService
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.screens.FxAWeb
import de.kjell.zencompanion.ui.screens.FxAWebLogin
import de.kjell.zencompanion.ui.screens.sameTabUrl
import de.kjell.zencompanion.ui.sendtab.ReceivedTabs
import de.kjell.zencompanion.ui.sendtab.SendTabReceiver
import de.kjell.zencompanion.util.FriendlyError
import de.kjell.zencompanion.widget.WidgetLink
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BrowserState(
    val snapshot: ZenSpaces.ZenSnapshot = ZenSpaces.ZenSnapshot.empty,
    val selectedIndex: Int = 0,
    /**
     * The bookmarks page showing, as its index among the bookmark pages that
     * sit before space 0 (Custom, then Zen); null while a space shows.
     * [selectedIndex] keeps meaning "space" either way, so it is never
     * touched while bookmarks are up. Never persisted: a launch restores the
     * last space.
     */
    val bookmarksPage: Int? = null,
    val loading: Boolean = false,
    val loadErrorRes: Int? = null,
    val zeroSpaces: Boolean = false,
    val syncSetupHintDismissed: Boolean = false,
    /** Reason a delete just failed, shown briefly in the status line. */
    @StringRes val deleteErrorRes: Int? = null,
) {
    /** A bookmarks page is showing, not a space. */
    val showingBookmarks: Boolean get() = bookmarksPage != null

    /**
     * Setup card while spaces synced but nothing in them: pinned/normal tabs
     * and essentials only sync when Zen's "Sync your sidebar across devices"
     * switch is on.
     */
    val showSyncSetupHint: Boolean
        get() = snapshot.spaces.isNotEmpty() &&
            !snapshot.hasSyncedTabs &&
            !syncSetupHintDismissed
}

/** Resolves a captured web login into the account snapshot to persist. */
interface LoginCompleter {
    suspend fun complete(login: FxAWebLogin): AccountStore.AccountSnapshot
}

/** FxA-backed default: fetch kB, hand back the snapshot for `completeSignIn`. */
internal class FxaLoginCompleter : LoginCompleter {
    override suspend fun complete(login: FxAWebLogin): AccountStore.AccountSnapshot = withContext(Dispatchers.IO) {
        val fxa = FxAClient(transport = AccountStore.authTransport)
        val result = fxa.completeWebLogin(
            email = login.email,
            uid = login.uid,
            sessionToken = login.sessionToken,
            keyFetchToken = login.keyFetchToken,
            unwrapBKeyHex = login.unwrapBKey,
        )
        AccountStore.AccountSnapshot(
            email = login.email,
            uid = result.uid,
            sessionTokenHex = result.session,
            kBHex = FxACrypto.hex(result.kB),
        )
    }
}

/**
 * Sync/browser data owner for the app shell: spaces refresh, tab writes,
 * the cached snapshot and the persisted "last space" id. UI code never talks
 * to [SpacesSyncService] directly.
 */
interface BrowserRepository {
    val cachedSnapshot: ZenSpaces.ZenSnapshot?
    fun lastSpaceId(): String?
    fun setLastSpaceId(id: String?)
    suspend fun refresh(): ZenSpaces.ZenSnapshot
    suspend fun addTab(
        url: String,
        title: String,
        spaceId: String,
        folderId: String?,
        kind: SaveKind = SaveKind.PINNED,
    ): SpacesSyncService.AddTabOutcome
    suspend fun deleteTab(id: String)
    suspend fun renameTab(id: String, label: String)
    suspend fun moveTab(id: String, spaceId: String, folderId: String?)
    suspend fun pinTab(id: String, spaceId: String)
    fun isDemo(): Boolean
    /** Global pinned/normal choice for newly saved tabs. */
    fun saveKind(): SaveKind
}

internal class AndroidBrowserRepository(private val context: Context) : BrowserRepository {
    override val cachedSnapshot: ZenSpaces.ZenSnapshot?
        get() = SnapshotCache.cachedSnapshotShared

    override fun lastSpaceId(): String? = SnapshotCache.lastSpaceId(context)

    override fun setLastSpaceId(id: String?) = SnapshotCache.setLastSpaceId(context, id)

    override suspend fun refresh(): ZenSpaces.ZenSnapshot = SpacesSyncService.refresh(context)

    override suspend fun addTab(
        url: String,
        title: String,
        spaceId: String,
        folderId: String?,
        kind: SaveKind,
    ): SpacesSyncService.AddTabOutcome =
        withContext(Dispatchers.IO) {
            SpacesSyncService.addTab(context, url, title, spaceId, folderId, kind)
        }

    override suspend fun deleteTab(id: String) = withContext(Dispatchers.IO) {
        SpacesSyncService.deleteTab(context, id)
    }

    override suspend fun renameTab(id: String, label: String) = withContext(Dispatchers.IO) {
        SpacesSyncService.renameTab(context, id, label)
    }

    override suspend fun moveTab(id: String, spaceId: String, folderId: String?) = withContext(Dispatchers.IO) {
        SpacesSyncService.moveTab(context, id, spaceId, folderId)
    }

    override suspend fun pinTab(id: String, spaceId: String) = withContext(Dispatchers.IO) {
        SpacesSyncService.pinTab(context, id, spaceId)
    }

    override fun isDemo(): Boolean = AccountStore.isDemo(context)

    override fun saveKind(): SaveKind = BrowserSettings.getSaveKind(context)
}

/** User-facing preferences mirrored into the settings sheet. */
data class PreferencesState(
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    /** User-defined engines shown after the built-ins in the picker. */
    val customSearchEngines: List<SearchEngine> = emptyList(),
    /** Links opened from the synced spaces drawer leave Tara Browser for the default browser. */
    val openSpaceLinksExternally: Boolean = false,
    /** How many essentials share one grid row: adaptive (default) or a fixed 1-5. */
    val essentialsColumns: EssentialsColumns = EssentialsColumns.AUTOMATIC,
    /** Pinned (default) or normal tab for tabs saved from share/mini browser. */
    val saveKind: SaveKind = SaveKind.PINNED,
    /** The app's own bookmarks are on: their page sits before the first space. */
    val bookmarksCustomEnabled: Boolean = true,
    /** Zen (Firefox Sync) bookmarks are on; effective only with an account or demo. */
    val bookmarksZenEnabled: Boolean = false,
    /** The Zen bookmarks page lists only the Bookmarks Toolbar's contents. */
    val bookmarksZenToolbarOnly: Boolean = false,
    /** What a cold start opens: the tab switcher (default), search, last tab or spaces. */
    val launchDestination: LaunchDestination = LaunchDestination.TABS,
    /** The spaces open over the whole width, with a handle at the start edge to go back. */
    val spacesFullScreen: Boolean = false,
    /** A tab tapped in a space floats over the spaces as a preview card. */
    val peekSpaceTabs: Boolean = false,
    /** How long an open page stays once it was last used. */
    val keptPageLifetime: KeptPageLifetime = KeptPageLifetime.MONTH,
    /** Darken pages through Dark Reader. */
    val forceDark: Boolean = false,
    /** When force dark applies: always, or only while the device is dark. */
    val forceDarkSchedule: ForceDarkSchedule = ForceDarkSchedule.ALWAYS,
    /** The browser shows both bars (default) or only its lower dock. */
    val controlsMode: BrowserControlsMode = BrowserControlsMode.STANDARD,
    /** How open tabs are arranged in the tab switcher. */
    val tabLayout: TabLayout = TabLayout.APP_SWITCHER,
    /** Global page zoom in percent. */
    val pageZoom: Int = 100,
    /** Pages load the desktop version of a site when it has one. */
    val requestDesktopSite: Boolean = false,
    /** Long-pressing a link shows a preview of the page. */
    val linkPreviews: Boolean = true,
)

/**
 * Preferences owner: search engine, external-browser toggle, essentials
 * columns and the onboarding flags (sync-setup hint, share-extension tip).
 */
interface PreferencesRepository {
    fun load(): PreferencesState
    fun setSearchEngine(engine: SearchEngine)
    fun setCustomSearchEngines(engines: List<SearchEngine>)
    fun setOpenSpaceLinksExternally(enabled: Boolean)
    fun setEssentialsColumns(columns: EssentialsColumns)
    fun setSaveKind(kind: SaveKind)
    fun setBookmarkSourceEnabled(source: BookmarksSource, enabled: Boolean)
    fun setBookmarksZenToolbarOnly(enabled: Boolean)
    fun setLaunchDestination(destination: LaunchDestination)
    fun setSpacesFullScreen(enabled: Boolean)
    fun setPeekSpaceTabs(enabled: Boolean)
    fun setKeptPageLifetime(lifetime: KeptPageLifetime)
    fun setForceDark(enabled: Boolean)
    fun setForceDarkSchedule(schedule: ForceDarkSchedule)
    fun setControlsMode(mode: BrowserControlsMode)
    fun setTabLayout(layout: TabLayout)
    fun setPageZoom(zoom: Int)
    fun setRequestDesktopSite(enabled: Boolean)
    fun setLinkPreviews(enabled: Boolean)
    fun syncSetupHintDismissed(): Boolean
    fun setSyncSetupHintDismissed(dismissed: Boolean)
    fun didRequestReview(): Boolean
    fun setDidRequestReview(requested: Boolean)
    fun didArmReviewPrompt(): Boolean
    fun setDidArmReviewPrompt(armed: Boolean)
    /** When the latest review prompt went out (epoch ms), or null. */
    fun lastReviewRequestedAt(): Long?
    fun setLastReviewRequestedAt(millis: Long)
}

internal class AndroidPreferencesRepository(private val context: Context) : PreferencesRepository {
    override fun load(): PreferencesState = PreferencesState(
        searchEngine = SearchEngines.resolve(context),
        customSearchEngines = SearchEngines.custom(context),
        openSpaceLinksExternally = BrowserSettings.getOpenSpaceLinksExternally(context),
        essentialsColumns = BrowserSettings.getEssentialsColumns(context),
        saveKind = BrowserSettings.getSaveKind(context),
        bookmarksCustomEnabled = BrowserSettings.getBookmarkSourceSwitches(context).customEnabled,
        bookmarksZenEnabled = BrowserSettings.getBookmarkSourceSwitches(context).zenEnabled,
        bookmarksZenToolbarOnly = BrowserSettings.getBookmarksZenToolbarOnly(context),
        launchDestination = BrowserSettings.getLaunchDestination(context),
        spacesFullScreen = BrowserSettings.getSpacesFullScreen(context),
        peekSpaceTabs = BrowserSettings.getPeekSpaceTabs(context),
        keptPageLifetime = BrowserSettings.getKeptPageLifetime(context),
        forceDark = BrowserSettings.getForceDark(context),
        forceDarkSchedule = BrowserSettings.getForceDarkSchedule(context),
        controlsMode = BrowserSettings.getControlsMode(context),
        tabLayout = BrowserSettings.getTabLayout(context),
        pageZoom = BrowserSettings.getPageZoom(context),
        requestDesktopSite = BrowserSettings.getRequestDesktopSite(context),
        linkPreviews = BrowserSettings.getLinkPreviews(context),
    )

    override fun setSearchEngine(engine: SearchEngine) = SearchEngines.set(context, engine)

    override fun setCustomSearchEngines(engines: List<SearchEngine>) =
        SearchEngines.setCustom(context, engines)

    override fun setOpenSpaceLinksExternally(enabled: Boolean) =
        BrowserSettings.setOpenSpaceLinksExternally(context, enabled)

    override fun setEssentialsColumns(columns: EssentialsColumns) =
        BrowserSettings.setEssentialsColumns(context, columns)

    override fun setSaveKind(kind: SaveKind) = BrowserSettings.setSaveKind(context, kind)

    override fun setBookmarkSourceEnabled(source: BookmarksSource, enabled: Boolean) =
        BrowserSettings.setBookmarkSourceEnabled(context, source, enabled)

    override fun setBookmarksZenToolbarOnly(enabled: Boolean) =
        BrowserSettings.setBookmarksZenToolbarOnly(context, enabled)

    override fun setLaunchDestination(destination: LaunchDestination) =
        BrowserSettings.setLaunchDestination(context, destination)

    override fun setSpacesFullScreen(enabled: Boolean) =
        BrowserSettings.setSpacesFullScreen(context, enabled)

    override fun setPeekSpaceTabs(enabled: Boolean) =
        BrowserSettings.setPeekSpaceTabs(context, enabled)

    override fun setKeptPageLifetime(lifetime: KeptPageLifetime) =
        BrowserSettings.setKeptPageLifetime(context, lifetime)

    override fun setForceDark(enabled: Boolean) = BrowserSettings.setForceDark(context, enabled)

    override fun setForceDarkSchedule(schedule: ForceDarkSchedule) =
        BrowserSettings.setForceDarkSchedule(context, schedule)

    override fun setControlsMode(mode: BrowserControlsMode) =
        BrowserSettings.setControlsMode(context, mode)

    override fun setTabLayout(layout: TabLayout) =
        BrowserSettings.setTabLayout(context, layout)

    override fun setPageZoom(zoom: Int) = BrowserSettings.setPageZoom(context, zoom)

    override fun setRequestDesktopSite(enabled: Boolean) =
        BrowserSettings.setRequestDesktopSite(context, enabled)

    override fun setLinkPreviews(enabled: Boolean) =
        BrowserSettings.setLinkPreviews(context, enabled)

    override fun syncSetupHintDismissed(): Boolean =
        onboardingPrefs().getBoolean(KEY_DISMISSED_SYNC_SETUP, false)

    override fun setSyncSetupHintDismissed(dismissed: Boolean) {
        onboardingPrefs().edit().putBoolean(KEY_DISMISSED_SYNC_SETUP, dismissed).apply()
    }

    override fun didRequestReview(): Boolean =
        onboardingPrefs().getBoolean(KEY_DID_REQUEST_REVIEW, false)

    override fun setDidRequestReview(requested: Boolean) {
        onboardingPrefs().edit().putBoolean(KEY_DID_REQUEST_REVIEW, requested).apply()
    }

    override fun didArmReviewPrompt(): Boolean =
        onboardingPrefs().getBoolean(KEY_DID_ARM_REVIEW, false)

    override fun setDidArmReviewPrompt(armed: Boolean) {
        onboardingPrefs().edit().putBoolean(KEY_DID_ARM_REVIEW, armed).apply()
    }

    override fun lastReviewRequestedAt(): Long? =
        onboardingPrefs().takeIf { it.contains(KEY_LAST_REVIEW_AT) }
            ?.getLong(KEY_LAST_REVIEW_AT, 0L)

    override fun setLastReviewRequestedAt(millis: Long) {
        onboardingPrefs().edit().putLong(KEY_LAST_REVIEW_AT, millis).apply()
    }

    private fun onboardingPrefs() =
        context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

    private companion object {
        const val KEY_DISMISSED_SYNC_SETUP = "didDismissSyncSetupHint"
        const val KEY_DID_REQUEST_REVIEW = "didRequestReview"
        const val KEY_DID_ARM_REVIEW = "didArmReviewPrompt"
        const val KEY_LAST_REVIEW_AT = "lastReviewRequestedAt"
    }
}

/** Read-only synced browsing history owner. */
interface ActivityRepository {
    suspend fun load(): SyncedActivityService.Activity
}

internal class AndroidActivityRepository(private val context: Context) : ActivityRepository {
    override suspend fun load(): SyncedActivityService.Activity = SyncedActivityService.load(context)
}

/** Loading state of the synced-activity sheet. */
data class ActivityState(
    val activity: SyncedActivityService.Activity? = null,
    val loading: Boolean = false,
    @StringRes val errorRes: Int? = null,
)

/**
 * One app-scoped ViewModel for the signed-in session (unidirectional flow).
 */
class AppViewModel(
    private val appContext: Context,
    private val loginCompleter: LoginCompleter = FxaLoginCompleter(),
    internal val browserRepository: BrowserRepository = AndroidBrowserRepository(appContext),
    private val preferencesRepository: PreferencesRepository = AndroidPreferencesRepository(appContext),
    private val activityRepository: ActivityRepository = AndroidActivityRepository(appContext),
    /** Ends the FxA session on the server at sign-out; replaceable in tests. */
    private val revokeSession: suspend (String) -> Unit = { token ->
        FxAClient(transport = AccountStore.authTransport).destroySession(token)
    },
    /** Wall clock for the repeated review prompt; replaceable in tests. */
    private val now: () -> Long = System::currentTimeMillis,
    /** Send Tab (real, or the demo stand-in); replaceable in tests. */
    internal val sendTabProvider: SendTabProvider = SendTabProviders.create(appContext),
) : ViewModel() {
    // Loaded synchronously at creation so the first composed frame already
    // shows the right screen — no sign-in flash on cold start.
    private val _session = MutableStateFlow<AccountStore.AccountSnapshot?>(AccountStore.load(appContext))
    val session: StateFlow<AccountStore.AccountSnapshot?> = _session

    /** Explains an automatic sign-out in the sign-in card (e.g. the Mozilla
     * account password changed on another device). */
    private val _sessionNotice = MutableStateFlow<Int?>(null)
    val sessionNotice: StateFlow<Int?> = _sessionNotice

    // Seeded synchronously from the disk cache so the first frame shows the
    // cached spaces instantly — the background refresh then updates in place.
    private val _browser = MutableStateFlow(BrowserState().withCachedSnapshot())
    val browser: StateFlow<BrowserState> = _browser

    private val _preferences = MutableStateFlow(preferencesRepository.load())
    val preferences: StateFlow<PreferencesState> = _preferences

    private val _activity = MutableStateFlow(ActivityState())
    val activity: StateFlow<ActivityState> = _activity

    private val _reviewRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val reviewRequests: SharedFlow<Unit> = _reviewRequests

    // What this launch should open, once the spaces screen is up; the screen
    // consumes it by opening the choice. Null means nothing is opening.
    private val _launchPending = MutableStateFlow<LaunchDestination?>(null)
    val launchPending: StateFlow<LaunchDestination?> = _launchPending

    // A web link another app handed to Tara Browser, opened by the spaces screen as
    // soon as it is up — signed in or not. Never kept for a later sign-in.
    private val _incomingLink = MutableStateFlow<String?>(null)
    val incomingLink: StateFlow<String?> = _incomingLink

    // Links that arrived behind it, oldest first: more than one can come in
    // while the onboarding covers the spaces screen.
    private val laterIncomingLinks = ArrayDeque<String>()

    /** Every link that has not opened yet, in order, for the saved state. */
    val waitingIncomingLinks: List<String>
        get() = listOfNotNull(_incomingLink.value) + laterIncomingLinks

    // Where a tap on a home-screen widget asked to go; the spaces screen takes
    // it once it is up, like a link from another app.
    private val _widgetLink = MutableStateFlow<WidgetLink?>(null)
    val widgetLink: StateFlow<WidgetLink?> = _widgetLink

    private var reloadJob: Job? = null
    /** A reload asked for while one was running; it runs right after. */
    private var reloadQueued = false
    private var activityJob: Job? = null
    private var reviewJob: Job? = null
    private var sendTabJob: Job? = null
    private val sendTabReceiver = SendTabReceiver(sendTabProvider)

    /** Tabs another device sent, handed to the browser once per arrival. */
    // A channel, not a SharedFlow: the inbox is already drained, so tabs that
    // arrive before the browser screen collects must wait here, not vanish.
    private val _receivedTabs = Channel<ReceivedTabs>(Channel.UNLIMITED)
    val receivedTabs: Flow<ReceivedTabs> = _receivedTabs.receiveAsFlow()

    /**
     * Bumped on sign-out. Every batch carries the value from the moment it was
     * polled, so the screen can tell arrivals that belong to the account that
     * just left and drop them instead of opening them.
     */
    @Volatile
    private var receivedTabsGeneration = 0

    /** True when [generation] predates the current sign-in state. */
    internal fun isStaleReceivedTabs(generation: Int): Boolean =
        generation != receivedTabsGeneration

    private var reloading = false
    private var bootstrapped = false
    private var reviewArmedThisProcess = false
    /** The onboarding ran at this launch: the review waits for a later one. */
    private var onboardingShownThisLaunch = false

    /** A link or a widget opened the app: the release notes wait for a plain start. */
    private var launchHasLink = false
    private var whatsNewShownThisLaunch = false

    // A cold start is the only open that counts: one process launch, one
    // consideration of where the app should open.
    private var launchArmed = true

    private fun BrowserState.withCachedSnapshot(): BrowserState {
        if (_session.value == null) return this
        val cached = browserRepository.cachedSnapshot ?: return this
        if (cached.spaces.isEmpty()) return this
        val savedId = browserRepository.lastSpaceId()
        val restoredIndex = savedId?.let { id -> cached.spaces.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
        android.util.Log.i(
            "SpacesSync",
            "restore: savedId=$savedId restoredIndex=$restoredIndex cachedSpaces=${cached.spaces.size}",
        )
        return copy(
            snapshot = cached,
            selectedIndex = (restoredIndex ?: selectedIndex)
                .coerceIn(0, (cached.spaces.size - 1).coerceAtLeast(0)),
        )
    }

    fun bootstrap() {
        // Idempotent: repeated calls from recomposition must not add duplicate
        // event collectors or kick a second initial load.
        if (bootstrapped) return
        bootstrapped = true

        FaviconLoader.initialize(appContext)
        _browser.value = _browser.value.copy(
            syncSetupHintDismissed = preferencesRepository.syncSetupHintDismissed(),
        )
        // Nothing of the account is read without one: no cached spaces and no
        // favicon work before sign-in.
        if (_session.value != null) {
            browserRepository.cachedSnapshot?.let { cached ->
                if (cached.spaces.isNotEmpty()) FaviconLoader.prefetch(cached)
            }
            considerReviewPrompt()
            initialLoad()
        }
        viewModelScope.launch {
            AppEvents.signedOut.collect { _session.value = null }
        }
        viewModelScope.launch {
            AppEvents.sessionExpired.collect { sessionExpired() }
        }
        viewModelScope.launch {
            AppEvents.snapshotStale.collect { reload() }
        }
    }

    /**
     * Persists the session before entering the signed-in state. A storage
     * failure throws [SyncError.StorageUnavailable] so a real sign-in never
     * leaves a phantom in-memory session.
     */
    fun completeSignIn(snapshot: AccountStore.AccountSnapshot) {
        AccountStore.save(appContext, snapshot)
        SnapshotCache.invalidateMemory()
        _session.value = snapshot
        _sessionNotice.value = null
        initialLoad()
        // An open bookmarks page must re-resolve its source: the account just
        // changed, so a stored "Zen" choice is live again.
        BookmarksSaving.notifyChanged()
        // Best effort: publishing this device now means Zen lists it at once.
        if (!snapshot.isDemo) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { sendTabProvider.registerIfNeeded() }
            }
        }
    }

    /**
     * Finishes a captured web login through [LoginCompleter] and persists the
     * resulting session. Failures rethrow so the sign-in sheet can bubble the
     * error and stay open; a storage failure carries the friendly message.
     */
    suspend fun completeWebLogin(login: FxAWebLogin) {
        val snapshot = loginCompleter.complete(login)
        try {
            completeSignIn(snapshot)
        } catch (e: SyncError.StorageUnavailable) {
            throw IllegalStateException(appContext.getString(FriendlyError.messageRes(e)), e)
        }
    }

    fun enterDemo() {
        SnapshotCache.deleteCachedSnapshot(appContext)
        SnapshotCache.cache(DemoCatalog.snapshot)
        // Mirror iOS's explicit demo exception: the demo session stays usable
        // in memory when the secret cannot be persisted securely.
        runCatching { AccountStore.save(appContext, DemoCatalog.account) }
        _session.value = DemoCatalog.account
        _sessionNotice.value = null
        _browser.value = BrowserState(
            snapshot = DemoCatalog.snapshot,
            selectedIndex = 0,
        )
        FaviconLoader.prefetch(DemoCatalog.snapshot)
        initialLoad()
    }

    fun signOut() {
        // Arrivals already polled belong to the account that is leaving: bump
        // synchronously, before anything suspends, so the screen drops them.
        receivedTabsGeneration++
        // A refresh or history load still in flight must not repopulate the
        // signed-out app (AccountStore's generation check backs this up).
        reloadJob?.cancel()
        activityJob?.cancel()
        sendTabJob?.cancel()
        val account = AccountStore.load(appContext)?.takeUnless { it.isDemo }
        // The session that is leaving, captured before the account goes: its
        // reset must clear only this account's state, never a sign-in that
        // lands while the reset is queued.
        val departingSession = account?.let { sendTabSessionHash(it.sessionTokenHex) }
        // The account goes first: a registration that started before sign-out
        // either finishes before `reset()` takes the service mutex (and reset
        // clears its write) or fails its post-network account check.
        AccountStore.clear(appContext)
        // Send Tab's local state belongs to the account that is leaving. A
        // demo account never had any, so its sign-out resets nothing: an
        // unscoped reset could land after a real account registered.
        if (departingSession != null) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { sendTabProvider.reset(departingSession) }
            }
        }
        SnapshotCache.deleteCachedSnapshot(appContext)
        SnapshotCache.invalidateMemory()
        // The Zen bookmark tree is this account's data too: a fetch that is
        // still running is invalidated, and the next account starts empty.
        runCatching { BookmarksSyncService.clearCache(appContext) }
        FaviconLoader.clear()
        // Only the account goes. The mini-browser belongs to this phone, so its
        // open pages, history, website data and site permissions all stay, and
        // signing out of Mozilla leaves the websites' own logins alone. The one
        // web session that has to go is the sign-in page's own: the next
        // sign-in must not reuse it.
        runCatching { FxAWeb.wipeWebSession() }
        preferencesRepository.setSyncSetupHintDismissed(false)
        _browser.value = BrowserState()
        _activity.value = ActivityState()
        _launchPending.value = null
        _sessionNotice.value = null
        if (account != null) {
            // Best effort, and not tied to this screen's lifetime.
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { revokeSession(account.sessionTokenHex) }
            }
        }
        AppEvents.emitSignedOut()
    }

    /**
     * The server rejected the stored session (e.g. the Mozilla account
     * password changed elsewhere): sign out and say why in the sign-in card.
     * Temporary sync failures never reach this.
     */
    private fun sessionExpired() {
        if (_session.value == null || browserRepository.isDemo()) return
        signOut()
        _sessionNotice.value = de.kjell.zencompanion.R.string.session_expired
    }

    fun dismissSyncSetupHint() {
        preferencesRepository.setSyncSetupHintDismissed(true)
        _browser.value = _browser.value.copy(syncSetupHintDismissed = true)
    }

    fun selectSpace(index: Int) {
        val space = _browser.value.snapshot.spaces.getOrNull(index) ?: return
        _browser.value = _browser.value.copy(selectedIndex = index, bookmarksPage = null)
        browserRepository.setLastSpaceId(space.id)
    }

    /**
     * Goes to bookmark page [page] (0: the first one shown) without changing
     * (or persisting) the space.
     */
    fun showBookmarks(page: Int = 0) {
        _browser.value = _browser.value.copy(bookmarksPage = page.coerceAtLeast(0))
    }

    /** Leaves the bookmarks pages for the space that was selected before them. */
    fun hideBookmarks() {
        _browser.value = _browser.value.copy(bookmarksPage = null)
    }

    fun initialLoad() {
        // Cached snapshot was already applied synchronously at construction;
        // just kick off the background refresh.
        reload()
    }

    /**
     * Manual refresh (pull-to-refresh) — shows the sync spinner. Always hits
     * the network: if a background reload is in flight, wait for it and fetch
     * again instead of silently doing nothing.
     */
    fun refresh() {
        // Pull-to-refresh only exists with spaces, which only exist signed in.
        if (_session.value == null) return
        viewModelScope.launch {
            var waited = 0L
            while (reloading && waited < 15_000L) {
                delay(100)
                waited += 100
            }
            reloadInternal(retryAttempted = false, manual = true)
        }
    }

    /** Automatic refresh (app start, foreground, stale snapshot) — silent when content is visible. */
    fun reload() {
        // No account, nothing to sync: the signed-out home never loads a space.
        if (_session.value == null) return
        if (reloading) {
            // A write's stale signal landed mid-fetch: that fetch may predate
            // the write, so fetch again once it finishes instead of dropping it.
            reloadQueued = true
            return
        }
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch { reloadInternal(retryAttempted = false, manual = false) }
    }

    /**
     * Port of `reload(retryAttempted:)` including the 700ms cancellation retry.
     * The spinner only shows for manual refreshes, or when there is nothing to
     * show yet (no cached spaces) — a background sync with visible content
     * stays invisible instead of spinning in the pull-to-refresh indicator.
     */
    private suspend fun reloadInternal(retryAttempted: Boolean, manual: Boolean) {
        if (reloading) {
            reloadQueued = true
            return
        }
        reloadOnce(retryAttempted, manual)
        while (reloadQueued) {
            reloadQueued = false
            reloadOnce(retryAttempted = false, manual = false)
        }
    }

    private suspend fun reloadOnce(retryAttempted: Boolean, manual: Boolean) {
        reloading = true
        val showSpinner = manual || _browser.value.snapshot.spaces.isEmpty()
        try {
            _browser.value = _browser.value.copy(loading = showSpinner)
            val fresh = browserRepository.refresh()
            if (fresh.spaces.isEmpty()) {
                // Sync worked but the account has no spaces: Zen Sync is
                // likely not enabled on the desktop yet. Dedicated help state.
                // The bookmarks page has no space to sit in front of, and iOS
                // drops back to the space list here too.
                _browser.value = _browser.value.copy(
                    loading = false,
                    loadErrorRes = null,
                    zeroSpaces = true,
                    bookmarksPage = null,
                    snapshot = fresh,
                )
                return
            }
            // Keep the space the user is on. Fall back to the persisted id
            // (e.g. no cached snapshot yet) before clamping numerically.
            val currentId = _browser.value.snapshot.spaces
                .getOrNull(_browser.value.selectedIndex)?.id
                ?: browserRepository.lastSpaceId()
            val newIndex = currentId
                ?.let { id -> fresh.spaces.indexOfFirstOrNull { it.id == id } }
                ?: _browser.value.selectedIndex.coerceIn(0, fresh.spaces.size - 1)
            fresh.spaces.getOrNull(newIndex)?.id?.let {
                browserRepository.setLastSpaceId(it)
            }
            FaviconLoader.prefetch(fresh)
            _browser.value = _browser.value.copy(
                snapshot = fresh,
                selectedIndex = newIndex,
                loading = false,
                loadErrorRes = null,
                zeroSpaces = false,
            )
            considerReviewPrompt()
        } catch (e: Exception) {
            when {
                e is CancellationException && !retryAttempted -> {
                    // A cancelled job (sign-out, a newer reload) stops here;
                    // only an interrupted request is worth one retry.
                    currentCoroutineContext().ensureActive()
                    _browser.value = _browser.value.copy(
                        loading = false,
                        loadErrorRes = de.kjell.zencompanion.R.string.error_interrupted,
                    )
                    delay(700)
                    reloadOnce(retryAttempted = true, manual = manual)
                    return
                }
                else -> {
                    _browser.value = _browser.value.copy(
                        loading = false,
                        loadErrorRes = FriendlyError.messageRes(e),
                    )
                }
            }
        } finally {
            reloading = false
        }
    }

    /**
     * Native Play In-App Review dialog. Google decides whether it actually
     * appears (quota-limited; debug/sideload installs usually skip it).
     * First look waits 12s after synced tabs; if the app is closed sooner,
     * the next launch asks after a short settle. After that it asks again
     * every two weeks; Google's quota decides which of those actually show.
     */
    internal fun considerReviewPrompt() {
        if (browserRepository.isDemo()) return
        if (onboardingShownThisLaunch) return
        if (!_browser.value.snapshot.hasSyncedTabs) return
        if (preferencesRepository.didRequestReview()) {
            considerRepeatReviewPrompt()
            return
        }
        val alreadyArmed = preferencesRepository.didArmReviewPrompt()
        if (!alreadyArmed) {
            preferencesRepository.setDidArmReviewPrompt(true)
            reviewArmedThisProcess = true
            scheduleReviewPrompt(REVIEW_FIRST_LOOK_DELAY_MS)
            return
        }
        if (reviewArmedThisProcess) return
        reviewArmedThisProcess = true
        scheduleReviewPrompt(REVIEW_NEXT_OPEN_DELAY_MS)
    }

    private fun considerRepeatReviewPrompt() {
        if (reviewArmedThisProcess) return
        val lastAskedAt = preferencesRepository.lastReviewRequestedAt()
        if (lastAskedAt == null) {
            // Asked before repeats existed: count the two weeks from now.
            preferencesRepository.setLastReviewRequestedAt(now())
            return
        }
        if (!repeatReviewDue(lastAskedAt)) return
        reviewArmedThisProcess = true
        scheduleReviewPrompt(REVIEW_FIRST_LOOK_DELAY_MS)
    }

    private fun repeatReviewDue(lastAskedAt: Long): Boolean =
        now() - lastAskedAt >= REVIEW_REPEAT_AFTER_MS

    private fun scheduleReviewPrompt(delayMs: Long) {
        reviewJob?.cancel()
        reviewJob = viewModelScope.launch {
            delay(delayMs)
            requestReviewIfEligible()
        }
    }

    internal fun requestReviewIfEligible() {
        if (browserRepository.isDemo()) return
        // Not over the What's New sheet, nor right after it.
        if (whatsNewShownThisLaunch) return
        val firstAsk = !preferencesRepository.didRequestReview()
        if (!firstAsk) {
            val lastAskedAt = preferencesRepository.lastReviewRequestedAt() ?: return
            if (!repeatReviewDue(lastAskedAt)) return
        }
        val state = _browser.value
        if (!state.snapshot.hasSyncedTabs) return
        if (state.showSyncSetupHint) return
        if (state.loading) return
        if (firstAsk) preferencesRepository.setDidRequestReview(true)
        preferencesRepository.setLastReviewRequestedAt(now())
        _reviewRequests.tryEmit(Unit)
    }

    fun deleteTab(id: String) {
        viewModelScope.launch {
            try {
                browserRepository.deleteTab(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("SpacesSync", "delete failed: $e")
                showDeleteError(FriendlyError.messageRes(e))
            }
        }
    }

    private var deleteErrorJob: Job? = null

    private fun showDeleteError(@StringRes reason: Int) {
        deleteErrorJob?.cancel()
        _browser.value = _browser.value.copy(deleteErrorRes = reason)
        deleteErrorJob = viewModelScope.launch {
            delay(5_000)
            _browser.value = _browser.value.copy(deleteErrorRes = null)
        }
    }

    fun renameTab(id: String, label: String) {
        // Optimistic: apply the custom name to the on-screen snapshot right
        // away, then confirm the write against the server. Without this the
        // name only appeared after the conditional write *and* the follow-up
        // full reload, which read as "the rename did not take". A failed write
        // self-corrects on the next reload.
        val normalized = SpacesSyncService.normalizedStaticLabel(label)
        _browser.value = _browser.value.copy(
            snapshot = SpacesSyncCacheOps.renameTab(
                _browser.value.snapshot,
                id,
                normalized,
                System.currentTimeMillis(),
            ),
        )
        viewModelScope.launch {
            runCatching { browserRepository.renameTab(id, label) }
        }
    }

    fun moveTab(id: String, spaceId: String, folderId: String?) {
        // Optimistic: the tab changes place before the conditional write and
        // the follow-up reload. A failed write self-corrects on the next reload.
        _browser.value = _browser.value.copy(
            snapshot = SpacesSyncCacheOps.moveTab(
                _browser.value.snapshot,
                id,
                folderId,
                spaceId,
                System.currentTimeMillis(),
            ),
        )
        viewModelScope.launch {
            // Put the tab back where the server has it instead of showing a
            // move that never happened.
            runCatching { browserRepository.moveTab(id, spaceId, folderId) }
                .onFailure { if (it !is CancellationException) reload() }
        }
    }

    fun pinTab(id: String, spaceId: String) {
        // Optimistic: the row leaves the normal section and reappears at the
        // space root of the pinned section before the conditional write. A
        // failed write self-corrects on the next reload.
        _browser.value = _browser.value.copy(
            snapshot = SpacesSyncCacheOps.pinTab(
                _browser.value.snapshot,
                id,
                spaceId,
                System.currentTimeMillis(),
            ),
        )
        viewModelScope.launch {
            // Put the tab back in the normal section instead of showing a pin
            // that never happened.
            runCatching { browserRepository.pinTab(id, spaceId) }
                .onFailure { if (it !is CancellationException) reload() }
        }
    }

    fun setSearchEngine(engine: SearchEngine) {
        preferencesRepository.setSearchEngine(engine)
        _preferences.value = _preferences.value.copy(searchEngine = engine)
    }

    /**
     * Validates and appends a custom engine, selecting it on success.
     * Returns null on success, otherwise why the draft was rejected.
     */
    fun addSearchEngine(name: String, template: String): SearchEngineValidation? {
        val error = SearchEngineTemplate.validate(name, template)
        if (error != null) return error

        val engine = SearchEngine(
            id = UUID.randomUUID().toString(),
            displayName = name.trim(),
            template = template.trim(),
            isBuiltIn = false,
        )
        val custom = _preferences.value.customSearchEngines + engine
        preferencesRepository.setCustomSearchEngines(custom)
        preferencesRepository.setSearchEngine(engine)
        _preferences.value = _preferences.value.copy(customSearchEngines = custom, searchEngine = engine)
        return null
    }

    /** Removes a custom engine; a selected one falls back to DuckDuckGo. */
    fun deleteSearchEngine(id: String) {
        val custom = _preferences.value.customSearchEngines.filterNot { it.id == id }
        preferencesRepository.setCustomSearchEngines(custom)

        var engine = _preferences.value.searchEngine
        if (engine.id == id) {
            engine = SearchEngine.DUCKDUCKGO
            preferencesRepository.setSearchEngine(engine)
        }
        _preferences.value = _preferences.value.copy(customSearchEngines = custom, searchEngine = engine)
    }

    fun setOpenSpaceLinksExternally(enabled: Boolean) {
        preferencesRepository.setOpenSpaceLinksExternally(enabled)
        _preferences.value = _preferences.value.copy(openSpaceLinksExternally = enabled)
    }

    fun setEssentialsColumns(columns: EssentialsColumns) {
        preferencesRepository.setEssentialsColumns(columns)
        _preferences.value = _preferences.value.copy(essentialsColumns = columns)
    }

    fun setSaveKind(kind: SaveKind) {
        preferencesRepository.setSaveKind(kind)
        _preferences.value = _preferences.value.copy(saveKind = kind)
    }

    fun setBookmarksZenToolbarOnly(enabled: Boolean) {
        preferencesRepository.setBookmarksZenToolbarOnly(enabled)
        _preferences.value = _preferences.value.copy(bookmarksZenToolbarOnly = enabled)
        BookmarksSaving.notifyChanged()
    }

    fun setBookmarkSourceEnabled(source: BookmarksSource, enabled: Boolean) {
        preferencesRepository.setBookmarkSourceEnabled(source, enabled)
        _preferences.value = when (source) {
            BookmarksSource.LOCAL -> _preferences.value.copy(bookmarksCustomEnabled = enabled)
            BookmarksSource.ZEN -> _preferences.value.copy(bookmarksZenEnabled = enabled)
        }
        // The pager's bookmark pages change count: start again from a space.
        if (_browser.value.bookmarksPage != null) {
            _browser.value = _browser.value.copy(bookmarksPage = null)
        }
        // Open bookmarks pages and the Save tile re-read what is on now.
        BookmarksSaving.notifyChanged()
    }

    fun setLaunchDestination(destination: LaunchDestination) {
        preferencesRepository.setLaunchDestination(destination)
        _preferences.value = _preferences.value.copy(launchDestination = destination)
    }

    /** The saved settings as the onboarding starts from them. */
    fun onboardingChoices(blocking: ContentBlockingSettings): OnboardingChoices {
        val saved = _preferences.value
        return OnboardingChoices(
            searchEngineId = saved.searchEngine.id,
            blocksAdsAndTrackers = blocking.ads && blocking.trackers,
            cookies = blocking.cookieBannerMode,
            keptPageLifetime = saved.keptPageLifetime,
            launchDestination = saved.launchDestination,
        )
    }

    /** Writes what differs from [initial]; the blocker's part is the caller's. */
    fun saveOnboarding(choices: OnboardingChoices, initial: OnboardingChoices) {
        if (choices.searchEngineId != initial.searchEngineId) {
            (SearchEngines.builtIn + _preferences.value.customSearchEngines)
                .firstOrNull { it.id == choices.searchEngineId }
                ?.let(::setSearchEngine)
        }
        if (choices.keptPageLifetime != initial.keptPageLifetime) setKeptPageLifetime(choices.keptPageLifetime)
        if (choices.launchDestination != initial.launchDestination) setLaunchDestination(choices.launchDestination)
    }

    /** The onboarding came up at this launch (not a replay from Settings). */
    fun noteOnboardingShown() {
        onboardingShownThisLaunch = true
    }

    val mayShowWhatsNew: Boolean
        get() = !launchHasLink && !onboardingShownThisLaunch && !whatsNewShownThisLaunch

    /** The What's New sheet came up: the review prompt waits for a later launch. */
    fun noteWhatsNewShown() {
        whatsNewShownThisLaunch = true
    }

    fun setSpacesFullScreen(enabled: Boolean) {
        preferencesRepository.setSpacesFullScreen(enabled)
        _preferences.value = _preferences.value.copy(spacesFullScreen = enabled)
    }

    fun setPeekSpaceTabs(enabled: Boolean) {
        preferencesRepository.setPeekSpaceTabs(enabled)
        _preferences.value = _preferences.value.copy(peekSpaceTabs = enabled)
    }

    fun setKeptPageLifetime(lifetime: KeptPageLifetime) {
        preferencesRepository.setKeptPageLifetime(lifetime)
        _preferences.value = _preferences.value.copy(keptPageLifetime = lifetime)
    }

    fun setForceDark(enabled: Boolean) {
        preferencesRepository.setForceDark(enabled)
        _preferences.value = _preferences.value.copy(forceDark = enabled)
    }

    fun setForceDarkSchedule(schedule: ForceDarkSchedule) {
        preferencesRepository.setForceDarkSchedule(schedule)
        _preferences.value = _preferences.value.copy(forceDarkSchedule = schedule)
    }

    fun setControlsMode(mode: BrowserControlsMode) {
        preferencesRepository.setControlsMode(mode)
        _preferences.value = _preferences.value.copy(controlsMode = mode)
    }

    fun setTabLayout(layout: TabLayout) {
        preferencesRepository.setTabLayout(layout)
        _preferences.value = _preferences.value.copy(tabLayout = layout)
    }

    fun setPageZoom(zoom: Int) {
        preferencesRepository.setPageZoom(zoom)
        _preferences.value = _preferences.value.copy(pageZoom = zoom)
    }

    fun setRequestDesktopSite(enabled: Boolean) {
        preferencesRepository.setRequestDesktopSite(enabled)
        _preferences.value = _preferences.value.copy(requestDesktopSite = enabled)
    }

    fun setLinkPreviews(enabled: Boolean) {
        preferencesRepository.setLinkPreviews(enabled)
        _preferences.value = _preferences.value.copy(linkPreviews = enabled)
    }

    /**
     * The spaces screen started: a cold start only. Asks for the chosen
     * destination once per process launch. Signed in, search waits for a space
     * to pin into; signed out there is none, so the tab opens right away.
     * Spaces need an account: signed out the choice falls back to the tabs.
     */
    fun appCameToForeground() {
        if (!launchArmed) return
        launchArmed = false
        when (_preferences.value.launchDestination) {
            LaunchDestination.TABS -> Unit
            LaunchDestination.LAST_TAB -> _launchPending.value = LaunchDestination.LAST_TAB
            LaunchDestination.SEARCH -> {
                val hasWhereToOpen = _session.value == null ||
                    _browser.value.snapshot.spaces.isNotEmpty()
                if (hasWhereToOpen) _launchPending.value = LaunchDestination.SEARCH
            }
            LaunchDestination.SPACES -> {
                if (_session.value != null) _launchPending.value = LaunchDestination.SPACES
            }
        }
    }

    fun consumeLaunchDestination() {
        _launchPending.value = null
    }

    /**
     * Collects the tabs other devices sent, once per start or return to the
     * foreground. Failures are silent; demo accounts have no network Send Tab.
     * Arrivals go to [receivedTabs] for the browser to open.
     */
    fun receiveSentTabs() {
        val session = _session.value ?: return
        if (session.isDemo) return
        if (sendTabJob?.isActive == true) return
        val generation = receivedTabsGeneration
        sendTabJob = viewModelScope.launch(Dispatchers.IO) {
            val tabs = sendTabReceiver.poll()
            // Tagged, not filtered: the screen decides, so a batch polled
            // across a sign-out is dropped before anything opens.
            if (tabs.isNotEmpty()) _receivedTabs.send(ReceivedTabs(generation, tabs))
        }
    }

    /**
     * Takes a web link from another app, to be opened once the spaces screen is
     * up — signed out it opens over the skeleton home at once. Only
     * `http`/`https` is kept, so a crafted intent cannot put anything else in
     * front of the browser.
     */
    fun openLinkFromAnotherApp(url: String) {
        val address = sameTabUrl(url) ?: return
        launchHasLink = true
        if (address in waitingIncomingLinks) return
        if (_incomingLink.value == null) _incomingLink.value = address else laterIncomingLinks.add(address)
    }

    /** The spaces screen took the link: it opens exactly once, and the next one follows. */
    fun consumeIncomingLink() {
        _incomingLink.value = laterIncomingLinks.removeFirstOrNull()
    }

    /** A widget was tapped. A page it names opens like a link from another app. */
    fun openWidgetLink(link: WidgetLink) {
        launchHasLink = true
        if (link is WidgetLink.Open) openLinkFromAnotherApp(link.url) else _widgetLink.value = link
    }

    /** The spaces screen acted on the widget's tap: exactly once. */
    fun consumeWidgetLink() {
        _widgetLink.value = null
    }

    /** Loads (or retries) the synced browsing history into [activity]. */
    fun loadActivity() {
        // The synced history is the account's; signed out there is nothing to ask for.
        if (_session.value == null) return
        activityJob?.cancel()
        activityJob = viewModelScope.launch {
            val current = _activity.value
            _activity.value = current.copy(loading = current.activity == null, errorRes = null)
            try {
                val loaded = activityRepository.load()
                _activity.value = ActivityState(activity = loaded, loading = false, errorRes = null)
            } catch (e: Exception) {
                _activity.value = _activity.value.copy(
                    loading = false,
                    errorRes = FriendlyError.messageRes(e),
                )
            }
        }
    }

    private fun <T> List<T>.indexOfFirstOrNull(predicate: (T) -> Boolean): Int? =
        indexOfFirst(predicate).takeIf { it >= 0 }

    private companion object {
        const val REVIEW_FIRST_LOOK_DELAY_MS = 12_000L
        const val REVIEW_NEXT_OPEN_DELAY_MS = 1_500L
        const val REVIEW_REPEAT_AFTER_MS = 14L * 24 * 60 * 60 * 1000
    }

    class Factory(private val context: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AppViewModel(context.applicationContext) as T
    }
}
