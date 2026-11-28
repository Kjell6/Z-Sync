package de.kjell.zencompanion

import de.kjell.zencompanion.data.InMemorySiteTranslationRules
import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.data.shouldAutoTranslate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The automatic translation decision and the site rules behind it: both are
 * plain Kotlin, so they run here without a WebView or SharedPreferences.
 */
class SiteTranslationRulesTests {

    @Test
    fun automaticTranslationNeedsAWebPageTheSiteAndTheSwitch() {
        data class Case(
            val rule: SiteTranslationRule,
            val auto: Boolean,
            val url: String,
            val expected: Boolean,
        )

        val cases = listOf(
            // The reader's switch alone.
            Case(SiteTranslationRule.DEFAULT, true, "https://example.com/article", true),
            Case(SiteTranslationRule.DEFAULT, false, "https://example.com/article", false),
            // "Always translate" works with the switch off.
            Case(SiteTranslationRule.ALWAYS, false, "https://example.com/article", true),
            Case(SiteTranslationRule.ALWAYS, true, "http://example.com/", true),
            // "Never translate" wins over everything.
            Case(SiteTranslationRule.NEVER, true, "https://example.com/article", false),
            Case(SiteTranslationRule.NEVER, false, "https://example.com/article", false),
            // Only real web pages are translated.
            Case(SiteTranslationRule.ALWAYS, true, "ftp://example.com/file", false),
            Case(SiteTranslationRule.ALWAYS, true, "about:blank", false),
            Case(SiteTranslationRule.ALWAYS, true, "", false),
            // Schemes are case-insensitive, as in every browser.
            Case(SiteTranslationRule.DEFAULT, true, "HTTPS://Example.COM/path", true),
        )

        cases.forEach { case ->
            assertEquals(
                "${case.rule} / auto=${case.auto} / ${case.url}",
                case.expected,
                shouldAutoTranslate(case.rule, case.auto, case.url),
            )
        }
    }

    @Test
    fun aSiteIsFoldedAndKeptInOneSet() {
        val rules = InMemorySiteTranslationRules()
        assertEquals(SiteTranslationRule.DEFAULT, rules.rule("www.example.com"))

        // Case and a trailing dot are the same site, and `www.` folds away.
        rules.set("WWW.Example.COM.", SiteTranslationRule.ALWAYS)
        assertEquals(SiteTranslationRule.ALWAYS, rules.rule("example.com"))
        assertEquals(SiteTranslationRule.ALWAYS, rules.rule("www.example.com"))

        // One answer per site: the new one replaces the old one.
        rules.set("example.com", SiteTranslationRule.NEVER)
        assertEquals(SiteTranslationRule.NEVER, rules.rule("www.example.com"))
        assertEquals(SiteTranslationRule.NEVER, rules.rule("www.example.com."))

        rules.set("example.com", SiteTranslationRule.DEFAULT)
        assertEquals(SiteTranslationRule.DEFAULT, rules.rule("example.com"))
    }

    @Test
    fun aPrivatePagesAnswersStayInMemory() {
        // No Context, no SharedPreferences: the store works all the same, and
        // a second page's answers are its own.
        val first = InMemorySiteTranslationRules()
        val second = InMemorySiteTranslationRules()

        first.set("example.com", SiteTranslationRule.NEVER)

        assertEquals(SiteTranslationRule.NEVER, first.rule("example.com"))
        assertEquals(SiteTranslationRule.DEFAULT, second.rule("example.com"))
        assertFalse(shouldAutoTranslate(first.rule("example.com"), true, "https://example.com"))
        assertTrue(shouldAutoTranslate(second.rule("example.com"), true, "https://example.com"))
    }
}
