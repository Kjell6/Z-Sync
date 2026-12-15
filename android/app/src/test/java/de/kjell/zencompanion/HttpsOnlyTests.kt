package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.HttpsOnly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HttpsOnlyTests {
    @Test
    fun plainHttpIsUpgraded() {
        assertEquals("https://example.com/a?b=1#c", HttpsOnly.upgrade("http://example.com/a?b=1#c", emptySet()))
        assertEquals("https://example.com/", HttpsOnly.upgrade("http://example.com:80/", emptySet()))
        assertEquals("https://example.com", HttpsOnly.upgrade("http://example.com", emptySet()))
    }

    @Test
    fun escapesInTheAddressAreKept() {
        assertEquals(
            "https://example.com/a%20b?q=%C3%A4",
            HttpsOnly.upgrade("http://example.com/a%20b?q=%C3%A4", emptySet()),
        )
    }

    @Test
    fun otherAddressesAreLeftAlone() {
        val untouched = listOf(
            "https://example.com",
            "about:blank",
            "http://localhost/",
            "http://intranet/",
            "http://printer.local/",
            "http://192.168.1.1/",
            "http://[::1]/",
            "http://example.com:8080/",
        )
        for (url in untouched) assertNull(url, HttpsOnly.upgrade(url, emptySet()))
    }

    @Test
    fun theReadersExceptionIsHonoured() {
        val except = setOf(HttpsOnly.exceptionKey("example.com"))
        assertNull(HttpsOnly.upgrade("http://Example.com./page", except))
        assertEquals("https://other.com/", HttpsOnly.upgrade("http://other.com/", except))
    }

    @Test
    fun downgradeIsTheSameAddressOverHttp() {
        assertEquals("http://example.com/a?b=1", HttpsOnly.downgrade("https://example.com/a?b=1"))
        assertNull(HttpsOnly.downgrade("http://example.com"))
    }

    @Test
    fun malformedAddressesAreLeftAloneWithoutCrashing() {
        assertNull(HttpsOnly.downgrade("https:foo"))
        assertNull(HttpsOnly.upgrade("http:foo", emptySet()))
        assertNull(HttpsOnly.upgrade("not a url", emptySet()))
    }
}
