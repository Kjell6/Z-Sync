package de.kjell.zencompanion

import android.webkit.WebView
import de.kjell.zencompanion.ui.components.ExternalLinkRoute
import de.kjell.zencompanion.ui.components.externalLinkRoute
import de.kjell.zencompanion.ui.screens.BrowserHitMenu
import de.kjell.zencompanion.ui.screens.BrowserLinkAction
import de.kjell.zencompanion.ui.screens.OPEN_IN_APP_ACTION
import de.kjell.zencompanion.ui.screens.browserLinkAction
import de.kjell.zencompanion.ui.screens.imageAnchorMenu
import de.kjell.zencompanion.ui.screens.incomingWebLink
import de.kjell.zencompanion.ui.screens.isWebScheme
import de.kjell.zencompanion.ui.screens.loadsInWebView
import de.kjell.zencompanion.ui.screens.longPressMenu
import de.kjell.zencompanion.ui.screens.openInAppMessage
import de.kjell.zencompanion.ui.screens.schemeLoadsInWebView
import de.kjell.zencompanion.ui.screens.sameTabUrl
import de.kjell.zencompanion.ui.screens.tappedLinkUrl
import de.kjell.zencompanion.ui.screens.webLinkAction
import de.kjell.zencompanion.ui.screens.OWN_LINK_SCHEMES
import de.kjell.zencompanion.ui.screens.ownWebLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLinkPolicyTests {

    private val ownPackage = "de.kjell.zencompanion"
    private val browsers = setOf("com.android.chrome", "org.mozilla.firefox")

    private fun action(
        scheme: String?,
        hasGesture: Boolean = true,
        isMainFrame: Boolean = true,
        askBeforeApps: Boolean = true,
    ): BrowserLinkAction = browserLinkAction(
        scheme = scheme,
        hasGesture = hasGesture,
        isMainFrame = isMainFrame,
        askBeforeApps = askBeforeApps,
    )

    private fun webAction(
        toUrl: String,
        fromUrl: String? = "https://www.google.com/search?q=cats",
        hasGesture: Boolean = true,
        isMainFrame: Boolean = true,
        askBeforeApps: Boolean = false,
        hasApp: Boolean = true,
    ): BrowserLinkAction = webLinkAction(
        fromUrl = fromUrl,
        toUrl = toUrl,
        hasGesture = hasGesture,
        isMainFrame = isMainFrame,
        askBeforeApps = askBeforeApps,
        hasApp = { hasApp },
    )

    /** Off, the default: a tapped link to another app's scheme opens it at once. */
    @Test
    fun appSchemesOpenAtOnceUnlessAskingIsOn() {
        assertEquals(BrowserLinkAction.OPEN_NOW, action("instagram", askBeforeApps = false))
        assertEquals(BrowserLinkAction.ASK, action("instagram", askBeforeApps = true))
        // Mail and the dialer never ask, either way.
        assertEquals(BrowserLinkAction.OPEN_NOW, action("mailto", askBeforeApps = true))
        // Without a tap nothing opens, either way.
        assertEquals(BrowserLinkAction.BLOCK, action("instagram", hasGesture = false, askBeforeApps = false))
    }

    /** A tapped link to another site with an app goes to the app, or asks first. */
    @Test
    fun aTappedWebLinkGoesToItsApp() {
        assertEquals(BrowserLinkAction.OPEN_NOW, webAction("https://www.youtube.com/watch?v=1"))
        assertEquals(BrowserLinkAction.ASK, webAction("https://www.youtube.com/watch?v=1", askBeforeApps = true))
        // Asking needs a known app; without one the browser loads it.
        assertEquals(
            BrowserLinkAction.LOAD_IN_WEBVIEW,
            webAction("https://example.com/", askBeforeApps = true, hasApp = false),
        )
    }

    /** The page on its own, a frame, or a link within the same site stays here. */
    @Test
    fun onlyATapToAnotherSiteLeavesForAnApp() {
        val video = "https://www.youtube.com/watch?v=1"
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, webAction(video, hasGesture = false))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, webAction(video, isMainFrame = false))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, webAction(video, fromUrl = "https://m.youtube.com/"))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, webAction("mailto:a@example.com"))
        // A link from a blank page has no site to stay on.
        assertEquals(BrowserLinkAction.OPEN_NOW, webAction(video, fromUrl = null))
    }

    /** A bookmark or tab has no page it came from: its own site is no reason to stay. */
    @Test
    fun aSavedLinkIsOfferedItsApp() {
        fun action(ask: Boolean, hasApp: Boolean) = webLinkAction(
            fromUrl = null,
            toUrl = "https://docs.google.com/document/d/abc/edit",
            hasGesture = true,
            isMainFrame = true,
            askBeforeApps = ask,
            hasApp = { hasApp },
        )
        assertEquals(BrowserLinkAction.OPEN_NOW, action(ask = false, hasApp = false))
        assertEquals(BrowserLinkAction.ASK, action(ask = true, hasApp = true))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action(ask = true, hasApp = false))
    }

    /** The system is only asked once everything else says the app may take the link. */
    @Test
    fun theSystemIsAskedLast() {
        var asked = false
        webLinkAction(
            fromUrl = "https://www.youtube.com/",
            toUrl = "https://www.youtube.com/feed",
            hasGesture = true,
            isMainFrame = true,
            askBeforeApps = true,
            hasApp = { asked = true; true },
        )
        assertFalse(asked)
        // Opening at once leaves the app to the system: nothing is asked.
        webLinkAction(
            fromUrl = null,
            toUrl = "https://www.youtube.com/",
            hasGesture = true,
            isMainFrame = true,
            askBeforeApps = false,
            hasApp = { asked = true; true },
        )
        assertFalse(asked)
    }

    @Test
    fun webLinksAlwaysStayInTheWebView() {
        // A universal link may have an app, but the page never pulls the
        // reader out of the browser on its own.
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("https"))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("http"))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("https", hasGesture = false))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("https", isMainFrame = false))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action(null))
    }

    @Test
    fun schemeMatchingIsCaseInsensitive() {
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("HTTPS"))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("HtTp"))
        assertEquals(BrowserLinkAction.OPEN_NOW, action("MAILTO"))
        assertEquals(BrowserLinkAction.ASK, action("Instagram"))
    }

    @Test
    fun webUrlWithoutGestureStaysInWebView() {
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("https", hasGesture = false))
    }

    /** A typed address, a redirect and a tapped one are all the WebView's. */
    @Test
    fun aWebLinkNeverNeedsATap() {
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("https", hasGesture = false))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("http", hasGesture = true))
        assertEquals(BrowserLinkAction.LOAD_IN_WEBVIEW, action("https", hasGesture = false, isMainFrame = false))
    }

    @Test
    fun mailAndMessageSchemesOpenAtOnce() {
        for (scheme in listOf("mailto", "tel", "sms", "smsto", "mms")) {
            assertEquals(
                scheme,
                BrowserLinkAction.OPEN_NOW,
                action(scheme, hasGesture = true, isMainFrame = true),
            )
        }
    }

    /** Every other app scheme is confirmed first: the page picked it. */
    @Test
    fun otherAppSchemesAskBeforeOpening() {
        for (scheme in listOf("intent", "instagram", "market", "youtube", "snssdk1340")) {
            assertEquals(
                scheme,
                BrowserLinkAction.ASK,
                action(scheme, hasGesture = true, isMainFrame = true),
            )
        }
    }

    /**
     * A link a page starts without a tap, or a tap inside an iframe, never
     * leaves the app: mail, dialer and messages included. Mirrors iOS
     * `BrowserNavigationPolicy.opensExternally`.
     */
    @Test
    fun appSchemesLeaveOnlyFromAMainFrameTap() {
        for (scheme in listOf("mailto", "tel", "sms", "intent", "instagram")) {
            assertEquals(
                scheme,
                BrowserLinkAction.BLOCK,
                action(scheme, hasGesture = false, isMainFrame = true),
            )
            assertEquals(
                scheme,
                BrowserLinkAction.BLOCK,
                action(scheme, hasGesture = true, isMainFrame = false),
            )
        }
    }

    @Test
    fun theNoticeNamesTheAppOrAsksWithoutOne() {
        assertEquals("Open in Instagram?", openInAppMessage("Instagram"))
        assertEquals("Open in Firefox?", openInAppMessage("  Firefox  "))
        assertEquals("Open in app?", openInAppMessage(null))
        assertEquals("Open in app?", openInAppMessage(""))
        assertEquals("Open in app?", openInAppMessage("   "))
        assertEquals("Open", OPEN_IN_APP_ACTION)
    }

    @Test
    fun webSchemeCheckMatchesThePolicy() {
        assertTrue(isWebScheme("HTTPS"))
        assertTrue(isWebScheme(null))
        assertFalse(isWebScheme("mailto"))
        assertFalse(isWebScheme("intent"))
    }

    @Test
    fun newWindowKeepsHttpAndHttpsInTheSameTab() {
        assertEquals(
            "http://www.org.chemie.uni-muenchen.de/ac/kornath/flusssaeure-hf/",
            sameTabUrl("http://www.org.chemie.uni-muenchen.de/ac/kornath/flusssaeure-hf/"),
        )
        assertEquals(
            "https://www.google.com/goto?url=abc",
            sameTabUrl("https://www.google.com/goto?url=abc"),
        )
    }

    @Test
    fun blankNewWindowDoesNotReplaceThePage() {
        assertEquals(null, sameTabUrl("about:blank"))
        assertEquals(null, sameTabUrl("javascript:void(0)"))
        assertEquals(null, sameTabUrl(null))
        assertEquals(null, sameTabUrl("  "))
    }

    @Test
    fun tappedTextLinkLoadsInTheSameTab() {
        assertEquals(
            "https://example.com/next",
            tappedLinkUrl(WebView.HitTestResult.SRC_ANCHOR_TYPE, "https://example.com/next"),
        )
    }

    @Test
    fun tappedImageLinkLeavesTheAddressToThePopup() {
        // For an image link the hit test reports the image, not where the link goes.
        assertEquals(
            null,
            tappedLinkUrl(WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE, "https://example.com/picture.png"),
        )
        assertEquals(null, tappedLinkUrl(WebView.HitTestResult.UNKNOWN_TYPE, null))
    }

    @Test
    fun inPageSchemesStayInWebView() {
        assertEquals(
            BrowserLinkAction.LOAD_IN_WEBVIEW,
            action("about", hasGesture = false),
        )
        assertEquals(
            BrowserLinkAction.LOAD_IN_WEBVIEW,
            action("data", hasGesture = false),
        )
        assertEquals(
            BrowserLinkAction.LOAD_IN_WEBVIEW,
            action("javascript", hasGesture = false),
        )
    }

    @Test
    fun onlyWebSchemesMayReachTheWebView() {
        assertTrue(schemeLoadsInWebView("https"))
        assertTrue(schemeLoadsInWebView("HTTPS"))
        assertTrue(schemeLoadsInWebView("http"))
        assertTrue(schemeLoadsInWebView("about"))
        assertTrue(schemeLoadsInWebView("data"))
        assertTrue(schemeLoadsInWebView("blob"))
        assertTrue(schemeLoadsInWebView("file"))
        assertTrue(schemeLoadsInWebView("javascript"))
        assertFalse(schemeLoadsInWebView("snssdk1340"))
        assertFalse(schemeLoadsInWebView("intent"))
        assertFalse(schemeLoadsInWebView("market"))
        assertFalse(schemeLoadsInWebView("tel"))
        assertFalse(schemeLoadsInWebView(null))
        assertFalse(loadsInWebView(""))
    }

    @Test
    fun appSchemesAreRecognisedInAFullUrl() {
        // TikTok's share links land here: the WebView must never try them.
        assertFalse(loadsInWebView("snssdk1340://aweme/detail/7698629723966033184?refer=probe"))
        assertFalse(loadsInWebView("mailto:nobody@example.com"))
        assertFalse(loadsInWebView("intent://scan/#Intent;scheme=zxing;end"))
        assertTrue(loadsInWebView("https://example.com/a"))
        assertTrue(loadsInWebView("http://localhost:8765/redirect.html"))
    }

    // MARK: - Links from other apps

    @Test
    fun onlyViewIntentsWithWebDataAreAccepted() {
        val view = "android.intent.action.VIEW"
        assertEquals(
            "https://example.com/a?b=1",
            incomingWebLink(view, "https", "https://example.com/a?b=1"),
        )
        assertEquals(
            "http://localhost:8765/redirect.html",
            incomingWebLink(view, "http", "http://localhost:8765/redirect.html"),
        )
        assertEquals(
            "scheme matching is case-insensitive",
            "HTTPS://Example.com",
            incomingWebLink(view, "HTTPS", "HTTPS://Example.com"),
        )
    }

    @Test
    fun everythingElseInAnIncomingIntentIsIgnored() {
        val view = "android.intent.action.VIEW"
        // Other actions, other schemes, and a missing or unusable address.
        assertEquals(null, incomingWebLink("android.intent.action.MAIN", "https", "https://example.com"))
        assertEquals(null, incomingWebLink(view, "javascript", "javascript:alert(1)"))
        assertEquals(null, incomingWebLink(view, "file", "file:///etc/hosts"))
        assertEquals(null, incomingWebLink(view, "content", "content://com.example/secret"))
        assertEquals(null, incomingWebLink(view, "intent", "intent://scan/#Intent;scheme=zxing;end"))
        assertEquals(null, incomingWebLink(view, "mailto", "mailto:nobody@example.com"))
        assertEquals(null, incomingWebLink(view, "https", null))
        assertEquals(null, incomingWebLink(view, "https", "   "))
        assertEquals(null, incomingWebLink(view, null, "https://example.com"))
    }

    // MARK: - tara:// and zsync:// links

    /** Both spellings are accepted: `tara://` now, `zsync://` from v1.6 on. */
    @Test
    fun ownLinkSchemesAreTaraAndZsync() {
        assertEquals(setOf("tara", "zsync"), OWN_LINK_SCHEMES)
    }

    /** Every case below is written with `zsync` and run once per own scheme. */
    private fun forEachOwnScheme(check: ((String) -> String, String) -> Unit) {
        for (scheme in OWN_LINK_SCHEMES.sorted()) {
            check({ it.replace("zsync", scheme, ignoreCase = true) }, scheme)
        }
    }

    @Test
    fun ownOpenLinkCarriesItsTargetPage() = forEachOwnScheme { v, scheme ->
        assertEquals(
            "https://example.com/a?b=1&c=2",
            ownWebLink(v("zsync://open?url=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1%26c%3D2")),
        )
        assertEquals(
            "http://localhost:8765/redirect.html",
            ownWebLink(v("zsync://open?url=http%3A%2F%2Flocalhost%3A8765%2Fredirect.html")),
        )
        // Encoded parameters inside the target survive one decode.
        assertEquals(
            "https://example.com/search?q=a%20b&page=2",
            ownWebLink(v("zsync://open?url=https%3A%2F%2Fexample.com%2Fsearch%3Fq%3Da%2520b%26page%3D2")),
        )
        // A `+` is a plus in an address, not a space.
        assertEquals(
            "https://example.com/a+b",
            ownWebLink(v("zsync://open?url=https%3A%2F%2Fexample.com%2Fa+b")),
        )
        // Scheme and host match like any URI; a bare slash is the same host.
        assertEquals(
            "https://example.com/",
            ownWebLink(v("ZSYNC://OPEN/?url=https%3A%2F%2Fexample.com%2F")),
        )
        // The intent helper accepts the same link from a VIEW intent.
        assertEquals(
            "https://example.com/from-a-shortcut",
            incomingWebLink(
                "android.intent.action.VIEW",
                scheme,
                v("zsync://open?url=https%3A%2F%2Fexample.com%2Ffrom-a-shortcut"),
            ),
        )
    }

    @Test
    fun ownOpenLinkRejectsEverythingElse() = forEachOwnScheme { v, _ ->
        // Another host or path, a missing or extra parameter, a plain web URL.
        assertEquals(null, ownWebLink(v("zsync://other?url=https%3A%2F%2Fexample.com")))
        assertEquals(null, ownWebLink(v("zsync://open/elsewhere?url=https%3A%2F%2Fexample.com")))
        assertEquals(null, ownWebLink(v("zsync://open")))
        assertEquals(null, ownWebLink(v("zsync://open?url=")))
        assertEquals(null, ownWebLink(v("zsync://open?url=https%3A%2F%2Fexample.com&x=1")))
        assertEquals(null, ownWebLink(v("zsync://open?target=https%3A%2F%2Fexample.com")))
        assertEquals(null, ownWebLink(v("https://example.com/?url=https%3A%2F%2Fexample.com")))
        assertEquals(null, ownWebLink(v("zsync:open?url=https%3A%2F%2Fexample.com")))
        assertEquals(null, ownWebLink(null))
        assertEquals(null, ownWebLink("  "))
        // Targets that are not web pages.
        for (encoded in listOf(
            "javascript%3Aalert(1)",
            "file%3A%2F%2F%2Fetc%2Fhosts",
            "data%3Atext%2Fhtml%2Chi",
            "intent%3A%2F%2Fscan%2F%23Intent%3Bscheme%3Dzxing%3Bend",
            "mailto%3Anobody%40example.com",
        )) {
            assertEquals(encoded, null, ownWebLink(v("zsync://open?url=$encoded")))
        }
        // A web address without a host.
        assertEquals(null, ownWebLink(v("zsync://open?url=https%3A%2F%2F")))
    }

    @Test
    fun externalHandOffNeverChoosesThisApp() {
        // A real default browser takes the link as it is.
        assertEquals(
            ExternalLinkRoute.StartWithPackage("com.android.chrome"),
            route(listOf(ownPackage, "com.android.chrome"), resolved = "com.android.chrome"),
        )
        // No default and several handlers: the resolver reports the system's
        // chooser activity, not null. Starting the intent unchanged would list
        // Tara Browser among the browsers the reader can pick.
        assertEquals(
            ExternalLinkRoute.StartWithPackage("com.android.chrome"),
            route(listOf(ownPackage, "com.android.chrome"), resolved = "android"),
        )
        // Tara Browser itself is the default: another browser has to take the link.
        assertEquals(
            ExternalLinkRoute.StartWithPackage("org.mozilla.firefox"),
            route(listOf(ownPackage, "org.mozilla.firefox"), resolved = ownPackage),
        )
        // The handler is not a known browser: ask the reader, without us.
        assertEquals(
            ExternalLinkRoute.ChooserWithoutUs,
            route(listOf(ownPackage, "com.example.viewer"), resolved = "android"),
        )
        // Only Tara Browser handles this address: the caller reports it.
        assertEquals(
            ExternalLinkRoute.NoOtherApp,
            route(listOf(ownPackage), resolved = ownPackage),
        )
        // Tara Browser does not handle the link at all: today's behaviour.
        assertEquals(
            ExternalLinkRoute.StartAsIs,
            route(listOf("com.android.chrome"), resolved = "android"),
        )
        assertEquals(ExternalLinkRoute.StartAsIs, route(emptyList()))
    }

    private fun route(
        handlers: List<String>,
        resolved: String? = null,
    ): ExternalLinkRoute = externalLinkRoute(
        handlerPackages = handlers,
        resolvedPackage = resolved,
        ownPackage = ownPackage,
        browserPackages = browsers.toList(),
    )

    @Test
    fun aTextLinkOffersOnlyTheLinkActions() {
        val menu = BrowserHitMenu(link = "https://example.com/a")
        assertEquals("https://example.com/a", menu.title)
        assertTrue(menu.hasLinkActions)
        assertFalse(menu.hasImageActions)
        assertFalse(menu.canSaveImage)
        assertFalse(menu.canOpenImage)
        assertFalse(menu.canCopyImage)
    }

    @Test
    fun aPressOnAnImageInALinkAsksThePageForTheLinkAndKeepsBoth() {
        // What the page answers for the link under the finger.
        val menu = imageAnchorMenu(
            link = "https://example.com/article",
            image = "https://cdn.example.com/picture.png",
        )
        assertNotNull(menu)
        // The link leads the menu; the image sits under it with its own actions.
        assertEquals("https://example.com/article", menu!!.title)
        assertTrue(menu.hasLinkActions)
        assertTrue(menu.hasImageActions)
        assertTrue(menu.canSaveImage)
        assertTrue(menu.canOpenImage)
        assertTrue(menu.canCopyImage)
    }

    @Test
    fun anImageLinkWithNoPageForTheLinkKeepsTheImageActions() {
        // A link the page cannot name, or one no web view follows: the image
        // under the finger still has its own actions.
        val noLink = imageAnchorMenu(link = null, image = "https://cdn.example.com/picture.png")
        assertNotNull(noLink)
        assertNull(noLink!!.link)
        assertFalse(noLink.hasLinkActions)
        assertTrue(noLink.hasImageActions)

        val scriptLink = imageAnchorMenu(
            link = "javascript:void(0)",
            image = "https://cdn.example.com/picture.png",
        )
        assertNull(scriptLink!!.link)
        assertTrue(scriptLink.hasImageActions)
    }

    @Test
    fun anImageNoActionCanTakeAsksThePageAndOpensNothing() {
        // Nothing under the finger offers an action: no empty menu.
        assertNull(imageAnchorMenu(link = "javascript:void(0)", image = "ftp://example.com/a.png"))
        assertNull(imageAnchorMenu(link = null, image = "   "))
        assertNull(imageAnchorMenu(link = null, image = null))
    }

    @Test
    fun aPressOnAnImageLinkNoMenuCanShowLeavesThePressToThePage() {
        // The press handler opens only the menu it is given: with no action on
        // the link or the image, no menu comes back and the press is not
        // consumed, so the WebView's own long press still runs.
        assertNull(longPressMenu(WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE, "ftp://example.com/a.png", null))
        assertNull(longPressMenu(WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE, "   ", null))
        assertNull(longPressMenu(WebView.HitTestResult.UNKNOWN_TYPE, "https://example.com/a", null))
        // The image alone still opens its own actions.
        val imageOnly = longPressMenu(
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE,
            "https://cdn.example.com/a.png",
            null,
        )
        assertNotNull(imageOnly)
        assertFalse(imageOnly!!.hasLinkActions)
        assertTrue(imageOnly.hasImageActions)
    }

    @Test
    fun anImageAddressIsTrimmedForTheMenu() {
        val menu = imageAnchorMenu(link = null, image = "  https://cdn.example.com/a.png  ")
        assertEquals("https://cdn.example.com/a.png", menu!!.image)
    }

    @Test
    fun aWebImageOffersAllThreeImageActions() {
        val menu = BrowserHitMenu(image = "https://example.com/picture.png")
        assertEquals("https://example.com/picture.png", menu.title)
        assertTrue(menu.canSaveImage)
        assertTrue(menu.canOpenImage)
        assertTrue(menu.canCopyImage)
    }

    @Test
    fun anImageLinkKeepsTheLinkFirstAndItsImageBelow() {
        val menu = BrowserHitMenu(
            link = "https://example.com/page",
            image = "https://cdn.example.com/picture.png",
        )
        // The menu names the link; the image sits in its own block under it.
        assertEquals("https://example.com/page", menu.title)
        assertTrue(menu.canSaveImage)
    }

    @Test
    fun aPageLocalImageIsSavedButNeitherOpenedNorCopied() {
        val blob = BrowserHitMenu(image = "blob:https://example.com/1")
        assertTrue(blob.hasImageActions)
        assertTrue(blob.canSaveImage)
        assertFalse(blob.canOpenImage)
        assertFalse(blob.canCopyImage)

        val data = BrowserHitMenu(image = "data:image/png;base64,AAAA")
        assertTrue(data.canSaveImage)
        assertFalse(data.canOpenImage)
        assertFalse(data.canCopyImage)
    }

    @Test
    fun anImageNoActionCanTakeOffersNothing() {
        val menu = BrowserHitMenu(image = "ftp://example.com/picture.png")
        assertFalse(menu.hasImageActions)
        assertFalse(menu.canSaveImage)
        assertFalse(menu.canOpenImage)
        assertFalse(menu.canCopyImage)
    }

    @Test
    fun aDataImageIsNamedByItsHeadOnly() {
        val payload = "A".repeat(4_000)
        val menu = BrowserHitMenu(image = "data:image/png;base64,$payload")
        assertTrue(menu.title.length < 320)
        assertTrue(menu.title.startsWith("data:image/png;base64,"))
        assertTrue(menu.title.endsWith("…"))
    }
}
