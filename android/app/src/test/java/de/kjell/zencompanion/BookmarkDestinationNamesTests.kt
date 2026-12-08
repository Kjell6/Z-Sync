package de.kjell.zencompanion

import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.ui.bookmarks.BookmarkDestinationNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Destination pickers never offer the display-only synthetic `unfiled` root
 * (SPEC §7.6 tree rule 3): no kept record backs it, so the planner could only
 * refuse the write. Its children are real records and stay offered.
 */
class BookmarkDestinationNamesTests {
    @Test
    fun theSyntheticUnfiledRootIsNotADestination() {
        val tree = listOf(
            BookmarkNode("mobile", BookmarkNodeKind.FOLDER, "Mobile Bookmarks", isRoot = true),
            BookmarkNode(
                "menu",
                BookmarkNodeKind.FOLDER,
                "Menu",
                children = listOf(BookmarkNode("f-work", BookmarkNodeKind.FOLDER, "Work")),
                isRoot = true,
            ),
            BookmarkNode(
                "unfiled",
                BookmarkNodeKind.FOLDER,
                "Other Bookmarks",
                children = listOf(
                    BookmarkNode(
                        "f-orphan",
                        BookmarkNodeKind.FOLDER,
                        "Orphan Folder",
                        isAppended = true,
                    ),
                ),
                isRoot = true,
                isSynthetic = true,
            ),
        )

        val ids = BookmarkDestinationNames.folders(tree, BookmarksSource.ZEN, "Untitled").map { it.id }

        assertEquals(listOf("menu", "f-work", "f-orphan"), ids)
        assertFalse("the synthetic root is never a destination", ids.contains("unfiled"))
    }

    @Test
    fun aKeptUnfiledRootIsADestination() {
        val tree = listOf(
            BookmarkNode("mobile", BookmarkNodeKind.FOLDER, "Mobile Bookmarks", isRoot = true),
            BookmarkNode(
                "unfiled",
                BookmarkNodeKind.FOLDER,
                "Other Bookmarks",
                children = listOf(
                    BookmarkNode("b-1", BookmarkNodeKind.BOOKMARK, "One", url = "https://one.example/"),
                ),
                isRoot = true,
            ),
        )

        val ids = BookmarkDestinationNames.folders(tree, BookmarksSource.ZEN, "Untitled").map { it.id }

        assertEquals(listOf("unfiled"), ids)
    }
}
