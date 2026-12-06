package de.kjell.zencompanion

import de.kjell.zencompanion.data.DemoCatalog
import de.kjell.zencompanion.data.findBookmarkNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The lookup a Zen bookmark removal runs before it can tombstone a record:
 * the saved address is somewhere in the tree, its children included.
 */
class BookmarksSavingTests {

    @Test
    fun findsABookmarkAtTheTopLevel() {
        val tree = DemoCatalog.bookmarks.tree()

        assertEquals("demo-bm-mozilla", findBookmarkNode(tree, "https://www.mozilla.org")?.id)
    }

    @Test
    fun findsABookmarkInsideAFolder() {
        val tree = DemoCatalog.bookmarks.tree()

        assertEquals("demo-bm-hn", findBookmarkNode(tree, "https://news.ycombinator.com")?.id)
    }

    @Test
    fun foldersAreNeverBookmarks() {
        val tree = DemoCatalog.bookmarks.tree()

        assertNull(findBookmarkNode(tree, "Reading"))
        assertNull(findBookmarkNode(tree, "https://not-saved.example/"))
    }
}
