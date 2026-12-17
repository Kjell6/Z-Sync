package de.kjell.zencompanion

import de.kjell.zencompanion.data.LinkCleaner
import de.kjell.zencompanion.data.LinkCleaning
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertNull(cleaner.original("$clean#top", allowed = everywhere))
        // Off for the site: the original loads, and is let through once.
        assertEquals(tracked, cleaner.original("$clean#top") { false })
        now += 60_000
        assertNull(cleaner.cleaned(tracked, everywhere))
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
    }

    @Test
    fun anotherPageHasNoOriginalToGoBackTo() {
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
        assertNull(cleaner.original("https://other.example/") { false })
        assertNull(LinkCleaner { now }.original(clean) { false })
    }

    @Test
    fun httpsOnlyKeepsTheWayBackAndTheLoopGuard() {
        val plain = "http://example.com/a?fbclid=1"
        assertEquals("http://example.com/a", cleaner.cleaned(plain, everywhere))
        // HTTPS-only sends it back over https://: still the same address.
        assertNull(cleaner.cleaned("https://example.com/a?fbclid=1", everywhere))
        assertEquals(plain, cleaner.original("https://example.com/a") { false })
    }

    @Test
    fun withoutBlockingOnlyTheSamePageComesBack() {
        val wrapper = "https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2F"
        assertEquals("https://example.com/", cleaner.cleaned(wrapper, everywhere))
        // Reload without blocking: the redirect link would leave the page.
        assertNull(cleaner.original("https://example.com/", samePageOnly = true) { false })
        assertEquals(wrapper, cleaner.original("https://example.com/") { false })
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
        assertEquals(tracked, cleaner.original(clean, samePageOnly = true) { false })
    }

    @Test
    fun aRedirectLinkOnItsOwnSiteIsNotTheSamePage() {
        val wrapper = "https://www.google.com/url?q=https%3A%2F%2Fwww.google.com%2Fsearch%3Fq%3Dcats"
        assertEquals("https://www.google.com/search?q=cats", cleaner.cleaned(wrapper, everywhere))
        assertNull(cleaner.original("https://www.google.com/search?q=cats", samePageOnly = true) { false })
        // A wrapper that leads to its own path is still a wrapper.
        val samePath = "https://www.google.com/url?q=https%3A%2F%2Fwww.google.com%2Furl%3Ffoo%3Dbar"
        assertEquals("https://www.google.com/url?foo=bar", cleaner.cleaned(samePath, everywhere))
        assertNull(cleaner.original("https://www.google.com/url?foo=bar", samePageOnly = true) { false })
    }

    @Test
    fun aBlockedCleaningIsJudgedAnewAndTheCleanedLoadIsNotCleanedAgain() {
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
        assertNull(cleaner.cleaned(clean, everywhere))
        cleaner.forget()
        assertEquals(clean, cleaner.cleaned(tracked, everywhere))
    }

    @Test
    fun anIPv6HostKeepsItsBrackets() {
        assertEquals("[2001:db8::1]", LinkCleaning.host("https://[2001:db8::1]:8443/a?fbclid=1"))
        assertEquals("example.com", LinkCleaning.host("https://user@example.com:443/a"))
    }

    @Test
    fun theBypassFollowsOnlyTheUpgradeToHttps() {
        assertTrue(LinkCleaner.sameOrUpgraded("https://example.com/a", "https://example.com/a#x"))
        assertTrue(LinkCleaner.sameOrUpgraded("http://example.com/a", "https://example.com/a"))
        assertFalse(LinkCleaner.sameOrUpgraded("https://example.com/a", "http://example.com/a"))
    }
}
