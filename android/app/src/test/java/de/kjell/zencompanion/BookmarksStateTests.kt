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
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKind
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
    }

    @After
    fun tearDown() {
        AccountStore.resetForTests()
    }

    @Test
    fun topLevelRowsAndFolderNavigation() = runTest {
        LocalBookmarks.start(context)
        val reading = LocalBookmarks.addFolder("Reading")!!
        LocalBookmarks.addBookmark("https://zen.example/", "Zen", reading.id)
        LocalBookmarks.addBookmark("https://top.example/", "Top")

        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val state = BookmarksState(context, scope, StandardTestDispatcher(testScheduler))
        state.start()
        advanceUntilIdle()

        val top = state.state.value
        assertEquals(BookmarksSource.LOCAL, top.source)
        assertEquals(listOf("Reading", "Top"), top.rows.map { it.title })
        assertNull(top.folderId)
        assertNull(top.folderTitle)

        state.openFolder(top.rows.first())
        assertEquals(listOf("Zen"), state.state.value.rows.map { it.title })
        assertEquals(listOf("Reading"), state.state.value.crumbs.map { it.title })
        assertEquals(
            BookmarkRowKind.BOOKMARK,
            state.state.value.rows.single().kind,
        )

        assertTrue(state.closeFolder())
        assertEquals(listOf("Reading", "Top"), state.state.value.rows.map { it.title })
        assertFalse(state.closeFolder())
        scope.cancel()
    }

    @Test
    fun writesLandInTheFileAndInTheList() = runTest {
        LocalBookmarks.start(context)
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val state = BookmarksState(context, scope, StandardTestDispatcher(testScheduler))
        state.start()
        advanceUntilIdle()

        state.addFolder("Recipes")
        advanceUntilIdle()

        val folderRow = state.state.value.rows.single()
        assertEquals("Recipes", folderRow.title)
        assertEquals(BookmarkRowKind.FOLDER, folderRow.kind)

        state.openFolder(folderRow)
        state.addFolder("Soups")
        advanceUntilIdle()
        assertEquals("Soups", state.state.value.rows.single().title)

        // The same list on disk, as the share sheet would see it.
        val file = LocalBookmarksFile(File(context.filesDir, "bookmarks.json"))
        assertEquals(listOf("Recipes"), file.children(null).map { it.title })
        assertEquals(listOf("Soups"), file.children(folderRow.id).map { it.title })

        state.closeFolder()
        state.rename(folderRow.id, BookmarkRowKind.FOLDER, "Cooking")
        advanceUntilIdle()
        assertEquals(listOf("Cooking"), state.state.value.rows.map { it.title })

        state.delete(folderRow.id, BookmarkRowKind.FOLDER)
        advanceUntilIdle()
        assertTrue(state.state.value.rows.isEmpty())
        assertTrue(file.items().isEmpty())
        scope.cancel()
    }

    @Test
    fun aFolderIsCreatedInTheFolderTheReaderConfirmedIt() = runTest {
        LocalBookmarks.start(context)
        val outer = LocalBookmarks.addFolder("Outer")!!
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val state = BookmarksState(context, scope, StandardTestDispatcher(testScheduler))
        state.start()
        advanceUntilIdle()

        state.openFolder(state.state.value.rows.single())
        // The reader confirms inside Outer, then walks back out before the
        // queued file edit runs: the new folder still belongs in Outer.
        state.addFolder("Inner")
        state.closeFolder()
        advanceUntilIdle()

        val file = LocalBookmarksFile(File(context.filesDir, "bookmarks.json"))
        assertEquals(listOf("Inner"), file.children(outer.id).map { it.title })
        assertTrue(file.children(null).none { it.title == "Inner" })
        scope.cancel()
    }

    @Test
    fun moveDestinationsLeaveOutTheFolderBeingMoved() {
        val file = LocalBookmarksFile(File(temporary.newFolder("plain"), "bookmarks.json"))
        val outer = file.addFolder("Outer")
        val inner = file.addFolder("Inner", outer.id)
        file.addFolder("Other")

        val destinations = BookmarksModel.folderEntries(
            items = file.items(),
            excludeSubtreeOf = outer.id,
            topLevelName = "Bookmarks",
        )

        assertNull(destinations.first().id)
        assertEquals(listOf("Bookmarks", "Other"), destinations.map { it.name })

        val rows = BookmarksModel.folderEntries(file.items(), topLevelName = "Bookmarks")
        assertEquals(listOf("Bookmarks", "Outer", "Inner", "Other"), rows.map { it.name })
    }

    @Test
    fun zenTreeRowsAndTrail() {
        val tree = listOf(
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

        val roots = BookmarksModel.zenRows(tree, null)
        assertEquals(listOf("Bookmarks Toolbar"), roots.map { it.title })
        assertEquals(BookmarkRowKind.FOLDER, roots.single().kind)

        val rows = BookmarksModel.zenRows(tree, "toolbar")
        assertEquals(listOf("Reading", "Mozilla"), rows.map { it.title })
        assertEquals("https://www.mozilla.org/", rows.last().url)

        val crumbs = BookmarksModel.zenPath(tree, "folder-1")
        assertEquals(listOf("Bookmarks Toolbar", "Reading"), crumbs.map { it.title })
        assertNull(BookmarksModel.parentOf(listOf(crumbs.first())))
    }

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
