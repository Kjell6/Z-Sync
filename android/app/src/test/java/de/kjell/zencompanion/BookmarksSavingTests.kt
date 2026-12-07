package de.kjell.zencompanion

import de.kjell.zencompanion.data.findBookmarkNode
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The lookup a Zen bookmark removal runs before it can tombstone a record:
 * the saved address is somewhere in the tree, its children included.
 *
 * The tree is this test's own fixture: the demo catalog is shared mutable
 * state that another test may have edited.
 */
class BookmarksSavingTests {

    private fun fixture(): List<BookmarkNode> = listOf(
        BookmarkNode(
            id = "toolbar",
            kind = BookmarkNodeKind.FOLDER,
            title = "Bookmarks Toolbar",
            isRoot = true,
            children = listOf(
                BookmarkNode(
                    id = "bm-top",
                    kind = BookmarkNodeKind.BOOKMARK,
                    title = "Top",
                    url = "https://top.example/",
                ),
                BookmarkNode(
                    id = "f-reading",
                    kind = BookmarkNodeKind.FOLDER,
                    title = "Reading",
                    children = listOf(
                        BookmarkNode(
                            id = "bm-nested",
                            kind = BookmarkNodeKind.BOOKMARK,
                            title = "Nested",
                            url = "https://nested.example/",
                        ),
                    ),
                ),
            ),
        ),
        BookmarkNode(
            id = "mobile",
            kind = BookmarkNodeKind.FOLDER,
            title = "Mobile Bookmarks",
            isRoot = true,
        ),
    )

    @Test
    fun findsABookmarkAtTheTopLevel() {
        assertEquals("bm-top", findBookmarkNode(fixture(), "https://top.example/")?.id)
    }

    @Test
    fun findsABookmarkInsideAFolder() {
        assertEquals("bm-nested", findBookmarkNode(fixture(), "https://nested.example/")?.id)
    }

    @Test
    fun foldersAreNeverBookmarks() {
        val tree = fixture()
        // Establish the nonempty fixture first: the negative checks below
        // would otherwise pass on an empty list.
        val reading = tree.first().children.first { it.id == "f-reading" }
        assertEquals(BookmarkNodeKind.FOLDER, reading.kind)
        assertEquals("Nested", reading.children.single().title)

        assertNull(findBookmarkNode(tree, "Reading"))
        assertNull(findBookmarkNode(tree, "https://not-saved.example/"))
    }
}
