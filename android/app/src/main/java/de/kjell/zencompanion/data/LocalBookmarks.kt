package de.kjell.zencompanion.data

import android.content.Context
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarkUrl
import de.kjell.zencompanion.util.moveOver
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** What a [BookmarkItem] is: an address, or a folder holding more items. */
enum class BookmarkKind(val storageValue: String) {
    BOOKMARK("bookmark"),
    FOLDER("folder"),
    ;

    companion object {
        fun fromStorage(value: String?): BookmarkKind? =
            entries.firstOrNull { it.storageValue == value }
    }
}

/**
 * One bookmark or folder in the app's own list. [parentId] is null at the top
 * level; the order within a parent is the array order in the file.
 */
data class BookmarkItem(
    val id: String,
    val kind: BookmarkKind,
    val title: String,
    /** The address of a bookmark; null for a folder. */
    val url: String? = null,
    val parentId: String? = null,
    val dateAdded: Long,
)

/**
 * The two bookmark sources: the app's own ("Custom", kept on the phone and
 * working signed out) and the account's Zen (Firefox Sync) bookmarks. Each
 * has its own switch in Settings and its own page in the pager.
 */
enum class BookmarksSource(val storageValue: String) {
    LOCAL("local"),
    ZEN("zen"),
    ;

    companion object {
        fun fromStorage(value: String?): BookmarksSource =
            entries.firstOrNull { it.storageValue == value } ?: LOCAL

        /**
         * Zen bookmarks need an account (demo mode carries the same data). A
         * switched-on Zen source is kept on sign-out and comes back on sign-in.
         */
        fun isEffective(source: BookmarksSource, enabled: Boolean, isSignedIn: Boolean, isDemo: Boolean): Boolean =
            when (source) {
                LOCAL -> enabled
                ZEN -> enabled && (isSignedIn || isDemo)
            }

        /** The sources switched on and usable now, Custom first. */
        fun effectiveSources(
            customEnabled: Boolean,
            zenEnabled: Boolean,
            isSignedIn: Boolean,
            isDemo: Boolean,
        ): List<BookmarksSource> = buildList {
            if (isEffective(LOCAL, customEnabled, isSignedIn, isDemo)) add(LOCAL)
            if (isEffective(ZEN, zenEnabled, isSignedIn, isDemo)) add(ZEN)
        }
    }
}

/**
 * The two source switches as stored. Before they existed one choice picked a
 * single source; a phone that never stored a switch keeps what it had: a
 * legacy `zen` turns Zen on and Custom off, anything else is Custom only.
 */
data class BookmarkSourceSwitches(val customEnabled: Boolean, val zenEnabled: Boolean) {
    companion object {
        fun resolve(storedCustom: Boolean?, storedZen: Boolean?, legacySource: String?): BookmarkSourceSwitches {
            val legacyZen = legacySource == BookmarksSource.ZEN.storageValue
            return BookmarkSourceSwitches(
                customEnabled = storedCustom ?: !legacyZen,
                zenEnabled = storedZen ?: legacyZen,
            )
        }
    }
}

/**
 * Where a bookmark is saved: a source plus a folder in it. A null [folderId]
 * is the Custom top level, or Zen's Mobile Bookmarks (`mobile` itself reads
 * as null). iOS: `BookmarkDestination` in `Shared/Data/LocalBookmarks.swift`.
 */
class BookmarkDestination(val source: BookmarksSource, folderId: String? = null) {
    val folderId: String? = folderId?.trim()?.takeUnless {
        it.isEmpty() || (source == BookmarksSource.ZEN && it == ZEN_MOBILE_ROOT)
    }

    /** `custom`, `custom:<id>`, `zen` or `zen:<id>`. */
    val storageValue: String
        get() {
            val prefix = if (source == BookmarksSource.LOCAL) "custom" else "zen"
            return folderId?.let { "$prefix:$it" } ?: prefix
        }

    /** The Zen parent id a write names: the folder, or `mobile` at the root. */
    val zenParentId: String get() = folderId ?: ZEN_MOBILE_ROOT

    override fun equals(other: Any?): Boolean =
        other is BookmarkDestination && other.source == source && other.folderId == folderId

    override fun hashCode(): Int = 31 * source.hashCode() + (folderId?.hashCode() ?: 0)

    override fun toString(): String = "BookmarkDestination($storageValue)"

    companion object {
        private const val ZEN_MOBILE_ROOT = "mobile"

        fun fromStorage(value: String?): BookmarkDestination? {
            if (value.isNullOrEmpty()) return null
            val head = value.substringBefore(':')
            val folder = value.substringAfter(':', missingDelimiterValue = "").takeIf { it.isNotEmpty() }
            return when (head) {
                "custom" -> BookmarkDestination(BookmarksSource.LOCAL, folder)
                "zen" -> BookmarkDestination(BookmarksSource.ZEN, folder)
                else -> null
            }
        }
    }
}

/**
 * The app's own bookmarks, in one JSON file: `{"version":1,"items":[...]}`.
 * Pure and file-injectable so unit tests need no Android Context.
 *
 * Every mutation re-reads the file first (the share target may have written
 * meanwhile), then writes through a temp file that is moved over the real
 * one. A missing or unreadable file is an empty list, never a crash.
 *
 * iOS port: `LocalBookmarksStore` in `Shared/Data/LocalBookmarks.swift`.
 */
class LocalBookmarksFile(private val file: File) {
    fun items(): List<BookmarkItem> = read()

    fun children(parentId: String?): List<BookmarkItem> =
        read().filter { it.parentId == parentId }

    fun bookmarkForUrl(url: String): BookmarkItem? {
        val key = url.trim()
        return read().firstOrNull { it.kind == BookmarkKind.BOOKMARK && BookmarkUrl.same(it.url, key) }
    }

    fun isBookmarked(url: String): Boolean = bookmarkForUrl(url) != null

    /**
     * Adds a bookmark to the end of [parentId]; the same address (after
     * trimming) anywhere in the list returns the existing item instead.
     */
    fun addBookmark(url: String, title: String, parentId: String? = null): BookmarkItem {
        val key = url.trim()
        val current = read()
        current.firstOrNull { it.kind == BookmarkKind.BOOKMARK && BookmarkUrl.same(it.url, key) }
            ?.let { return it }
        val item = BookmarkItem(
            id = UUID.randomUUID().toString(),
            kind = BookmarkKind.BOOKMARK,
            title = title.trim().ifEmpty { bookmarkHost(key) },
            url = key,
            parentId = folderOrTop(current, parentId),
            dateAdded = System.currentTimeMillis(),
        )
        write(current + item)
        return item
    }

    fun addFolder(title: String, parentId: String? = null): BookmarkItem {
        val current = read()
        val item = BookmarkItem(
            id = UUID.randomUUID().toString(),
            kind = BookmarkKind.FOLDER,
            title = title.trim(),
            parentId = folderOrTop(current, parentId),
            dateAdded = System.currentTimeMillis(),
        )
        write(current + item)
        return item
    }

    fun rename(id: String, title: String): Boolean {
        val current = read()
        if (current.none { it.id == id }) return false
        write(current.map { if (it.id == id) it.copy(title = title.trim()) else it })
        return true
    }

    /**
     * Moves [id] into [toParent] (null = top level) at [index]: its position
     * among that parent's entries once it is out of them (null, or past the
     * end, is the end). A folder cannot move into itself or into one of its
     * own descendants, and a parent that does not exist is refused.
     */
    fun move(id: String, toParent: String?, index: Int? = null): Boolean {
        val current = read()
        val item = current.firstOrNull { it.id == id } ?: return false
        val byId = current.associateBy { it.id }
        if (toParent != null) {
            val parent = byId[toParent] ?: return false
            if (parent.kind != BookmarkKind.FOLDER) return false
            if (toParent == id || isDescendant(byId, ancestor = id, candidate = toParent)) return false
        }
        val rest = current.filterNot { it.id == id }.toMutableList()
        val moved = item.copy(parentId = toParent)
        // Order inside a parent is array order: the entry lands right before
        // the sibling that will follow it, or after everything else.
        val siblings = rest.indices.filter { rest[it].parentId == toParent }
        val position = index?.coerceAtLeast(0) ?: siblings.size
        if (position < siblings.size) rest.add(siblings[position], moved) else rest.add(moved)
        if (rest == current) return true
        write(rest)
        return true
    }

    /** Deletes [id]; a folder takes every descendant with it. */
    fun delete(id: String): Boolean {
        val current = read()
        if (current.none { it.id == id }) return false
        val doomed = mutableSetOf(id)
        var added = true
        while (added) {
            added = false
            current.forEach { item ->
                val parentId = item.parentId
                if (parentId != null && parentId in doomed && doomed.add(item.id)) added = true
            }
        }
        write(current.filterNot { it.id in doomed })
        return true
    }

    private fun folderOrTop(items: List<BookmarkItem>, parentId: String?): String? =
        parentId?.takeIf { id -> items.any { it.id == id && it.kind == BookmarkKind.FOLDER } }

    private fun isDescendant(byId: Map<String, BookmarkItem>, ancestor: String, candidate: String): Boolean {
        val seen = mutableSetOf<String>()
        var current = byId[candidate]?.parentId
        while (current != null && seen.add(current)) {
            if (current == ancestor) return true
            current = byId[current]?.parentId
        }
        return false
    }

    private fun read(): List<BookmarkItem> {
        if (!file.exists()) return emptyList()
        val text = runCatching { file.readText() }.getOrNull()
        if (text.isNullOrBlank()) return emptyList()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val array = root.optJSONArray("items") ?: return emptyList()

        val items = ArrayList<BookmarkItem>(array.length())
        val seen = mutableSetOf<String>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)?.let(::decodeItem) ?: continue
            if (seen.add(item.id)) items += item
        }
        return sanitized(items)
    }

    private fun decodeItem(obj: JSONObject): BookmarkItem? {
        val id = obj.optString("id").takeIf { it.isNotEmpty() } ?: return null
        val kind = BookmarkKind.fromStorage(obj.optString("kind")) ?: return null
        val url = obj.optString("url").takeIf { it.isNotEmpty() }
        // A bookmark without an address would be a row that opens nothing.
        if (kind == BookmarkKind.BOOKMARK && url == null) return null
        return BookmarkItem(
            id = id,
            kind = kind,
            title = obj.optString("title"),
            url = if (kind == BookmarkKind.BOOKMARK) url else null,
            parentId = obj.optString("parentId").takeIf { it.isNotEmpty() },
            dateAdded = obj.optLong("dateAdded", 0L),
        )
    }

    /** Parents that are missing, not folders, or cycle back are cut to the top level. */
    private fun sanitized(items: List<BookmarkItem>): List<BookmarkItem> {
        val byId = items.associateBy { it.id }
        return items.map { item ->
            val parentId = item.parentId
            val parent = parentId?.let(byId::get)
            val broken = parent == null ||
                parent.kind != BookmarkKind.FOLDER ||
                parent.id == item.id ||
                isDescendant(byId, ancestor = item.id, candidate = item.id)
            if (broken) item.copy(parentId = null) else item
        }
    }

    /**
     * Replaces the file with [items]. A failed write throws: the caller must
     * never report a bookmark that is not on disk as saved.
     */
    private fun write(items: List<BookmarkItem>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        try {
            temp.writeText(encode(items))
            if (!temp.moveOver(file)) throw IOException("could not replace ${file.name}")
        } finally {
            temp.delete()
        }
    }

    private fun encode(items: List<BookmarkItem>): String =
        JSONObject()
            .put("version", VERSION)
            .put(
                "items",
                JSONArray().apply {
                    items.forEach { item ->
                        put(
                            JSONObject().apply {
                                put("id", item.id)
                                put("kind", item.kind.storageValue)
                                put("title", item.title)
                                item.url?.let { put("url", it) }
                                item.parentId?.let { put("parentId", it) }
                                put("dateAdded", item.dateAdded)
                            },
                        )
                    }
                },
            )
            .toString()

    private companion object {
        const val VERSION = 1
    }
}

/**
 * The app's bookmarks as a single [StateFlow] for the UI: a thin Context-aware
 * wrapper around [LocalBookmarksFile] that keeps the flow in step after every
 * change.
 */
object LocalBookmarks {
    private const val FILE = "bookmarks.json"

    private val lock = Any()
    private var store: LocalBookmarksFile? = null

    private val _items = MutableStateFlow<List<BookmarkItem>>(emptyList())
    val items: StateFlow<List<BookmarkItem>> = _items.asStateFlow()

    /** Loads the file from disk; call once at app start. */
    fun start(context: Context) {
        synchronized(lock) {
            val loaded = LocalBookmarksFile(File(context.filesDir, FILE))
            store = loaded
            _items.value = loaded.items()
        }
    }

    fun children(parentId: String?): List<BookmarkItem> =
        items.value.filter { it.parentId == parentId }

    fun bookmarkForUrl(url: String): BookmarkItem? = store?.bookmarkForUrl(url)

    fun isBookmarked(url: String): Boolean = bookmarkForUrl(url) != null

    fun addBookmark(url: String, title: String, parentId: String? = null): BookmarkItem? =
        synchronized(lock) {
            val current = store ?: return null
            current.addBookmark(url, title, parentId).also { _items.value = current.items() }
        }

    fun addFolder(title: String, parentId: String? = null): BookmarkItem? =
        synchronized(lock) {
            val current = store ?: return null
            current.addFolder(title, parentId).also { _items.value = current.items() }
        }

    fun rename(id: String, title: String): Boolean =
        synchronized(lock) {
            val current = store ?: return false
            current.rename(id, title).also { if (it) _items.value = current.items() }
        }

    fun move(id: String, toParent: String?, index: Int? = null): Boolean =
        synchronized(lock) {
            val current = store ?: return false
            current.move(id, toParent, index).also { if (it) _items.value = current.items() }
        }

    fun delete(id: String): Boolean =
        synchronized(lock) {
            val current = store ?: return false
            current.delete(id).also { if (it) _items.value = current.items() }
        }
}

/**
 * The app's own list as a tree, in saved order: the same shape the Zen source
 * builds, so the page and the destination menu draw both alike.
 */
internal fun localBookmarkTree(items: List<BookmarkItem>): List<BookmarkNode> {
    val byParent = items.groupBy { it.parentId }
    fun nodes(parentId: String?, visited: Set<String>): List<BookmarkNode> =
        byParent[parentId].orEmpty().mapNotNull { item ->
            if (item.id in visited) return@mapNotNull null
            BookmarkNode(
                id = item.id,
                kind = if (item.kind == BookmarkKind.FOLDER) BookmarkNodeKind.FOLDER else BookmarkNodeKind.BOOKMARK,
                title = item.title,
                url = item.url,
                children = if (item.kind == BookmarkKind.FOLDER) nodes(item.id, visited + item.id) else emptyList(),
            )
        }
    return nodes(null, emptySet())
}

/** The host of [url], for a bookmark saved without a title. */
internal fun bookmarkHost(url: String): String {
    val trimmed = url.trim()
    runCatching { URI(trimmed).host }.getOrNull()
        ?.takeIf { it.isNotEmpty() }
        ?.let { return it }
    return trimmed
        .substringAfter("://", trimmed)
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .substringAfter('@')
        .substringBefore(':')
        .takeIf { it.isNotEmpty() }
        ?: trimmed
}
