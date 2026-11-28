package de.kjell.zencompanion

import de.kjell.zencompanion.data.BlockCategory
import de.kjell.zencompanion.data.BlockList
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.CosmeticFilters
import de.kjell.zencompanion.data.CosmeticPayload
import de.kjell.zencompanion.data.COSMETIC_LOADING
import de.kjell.zencompanion.data.FilterList
import de.kjell.zencompanion.data.FilterListUpdates
import de.kjell.zencompanion.data.blockingCategory
import de.kjell.zencompanion.data.blockingSiteKey
import de.kjell.zencompanion.data.cosmeticCSS
import de.kjell.zencompanion.ui.browser.BlockingCard
import de.kjell.zencompanion.ui.browser.COSMETIC_SCRIPT
import de.kjell.zencompanion.ui.browser.consentScriptSource
import de.kjell.zencompanion.ui.sheets.listDate
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentBlockingTests {
    @Test
    fun everythingStartsOn() {
        val settings = ContentBlockingSettings()
        BlockCategory.entries.forEach { assertTrue(settings.isOn(it, "news.example")) }
        // The element-hiding switch is a fourth one, and starts on too.
        assertTrue(settings.cosmetic)
    }

    @Test
    fun siteSwitchesTurnOffOneCategoryForOneSite() {
        val settings = ContentBlockingSettings().withSite(BlockCategory.COOKIE_BANNERS, "www.News.example", on = false)
        assertFalse(settings.isOn(BlockCategory.COOKIE_BANNERS, "news.example"))
        assertTrue(settings.isOn(BlockCategory.ADS, "news.example"))
        assertTrue(settings.isOn(BlockCategory.COOKIE_BANNERS, "other.example"))
        assertEquals(setOf("news.example"), settings.cookieBannerSitesOff())

        val back = settings.withSite(BlockCategory.COOKIE_BANNERS, "news.example", on = true)
        assertTrue(back.isOn(BlockCategory.COOKIE_BANNERS, "news.example"))
    }

    @Test
    fun aSiteCannotTurnOnWhatSettingsTurnedOff() {
        val settings = ContentBlockingSettings().with(BlockCategory.ADS, false)
        assertFalse(settings.isOn(BlockCategory.ADS, "news.example"))
        assertFalse(settings.withSite(BlockCategory.ADS, "news.example", on = true).isOn(BlockCategory.ADS, "news.example"))
    }

    @Test
    fun allOffForSiteOnlyCountsSwitchesThatAreOn() {
        var settings = ContentBlockingSettings().with(BlockCategory.COOKIE_BANNERS, false)
        settings = settings.withSite(BlockCategory.ADS, "news.example", false)
        assertFalse(settings.allOffFor("news.example"))
        settings = settings.withSite(BlockCategory.TRACKERS, "news.example", false)
        assertTrue(settings.allOffFor("news.example"))

        val nothingOn = ContentBlockingSettings(ads = false, trackers = false, cookieBanners = false)
        assertFalse(nothingOn.allOffFor("news.example"))
    }

    @Test
    fun siteKeysDropWwwAndCase() {
        assertEquals("news.example", blockingSiteKey("WWW.News.Example."))
        assertEquals("en.m.wikipedia.org", blockingSiteKey("en.m.wikipedia.org"))
    }

    @Test
    fun cardFollowsThePage() {
        val on = ContentBlockingSettings()
        assertEquals(BlockingCard.Blocked(15), BlockingCard.of(on, "news.example", 15, showingOriginal = false))
        assertEquals(BlockingCard.Hidden, BlockingCard.of(on, "news.example", 0, showingOriginal = false))
        assertEquals(BlockingCard.Hidden, BlockingCard.of(on, null, 4, showingOriginal = false))
        assertEquals(BlockingCard.ShowingOriginal, BlockingCard.of(on, "news.example", 0, showingOriginal = true))

        val off = BlockCategory.entries.fold(on) { s, c -> s.withSite(c, "www.news.example", false) }
        assertEquals(BlockingCard.OffForSite("news.example"), BlockingCard.of(off, "www.news.example", 0, showingOriginal = false))
    }

    @Test
    fun listsAreDueDailyAndAfterTheClockMovesBack() {
        val now = 1_800_000_000_000L
        assertEquals(24L * 60 * 60 * 1000, FilterListUpdates.INTERVAL_MS)
        assertTrue(FilterListUpdates.isDue(0, now))
        assertFalse(FilterListUpdates.isDue(now - FilterListUpdates.INTERVAL_MS + 1, now))
        assertTrue(FilterListUpdates.isDue(now - FilterListUpdates.INTERVAL_MS, now))
        assertTrue(FilterListUpdates.isDue(now + 60_000, now))
    }

    @Test
    fun downloadsMustBeRealFilterLists() {
        assertNull(FilterListUpdates.accept("<html>Service unavailable</html>"))
        assertNull(FilterListUpdates.accept("[Adblock Plus 2.0]\n||ads.example^\n"))
        val big = buildString {
            append("[Adblock Plus 2.0]\n! Version: 1\n")
            repeat(FilterListUpdates.MIN_RULES) { append("||ads$it.example^\n") }
        }
        assertNotNull(FilterListUpdates.accept(big))
    }

    /** The smallest real list, Peter Lowe's, has about 3,500 rules. */
    @Test
    fun aSmallButRealListIsAccepted() {
        val peterLowe = buildString {
            append("[Adblock Plus 1.1]\n")
            append("!Blocklist for use with Adblock Plus. Use the following URL to add\n")
            append("!Last modified: Thu, 26 Nov 2026 22:00:47 GMT\n")
            repeat(3_500) { append("||ads$it.example^\n") }
        }
        val parsed = FilterListUpdates.accept(peterLowe)
        assertNotNull(parsed)
        assertEquals(3_500, parsed!!.ruleCount)
    }

    @Test
    fun listsWithoutABundledCopyAreUsedOnlyAfterADownload() {
        val peterLowe = FilterList.byId.getValue("peterlowe")
        assertNull(peterLowe.assetName)
        assertNull(FilterList.byId.getValue("hagezi-light").assetName)
        assertEquals("easylist.txt", FilterList.EASYLIST.assetName)
        assertEquals("easyprivacy.txt", FilterList.EASYPRIVACY.assetName)
    }

    @Test
    fun everyListOfAnEnabledCategoryBlocks() {
        val ads1 = BlockList.parse("[Adblock Plus 2.0]\n||one.example^\n")
        val ads2 = BlockList.parse("[Adblock Plus 2.0]\n||two.example^\n")
        val lists = mapOf("easylist" to ads1, "peterlowe" to ads2)
        val on = ContentBlockingSettings()
        assertEquals(BlockCategory.ADS, blockingCategory(lists, "one.example", "news.example", on))
        assertEquals(BlockCategory.ADS, blockingCategory(lists, "cdn.two.example", "news.example", on))
        assertNull(blockingCategory(lists, "three.example", "news.example", on))
        // The ads switch covers every list in the category, a site's own off
        // switch too.
        val adsOff = ContentBlockingSettings(ads = false)
        assertNull(blockingCategory(lists, "two.example", "news.example", adsOff))
        val offForSite = on.withSite(BlockCategory.ADS, "news.example", on = false)
        assertNull(blockingCategory(lists, "two.example", "news.example", offForSite))
        assertEquals(BlockCategory.ADS, blockingCategory(lists, "two.example", "other.example", offForSite))
    }

    @Test
    fun bundledListWinsWhenTheDownloadIsOlder() {
        val bundled = parsedList("202611010000")
        val older = parsedList("202610242150")
        val sameDay = parsedList("202611010000")
        val newer = parsedList("202612010000")
        // The instance, not its version: a null choice has no version either.
        assertSame(bundled, FilterListUpdates.chooseList(bundled, older))
        assertSame(sameDay, FilterListUpdates.chooseList(bundled, sameDay))
        assertSame(newer, FilterListUpdates.chooseList(bundled, newer))
    }

    @Test
    fun aMissingCopyOrVersionFallsBackToTheOther() {
        val bundled = parsedList("202611010000")
        val downloaded = parsedList("202610242150")
        val withoutVersion = parsedList(null)
        assertSame(bundled, FilterListUpdates.chooseList(bundled, null))
        assertSame(downloaded, FilterListUpdates.chooseList(null, downloaded))
        assertNull(FilterListUpdates.chooseList(null, null))
        // Without a version on either side the download is kept, as before.
        assertSame(downloaded, FilterListUpdates.chooseList(withoutVersion, downloaded))
        assertSame(withoutVersion, FilterListUpdates.chooseList(bundled, withoutVersion))
    }

    @Test
    fun consentScriptSkipsTheSitesTurnedOff() {
        val script = consentScriptSource("BUNDLE();", setOf("b.example", "a.example", "x\"y"))
        assertTrue(script.contains("""var skip = ["a.example","b.example","xy"];"""))
        assertTrue(script.contains("BUNDLE();"))
        assertTrue(script.trim().endsWith("})();"))
    }

    @Test
    fun captionUsesTheListDate() {
        assertEquals("24 Oct 2026", listDate("24 Oct 2026 21:50 UTC"))
        // A header may double a space: empty fields are not fields.
        assertEquals("24 Oct 2026", listDate("24  Oct 2026 21:50 UTC"))
        // Peter Lowe's header puts the weekday before the day.
        assertEquals("26 Nov 2026", listDate("Thu, 26 Nov 2026 22:00:47 GMT"))
        assertNull(listDate("soon"))
    }

    @Test
    fun peterLowesHeaderNeedsNoSpaceAfterTheBang() {
        // Peter Lowe's file writes `!Last modified:` and `!Version:` without
        // the space EasyList has after the `!`.
        val list = BlockList.parse(
            buildString {
                append("[Adblock Plus 1.1]\n")
                append("!Version: 202611260001\n")
                append("!Last modified: Thu, 26 Nov 2026 22:00:47 GMT\n")
                append("||ads.example^\n")
            },
        )
        assertEquals("202611260001", list.version)
        assertEquals("Thu, 26 Nov 2026 22:00:47 GMT", list.lastModified)
        // The header reaches the caption as the newest list date.
        assertEquals(
            "26 Nov 2026",
            FilterListUpdates.newestLastModified(listOfNotNull(list.lastModified))?.let(::listDate),
        )
    }

    @Test
    fun captionUsesTheNewestListDate() {
        assertEquals(
            "26 Nov 2026",
            listDate(
                FilterListUpdates.newestLastModified(
                    listOf("24 Oct 2026 21:50 UTC", "Thu, 26 Nov 2026 22:00:47 GMT"),
                )!!,
            ),
        )
        assertEquals(
            "1 Dec 2026",
            listDate(
                FilterListUpdates.newestLastModified(
                    listOf("Thu, 26 Nov 2026 22:00:47 GMT", "1 Dec 2026 03:00 UTC"),
                )!!,
            ),
        )
        // Undated lines never win, and a list with none leaves the caption alone.
        assertEquals("24 Oct 2026 21:50 UTC", FilterListUpdates.newestLastModified(listOf("soon", "24 Oct 2026 21:50 UTC")))
        assertNull(FilterListUpdates.newestLastModified(listOf("soon", "")))
    }

    @Test
    fun theCosmeticScriptHidesOncePerDocument() {
        // Injected at document start, and again by hand for a popup window's
        // first document: the guard keeps the rules from being added twice.
        val guard = COSMETIC_SCRIPT.indexOf("if (window.__zenCosmeticApplied) return;")
        val assigned = COSMETIC_SCRIPT.indexOf("window.__zenCosmeticApplied = true;")
        assertTrue("the guard is in the script", guard >= 0)
        assertTrue("the flag is set after the guard, never before", assigned > guard)
        // A page that opens while the lists are still read keeps asking.
        assertTrue(COSMETIC_SCRIPT.contains("raw === 'loading'"))
        // A blocked sheet (a strict page policy) still gets the rules as a
        // text block of complete rules, never a page left marked as applied
        // with nothing in it.
        assertTrue(COSMETIC_SCRIPT.contains("style.textContent = chunks.join('\\n')"))
        assertTrue(COSMETIC_SCRIPT.contains("if (!style.sheet && style.parentNode)"))
    }

    @Test
    fun cosmeticChunksAreGenericMinusExceptionsPlusTheSitesOwnRules() {
        val filters = CosmeticFilters.parse(
            listOf("##.ad-banner\n##.ad-slot\nnews.example##.promo\nx.com#@#.ad-banner\n"),
        )
        val payload = CosmeticPayload(filters)

        // The common case: the cached generic chunk, then the site's own rule.
        assertEquals(
            listOf(
                ".ad-banner,\n.ad-slot{display:none!important}",
                ".promo{display:none!important}",
            ),
            payload.chunksFor("www.news.example"),
        )
        // An exception removes just that selector from the generic rule.
        assertEquals(listOf(".ad-slot{display:none!important}"), payload.chunksFor("x.com"))
        // A site with no rules of its own gets the generic rules only.
        assertEquals(listOf(".ad-banner,\n.ad-slot{display:none!important}"), payload.chunksFor("other.example"))
        assertEquals(emptyList<String>(), CosmeticPayload(CosmeticFilters.parse(listOf(""))).chunksFor("other.example"))
    }

    @Test
    fun cosmeticCSSIsEmptyWhenASwitchOrTheSiteTurnsItOff() {
        val filters = CosmeticFilters.parse(listOf("##.ad-banner\nnews.example##.promo\n"))
        val payload = CosmeticPayload(filters)
        val on = ContentBlockingSettings()

        val chunks = JSONArray(cosmeticCSS(payload, "news.example", "news.example", on))
        assertEquals(2, chunks.length())
        assertEquals(".ad-banner{display:none!important}", chunks.getString(0))
        assertEquals(".promo{display:none!important}", chunks.getString(1))

        // A frame without a host of its own uses the top page's rules.
        val frame = JSONArray(cosmeticCSS(payload, "", "news.example", on))
        assertEquals(".promo{display:none!important}", frame.getString(1))

        assertEquals("[]", cosmeticCSS(payload, "news.example", "news.example", on.copy(cosmetic = false)))
        assertEquals("[]", cosmeticCSS(payload, "news.example", "news.example", on.copy(ads = false)))
        assertEquals(
            "[]",
            cosmeticCSS(
                payload,
                "news.example",
                "news.example",
                on.withSite(BlockCategory.ADS, "news.example", on = false),
            ),
        )
    }

    @Test
    fun cosmeticCSSWaitsWhileTheListsLoad() {
        val on = ContentBlockingSettings()
        // Not loaded yet: a distinct answer, so the script asks again.
        assertEquals(COSMETIC_LOADING, cosmeticCSS(null, "news.example", "news.example", on))
        assertNotEquals("[]", cosmeticCSS(null, "news.example", "news.example", on))
        // A switch or the site still turns it off, even while loading.
        assertEquals("[]", cosmeticCSS(null, "news.example", "news.example", on.copy(cosmetic = false)))
        assertEquals("[]", cosmeticCSS(null, "news.example", "news.example", on.copy(ads = false)))
        assertEquals(
            "[]",
            cosmeticCSS(null, "news.example", "news.example", on.withSite(BlockCategory.ADS, "news.example", on = false)),
        )
    }

    /** A minimal list that parses, so the choice tests need no bundled files. */
    private fun parsedList(version: String?): BlockList {
        val header = if (version == null) "" else "! Version: $version\n"
        return BlockList.parse("[Adblock Plus 2.0]\n$header||ads.example^\n")
    }
}
