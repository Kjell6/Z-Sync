package de.kjell.zencompanion

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.LocalBookmarks
import de.kjell.zencompanion.data.LocalBookmarksFile
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarkMovePlacement
import de.kjell.zencompanion.sync.BookmarkWritePlan
import de.kjell.zencompanion.sync.ZenBookmarksTree
import de.kjell.zencompanion.sync.ZenBookmarksWriter
import de.kjell.zencompanion.data.inToolbar
import de.kjell.zencompanion.data.localBookmarkTree
import de.kjell.zencompanion.sync.BookmarksSyncService
import de.kjell.zencompanion.sync.SyncHttpTransport
import de.kjell.zencompanion.ui.bookmarks.BookmarkDropPlacement
import de.kjell.zencompanion.ui.bookmarks.BookmarkDropZone
import de.kjell.zencompanion.ui.bookmarks.BookmarkGroupEdge
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKey
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKind
import de.kjell.zencompanion.ui.bookmarks.BookmarksExpansion
import de.kjell.zencompanion.ui.bookmarks.BookmarksLayout
import de.kjell.zencompanion.ui.bookmarks.BookmarksModel
import de.kjell.zencompanion.ui.bookmarks.BookmarksState
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The bookmarks page's state holder, on the app's own list: the rows of the
 * open folder, the folder trail, and the edits going through the file.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookmarksStateTests {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var context: StateContext

    /** The transports a signed-in test replaced, put back after it. */
    private var previousAuth: SyncHttpTransport? = null
    private var previousSync: SyncHttpTransport? = null

    @Before
    fun setUp() {
        // Signed out: the live source is the app's own list.
        AccountStore.resetForTests()
        AccountStore.secureStoreFactory = { null }
        context = StateContext(temporary.newFolder("files"))
        BookmarksExpansion.set(BookmarksSource.LOCAL, emptySet())
        BookmarksExpansion.set(BookmarksSource.ZEN, emptySet())
    }

    @After
    fun tearDown() {
        BookmarksSyncService.beforeCachePublish = null
        BookmarksSyncService.afterCachePublish = null
        previousSync?.let { AccountStore.syncTransport = it }
        previousAuth?.let { AccountStore.authTransport = it }
        previousSync = null
        previousAuth = null
        AccountStore.resetForTests()
        AccountStore.restoreDefaultFactoriesForTests()
    }

    private fun newState(scope: CoroutineScope, dispatcher: kotlinx.coroutines.CoroutineDispatcher) =
        BookmarksState(context, scope, BookmarksSource.LOCAL, dispatcher)

    @Test
    fun foldersExpandInlineAndKeepTheirState() = runTest {
        LocalBookmarks.start(context)
        val reading = LocalBookmarks.addFolder("Reading")!!
        LocalBookmarks.addBookmark("https://zen.example/", "Zen", reading.id)
        LocalBookmarks.addBookmark("https://top.example/", "Top")

        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val state = newState(scope, StandardTestDispatcher(testScheduler))
        state.start()
        advanceUntilIdle()

        val top = state.state.value
        assertEquals(BookmarksSource.LOCAL, top.source)
        assertEquals(listOf("Reading", "Top"), top.rows.map { it.title })
        assertTrue(top.canAddFolders)

        state.toggleExpanded(reading.id)
        val open = state.state.value.rows
        assertEquals(listOf("Reading", "Zen", "Top"), open.map { it.title })
        assertTrue(open.first().expanded)
        // The folder opens the card and the child closes it, one level in.
        assertEquals(listOf(BookmarkGroupEdge(top = true, bottom = false)), open[0].groups)
        assertEquals(1, open[1].depth)
        assertEquals(BookmarkRowKind.BOOKMARK, open[1].kind)
        assertEquals(listOf(BookmarkGroupEdge(top = false, bottom = true)), open[1].groups)
        assertTrue(open[2].groups.isEmpty())

        // A second page for the same source starts with the folder still open.
        val again = newState(scope, StandardTestDispatcher(testScheduler))
        again.start()
        advanceUntilIdle()
        assertEquals(listOf("Reading", "Zen", "Top"), again.state.value.rows.map { it.title })

        state.toggleExpanded(reading.id)
        assertEquals(listOf("Reading", "Top"), state.state.value.rows.map { it.title })
        scope.cancel()
    }

    @Test
    fun anOpenEmptyFolderShowsOnlyItsOwnRow() {
        val tree = listOf(
            BookmarkNode(id = "f", kind = BookmarkNodeKind.FOLDER, title = "Empty"),
        )
        val rows = BookmarksModel.rows(tree, setOf("f"))
        assertEquals(listOf(BookmarkRowKind.FOLDER), rows.map { it.kind })
        assertTrue(rows.single().expanded)
    }

    @Test
    fun writesLandInTheFileAndInTheList() = runTest {
        LocalBookmarks.start(context)
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val state = newState(scope, StandardTestDispatcher(testScheduler))
        state.start()
        advanceUntilIdle()

        state.addFolder("Recipes")
        advanceUntilIdle()

        val folderRow = state.state.value.rows.single()
        assertEquals("Recipes", folderRow.title)
        assertEquals(BookmarkRowKind.FOLDER, folderRow.kind)

        val file = LocalBookmarksFile(File(context.filesDir, "bookmarks.json"))
        assertEquals(listOf("Recipes"), file.children(null).map { it.title })

        state.rename(folderRow, "Cooking")
        advanceUntilIdle()
        assertEquals(listOf("Cooking"), state.state.value.rows.map { it.title })

        state.delete(state.state.value.rows.single())
        advanceUntilIdle()
        assertTrue(state.state.value.rows.isEmpty())
        assertTrue(file.items().isEmpty())
        scope.cancel()
    }

    @Test
    fun aMoveShowsAtOnceOpensTheTargetAndLandsInTheFile() = runTest {
        LocalBookmarks.start(context)
        val folder = LocalBookmarks.addFolder("Reading")!!
        val inside = LocalBookmarks.addBookmark("https://in.example/", "In", folder.id)!!
        val loose = LocalBookmarks.addBookmark("https://loose.example/", "Loose")!!
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val state = newState(scope, StandardTestDispatcher(testScheduler))
        state.start()
        advanceUntilIdle()

        val row = state.state.value.rows.first { it.id == loose.id }
        state.move(row, folder.id, index = 0)

        // Optimistic: the folder opens and holds the row before the file write.
        assertTrue(folder.id in state.state.value.expanded)
        assertEquals(listOf("Reading", "Loose", "In"), state.state.value.rows.map { it.title })

        advanceUntilIdle()
        val file = LocalBookmarksFile(File(context.filesDir, "bookmarks.json"))
        assertEquals(listOf(loose.id, inside.id), file.children(folder.id).map { it.id })
        assertEquals(listOf(folder.id), file.children(null).map { it.id })
        scope.cancel()
    }

    @Test
    fun moveDestinationsLeaveOutTheFolderBeingMoved() {
        val file = LocalBookmarksFile(File(temporary.newFolder("plain"), "bookmarks.json"))
        val outer = file.addFolder("Outer")
        file.addFolder("Inner", outer.id)
        file.addFolder("Other")
        val tree = localBookmarkTree(file.items())

        val destinations = BookmarksModel.moveDestinations(
            tree,
            BookmarksSource.LOCAL,
            movingId = outer.id,
            topLevelName = "Bookmarks",
            folderFallback = "Folder",
        )
        assertNull(destinations.first().id)
        assertEquals(listOf("Bookmarks", "Other"), destinations.map { it.name })
    }

    @Test
    fun dropPlacementFollowsTheTargetAndTheRules() {
        val tree = zenTree()
        val rows = BookmarksModel.rows(tree, setOf("toolbar", "folder-1"))
        fun row(id: String) = rows.first { it.id == id }

        // On a folder: the end of that folder.
        assertEquals(
            BookmarkDropPlacement("folder-1", null, BookmarkMovePlacement.End),
            BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "bm-2", row("folder-1"), BookmarkDropZone.INTO),
        )
        // Before a sibling: its index, counted without the dragged row, and the
        // relation the planner gets instead of that index.
        assertEquals(
            BookmarkDropPlacement("toolbar", 0, BookmarkMovePlacement.Before("folder-1")),
            BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "bm-2", row("folder-1"), BookmarkDropZone.BEFORE),
        )
        // Below an open folder is its first slot itself, not the page's first
        // child: the fresh read's order may differ, and that child may be an
        // appended orphan with no writable edge (SPEC §7.6 rule 10).
        assertEquals(
            BookmarkDropPlacement("folder-1", 0, BookmarkMovePlacement.Start),
            BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "bm-2", row("folder-1"), BookmarkDropZone.AFTER),
        )
        // The same drop on an open folder with nothing in it is still its
        // first slot.
        val emptyTree = listOf(
            BookmarkNode(
                id = "toolbar",
                kind = BookmarkNodeKind.FOLDER,
                title = "Bookmarks Toolbar",
                isRoot = true,
                children = listOf(
                    BookmarkNode(id = "f-empty", kind = BookmarkNodeKind.FOLDER, title = "Empty"),
                    BookmarkNode(id = "bm-x", kind = BookmarkNodeKind.BOOKMARK, title = "X", url = "https://x.example/"),
                ),
            ),
        )
        val emptyRows = BookmarksModel.rows(emptyTree, setOf("toolbar", "f-empty"))
        assertEquals(
            BookmarkDropPlacement("f-empty", 0, BookmarkMovePlacement.Start),
            BookmarksModel.dropPlacement(
                emptyRows,
                emptyTree,
                BookmarksSource.ZEN,
                "bm-x",
                emptyRows.first { it.id == "f-empty" },
                BookmarkDropZone.AFTER,
            ),
        )
        // A folder never goes into itself or its own child.
        assertNull(
            BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "folder-1", row("bm-1"), BookmarkDropZone.BEFORE),
        )
        // Zen roots never move, and nothing lands between them.
        val rootTree = tree + root("mobile", link("https://m.example/"))
        val rootRows = BookmarksModel.rows(rootTree, emptySet())
        val mobileRow = rootRows.first { it.id == "mobile" }
        val bookmarkRow = rootRows.first { it.id == "bm-2" }
        assertNull(
            BookmarksModel.dropPlacement(
                rootRows, rootTree, BookmarksSource.ZEN, "mobile", bookmarkRow, BookmarkDropZone.BEFORE,
            ),
        )
        assertNull(
            BookmarksModel.dropPlacement(
                rootRows, rootTree, BookmarksSource.ZEN, "bm-2", mobileRow, BookmarkDropZone.BEFORE,
            ),
        )
        assertEquals(
            "mobile",
            BookmarksModel.dropPlacement(
                rootRows, rootTree, BookmarksSource.ZEN, "bm-2", mobileRow, BookmarkDropZone.INTO,
            )?.parentId,
        )
    }

    @Test
    fun toolbarOnlyShowsTheToolbarContentsAtTheTopLevel() {
        val tree = zenTree() + BookmarkNode(
            id = "menu",
            kind = BookmarkNodeKind.FOLDER,
            title = "Bookmarks Menu",
            isRoot = true,
            children = listOf(
                BookmarkNode(
                    id = "bm-menu",
                    kind = BookmarkNodeKind.BOOKMARK,
                    title = "Help",
                    url = "https://support.mozilla.org/",
                ),
            ),
        )

        val rows = BookmarksModel.rows(tree, setOf("folder-1"), toolbarOnly = true)

        assertEquals(listOf("folder-1", "bm-1", "bm-2"), rows.map { it.id })
        assertEquals(listOf("toolbar", "folder-1", "toolbar"), rows.map { it.parentId })
        assertEquals(listOf(0, 1, 0), rows.map { it.depth })
        // The tree leaves out an empty toolbar: the page is empty then.
        assertEquals(
            emptyList<String>(),
            BookmarksModel.rows(tree.filterNot { it.id == "toolbar" }, emptySet(), toolbarOnly = true).map { it.id },
        )
        assertEquals(listOf("folder-1", "bm-2", "menu"), BookmarksModel.rows(tree, emptySet()).map { it.id })
    }

    private fun root(id: String, vararg children: BookmarkNode) =
        BookmarkNode(id = id, kind = BookmarkNodeKind.FOLDER, title = id, isRoot = true, children = children.toList())

    private fun link(url: String) =
        BookmarkNode(id = url, kind = BookmarkNodeKind.BOOKMARK, title = url, url = url)

    private fun folder(urls: List<String>) =
        BookmarkNode(id = "f-menu", kind = BookmarkNodeKind.FOLDER, title = "Mozilla Firefox", children = urls.map(::link))

    private val firefoxLinks = listOf(
        "https://support.mozilla.org/products/firefox",
        "https://support.mozilla.org/kb/customize-firefox-controls-buttons-and-toolbars?utm_source=firefox-browser",
        "https://www.mozilla.org/de/contribute/",
        "https://www.mozilla.org/about/",
    )

    @Test
    fun aMenuWithOnlyFirefoxsLinksIsHidden() {
        val toolbar = root("toolbar", link("https://t.example/"))
        fun folders(vararg menu: BookmarkNode) =
            BookmarksLayout.of(listOf(toolbar, root("menu", *menu)), false).folders.map { it.id }

        assertEquals(emptyList<String>(), folders(folder(firefoxLinks)))
        assertEquals(listOf("menu"), folders(folder(firefoxLinks), link("https://own.example/")))
        assertEquals(listOf("menu"), folders(folder(firefoxLinks + "https://www.mozilla.org/firefox/")))
        // An empty folder is the user's own.
        assertEquals(listOf("menu"), folders(folder(emptyList())))
        assertEquals(listOf("menu"), folders(link("https://developer.mozilla.org/")))
        // Firefox puts its links only in the menu.
        assertEquals(
            listOf("unfiled"),
            BookmarksLayout.of(listOf(toolbar, root("unfiled", folder(firefoxLinks))), false).folders.map { it.id },
        )
        // A changed folder is the user's own, also with links Firefox knows.
        assertEquals(listOf("menu"), folders(folder(firefoxLinks + "https://developer.mozilla.org/")))
        assertEquals(listOf("menu"), folders(folder(firefoxLinks.dropLast(1))))
        assertTrue(BookmarksModel.rows(listOf(root("menu", folder(firefoxLinks))), emptySet()).isEmpty())
        val own = BookmarksModel.rows(listOf(root("menu", link("https://own.example/"))), emptySet()).single()
        assertEquals("https://own.example/" to "menu", own.id to own.parentId)
    }

    @Test
    fun aSingleRootWithoutAToolbarShowsItsContents() {
        val menu = root("menu", folder(firefoxLinks))
        val mobile = root("mobile", link("https://m.example/"))
        val single = BookmarksLayout.of(listOf(menu, mobile), false)
        assertEquals(listOf("https://m.example/"), single.entries.map { it.id })
        assertEquals("mobile", single.parentId)
        assertTrue(single.folders.isEmpty())

        val two = BookmarksLayout.of(listOf(mobile, root("unfiled", link("https://o.example/"))), false)
        assertEquals(listOf("mobile", "unfiled"), two.folders.map { it.id })
        assertNull(two.parentId)
    }

    @Test
    fun toolbarOnlySavesIntoTheToolbarByDefault() {
        val tree = zenTree() + root("mobile", link("https://m.example/"))
        fun target(folderId: String?) =
            inToolbar(BookmarkDestination(BookmarksSource.ZEN, folderId), tree).folderId
        assertEquals("toolbar", target(null))
        assertEquals("toolbar", target("mobile"))
        assertEquals("folder-1", target("folder-1"))
        // Nothing cached yet, or an empty toolbar the tree leaves out.
        assertEquals("toolbar", inToolbar(BookmarkDestination(BookmarksSource.ZEN), emptyList()).folderId)
    }

    @Test
    fun toolbarOnlyMoveDestinationsOfferOnlyTheToolbarAndItsFolders() {
        val tree = zenTree() + BookmarkNode(
            id = "menu",
            kind = BookmarkNodeKind.FOLDER,
            title = "Bookmarks Menu",
            isRoot = true,
            children = listOf(
                BookmarkNode(id = "f-menu", kind = BookmarkNodeKind.FOLDER, title = "Menu Folder"),
            ),
        )

        val destinations = BookmarksModel.moveDestinations(
            tree,
            BookmarksSource.ZEN,
            movingId = "bm-2",
            topLevelName = "Bookmarks",
            folderFallback = "Folder",
            toolbarOnly = true,
        )
        assertEquals(listOf("toolbar", "folder-1"), destinations.map { it.id })
        assertEquals(listOf(0, 1), destinations.map { it.depth })
        assertEquals(listOf("Bookmarks Toolbar", "Reading"), destinations.map { it.name })

        // Moving a folder leaves it and everything below it out: only the toolbar remains.
        val movingFolder = BookmarksModel.moveDestinations(
            tree,
            BookmarksSource.ZEN,
            movingId = "folder-1",
            topLevelName = "Bookmarks",
            folderFallback = "Folder",
            toolbarOnly = true,
        )
        assertEquals(listOf("toolbar"), movingFolder.map { it.id })

        // Off keeps every root on offer.
        assertEquals(
            listOf("toolbar", "folder-1", "menu", "f-menu"),
            BookmarksModel.moveDestinations(
                tree,
                BookmarksSource.ZEN,
                movingId = "bm-2",
                topLevelName = "Bookmarks",
                folderFallback = "Folder",
            ).map { it.id },
        )
        assertEquals(
            emptyList<String>(),
            BookmarksModel.moveDestinations(
                tree.filterNot { it.id == "toolbar" },
                BookmarksSource.ZEN,
                movingId = "bm-2",
                topLevelName = "Bookmarks",
                folderFallback = "Folder",
                toolbarOnly = true,
            ).map { it.id },
        )
    }

    @Test
    fun zenEditRules() {
        val rows = BookmarksModel.rows(zenTree() + root("mobile", link("https://m.example/")), emptySet())
        fun row(id: String) = rows.first { it.id == id }

        assertFalse(BookmarksModel.canMove(BookmarksSource.ZEN, row("mobile")))
        assertTrue(BookmarksModel.canMove(BookmarksSource.ZEN, row("folder-1")))
        assertTrue(BookmarksModel.canMove(BookmarksSource.ZEN, row("bm-2")))
        assertTrue(BookmarksModel.canRename(BookmarksSource.ZEN, row("bm-2")))
        assertFalse(BookmarksModel.canRename(BookmarksSource.ZEN, row("folder-1")))
        assertFalse(BookmarksModel.canDelete(BookmarksSource.ZEN, row("folder-1")))
        assertTrue(BookmarksModel.canDelete(BookmarksSource.ZEN, row("bm-2")))
        assertTrue(BookmarksModel.canRename(BookmarksSource.LOCAL, row("folder-1")))
    }

    @Test
    fun aNewFolderCanBeCreatedInsideTheOpenFolder() = runTest {
        LocalBookmarks.start(context)
        val outer = LocalBookmarks.addFolder("Reading")!!
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val state = newState(scope, StandardTestDispatcher(testScheduler))
        state.start()
        advanceUntilIdle()

        val outerRow = state.state.value.rows.single()
        // The folder's own menu creates inside it, not at the top level.
        state.addFolder("Recipes", outer.id)
        advanceUntilIdle()

        val file = LocalBookmarksFile(File(context.filesDir, "bookmarks.json"))
        assertEquals(listOf("Recipes"), file.children(outer.id).map { it.title })
        assertTrue("the folder stays at the top level", file.children(null).map { it.id } == listOf(outer.id))

        state.toggleExpanded(outer.id)
        assertEquals(listOf("Reading", "Recipes"), state.state.value.rows.map { it.title })
        assertTrue(outerRow.id in state.state.value.expanded)
        scope.cancel()
    }

    @Test
    fun aRefusedMoveIsReportedInsteadOfShownAsDone() = runTest {
        LocalBookmarks.start(context)
        val bookmark = LocalBookmarks.addBookmark("https://loose.example/", "Loose")!!
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val state = newState(scope, StandardTestDispatcher(testScheduler))
        state.start()
        advanceUntilIdle()

        // The destination folder is gone by the time the queued write runs.
        state.move(state.state.value.rows.single(), "gone", index = 0)
        advanceUntilIdle()

        assertEquals(listOf("Loose"), state.state.value.rows.map { it.title })
        assertEquals(bookmark.id, LocalBookmarks.items.value.single().id)
        assertNull(LocalBookmarks.items.value.single().parentId)
        assertTrue("a refused move sets an error", state.state.value.errorRes != null)
        scope.cancel()
    }

    /**
     * A failed Zen write rereads the server to restore the truth. That read is
     * slower than the page: a newer read that lands meanwhile must win, so the
     * older snapshot must never be published over it, and the cache must not
     * count as caught up because of it.
     */
    @Test
    fun aFailedMovesRereadDoesNotPublishOverANewerTree() = runBlocking {
        val server = BookmarkSyncTestServer(testAccountKb, testStorageKeys())
        server.records = zenBookmarkRecords(bookmarkTitle = "One", bookmarkParent = "folder-a")
        previousAuth = AccountStore.authTransport
        previousSync = AccountStore.syncTransport
        signInForTests(context, server)

        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val state = BookmarksState(context, scope, BookmarksSource.ZEN, Dispatchers.IO)
        // Both latches are counted down more than once, so the test can always
        // let a parked read go, even on the way out.
        val parked = CountDownLatch(1)
        val resume = CountDownLatch(1)
        // Set when the parked read is let go, and consumed by the next
        // publication attempt so its completion can be awaited, not slept for.
        val released = AtomicBoolean(false)
        val completed = CountDownLatch(1)
        val held = AtomicBoolean(false)
        try {
            state.start()
            state.refresh()
            awaitUntil("the first tree") { state.state.value.tree.isNotEmpty() }

            // The failed write's reread parks here, holding the older tree.
            BookmarksSyncService.beforeCachePublish = {
                if (held.compareAndSet(false, true)) {
                    parked.countDown()
                    resume.await(5, TimeUnit.SECONDS)
                    released.set(true)
                }
            }
            BookmarksSyncService.afterCachePublish = {
                if (released.compareAndSet(true, false)) completed.countDown()
            }

            state.toggleExpanded("folder-a")
            val row = state.state.value.rows.first { it.id == "b-1" }

            // Zen refuses this write (no writable meta/global), so the page
            // rereads the server to undo its optimistic placement.
            state.move(row, "folder-b")
            assertTrue("the reread never started", parked.await(5, TimeUnit.SECONDS))

            // Another device moved the bookmark: the next read is newer than
            // the parked one, which has already seen the old tree.
            server.records = zenBookmarkRecords(bookmarkTitle = "Two", bookmarkParent = "folder-b")
            state.refresh()
            awaitUntil("the newer tree") {
                BookmarksModel.node(state.state.value.tree, "b-1")?.title == "Two"
            }

            resume.countDown()

            // The parked read is done: its publication attempt ran to the end
            // (and was skipped as older). Everything it could clobber is now
            // settled, so the holder and the cache are read once, not sampled.
            assertTrue("the parked reread never finished", completed.await(5, TimeUnit.SECONDS))
            assertEquals("folder-b", BookmarksModel.parentOf(state.state.value.tree, "b-1"))
            assertEquals("Two", BookmarksModel.node(state.state.value.tree, "b-1")?.title)
            assertEquals(
                "the older read must not overwrite the cache",
                "Two",
                BookmarksSyncService.cachedTree(context)
                    ?.let { BookmarksModel.node(it, "b-1") }?.title,
            )
        } finally {
            resume.countDown()
            scope.cancel()
            BookmarksSyncService.beforeCachePublish = null
            BookmarksSyncService.afterCachePublish = null
        }
    }

    /**
     * The drag flow sends the relation the drop named, not a position read off
     * the page: an element dropped after B stays after B even when the fresh
     * read's order changed (SPEC §7.6 rule 10).
     */
    @Test
    fun aDropAfterASiblingKeepsItsRelationWhenTheFreshOrderChanged() {
        val page = listOf(
            BookmarkNode(
                id = "toolbar",
                kind = BookmarkNodeKind.FOLDER,
                title = "Bookmarks Toolbar",
                isRoot = true,
                children = listOf(
                    BookmarkNode(id = "b-a", kind = BookmarkNodeKind.BOOKMARK, title = "A", url = "https://a.example/"),
                    BookmarkNode(id = "b-b", kind = BookmarkNodeKind.BOOKMARK, title = "B", url = "https://b.example/"),
                    BookmarkNode(id = "b-c", kind = BookmarkNodeKind.BOOKMARK, title = "C", url = "https://c.example/"),
                ),
            ),
        )
        val rows = BookmarksModel.rows(page, setOf("toolbar"))
        val drop = BookmarksModel.dropPlacement(
            rows,
            page,
            BookmarksSource.ZEN,
            "b-a",
            rows.first { it.id == "b-b" },
            BookmarkDropZone.AFTER,
        )
        assertEquals(BookmarkMovePlacement.After("b-b"), drop?.anchor)

        // Another device made the fresh read [A, C, B]; the relation must win.
        val collection = listOf(
            zenFolder("toolbar", "places", "Bookmarks Toolbar", listOf("b-a", "b-c", "b-b")),
            zenBookmark("b-a", "toolbar", "A", "https://a.example/"),
            zenBookmark("b-c", "toolbar", "C", "https://c.example/"),
            zenBookmark("b-b", "toolbar", "B", "https://b.example/"),
        )
        val plan = ZenBookmarksWriter.planMove(
            collection = collection,
            metaGlobal = writableMeta(),
            id = "b-a",
            parentId = "toolbar",
            placement = drop!!.anchor,
            from = "toolbar",
        )
        val record = (plan as BookmarkWritePlan.Post).records.first()
        assertEquals(listOf("b-c", "b-b", "b-a"), (record.get("children") as JSONArray).toStringList())
    }

    /** A5: the lazy list's keys are plain strings, and no two rows share one. */
    @Test
    fun everyRowKeyIsABundleSaveableStringAndUnique() {
        val tree = listOf(
            BookmarkNode(
                id = "toolbar",
                kind = BookmarkNodeKind.FOLDER,
                title = "Bookmarks Toolbar",
                isRoot = true,
                children = listOf(
                    BookmarkNode(
                        id = "empty:f",
                        kind = BookmarkNodeKind.BOOKMARK,
                        title = "Trick",
                        url = "https://trick.example/",
                    ),
                    BookmarkNode(id = "f", kind = BookmarkNodeKind.FOLDER, title = "Empty"),
                ),
            ),
        )
        val rows = BookmarksModel.rows(tree, setOf("toolbar", "f"))
        val keys: List<Any> = rows.map { it.key.listKey }
        assertEquals(rows.size, keys.toSet().size)
        assertEquals(rows.size, keys.count { it is String })
        assertEquals("n:empty:f", BookmarkRowKey("empty:f").listKey)
    }

    /** The tree marks the records it only appends under `unfiled` (rule 2). */
    @Test
    fun anOrphanAppendedUnderUnfiledIsMarked() {
        val tree = ZenBookmarksTree.build(
            listOf(
                JSONObject()
                    .put("id", "unfiled")
                    .put("type", "folder")
                    .put("parentid", "places")
                    .put("title", "unfiled")
                    .put("children", JSONArray().put("b-a")),
                zenBookmark("b-a", "unfiled", "A", "https://a.example/"),
                zenBookmark("b-o", "gone", "O", "https://o.example/"),
            ),
        )
        assertEquals(listOf("b-a", "b-o"), tree.single().children.map { it.id })
        assertEquals(listOf(false, true), tree.single().children.map { it.isAppended })
    }

    /**
     * An orphan `unfiled.children` lists is placed by that edge, not appended:
     * it has a writable sibling slot, so the page must not refuse it.
     */
    @Test
    fun anOrphanListedByUnfiledIsNotMarkedAppended() {
        val tree = ZenBookmarksTree.build(
            listOf(
                JSONObject()
                    .put("id", "unfiled")
                    .put("type", "folder")
                    .put("parentid", "places")
                    .put("title", "unfiled")
                    .put("children", JSONArray().put("b-a").put("b-listed")),
                zenBookmark("b-a", "unfiled", "A", "https://a.example/"),
                zenBookmark("b-listed", "gone", "Listed", "https://listed.example/"),
                zenBookmark("b-o", "gone-too", "O", "https://o.example/"),
            ),
        )
        assertEquals(listOf("b-a", "b-listed", "b-o"), tree.single().children.map { it.id })
        assertEquals(listOf(false, false, true), tree.single().children.map { it.isAppended })
    }

    /** A drop next to an appended orphan would rewrite a record the move does not own. */
    @Test
    fun aDropBesideAnAppendedOrphanIsRefused() {
        val tree = listOf(
            BookmarkNode(
                id = "unfiled",
                kind = BookmarkNodeKind.FOLDER,
                title = "Other Bookmarks",
                isRoot = true,
                children = listOf(
                    BookmarkNode(id = "b-a", kind = BookmarkNodeKind.BOOKMARK, title = "A", url = "https://a.example/"),
                    BookmarkNode(
                        id = "b-orphan",
                        kind = BookmarkNodeKind.BOOKMARK,
                        title = "O",
                        url = "https://o.example/",
                        isAppended = true,
                    ),
                ),
            ),
        )
        val rows = BookmarksModel.rows(tree, setOf("unfiled"))
        val orphan = rows.first { it.id == "b-orphan" }
        assertNull(BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "b-a", orphan, BookmarkDropZone.BEFORE))
        assertNull(BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "b-a", orphan, BookmarkDropZone.AFTER))
    }

    /**
     * A4: two failed moves whose reconciliation reads overlap are both undone
     * when both reads fail. The older read's generation check must not drop
     * its undo: the last failing read applies every pending one.
     */
    @Test
    fun overlappingFailedMovesAreBothUndoneWhenTheirRereadsFail() = runBlocking {
        val server = BookmarkSyncTestServer(testAccountKb, testStorageKeys())
        server.records = zenTwoBookmarkRecords()
        previousAuth = AccountStore.authTransport
        previousSync = AccountStore.syncTransport
        signInForTests(context, server)

        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val state = BookmarksState(context, scope, BookmarksSource.ZEN, Dispatchers.IO)
        val parked = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val reads = AtomicInteger(0)
        try {
            state.start()
            state.refresh()
            awaitUntil("the tree") { state.state.value.tree.isNotEmpty() }
            state.toggleExpanded("folder-a")
            val first = state.state.value.rows.first { it.id == "b-1" }
            val second = state.state.value.rows.first { it.id == "b-2" }

            // Every read fails from now on (the write planning read included);
            // the first recovery read parks so the second one can supersede it.
            server.failBookmarkReads = true
            server.beforeBookmarkRead = {
                if (reads.incrementAndGet() == 2) {
                    parked.countDown()
                    resume.await(5, TimeUnit.SECONDS)
                }
            }

            state.move(first, "folder-b")
            assertTrue("the first reread never started", parked.await(5, TimeUnit.SECONDS))
            state.move(second, "folder-b")

            awaitUntil("both failed moves are undone") {
                BookmarksModel.parentOf(state.state.value.tree, "b-1") == "folder-a" &&
                    BookmarksModel.parentOf(state.state.value.tree, "b-2") == "folder-a"
            }
            // Both came from the same folder at index 0 and 1: the undo must
            // restore their sibling order, not just their parent.
            assertEquals(
                listOf("b-1", "b-2"),
                BookmarksModel.node(state.state.value.tree, "folder-a")?.children?.map { it.id },
            )
        } finally {
            resume.countDown()
            server.beforeBookmarkRead = null
            scope.cancel()
            BookmarksSyncService.beforeCachePublish = null
        }
    }

    /**
     * A failed move must not undo a confirmed one when the cache predates it:
     * the recovery read fails offline, so only the failed move is put back.
     */
    @Test
    fun aFailedMoveDoesNotUndoAConfirmedOneWhenTheCacheIsBehind() = runBlocking {
        val server = BookmarkSyncTestServer(testAccountKb, testStorageKeys())
        server.metaGlobal = writableMeta()
        server.acceptsWrites = true
        server.records = zenTwoBookmarkRecords()
        previousAuth = AccountStore.authTransport
        previousSync = AccountStore.syncTransport
        signInForTests(context, server)

        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val state = BookmarksState(context, scope, BookmarksSource.ZEN, Dispatchers.IO)
        try {
            state.start()
            state.refresh()
            awaitUntil("the tree") { state.state.value.tree.isNotEmpty() }
            state.toggleExpanded("folder-a")
            val confirmed = state.state.value.rows.first { it.id == "b-1" }
            val failed = state.state.value.rows.first { it.id == "b-2" }

            // The page is not active, so the confirmed move is never re-read:
            // the cache still holds the pre-move tree (zenCacheBehind).
            val confirmedWrite = CountDownLatch(1)
            state.onZenWriteConfirmed = { confirmedWrite.countDown() }
            state.move(confirmed, "folder-b")
            // The holder records the confirmed write on its own dispatcher:
            // wait for that, not for the server, which answers first.
            assertTrue(
                "the confirmed move was never recorded",
                confirmedWrite.await(5, TimeUnit.SECONDS),
            )

            server.failBookmarkReads = true
            state.move(failed, "folder-b")

            awaitUntil("the failed move is undone") {
                BookmarksModel.parentOf(state.state.value.tree, "b-2") == "folder-a"
            }
            assertEquals("folder-b", BookmarksModel.parentOf(state.state.value.tree, "b-1"))
        } finally {
            server.beforeBookmarkRead = null
            scope.cancel()
        }
    }

    /**
     * F37/X3: the undo follows the order the moves were applied, not the order
     * their failed writes and reads come back. The second move's failure lands
     * first here, and both rows started from index 0.
     */
    @Test
    fun failedMovesUndoInReverseMoveOrderWhateverOrderTheirFailuresComeBack() = runBlocking {
        val server = BookmarkSyncTestServer(testAccountKb, testStorageKeys())
        server.metaGlobal = writableMeta()
        server.acceptsWrites = true
        server.records = zenThreeBookmarkRecords()
        previousAuth = AccountStore.authTransport
        previousSync = AccountStore.syncTransport
        signInForTests(context, server)

        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val state = BookmarksState(context, scope, BookmarksSource.ZEN, Dispatchers.IO)
        val firstPlanning = CountDownLatch(1)
        val releaseFirstPlanning = CountDownLatch(1)
        val secondRecovery = CountDownLatch(1)
        val releaseSecondRecovery = CountDownLatch(1)
        val reads = AtomicInteger(0)
        try {
            state.start()
            state.refresh()
            awaitUntil("the tree") { state.state.value.tree.isNotEmpty() }
            state.toggleExpanded("folder-a")

            // A confirmed move first: the page is not active, so the cache stays
            // behind it and only the failed moves' undos can put rows back.
            val confirmed = CountDownLatch(1)
            state.onZenWriteConfirmed = { confirmed.countDown() }
            state.move(state.state.value.rows.first { it.id == "b-3" }, "folder-b")
            assertTrue(
                "the confirmed move was never recorded",
                confirmed.await(5, TimeUnit.SECONDS),
            )

            server.failBookmarkReads = true
            server.beforeBookmarkRead = {
                when (reads.incrementAndGet()) {
                    // The first move's own read waits for the second move to
                    // fail: the failures come back in reverse move order.
                    1 -> {
                        firstPlanning.countDown()
                        releaseFirstPlanning.await(5, TimeUnit.SECONDS)
                    }
                    // The second move's recovery read waits for the first one's,
                    // which is the read that applies both undos.
                    3 -> {
                        secondRecovery.countDown()
                        releaseSecondRecovery.await(5, TimeUnit.SECONDS)
                    }
                }
            }

            state.move(state.state.value.rows.first { it.id == "b-1" }, "folder-b")
            assertTrue("the first write's read never started", firstPlanning.await(5, TimeUnit.SECONDS))
            // Re-read the second row: the first move is already out, so it is
            // the folder's first child and records index 0 too.
            val secondRow = state.state.value.rows.first { it.id == "b-2" }
            assertEquals(0, secondRow.indexInParent)
            state.move(secondRow, "folder-b")
            assertTrue("the second recovery read never started", secondRecovery.await(5, TimeUnit.SECONDS))

            // Now let the first move fail: its recovery read undoes both.
            releaseFirstPlanning.countDown()
            awaitUntil("both failed moves are undone") {
                BookmarksModel.parentOf(state.state.value.tree, "b-1") == "folder-a" &&
                    BookmarksModel.parentOf(state.state.value.tree, "b-2") == "folder-a"
            }
            assertEquals(
                listOf("b-1", "b-2"),
                BookmarksModel.node(state.state.value.tree, "folder-a")?.children?.map { it.id },
            )
            assertEquals(
                "the confirmed move keeps its place",
                "folder-b",
                BookmarksModel.parentOf(state.state.value.tree, "b-3"),
            )
        } finally {
            releaseFirstPlanning.countDown()
            releaseSecondRecovery.countDown()
            server.beforeBookmarkRead = null
            scope.cancel()
        }
    }

    /**
     * The undo of a failed move waits while another move is still in flight:
     * both rows left from index 0, and undoing the first alone (its recovery
     * read and a refresh both fail) would bring them back swapped once the
     * second fails too.
     */
    @Test
    fun failedMovesWaitForMovesStillInFlightBeforeUndoing() = runBlocking {
        val server = BookmarkSyncTestServer(testAccountKb, testStorageKeys())
        server.metaGlobal = writableMeta()
        server.acceptsWrites = true
        server.records = zenThreeBookmarkRecords()
        previousAuth = AccountStore.authTransport
        previousSync = AccountStore.syncTransport
        signInForTests(context, server)

        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val state = BookmarksState(context, scope, BookmarksSource.ZEN, Dispatchers.IO)
        val firstPlanning = CountDownLatch(1)
        val releaseFirstPlanning = CountDownLatch(1)
        val secondPlanning = CountDownLatch(1)
        val releaseSecondPlanning = CountDownLatch(1)
        val reads = AtomicInteger(0)
        try {
            state.start()
            state.refresh()
            awaitUntil("the tree") { state.state.value.tree.isNotEmpty() }
            state.toggleExpanded("folder-a")

            // A confirmed move first, so the cache stays behind and only the
            // failed moves' undos can put rows back.
            val confirmed = CountDownLatch(1)
            state.onZenWriteConfirmed = { confirmed.countDown() }
            state.move(state.state.value.rows.first { it.id == "b-3" }, "folder-b")
            assertTrue("the confirmed move was never recorded", confirmed.await(5, TimeUnit.SECONDS))

            server.failBookmarkReads = true
            server.beforeBookmarkRead = {
                when (reads.incrementAndGet()) {
                    1 -> {
                        firstPlanning.countDown()
                        releaseFirstPlanning.await(5, TimeUnit.SECONDS)
                    }
                    2 -> {
                        secondPlanning.countDown()
                        releaseSecondPlanning.await(5, TimeUnit.SECONDS)
                    }
                }
            }

            state.move(state.state.value.rows.first { it.id == "b-1" }, "folder-b")
            assertTrue("the first write's read never started", firstPlanning.await(5, TimeUnit.SECONDS))
            val secondRow = state.state.value.rows.first { it.id == "b-2" }
            assertEquals(0, secondRow.indexInParent)
            state.move(secondRow, "folder-b")
            assertTrue("the second write's read never started", secondPlanning.await(5, TimeUnit.SECONDS))

            // The first move fails, then its recovery read, then a refresh.
            releaseFirstPlanning.countDown()
            awaitUntil("the first recovery read") { reads.get() >= 3 }
            state.refresh()
            awaitUntil("the refresh fails") {
                reads.get() >= 4 && !state.state.value.loading
            }
            assertEquals(
                "the undo waits for the move still in flight",
                "folder-b",
                BookmarksModel.parentOf(state.state.value.tree, "b-1"),
            )

            // The second move fails too: both come back in their old order.
            releaseSecondPlanning.countDown()
            awaitUntil("both failed moves are undone") {
                BookmarksModel.parentOf(state.state.value.tree, "b-1") == "folder-a" &&
                    BookmarksModel.parentOf(state.state.value.tree, "b-2") == "folder-a"
            }
            assertEquals(
                listOf("b-1", "b-2"),
                BookmarksModel.node(state.state.value.tree, "folder-a")?.children?.map { it.id },
            )
        } finally {
            releaseFirstPlanning.countDown()
            releaseSecondPlanning.countDown()
            server.beforeBookmarkRead = null
            scope.cancel()
        }
    }

    /**
     * F52: a recovery read that began before a confirmed move must not publish
     * its older tree over that placement. The cache counts as caught up only
     * for a read that saw the write.
     */
    @Test
    fun aFailedMovesRereadDoesNotPublishOverAConfirmedMove() = runBlocking {
        val server = BookmarkSyncTestServer(testAccountKb, testStorageKeys())
        server.metaGlobal = writableMeta()
        server.records = zenTwoBookmarkRecords()
        previousAuth = AccountStore.authTransport
        previousSync = AccountStore.syncTransport
        signInForTests(context, server)

        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val state = BookmarksState(context, scope, BookmarksSource.ZEN, Dispatchers.IO)
        val parked = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val held = AtomicBoolean(false)
        val released = AtomicBoolean(false)
        val completed = CountDownLatch(1)
        try {
            state.start()
            state.refresh()
            awaitUntil("the tree") { state.state.value.tree.isNotEmpty() }
            state.toggleExpanded("folder-a")

            // The failed write's reread parks after it has read the collection,
            // holding the tree from before the confirmed move below.
            BookmarksSyncService.beforeCachePublish = {
                if (held.compareAndSet(false, true)) {
                    parked.countDown()
                    resume.await(5, TimeUnit.SECONDS)
                    released.set(true)
                }
            }
            BookmarksSyncService.afterCachePublish = {
                if (released.compareAndSet(true, false)) completed.countDown()
            }

            // The write is refused, so the page rereads the server to undo it.
            server.acceptsWrites = false
            state.move(state.state.value.rows.first { it.id == "b-1" }, "folder-b")
            assertTrue("the recovery read never started", parked.await(5, TimeUnit.SECONDS))

            // A confirmed move lands while that read waits to publish.
            server.acceptsWrites = true
            val confirmed = CountDownLatch(1)
            state.onZenWriteConfirmed = { confirmed.countDown() }
            state.move(state.state.value.rows.first { it.id == "b-2" }, "folder-b")
            assertTrue("the confirmed move never landed", confirmed.await(5, TimeUnit.SECONDS))

            resume.countDown()
            assertTrue("the parked reread never finished", completed.await(5, TimeUnit.SECONDS))
            awaitUntil("the failed move is undone without touching the confirmed one") {
                BookmarksModel.parentOf(state.state.value.tree, "b-1") == "folder-a" &&
                    BookmarksModel.parentOf(state.state.value.tree, "b-2") == "folder-b"
            }
        } finally {
            resume.countDown()
            BookmarksSyncService.beforeCachePublish = null
            BookmarksSyncService.afterCachePublish = null
            scope.cancel()
        }
    }

    /** Waits for [condition] on the coroutines' own threads, failing after 5 s. */
    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out waiting for $what")
    }

    /** Both bookmark positions of the fixture: the same records, one move apart. */
    private fun zenBookmarkRecords(bookmarkTitle: String, bookmarkParent: String): List<JSONObject> = listOf(
        zenFolder("toolbar", "places", "Bookmarks Toolbar", listOf("folder-a", "folder-b")),
        zenFolder("folder-a", "toolbar", "Reading", if (bookmarkParent == "folder-a") listOf("b-1") else emptyList()),
        zenFolder("folder-b", "toolbar", "Later", if (bookmarkParent == "folder-b") listOf("b-1") else emptyList()),
        JSONObject()
            .put("id", "b-1")
            .put("type", "bookmark")
            .put("parentid", bookmarkParent)
            .put("title", bookmarkTitle)
            .put("bmkUri", "https://one.example/"),
    )

    private fun zenFolder(id: String, parent: String, title: String, children: List<String>) = JSONObject()
        .put("id", id)
        .put("type", "folder")
        .put("parentid", parent)
        .put("title", title)
        .put("children", JSONArray(children))

    private fun zenBookmark(id: String, parent: String, title: String, url: String) = JSONObject()
        .put("id", id)
        .put("type", "bookmark")
        .put("parentid", parent)
        .put("title", title)
        .put("bmkUri", url)

    /** Two bookmarks in `folder-a`, so two moves can fail independently. */
    private fun zenTwoBookmarkRecords(): List<JSONObject> = listOf(
        zenFolder("toolbar", "places", "Bookmarks Toolbar", listOf("folder-a", "folder-b")),
        zenFolder("folder-a", "toolbar", "Reading", listOf("b-1", "b-2")),
        zenFolder("folder-b", "toolbar", "Later", emptyList()),
        zenBookmark("b-1", "folder-a", "One", "https://one.example/"),
        zenBookmark("b-2", "folder-a", "Two", "https://two.example/"),
    )

    /** The same fixture with a third bookmark, for a confirmed move plus two failed ones. */
    private fun zenThreeBookmarkRecords(): List<JSONObject> = listOf(
        zenFolder("toolbar", "places", "Bookmarks Toolbar", listOf("folder-a", "folder-b")),
        zenFolder("folder-a", "toolbar", "Reading", listOf("b-1", "b-2", "b-3")),
        zenFolder("folder-b", "toolbar", "Later", emptyList()),
        zenBookmark("b-1", "folder-a", "One", "https://one.example/"),
        zenBookmark("b-2", "folder-a", "Two", "https://two.example/"),
        zenBookmark("b-3", "folder-a", "Three", "https://three.example/"),
    )

    /** The `meta/global` payload a writable bookmark collection carries. */
    private fun writableMeta(): String = JSONObject()
        .put("storageVersion", 5)
        .put("engines", JSONObject().put("bookmarks", JSONObject().put("version", 2)))
        .toString()

    private fun JSONArray.toStringList(): List<String> = (0 until length()).map { optString(it) }

    private fun zenTree() = listOf(
        BookmarkNode(
            id = "toolbar",
            kind = BookmarkNodeKind.FOLDER,
            title = "Bookmarks Toolbar",
            isRoot = true,
            children = listOf(
                BookmarkNode(
                    id = "folder-1",
                    kind = BookmarkNodeKind.FOLDER,
                    title = "Reading",
                    children = listOf(
                        BookmarkNode(
                            id = "bm-1",
                            kind = BookmarkNodeKind.BOOKMARK,
                            title = "Zen",
                            url = "https://zen-browser.app/",
                        ),
                    ),
                ),
                BookmarkNode(
                    id = "bm-2",
                    kind = BookmarkNodeKind.BOOKMARK,
                    title = "Mozilla",
                    url = "https://www.mozilla.org/",
                ),
            ),
        ),
    )

    private class StateContext(private val dir: File) : ContextWrapper(null) {
        private val prefs = StatePreferences()

        override fun getApplicationContext(): Context = this

        override fun getFilesDir(): File = dir

        override fun getNoBackupFilesDir(): File = dir

        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    private class StatePreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values

        override fun getString(key: String?, defValue: String?): String? =
            values[key] as? String ?: defValue

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            defValues

        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = StateEditor(values)

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }

    private class StateEditor(private val values: MutableMap<String, Any?>) :
        SharedPreferences.Editor {
        override fun putString(key: String?, value: String?) = apply { values[key ?: ""] = value }

        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
            this.values[key ?: ""] = values
        }

        override fun putInt(key: String?, value: Int) = apply { values[key ?: ""] = value }

        override fun putLong(key: String?, value: Long) = apply { values[key ?: ""] = value }

        override fun putFloat(key: String?, value: Float) = apply { values[key ?: ""] = value }

        override fun putBoolean(key: String?, value: Boolean) = apply { values[key ?: ""] = value }

        override fun remove(key: String?) = apply { values.remove(key) }

        override fun clear() = apply { values.clear() }

        override fun commit(): Boolean = true

        override fun apply() = Unit
    }
}
