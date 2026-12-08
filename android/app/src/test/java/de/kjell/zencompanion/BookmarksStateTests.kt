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
import de.kjell.zencompanion.ui.bookmarks.BookmarkDropPlacement
import de.kjell.zencompanion.ui.bookmarks.BookmarkDropZone
import de.kjell.zencompanion.ui.bookmarks.BookmarkGroupEdge
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKind
import de.kjell.zencompanion.ui.bookmarks.BookmarksExpansion
import de.kjell.zencompanion.ui.bookmarks.BookmarksModel
import de.kjell.zencompanion.ui.bookmarks.BookmarksState
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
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
        AccountStore.resetForTests()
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
