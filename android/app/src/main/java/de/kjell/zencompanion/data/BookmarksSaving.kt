package de.kjell.zencompanion.data

import android.content.Context
import de.kjell.zencompanion.sync.BookmarkDeleteResult
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarkSaveResult
import de.kjell.zencompanion.sync.BookmarkUrl
import de.kjell.zencompanion.sync.BookmarksSyncService
import de.kjell.zencompanion.sync.SyncError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

/**
 * One entry point for "save this link as a bookmark", for either source:
 * Custom (the app's own file) or Zen (Firefox Sync). Each source has its own
 * switch; both, one or none can be on. No UI; the mini-browser, the share
 * sheet and the bookmarks page call it.
 *
 * iOS: `BookmarksSaving` in `Shared/Data/BookmarksSaving.swift`.
 */
object BookmarksSaving {
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /** Emits after any bookmark write or switch change in this process. */
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    fun notifyChanged() {
        _changes.tryEmit(Unit)
    }

    // MARK: - Switches and destinations

    fun switches(context: Context): BookmarkSourceSwitches = BrowserSettings.getBookmarkSourceSwitches(context)

    fun setEnabled(context: Context, source: BookmarksSource, enabled: Boolean) {
        BrowserSettings.setBookmarkSourceEnabled(context, source, enabled)
        notifyChanged()
    }

    /** The sources switched on and usable now, Custom first. Zen needs an account (or demo). */
    fun effectiveSources(context: Context): List<BookmarksSource> {
        val switches = switches(context)
        return BookmarksSource.effectiveSources(
            customEnabled = switches.customEnabled,
            zenEnabled = switches.zenEnabled,
            isSignedIn = AccountStore.isSignedIn(context),
            isDemo = AccountStore.isDemo(context),
        )
    }

    /**
     * Where the next save goes: the last place used while its source is on
     * and its folder still there, otherwise the first effective source's
     * root. Null when no source is on.
     */
    fun defaultDestination(context: Context): BookmarkDestination? {
        val sources = effectiveSources(context)
        val destination = resolveDestination(
            stored = BrowserSettings.getBookmarksLastDestination(context),
            sources = sources,
            hasFolder = { source, folderId -> hasFolder(tree(context, source), folderId) },
        )
        if (destination?.source != BookmarksSource.ZEN || !BrowserSettings.getBookmarksZenToolbarOnly(context)) {
            return destination
        }
        return inToolbar(destination, tree(context, BookmarksSource.ZEN).orEmpty())
    }

    fun rememberDestination(context: Context, destination: BookmarkDestination) {
        BrowserSettings.setBookmarksLastDestination(context, destination)
    }

    /**
     * The tree a source shows without the network: the Custom file, or the
     * cached Zen tree. Null when Zen has nothing cached yet.
     */
    fun tree(context: Context, source: BookmarksSource): List<BookmarkNode>? = when (source) {
        BookmarksSource.LOCAL -> {
            LocalBookmarks.start(context)
            localBookmarkTree(LocalBookmarks.items.value)
        }
        BookmarksSource.ZEN -> BookmarksSyncService.cachedTree(context)
    }

    // MARK: - Reads

    /** Where [source] holds [url], if it does. Zen answers from the last fetched tree. */
    fun destination(context: Context, url: String, source: BookmarksSource): BookmarkDestination? {
        val key = url.trim()
        return when (source) {
            BookmarksSource.LOCAL -> {
                LocalBookmarks.start(context)
                LocalBookmarks.bookmarkForUrl(key)?.let { BookmarkDestination(BookmarksSource.LOCAL, it.parentId) }
            }
            BookmarksSource.ZEN -> {
                val tree = BookmarksSyncService.cachedTree(context).orEmpty()
                val node = findBookmarkNode(tree, key) ?: return null
                BookmarkDestination(BookmarksSource.ZEN, zenParentOf(tree, node.id))
            }
        }
    }

    /** The title [source] holds [url] under, if it does. Zen answers from the last fetched tree. */
    fun savedTitle(context: Context, url: String, source: BookmarksSource): String? {
        val key = url.trim()
        return when (source) {
            BookmarksSource.LOCAL -> {
                LocalBookmarks.start(context)
                LocalBookmarks.bookmarkForUrl(key)?.title
            }
            BookmarksSource.ZEN -> {
                val tree = BookmarksSyncService.cachedTree(context).orEmpty()
                findBookmarkNode(tree, key)?.title
            }
        }
    }

    /** Every effective source that holds [url]. */
    fun sourcesHolding(context: Context, url: String): List<BookmarksSource> =
        effectiveSources(context).filter { destination(context, url, it) != null }

    /** Whether any effective source holds [url]. */
    fun isBookmarked(context: Context, url: String): Boolean = sourcesHolding(context, url).isNotEmpty()

    // MARK: - Writes

    /**
     * Saves [url] to [destination] and remembers it as the next default.
     * [BookmarkSaveResult.ALREADY_SAVED] means that source already held the
     * address. Throws when the write failed, so no caller reports a save that
     * did not land.
     */
    suspend fun save(
        context: Context,
        url: String,
        title: String,
        destination: BookmarkDestination,
    ): BookmarkSaveResult =
        saveWithoutNotifying(context, url, title, destination).also {
            rememberDestination(context, destination)
            if (it == BookmarkSaveResult.SAVED) notifyChanged()
        }

    private suspend fun saveWithoutNotifying(
        context: Context,
        url: String,
        title: String,
        destination: BookmarkDestination,
    ): BookmarkSaveResult =
        // The app's own list is a file read, a JSON parse and a temp-file
        // write: every caller (the share sheet included) may sit on Main, so
        // the store's work always runs on IO. Zen wraps its own network work.
        withContext(Dispatchers.IO) {
            when (destination.source) {
                BookmarksSource.ZEN -> BookmarksSyncService.add(context, url, title, destination.folderId)
                BookmarksSource.LOCAL -> {
                    LocalBookmarks.start(context)
                    if (LocalBookmarks.isBookmarked(url)) return@withContext BookmarkSaveResult.ALREADY_SAVED
                    // A failed file write throws out of the store: the caller must
                    // not report "saved" for a bookmark that is not on disk.
                    LocalBookmarks.addBookmark(url, title, destination.folderId)
                        ?: throw IllegalStateException("local bookmarks are not loaded")
                    BookmarkSaveResult.SAVED
                }
            }
        }

    /**
     * Removes [url] from [source]; false when it held no such bookmark. Zen
     * can throw (a read-only account, the network), like [save].
     */
    suspend fun remove(context: Context, url: String, source: BookmarksSource): Boolean =
        removeWithoutNotifying(context, url, source).also {
            if (it) notifyChanged()
        }

    /** Removes [url] from every effective source holding it; true when any did. */
    suspend fun removeEverywhere(context: Context, url: String): Boolean {
        var removed = false
        for (source in sourcesHolding(context, url)) {
            if (remove(context, url, source)) removed = true
        }
        return removed
    }

    /**
     * Moves a saved page to another place. Inside one source it is that
     * source's move; across sources the page is saved in the new one first
     * and only then removed from the old one, so a failure never loses it.
     */
    suspend fun move(
        context: Context,
        url: String,
        title: String,
        from: BookmarkDestination,
        to: BookmarkDestination,
    ) {
        if (from == to) return
        rememberDestination(context, to)
        val key = url.trim()
        if (from.source == to.source) {
            withContext(Dispatchers.IO) {
                when (to.source) {
                    BookmarksSource.LOCAL -> {
                        LocalBookmarks.start(context)
                        // A page that is gone, or a folder deleted after the
                        // sheet opened, is a refused move: the caller must not
                        // report it as done.
                        val item = LocalBookmarks.bookmarkForUrl(key) ?: throw SyncError.TargetMissing
                        if (!LocalBookmarks.move(item.id, to.folderId)) throw SyncError.TargetMissing
                    }
                    BookmarksSource.ZEN -> {
                        val tree = BookmarksSyncService.cachedTree(context)
                            ?: BookmarksSyncService.fetchTree(context)
                        val node = findBookmarkNode(tree, key) ?: throw SyncError.TargetMissing
                        BookmarksSyncService.move(
                            context,
                            node.id,
                            to.zenParentId,
                            from = zenParentOf(tree, node.id),
                            // The planner rechecks the matched URL on its own read, so a
                            // record another client repointed is refused, not moved.
                            expectedBmkUri = node.url ?: key,
                        )
                    }
                }
            }
            notifyChanged()
            return
        }
        val result = save(context, url, title, to)
        if (result == BookmarkSaveResult.ALREADY_SAVED) {
            // The destination source already held the page, perhaps in another
            // folder: put that copy where the user asked before dropping the
            // origin, or the move would report success and place nothing.
            confirmPlacement(context, url, to)
        }
        remove(context, url, from.source)
    }

    /**
     * Confirms that the copy [to]'s source holds really sits in [to]'s folder,
     * moving it there when it does not, and throws when the copy cannot be
     * found: a caller must never drop one copy for a placement it did not
     * verify. The Zen planner decides whether a write is needed — a displayed
     * parent that already matches is not proof that the record is stored
     * there, and it repairs stale source listings too (SPEC §7.6 rule 10).
     */
    suspend fun confirmPlacement(context: Context, url: String, to: BookmarkDestination) {
        val key = url.trim()
        val moved = withContext(Dispatchers.IO) {
            when (to.source) {
                BookmarksSource.LOCAL -> {
                    LocalBookmarks.start(context)
                    val item = LocalBookmarks.bookmarkForUrl(key) ?: throw SyncError.TargetMissing
                    if (item.parentId == to.folderId) return@withContext false
                    if (!LocalBookmarks.move(item.id, to.folderId)) throw SyncError.TargetMissing
                    true
                }
                BookmarksSource.ZEN -> {
                    // The save reported ALREADY_SAVED from a fresh read (or the
                    // sheet trusts an unconfirmed one), so the copy may be
                    // newer than the cached tree: resolve it from the server,
                    // never from the cache, or a stale cache would no-op (or
                    // move the wrong folder) and the origin would still be
                    // deleted.
                    val tree = BookmarksSyncService.fetchTree(context)
                    val node = findBookmarkNode(tree, key) ?: throw SyncError.TargetMissing
                    BookmarksSyncService.move(
                        context,
                        node.id,
                        to.zenParentId,
                        from = zenParentOf(tree, node.id),
                        // The planner rechecks the matched URL on its own read, so a
                        // record another client repointed is refused, not moved.
                        expectedBmkUri = node.url ?: key,
                    )
                    true
                }
            }
        }
        if (moved) notifyChanged()
    }

    /**
     * Re-reads the effective sources after a write. The Zen tree lives in a
     * cache that a write does not touch, so the next read is what brings the
     * new bookmark into it. False when a Zen fetch failed: the cache then
     * still holds the state from before the write.
     */
    suspend fun refresh(context: Context): Boolean {
        val local = withContext(Dispatchers.IO) { runCatching { LocalBookmarks.start(context) }.isSuccess }
        if (BookmarksSource.ZEN in effectiveSources(context)) {
            return runCatching { BookmarksSyncService.fetchTree(context) }.isSuccess && local
        }
        return local
    }

    private suspend fun removeWithoutNotifying(context: Context, url: String, source: BookmarksSource): Boolean =
        // Same reason as [saveWithoutNotifying]: the local store is a file.
        withContext(Dispatchers.IO) {
            if (source == BookmarksSource.ZEN) {
                if (AccountStore.isDemo(context)) {
                    val node = findBookmarkNode(DemoCatalog.bookmarks.tree(), url)
                        ?: return@withContext false
                    return@withContext DemoCatalog.bookmarks.delete(node.id)
                }
                // The cached tree names the record to tombstone; without a cache
                // the tree is fetched first (this read caches what it sees).
                val tree = BookmarksSyncService.cachedTree(context)
                    ?: BookmarksSyncService.fetchTree(context)
                val node = findBookmarkNode(tree, url) ?: return@withContext false
                // The id came from a possibly stale cache: the fresh read must
                // still carry this URL, or another device re-pointed it. A
                // record that now holds another URL was not removed, and the
                // caller must not report a removal for it. The comparison stays
                // exact, so it names the URL the matched record actually has
                // (the browser's spelling may differ only by a trailing slash).
                return@withContext BookmarksSyncService.delete(
                    context,
                    node.id,
                    expectedBmkUri = node.url ?: url,
                ) == BookmarkDeleteResult.DELETED
            }
            LocalBookmarks.start(context)
            val item = LocalBookmarks.bookmarkForUrl(url) ?: return@withContext false
            LocalBookmarks.delete(item.id)
        }
}

/**
 * Where the next save goes: a remembered
 * destination whose source is on and whose folder is still there; a missing
 * folder falls back to its source's root, an off source to the first
 * effective source's root. Null when no source is on.
 */
internal fun resolveDestination(
    stored: BookmarkDestination?,
    sources: List<BookmarksSource>,
    hasFolder: (BookmarksSource, String) -> Boolean,
): BookmarkDestination? {
    val first = sources.firstOrNull() ?: return null
    if (stored == null || stored.source !in sources) return BookmarkDestination(first)
    val folderId = stored.folderId ?: return stored
    return if (hasFolder(stored.source, folderId)) stored else BookmarkDestination(stored.source)
}

/**
 * With Bookmarks Toolbar only, a save into a root the page hides would vanish:
 * the default is the toolbar then, unless the folder is in it.
 */
internal fun inToolbar(destination: BookmarkDestination, tree: List<BookmarkNode>): BookmarkDestination {
    // A tree leaves out an empty toolbar, and nothing may be cached yet: the
    // toolbar is the place either way.
    val toolbar = tree.filter { it.id == ZEN_TOOLBAR_ID }
    val folderId = destination.folderId
    if (folderId != null && hasFolder(toolbar, folderId)) return destination
    return BookmarkDestination(BookmarksSource.ZEN, ZEN_TOOLBAR_ID)
}

/**
 * The Bookmarks Toolbar root: always a place to save in, also while the tree
 * does not list it.
 */
internal const val ZEN_TOOLBAR_ID = "toolbar"

/** True when [tree] holds a folder with [folderId]. */
internal fun hasFolder(tree: List<BookmarkNode>?, folderId: String): Boolean {
    fun walk(nodes: List<BookmarkNode>): Boolean =
        nodes.any { (it.id == folderId && it.kind == BookmarkNodeKind.FOLDER) || walk(it.children) }
    return walk(tree.orEmpty())
}

/** The id of the folder that holds [id] in [tree], or null at the top level. */
internal fun zenParentOf(tree: List<BookmarkNode>, id: String): String? {
    fun walk(nodes: List<BookmarkNode>, parent: String?): String? {
        for (node in nodes) {
            if (node.id == id) return parent ?: ""
            walk(node.children, node.id)?.let { return it }
        }
        return null
    }
    return walk(tree, null)?.takeIf { it.isNotEmpty() }
}

/** The bookmark for [url] in [tree], its children included; null when absent. */
internal fun findBookmarkNode(tree: List<BookmarkNode>, url: String): BookmarkNode? {
    for (node in tree) {
        if (node.kind == BookmarkNodeKind.BOOKMARK && BookmarkUrl.same(node.url, url)) return node
        findBookmarkNode(node.children, url)?.let { return it }
    }
    return null
}
