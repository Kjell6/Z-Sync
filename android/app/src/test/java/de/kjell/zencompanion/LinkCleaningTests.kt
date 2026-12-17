package de.kjell.zencompanion

import de.kjell.zencompanion.data.LinkCleaner
import de.kjell.zencompanion.data.LinkCleaning
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkCleaningTests {
    /** The cases both apps share: `shared/contract/protection/link-cleaning.json`. */
    @Test
    fun linkCleaningFollowsTheSharedCases() {
        val stream = javaClass.classLoader!!.getResourceAsStream("link-cleaning.json")!!
        val root = JSONObject(stream.use { String(it.readBytes(), Charsets.UTF_8) })
        assertEquals(1, root.getInt("contract"))
        assertEquals("link-cleaning", root.getString("id"))
        val cases = root.getJSONArray("cases")
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val expected = if (case.isNull("expect")) null else case.getString("expect")
            assertEquals(case.getString("name"), expected, LinkCleaning.clean(case.getString("url")))
        }
    }

    private var now = 1_000_000L
    private val cleaner = LinkCleaner { now }
    private val tracked = "https://example.com/a?fbclid=1"
    private val clean = "https://example.com/a"
    private val everywhere: (String?) -> Boolean = { true }

    @Test
    fun aTrackedLinkLoadsCleaned() {
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
        assertNull(cleaner.cleaned(clean, everywhere))
    }

    @Test
    fun aSiteWithBlockingOffIsLeftAlone() {
        assertNull(cleaner.cleaned(tracked) { it != "example.com" })
        // The page behind a redirect counts too.
        assertNull(cleaner.cleaned("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2F") { it != "example.com" })
    }

    @Test
    fun aSiteThatSendsTheReaderBackGetsTheTrackedAddress() {
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
        // The site redirects to the tracked address again: it loads as it is.
        assertNull(cleaner.cleaned(tracked, everywhere))
        // Later, the same link is cleaned again.
        now += 60_000
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
    }

    @Test
    fun turningBlockingOffBringsBackTheLinkAsItWas() {
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
        // Still on: the page stays.
        assertNull(cleaner.original("$clean#top", everywhere))
        // Off for the site: the original loads, and is let through once.
        assertEquals(tracked, cleaner.original("$clean#top") { false })
        now += 60_000
        assertNull(cleaner.cleaned(tracked, everywhere))
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
    }

    @Test
    fun anotherPageHasNoOriginalToGoBackTo() {
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
        assertNull(cleaner.original("https://other.example/", { false }))
        assertNull(LinkCleaner { now }.original(clean) { false })
    }
}
