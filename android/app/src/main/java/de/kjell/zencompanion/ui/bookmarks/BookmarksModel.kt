package de.kjell.zencompanion.ui.bookmarks

import de.kjell.zencompanion.data.BookmarkItem
import de.kjell.zencompanion.data.BookmarkKind
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind

/** What one row in the bookmarks list is. */
internal enum class BookmarkRowKind {
    BOOKMARK,
    FOLDER,
    SEPARATOR,
}

/**
 * One row of the bookmarks list, from either source: the app's own file or the
 * Zen tree. Pure data, so the page renders both alike.
 */
internal data class BookmarkRow(
    val id: String,
    val kind: BookmarkRowKind,
    val title: String,
    /** The address of a bookmark; null for folders and separators. */
    val url: String? = null,
)

/** One open folder in the header trail, root first. */
internal data class BookmarkCrumb(val id: String, val title: String)

/** A folder a bookmark can move into; a null [id] is the top level. */
internal data class BookmarkFolderEntry(val id: String?, val name: String, val depth: Int)

/**
 * The bookmarks list as plain functions: which rows sit in a folder, the trail
 * of open folders, and the move destinations. Shared by both sources so the
 * page and the state holder stay free of tree walking.
 */
internal object BookmarksModel {
    // MARK: - The app's own bookmarks

    fun rows(items: List<BookmarkItem>, folderId: String?): List<BookmarkRow> =
        items.filter { it.parentId == folderId }.map { item ->
            BookmarkRow(
                id = item.id,
                kind = if (item.kind == BookmarkKind.FOLDER) {
                    BookmarkRowKind.FOLDER
                } else {
                    BookmarkRowKind.BOOKMARK
                },
                title = item.title,
                url = item.url,
            )
        }

    /** The trail to [folderId], root first. A dangling id is cut short. */
    fun path(items: List<BookmarkItem>, folderId: String?): List<BookmarkCrumb> {
        if (folderId == null) return emptyList()
        val byId = items.associateBy { it.id }
        val trail = ArrayDeque<BookmarkCrumb>()
        val seen = mutableSetOf<String>()
        var current = byId[folderId]
        while (current != null && seen.add(current.id)) {
            trail.addFirst(BookmarkCrumb(current.id, current.title))
            current = current.parentId?.let(byId::get)
        }
        return trail.toList()
    }

    /** [id] and every folder below it. */
    fun subtreeIds(items: List<BookmarkItem>, id: String): Set<String> {
        val doomed = mutableSetOf(id)
        var added = true
        while (added) {
            added = false
            items.forEach { item ->
                val parentId = item.parentId
                if (parentId != null && parentId in doomed && doomed.add(item.id)) added = true
            }
        }
        return doomed
    }

    /**
     * Every folder, depth first, with the top-level entry first. Folders in
     * [excludeSubtreeOf] are left out: moving into them (or into the item
     * itself) would build a cycle.
     */
    fun folderEntries(
        items: List<BookmarkItem>,
        excludeSubtreeOf: String? = null,
        topLevelName: String,
    ): List<BookmarkFolderEntry> {
        val excluded = excludeSubtreeOf?.let { subtreeIds(items, it) }.orEmpty()
        val foldersByParent = items
            .filter { it.kind == BookmarkKind.FOLDER }
            .groupBy { it.parentId }
        val out = mutableListOf(BookmarkFolderEntry(id = null, name = topLevelName, depth = 0))
        val visited = mutableSetOf<String>()

        fun walk(parentId: String?, depth: Int) {
            for (folder in foldersByParent[parentId].orEmpty()) {
                if (!visited.add(folder.id) || folder.id in excluded) continue
                out.add(BookmarkFolderEntry(folder.id, folder.title, depth))
                walk(folder.id, depth + 1)
            }
        }
        walk(null, 1)
        return out
    }

    // MARK: - The Zen tree

    fun zenFolder(nodes: List<BookmarkNode>, id: String): BookmarkNode? {
        for (node in nodes) {
            if (node.id == id) return node
            zenFolder(node.children, id)?.let { return it }
        }
        return null
    }

    fun zenRows(nodes: List<BookmarkNode>, folderId: String?): List<BookmarkRow> {
        val children = if (folderId == null) nodes else zenFolder(nodes, folderId)?.children.orEmpty()
        return children.mapNotNull { node ->
            when (node.kind) {
                BookmarkNodeKind.FOLDER ->
                    BookmarkRow(node.id, BookmarkRowKind.FOLDER, node.title)
                BookmarkNodeKind.BOOKMARK ->
                    BookmarkRow(node.id, BookmarkRowKind.BOOKMARK, node.title, node.url)
                BookmarkNodeKind.SEPARATOR ->
                    BookmarkRow(node.id, BookmarkRowKind.SEPARATOR, "")
            }
        }
    }

    /** The trail to [folderId] in the Zen tree, root first. */
    fun zenPath(nodes: List<BookmarkNode>, folderId: String?): List<BookmarkCrumb> {
        val target = folderId ?: return emptyList()
        val trail = mutableListOf<BookmarkCrumb>()

        fun walk(list: List<BookmarkNode>): Boolean {
            for (node in list) {
                if (node.id == target) {
                    trail.add(BookmarkCrumb(node.id, node.title))
                    return true
                }
                if (walk(node.children)) {
                    trail.add(0, BookmarkCrumb(node.id, node.title))
                    return true
                }
            }
            return false
        }
        walk(nodes)
        return trail
    }

    /** The folder one level above [folderId], or null at the top level. */
    fun parentOf(path: List<BookmarkCrumb>): String? = path.dropLast(1).lastOrNull()?.id
}
