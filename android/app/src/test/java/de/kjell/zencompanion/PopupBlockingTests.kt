package de.kjell.zencompanion

import de.kjell.zencompanion.ui.browser.POPUP_WINDOW_SCRIPT
import de.kjell.zencompanion.ui.browser.PopupBlocking
import de.kjell.zencompanion.ui.browser.PopupWindowDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupBlockingTests {
    private val page = "https://news.example/article"

    // MARK: - Popups

    @Test
    fun opensATappedLinkToAnotherSite() {
        assertFalse(PopupBlocking.blocksPopup(linkTapped = true, fromUrl = page, toUrl = "https://shop.other/", sized = false))
    }

    @Test
    fun opensASizedWindowToAnotherSite() {
        // OAuth and payment windows a button opens are sized.
        assertFalse(PopupBlocking.blocksPopup(linkTapped = false, fromUrl = page, toUrl = "https://login.other/", sized = true))
    }

    @Test
    fun blocksAScriptPopupToAnotherSite() {
        assertTrue(PopupBlocking.blocksPopup(linkTapped = false, fromUrl = page, toUrl = "https://ads.other/", sized = false))
    }

    @Test
    fun opensAScriptPopupOnTheSameSite() {
        assertFalse(PopupBlocking.blocksPopup(linkTapped = false, fromUrl = page, toUrl = "https://news.example/popup", sized = false))
    }

    @Test
    fun treatsASubdomainAsTheSameSite() {
        assertFalse(
            PopupBlocking.blocksPopup(
                linkTapped = false,
                fromUrl = "https://news.example.co.uk/",
                toUrl = "https://m.example.co.uk/",
                sized = false,
            ),
        )
        assertTrue(
            PopupBlocking.blocksPopup(
                linkTapped = false,
                fromUrl = "https://www.example.co.uk/",
                toUrl = "https://example.com/",
                sized = false,
            ),
        )
    }

    @Test
    fun opensABlankOrHostlessTarget() {
        assertFalse(PopupBlocking.blocksPopup(linkTapped = false, fromUrl = page, toUrl = "about:blank", sized = false))
        assertFalse(PopupBlocking.blocksPopup(linkTapped = false, fromUrl = page, toUrl = "", sized = false))
        assertFalse(PopupBlocking.blocksPopup(linkTapped = false, fromUrl = page, toUrl = null, sized = false))
    }

    @Test
    fun aRootDotDoesNotMakeAnotherSite() {
        // The trailing dot is the DNS root, not a different host.
        assertFalse(
            PopupBlocking.blocksPopup(
                linkTapped = false,
                fromUrl = "https://www.example.com./",
                toUrl = "https://shop.example.com/",
                sized = false,
            ),
        )
    }

    @Test
    fun addressesAreComparedWholeInsteadOfByTheirLastLabels() {
        // The last labels of an IPv4 address are not a site suffix: the two
        // networks are different sites.
        assertTrue(
            PopupBlocking.blocksPopup(
                linkTapped = false,
                fromUrl = "http://192.168.0.1/",
                toUrl = "http://10.0.0.1/",
                sized = false,
            ),
        )
        assertFalse(
            PopupBlocking.blocksPopup(
                linkTapped = false,
                fromUrl = "http://192.168.0.1/",
                toUrl = "http://192.168.0.1/admin",
                sized = false,
            ),
        )
        assertTrue(
            PopupBlocking.blocksPopup(
                linkTapped = false,
                fromUrl = "http://[2001:db8::1]/",
                toUrl = "http://[2001:db8::2]/",
                sized = false,
            ),
        )
        assertFalse(
            PopupBlocking.blocksPopup(
                linkTapped = false,
                fromUrl = "http://[2001:db8::1]/",
                toUrl = "http://[2001:db8::1]/other",
                sized = false,
            ),
        )
    }

    @Test
    fun anAnchorTapOnlyCountsForTheAddressItOpens() {
        // A typed `target=_blank` link reports no window.open, so it opens.
        assertTrue(PopupBlocking.tapOpens(null, "https://news.example/a"))
        // The report has to be the tapped link's own address.
        assertTrue(PopupBlocking.tapOpens("https://news.example/a", "https://news.example/a"))
        // A fragment never changes which page the tap opens.
        assertTrue(PopupBlocking.tapOpens("https://news.example/a#comments", "https://news.example/a"))
        assertTrue(PopupBlocking.tapOpens("HTTPS://NEWS.example/a", "https://news.example/a"))
        // A script riding the tap to another site is not the tapped link.
        assertFalse(PopupBlocking.tapOpens("https://ads.other/pop", "https://news.example/a"))
        // A reported window with no address is unknown, never the tapped link.
        assertFalse(PopupBlocking.tapOpens("https://news.example/a", null))
        assertFalse(PopupBlocking.tapOpens("https://news.example/a", "  "))
    }

    @Test
    fun opensWhenTheOpenerHasNoHost() {
        // A popup from a blank page has no site to compare against.
        assertFalse(PopupBlocking.blocksPopup(linkTapped = false, fromUrl = "about:blank", toUrl = "https://ads.other/", sized = false))
        assertFalse(PopupBlocking.blocksPopup(linkTapped = false, fromUrl = null, toUrl = "https://ads.other/", sized = false))
    }

    // MARK: - Window decisions

    @Test
    fun aSameSiteWindowOpensEvenWithoutATap() {
        // `window.open('/target')` on the page's own site is not a popup.
        assertEquals(
            PopupWindowDecision.OPEN,
            PopupBlocking.windowDecision(
                isUserGesture = false,
                linkTapped = false,
                reported = true,
                fromUrl = "http://192.168.178.30:8766/same-site-popup",
                toUrl = "http://192.168.178.30:8766/target",
                sized = false,
            ),
        )
    }

    @Test
    fun aBlankWindowOpensInsteadOfVanishing() {
        // `window.open('')`: no address, so no site to compare, and the page
        // writes into the window afterwards.
        assertEquals(
            PopupWindowDecision.OPEN,
            PopupBlocking.windowDecision(
                isUserGesture = false,
                linkTapped = false,
                reported = true,
                fromUrl = page,
                toUrl = null,
                sized = false,
            ),
        )
    }

    @Test
    fun aCrossSiteScriptPopupIsBlockedWithItsTarget() {
        assertEquals(
            PopupWindowDecision.BLOCK,
            PopupBlocking.windowDecision(
                isUserGesture = false,
                linkTapped = false,
                reported = true,
                fromUrl = page,
                toUrl = "https://ads.other/x",
                sized = false,
            ),
        )
    }

    @Test
    fun aCrossSiteWindowFromAnIframeIsBlockedInsteadOfDropped() {
        // The frame's own report names the target, so the notice can.
        assertEquals(
            PopupWindowDecision.BLOCK,
            PopupBlocking.windowDecision(
                isUserGesture = false,
                linkTapped = false,
                reported = true,
                fromUrl = page,
                toUrl = "https://ads.other/x",
                sized = false,
            ),
        )
    }

    @Test
    fun aWindowWithNoReportFollowsTheTap() {
        // A typed `target=_blank` anchor reports nothing and opens; a page
        // opening one on its own has nothing to name, so it is dropped.
        assertEquals(
            PopupWindowDecision.OPEN,
            PopupBlocking.windowDecision(
                isUserGesture = true,
                linkTapped = false,
                reported = false,
                fromUrl = page,
                toUrl = null,
                sized = false,
            ),
        )
        assertEquals(
            PopupWindowDecision.DROP,
            PopupBlocking.windowDecision(
                isUserGesture = false,
                linkTapped = false,
                reported = false,
                fromUrl = page,
                toUrl = null,
                sized = false,
            ),
        )
    }

    @Test
    fun aTapOnlyOpensTheWindowItAskedFor() {
        assertEquals(
            PopupWindowDecision.OPEN,
            PopupBlocking.windowDecision(
                isUserGesture = true,
                linkTapped = true,
                reported = true,
                fromUrl = page,
                toUrl = "https://shop.other/",
                sized = false,
            ),
        )
        // A script riding the tap to another address is still a popup.
        assertEquals(
            PopupWindowDecision.BLOCK,
            PopupBlocking.windowDecision(
                isUserGesture = true,
                linkTapped = false,
                reported = true,
                fromUrl = page,
                toUrl = "https://ads.other/",
                sized = false,
            ),
        )
    }

    // MARK: - Redirects

    private val now = 100_000L

    private fun blocksRedirect(
        fromUrl: String? = page,
        toUrl: String? = "https://tracker.other/",
        navigationInFlight: Boolean = false,
        pageFinishedAt: Long = now - 10_000L,
        lastTouchAt: Long = now - 20_000L,
        appLoadAt: Long = now - 20_000L,
    ): Boolean = PopupBlocking.blocksRedirect(
        fromUrl = fromUrl,
        toUrl = toUrl,
        navigationInFlight = navigationInFlight,
        pageFinishedAt = pageFinishedAt,
        lastTouchAt = lastTouchAt,
        appLoadAt = appLoadAt,
        now = now,
    )

    @Test
    fun blocksASettledPagesRedirectToAnotherSite() {
        assertTrue(blocksRedirect())
    }

    @Test
    fun letsARedirectThroughWhileAPageLoads() {
        // A server redirect is part of reaching the page, not a page's own hop.
        assertFalse(blocksRedirect(navigationInFlight = true))
    }

    @Test
    fun letsARedirectThroughRightAfterThePageFinishes() {
        assertFalse(blocksRedirect(pageFinishedAt = now - 1_000L))
        // The settle time itself is still part of the load.
        assertFalse(blocksRedirect(pageFinishedAt = now - PopupBlocking.SETTLE_TIME))
        assertTrue(blocksRedirect(pageFinishedAt = now - PopupBlocking.SETTLE_TIME - 1L))
    }

    @Test
    fun letsARedirectThroughAfterARecipeTouch() {
        // A sign-in button may wait on the network before it redirects.
        assertFalse(blocksRedirect(lastTouchAt = now - 1_000L))
        assertFalse(blocksRedirect(lastTouchAt = now - PopupBlocking.TOUCH_WINDOW))
        assertTrue(blocksRedirect(lastTouchAt = now - PopupBlocking.TOUCH_WINDOW - 1L))
    }

    @Test
    fun letsARedirectThroughAfterTheAppsOwnLoad() {
        assertFalse(blocksRedirect(appLoadAt = now - 1_000L))
        assertFalse(blocksRedirect(appLoadAt = now - PopupBlocking.TOUCH_WINDOW))
        assertTrue(blocksRedirect(appLoadAt = now - PopupBlocking.TOUCH_WINDOW - 1L))
    }

    @Test
    fun letsASameSiteRedirectThrough() {
        assertFalse(blocksRedirect(toUrl = "https://news.example/moved"))
        assertFalse(blocksRedirect(toUrl = "https://m.news.example/other"))
    }

    @Test
    fun letsARedirectThroughBeforeAPageEverFinished() {
        assertFalse(blocksRedirect(pageFinishedAt = 0L))
    }

    @Test
    fun opensABlankOrHostlessRedirect() {
        assertFalse(blocksRedirect(toUrl = "about:blank"))
        assertFalse(blocksRedirect(toUrl = "https:///nohost"))
        assertFalse(blocksRedirect(toUrl = null))
        assertFalse(blocksRedirect(fromUrl = "about:blank"))
    }

    // MARK: - Window features

    @Test
    fun readsAWidthOrHeightInTheFeatures() {
        assertTrue(PopupBlocking.sizedFeatures("width=500,height=600"))
        assertTrue(PopupBlocking.sizedFeatures("height=600"))
        assertTrue(PopupBlocking.sizedFeatures("WIDTH = 400, left=0"))
        // Spaces separate features as commas do.
        assertTrue(PopupBlocking.sizedFeatures("toolbar=no width=600 height=400"))
        assertTrue(PopupBlocking.sizedFeatures("innerWidth=600"))
        assertFalse(PopupBlocking.sizedFeatures("toolbar=no menubar=no"))
        assertFalse(PopupBlocking.sizedFeatures(""))
        assertFalse(PopupBlocking.sizedFeatures(null))
        // A window that only positions itself is not a sized popup.
        assertFalse(PopupBlocking.sizedFeatures("left=10,top=20,scrollbars=yes"))
    }

    // MARK: - Injected script

    @Test
    fun thePopupScriptWrapsWindowOpenOncePerDocument() {
        // A popup window's first document gets this both at document start and
        // by hand once it commits; the guard is what makes the second run a
        // no-op instead of a second wrapper around `window.open`.
        val guard = POPUP_WINDOW_SCRIPT.indexOf("if (window.__zenPopupGuarded) return;")
        val wrapper = POPUP_WINDOW_SCRIPT.indexOf("window.open = function")
        assertTrue("the guard is in the script", guard >= 0)
        assertTrue("the wrapper is in the script", wrapper >= 0)
        assertTrue("the guard runs before the wrapper", guard < wrapper)
    }

    // MARK: - Notices

    @Test
    fun namesTheBlockedSiteInTheNotice() {
        val popup = PopupBlocking.popupBlockedMessage("https://www.ads.example/x")
        assertTrue(popup.startsWith("Popup blocked · "))
        assertTrue(popup.endsWith("ads.example"))
        val redirect = PopupBlocking.redirectBlockedMessage("https://track.example/")
        assertTrue(redirect.startsWith("Redirect blocked · "))
        assertTrue(redirect.endsWith("track.example"))
    }
}
