package de.kjell.zencompanion

import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.widget.EssentialsLayout
import de.kjell.zencompanion.widget.SpaceWidgetChoice
import de.kjell.zencompanion.widget.WidgetData
import de.kjell.zencompanion.widget.WidgetLink
import de.kjell.zencompanion.widget.WidgetPublisher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetTests {
    @Test
    fun linksRoundTrip() {
        val links = listOf(
            WidgetLink.Search,
            WidgetLink.Tabs,
            WidgetLink.Spaces,
            WidgetLink.Bookmarks,
            WidgetLink.Essentials,
            WidgetLink.Space("{a1b2-c3}"),
            WidgetLink.Open("https://example.com/a?b=c&d=e#f"),
        )
        for (link in links) assertEquals(link, WidgetLink.parse(link.uri))
    }

    @Test
    fun linksMatchIOS() {
        assertEquals("tara://widget/search", WidgetLink.Search.uri)
        assertEquals(WidgetLink.Space("work"), WidgetLink.parse("tara://widget/space?id=work"))
        // The app's older scheme is accepted the same way.
        assertEquals(WidgetLink.Tabs, WidgetLink.parse("zsync://widget/tabs"))
    }

    @Test
    fun otherLinksAreNotWidgetLinks() {
        assertNull(WidgetLink.parse(null))
        assertNull(WidgetLink.parse("https://widget/search"))
        assertNull(WidgetLink.parse("tara://open?url=https%3A%2F%2Fexample.com"))
        assertNull(WidgetLink.parse("tara://widget/unknown"))
        assertNull(WidgetLink.parse("tara://widget/space"))
        // Only web pages open from a widget.
        assertNull(WidgetLink.parse("tara://widget/open?url=javascript%3Aalert(1)"))
        assertNull(WidgetLink.parse("tara://widget/open?url=file%3A%2F%2F%2Fetc"))
    }

    @Test
    fun appColumnsFollowTheApp() {
        assertEquals(listOf(4), EssentialsLayout.chunk(4, EssentialsLayout.appColumns(4)))
        assertEquals(listOf(3, 2), EssentialsLayout.chunk(5, EssentialsLayout.appColumns(5)))
        assertEquals(listOf(4, 4), EssentialsLayout.chunk(8, EssentialsLayout.appColumns(8)))
    }

    @Test
    fun smallWidgetFillsItsHeightWithoutTallTiles() {
        // Five in a square: two columns, 2 + 2 + 1, as agreed for the small widget.
        assertEquals(listOf(2, 2, 1), EssentialsLayout.fillingRows(5, 138f, 138f, 8f))
        assertEquals(listOf(1), EssentialsLayout.fillingRows(1, 138f, 138f, 8f))
        assertEquals(emptyList<Int>(), EssentialsLayout.fillingRows(0, 138f, 138f, 8f))
    }

    @Test
    fun dataSurvivesTheFile() {
        val data = WidgetData(
            essentials = listOf(WidgetData.Essential("custom:1", "https://github.com", "GitHub", "e_1.png", false, "G")),
            signedIn = true,
            spaces = listOf(
                WidgetData.Space("s1", "Work", "s_1.png", true, "b_1.png", true),
                WidgetData.Space("s2", "Plain", null, false, null, null),
            ),
        )
        assertEquals(data, WidgetData.fromJson(data.toJson()))
    }

    @Test
    fun pickedSpacesKeepEveryId() {
        val ids = listOf("{work,personal}", "a\nb", "plain")
        assertEquals(ids, SpaceWidgetChoice.decode(SpaceWidgetChoice.encode(ids)))
        assertEquals(emptyList<String>(), SpaceWidgetChoice.decode(null))
    }

    @Test
    fun anotherPrimaryColourRedrawsTheSpace() {
        fun key(primary: Int): String {
            val dots = listOf(ZenSpaces.ZenColorValue(1.0, 0.0, 0.0), ZenSpaces.ZenColorValue(0.0, 0.0, 1.0)).mapIndexed { index, color ->
                ZenSpaces.ZenThemeDot(color = color, isPrimary = index == primary)
            }
            val theme = ZenSpaces.ZenSpaceTheme("gradient", dots, opacity = 1.0, texture = null, lightness = null)
            val space = ZenSpaces.ZenSpace("a", "Work", icon = null, containerGuid = null, theme = theme, pinned = emptyList())
            return WidgetPublisher.key(emptyList(), signedIn = true, spaces = listOf(space))
        }
        assertEquals(key(0), key(0))
        assertNotEquals(key(0), key(1))
    }
}
