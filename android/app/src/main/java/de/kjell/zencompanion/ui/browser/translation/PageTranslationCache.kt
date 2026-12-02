package de.kjell.zencompanion.ui.browser.translation

import java.util.Locale

/** The most answers the site cache keeps altogether. */
const val PageTranslationCacheLimit = 5000

/** How long a site's answers stay after the site was last used. */
const val PageTranslationCacheLifetimeMs = 10 * 60 * 1000L

/**
 * The translations a site already has, shared by every tab of the browser.
 *
 * Firefox keeps one of these per site instead of a page's own memo, and so
 * does this browser: Back, a reload and the next page of the same site get
 * their navigation, menus and footers without asking ML Kit again, since the
 * same words keep their translation while the site is in use. A site that has
 * not been used for ten minutes starts over, and the cache as a whole never
 * holds more than [PageTranslationCacheLimit] answers: the least recently used
 * go first.
 *
 * Coroutines from several tabs reach this, on and off the main thread, so all
 * of it is guarded by one lock. [now] is a parameter so a test can move the
 * clock instead of waiting ten minutes; it has to be monotonic, since a wall
 * clock the reader moves would otherwise expire a site's answers early.
 */
class PageTranslationCache(
    private val limit: Int = PageTranslationCacheLimit,
    private val lifetimeMs: Long = PageTranslationCacheLifetimeMs,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    /** One answer, named the way the page asks for it. */
    private data class Key(
        /** The page's host, lowercased. */
        val site: String,
        /** The page's language and the one it is translated into. */
        val source: String,
        val target: String,
        val text: String,
    )

    private val lock = Any()

    /** Access order: the entry read longest ago sits first, ready to go. */
    private val entries = LinkedHashMap<Key, String>(16, 0.75f, true)

    /** When each site was last used: its answers go ten minutes after that. */
    private val siteUsed = HashMap<String, Long>()

    /** How many answers each site still holds, so a site leaves with its last one. */
    private val siteAnswers = HashMap<String, Int>()

    /** How many answers the cache holds, across every site. */
    val size: Int
        get() = synchronized(lock) { entries.size }

    /** How many sites the cache still tracks, for the eviction test. */
    internal val siteCount: Int
        get() = synchronized(lock) { siteUsed.size }

    /**
     * The translation of [text] on [site] for this pair, when one is still
     * good. Reading it counts as using the site and the answer.
     */
    fun translation(site: String?, source: String, target: String, text: String): String? =
        synchronized(lock) {
            val key = key(site, source, target, text) ?: return null
            expireIfStale(key.site)
            val translation = entries[key] ?: return null
            siteUsed[key.site] = now()
            translation
        }

    /**
     * Keeps one answer. A blank one is no answer at all and is not stored: the
     * page keeps its own words for it, and a later run may do better.
     */
    fun store(site: String?, source: String, target: String, text: String, translation: String) {
        if (translation.isBlank()) return
        synchronized(lock) {
            val key = key(site, source, target, text) ?: return
            expireIfStale(key.site)
            if (entries.put(key, translation) == null) {
                siteAnswers[key.site] = (siteAnswers[key.site] ?: 0) + 1
            }
            siteUsed[key.site] = now()
            // One long page must not push every other site out for good: the
            // answer read longest ago is the one that goes.
            while (entries.size > limit) {
                val eldest = entries.keys.firstOrNull() ?: break
                entries.remove(eldest)
                dropAnswer(eldest.site)
            }
        }
    }

    /** Forgets everything, for a test that asks for a clean cache. */
    fun clear() {
        synchronized(lock) {
            entries.clear()
            siteUsed.clear()
            siteAnswers.clear()
        }
    }

    /**
     * One answer of [site] is gone. A site whose last answer left is no site
     * any more: keeping it tracked would hold a name and a time nobody uses.
     */
    private fun dropAnswer(site: String) {
        val left = (siteAnswers[site] ?: 1) - 1
        if (left > 0) {
            siteAnswers[site] = left
            return
        }
        siteAnswers.remove(site)
        siteUsed.remove(site)
    }

    /**
     * A site nobody has used for ten minutes starts over: a page reopened the
     * next day is worth translating again, and its words may read differently.
     */
    private fun expireIfStale(site: String) {
        val used = siteUsed[site] ?: return
        if (now() - used <= lifetimeMs) return
        siteUsed.remove(site)
        siteAnswers.remove(site)
        entries.keys.removeAll { it.site == site }
    }

    /** A key, or null for anything that cannot be cached: no site, no text. */
    private fun key(site: String?, source: String, target: String, text: String): Key? {
        val host = site?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (host.isEmpty() || text.isEmpty()) return null
        val from = source.trim().lowercase(Locale.ROOT)
        val to = target.trim().lowercase(Locale.ROOT)
        if (from.isEmpty() || to.isEmpty()) return null
        return Key(host, from, to, text)
    }
}
