package de.kjell.zencompanion

import de.kjell.zencompanion.share.siteName
import de.kjell.zencompanion.share.titleIsSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The share screen's one-line site under the title. */
class ShareSiteLineTests {
    @Test
    fun siteIsTheHostWithoutWww() {
        assertEquals("example.com", siteName("https://www.example.com/a/long/path?q=1"))
        assertEquals("en.wikipedia.org", siteName("https://en.wikipedia.org/wiki/Glass"))
    }

    @Test
    fun uppercaseWwwIsDroppedToo() {
        assertEquals("example.com", siteName("https://WWW.Example.com/a"))
        assertTrue(titleIsSite("www.example.com", "https://WWW.Example.com/a"))
    }

    @Test
    fun unicodeDomainShowsItsHostNotTheAddress() {
        assertEquals("bücher.de", siteName("https://user@bücher.de:8443/x?y=1"))
    }

    @Test
    fun noHostFallsBackToTheAddress() {
        assertEquals("not a url", siteName("not a url"))
    }

    @Test
    fun realTitleIsNotTheSite() {
        assertFalse(titleIsSite("Glass - Wikipedia", "https://en.wikipedia.org/wiki/Glass"))
    }
}
