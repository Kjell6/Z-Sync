package de.kjell.zencompanion

import de.kjell.zencompanion.data.CustomEssential
import de.kjell.zencompanion.data.SearchEssential
import de.kjell.zencompanion.data.SearchEssentialsSource
import de.kjell.zencompanion.data.SearchEssentialsState
import de.kjell.zencompanion.data.SearchEssentialsStore
import de.kjell.zencompanion.sync.ZenSpaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The essentials row in the search layer: its grid rule, where its tiles come
 * from, and how the custom set recognises a page. Same cases as iOS's
 * `SearchEssentialsTests`.
 */
class SearchEssentialsTests {
    private fun tab(id: String) = ZenSpaces.ZenTab(id = id, url = "https://$id.example", title = id)

    private fun space(id: String, containerGuid: String? = null) = ZenSpaces.ZenSpace(
        id = id,
        name = id,
        icon = null,
        containerGuid = containerGuid,
        theme = null,
        pinned = emptyList(),
    )

    @Test
    fun columnsKeepAtMostFiveAndEvenRows() {
        val expected = mapOf(0 to 1, 1 to 1, 4 to 4, 5 to 5, 6 to 3, 7 to 4, 8 to 4, 9 to 5, 10 to 5, 11 to 4, 15 to 5, 20 to 5)
        for ((count, columns) in expected) {
            assertEquals("$count items", columns, SearchEssentialsStore.columnCount(count))
        }
    }

    @Test
    fun signedOutAlwaysShowsCustom() {
        val state = SearchEssentialsState(storedSource = SearchEssentialsSource.ZEN)
        assertEquals(SearchEssentialsSource.CUSTOM, state.source(signedIn = false))
        assertEquals(SearchEssentialsSource.ZEN, state.source(signedIn = true))
    }

    @Test
    fun signedInDefaultsToZen() {
        val state = SearchEssentialsState()
        assertEquals(SearchEssentialsSource.ZEN, state.source(signedIn = true))
        assertFalse(state.acceptsAdditions(signedIn = true))
        assertTrue(state.acceptsAdditions(signedIn = false))
    }

    @Test
    fun turnedOffShowsNothingAndTakesNoAdditions() {
        val state = SearchEssentialsState(
            enabled = false,
            custom = listOf(CustomEssential(url = "https://a.example", title = "A")),
        )
        assertTrue(state.tiles(ZenSpaces.ZenSnapshot(emptyList()), signedIn = false).isEmpty())
        assertFalse(state.acceptsAdditions(signedIn = false))
    }

    @Test
    fun sharedModeShowsEverySetAndNoContainers() {
        val snapshot = ZenSpaces.ZenSnapshot(
            listOf(space("a"), space("b", "work")),
            mapOf("default" to listOf(tab("x")), "work" to listOf(tab("y"))),
            0L,
            false,
        )
        val tiles = SearchEssentialsState().tiles(snapshot, signedIn = true)
        assertEquals(listOf("https://x.example", "https://y.example"), tiles.map { it.url })
        assertTrue(SearchEssentialsStore.containers(snapshot).isEmpty())
    }

    @Test
    fun containerModeShowsTheChosenContainer() {
        val snapshot = ZenSpaces.ZenSnapshot(
            listOf(space("Home"), space("Work", "work"), space("Office", "work")),
            mapOf("default" to listOf(tab("x")), "work" to listOf(tab("y"))),
            0L,
            true,
        )
        assertEquals(listOf("https://x.example"), SearchEssentialsState().tiles(snapshot, true).map { it.url })

        val containers = SearchEssentialsStore.containers(snapshot)
        assertEquals(listOf("default", "work"), containers.map { it.key })
        assertEquals("Work, Office", containers.last().spaceNames)

        val work = SearchEssentialsState(zenContainer = "work")
        assertEquals(listOf("https://y.example"), work.tiles(snapshot, true).map { it.url })
        assertEquals("default", SearchEssentialsState(zenContainer = "gone").resolvedContainer(snapshot))
    }

    @Test
    fun aPageMatchesAcrossSchemeWwwSlashAndFragment() {
        val state = SearchEssentialsState(custom = listOf(CustomEssential(url = "https://www.example.com/", title = "")))
        assertTrue(state.containsCustom("http://example.com#top"))
        assertTrue(state.containsCustom("https://example.com"))
        assertFalse(state.containsCustom("https://example.com/other"))
    }

    @Test
    fun aCustomEssentialWithoutNameShowsItsHost() {
        assertEquals("github.com", CustomEssential(url = "https://github.com", title = " ").displayTitle)
    }

    @Test
    fun aTileWithoutIconShowsTheFirstLetter() {
        assertEquals("W", SearchEssential.of(CustomEssential(url = "https://www.example.com", title = "wiki")).initial)
        assertEquals("E", SearchEssential.of(CustomEssential(url = "https://www.example.com", title = "")).initial)
    }

    @Test
    fun addressesJavaUriRefusesStillMatch() {
        // A WebView leaves | in a query unescaped; an underscore host has no
        // java.net.URI host. Neither may collapse into another site's key.
        assertEquals("fonts.example.com/css?family=a|b", SearchEssentialsStore.matchKey("https://fonts.example.com/css?family=a|b"))
        assertFalse(SearchEssentialsStore.matchKey("https://a_b.example.com/") == SearchEssentialsStore.matchKey("https://c_d.other.org/"))
        assertEquals("a_b.example.com", SearchEssentialsStore.hostOf("https://user@a_b.example.com:8080/x?y#z"))
    }
}
