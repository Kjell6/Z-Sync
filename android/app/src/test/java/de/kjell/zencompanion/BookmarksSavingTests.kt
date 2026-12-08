package de.kjell.zencompanion

import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSaving
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.LocalBookmarks
import de.kjell.zencompanion.data.findBookmarkNode
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.SyncError
import de.kjell.zencompanion.sync.SyncHttpTransport
import de.kjell.zencompanion.sync.ZenBookmarksCache
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The lookup a Zen bookmark removal runs before it can tombstone a record:
 * the saved address is somewhere in the tree, its children included.
 *
 * The tree is this test's own fixture: the demo catalog is shared mutable
 * state that another test may have edited.
 */
class BookmarksSavingTests {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var context: TestFilesContext

    /** The transports a signed-in test replaced, put back after it. */
    private var previousAuth: SyncHttpTransport? = null
    private var previousSync: SyncHttpTransport? = null

    @Before
    fun setUp() {
        AccountStore.resetForTests()
        AccountStore.secureStoreFactory = { null }
        context = TestFilesContext(temporary.newFolder("files"))
    }

    @After
    fun tearDown() {
        previousSync?.let { AccountStore.syncTransport = it }
        previousAuth?.let { AccountStore.authTransport = it }
        previousSync = null
        previousAuth = null
        AccountStore.resetForTests()
        AccountStore.restoreDefaultFactoriesForTests()
    }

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

    /**
     * A cross-source move of a page the destination already holds: another
     * device saved it to Zen, so the cached tree predates the copy. The move
     * must find it with a fresh read and must fail loudly when it cannot be
     * placed, never report success while deleting the only other copy.
     */
    @Test
    fun aMoveThatCannotPlaceTheExistingCopyKeepsTheOrigin() = runBlocking {
        val url = "https://one.example/"
        val server = BookmarkSyncTestServer(testAccountKb, testStorageKeys())
        // Writes pass the collection's gate; the POST itself fails.
        server.metaGlobal = """{"storageVersion":5,"engines":{"bookmarks":{"version":2}}}"""
        server.records = listOf(
            JSONObject()
                .put("id", "toolbar")
                .put("type", "folder")
                .put("parentid", "places")
                .put("title", "Bookmarks Toolbar")
                .put("children", JSONArray().put("folder-a").put("folder-b")),
            JSONObject()
                .put("id", "folder-a")
                .put("type", "folder")
                .put("parentid", "toolbar")
                .put("title", "Reading")
                .put("children", JSONArray().put("b-1")),
            JSONObject()
                .put("id", "folder-b")
                .put("type", "folder")
                .put("parentid", "toolbar")
                .put("title", "Later")
                .put("children", JSONArray()),
            JSONObject()
                .put("id", "b-1")
                .put("type", "bookmark")
                .put("parentid", "folder-a")
                .put("title", "One")
                .put("bmkUri", url),
        )
        previousAuth = AccountStore.authTransport
        previousSync = AccountStore.syncTransport
        signInForTests(context, server)

        // The cache predates the other device's save: it holds no such page.
        cacheFile().writeText(ZenBookmarksCache.encode(emptyList(), "uid-1"))

        LocalBookmarks.start(context)
        assertTrue("the fixture needs its Custom copy", LocalBookmarks.addBookmark(url, "One") != null)

        val failed = runCatching {
            BookmarksSaving.move(
                context,
                url,
                "One",
                from = BookmarkDestination(BookmarksSource.LOCAL),
                to = BookmarkDestination(BookmarksSource.ZEN, "folder-b"),
            )
        }

        assertTrue("a placement that did not happen must throw", failed.isFailure)
        assertTrue("the origin copy must survive", LocalBookmarks.isBookmarked(url))
        // It resolved the copy from a fresh read, not from the stale cache:
        // the refused move was attempted against the server.
        assertEquals(1, server.bookmarkPosts)
    }

    /** A2: the copy's placement is confirmed from the server, never the cache. */
    @Test
    fun confirmingAZenPlacementReadsTheServerAndFailsWhenTheCopyIsGone() = runBlocking {
        val url = "https://one.example/"
        val server = BookmarkSyncTestServer(testAccountKb, testStorageKeys())
        server.metaGlobal = """{"storageVersion":5,"engines":{"bookmarks":{"version":2}}}"""
        val records = listOf(
            JSONObject()
                .put("id", "toolbar")
                .put("type", "folder")
                .put("parentid", "places")
                .put("title", "Bookmarks Toolbar")
                .put("children", JSONArray().put("folder-a")),
            JSONObject()
                .put("id", "folder-a")
                .put("type", "folder")
                .put("parentid", "toolbar")
                .put("title", "Reading")
                .put("children", JSONArray().put("b-1")),
            JSONObject()
                .put("id", "b-1")
                .put("type", "bookmark")
                .put("parentid", "folder-a")
                .put("title", "One")
                .put("bmkUri", url),
        )
        server.records = records
        previousAuth = AccountStore.authTransport
        previousSync = AccountStore.syncTransport
        signInForTests(context, server)

        // The cache misses the page; the server holds it in the chosen folder,
        // so the confirmation succeeds without a write.
        cacheFile().writeText(ZenBookmarksCache.encode(emptyList(), "uid-1"))
        BookmarksSaving.confirmPlacement(context, url, BookmarkDestination(BookmarksSource.ZEN, "folder-a"))
        assertEquals(0, server.bookmarkPosts)

        // Gone from the server: the confirmation throws instead of letting the
        // caller drop the only other copy.
        server.records = records.filter { it.optString("id") != "b-1" }
        val failed = runCatching {
            BookmarksSaving.confirmPlacement(context, url, BookmarkDestination(BookmarksSource.ZEN, "folder-a"))
        }
        assertTrue("a copy that is gone must not confirm a placement", failed.isFailure)
    }

    /** A2: a Custom copy that vanished must not confirm a placement either. */
    @Test
    fun confirmingALocalPlacementThrowsWhenTheCopyIsGone() = runBlocking {
        LocalBookmarks.start(context)
        val failed = runCatching {
            BookmarksSaving.confirmPlacement(
                context,
                "https://gone.example/",
                BookmarkDestination(BookmarksSource.LOCAL),
            )
        }
        assertTrue(failed.isFailure)
    }

    /**
     * F31: a Custom move whose folder disappeared after the sheet opened, or
     * whose page is gone, is refused — the caller must not report the sheet's
     * place as done. A move that really happens still succeeds.
     */
    @Test
    fun aRefusedCustomMoveIsReportedAsAFailure() = runBlocking {
        LocalBookmarks.start(context)
        val url = "https://kept.example/"
        val folder = LocalBookmarks.addFolder("Gone")!!
        LocalBookmarks.addBookmark(url, "Kept")

        // The folder is deleted while the sheet still names it.
        LocalBookmarks.delete(folder.id)
        val refused = runCatching {
            BookmarksSaving.move(
                context,
                url,
                "Kept",
                from = BookmarkDestination(BookmarksSource.LOCAL),
                to = BookmarkDestination(BookmarksSource.LOCAL, folder.id),
            )
        }
        assertTrue(
            "a folder that is gone must refuse the move",
            refused.exceptionOrNull() is SyncError.TargetMissing,
        )
        assertNull("the bookmark stays where it was", LocalBookmarks.bookmarkForUrl(url)?.parentId)

        val elsewhere = LocalBookmarks.addFolder("Elsewhere")!!
        val missing = runCatching {
            BookmarksSaving.move(
                context,
                "https://never-saved.example/",
                "Never",
                from = BookmarkDestination(BookmarksSource.LOCAL),
                to = BookmarkDestination(BookmarksSource.LOCAL, elsewhere.id),
            )
        }
        assertTrue(
            "a page that is gone must refuse the move",
            missing.exceptionOrNull() is SyncError.TargetMissing,
        )

        // A move that really happens still succeeds.
        val kept = LocalBookmarks.addFolder("Kept")!!
        BookmarksSaving.move(
            context,
            url,
            "Kept",
            from = BookmarkDestination(BookmarksSource.LOCAL),
            to = BookmarkDestination(BookmarksSource.LOCAL, kept.id),
        )
        assertEquals(kept.id, LocalBookmarks.bookmarkForUrl(url)?.parentId)
    }

    private fun cacheFile() = File(context.filesDir, "bookmarks-sync-cache.json")
}
