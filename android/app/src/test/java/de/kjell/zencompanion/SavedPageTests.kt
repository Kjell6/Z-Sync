package de.kjell.zencompanion

import de.kjell.zencompanion.data.PageAddress
import de.kjell.zencompanion.data.SavedPage
import de.kjell.zencompanion.sync.ZenSpaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The same cases as iOS's `SavedPageTests`. */
class SavedPageTests {
    @Test
    fun theSameLink() {
        val pairs = listOf(
            "https://example.com/a" to "https://example.com/a",
            "http://www.Example.com/a/" to "https://example.com/a",
            "https://example.com" to "https://example.com/",
            "https://example.com:443/a" to "https://example.com/a",
            "https://example.com/a#history" to "https://example.com/a",
            "https://example.com/a#:~:text=one%20two" to "https://example.com/a",
            "https://example.com/a?" to "https://example.com/a",
            "https://example.com/a?utm_source=x&utm_medium=y" to "https://example.com/a",
            "https://example.com/a?id=1&fbclid=abc" to "https://example.com/a?id=1",
            "https://www.instagram.com/p/AbC/?igsh=xyz==" to "https://www.instagram.com/p/AbC/",
            "https://youtu.be/AbC?si=xyz" to "https://youtu.be/AbC",
            "https://open.spotify.com/track/1?si=xyz" to "https://open.spotify.com/track/1",
            "https://x.com/a/status/1?s=20&t=xyz" to "https://x.com/a/status/1",
            "https://de.wikipedia.org/wiki/K\u00f6ln" to "https://de.wikipedia.org/wiki/K%c3%b6ln",
            "https://example.com/a?q=a|b" to "https://www.example.com/a?q=a%7Cb",
            "https://example.com/a?q[]={\"b c\"}" to "https://example.com/a?q%5B%5D=%7B%22b%20c%22%7D",
        )
        for ((left, right) in pairs) {
            assertNotEquals(left, "", PageAddress.key(left))
            assertEquals("$left is $right", PageAddress.key(left), PageAddress.key(right))
        }
    }

    @Test
    fun differentLinks() {
        val pairs = listOf(
            "https://www.youtube.com/watch?v=one" to "https://www.youtube.com/watch?v=two",
            "https://www.youtube.com/watch?v=one&t=30" to "https://www.youtube.com/watch?v=one",
            "https://example.com/a" to "https://example.com/b",
            "https://example.com/a" to "https://example.com",
            "https://example.com/aBc" to "https://example.com/abc",
            "https://a.example.com/" to "https://example.com/",
            "https://example.com:8443/a" to "https://example.com/a",
            "https://example.com/#/inbox" to "https://example.com/#/settings",
            "https://docs.example.com/d#gid=1" to "https://docs.example.com/d#gid=2",
            // Only YouTube's, Spotify's and X's own short names are share marks.
            "https://example.com/a?si=1" to "https://example.com/a",
            "https://example.com/a?s=1" to "https://example.com/a",
            "https://notx.com/a?s=1" to "https://notx.com/a",
            "ftp://example.com/a" to "https://example.com/a",
        )
        for ((left, right) in pairs) {
            assertNotEquals("$left is not $right", PageAddress.key(left), PageAddress.key(right))
        }
    }

    private val link = "https://example.com/a"

    private fun tab(id: String, url: String = link) = ZenSpaces.ZenTab(id, url, id)

    private fun space(
        id: String,
        vararg pinned: ZenSpaces.ZenItem,
        tabs: List<ZenSpaces.ZenItem> = emptyList(),
        container: String? = null,
    ) = ZenSpaces.ZenSpace(id, id, null, container, null, pinned.toList(), tabs)

    @Test
    fun foldersAndSplitsCountNormalTabsAndLiveFoldersDoNot() {
        val nested = ZenSpaces.ZenFolder(
            "f", "f", null, emptyList(),
            subfolders = listOf(ZenSpaces.ZenFolder("g", "g", null, listOf(tab("t")))),
        )
        val live = ZenSpaces.ZenFolder(
            "l", "l", null, listOf(tab("t")), live = ZenSpaces.ZenLiveFolder("rss", null),
        )
        val split = ZenSpaces.ZenSplit("s", null, listOf(tab("o", "https://o.example"), tab("t")))
        val snapshot = ZenSpaces.ZenSnapshot(
            listOf(
                space("root", ZenSpaces.ZenItem.Tab(tab("t"))),
                space("folder", ZenSpaces.ZenItem.Folder(nested)),
                space("split", ZenSpaces.ZenItem.Split(split)),
                space("normal", tabs = listOf(ZenSpaces.ZenItem.Tab(tab("t")))),
                space("live", ZenSpaces.ZenItem.Folder(live)),
                space("other", ZenSpaces.ZenItem.Tab(tab("t", "https://example.com/b"))),
            ),
        )
        assertEquals(
            mapOf("root" to SavedPage.PINNED, "folder" to SavedPage.PINNED, "split" to SavedPage.PINNED),
            SavedPage.places(link, snapshot),
        )
    }

    /** Essentials count where the space shows them. */
    @Test
    fun essentialsCountInTheSpacesThatShowThem() {
        val snapshot = ZenSpaces.ZenSnapshot(
            listOf(space("work", container = "c1"), space("home", container = "c2")),
            essentials = mapOf("c1" to listOf(tab("e"))),
            fetchedAtMillis = 0L,
            separateEssentialsPref = true,
        )
        assertEquals(mapOf("work" to SavedPage.ESSENTIAL), SavedPage.places(link, snapshot))
        assertEquals(
            mapOf("work" to SavedPage.ESSENTIAL, "home" to SavedPage.ESSENTIAL),
            SavedPage.places(link, snapshot.copy(separateEssentialsPref = false)),
        )
    }
}
