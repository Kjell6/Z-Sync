package de.kjell.zencompanion

import de.kjell.zencompanion.data.BlockList
import de.kjell.zencompanion.data.BlockResourceType
import de.kjell.zencompanion.data.FilterList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BlockListTests {
    private val sample = """
        [Adblock Plus 2.0]
        ! Version: 202610242150
        ! Title: EasyList
        ! Last modified: 24 Oct 2026 21:50 UTC
        ||ads.example^
        ||tracker.example^${'$'}third-party
        ||pixel.example^${'$'}script,image
        ||popup.example^${'$'}popup
        ||scam.example^${'$'}document
        ||one-site.example^${'$'}domain=news.example
        ||path.example/ads/
        ##.ad-banner
        @@||ads.example^${'$'}domain=shop.example|~other.example
        @@||cdn.ads.example^
        @@||own.tracker.example^${'$'}~third-party
        ||own.tracker.example^
        @@||safe.example^${'$'}document
        ||widget.example^
        @@||jetzt.de^${'$'}generichide
        ||cdn2.example^
        @@||cdn2.example^${'$'}script
        @@||ads.example^${'$'}domain=bad"site.example|shop2.example
    """.trimIndent()

    private val list = BlockList.parse(sample)

    @Test
    fun readsTheHeader() {
        assertEquals("202610242150", list.version)
    }

    @Test
    fun keepsOnlyDomainRulesItCanApply() {
        assertEquals(setOf("ads.example", "own.tracker.example", "widget.example", "cdn2.example"), list.anywhere)
        assertEquals(setOf("tracker.example"), list.thirdParty)
        assertEquals(setOf("pixel.example", "one-site.example"), list.scoped.keys)
        assertEquals(listOf("||path.example/ads/"), list.urlRules.map { it.pattern })
        assertEquals(8, list.ruleCount)
    }

    @Test
    fun urlAndPathRulesMatchAndRespectExceptions() {
        val rules = BlockList.parse(
            """
            ||site.example/ads/*${'$'}script
            /pagead/js/
            ||video.example/api/stats/ads^
            @@||site.example/ads/allowed.js
            /[a-z0-9]{8}/
            /a/
            """.trimIndent(),
        )
        assertEquals(3, rules.urlRules.size)
        assertEquals(1, rules.urlExceptions.size)

        assertTrue(
            rules.blocks(
                "site.example",
                "site.example",
                BlockResourceType.SCRIPT,
                "https://site.example/ads/banner.js",
            ),
        )
        assertFalse(
            rules.blocks(
                "site.example",
                "site.example",
                BlockResourceType.IMAGE,
                "https://site.example/ads/banner.png",
            ),
        )
        assertFalse(
            rules.blocks(
                "site.example",
                "site.example",
                BlockResourceType.SCRIPT,
                "https://site.example/ads/allowed.js",
            ),
        )
        assertFalse(
            rules.blocks(
                "site.example",
                "site.example",
                BlockResourceType.SCRIPT,
                "https://site.example/app/main.js",
            ),
        )

        assertTrue(
            rules.blocks(
                "cdn.other.example",
                "news.example",
                requestUrl = "https://cdn.other.example/v2/pagead/js/loader.js",
            ),
        )
        assertTrue(
            rules.blocks(
                "www.video.example",
                "www.video.example",
                requestUrl = "https://www.video.example/api/stats/ads?id=1",
            ),
        )
        assertTrue(
            rules.blocks(
                "video.example",
                "video.example",
                requestUrl = "https://video.example/api/stats/ads",
            ),
        )
        assertFalse(
            rules.blocks(
                "video.example",
                "video.example",
                requestUrl = "https://video.example/api/stats/adsense",
            ),
        )
    }

    @Test
    fun scopedDomainAndResourceTypeRules() {
        assertTrue(list.blocks("pixel.example", "news.example", BlockResourceType.SCRIPT))
        assertTrue(list.blocks("pixel.example", "news.example", BlockResourceType.IMAGE))
        assertFalse(list.blocks("pixel.example", "news.example", BlockResourceType.STYLESHEET))
        assertFalse(list.blocks("pixel.example", "news.example", null))

        assertTrue(list.blocks("one-site.example", "news.example"))
        assertTrue(list.blocks("one-site.example", "sub.news.example"))
        assertFalse(list.blocks("one-site.example", "other.example"))

        val extra = BlockList.parse(
            """
            ||frame.example^${'$'}subdocument
            ||noimg.example^${'$'}~image
            ||firstonly.example^${'$'}~third-party
            ||exceptshop.example^${'$'}domain=~shop.example
            ||mixed.example^${'$'}domain=a.example|~b.example
            """.trimIndent(),
        )
        assertTrue(extra.blocks("frame.example", "news.example", BlockResourceType.SUBDOCUMENT))
        assertFalse(extra.blocks("frame.example", "news.example", BlockResourceType.SCRIPT))
        assertTrue(extra.blocks("noimg.example", "news.example", BlockResourceType.SCRIPT))
        assertFalse(extra.blocks("noimg.example", "news.example", BlockResourceType.IMAGE))
        assertTrue(extra.blocks("firstonly.example", "www.firstonly.example"))
        assertFalse(extra.blocks("firstonly.example", "news.example"))
        assertTrue(extra.blocks("exceptshop.example", "news.example"))
        assertFalse(extra.blocks("exceptshop.example", "www.shop.example"))
        assertFalse(extra.blocks("mixed.example", "a.example"))
    }

    @Test
    fun infersResourceTypeFromHeadersAndExtension() {
        assertEquals(BlockResourceType.SCRIPT, BlockResourceType.infer("https://a.example/x", mapOf("Sec-Fetch-Dest" to "script")))
        assertEquals(BlockResourceType.SUBDOCUMENT, BlockResourceType.infer("https://a.example/x", mapOf("sec-fetch-dest" to "iframe")))
        assertEquals(BlockResourceType.XMLHTTPREQUEST, BlockResourceType.infer("https://a.example/api", mapOf("Sec-Fetch-Dest" to "empty")))
        assertEquals(BlockResourceType.IMAGE, BlockResourceType.infer("https://a.example/x", mapOf("Accept" to "image/webp,*/*")))
        assertEquals(BlockResourceType.STYLESHEET, BlockResourceType.infer("https://a.example/site.css?v=1", emptyMap()))
        assertEquals(null, BlockResourceType.infer("https://a.example/unknown", emptyMap()))
    }

    @Test
    fun blocksTheDomainAndItsSubdomains() {
        assertTrue(list.blocks("ads.example", "news.example"))
        assertTrue(list.blocks("eu.ads.example", "news.example"))
        assertFalse(list.blocks("badads.example", "news.example"))
        assertFalse(list.blocks("popup.example", "news.example"))
        assertFalse(list.blocks("path.example", "news.example"))
    }

    @Test
    fun thirdPartyRulesSpareTheSiteItself() {
        assertTrue(list.blocks("tracker.example", "news.example"))
        assertFalse(list.blocks("tracker.example", "www.tracker.example"))
        assertFalse(list.blocks("tracker.example", null))
    }

    @Test
    fun exceptionsUndoBlocks() {
        assertFalse("allowed on shop.example", list.blocks("ads.example", "www.shop.example"))
        assertTrue("the ~ site is not an exception", list.blocks("ads.example", "other.example"))
        assertFalse("allowed everywhere", list.blocks("cdn.ads.example", "news.example"))
        assertFalse("first party allowed", list.blocks("own.tracker.example", "app.tracker.example"))
        assertTrue("third party still blocked", list.blocks("own.tracker.example", "news.example"))
        assertFalse("page exception", list.blocks("widget.example", "safe.example"))
        assertFalse("an exception for some types allows all", list.blocks("cdn2.example", "news.example"))
    }

    @Test
    fun exceptionSitesMustBePlainNames() {
        assertFalse(list.blocks("ads.example", "shop2.example"))
        assertTrue(list.blocks("ads.example", "bad\"site.example"))
    }

    @Test
    fun hostsAreCaseAndDotInsensitive() {
        assertTrue(list.blocks("ADS.Example.", "news.example"))
    }

    @Test
    fun sameSiteHandlesShortSecondLevelDomains() {
        assertTrue(BlockList.isSameSite("cdn.bbc.co.uk", "www.bbc.co.uk"))
        assertFalse(BlockList.isSameSite("bbc.co.uk", "itv.co.uk"))
        assertTrue(BlockList.isSameSite("a.example.com", "b.example.com"))
        assertFalse(BlockList.isSameSite("example.com", "example.net"))
        assertFalse(BlockList.isSameSite("example.com", "example.org"))
        assertTrue(BlockList.isSameSite("example.com", "cdn.example.com"))
        // A short site name under a two-letter country domain is one site, not two.
        assertTrue(BlockList.isSameSite("a.zdf.de", "b.zdf.de"))
        assertTrue(BlockList.isSameSite("a.example.co.uk", "b.example.co.uk"))
        assertFalse(BlockList.isSameSite("one.co.uk", "two.co.uk"))
        assertTrue(BlockList.isSameSite("a.example.com.au", "b.example.com.au"))
        assertFalse(BlockList.isSameSite("one.com.au", "two.com.au"))
        assertTrue(BlockList.isSameSite("a.example.id.au", "b.example.id.au"))
        assertFalse(BlockList.isSameSite("one.id.au", "two.id.au"))
    }

    @Test
    fun shortLabelsAreOnlySuffixUnderTheirOwnCountryDomain() {
        // `id` and `asn` are site names under most country domains, so only the
        // complete suffixes `id.au` and `asn.au` keep three labels.
        assertTrue(BlockList.isSameSite("cdn.id.de", "id.de"))
        assertFalse(BlockList.isSameSite("a.id.au", "b.id.au"))
        assertFalse(BlockList.isSameSite("a.asn.au", "b.asn.au"))
        val ownSite = BlockList.parse("||cdn.id.de^\$third-party")
        // The rule itself fires, so the next line proves the same-site exception.
        assertTrue("a resource on another site", ownSite.blocks("cdn.id.de", "other.example"))
        assertFalse("a resource on the page's own site", ownSite.blocks("cdn.id.de", "id.de"))
    }

    @Test
    fun bundledListsParse() {
        for (name in listOf("easylist", "easyprivacy")) {
            val file = File("src/main/assets/content-blocking/$name.txt")
            val parsed = BlockList.parse(file.readText())
            assertTrue("$name has rules", parsed.ruleCount > 10_000)
            assertTrue("$name has a version", parsed.version != null)
        }
    }

    @Test
    fun headerVersionMatchesTheFullParse() {
        assertEquals(list.version, BlockList.headerVersion(sample.reader()))
        assertEquals("1", BlockList.headerVersion("!Version: 1\n||a.example^".reader()))
        // A version line after the first rule isn't a header.
        assertEquals(null, BlockList.headerVersion("[Adblock Plus]\n||a.example^\n! Version: 2".reader()))
        for (name in listOf("easylist", "easyprivacy")) {
            val file = File("src/main/assets/content-blocking/$name.txt")
            assertEquals(name, BlockList.parse(file.readText()).version, file.bufferedReader().use { BlockList.headerVersion(it) })
        }
    }

    /** A leading `*` matches at any position, like trying each start. */
    @Test
    fun leadingWildcardMatchesAnywhere() {
        assertTrue(BlockList.matchesPattern("*banner*finish", "https://a.example/x/banner/y/finish"))
        assertFalse(BlockList.matchesPattern("*banner*finish", "https://a.example/x/banner/y"))
        assertTrue(BlockList.matchesPattern("*/ads^", "https://a.example/ads?x=1"))
        assertFalse(BlockList.matchesPattern("*/ads^", "https://a.example/adsense"))
        assertTrue(BlockList.matchesPattern("*.js|", "https://a.example/a.js"))
        assertFalse(BlockList.matchesPattern("*.js|", "https://a.example/a.json"))
        assertTrue(BlockList.matchesPattern("*banner|", "https://a.example/banner/x/banner"))
    }

    /** A rule whose word can sit inside a longer word of the URL is still found. */
    @Test
    fun rulesWithoutAWholeWordTokenStillMatch() {
        val list = BlockList.parse("*banner|\n/adframe\n||cdn.example/promo^\n")
        assertTrue(list.blocks("a.example", "a.example", requestUrl = "https://a.example/mybanner"))
        assertTrue(list.blocks("a.example", "a.example", requestUrl = "https://a.example/adframes.js"))
        assertTrue(list.blocks("cdn.example", "a.example", requestUrl = "https://cdn.example/promo?x=1"))
        assertFalse(list.blocks("a.example", "a.example", requestUrl = "https://a.example/banners/x"))
    }

    /** The regional lists for the phone's languages are on by default. */
    @Test
    fun defaultRegionalListsFollowPreferredLanguages() {
        assertEquals(setOf("easylist-de"), FilterList.defaultRegionalLists(listOf("de-DE", "en-US")))
        assertEquals(setOf("easylist-cn", "easylist-fr"), FilterList.defaultRegionalLists(listOf("zh-Hans-CN", "fr_CA")))
        assertEquals(emptySet<String>(), FilterList.defaultRegionalLists(listOf("en-GB")))
        assertEquals(listOf("German", "French", "Spanish", "Chinese", "Russian"), FilterList.regional.map { it.title })
    }
}
