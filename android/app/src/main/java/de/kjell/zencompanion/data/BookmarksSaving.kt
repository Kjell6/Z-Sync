package de.kjell.zencompanion.data

import android.content.Context
import de.kjell.zencompanion.sync.BookmarkSaveResult
import de.kjell.zencompanion.sync.BookmarksSyncService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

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

    private suspend fun saveWithoutNotifying(context: Context, url: String, title: String): BookmarkSaveResult {
        if (source(context) == BookmarksSource.ZEN) {
            if (AccountStore.isDemo(context)) return DemoCatalog.bookmarks.add(url, title)
            return BookmarksSyncService.add(context, url, title)
        }
        LocalBookmarks.start(context)
        if (LocalBookmarks.isBookmarked(url)) return BookmarkSaveResult.ALREADY_SAVED
        return if (LocalBookmarks.addBookmark(url, title) != null) {
            BookmarkSaveResult.SAVED
        } else {
            BookmarkSaveResult.ALREADY_SAVED
        }
    }

    /** Whether the active source already holds [url]. Zen uses the last fetched tree. */
    fun isBookmarked(context: Context, url: String): Boolean {
        if (source(context) == BookmarksSource.ZEN) {
            return BookmarksSyncService.isBookmarked(context, url)
        }
        LocalBookmarks.start(context)
        return LocalBookmarks.isBookmarked(url)
    }

    /** The source reads and writes actually use right now. */
    fun source(context: Context): BookmarksSource =
        BookmarksSource.effective(
            stored = BrowserSettings.getBookmarksSource(context),
            isSignedIn = AccountStore.isSignedIn(context),
            isDemo = AccountStore.isDemo(context),
        )
}
