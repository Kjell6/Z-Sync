package de.kjell.zencompanion.data

import android.content.Context
import android.content.SharedPreferences
import java.net.URI
import java.util.Locale

/**
 * How pages are translated: the language they are translated into, and
 * whether a page is translated as soon as it loads.
 *
 * iOS port: the translation settings in `Browser/Translation/PageTranslation.swift`.
 */
object TranslationSettings {
    /** The language chosen in Settings; empty means the phone's own. */
    const val KEY_TARGET_LANGUAGE = "translation_target_language"

    /** Whether a page is translated as soon as it finishes loading. */
    const val KEY_AUTO = "translation_auto"

    fun targetLanguage(context: Context): String =
        prefs(context).getString(KEY_TARGET_LANGUAGE, "").orEmpty()

    fun setTargetLanguage(context: Context, language: String) {
        prefs(context).edit().putString(KEY_TARGET_LANGUAGE, language).apply()
    }

    fun autoEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO, false)

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO, enabled).apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(BrowserSettings.PREFS_NAME, Context.MODE_PRIVATE)
}

/** What a site says about being translated without the reader asking. */
enum class SiteTranslationRule {
    DEFAULT,
    ALWAYS,
    NEVER,
}

/**
 * The key a site's answer is saved under: the same folded host the blocking
 * switches use, so `www.` and case never split one site in two.
 */
fun siteTranslationKey(host: String): String = blockingSiteKey(host)

/**
 * Whether a page at [url] is translated without the reader asking: only web
 * pages, never a site marked "Never translate", and either the site's own
 * "Always translate" or the switch in Settings.
 */
fun shouldAutoTranslate(
    rule: SiteTranslationRule,
    autoEnabled: Boolean,
    url: String,
): Boolean {
    if (rule == SiteTranslationRule.NEVER) return false
    if (rule != SiteTranslationRule.ALWAYS && !autoEnabled) return false
    return isWebPageUrl(url)
}

/**
 * http and https only. Plain string checks would take `https://` inside a
 * query for the page's own scheme, so the URL is parsed.
 */
internal fun isWebPageUrl(url: String): Boolean = runCatching {
    URI(url.trim()).scheme?.lowercase(Locale.ROOT).let { it == "http" || it == "https" }
}.getOrDefault(false)

/**
 * A site's answer about automatic translation. Without a saved store the
 * answers live in memory only, as a private page's do.
 */
interface SiteTranslationRules {
    fun rule(host: String): SiteTranslationRule
    fun set(host: String, rule: SiteTranslationRule)
}

/**
 * A private page's own answers: nothing is read from the phone's saved rules
 * and nothing is written down. The global switch still applies to the page.
 */
class InMemorySiteTranslationRules : SiteTranslationRules {
    private var always = emptySet<String>()
    private var never = emptySet<String>()

    override fun rule(host: String): SiteTranslationRule {
        val key = siteTranslationKey(host)
        return when (key) {
            in always -> SiteTranslationRule.ALWAYS
            in never -> SiteTranslationRule.NEVER
            else -> SiteTranslationRule.DEFAULT
        }
    }

    override fun set(host: String, rule: SiteTranslationRule) {
        val key = siteTranslationKey(host)
        // One answer per site: it leaves whichever set held it before.
        always = always - key
        never = never - key
        when (rule) {
            SiteTranslationRule.ALWAYS -> always = always + key
            SiteTranslationRule.NEVER -> never = never + key
            SiteTranslationRule.DEFAULT -> Unit
        }
    }
}

/**
 * The phone's answers, saved in `page_translation` as two sets of hosts; a
 * host sits in at most one of them. ([start] loads the store.)
 */
object SiteTranslationRulesStore : SiteTranslationRules {
    private const val PREFS = "page_translation"
    private const val KEY_ALWAYS = "always_sites"
    private const val KEY_NEVER = "never_sites"

    private var prefs: SharedPreferences? = null

    fun start(context: Context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    override fun rule(host: String): SiteTranslationRule {
        val key = siteTranslationKey(host)
        if (key in saved(KEY_ALWAYS)) return SiteTranslationRule.ALWAYS
        if (key in saved(KEY_NEVER)) return SiteTranslationRule.NEVER
        return SiteTranslationRule.DEFAULT
    }

    override fun set(host: String, rule: SiteTranslationRule) {
        val stored = prefs ?: return
        val key = siteTranslationKey(host)
        val always = saved(KEY_ALWAYS) - key
        val never = saved(KEY_NEVER) - key
        val edited = stored.edit()
            .putStringSet(KEY_ALWAYS, when (rule) {
                SiteTranslationRule.ALWAYS -> always + key
                else -> always
            })
            .putStringSet(KEY_NEVER, when (rule) {
                SiteTranslationRule.NEVER -> never + key
                else -> never
            })
        edited.apply()
    }

    /** A copy: the set a preference answers is the store's, not the caller's. */
    private fun saved(name: String): Set<String> =
        prefs?.getStringSet(name, null).orEmpty().toSet()
}
