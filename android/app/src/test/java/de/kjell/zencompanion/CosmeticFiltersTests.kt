package de.kjell.zencompanion

import de.kjell.zencompanion.data.CosmeticFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CosmeticFiltersTests {
    private val sample = """
        [Adblock Plus 2.0]
        ! Title: Test
        ##.ad-banner
        ##.ad-banner
        ##.ad-slot
        #@#.ad-slot
        example.com##.site-wide
        news.example##.promo
        a.example.com##.banner
        shop.example,News.Example##.promo
        ~skip.example##.negated
        example.com#@#.site-wide
        shop.example#@#.promo
        ##div[data-ad="x"]
        ##.good:not(.bad)
        ##.quote[title='x]y']
        ##[data-placement="rail:style"]
        ##.x:style(color:red)
        ##.filter:has-text(Ad)
        ##.ext:has(.inner)
        ##.xpath:-abp-contains(Ad)
        example.com#?#.procedural
        example.com#${'$'}#.styled
        example.com#%#//scriptlet()
        example.com#@?#.procedural-exception
        ##+js(set-constant, foo, 0)
        ##^script
        ##^script:has-text(ad)
        ##.braces{color:red}
        ##div[unbalanced
        ##.back\slash
    """.trimIndent()

    private val filters = CosmeticFilters.parse(listOf(sample))

    @Test
    fun keepsPlainSelectorsInOrder() {
        assertEquals(
            listOf(
                ".ad-banner",
                """div[data-ad="x"]""",
                ".good:not(.bad)",
                ".quote[title='x]y']",
                """[data-placement="rail:style"]""",
                ".ext:has(.inner)",
            ),
            filters.generic,
        )
    }

    /** A quoted value is text, not a token: only the selector around it counts. */
    @Test
    fun aQuotedValueNeverLooksProcedural() {
        assertTrue("""[data-placement="rail:style"]""" in filters.generic)
        assertFalse(".x:style(color:red)" in filters.generic)
        assertFalse(filters.byDomain.values.any { ".x:style(color:red)" in it })
    }

    @Test
    fun skipsProceduralExtendedAndUnbalancedRules() {
        for (selector in listOf(
            ".filter:has-text(Ad)", ".xpath:-abp-contains(Ad)",
            ".procedural", ".styled", "//scriptlet()", ".procedural-exception",
            "script:has-text(ad)", "^script", ".braces", "div[unbalanced", ".back\\slash",
            ".x:style(color:red)",
        )) {
            assertFalse(selector, filters.generic.contains(selector))
            assertFalse(selector, filters.byDomain.values.any { it.contains(selector) })
        }
        // The rejections are selective: plain rules from the same sample stay.
        assertTrue(filters.generic.isNotEmpty())
        assertTrue(filters.byDomain.isNotEmpty())
    }

    @Test
    fun negatedDomainAppliesEverywhereExceptExcludedSite() {
        assertEquals(setOf("skip.example"), filters.genericExcluded[".negated"])
        assertTrue(".negated" in filters.selectors("other.example"))
        assertFalse(".negated" in filters.selectors("skip.example"))
        assertFalse(".negated" in filters.selectors("sub.skip.example"))

        val mixed = CosmeticFilters.parse(listOf("example.com,~sub.example.com##.mixed\n"))
        assertEquals(listOf(".mixed"), mixed.selectors("example.com"))
        assertEquals(listOf(".mixed"), mixed.selectors("other.example.com"))
        assertEquals(emptyList<String>(), mixed.selectors("sub.example.com"))
    }

    @Test
    fun domainRulesAreLowercasedAndDeduplicated() {
        // The exception cancelled `example.com`'s own rule.
        assertNull(filters.byDomain["example.com"])
        assertEquals(listOf(".promo"), filters.byDomain["news.example"])
        assertEquals(listOf(".banner"), filters.byDomain["a.example.com"])
        // `news.example` and `News.Example` name the same rule, which is
        // cancelled on `shop.example` only.
        assertEquals(listOf(".promo"), filters.byDomain["news.example"])
        assertNull(filters.byDomain["shop.example"])
    }

    @Test
    fun lookupIncludesParentDomains() {
        assertEquals(listOf(".promo", ".negated"), filters.selectors("deals.news.example"))
        assertEquals(listOf(".banner", ".negated"), filters.selectors("x.a.example.com"))
        assertEquals(listOf(".promo", ".negated"), filters.selectors("news.example"))
        assertEquals(listOf(".negated"), filters.selectors("other.example"))
    }

    @Test
    fun domainExceptionCancelsTheDomainRule() {
        assertEquals(listOf(".negated"), filters.selectors("example.com"))
        assertEquals(listOf(".negated"), filters.selectors("shop.example"))
        assertEquals(listOf(".promo", ".negated"), filters.selectors("NEWS.Example."))
    }

    @Test
    fun genericExceptionHidesASelectorOnOneSiteAndItsSubdomains() {
        val filters = CosmeticFilters.parse(listOf("##.ad-banner\n##.ad-slot\nx.com#@#.ad-banner\n"))
        assertEquals(listOf(".ad-banner", ".ad-slot"), filters.generic)
        assertEquals(mapOf("x.com" to setOf(".ad-banner")), filters.exceptions)
        assertEquals(setOf(".ad-banner"), filters.excludedGeneric("www.x.com"))
        assertEquals(setOf(".ad-banner"), filters.excludedGeneric("sub.www.x.com"))
        assertEquals(emptySet<String>(), filters.excludedGeneric("y.com"))
    }

    @Test
    fun genericExceptionDoesNotRemoveTheSelectorEverywhere() {
        val filters = CosmeticFilters.parse(listOf("##.ad\nx.com#@#.ad\n"))
        assertTrue(filters.generic.contains(".ad"))
        assertTrue(filters.excludedGeneric("x.com").contains(".ad"))
        assertFalse(filters.excludedGeneric("y.com").contains(".ad"))
    }

    @Test
    fun aDomainlessExceptionAlsoRemovesTheDomainRules() {
        val filters = CosmeticFilters.parse(listOf("news.example##.x\nother.example##.x\nnews.example##.keep\n#@#.x\n"))
        assertEquals(listOf(".keep"), filters.selectors("news.example"))
        assertEquals(emptyList<String>(), filters.selectors("other.example"))
        assertEquals(listOf(".keep"), filters.byDomain["news.example"])
        assertFalse(filters.byDomain.keys.contains("other.example"))
    }

    @Test
    fun aDomainExceptionCancelsAnInheritedRuleOnlyForItsOwnSite() {
        val filters = CosmeticFilters.parse(
            listOf("example.com##.x\nexample.com##.keep\nnews.example.com#@#.x\n"),
        )
        // The parent domain and its other subdomains keep the rule.
        assertEquals(listOf(".x", ".keep"), filters.selectors("example.com"))
        assertEquals(listOf(".x", ".keep"), filters.selectors("shop.example.com"))
        // The excepting site and its subdomains lose only that selector.
        assertEquals(listOf(".keep"), filters.selectors("news.example.com"))
        assertEquals(listOf(".keep"), filters.selectors("a.news.example.com"))
    }

    @Test
    fun selectorsEndingInACombinatorOrCommaAreSkipped() {
        val filters = CosmeticFilters.parse(
            listOf("##.a >\n##.b +\n##.c ~\n##.d,\n##.ok > .child\n"),
        )
        assertTrue(filters.generic.contains(".ok > .child"))
        for (selector in listOf(".a >", ".b +", ".c ~", ".d,")) {
            assertFalse(selector, filters.generic.contains(selector))
        }
    }

    /**
     * One broken selector costs itself only: the selectors are joined into one
     * list, and a browser drops the whole list a malformed one sits in.
     */
    @Test
    fun aBrokenSelectorOnlyCostsItself() {
        val filters = CosmeticFilters.parse(
            listOf("##.keep\n##div > > span\n##> .leading\n##, .comma\n"),
        )
        assertEquals(listOf(".keep"), filters.generic)
        // A no-break space is part of an identifier, not CSS whitespace.
        val named = CosmeticFilters.parse(listOf("##.ad > \u00A0\n"))
        assertEquals(listOf(".ad > \u00A0"), named.generic)
    }

    @Test
    fun onlyAsciiPaddingIsTrimmed() {
        // A no-break space is part of the selector, not padding the list added.
        val filters = CosmeticFilters.parse(listOf("##.ad\u00A0\n##\u00A0.keep\n"))
        assertTrue(filters.generic.contains(".ad\u00A0"))
        assertTrue(filters.generic.contains("\u00A0.keep"))
    }

    @Test
    fun cssChunksLongSelectorLists() {
        assertEquals("", CosmeticFilters.css(emptyList()))
        assertEquals(".a,\n.b{display:none!important}", CosmeticFilters.css(listOf(".a", ".b")))

        val selectors = (0 until 1200).map { ".s$it" }
        val css = CosmeticFilters.css(selectors)
        val rules = css.split("{display:none!important}")
        assertEquals(4, rules.size) // three rules plus the empty tail
        assertEquals(500, rules[0].split(",\n").size)
        assertEquals(500, rules[1].split(",\n").size)
        assertEquals(200, rules[2].split(",\n").size)
    }

    @Test
    fun bundledEasyListHasGenericRules() {
        val text = File("src/main/assets/content-blocking/easylist.txt").readText()

        val started = System.nanoTime()
        val filters = CosmeticFilters.parse(listOf(text))
        val milliseconds = (System.nanoTime() - started) / 1_000_000
        val cssBytes = CosmeticFilters.css(filters.generic).toByteArray().size
        println(
            "easylist cosmetic rules: ${filters.generic.size} generic, " +
                "${filters.byDomain.size} domains, $cssBytes bytes of CSS, parsed in $milliseconds ms",
        )

        assertTrue("generic selectors", filters.generic.size > 1_000)
    }

    @Test
    fun proceduralAndScriptletRulesParseAndGenerateRuntime() {
        val filters = CosmeticFilters.parse(
            listOf(
                """
                news.example##article.card:has-text(Sponsored):upward(2)
                news.example#?#.banner:style(opacity: 0 !important)
                news.example##+js(set, adBlocked, false)
                news.example##+js(json-prune, adPlacements playerAds)
                news.example#@#+js(set, adBlocked, false)
                news.example##+js(unknown-scriptlet, foo)
                ##+js(set-constant, globalNotAllowed, true)
                ##article:has-text(GlobalNotAllowed)
                """.trimIndent(),
            ),
        )
        assertEquals(
            listOf(
                CosmeticFilters.ProceduralRule("article.card", hasText = "Sponsored", upward = "2"),
                CosmeticFilters.ProceduralRule(".banner", style = "opacity: 0 !important"),
            ),
            filters.proceduralRules("sub.news.example"),
        )
        assertEquals(
            listOf(CosmeticFilters.ScriptletRule("json-prune", listOf("adPlacements playerAds"))),
            filters.scriptlets("news.example"),
        )
        assertEquals("", filters.runtimePayloadJSON("other.example"))
        val payload = filters.runtimePayloadJSON("news.example")
        assertTrue(payload.contains("json-prune"))
        assertTrue(payload.contains("Sponsored"))

        // Subdomain `#@#` exceptions and negated-domain exclusions cancel inherited parent rules.
        val inherited = CosmeticFilters.parse(
            listOf(
                """
                news.example##+js(set, flag, true)
                login.news.example#@#+js(set, flag, true)
                news.example,~shop.news.example##article:has-text(Promo)
                """.trimIndent(),
            ),
        )
        assertEquals(1, inherited.scriptlets("news.example").size)
        assertEquals(1, inherited.scriptlets("sub.news.example").size)
        assertTrue(inherited.scriptlets("login.news.example").isEmpty())
        assertTrue(inherited.scriptlets("a.login.news.example").isEmpty())
        assertEquals(1, inherited.proceduralRules("news.example").size)
        assertTrue(inherited.proceduralRules("shop.news.example").isEmpty())
    }
}
