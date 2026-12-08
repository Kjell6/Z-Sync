package de.kjell.zencompanion.ui.bookmarks

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.AppEvents
import de.kjell.zencompanion.data.BookmarksSaving
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.LocalBookmarks
import de.kjell.zencompanion.data.localBookmarkTree
import de.kjell.zencompanion.sync.BookmarkNode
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

/** What one bookmarks page draws: its source's tree as rows, with the open folders inline. */
internal data class BookmarksUiState(
    val source: BookmarksSource = BookmarksSource.LOCAL,
    val tree: List<BookmarkNode> = emptyList(),
    val rows: List<BookmarkRow> = emptyList(),
    val expanded: Set<String> = emptySet(),
    /** A Zen fetch is in flight (pull-to-refresh and the first load). */
    val loading: Boolean = false,
    /** One line under the title when a refresh or a write failed. */
    @StringRes val errorRes: Int? = null,
) {
    /** Only the app's own list makes folders. */
    val canAddFolders: Boolean get() = source == BookmarksSource.LOCAL

    fun canRename(row: BookmarkRow): Boolean = BookmarksModel.canRename(source, row)

    fun canDelete(row: BookmarkRow): Boolean = BookmarksModel.canDelete(source, row)

    fun canMove(row: BookmarkRow): Boolean = BookmarksModel.canMove(source, row)
}

/**
 * Which folders are open, per source, for as long as the app runs: a page
 * that leaves composition (a swipe two pages away) opens the same way again.
 */
internal object BookmarksExpansion {
    private val open = mutableMapOf<BookmarksSource, Set<String>>()

    fun get(source: BookmarksSource): Set<String> = synchronized(open) { open[source].orEmpty() }

    fun set(source: BookmarksSource, ids: Set<String>) {
        synchronized(open) { open[source] = ids }
    }
}

/**
 * One bookmarks page's state: the tree of its [source], the open folders,
 * and the edits. Custom follows [LocalBookmarks]; Zen shows the cached tree
 * at once and refreshes it over the network.
 *
 * Kept in the page's own coroutine scope. The file work of the app's own
 * list runs on IO, one edit at a time.
 */
@Stable
internal class BookmarksState(
    private val context: Context,
    private val scope: CoroutineScope,
    val source: BookmarksSource,
    /** Where the file work of the app's own list runs; IO unless a test says otherwise. */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(
        BookmarksUiState(source = source, expanded = BookmarksExpansion.get(source)),
    )
    val state: StateFlow<BookmarksUiState> = _state.asStateFlow()

    private var started = false
    private var fetchJob: Job? = null

    /** Numbers fetches: a superseded fetch must not clear the spinner. */
    private var fetchGeneration = 0

    /** Bumped by every load: a read that resumes after a newer one must not publish. */
    private var loadGeneration = 0

    /** The page is the one on screen; only then does a change read the network. */
    private var active = false

    /** One local edit at a time: every edit is read-modify-write on one file. */
    private val localWrites = Mutex()

    fun start() {
        if (started) return
        started = true
        scope.launch {
            BookmarksSaving.changes.collect { load(fetchNetwork = active) }
        }
        if (source == BookmarksSource.ZEN) {
            // A sign-out drops this account's tree from the cache.
            scope.launch { AppEvents.signedOut.collect { load(fetchNetwork = false) } }
        } else {
            // The app's own list (a share-sheet write included) is a StateFlow.
            scope.launch {
                LocalBookmarks.items.collect { items -> publish(localBookmarkTree(items)) }
            }
        }
        scope.launch { load(fetchNetwork = false) }
    }

    /** The page came into view (true) or went one page away (false). */
    fun setActive(isActive: Boolean) {
        active = isActive
    }

    /** Pull-to-refresh: Zen re-reads from the server, Custom re-reads the file. */
    fun refresh() {
        if (source == BookmarksSource.LOCAL) {
            scope.launch { load(fetchNetwork = false) }
        } else {
            fetch()
        }
    }

    private suspend fun load(fetchNetwork: Boolean) {
        val generation = ++loadGeneration
        when (source) {
            BookmarksSource.LOCAL -> {
                val items = withContext(ioDispatcher) {
                    LocalBookmarks.start(context)
                    LocalBookmarks.items.value
                }
                if (generation != loadGeneration) return
                publish(localBookmarkTree(items))
            }
            BookmarksSource.ZEN -> {
                val cached = withContext(ioDispatcher) {
                    BookmarksSyncService.cachedTree(context).orEmpty()
                }
                if (generation != loadGeneration) return
                publish(cached)
                if (fetchNetwork) fetch()
            }
        }
    }

    // MARK: - Folders

    fun toggleExpanded(id: String) {
        val current = _state.value.expanded
        val next = if (id in current) current - id else current + id
        BookmarksExpansion.set(source, next)
        _state.value = _state.value.copy(expanded = next, rows = BookmarksModel.rows(_state.value.tree, next))
    }

    // MARK: - Writes

    fun addFolder(title: String) {
        if (source != BookmarksSource.LOCAL || title.isBlank()) return
        editLocal { LocalBookmarks.addFolder(title.trim(), null) }
    }

    fun rename(row: BookmarkRow, title: String) {
        if (title.isBlank() || !_state.value.canRename(row)) return
        when (source) {
            BookmarksSource.LOCAL -> editLocal { LocalBookmarks.rename(row.id, title.trim()) }
            BookmarksSource.ZEN -> zenWrite { BookmarksSyncService.rename(context, row.id, title.trim()) }
        }
    }

    fun delete(row: BookmarkRow) {
        if (!_state.value.canDelete(row)) return
        when (source) {
            BookmarksSource.LOCAL -> editLocal { LocalBookmarks.delete(row.id) }
            BookmarksSource.ZEN -> zenWrite { BookmarksSyncService.delete(context, row.id) }
        }
    }

    /**
     * Moves [row] into [parentId] (null: the Custom top level) at [index]
     * (null: the end). The list shows the move at once; a failed Zen write
     * puts the server's tree back.
     */
    fun move(row: BookmarkRow, parentId: String?, index: Int? = null) {
        if (!_state.value.canMove(row)) return
        val tree = _state.value.tree
        val from = BookmarksModel.parentOf(tree, row.id)
        if (source == BookmarksSource.ZEN && parentId == null) return
        // A folder that takes a drop opens, so the moved row stays in view.
        if (parentId != null && parentId !in _state.value.expanded) {
            val next = _state.value.expanded + parentId
            BookmarksExpansion.set(source, next)
            _state.value = _state.value.copy(expanded = next)
        }
        publish(BookmarksModel.moved(tree, row.id, parentId, index))
        when (source) {
            BookmarksSource.LOCAL -> editLocal { LocalBookmarks.move(row.id, parentId, index) }
            BookmarksSource.ZEN -> {
                val target = parentId ?: return
                zenWrite(restoreOnFailure = true) {
                    BookmarksSyncService.move(context, row.id, target, index, from = from)
                }
            }
        }
    }

    /** Move destinations for [row] from its menu. */
    fun moveDestinations(row: BookmarkRow, topLevelName: String, folderFallback: String): List<BookmarkFolderEntry> =
        BookmarksModel.moveDestinations(_state.value.tree, source, row.id, topLevelName, folderFallback)

    /** Where [draggedId] dropped on [target] in [zone] lands, or null when it may not. */
    fun dropPlacement(draggedId: String, target: BookmarkRow, zone: BookmarkDropZone): BookmarkDropPlacement? =
        BookmarksModel.dropPlacement(_state.value.rows, _state.value.tree, source, draggedId, target, zone)

    // MARK: - Internals

    private fun fetch() {
        fetchJob?.cancel()
        val generation = ++fetchGeneration
        _state.value = _state.value.copy(loading = true, errorRes = null)
        fetchJob = scope.launch {
            try {
                val tree = BookmarksSyncService.fetchTree(context)
                if (generation != fetchGeneration) return@launch
                publish(tree)
                _state.value = _state.value.copy(loading = false, errorRes = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (generation != fetchGeneration) return@launch
                // A failed refresh keeps the cached tree on screen.
                _state.value = _state.value.copy(loading = false, errorRes = errorRes(error))
            }
        }
    }

    private fun zenWrite(restoreOnFailure: Boolean = false, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                BookmarksSaving.notifyChanged()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // Read-only or a lost race: say why, and show what is really there.
                _state.value = _state.value.copy(errorRes = errorRes(error))
                if (restoreOnFailure) {
                    publish(withContext(ioDispatcher) { BookmarksSyncService.cachedTree(context).orEmpty() })
                }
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
                    publish(localBookmarkTree(LocalBookmarks.items.value))
                    return@withLock
                }
                publish(localBookmarkTree(LocalBookmarks.items.value))
                BookmarksSaving.notifyChanged()
            }
        }
    }

    private fun publish(tree: List<BookmarkNode>) {
        val expanded = _state.value.expanded
        _state.value = _state.value.copy(tree = tree, rows = BookmarksModel.rows(tree, expanded))
    }

    private fun errorRes(error: Throwable): Int =
        if (error is BookmarksReadOnlyException) {
            R.string.bookmark_zen_read_only
        } else {
            FriendlyError.messageRes(error)
        }
}
