package de.kjell.zencompanion

import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.data.DemoBookmarks
import de.kjell.zencompanion.data.DemoCatalog
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarkSaveResult
import de.kjell.zencompanion.sync.ZenSpaces
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ports of `DemoCatalogTests.swift`. */
class DemoCatalogTests {
    @Test
    fun snapshotCoversCoreSurfaces() {
        val snap = DemoCatalog.snapshot
        assertTrue(snap.spaces.size >= 3)
        assertTrue(snap.spaces.any { it.pinned.isNotEmpty() })
        assertTrue(snap.spaces.any { it.tabs.isNotEmpty() })
        assertTrue(
            snap.spaces.any { space ->
                space.pinned.any { it is ZenSpaces.ZenItem.Folder }
            },
        )
        assertTrue(
            snap.spaces.any { space ->
                space.pinned.any { it is ZenSpaces.ZenItem.Split }
            },
        )
        assertEquals(snap.spaces.size, snap.essentials.size)
        assertTrue(
            snap.spaces.any { space ->
                space.pinned.any { item ->
                    item is ZenSpaces.ZenItem.Folder &&
                        !(item.folder.subfolders ?: emptyList()).isEmpty()
                }
            },
        )
    }

    @Test
    fun activityHasHistory() {
        assertFalse(DemoCatalog.activity.history.isEmpty())
    }

    @Test
    fun legacyAccountDecodesWithoutDemoFlag() {
        val json = JSONObject(
            """{"email":"a@b.c","uid":"u","sessionTokenHex":"aa","kBHex":"bb"}""",
        )
        val snap = AccountStore.AccountSnapshot.fromJSON(json)!!
        assertFalse(snap.isDemo)
        assertEquals("a@b.c", snap.email)
    }

    @Test
    fun demoAccountRoundTrips() {
        val snap = AccountStore.AccountSnapshot.fromJSON(DemoCatalog.account.toJSON())!!
        assertTrue(snap.isDemo)
        assertEquals("demo", snap.uid)
    }

    @Test
    fun snapshotCacheKeepsNestedFolders() {
        val encoded = ZenSpaces.encodeSnapshot(DemoCatalog.snapshot)
        val decoded = ZenSpaces.decodeSnapshot(encoded)!!
        val nested = decoded.spaces
            .flatMap { it.pinned }
            .filterIsInstance<ZenSpaces.ZenItem.Folder>()
            .flatMap { it.folder.subfolders ?: emptyList() }
        assertTrue(nested.any { it.id == "demo-folder-specs" })
        assertEquals(3, decoded.essentials.size)
    }

    @Test
    fun demoBookmarksMirrorTheZenSource() {
        val tree = DemoBookmarks().tree()
        assertEquals(listOf("toolbar", "mobile"), tree.map { it.id })
        assertTrue(tree.all { it.isRoot })
        assertEquals("Bookmarks Toolbar", tree[0].title)
        assertEquals("Mobile Bookmarks", tree[1].title)

        val toolbar = flattenBookmarks(listOf(tree[0]))
        assertEquals(
            listOf(
                "https://zen-browser.app",
                "https://www.mozilla.org",
                "https://developer.mozilla.org",
                "https://news.ycombinator.com",
            ),
            toolbar.mapNotNull { it.url },
        )
        val reading = toolbar.first { it.id == "demo-folder-reading" }
        assertEquals("Reading", reading.title)
        assertEquals(BookmarkNodeKind.FOLDER, reading.kind)
        assertEquals(listOf("https://www.wikipedia.org", "https://www.weather.gov"), tree[1].children.map { it.url })
    }

    @Test
    fun demoBookmarksMutateInMemoryOnly() {
        val demo = DemoBookmarks()
        assertEquals(BookmarkSaveResult.ALREADY_SAVED, demo.add("https://www.mozilla.org", "Duplicate"))
        assertEquals(BookmarkSaveResult.SAVED, demo.add("https://example.com/", "Example"))
        assertTrue(demo.bookmark("https://example.com/") != null)

        assertTrue(demo.rename("demo-bm-hn", "HN"))
        assertEquals("HN", demo.bookmark("https://news.ycombinator.com")!!.title)

        // A folder is not deletable; its bookmarks are.
        assertFalse(demo.delete("demo-folder-reading"))
        assertTrue(demo.delete("demo-bm-weather"))
        assertNull(demo.bookmark("https://www.weather.gov"))
    }

    @Test
    fun demoBookmarksAddIntoAFolderAndMove() {
        val demo = DemoBookmarks()
        assertEquals(BookmarkSaveResult.SAVED, demo.add("https://folder.example/", "In folder", "demo-folder-reading"))
        val reading = flattenBookmarks(demo.tree()).first { it.id == "demo-folder-reading" }
        assertEquals("https://folder.example/", reading.children.last().url)

        // Into the folder at the front, then out again.
        assertTrue(demo.move("demo-bm-hn", "demo-folder-reading", 0))
        val moved = flattenBookmarks(demo.tree()).first { it.id == "demo-folder-reading" }
        assertEquals("demo-bm-hn", moved.children.first().id)

        // A folder never goes into itself, and an unknown target is refused.
        assertFalse(demo.move("demo-folder-reading", "demo-folder-reading"))
        assertFalse(demo.move("demo-bm-hn", "missing"))
    }

    private fun flattenBookmarks(nodes: List<BookmarkNode>): List<BookmarkNode> =
        nodes + nodes.flatMap { flattenBookmarks(it.children) }
}
