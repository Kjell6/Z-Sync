package de.kjell.zencompanion

import de.kjell.zencompanion.webapp.OutsidePage
import de.kjell.zencompanion.webapp.PageFacts
import de.kjell.zencompanion.webapp.WebAppDisplay
import de.kjell.zencompanion.webapp.WebAppIcon
import de.kjell.zencompanion.webapp.inScope
import de.kjell.zencompanion.webapp.outsidePage
import de.kjell.zencompanion.webapp.parseHexColor
import de.kjell.zencompanion.webapp.parsePageFacts
import de.kjell.zencompanion.webapp.webAppFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebAppManifestTests {
    private val page = "https://app.example/mail/inbox?id=4"
    private val facts = PageFacts(manifestUrl = "https://app.example/mail/manifest.json")

    private fun app(manifest: String?, facts: PageFacts = this.facts) = webAppFor(page, "Inbox", facts, manifest)

    @Test
    fun standaloneManifestDecidesNameStartScopeAndColors() {
        val app = app(
            """{"name":"Example Mail","short_name":"Mail","start_url":"./?home=1","display":"standalone",
               "theme_color":"#123456","background_color":"#fff"}""",
        )
        assertEquals("Mail", app.name)
        assertEquals("https://app.example/mail/?home=1", app.startUrl)
        assertEquals("https://app.example/mail/", app.scope)
        assertEquals(WebAppDisplay.STANDALONE, app.display)
        assertEquals(0xFF123456.toInt(), app.themeColor)
        assertEquals(0xFFFFFFFF.toInt(), app.backgroundColor)
    }

    @Test
    fun displayFollowsTheManifest() {
        fun display(body: String) = app("{$body}").display
        assertEquals(WebAppDisplay.FULLSCREEN, display(""""display":"fullscreen""""))
        assertEquals(WebAppDisplay.BROWSER, display(""""display":"minimal-ui""""))
        assertEquals(WebAppDisplay.BROWSER, display(""""name":"No display""""))
        assertEquals(
            WebAppDisplay.STANDALONE,
            display(""""display":"browser","display_override":["window-controls-overlay","standalone"]"""),
        )
    }

    @Test
    fun pageWithoutManifestStaysABookmarkOfThatPage() {
        val app = app(null, PageFacts())
        assertEquals(WebAppDisplay.BROWSER, app.display)
        assertEquals(page, app.startUrl)
        assertEquals("Inbox", app.name)
        assertEquals(app(null, PageFacts()), app("<html>not json</html>", PageFacts()))
    }

    @Test
    fun appleMetaTagMakesAnAppWithoutManifest() {
        val app = app(null, PageFacts(name = "Mail", capable = true))
        assertEquals(WebAppDisplay.STANDALONE, app.display)
        assertEquals("Mail", app.name)
        assertEquals("https://app.example/", app.scope)
    }

    @Test
    fun anotherSiteCannotBeTheStartOrTheScope() {
        val app = app(
            """{"display":"standalone","start_url":"https://evil.example/","scope":"https://evil.example/"}""",
        )
        assertEquals(page, app.startUrl)
        assertEquals("https://app.example/mail/", app.scope)
        assertEquals(page, app("""{"display":"standalone","start_url":"javascript:alert(1)"}""").startUrl)
    }

    @Test
    fun iconsComeInTheOrderALauncherWantsThem() {
        val icons = app(
            """{"display":"standalone","icons":[
               {"src":"/48.png","sizes":"48x48"},{"src":"/512.png","sizes":"512x512"},
               {"src":"/mono.png","sizes":"512x512","purpose":"monochrome"},
               {"src":"/192.png","sizes":"192x192"},{"src":"/mask.png","sizes":"192x192","purpose":"maskable"}]}""",
            facts.copy(icons = listOf(WebAppIcon("https://app.example/touch.png", 180, false))),
        ).icons.map { it.url.substringAfterLast('/') }
        assertEquals(listOf("mask.png", "192.png", "512.png", "48.png", "touch.png"), icons)
    }

    @Test
    fun scopeIsTheSiteAndThePath() {
        assertTrue(inScope("https://a.example/mail/", "https://a.example/mail/x"))
        assertTrue(inScope("https://a.example/", "https://a.example"))
        assertTrue(inScope("https://a.example/", "https://a.example:443/x"))
        assertTrue(inScope("http://a.example/", "https://a.example/x"))
        assertFalse(inScope("https://a.example/", "http://a.example/x"))
        assertFalse(inScope("https://a.example/mail/", "https://a.example/shop"))
        assertFalse(inScope("https://a.example/", "https://a.example.evil/"))
        assertFalse(inScope("https://a.example/", "about:blank"))
    }

    @Test
    fun pageFactsAreReadDefensively() {
        val read = parsePageFacts(
            """{"manifest":"https://a.example/m.json","name":null,"capable":true,"theme":"#000",
               "icons":[{"src":"https://a.example/t.png","sizes":"","touch":true},{"src":"file:///etc/x"},4]}""",
        )
        assertEquals("https://a.example/m.json", read.manifestUrl)
        assertNull(read.name)
        assertEquals(listOf(WebAppIcon("https://a.example/t.png", 180, false)), read.icons)
        assertEquals(PageFacts(), parsePageFacts("null"))
        assertEquals(PageFacts(), parsePageFacts(null))
    }

    @Test
    fun onlyHexColorsCount() {
        assertEquals(0xFFAABBCC.toInt(), parseHexColor("#abc"))
        assertEquals(0xFF112233.toInt(), parseHexColor("#11223344"))
        assertNull(parseHexColor("red"))
        assertNull(parseHexColor("#12"))
    }

    @Test
    fun everyForeignDocumentIsNamed() {
        val scope = "https://app.example/mail/"
        assertNull(outsidePage(scope, "https://app.example/mail/inbox"))
        assertNull(outsidePage(scope, "blob:https://app.example/1-2"))
        assertNull(outsidePage(scope, ""))
        assertEquals(
            OutsidePage("login.example", "https://login.example/in"),
            outsidePage(scope, "https://login.example/in"),
        )
        assertEquals(OutsidePage("login.example", null), outsidePage(scope, "blob:https://login.example/1-2"))
        assertEquals(OutsidePage("blob:", null), outsidePage(scope, "blob:null/1-2"))
    }
}
