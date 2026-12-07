package de.kjell.zencompanion.data

import android.content.Context
import de.kjell.zencompanion.sync.BookmarkDeleteResult
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarkSaveResult
import de.kjell.zencompanion.sync.BookmarksSyncService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

/**
 * One entry point for "save this link as a bookmark": it goes to the source
 * the user chose, with [BookmarksSource.effective] falling back to the app's
 * own list while signed out. No UI; the mini-browser and share sheet call it.
 */
object BookmarksSaving {
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /** Emits after any bookmark write in this process (either source). */
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    fun notifyChanged() {
        _changes.tryEmit(Unit)
    }

    suspend fun save(context: Context, url: String, title: String): BookmarkSaveResult =
        saveWithoutNotifying(context, url, title).also {
            if (it == BookmarkSaveResult.SAVED) notifyChanged()
        }

    private suspend fun saveWithoutNotifying(context: Context, url: String, title: String): BookmarkSaveResult =
        // The app's own list is a file read, a JSON parse and a temp-file
        // write: every caller (the share sheet included) may sit on Main, so
        // the store's work always runs on IO. Zen wraps its own network work.
        withContext(Dispatchers.IO) {
            if (source(context) == BookmarksSource.ZEN) {
                if (AccountStore.isDemo(context)) return@withContext DemoCatalog.bookmarks.add(url, title)
                return@withContext BookmarksSyncService.add(context, url, title)
            }
            LocalBookmarks.start(context)
            if (LocalBookmarks.isBookmarked(url)) return@withContext BookmarkSaveResult.ALREADY_SAVED
            // A failed file write throws out of the store: the caller must not
            // report "saved" for a bookmark that is not on disk.
            val added = LocalBookmarks.addBookmark(url, title)
                ?: throw IllegalStateException("local bookmarks are not loaded")
            BookmarkSaveResult.SAVED
        }

    /** Whether the active source already holds [url]. Zen uses the last fetched tree. */
    fun isBookmarked(context: Context, url: String): Boolean {
        if (source(context) == BookmarksSource.ZEN) {
            return BookmarksSyncService.isBookmarked(context, url)
        }
        LocalBookmarks.start(context)
        return LocalBookmarks.isBookmarked(url)
    }

    /**
     * Removes [url] from the active source; false when it held no such
     * bookmark. Zen can throw (a read-only account, the network), like [save].
     */
    suspend fun remove(context: Context, url: String): Boolean =
        removeWithoutNotifying(context, url).also {
            if (it) notifyChanged()
        }

    /**
     * Re-reads the active source after a write. The Zen tree lives in a cache
     * that a write does not touch, so the next read is what brings the new
     * bookmark into it. False when a Zen fetch failed: the cache then still
     * holds the state from before the write.
     */
    suspend fun refresh(context: Context): Boolean {
        if (source(context) == BookmarksSource.ZEN) {
            return runCatching { BookmarksSyncService.fetchTree(context) }.isSuccess
        }
        return withContext(Dispatchers.IO) {
            runCatching { LocalBookmarks.start(context) }.isSuccess
        }
    }

    private suspend fun removeWithoutNotifying(context: Context, url: String): Boolean =
        // Same reason as [saveWithoutNotifying]: the local store is a file.
        withContext(Dispatchers.IO) {
            if (source(context) == BookmarksSource.ZEN) {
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
                // caller must not report a removal for it.
                return@withContext BookmarksSyncService.delete(
                    context,
                    node.id,
                    expectedBmkUri = url,
                ) == BookmarkDeleteResult.DELETED
            }
            LocalBookmarks.start(context)
            val item = LocalBookmarks.bookmarkForUrl(url) ?: return@withContext false
            LocalBookmarks.delete(item.id)
        }

    /** The source reads and writes actually use right now. */
    fun source(context: Context): BookmarksSource =
        BookmarksSource.effective(
            stored = BrowserSettings.getBookmarksSource(context),
            isSignedIn = AccountStore.isSignedIn(context),
            isDemo = AccountStore.isDemo(context),
        )
}

/** The bookmark for [url] in [tree], its children included; null when absent. */
internal fun findBookmarkNode(tree: List<BookmarkNode>, url: String): BookmarkNode? {
    for (node in tree) {
        if (node.kind == BookmarkNodeKind.BOOKMARK && node.url == url) return node
        findBookmarkNode(node.children, url)?.let { return it }
    }
    return null
}
