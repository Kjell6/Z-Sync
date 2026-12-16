package de.kjell.zencompanion.share

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.ZEN_TOOLBAR_ID
import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSaving
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.data.SavedPage
import de.kjell.zencompanion.data.SnapshotCache
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarkSaveResult
import de.kjell.zencompanion.sync.BookmarksReadOnlyException
import de.kjell.zencompanion.sync.BookmarksSyncService
import de.kjell.zencompanion.sync.SpacesSyncService
import de.kjell.zencompanion.sync.ZEN_BOOKMARKS_READ_ONLY_MESSAGE
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.bookmarks.BookmarksModel
import de.kjell.zencompanion.ui.components.PinDestination
import de.kjell.zencompanion.ui.components.PinDestinationModel
import de.kjell.zencompanion.util.FriendlyError
import de.kjell.zencompanion.util.PageTitle
import de.kjell.zencompanion.util.fetchRemotePageTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything the share flow needs from the outside world: session check,
 * cached/fresh snapshots and the tab write.
 */
interface ShareRepository {
    fun isSignedIn(): Boolean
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
    fun errorText(error: Exception): String
    /** Shown when a save is attempted while no spaces exist to pin into. */
    fun noSpacesErrorText(): String
    /** Global pinned/normal choice for newly saved tabs. */
    fun saveKind(): SaveKind
    /** The bookmark sources switched on and usable now, Custom first. Empty hides bookmarks. */
    fun bookmarkSources(): List<BookmarksSource> = listOf(BookmarksSource.LOCAL)
    /** Where the next bookmark goes: the last destination, or the first source's root. */
    suspend fun defaultBookmarkDestination(): BookmarkDestination? =
        bookmarkSources().firstOrNull()?.let { BookmarkDestination(it, null) }
    /** Each source's folder tree, for the destination menu. */
    suspend fun bookmarkTrees(sources: List<BookmarksSource>): Map<BookmarksSource, List<BookmarkNode>> = emptyMap()
    /**
     * Each source's folder tree from the cache only (no network), so the form
     * is usable before a Zen read. A source with nothing cached is absent.
     */
    suspend fun cachedBookmarkTrees(sources: List<BookmarksSource>): Map<BookmarksSource, List<BookmarkNode>> =
        bookmarkTrees(sources)
    /** Reads the Zen tree again (and caches it). Null when that failed. */
    suspend fun refreshZenBookmarks(): List<BookmarkNode>? = null
    /** The sources that hold [url] already, in whatever folder. */
    suspend fun bookmarkSourcesHolding(
        url: String,
        trees: Map<BookmarksSource, List<BookmarkNode>>,
    ): Set<BookmarksSource> = SavedPage.sourcesHolding(url, trees)
    /** Saves [url] as a bookmark at [destination]. */
    suspend fun saveBookmark(url: String, title: String, destination: BookmarkDestination): BookmarkSaveResult
    /** A bookmark write's failure, as the sheet shows it. */
    fun bookmarkErrorText(error: Exception): String =
        if (error is BookmarksReadOnlyException) ZEN_BOOKMARKS_READ_ONLY_MESSAGE else errorText(error)
    /** The last share was saved as a bookmark: the next one opens there. */
    fun lastShareWasBookmark(): Boolean = false
    fun setLastShareWasBookmark(value: Boolean) {}
}

internal class AndroidShareRepository(context: Context) : ShareRepository {
    private val appContext = context.applicationContext
    override fun isSignedIn(): Boolean = AccountStore.isSignedIn(appContext)
    override val cachedSnapshot: ZenSpaces.ZenSnapshot?
        get() = SnapshotCache.cachedSnapshotShared
    override fun lastSpaceId(): String? = SnapshotCache.lastSpaceId(appContext)
    override fun setLastSpaceId(id: String?) = SnapshotCache.setLastSpaceId(appContext, id)
    override suspend fun refresh(): ZenSpaces.ZenSnapshot = SpacesSyncService.refresh(appContext)
    override suspend fun addTab(
        url: String,
        title: String,
        spaceId: String,
        folderId: String?,
        kind: SaveKind,
    ): SpacesSyncService.AddTabOutcome =
        SpacesSyncService.addTab(appContext, url, title, spaceId, folderId, kind)
    override fun errorText(error: Exception): String =
        appContext.getString(FriendlyError.messageRes(error))
    override fun noSpacesErrorText(): String = appContext.getString(R.string.share_no_spaces)
    override fun saveKind(): SaveKind = BrowserSettings.getSaveKind(appContext)
    override fun bookmarkSources(): List<BookmarksSource> = BookmarksSaving.effectiveSources(appContext)
    override suspend fun defaultBookmarkDestination(): BookmarkDestination? =
        withContext(Dispatchers.IO) { BookmarksSaving.defaultDestination(appContext) }
    override suspend fun bookmarkTrees(
        sources: List<BookmarksSource>,
    ): Map<BookmarksSource, List<BookmarkNode>> = withContext(Dispatchers.IO) {
        sources.mapNotNull { source ->
            val cached = BookmarksSaving.tree(appContext, source)
            // No cached Zen tree yet: read the folders now, so a signed-in
            // account's Work folder is selectable. A failed read falls back
            // to the root (the empty map entry is simply absent).
            val tree = cached ?: if (source == BookmarksSource.ZEN) {
                runCatching { BookmarksSyncService.fetchTree(appContext) }.getOrNull()
            } else {
                null
            }
            tree?.let { source to it }
        }.toMap()
    }
    override suspend fun cachedBookmarkTrees(
        sources: List<BookmarksSource>,
    ): Map<BookmarksSource, List<BookmarkNode>> = withContext(Dispatchers.IO) {
        sources.mapNotNull { source ->
            BookmarksSaving.tree(appContext, source)?.let { source to it }
        }.toMap()
    }
    override suspend fun refreshZenBookmarks(): List<BookmarkNode>? = withContext(Dispatchers.IO) {
        try {
            BookmarksSyncService.fetchTree(appContext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
    /** Off the main thread: a tree can hold thousands of bookmarks. */
    override suspend fun bookmarkSourcesHolding(
        url: String,
        trees: Map<BookmarksSource, List<BookmarkNode>>,
    ): Set<BookmarksSource> = withContext(Dispatchers.Default) { SavedPage.sourcesHolding(url, trees) }
    override suspend fun saveBookmark(
        url: String,
        title: String,
        destination: BookmarkDestination,
    ): BookmarkSaveResult = BookmarksSaving.save(appContext, url, title, destination)
    override fun bookmarkErrorText(error: Exception): String =
        if (error is BookmarksReadOnlyException) {
            appContext.getString(R.string.bookmark_zen_read_only)
        } else {
            errorText(error)
        }
    override fun lastShareWasBookmark(): Boolean = BrowserSettings.getShareLastWasBookmark(appContext)
    override fun setLastShareWasBookmark(value: Boolean) =
        BrowserSettings.setShareLastWasBookmark(appContext, value)
}

/**
 * Port of `ShareActivity`'s bootstrap/refresh/save state machine: instant
 * cached pick, background refresh, deferred save with a 480ms auto-close.
 */
class ShareViewModel(
    private val repository: ShareRepository,
    initialUrl: String?,
    initialPageTitle: String,
    private val titleResolver: suspend (String, String) -> String? = { _, _ -> null },
) : ViewModel() {

    sealed interface Event {
        /** The sheet should close (save finished or the user cancelled). */
        data object Finished : Event
    }

    data class State(
        val url: String? = null,
        val pageTitle: String = "",
        val spaces: List<ZenSpaces.ZenSpace> = emptyList(),
        val destination: PinDestination? = null,
        val phase: SharePhase = SharePhase.loading,
        val errorText: String? = null,
        /** Pinned (default) or normal tab for this save. */
        val saveKind: SaveKind = SaveKind.PINNED,
        /**
         * The synced browser's normal-tabs capability. Normal is impossible
         * unless this is ENABLED (SPEC §7), so the per-share choice stays
         * hidden until the browser proves it can write normal records.
         */
        val normalTabsCapability: ZenSpaces.NormalTabsCapability = ZenSpaces.NormalTabsCapability.ABSENT,
        /** True when the requested normal save fell back to a pinned record. */
        val savedAsPinnedFallback: Boolean = false,
        /** The last save was a bookmark, not a tab: the confirmation says so. */
        val bookmarkSaved: Boolean = false,
        /** That bookmark was already there. */
        val bookmarkAlreadySaved: Boolean = false,
        /** The sheet shows the bookmark form instead of the pin form. */
        val bookmarkMode: Boolean = false,
        /** Effective bookmark sources; empty hides "Add to Bookmarks". */
        val bookmarkSources: List<BookmarksSource> = emptyList(),
        /** Where "Save Bookmark" writes. */
        val bookmarkDestination: BookmarkDestination? = null,
        /** Each source's folders, for the save sheet's places. */
        val bookmarkTrees: Map<BookmarksSource, List<BookmarkNode>> = emptyMap(),
        /** The bookmark form's title field; seeded from the page's name. */
        val bookmarkTitle: String = "",
        /** What each space holds of this link already, by space id. */
        val savedPlaces: Map<String, SavedPage> = emptyMap(),
        /** The bookmark sources that hold this link already. */
        val bookmarkedSources: Set<BookmarksSource> = emptySet(),
    ) {
        /**
         * The chosen space, or the chosen bookmark source, has this link
         * already. It only says so: saving works as ever. Another space's pin
         * of the same link is fine and not mentioned.
         */
        val alreadySaved: SavedPage?
            get() = if (bookmarkMode) {
                SavedPage.BOOKMARKED.takeIf { bookmarkDestination?.source in bookmarkedSources }
            } else {
                savedPlaces[destination?.spaceId]
            }

        /** Whether "Add to Bookmarks" is offered at all. */
        val canBookmark: Boolean get() = bookmarkSources.isNotEmpty()

        /** Normal saves always target the space root, so folders are hidden. */
        val hideFolders: Boolean get() = saveKind == SaveKind.NORMAL

        /** Whether the sheet may offer the per-share normal option. */
        val allowsNormalTabs: Boolean
            get() = normalTabsCapability == ZenSpaces.NormalTabsCapability.ENABLED

        /** The bookmark form's Save is ready. */
        val canSaveBookmark: Boolean
            get() = url != null &&
                bookmarkDestination != null &&
                phase != SharePhase.bookmarkSaving &&
                phase != SharePhase.saved

        /**
         * Back from the bookmark form leads to the space picker only when
         * there is one: spaces exist only while signed in.
         */
        val canReturnToPin: Boolean get() = spaces.isNotEmpty()
    }

    /** One cached read for both initial fields, so they cannot disagree. */
    private val initialCapability: ZenSpaces.NormalTabsCapability =
        repository.cachedSnapshot?.normalTabsCapability ?: ZenSpaces.NormalTabsCapability.ABSENT

    private val _state = MutableStateFlow(
        State(
            url = initialUrl,
            pageTitle = initialPageTitle,
            normalTabsCapability = initialCapability,
            bookmarkSources = repository.bookmarkSources(),
            saveKind = if (initialCapability == ZenSpaces.NormalTabsCapability.ENABLED) {
                repository.saveKind()
            } else {
                SaveKind.PINNED
            },
        ),
    )
    val state: StateFlow<State> = _state

    // A channel, not a shared flow: an event sent while the activity is being
    // recreated (a tablet rotating, a foldable folding) waits for the new one.
    private val _events = Channel<Event>(Channel.BUFFERED)
    val events: Flow<Event> = _events.receiveAsFlow()

    private var resolveJob: Job? = null
    private var bookmarkedSourcesJob: Job? = null
    /** Bumped by every opening of the bookmark form: only the newest one may publish a Zen folder list. */
    private var bookmarkPickingGeneration = 0
    /** True once the user picks a kind for this share; never persisted. */
    private var hasChosenSaveKind = false
    /** The title the bookmark form's field started from; edited means saved as typed. */
    private var bookmarkTitleSeed = ""
    /**
     * True once the reader picks a bookmark place for this share: the
     * automatic destination resolved before or after a Zen read must never
     * replace that choice.
     */
    private var hasChosenBookmarkDestination = false
    /**
     * A spaces read that failed while the bookmark form owned the screen: its
     * error and phase are shown when the user goes back to Pin, never applied
     * over the bookmark form's own progress.
     */
    private var pendingSpacesFailure: Pair<String, SharePhase>? = null

    init {
        viewModelScope.launch { bootstrap() }
        ensureTitleResolution()
        restoreLastMode()
    }

    /**
     * Replaces a missing or URL-shaped name with the page's real title.
     * A save waits for the lookup already started at open.
     */
    private fun ensureTitleResolution() {
        if (resolveJob?.isActive == true) return
        val url = _state.value.url ?: return
        if (PageTitle.usable(_state.value.pageTitle, url) != null) return
        val candidate = _state.value.pageTitle
        resolveJob = viewModelScope.launch {
            val resolved = titleResolver(candidate, url) ?: return@launch
            _state.update { current ->
                val currentUrl = current.url
                if (currentUrl != null && PageTitle.usable(current.pageTitle, currentUrl) != null) {
                    current
                } else {
                    val next = current.copy(pageTitle = resolved)
                    // Opened on the bookmarks before the title came in: the
                    // untouched field follows it; an edited one keeps the edit.
                    if (next.bookmarkMode && bookmarkTitleSeed == next.bookmarkTitle) {
                        bookmarkTitleSeed = headlineTitle(next.pageTitle, currentUrl)
                        next.copy(bookmarkTitle = bookmarkTitleSeed)
                    } else {
                        next
                    }
                }
            }
        }
    }

    fun selectDestination(destination: PinDestination) {
        // Normal tabs always land at the space root; never keep a folder.
        val forced = if (_state.value.hideFolders) destination.copy(folderId = null) else destination
        _state.update { it.copy(destination = forced) }
    }

    /**
     * Per-share override from the sheet's save-kind control. Deliberately
     * does not touch the persisted setting: the next share starts at the
     * saved default again.
     */
    fun selectSaveKind(kind: SaveKind) {
        if (kind == SaveKind.NORMAL && !_state.value.allowsNormalTabs) return
        hasChosenSaveKind = true
        if (_state.value.saveKind == kind) return
        _state.update { current ->
            current.copy(
                saveKind = kind,
                // A normal tab always lands at the space root, so drop a
                // folder that belonged to the pinned choice.
                destination = if (kind == SaveKind.NORMAL) {
                    current.destination?.copy(folderId = null)
                } else {
                    current.destination
                },
            )
        }
    }

    /** Applies the synced capability without clobbering this share's choice. */
    private fun applyCapability(capability: ZenSpaces.NormalTabsCapability) {
        _state.update { current ->
            val kind = when {
                capability != ZenSpaces.NormalTabsCapability.ENABLED -> SaveKind.PINNED
                !hasChosenSaveKind -> repository.saveKind()
                else -> current.saveKind
            }
            current.copy(
                normalTabsCapability = capability,
                saveKind = kind,
                destination = if (kind == SaveKind.NORMAL) {
                    current.destination?.copy(folderId = null)
                } else {
                    current.destination
                },
            )
        }
    }

    fun save() {
        viewModelScope.launch { performSave() }
    }

    /**
     * The sheet's "Add to Bookmarks": switches the sheet into its bookmark
     * form (page header with an editable title, the source's places, "Save
     * Bookmark"). Works signed out too, as long as a source is on.
     */
    fun enterBookmarkMode() {
        val sources = repository.bookmarkSources()
        if (sources.isEmpty()) return
        val title = headlineTitle(_state.value.pageTitle, _state.value.url)
        bookmarkTitleSeed = title
        bookmarkPickingGeneration += 1
        val generation = bookmarkPickingGeneration
        _state.update {
            it.copy(
                bookmarkMode = true,
                bookmarkSources = sources,
                bookmarkTitle = title,
                errorText = null,
            )
        }
        viewModelScope.launch {
            // Only the newest opening publishes what it read, hence the check
            // after every read: a slower older one must not replace it.
            // What the cache already knows goes up first: with both sources on
            // and no Zen cache, waiting for the Zen read would leave Custom's
            // root unusable (Save stays disabled until a destination is set).
            val cached = repository.cachedBookmarkTrees(sources)
            if (generation != bookmarkPickingGeneration) return@launch
            if (cached.isNotEmpty()) {
                showBookmarkTrees(cached)
            }
            val remembered = repository.defaultBookmarkDestination()
            if (generation != bookmarkPickingGeneration) return@launch
            _state.update { current ->
                val picked = current.bookmarkDestination?.takeIf { it.source in sources }
                if (picked != null) current else current.copy(bookmarkDestination = remembered)
            }
            // Only a source with no cached tree costs a network read (Zen
            // before the first fetch). A destination picked meanwhile stays.
            val trees = repository.bookmarkTrees(sources)
            if (generation != bookmarkPickingGeneration) return@launch
            if (trees.isNotEmpty()) {
                showBookmarkTrees(trees)
            }
            // The remembered place may only be known now (a Zen folder and no
            // cache before the read): resolve the automatic destination once
            // more, never a place picked while the read ran.
            // A Save already under way (or done) keeps the place it writes
            // to, and the place shown must not drift from it. An automatic place the fresh
            // tree no longer has (its cache write may have failed) is dropped
            // rather than left to fail the save.
            if (!hasChosenBookmarkDestination) {
                val resolved = (repository.defaultBookmarkDestination() ?: remembered)
                    ?.takeIf { isAvailable(it, _state.value.bookmarkTrees) }
                if (generation != bookmarkPickingGeneration) return@launch
                _state.update { current ->
                    if (hasChosenBookmarkDestination || current.phase == SharePhase.bookmarkSaving ||
                        current.phase == SharePhase.saved ||
                        current.phase == SharePhase.failed) {
                        current
                    } else {
                        current.copy(bookmarkDestination = resolved)
                    }
                }
            }
            // The Zen tree came from the cache: read it again, as iOS does. A
            // tree that had to be fetched just now is fresh already.
            if (BookmarksSource.ZEN in cached) refreshZenTree(generation)
        }
    }

    /** Port of the Zen read in iOS's `startBookmark()`. */
    private suspend fun refreshZenTree(generation: Int) {
        val fresh = repository.refreshZenBookmarks() ?: return
        // Only the newest opening publishes its folder list: a slower older
        // read must not bring back a deleted folder.
        if (generation != bookmarkPickingGeneration) return
        showBookmarkTrees(_state.value.bookmarkTrees + (BookmarksSource.ZEN to fresh))
        val remembered = if (hasChosenBookmarkDestination) null else repository.defaultBookmarkDestination()
        if (generation != bookmarkPickingGeneration) return
        _state.update { current ->
            // Once Save started, the place shown is the one written.
            if (current.phase == SharePhase.bookmarkSaving || current.phase == SharePhase.saved ||
                current.phase == SharePhase.failed
            ) {
                return@update current
            }
            val place = if (hasChosenBookmarkDestination) {
                current.bookmarkDestination
            } else {
                remembered ?: current.bookmarkDestination
            }
            // A folder the fresh tree no longer has needs a new choice.
            current.copy(bookmarkDestination = place?.takeIf { isAvailable(it, current.bookmarkTrees) })
        }
    }

    /** Whether [destination] still names a place in [trees] (a missing tree is unknown, not gone). */
    private fun isAvailable(destination: BookmarkDestination, trees: Map<BookmarksSource, List<BookmarkNode>>): Boolean {
        val tree = trees[destination.source] ?: return true
        val folderId = destination.folderId ?: return true
        if (destination.source == BookmarksSource.ZEN && folderId == ZEN_TOOLBAR_ID) return true
        return BookmarksModel.node(tree, folderId)?.kind == BookmarkNodeKind.FOLDER
    }

    /**
     * The last share went to the bookmarks: this one opens there too, once
     * the link is known. Pinning stays one tap away in the corner menu.
     */
    private fun restoreLastMode() {
        if (_state.value.bookmarkMode || _state.value.url == null) return
        if (!repository.lastShareWasBookmark()) return
        enterBookmarkMode()
    }

    /** The bookmark form's title field. */
    fun updateBookmarkTitle(title: String) {
        _state.update { it.copy(bookmarkTitle = title) }
    }

    fun selectBookmarkDestination(destination: BookmarkDestination) {
        hasChosenBookmarkDestination = true
        _state.update { it.copy(bookmarkDestination = destination) }
    }

    /** "Back" in the bookmark form: the pin form again. */
    fun exitBookmarkMode() {
        if (_state.value.phase == SharePhase.bookmarkSaving) return
        val pending = pendingSpacesFailure
        pendingSpacesFailure = null
        _state.update { current ->
            when {
                // A spaces read failed while the bookmark form was up: the
                // Pin form is where that error belongs.
                pending != null && current.spaces.isEmpty() ->
                    current.copy(bookmarkMode = false, phase = pending.second, errorText = pending.first)
                // Leaving a failed bookmark draft with spaces to pin into:
                // the Pin form again, not a dead failure screen.
                current.phase == SharePhase.failed && current.canReturnToPin ->
                    current.copy(bookmarkMode = false, phase = SharePhase.pick, errorText = null)
                else -> current.copy(bookmarkMode = false)
            }
        }
    }

    /**
     * "Save Bookmark": writes to the chosen destination under the form's
     * (possibly edited) title, then closes on the confirmation.
     */
    fun saveBookmark() {
        viewModelScope.launch { performBookmarkSave() }
    }

    fun cancel() {
        _events.trySend(Event.Finished)
    }

    /** Port of `bootstrap()` — instant cached pick, then a background refresh. */
    suspend fun bootstrap() {
        if (!repository.isSignedIn()) {
            _state.update { it.copy(phase = SharePhase.signedOut) }
            return
        }

        repository.cachedSnapshot?.let { applyCapability(it.normalTabsCapability) }

        repository.cachedSnapshot?.let { cached ->
            if (cached.spaces.isNotEmpty()) {
                _state.update {
                    it.copy(
                        spaces = cached.spaces,
                        savedPlaces = savedPlaces(it, cached),
                        destination = lastDestination(cached.spaces),
                        phase = SharePhase.pick,
                    )
                }
            }
        }

        // Fresh data in the background; replaces the cache when it lands.
        refreshSpaces()
    }

    /** Port of `refreshSpaces()`. */
    suspend fun refreshSpaces() {
        try {
            val fresh = repository.refresh()
            if (fresh.spaces.isEmpty()) {
                // Nothing cached and nothing synced: say so instead of
                // spinning forever.
                if (_state.value.spaces.isEmpty()) {
                    showSpacesFailure(repository.noSpacesErrorText(), SharePhase.failed)
                }
                return
            }
            applyCapability(fresh.normalTabsCapability)
            val current = _state.value
            val currentId = current.destination?.spaceId
            val destination = if (currentId == null || fresh.spaces.none { it.id == currentId }) {
                lastDestination(fresh.spaces)
            } else if (current.hideFolders) {
                PinDestination(spaceId = currentId)
            } else {
                val folderId = current.destination?.folderId
                if (!folderId.isNullOrEmpty()) {
                    val space = fresh.spaces.firstOrNull { it.id == currentId }
                    if (space == null || PinDestinationModel.folderName(folderId, space) == null) {
                        // Folder vanished on the fresh pull: fall back to the root.
                        PinDestination(spaceId = currentId)
                    } else {
                        current.destination
                    }
                } else {
                    current.destination
                }
            }
            _state.update {
                it.copy(
                    spaces = fresh.spaces,
                    savedPlaces = savedPlaces(it, fresh),
                    destination = destination,
                    // A refresh that lands mid-save must not re-enable the
                    // button, and one that lands after a failed write must
                    // not hide the error.
                    phase = if (
                        it.phase == SharePhase.saved ||
                        it.phase == SharePhase.saving ||
                        it.phase == SharePhase.bookmarkSaving ||
                        it.phase == SharePhase.failed
                    ) {
                        it.phase
                    } else {
                        SharePhase.pick
                    },
                )
            }
            // Spaces are here again: a failure held back for the Pin form is
            // no longer true.
            pendingSpacesFailure = null
        } catch (e: Exception) {
            if (_state.value.spaces.isEmpty()) {
                val phase = if (repository.isSignedIn()) SharePhase.failed else SharePhase.signedOut
                showSpacesFailure(repository.errorText(e), phase)
            }
        }
    }

    /** What [snapshot] holds of the shared link, or what is known while a save runs. */
    private fun savedPlaces(current: State, snapshot: ZenSpaces.ZenSnapshot): Map<String, SavedPage> {
        // A refresh that lands mid-save may hold the tab being saved.
        if (current.phase == SharePhase.saving || current.phase == SharePhase.saved) return current.savedPlaces
        return current.url?.let { SavedPage.places(it, snapshot) }.orEmpty()
    }

    /** Takes over [trees], then looks the shared link up in them. */
    private fun showBookmarkTrees(trees: Map<BookmarksSource, List<BookmarkNode>>) {
        _state.update { it.copy(bookmarkTrees = trees) }
        bookmarkedSourcesJob?.cancel()
        val url = _state.value.url ?: return
        bookmarkedSourcesJob = viewModelScope.launch {
            val holding = repository.bookmarkSourcesHolding(url, trees)
            _state.update {
                // As above: the tree may hold the bookmark being saved.
                if (it.phase == SharePhase.bookmarkSaving || it.phase == SharePhase.saved) {
                    it
                } else {
                    it.copy(bookmarkedSources = holding)
                }
            }
        }
    }

    /**
     * Shows a spaces failure on the Pin form. While the bookmark form is up
     * (or a bookmark write is in flight or just confirmed) it is kept aside:
     * that form's own state must not be replaced by the Pin view's.
     */
    private fun showSpacesFailure(error: String, phase: SharePhase) {
        val current = _state.value
        if (
            current.bookmarkMode ||
            current.phase == SharePhase.bookmarkSaving ||
            current.phase == SharePhase.saved
        ) {
            pendingSpacesFailure = error to phase
            return
        }
        _state.update { it.copy(errorText = error, phase = phase) }
    }

    /**
     * Only the space is remembered across shares — never the folder. Every
     * share starts at the space root.
     */
    private fun lastDestination(spaces: List<ZenSpaces.ZenSpace>): PinDestination {
        val lastId = repository.lastSpaceId()
        if (lastId != null && spaces.any { it.id == lastId }) {
            return PinDestination(spaceId = lastId)
        }
        return spaces.firstOrNull()?.let { PinDestination.of(it) } ?: PinDestination(spaceId = "")
    }

    /** Port of `save()` — saved state, then auto-close after 480ms. */
    private suspend fun performSave() {
        val current = _state.value
        if (
            current.phase == SharePhase.saving ||
            current.phase == SharePhase.bookmarkSaving ||
            current.phase == SharePhase.saved
        ) {
            return
        }
        val currentUrl = current.url ?: return
        // No spaces to attach the pin to: refuse rather than write an
        // unattached record.
        if (current.spaces.isEmpty()) {
            _state.update {
                it.copy(errorText = repository.noSpacesErrorText(), phase = SharePhase.failed)
            }
            return
        }
        val target = current.destination ?: return
        val targetSpace = current.spaces.firstOrNull { it.id == target.spaceId } ?: return
        val kind = current.saveKind
        _state.update { it.copy(phase = SharePhase.saving) }
        ensureTitleResolution()
        resolveJob?.join()
        val title = headlineTitle(_state.value.pageTitle, currentUrl)
        try {
            // Leaving the sheet mid-save must not abort a write halfway.
            val outcome = withContext(NonCancellable) {
                repository.addTab(
                    url = currentUrl,
                    title = title,
                    spaceId = targetSpace.id,
                    folderId = if (kind == SaveKind.NORMAL) null else target.folderId,
                    kind = kind,
                )
            }
            repository.setLastSpaceId(targetSpace.id)
            repository.setLastShareWasBookmark(false)
            _state.update {
                it.copy(
                    phase = SharePhase.saved,
                    savedAsPinnedFallback = outcome.fellBackToPinned,
                )
            }
            // A fallback notice needs longer on screen than the plain
            // confirmation before the sheet auto-closes.
            delay(if (outcome.fellBackToPinned) 2_400 else 480)
            _events.send(Event.Finished)
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    errorText = repository.errorText(e),
                    phase = SharePhase.failed,
                )
            }
        }
    }

    /** Saves the link as a bookmark; saved state, then the same 480ms close. */
    private suspend fun performBookmarkSave() {
        val current = _state.value
        if (
            current.phase == SharePhase.saving ||
            current.phase == SharePhase.bookmarkSaving ||
            current.phase == SharePhase.saved
        ) {
            return
        }
        val currentUrl = current.url ?: return
        val destination = current.bookmarkDestination
            ?: repository.defaultBookmarkDestination()
            ?: return
        _state.update {
            it.copy(
                bookmarkDestination = destination,
                phase = SharePhase.bookmarkSaving,
                errorText = null,
                bookmarkSaved = false,
                bookmarkAlreadySaved = false,
            )
        }
        // The field's own title wins once it was edited; left as it started,
        // the page title resolved at save time is the name.
        val edited = current.bookmarkTitle.trim()
        val title = if (current.bookmarkTitle != bookmarkTitleSeed && edited.isNotEmpty()) {
            edited
        } else {
            ensureTitleResolution()
            resolveJob?.join()
            headlineTitle(_state.value.pageTitle, currentUrl)
        }
        try {
            // Leaving the sheet mid-write must not abort it halfway.
            val result = withContext(NonCancellable) {
                repository.saveBookmark(currentUrl, title, destination)
            }
            repository.setLastShareWasBookmark(true)
            _state.update {
                it.copy(
                    phase = SharePhase.saved,
                    bookmarkSaved = true,
                    bookmarkAlreadySaved = result == BookmarkSaveResult.ALREADY_SAVED,
                    savedAsPinnedFallback = false,
                )
            }
            // The confirmation is the whole point of staying open: a 480 ms
            // flash was easy to miss, so the bookmark's "Saved to Bookmarks"
            // (or "Already in Bookmarks") gets long enough to be read.
            delay(1_200)
            _events.send(Event.Finished)
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    errorText = repository.bookmarkErrorText(e),
                    phase = SharePhase.failed,
                )
            }
        }
    }

    class Factory(
        private val repository: ShareRepository,
        private val initialUrl: String?,
        private val initialPageTitle: String,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ShareViewModel(
                repository,
                initialUrl,
                initialPageTitle,
                titleResolver = { _, url -> fetchRemotePageTitle(url) },
            ) as T
    }
}
