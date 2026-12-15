package de.kjell.zencompanion.ui.bookmarks

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.ZEN_BOOKMARK_ROOT_TITLES
import de.kjell.zencompanion.sync.BookmarkNodeKind

/**
 * Names and folder lists for bookmark destinations, shared by the browser's
 * saved-to banner, the share sheet and the bookmarks page.
 *
 * iOS: `BookmarkDestinationNames` in `Shared/UI/BookmarkDestinationNames.swift`.
 */
internal object BookmarkDestinationNames {
    /** One folder a bookmark can go into, with its nesting depth. */
    data class FolderEntry(val id: String, val name: String, val depth: Int)

    /** "Tara Browser Bookmarks" (the app's name, `R.string.app_name`) or "Zen Bookmarks". */
    @Composable
    fun sourceTitle(source: BookmarksSource): String = when (source) {
        BookmarksSource.LOCAL -> stringResource(R.string.bookmarks_app_title, stringResource(R.string.app_name))
        BookmarksSource.ZEN -> stringResource(R.string.bookmarks_zen_title)
    }

    /** "Tara Browser" (the app's name) or "Zen". */
    @Composable
    fun shortTitle(source: BookmarksSource): String = when (source) {
        BookmarksSource.LOCAL -> stringResource(R.string.app_name)
        BookmarksSource.ZEN -> stringResource(R.string.bookmarks_zen_short)
    }

    /**
     * Every folder of a source, outer folders first. Zen's Mobile Bookmarks
     * is the source itself (its root destination), so its subfolders come
     * first at the top depth and the other roots follow. The display-only
     * synthetic `unfiled` root (SPEC §7.6 tree rule 3) is never offered: no
     * kept record can be its destination, so the planner would refuse the
     * write. Its children are still walked: they are real records.
     */
    fun folders(tree: List<BookmarkNode>, source: BookmarksSource, folderFallback: String): List<FolderEntry> {
        val out = mutableListOf<FolderEntry>()
        val visited = mutableSetOf<String>()
        fun walk(nodes: List<BookmarkNode>, depth: Int) {
            for (node in nodes) {
                if (node.kind != BookmarkNodeKind.FOLDER || !visited.add(node.id)) continue
                if (node.isSynthetic) {
                    walk(node.children, depth)
                    continue
                }
                out += FolderEntry(node.id, node.title.trim().ifEmpty { folderFallback }, depth)
                walk(node.children, depth + 1)
            }
        }
        when (source) {
            BookmarksSource.LOCAL -> walk(tree, 0)
            BookmarksSource.ZEN -> {
                tree.firstOrNull { it.id == ZEN_MOBILE }?.let { walk(it.children, 0) }
                walk(tree.filter { it.id != ZEN_MOBILE }, 0)
            }
        }
        return out
    }

    /**
     * The pill's text: the source at its root, its folder otherwise. The
     * source leads only when more than one source is on. [compact] names a
     * source at its root "Tara Browser" or "Zen", for a row that already says
     * "Bookmarks".
     */
    @Composable
    fun title(
        destination: BookmarkDestination,
        trees: Map<BookmarksSource, List<BookmarkNode>>,
        showsSource: Boolean,
        compact: Boolean = false,
    ): String {
        val folderFallback = stringResource(R.string.bookmarks_folder_fallback)
        val root = if (showsSource) {
            if (compact) shortTitle(destination.source) else sourceTitle(destination.source)
        } else {
            stringResource(R.string.bookmarks_title)
        }
        val folderId = destination.folderId ?: return root
        val folder = trees[destination.source]
            ?.let { BookmarksModel.node(it, folderId) }
            ?.title?.trim()?.ifEmpty { null }
            ?: ZEN_BOOKMARK_ROOT_TITLES[folderId]?.takeIf { destination.source == BookmarksSource.ZEN }
            ?: folderFallback
        // The compact pill names only the folder: its icon says "folder",
        // and the menu names the source.
        if (!showsSource || compact) return folder
        return stringResource(R.string.bookmarks_destination_in_folder, shortTitle(destination.source), folder)
    }

    private const val ZEN_MOBILE = "mobile"
}

/** A bookmarks page's title: "Bookmarks" alone, or the source's own name next to the other one. */
@Composable
internal fun bookmarksPageTitle(source: BookmarksSource, showsSource: Boolean): String =
    if (showsSource) {
        BookmarkDestinationNames.sourceTitle(source)
    } else {
        stringResource(R.string.bookmarks_title)
    }
