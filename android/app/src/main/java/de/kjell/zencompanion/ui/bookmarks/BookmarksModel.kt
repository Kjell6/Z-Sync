package de.kjell.zencompanion.ui.bookmarks

import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.sync.BookmarkMovePlacement
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import java.net.URI

/** What one row in the bookmarks list is. */
internal enum class BookmarkRowKind {
    BOOKMARK,
    FOLDER,
    SEPARATOR,
}

/**
 * One edge of the rounded group an expanded folder draws around its
 * children: whether this row opens it (round top) or closes it (round bottom).
 */
internal data class BookmarkGroupEdge(val top: Boolean, val bottom: Boolean)

/** A row's identity in the list: the id of the bookmark, folder or separator. */
internal data class BookmarkRowKey(val id: String) {
    /**
     * The key handed to `LazyColumn`: a plain [String], because the lazy list
     * stores each item's key in saveable state and a Bundle cannot carry the
     * typed value (it would throw on the first row). The typed key above stays
     * the drag identity and the bounds-map key.
     */
    val listKey: String
        get() = "n:$id"
}

/**
 * One visible row of the bookmarks list: the tree flattened with every
 * expanded folder's children right under it. Pure data, so the page renders
 * both sources alike and the drop logic stays testable.
 */
internal data class BookmarkRow(
    val id: String,
    /** The row's identity in the list. */
    val key: BookmarkRowKey = BookmarkRowKey(id),
    val kind: BookmarkRowKind,
    val title: String,
    /** The address of a bookmark; null otherwise. */
    val url: String? = null,
    /** The folder holding it; null at the top level. */
    val parentId: String? = null,
    /** The tree appends it under `unfiled` as an orphan: no writable sibling slot. */
    val isAppended: Boolean = false,
    /** How many expanded folders it sits in. */
    val depth: Int = 0,
    /** Its position among its parent's children. */
    val indexInParent: Int = 0,
    val expanded: Boolean = false,
    /** A Zen root (toolbar, menu, mobile, unfiled): never renamed, moved or deleted. */
    val isRoot: Boolean = false,
    /**
     * One edge per card the row sits on, outermost first: [depth] entries,
     * plus its own card while it is an open folder.
     */
    val groups: List<BookmarkGroupEdge> = emptyList(),
    /** A hairline under the row: the next row is a sibling in the same list. */
    val showsSeparator: Boolean = false,
)

/** A folder a row can move into; a null [id] is the Custom top level. */
internal data class BookmarkFolderEntry(val id: String?, val name: String, val depth: Int)

/** Where a drop lands relative to the row under the finger. */
internal enum class BookmarkDropZone { BEFORE, INTO, AFTER }

/** A drop's result: the new parent (null: top level) and the index in it (null: the end). */
internal data class BookmarkDropPlacement(
    val parentId: String?,
    val index: Int?,
    /**
     * The sibling relation the same drop means. The Zen planner gets this
     * instead of [index]: a position read off the page does not survive a
     * fresh read whose order changed, while "after this row" does (SPEC §7.6
     * rule 10). The move-to dialog's moves stay [BookmarkMovePlacement.End].
     */
    val anchor: BookmarkMovePlacement = BookmarkMovePlacement.End,
)

/**
 * What a bookmarks page shows at its top level. Zen's roots are not shown as
 * they are synced: the Bookmarks Toolbar's contents sit right on the page,
 * never in a folder of their own, and the other roots follow as folders when
 * they hold something of the user's. Custom has no roots and shows its tree.
 *
 * iOS: `BookmarksLayout` in `Bookmarks/BookmarksModel.swift`.
 */
internal data class BookmarksLayout(
    /** The rows right on the page, children of [parentId]. */
    val entries: List<BookmarkNode>,
    /**
     * The root the top level stands for: moves and drops there land in it.
     * Null for Custom, and for a Zen tree with no toolbar and several roots.
     */
    val parentId: String?,
    /** The other roots, shown as folders under [entries]. */
    val folders: List<BookmarkNode>,
) {
    companion object {
        const val TOOLBAR_ID = "toolbar"
        private const val MENU_ID = "menu"

        fun of(tree: List<BookmarkNode>, toolbarOnly: Boolean): BookmarksLayout {
            if (tree.none { it.isRoot }) return BookmarksLayout(tree, null, emptyList())
            val toolbar = toolbar(tree)
            val others = tree.filter {
                it.id != TOOLBAR_ID && it.children.isNotEmpty() && !holdsOnlyFirefoxDefaults(it)
            }
            return when {
                // A tree without the toolbar is one whose toolbar is empty.
                toolbarOnly -> BookmarksLayout(toolbar?.children.orEmpty(), TOOLBAR_ID, emptyList())
                // A single folder on an otherwise empty page: show what it holds.
                toolbar?.children.isNullOrEmpty() && others.size == 1 ->
                    BookmarksLayout(others[0].children, others[0].id, emptyList())
                else -> BookmarksLayout(toolbar?.children.orEmpty(), toolbar?.id, others)
            }
        }

        fun toolbar(tree: List<BookmarkNode>): BookmarkNode? =
            tree.firstOrNull { it.id == TOOLBAR_ID && it.isRoot }

        /**
         * Whether the Bookmarks Menu holds nothing but the folder of links
         * every new Firefox profile starts with. Any change to that folder, a
         * link added or removed, makes it the user's own, like anything else in
         * the menu.
         */
        fun holdsOnlyFirefoxDefaults(root: BookmarkNode): Boolean =
            root.id == MENU_ID && root.children.all { child ->
                when (child.kind) {
                    BookmarkNodeKind.SEPARATOR -> true
                    BookmarkNodeKind.BOOKMARK -> false
                    BookmarkNodeKind.FOLDER -> {
                        val links = child.children.map {
                            if (it.kind == BookmarkNodeKind.BOOKMARK) firefoxLink(it.url) else null
                        }
                        val known = links.filterNotNull().toSet()
                        known.size == links.size && known in firefoxDefaults
                    }
                }
            }

        private val nightlyDefaults = setOf(
            "about:crashes",
            "blog.nightly.mozilla.org",
            "bugzilla.mozilla.org",
            "developer.mozilla.org",
            "addons.mozilla.org/firefox/addon/nightly-tester-tools",
            "planet.mozilla.org",
        )

        /**
         * The folders in Firefox's `default-bookmarks.html`: release, and
         * Nightly with and without the link it also had in the toolbar.
         * Addresses are without scheme, query and trailing slash.
         */
        private val firefoxDefaults = listOf(
            setOf(
                "support.mozilla.org/products/firefox",
                "support.mozilla.org/kb/customize-firefox-controls-buttons-and-toolbars",
                "www.mozilla.org/contribute",
                "www.mozilla.org/about",
            ),
            nightlyDefaults,
            nightlyDefaults + "www.mozilla.org/contribute",
        )
        private val locale = Regex("[a-z]{2,3}(-[A-Za-z]{2,4})?")

        /** [url] as [firefoxDefaults] spells it, or null when it is none of them. */
        private fun firefoxLink(url: String?): String? {
            if (url == null || url == "about:crashes") return url
            val parts = runCatching { URI(url) }.getOrNull() ?: return null
            val host = parts.host?.lowercase() ?: return null
            val path = parts.path.orEmpty().split("/").filter { it.isNotEmpty() }
            // Older profiles carry the language: /en-US/about/.
            val hasLanguage = path.firstOrNull()?.matches(locale) == true
            return listOf(path, if (hasLanguage) path.drop(1) else path)
                .map { (listOf(host) + it).joinToString("/") }
                .firstOrNull { link -> firefoxDefaults.any { link in it } }
        }
    }
}

/**
 * The bookmarks list as plain functions: the visible rows, the edit rules
 * per source, the move destinations and the drop placement. Shared by both
 * sources so the page and the state holder stay free of tree walking.
 */
internal object BookmarksModel {
    /**
     * The rows on screen: [tree] with every folder in [expanded] opened inline.
     * What the top level holds is [BookmarksLayout]'s; its rows name the root
     * they come from as their parent, so a move or drop lands in it.
     */
    fun rows(tree: List<BookmarkNode>, expanded: Set<String>, toolbarOnly: Boolean = false): List<BookmarkRow> {
        val out = mutableListOf<BookmarkRow>()
        val visited = mutableSetOf<String>()

        fun walk(nodes: List<BookmarkNode>, parentId: String?, depth: Int) {
            nodes.forEachIndexed { index, node ->
                if (!visited.add(node.id)) return@forEachIndexed
                val isFolder = node.kind == BookmarkNodeKind.FOLDER
                val open = isFolder && node.id in expanded
                out += BookmarkRow(
                    id = node.id,
                    kind = when (node.kind) {
                        BookmarkNodeKind.FOLDER -> BookmarkRowKind.FOLDER
                        BookmarkNodeKind.BOOKMARK -> BookmarkRowKind.BOOKMARK
                        BookmarkNodeKind.SEPARATOR -> BookmarkRowKind.SEPARATOR
                    },
                    title = node.title,
                    url = node.url,
                    parentId = parentId,
                    isAppended = node.isAppended,
                    depth = depth,
                    indexInParent = index,
                    expanded = open,
                    isRoot = node.isRoot,
                )
                if (open) {
                    walk(node.children, node.id, depth + 1)
                }
            }
        }
        val layout = BookmarksLayout.of(tree, toolbarOnly)
        walk(layout.entries, layout.parentId, 0)
        walk(layout.folders, null, 0)

        // Each expanded folder's card holds its own row and the run of deeper
        // rows after it, so the folder sits on the card it opens.
        val edges = out.map { MutableList<BookmarkGroupEdge?>(it.depth + if (it.expanded) 1 else 0) { null } }
        out.forEachIndexed { start, row ->
            if (!row.expanded) return@forEachIndexed
            var end = start
            while (end + 1 < out.size && out[end + 1].depth > row.depth) end++
            for (inside in start..end) {
                edges[inside][row.depth] = BookmarkGroupEdge(top = inside == start, bottom = inside == end)
            }
        }
        return out.mapIndexed { index, row ->
            val next = out.getOrNull(index + 1)
            row.copy(
                groups = edges[index].map { it ?: BookmarkGroupEdge(top = false, bottom = false) },
                // No line right above an open folder's card.
                showsSeparator = next != null && next.depth == row.depth && !next.expanded,
            )
        }
    }

    // MARK: - Edit rules

    /** Custom rows rename freely; Zen renames bookmarks only. */
    fun canRename(source: BookmarksSource, row: BookmarkRow): Boolean = when (source) {
        BookmarksSource.LOCAL -> row.kind == BookmarkRowKind.BOOKMARK || row.kind == BookmarkRowKind.FOLDER
        BookmarksSource.ZEN -> row.kind == BookmarkRowKind.BOOKMARK
    }

    /** Custom rows delete freely; Zen deletes bookmarks and separators (SPEC §7.6 rule 6). */
    fun canDelete(source: BookmarksSource, row: BookmarkRow): Boolean = when (source) {
        BookmarksSource.LOCAL -> row.kind == BookmarkRowKind.BOOKMARK || row.kind == BookmarkRowKind.FOLDER
        BookmarksSource.ZEN -> row.kind == BookmarkRowKind.BOOKMARK || row.kind == BookmarkRowKind.SEPARATOR
    }

    /** Everything but a Zen root moves (SPEC §7.6 rule 10). */
    fun canMove(source: BookmarksSource, row: BookmarkRow): Boolean = when (row.kind) {
        BookmarkRowKind.SEPARATOR -> source == BookmarksSource.ZEN
        BookmarkRowKind.BOOKMARK, BookmarkRowKind.FOLDER -> !(source == BookmarksSource.ZEN && row.isRoot)
    }

    // MARK: - Tree helpers

    fun node(tree: List<BookmarkNode>, id: String): BookmarkNode? {
        for (node in tree) {
            if (node.id == id) return node
            node(node.children, id)?.let { return it }
        }
        return null
    }

    /** [id] and every id below it. */
    fun subtreeIds(tree: List<BookmarkNode>, id: String): Set<String> {
        val root = node(tree, id) ?: return setOf(id)
        val out = mutableSetOf<String>()
        fun walk(node: BookmarkNode) {
            if (!out.add(node.id)) return
            node.children.forEach(::walk)
        }
        walk(root)
        return out
    }

    /** The id of the folder that holds [id], or null at the top level. */
    fun parentOf(tree: List<BookmarkNode>, id: String): String? {
        fun walk(nodes: List<BookmarkNode>, parent: String?): Pair<Boolean, String?> {
            for (node in nodes) {
                if (node.id == id) return true to parent
                val found = walk(node.children, node.id)
                if (found.first) return found
            }
            return false to null
        }
        return walk(tree, null).second
    }

    /**
     * [tree] with [id] moved into [parentId] (null: top level) at [index]
     * (its position once it is out of the list; null: the end). The page
     * shows a move at once with this while the write runs.
     */
    fun moved(tree: List<BookmarkNode>, id: String, parentId: String?, index: Int?): List<BookmarkNode> {
        val target = node(tree, id) ?: return tree
        if (parentId != null && parentId in subtreeIds(tree, id)) return tree
        fun remove(nodes: List<BookmarkNode>): List<BookmarkNode> =
            nodes.filterNot { it.id == id }.map { it.copy(children = remove(it.children)) }
        fun insertInto(list: List<BookmarkNode>): List<BookmarkNode> {
            val children = list.toMutableList()
            children.add((index ?: children.size).coerceIn(0, children.size), target)
            return children
        }
        val without = remove(tree)
        if (parentId == null) return insertInto(without)
        fun walk(nodes: List<BookmarkNode>): List<BookmarkNode> = nodes.map { node ->
            if (node.id == parentId) node.copy(children = insertInto(node.children)) else node.copy(children = walk(node.children))
        }
        return walk(without)
    }

    /**
     * Where a row may move from the menu: Custom offers its top level and
     * every folder; Zen every root and folder (its top level holds only
     * roots). With [toolbarOnly] a Zen page offers only the Bookmarks Toolbar
     * root, as its top level, and the folders below it. The moving folder and
     * everything below it are left out.
     */
    fun moveDestinations(
        tree: List<BookmarkNode>,
        source: BookmarksSource,
        movingId: String,
        topLevelName: String,
        folderFallback: String,
        toolbarOnly: Boolean = false,
    ): List<BookmarkFolderEntry> {
        val excluded = subtreeIds(tree, movingId)
        val out = mutableListOf<BookmarkFolderEntry>()
        if (source == BookmarksSource.LOCAL) out += BookmarkFolderEntry(null, topLevelName, 0)
        val base = if (source == BookmarksSource.LOCAL) 1 else 0
        val visited = mutableSetOf<String>()
        fun walk(nodes: List<BookmarkNode>, depth: Int) {
            for (node in nodes) {
                if (node.kind != BookmarkNodeKind.FOLDER || node.id in excluded || !visited.add(node.id)) continue
                // No record backs the synthetic `unfiled` (SPEC §7.6 tree rule 3).
                if (node.isSynthetic) {
                    walk(node.children, depth)
                    continue
                }
                out += BookmarkFolderEntry(node.id, node.title.trim().ifEmpty { folderFallback }, depth)
                walk(node.children, depth + 1)
            }
        }
        val hidesOtherRoots = source == BookmarksSource.ZEN && toolbarOnly
        walk(if (hidesOtherRoots) tree.filter { it.id == BookmarksLayout.TOOLBAR_ID } else tree, base)
        return out
    }

    // MARK: - Drag and drop

    /**
     * Where dropping [draggedId] on [target] in [zone] puts it, or null when
     * that drop is not allowed: into itself or below itself, or anywhere at
     * Zen's top level (it holds only the roots). The index is the position among the new parent's children
     * once the dragged row is out of them.
     */
    fun dropPlacement(
        rows: List<BookmarkRow>,
        tree: List<BookmarkNode>,
        source: BookmarksSource,
        draggedKey: BookmarkRowKey,
        target: BookmarkRow,
        zone: BookmarkDropZone,
    ): BookmarkDropPlacement? {
        val dragged = rows.firstOrNull { it.key == draggedKey } ?: return null
        if (!canMove(source, dragged)) return null
        val excluded = subtreeIds(tree, dragged.id)
        if (target.id in excluded) return null

        val placement = when {
            target.kind == BookmarkRowKind.FOLDER && zone == BookmarkDropZone.INTO ->
                BookmarkDropPlacement(target.id, null, BookmarkMovePlacement.End)
            // Below an open folder is its first child's slot. That is the
            // first slot itself, not the page's first child: the fresh read's
            // first child may differ, and one the tree only appends under
            // `unfiled` is not a writable anchor (SPEC §7.6 rule 10).
            target.kind == BookmarkRowKind.FOLDER && target.expanded && zone == BookmarkDropZone.AFTER -> {
                BookmarkDropPlacement(target.id, 0, BookmarkMovePlacement.Start)
            }
            else -> {
                // A row the tree only appends under `unfiled` has no child
                // edge (SPEC §7.6 tree rule 2): a sibling slot next to it
                // would rewrite a record the move does not own.
                if (target.isAppended) return null
                val siblings = siblingIds(tree, target.parentId).filter { it != dragged.id }
                val position = siblings.indexOf(target.id).takeIf { it >= 0 } ?: return null
                BookmarkDropPlacement(
                    target.parentId,
                    if (zone == BookmarkDropZone.AFTER) position + 1 else position,
                    if (zone == BookmarkDropZone.AFTER) {
                        BookmarkMovePlacement.After(target.id)
                    } else {
                        BookmarkMovePlacement.Before(target.id)
                    },
                )
            }
        }
        if (placement.parentId != null && placement.parentId in excluded) return null
        if (source == BookmarksSource.ZEN) {
            if (placement.parentId == null) return null
            // No record backs the synthetic `unfiled`: nothing can be written there.
            if (tree.any { it.id == placement.parentId && it.isSynthetic }) return null
        }
        return placement
    }

    /** [dropPlacement] for a dragged node id. */
    fun dropPlacement(
        rows: List<BookmarkRow>,
        tree: List<BookmarkNode>,
        source: BookmarksSource,
        draggedId: String,
        target: BookmarkRow,
        zone: BookmarkDropZone,
    ): BookmarkDropPlacement? =
        dropPlacement(rows, tree, source, BookmarkRowKey(draggedId), target, zone)

    /** The zone a finger at [fraction] of a row's height (0 top … 1 bottom) points at. */
    fun dropZone(kind: BookmarkRowKind, fraction: Float): BookmarkDropZone = when (kind) {
        BookmarkRowKind.FOLDER -> when {
            fraction < 0.25f -> BookmarkDropZone.BEFORE
            fraction > 0.75f -> BookmarkDropZone.AFTER
            else -> BookmarkDropZone.INTO
        }
        else -> if (fraction < 0.5f) BookmarkDropZone.BEFORE else BookmarkDropZone.AFTER
    }

    private fun siblingIds(tree: List<BookmarkNode>, parentId: String?): List<String> =
        (if (parentId == null) tree else node(tree, parentId)?.children.orEmpty()).map { it.id }
}
