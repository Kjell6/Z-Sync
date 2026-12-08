package de.kjell.zencompanion

import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarkKind
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.LocalBookmarksFile
import de.kjell.zencompanion.data.resolveDestination
import de.kjell.zencompanion.sync.BookmarkUrl
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The app's own bookmarks file: ordering, dedupe, folders, and a file that
 * outlives the object that wrote it.
 */
class LocalBookmarksTests {
    @get:Rule
    val temporary = TemporaryFolder()

    private fun file(): File = temporary.root.resolve("bookmarks.json")

    @Test
    fun addsBookmarksToTheEndOfTheList() {
        val bookmarks = LocalBookmarksFile(file())

        val first = bookmarks.addBookmark("https://one.example/", "One")
        val second = bookmarks.addBookmark("https://two.example/", "Two")

        assertEquals(listOf(first.id, second.id), bookmarks.children(null).map { it.id })
        assertEquals(BookmarkKind.BOOKMARK, first.kind)
        assertEquals("https://one.example/", first.url)
        assertTrue(first.dateAdded > 0)
    }

    @Test
    fun theSameUrlIsNotSavedTwice() {
        val bookmarks = LocalBookmarksFile(file())
        val first = bookmarks.addBookmark("https://one.example/page", "One")

        val again = bookmarks.addBookmark("  https://one.example/page  ", "Another title")

        assertEquals(first.id, again.id)
        assertEquals("One", again.title)
        assertEquals(1, bookmarks.items().size)
    }

    @Test
    fun aBareOriginMatchesWithOrWithoutItsTrailingSlash() {
        val bookmarks = LocalBookmarksFile(file())
        val saved = bookmarks.addBookmark("https://www.wikipedia.org", "Wikipedia")

        assertEquals(saved.id, bookmarks.bookmarkForUrl("https://www.wikipedia.org/")?.id)
        assertEquals(saved.id, bookmarks.addBookmark("https://www.wikipedia.org/", "Again").id)
        assertEquals(1, bookmarks.children(null).count { it.kind == BookmarkKind.BOOKMARK })
        // A path keeps its exact match.
        assertNull(bookmarks.bookmarkForUrl("https://www.wikipedia.org/wiki/"))
        assertFalse(BookmarkUrl.same("https://a.example/x", "https://a.example/x/"))
        assertFalse(BookmarkUrl.same("https://a.example/?q=1", "https://a.example?q=1"))
    }

    @Test
    fun anEmptyTitleFallsBackToTheHost() {
        val bookmarks = LocalBookmarksFile(file())

        val saved = bookmarks.addBookmark("https://one.example/some/page", "   ")

        assertEquals("one.example", saved.title)
    }

    @Test
    fun aFolderHoldsItsOwnChildrenInOrder() {
        val bookmarks = LocalBookmarksFile(file())
        val folder = bookmarks.addFolder("Reading")
        val first = bookmarks.addBookmark("https://one.example/", "One", folder.id)
        val second = bookmarks.addBookmark("https://two.example/", "Two", folder.id)

        assertEquals(BookmarkKind.FOLDER, folder.kind)
        assertNull(folder.url)
        assertEquals(listOf(folder.id), bookmarks.children(null).map { it.id })
        assertEquals(listOf(first.id, second.id), bookmarks.children(folder.id).map { it.id })
    }

    @Test
    fun renameChangesOnlyTheTitle() {
        val bookmarks = LocalBookmarksFile(file())
        val saved = bookmarks.addBookmark("https://one.example/", "One")

        assertTrue(bookmarks.rename(saved.id, "  Renamed  "))

        val renamed = bookmarks.items().single()
        assertEquals("Renamed", renamed.title)
        assertEquals(saved.url, renamed.url)
        assertFalse(bookmarks.rename("missing", "Nope"))
    }

    @Test
    fun movePutsTheItemAtTheEndOfTheNewFolder() {
        val bookmarks = LocalBookmarksFile(file())
        val folder = bookmarks.addFolder("Reading")
        val one = bookmarks.addBookmark("https://one.example/", "One")
        val two = bookmarks.addBookmark("https://two.example/", "Two")

        assertTrue(bookmarks.move(one.id, folder.id))

        assertEquals(listOf(folder.id, two.id), bookmarks.children(null).map { it.id })
        assertEquals(listOf(one.id), bookmarks.children(folder.id).map { it.id })

        assertTrue(bookmarks.move(one.id, null))
        assertEquals(listOf(folder.id, two.id, one.id), bookmarks.children(null).map { it.id })
    }

    @Test
    fun aFolderCannotMoveIntoItsOwnDescendant() {
        val bookmarks = LocalBookmarksFile(file())
        val parent = bookmarks.addFolder("Parent")
        val child = bookmarks.addFolder("Child", parent.id)
        val grandchild = bookmarks.addFolder("Grandchild", child.id)

        assertFalse(bookmarks.move(parent.id, child.id))
        assertFalse(bookmarks.move(parent.id, grandchild.id))
        assertFalse(bookmarks.move(parent.id, parent.id))
        assertEquals(null, bookmarks.items().first { it.id == parent.id }.parentId)
    }

    @Test
    fun moveRefusesAParentThatIsNotAFolder() {
        val bookmarks = LocalBookmarksFile(file())
        val saved = bookmarks.addBookmark("https://one.example/", "One")
        val other = bookmarks.addBookmark("https://two.example/", "Two")

        assertFalse(bookmarks.move(saved.id, other.id))
        assertFalse(bookmarks.move(saved.id, "missing"))
    }

    @Test
    fun deletingAFolderTakesItsDescendantsWithIt() {
        val bookmarks = LocalBookmarksFile(file())
        val folder = bookmarks.addFolder("Keep")
        val nested = bookmarks.addFolder("Nested", folder.id)
        bookmarks.addBookmark("https://nested.example/", "Nested", nested.id)
        val topLevel = bookmarks.addBookmark("https://top.example/", "Top")

        assertTrue(bookmarks.delete(folder.id))

        assertEquals(listOf(topLevel.id), bookmarks.items().map { it.id })
        assertEquals(listOf(topLevel.id), bookmarks.children(null).map { it.id })
    }

    @Test
    fun everyMutationReadsTheFileFirst() {
        val path = file()
        val mine = LocalBookmarksFile(path)
        val theirs = LocalBookmarksFile(path)

        val shared = theirs.addBookmark("https://theirs.example/", "Theirs")
        val added = mine.addBookmark("https://mine.example/", "Mine")

        assertEquals(2, LocalBookmarksFile(path).items().size)
        assertEquals(2, theirs.items().size)
        assertEquals(
            listOf(shared.id, added.id),
            LocalBookmarksFile(path).children(null).map { it.id },
        )
    }

    @Test
    fun aCorruptFileReadsAsEmpty() {
        val path = file()
        path.writeText("{not json")

        val bookmarks = LocalBookmarksFile(path)

        assertEquals(emptyList<Any>(), bookmarks.items())
        val saved = bookmarks.addBookmark("https://one.example/", "One")
        assertEquals(listOf(saved.id), LocalBookmarksFile(path).items().map { it.id })
    }

    @Test
    fun invalidEntriesAreSkipped() {
        val path = file()
        path.writeText(
            """
            {"version":1,"items":[
              {"id":"a","kind":"bookmark","title":"No url"},
              {"id":"b","kind":"bookmark","title":"Good","url":"https://good.example/"},
              {"id":"c","kind":"mystery","title":"Unknown","url":"https://x.example/"},
              {"id":"d","kind":"folder","title":"Folder","parentId":"nope"},
              {"id":"b","kind":"bookmark","title":"Duplicate id","url":"https://dup.example/"}
            ]}
            """.trimIndent(),
        )

        val items = LocalBookmarksFile(path).items()

        assertEquals(listOf("b", "d"), items.map { it.id })
        assertEquals(null, items.first { it.id == "d" }.parentId)
    }

    @Test
    fun missingFileIsEmptyAndTheFirstWriteCreatesIt() {
        val path = file()
        val bookmarks = LocalBookmarksFile(path)
        assertEquals(emptyList<Any>(), bookmarks.items())

        bookmarks.addFolder("Reading")

        assertTrue(path.exists())
        assertEquals(1, LocalBookmarksFile(path).items().size)
    }

    @Test
    fun bookmarkLookupIgnoresFolders() {
        val bookmarks = LocalBookmarksFile(file())
        val folder = bookmarks.addFolder("Reading")
        val saved = bookmarks.addBookmark("https://one.example/", "One", folder.id)

        assertEquals(saved.id, bookmarks.bookmarkForUrl("https://one.example/")?.id)
        assertTrue(bookmarks.isBookmarked("https://one.example/"))
        assertFalse(bookmarks.isBookmarked("https://other.example/"))
    }

    /** The local removal path: look the address up, delete the id it names. */
    @Test
    fun theBookmarkForAnAddressCanBeRemovedById() {
        val bookmarks = LocalBookmarksFile(file())
        bookmarks.addBookmark("https://keep.example/", "Keep")
        bookmarks.addBookmark("https://remove.example/", "Remove")

        val doomed = bookmarks.bookmarkForUrl("https://remove.example/")
        assertTrue(bookmarks.delete(doomed!!.id))

        assertFalse(bookmarks.isBookmarked("https://remove.example/"))
        assertTrue(bookmarks.isBookmarked("https://keep.example/"))
        // A second removal finds nothing to name.
        assertNull(bookmarks.bookmarkForUrl("https://remove.example/"))
    }

    /**
     * A write that cannot land must not report success: a full disk or an
     * unwritable folder has to reach the caller, not be swallowed.
     */
    @Test
    fun aFailedWriteThrowsInsteadOfReportingSuccess() {
        val blocker = temporary.root.resolve("not-a-dir")
        blocker.writeText("x")
        val bookmarks = LocalBookmarksFile(File(blocker, "bookmarks.json"))

        val failure = runCatching { bookmarks.addBookmark("https://one.example/", "One") }

        assertTrue(
            "expected a file failure, got ${failure.getOrNull()}",
            failure.exceptionOrNull() is java.io.IOException,
        )
        assertFalse(bookmarks.isBookmarked("https://one.example/"))
    }

    @Test
    fun zenIsEffectiveOnlyWhenOnAndSignedInOrDemo() {
        assertTrue(BookmarksSource.isEffective(BookmarksSource.LOCAL, enabled = true, isSignedIn = false, isDemo = false))
        assertFalse(BookmarksSource.isEffective(BookmarksSource.LOCAL, enabled = false, isSignedIn = true, isDemo = false))
        assertFalse(BookmarksSource.isEffective(BookmarksSource.ZEN, enabled = true, isSignedIn = false, isDemo = false))
        assertTrue(BookmarksSource.isEffective(BookmarksSource.ZEN, enabled = true, isSignedIn = true, isDemo = false))
        assertTrue(BookmarksSource.isEffective(BookmarksSource.ZEN, enabled = true, isSignedIn = false, isDemo = true))
        assertFalse(BookmarksSource.isEffective(BookmarksSource.ZEN, enabled = false, isSignedIn = true, isDemo = false))
    }

    @Test
    fun effectiveSourcesListCustomFirst() {
        assertEquals(
            listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN),
            BookmarksSource.effectiveSources(customEnabled = true, zenEnabled = true, isSignedIn = true, isDemo = false),
        )
        assertEquals(
            listOf(BookmarksSource.LOCAL),
            BookmarksSource.effectiveSources(customEnabled = true, zenEnabled = true, isSignedIn = false, isDemo = false),
        )
        assertEquals(
            emptyList<BookmarksSource>(),
            BookmarksSource.effectiveSources(customEnabled = false, zenEnabled = true, isSignedIn = false, isDemo = false),
        )
    }

    @Test
    fun moveWithAnIndexInsertsAmongTheNewSiblings() {
        val bookmarks = LocalBookmarksFile(file())
        val folder = bookmarks.addFolder("Reading")
        val a = bookmarks.addBookmark("https://a.example/", "A", folder.id)
        val b = bookmarks.addBookmark("https://b.example/", "B", folder.id)
        val c = bookmarks.addBookmark("https://c.example/", "C")

        assertTrue(bookmarks.move(c.id, folder.id, index = 1))
        assertEquals(listOf(a.id, c.id, b.id), bookmarks.children(folder.id).map { it.id })

        assertTrue(bookmarks.move(c.id, folder.id, index = 0))
        assertEquals(listOf(c.id, a.id, b.id), bookmarks.children(folder.id).map { it.id })

        // Index past the end appends.
        assertTrue(bookmarks.move(c.id, folder.id, index = 99))
        assertEquals(listOf(a.id, b.id, c.id), bookmarks.children(folder.id).map { it.id })
    }

    @Test
    fun reorderingInsideTheSameParentIgnoresTheMovedEntry() {
        val bookmarks = LocalBookmarksFile(file())
        val a = bookmarks.addBookmark("https://a.example/", "A")
        val b = bookmarks.addBookmark("https://b.example/", "B")
        val c = bookmarks.addBookmark("https://c.example/", "C")

        // Index 2 counts the siblings once A is out: [B, C] → after C.
        assertTrue(bookmarks.move(a.id, null, index = 2))
        assertEquals(listOf(b.id, c.id, a.id), bookmarks.children(null).map { it.id })

        assertTrue(bookmarks.move(a.id, null, index = 1))
        assertEquals(listOf(b.id, a.id, c.id), bookmarks.children(null).map { it.id })

        // The survivor of a reload keeps the order.
        assertEquals(listOf(b.id, a.id, c.id), LocalBookmarksFile(file()).children(null).map { it.id })
    }

    @Test
    fun bookmarkDestinationRoundTripsThroughStorage() {
        assertEquals("custom", BookmarkDestination(BookmarksSource.LOCAL).storageValue)
        assertEquals("custom:f1", BookmarkDestination(BookmarksSource.LOCAL, "f1").storageValue)
        assertEquals("zen", BookmarkDestination(BookmarksSource.ZEN).storageValue)
        // Zen's mobile root is the source root, not a folder.
        assertEquals("zen", BookmarkDestination(BookmarksSource.ZEN, "mobile").storageValue)
        assertEquals("zen:abc", BookmarkDestination(BookmarksSource.ZEN, "abc").storageValue)
        assertEquals("mobile", BookmarkDestination(BookmarksSource.ZEN).zenParentId)

        for (value in listOf("custom", "custom:f1", "zen", "zen:abc")) {
            assertEquals(value, BookmarkDestination.fromStorage(value)?.storageValue)
        }
        assertNull(BookmarkDestination.fromStorage("elsewhere"))
        assertNull(BookmarkDestination.fromStorage(null))
    }

    @Test
    fun theRememberedDestinationFallsBackWhenItsSourceOrFolderIsGone() {
        val both = listOf(BookmarksSource.LOCAL, BookmarksSource.ZEN)
        val folder = BookmarkDestination(BookmarksSource.ZEN, "abc")

        assertEquals(folder, resolveDestination(folder, both) { _, _ -> true })
        assertEquals(BookmarkDestination(BookmarksSource.ZEN), resolveDestination(folder, both) { _, _ -> false })
        assertEquals(
            BookmarkDestination(BookmarksSource.LOCAL),
            resolveDestination(folder, listOf(BookmarksSource.LOCAL)) { _, _ -> true },
        )
        assertEquals(BookmarkDestination(BookmarksSource.LOCAL), resolveDestination(null, both) { _, _ -> true })
        assertNull(resolveDestination(folder, emptyList()) { _, _ -> true })
    }
}
