package de.kjell.zencompanion.ui.bookmarks

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.AppEvents
import de.kjell.zencompanion.data.BookmarksSaving
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.LocalBookmarks
import de.kjell.zencompanion.data.localBookmarkTree
import de.kjell.zencompanion.sync.BookmarkMovePlacement
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarksReadOnlyException
import de.kjell.zencompanion.sync.BookmarksSyncService
import de.kjell.zencompanion.sync.SyncError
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
    /**
     * Zen only: the page shows just the Bookmarks Toolbar's contents. Read
     * again on every [BookmarksSaving.changes], which the setting emits.
     */
    private var toolbarOnly = source == BookmarksSource.ZEN && BrowserSettings.getBookmarksZenToolbarOnly(context)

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

    /**
     * Bumped by every confirmed Zen write. A fetch that began before it can
     * hold a tree that predates the write, so it reads again instead of
     * clearing [zenCacheBehind] over the write's placement.
     */
    @Volatile
    private var writeGeneration = 0

    /**
     * Failed Zen moves whose undo a fresh tree has not confirmed yet. Their
     * origin placement is kept per row, so the last failing recovery read can
     * put every one of them back without touching another row's move.
     * [order] is when this holder applied the optimistic move: two moves can
     * start from the same index and fail in either order, and only undoing
     * them newest-applied first restores the sibling order.
     */
    private data class FailedMove(val id: String, val parentId: String?, val index: Int, val order: Long)
    private val failedMoves = mutableListOf<FailedMove>()
    /** Numbers the optimistic Zen moves: [FailedMove.order] counts, nothing else. */
    private var moveOrder = 0L

    /**
     * Zen moves whose write has not answered yet. Pending undos wait for the
     * last of them: an undo of the same parent split into two batches would
     * reinsert same-index siblings in the wrong order, and the sort only
     * orders entries undone together.
     */
    private var zenMovesInFlight = 0

    /** The page is the one on screen; only then does a change read the network. */
    private var active = false

    /**
     * The cached Zen tree predates a confirmed write (the write service never
     * rewrites the cache). Until a fresh read lands, the page keeps what the
     * write put on screen instead of republishing the older cache.
     */
    @Volatile
    private var zenCacheBehind = false

    /**
     * Test seam: runs on the write's own coroutine right after a confirmed Zen
     * write is recorded, so a test can wait for that state instead of a delay.
     */
    @Volatile
    var onZenWriteConfirmed: (() -> Unit)? = null

    /** One local edit at a time: every edit is read-modify-write on one file. */
    private val localWrites = Mutex()

    fun start() {
        if (started) return
        started = true
        scope.launch {
            BookmarksSaving.changes.collect {
                refreshToolbarOnly()
                load(fetchNetwork = active)
            }
        }
        if (source == BookmarksSource.ZEN) {
            // A sign-out drops this account's tree from the cache. A fetch
            // that already holds the departing account's client must not
            // publish into the empty page: stop it, invalidate it, and clear
            // the holder before the cache read below.
            scope.launch {
                AppEvents.signedOut.collect {
                    fetchJob?.cancel()
                    fetchGeneration++
                    zenCacheBehind = false
                    _state.value = _state.value.copy(
                        tree = emptyList(),
                        rows = emptyList(),
                        loading = false,
                        errorRes = null,
                    )
                    load(fetchNetwork = false)
                }
            }
        } else {
            // The app's own list (a share-sheet write included) is a StateFlow.
            scope.launch {
                LocalBookmarks.items.collect { items -> publish(localBookmarkTree(items)) }
            }
        }
        scope.launch { load(fetchNetwork = false) }
    }

    /** Re-reads the setting; the rows follow it at once, without waiting for a load. */
    private fun refreshToolbarOnly() {
        val next = source == BookmarksSource.ZEN && BrowserSettings.getBookmarksZenToolbarOnly(context)
        if (next == toolbarOnly) return
        toolbarOnly = next
        publish(_state.value.tree)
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
                withContext(ioDispatcher) { LocalBookmarks.start(context) }
                if (generation != loadGeneration) return
                // Read the flow after the IO hop, not what it held when the
                // load started: a write that landed meanwhile must win.
                publish(localBookmarkTree(LocalBookmarks.items.value))
            }
            BookmarksSource.ZEN -> {
                val cached = withContext(ioDispatcher) {
                    BookmarksSyncService.cachedTree(context).orEmpty()
                }
                if (generation != loadGeneration) return
                // A confirmed write the cache has not caught up with stays on
                // screen until a fresh read replaces it (see [fetch]).
                if (!zenCacheBehind) publish(cached)
                if (fetchNetwork) fetch()
            }
        }
    }

    // MARK: - Folders

    fun toggleExpanded(id: String) {
        val current = _state.value.expanded
        val next = if (id in current) current - id else current + id
        BookmarksExpansion.set(source, next)
        _state.value = _state.value.copy(expanded = next, rows = BookmarksModel.rows(_state.value.tree, next, toolbarOnly))
    }

    // MARK: - Writes

    fun addFolder(title: String, parentId: String? = null) {
        if (source != BookmarksSource.LOCAL || title.isBlank()) return
        editLocal { LocalBookmarks.addFolder(title.trim(), parentId) }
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
     * (null: the end), or next to [anchor] when the caller has one — the drag
     * flow sends the sibling relation it dropped on, so the Zen planner keeps
     * the user's choice when the fresh read's order differs (SPEC §7.6 rule
     * 10). The list shows the move at once; a failed Zen write puts the
     * server's tree back.
     */
    fun move(
        row: BookmarkRow,
        parentId: String?,
        index: Int? = null,
        anchor: BookmarkMovePlacement? = null,
    ) {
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
            BookmarksSource.LOCAL -> editLocal {
                // The destination folder can vanish between the drop and the
                // queued write: a refused move is reported, not shown as done.
                if (!LocalBookmarks.move(row.id, parentId, index)) throw SyncError.TargetMissing
            }
            BookmarksSource.ZEN -> {
                val target = parentId ?: return
                val placement = anchor ?: movePlacement(tree, row.id, target, index)
                moveOrder++
                zenWrite(
                    restoreOnFailure = true,
                    origin = FailedMove(row.id, row.parentId, row.indexInParent, moveOrder),
                ) {
                    BookmarksSyncService.move(context, row.id, target, placement, from = from)
                }
            }
        }
    }

    /** Move destinations for [row] from its menu. */
    fun moveDestinations(row: BookmarkRow, topLevelName: String, folderFallback: String): List<BookmarkFolderEntry> =
        BookmarksModel.moveDestinations(_state.value.tree, source, row.id, topLevelName, folderFallback, toolbarOnly)

    /**
     * The sibling relation [index] means among [parentId]'s displayed children,
     * with [id] out of them: the row it lands before, or the end. The page
     * sends the relation rather than the position, so the user's choice
     * survives an order change on the server (SPEC §7.6 rule 10).
     */
    private fun movePlacement(
        tree: List<BookmarkNode>,
        id: String,
        parentId: String,
        index: Int?,
    ): BookmarkMovePlacement {
        val siblings = BookmarksModel.node(tree, parentId)?.children.orEmpty()
            .map { it.id }
            .filter { it != id }
        return if (index != null && index in siblings.indices) {
            if (index == 0) BookmarkMovePlacement.Start else BookmarkMovePlacement.Before(siblings[index])
        } else {
            BookmarkMovePlacement.End
        }
    }

    /** Where [draggedKey] dropped on [target] in [zone] lands, or null when it may not. */
    fun dropPlacement(draggedKey: BookmarkRowKey, target: BookmarkRow, zone: BookmarkDropZone): BookmarkDropPlacement? =
        BookmarksModel.dropPlacement(_state.value.rows, _state.value.tree, source, draggedKey, target, zone)

    // MARK: - Internals

    private fun fetch() {
        fetchJob?.cancel()
        val generation = ++fetchGeneration
        _state.value = _state.value.copy(loading = true, errorRes = null)
        fetchJob = scope.launch {
            try {
                // A read that began before a confirmed write can hold a tree
                // that predates it. Read again in that case: the retry starts
                // after the write, so its tree covers it and the write's own
                // change load (which this completion would supersede) is never
                // needed.
                var attempts = 0
                while (true) {
                    val writes = writeGeneration
                    val tree = BookmarksSyncService.fetchTree(context)
                    if (generation != fetchGeneration) return@launch
                    if (writes != writeGeneration) {
                        attempts++
                        if (attempts < 3) continue
                        // Still racing after three tries: keep the placement
                        // on screen rather than a tree that may predate it.
                        zenCacheBehind = true
                        _state.value = _state.value.copy(loading = false, errorRes = null)
                        return@launch
                    }
                    // A cache read still in flight is older than this tree: its
                    // publication must not replace what the network just returned.
                    loadGeneration++
                    zenCacheBehind = false
                    failedMoves.clear()
                    publish(tree)
                    _state.value = _state.value.copy(loading = false, errorRes = null)
                    return@launch
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (generation != fetchGeneration) return@launch
                // A failed refresh keeps the cached tree on screen, and is the
                // last read a rejected move gets: no fresh tree is coming, so
                // the failed moves go back where they were instead of staying
                // where the failed write left them.
                revertFailedMoves()
                _state.value = _state.value.copy(loading = false, errorRes = errorRes(error))
            }
        }
    }

    private fun zenWrite(
        restoreOnFailure: Boolean = false,
        origin: FailedMove? = null,
        block: suspend () -> Unit,
    ) {
        if (origin != null) zenMovesInFlight++
        scope.launch {
            try {
                try {
                    block()
                } finally {
                    if (origin != null) zenMovesInFlight--
                }
                if (origin != null) {
                    // This row is where the server now has it: an older failed
                    // move of the same row must not put it back. Other rows'
                    // undos waited for this write; with none left in flight
                    // they run now (a later fresh read replaces them anyway).
                    failedMoves.removeAll { it.id == origin.id }
                    revertFailedMoves()
                }
                // The write service does not update the cached tree: a reload
                // from it would undo the confirmed placement on a page that
                // went inactive. Keep what is on screen until a fresh read.
                zenCacheBehind = true
                writeGeneration++
                onZenWriteConfirmed?.invoke()
                BookmarksSaving.notifyChanged()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // Read-only or a lost race: say why.
                _state.value = _state.value.copy(errorRes = errorRes(error))
                if (restoreOnFailure) {
                    // The write may have applied some records before it failed:
                    // a fresh read is the only honest tree. Keep the cached one
                    // only if that read fails too.
                    if (origin != null) failedMoves += origin
                    //
                    // The read is slower than the page: a newer fetch or a
                    // confirmed write that lands meanwhile must win, so this
                    // publication is guarded like the other reads and the
                    // cache only counts as caught up when the tree is fresh.
                    val generation = ++loadGeneration
                    val writes = writeGeneration
                    val fresh = readZen()
                    if (generation != loadGeneration) {
                        // A newer load superseded this read. A fresh tree it
                        // published already cleared the failed moves; a cache
                        // or nothing at all left them standing, so they go
                        // back against what is on screen (a no-op otherwise).
                        revertFailedMoves()
                        return@launch
                    }
                    if (writes != writeGeneration) {
                        // A confirmed move landed while this read ran: its tree
                        // is newer than this one, so neither it nor the cache
                        // state may be replaced. The failed moves still go back
                        // where they were, against what is on screen.
                        revertFailedMoves()
                        return@launch
                    }
                    if (fresh != null) {
                        // Only a tree that really came from the server proves
                        // the cache is current.
                        zenCacheBehind = false
                        failedMoves.clear()
                        publish(fresh)
                    } else if (zenCacheBehind) {
                        // The reread failed too and the cache predates a
                        // confirmed move: publishing it would undo that move,
                        // so only the failed moves are put back.
                        revertFailedMoves()
                    } else {
                        // The reread failed too: the cache is the last known
                        // tree. One the write service has fallen behind still
                        // loses to what is on screen.
                        val cached = withContext(ioDispatcher) {
                            BookmarksSyncService.cachedTree(context).orEmpty()
                        }
                        // The IO hop may have let a newer read or write land:
                        // recheck before publishing the older tree.
                        if (generation != loadGeneration) {
                            revertFailedMoves()
                            return@launch
                        }
                        if (zenCacheBehind) {
                            revertFailedMoves()
                        } else {
                            failedMoves.clear()
                            publish(cached)
                        }
                    }
                }
            }
        }
    }

    /**
     * Undoes every failed move a fresh tree has not confirmed yet, one row at
     * a time against the tree on screen: a newer move of another row, or a
     * confirmed move already there, keeps its place.
     */
    private fun revertFailedMoves() {
        // A move still in flight settles with its own read: the undo waits
        // for it, so every pending entry is undone in one ordered batch.
        if (failedMoves.isEmpty() || zenMovesInFlight > 0) return
        var tree = _state.value.tree
        // Newest applied move first: a later move recorded its origin index in
        // a tree the earlier moves were already out of, so undoing them in
        // failure order would reverse same-index siblings ([b-1, b-2] would
        // come back as [b-2, b-1]).
        for (move in failedMoves.sortedByDescending { it.order }) {
            if (BookmarksModel.node(tree, move.id) == null) continue
            tree = BookmarksModel.moved(tree, move.id, move.parentId, move.index)
        }
        failedMoves.clear()
        publish(tree)
    }

    /** A fresh Zen read, or null when it failed (cancellation still propagates). */
    private suspend fun readZen(): List<BookmarkNode>? =
        try {
            withContext(ioDispatcher) { BookmarksSyncService.fetchTree(context) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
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
        _state.value = _state.value.copy(tree = tree, rows = BookmarksModel.rows(tree, expanded, toolbarOnly))
    }

    private fun errorRes(error: Throwable): Int =
        if (error is BookmarksReadOnlyException) {
            R.string.bookmark_zen_read_only
        } else {
            FriendlyError.messageRes(error)
        }
}
