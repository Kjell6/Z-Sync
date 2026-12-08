package de.kjell.zencompanion

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.LocalBookmarks
import de.kjell.zencompanion.data.LocalBookmarksFile
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.data.localBookmarkTree
import de.kjell.zencompanion.sync.BookmarksSyncService
import de.kjell.zencompanion.sync.SyncHttpTransport
import de.kjell.zencompanion.ui.bookmarks.BookmarkDropPlacement
import de.kjell.zencompanion.ui.bookmarks.BookmarkDropZone
import de.kjell.zencompanion.ui.bookmarks.BookmarkGroupEdge
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKey
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKind
import de.kjell.zencompanion.ui.bookmarks.BookmarksExpansion
import de.kjell.zencompanion.ui.bookmarks.BookmarksModel
import de.kjell.zencompanion.ui.bookmarks.BookmarksState
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
        // The child sits in the folder's group, not indented in its own row.
        assertEquals(1, open[1].depth)
        assertEquals(BookmarkRowKind.BOOKMARK, open[1].kind)
        assertEquals(listOf(BookmarkGroupEdge(top = true, bottom = true)), open[1].groups)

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
    fun anOpenEmptyFolderShowsAnEmptyRow() {
        val tree = listOf(
            BookmarkNode(id = "f", kind = BookmarkNodeKind.FOLDER, title = "Empty"),
        )
        val rows = BookmarksModel.rows(tree, setOf("f"))
        assertEquals(listOf(BookmarkRowKind.FOLDER, BookmarkRowKind.EMPTY), rows.map { it.kind })
        assertEquals("f", rows.last().parentId)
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
            BookmarkDropPlacement("folder-1", null),
            BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "bm-2", row("folder-1"), BookmarkDropZone.INTO),
        )
        // Before a sibling: its index, counted without the dragged row.
        assertEquals(
            BookmarkDropPlacement("toolbar", 0),
            BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "bm-2", row("folder-1"), BookmarkDropZone.BEFORE),
        )
        // A folder never goes into itself or its own child.
        assertNull(
            BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "folder-1", row("bm-1"), BookmarkDropZone.BEFORE),
        )
        // Zen roots never move, and nothing lands at the Zen top level.
        assertNull(
            BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "toolbar", row("bm-2"), BookmarkDropZone.BEFORE),
        )
        assertNull(
            BookmarksModel.dropPlacement(rows, tree, BookmarksSource.ZEN, "bm-2", row("toolbar"), BookmarkDropZone.BEFORE),
        )
    }

    @Test
    fun zenEditRules() {
        val rows = BookmarksModel.rows(zenTree(), setOf("toolbar"))
        fun row(id: String) = rows.first { it.id == id }

        assertFalse(BookmarksModel.canMove(BookmarksSource.ZEN, row("toolbar")))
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

    @Test
    fun anEmptyFolderLineHasItsOwnKey() {
        // A bookmark id may be spelled like the old placeholder key; the empty
        // folder's line must still be a different row.
        val tree = listOf(
            BookmarkNode(
                id = "empty:f",
                kind = BookmarkNodeKind.BOOKMARK,
                title = "Trick",
                url = "https://trick.example/",
            ),
            BookmarkNode(id = "f", kind = BookmarkNodeKind.FOLDER, title = "Empty"),
        )
        val rows = BookmarksModel.rows(tree, setOf("f"))
        assertEquals(3, rows.size)
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
        assertEquals(
            listOf(BookmarkRowKind.BOOKMARK, BookmarkRowKind.FOLDER, BookmarkRowKind.EMPTY),
            rows.map { it.kind },
        )
        assertEquals("https://trick.example/", rows.first().url)
    }

    @Test
    fun aDragKeyNamesTheBookmarkNotTheEmptyLine() {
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
            BookmarkNode(id = "target", kind = BookmarkNodeKind.FOLDER, title = "Target", isRoot = true),
        )
        val rows = BookmarksModel.rows(tree, setOf("toolbar", "f"))
        val dragged = rows.first { it.key == BookmarkRowKey.Node("empty:f") }
        val target = rows.first { it.id == "target" }

        val placement = BookmarksModel.dropPlacement(
            rows,
            tree,
            BookmarksSource.ZEN,
            dragged.key,
            target,
            BookmarkDropZone.INTO,
        )

        assertEquals(BookmarkDropPlacement("target", null), placement)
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
                }
            }

            state.toggleExpanded("toolbar")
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

            // The parked snapshot must not replace the newer one, not even a
            // moment later.
            repeat(10) {
                delay(30)
                assertEquals("folder-b", BookmarksModel.parentOf(state.state.value.tree, "b-1"))
                assertEquals("Two", BookmarksModel.node(state.state.value.tree, "b-1")?.title)
            }
        } finally {
            resume.countDown()
            scope.cancel()
            BookmarksSyncService.beforeCachePublish = null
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
