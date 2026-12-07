package de.kjell.zencompanion.ui.bookmarks

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.AppEvents
import de.kjell.zencompanion.data.BookmarkItem
import de.kjell.zencompanion.data.BookmarkKind
import de.kjell.zencompanion.data.BookmarksSaving
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.LocalBookmarks
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarksReadOnlyException
import de.kjell.zencompanion.sync.BookmarksSyncService
import de.kjell.zencompanion.util.FriendlyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the bookmarks page draws: the open folder's rows and its trail. */
internal data class BookmarksUiState(
    val rows: List<BookmarkRow> = emptyList(),
    /** Root first; the last one is the open folder, empty at the top level. */
    val crumbs: List<BookmarkCrumb> = emptyList(),
    val source: BookmarksSource = BookmarksSource.LOCAL,
    /** A Zen fetch is in flight (pull-to-refresh and the first load). */
    val loading: Boolean = false,
    /** One line under the title when a refresh or a write failed. */
    @StringRes val errorRes: Int? = null,
) {
    val folderId: String? get() = crumbs.lastOrNull()?.id

    /** The folder title, null at the top level where the page says "Bookmarks". */
    val folderTitle: String? get() = crumbs.lastOrNull()?.title

    /** The app's own list can change here; Zen folders never can. */
    val canEditFolders: Boolean get() = source == BookmarksSource.LOCAL

    fun canEdit(row: BookmarkRow): Boolean =
        canEditFolders || row.kind == BookmarkRowKind.BOOKMARK
}

/**
 * The bookmarks page's state: which source is live, the open folder, and the
 * list itself. Local bookmarks follow [LocalBookmarks]; Zen shows the cached
 * tree at once and refreshes it over the network.
 *
 * One per page, kept in the page's own coroutine scope, so the folder the
 * reader opened survives a source refresh but not a new page instance.
 * The file work of the app's own list runs on IO, one edit at a time.
 */
@Stable
internal class BookmarksState(
    private val context: Context,
    private val scope: CoroutineScope,
    /** Where the file work of the app's own list runs; IO unless a test says otherwise. */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(BookmarksUiState())
    val state: StateFlow<BookmarksUiState> = _state.asStateFlow()

    private var started = false
    private var folderId: String? = null
    private var localItems: List<BookmarkItem> = emptyList()
    private var zenTree: List<BookmarkNode> = emptyList()
    private var fetchJob: Job? = null

    /** The page is the one on screen; only then does a change read the network. */
    private var active = false

    /** One local edit at a time: every edit is read-modify-write on one file. */
    private val localWrites = Mutex()

    fun start() {
        if (started) return
        started = true
        // Either source, one flow: every add, rename and delete lands here.
        scope.launch {
            BookmarksSaving.changes.collect { load(fetchNetwork = active) }
        }
        // The session decides which list is live: a sign-out while the page is
        // open must fall back to the app's own bookmarks at once.
        scope.launch {
            AppEvents.signedOut.collect { load(fetchNetwork = active) }
        }
        // The app's own list (a share-sheet write included) is a StateFlow;
        // follow it while it is the live source.
        scope.launch {
            LocalBookmarks.items.collect { items ->
                if (_state.value.source != BookmarksSource.LOCAL) return@collect
                localItems = items
                publishLocal()
            }
        }
        // No network yet: the page asks for a refresh when it is on screen.
        scope.launch { load(fetchNetwork = false) }
    }

    /** The page came into view (true) or went one page away (false). */
    fun setActive(isActive: Boolean) {
        active = isActive
    }

    /** Re-reads the live source; the source itself may have changed. */
    fun reload() {
        scope.launch { load(fetchNetwork = true) }
    }

    /**
     * Re-reads the source without going to the network. The page calls this
     * when it is first composed — which also happens one page away — and asks
     * for a real [refresh] once it is on screen.
     */
    private suspend fun load(fetchNetwork: Boolean) {
        val source = BookmarksSaving.source(context)
        if (source != _state.value.source) {
            // A different list has different folders: no stale trail.
            folderId = null
        }
        _state.value = _state.value.copy(source = source, errorRes = null)
        when (source) {
            BookmarksSource.LOCAL -> {
                fetchJob?.cancel()
                val items = withContext(ioDispatcher) {
                    LocalBookmarks.start(context)
                    LocalBookmarks.items.value
                }
                localItems = items
                _state.value = _state.value.copy(loading = false)
                publishLocal()
            }
            BookmarksSource.ZEN -> {
                // The cached tree first, so the list is there before the network.
                zenTree = withContext(ioDispatcher) {
                    BookmarksSyncService.cachedTree(context).orEmpty()
                }
                publishZen()
                if (fetchNetwork) fetch() else _state.value = _state.value.copy(loading = false)
            }
        }
    }

    /** Pull-to-refresh: Zen re-reads from the server, local simply re-reads the file. */
    fun refresh() {
        if (_state.value.source == BookmarksSource.LOCAL) {
            reload()
            return
        }
        fetch()
    }

    fun openFolder(row: BookmarkRow) {
        if (row.kind != BookmarkRowKind.FOLDER) return
        folderId = row.id
        publish()
    }

    /** Closes the open folder; false at the top level (the page lets back through). */
    fun closeFolder(): Boolean {
        val current = folderId ?: return false
        val path = when (_state.value.source) {
            BookmarksSource.LOCAL -> BookmarksModel.path(localItems, current)
            BookmarksSource.ZEN -> BookmarksModel.zenPath(zenTree, current)
        }
        folderId = BookmarksModel.parentOf(path)
        publish()
        return true
    }

    // MARK: - Writes

    fun addFolder(title: String) {
        if (_state.value.source != BookmarksSource.LOCAL || title.isBlank()) return
        editLocal { LocalBookmarks.addFolder(title.trim(), folderId) }
    }

    fun rename(id: String, rowKind: BookmarkRowKind, title: String) {
        if (title.isBlank()) return
        when (_state.value.source) {
            BookmarksSource.LOCAL -> editLocal { LocalBookmarks.rename(id, title.trim()) }
            BookmarksSource.ZEN -> {
                if (rowKind != BookmarkRowKind.BOOKMARK) return
                zenWrite { BookmarksSyncService.rename(context, id, title.trim()) }
            }
        }
    }

    fun move(id: String, toFolderId: String?) {
        if (_state.value.source != BookmarksSource.LOCAL) return
        editLocal { LocalBookmarks.move(id, toFolderId) }
    }

    fun delete(id: String, rowKind: BookmarkRowKind) {
        when (_state.value.source) {
            BookmarksSource.LOCAL -> editLocal { LocalBookmarks.delete(id) }
            BookmarksSource.ZEN -> {
                if (rowKind != BookmarkRowKind.BOOKMARK) return
                zenWrite { BookmarksSyncService.delete(context, id) }
            }
        }
    }

    /** Move destinations for [movingId]: the top level plus every other folder. */
    fun moveDestinations(movingId: String, topLevelName: String): List<BookmarkFolderEntry> =
        BookmarksModel.folderEntries(
            items = localItems,
            excludeSubtreeOf = movingId,
            topLevelName = topLevelName,
        )

    // MARK: - Internals

    private fun fetch() {
        fetchJob?.cancel()
        _state.value = _state.value.copy(loading = true, errorRes = null)
        fetchJob = scope.launch {
            try {
                zenTree = BookmarksSyncService.fetchTree(context)
                publishZen()
                _state.value = _state.value.copy(loading = false, errorRes = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // A failed refresh keeps the cached tree on screen.
                _state.value = _state.value.copy(loading = false, errorRes = errorRes(error))
            }
        }
    }

    private fun zenWrite(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                BookmarksSaving.notifyChanged()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // Read-only or a lost race: say why, keep the tree.
                _state.value = _state.value.copy(errorRes = errorRes(error))
            }
        }
    }

    /**
     * One edit of the app's own list: the file work on IO, serialized, and a
     * failure shown instead of reported as done.
     */
    private fun editLocal(block: () -> Any?) {
        scope.launch {
            localWrites.withLock {
                try {
                    withContext(ioDispatcher) { block() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    _state.value = _state.value.copy(errorRes = errorRes(error))
                    return@withLock
                }
                afterLocalWrite()
            }
        }
    }

    private fun afterLocalWrite() {
        localItems = LocalBookmarks.items.value
        publishLocal()
        BookmarksSaving.notifyChanged()
    }

    private fun publish() {
        when (_state.value.source) {
            BookmarksSource.LOCAL -> publishLocal()
            BookmarksSource.ZEN -> publishZen()
        }
    }

    private fun publishLocal() {
        // A folder that vanished (deleted here or in the share sheet) is cut
        // back to the nearest one that still exists.
        folderId = folderId?.takeIf { id ->
            localItems.any { it.id == id && it.kind == BookmarkKind.FOLDER }
        }
        _state.value = _state.value.copy(
            rows = BookmarksModel.rows(localItems, folderId),
            crumbs = BookmarksModel.path(localItems, folderId),
        )
    }

    private fun publishZen() {
        folderId = folderId?.takeIf { id ->
            BookmarksModel.zenFolder(zenTree, id)?.kind == BookmarkNodeKind.FOLDER
        }
        _state.value = _state.value.copy(
            rows = BookmarksModel.zenRows(zenTree, folderId),
            crumbs = BookmarksModel.zenPath(zenTree, folderId),
        )
    }

    private fun errorRes(error: Throwable): Int =
        if (error is BookmarksReadOnlyException) {
            R.string.bookmark_zen_read_only
        } else {
            FriendlyError.messageRes(error)
        }
}
