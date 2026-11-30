package de.kjell.zencompanion.data

/**
 * The page element rules of one EasyList-format filter list: plain CSS
 * selectors from `##selector` / `domains##selector` rules, plus the exceptions
 * `#@#selector` that undo them. Only selectors a WebView can apply as-is are
 * kept: procedural and extended rules (`#?#`, `#$#`, `#%#`, `##+js(`, HTML
 * filters, `:has-text`, `:xpath`, `:-abp-`, …) are skipped, as is anything a
 * browser would not parse as CSS.
 *
 * Mirrored on iOS in `CosmeticFilters.swift`; both read the same files.
 */
class CosmeticFilters(
    /** Selectors that apply on every site, in list order. */
    val generic: List<String>,
    /** Selectors listed for certain domains only. */
    val byDomain: Map<String, List<String>>,
    /**
     * `#@#` exceptions by the domain that names them. An exception covers that
     * domain and its subdomains: it cancels a generic selector and a rule
     * inherited from a parent domain alike.
     */
    val exceptions: Map<String, Set<String>>,
) {
    private val genericSet = generic.toHashSet()

    /**
     * The selectors that apply to [host]: the domain-scoped ones for the host
     * and every parent domain (`sub.a.com` → `sub.a.com`, `a.com`), first
     * seen first, deduplicated, minus the ones an exception cancels on the
     * host or one of its parent domains.
     */
    fun selectors(host: String): List<String> {
        val normalized = normalize(host)
        val excepted = exceptionsFor(normalized)
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        for (domain in BlockList.suffixes(normalized)) {
            val selectors = byDomain[domain] ?: continue
            for (selector in selectors) {
                if (selector in excepted) continue
                if (seen.add(selector)) result.add(selector)
            }
        }
        return result
    }

    /** Generic selectors that must be left out on [host] and its subdomains. */
    fun excludedGeneric(host: String): Set<String> {
        val normalized = normalize(host)
        return exceptionsFor(normalized).filterTo(HashSet()) { it in genericSet }
    }

    /** Every exception that covers [host]: from its own domain and its parents. */
    private fun exceptionsFor(host: String): Set<String> {
        val result = HashSet<String>()
        for (domain in BlockList.suffixes(host)) {
            result.addAll(exceptions[domain].orEmpty())
        }
        return result
    }

    companion object {
        /**
         * Selector text that only a scriptlet or an extended selector engine
         * understands. A browser would ignore such a rule or, worse, misread it.
         */
        private val unsupportedTokens = listOf(
            ":has-text", ":-abp-", ":xpath", ":upward", ":remove", ":style",
            ":matches-css", ":matches-path", ":min-text-length", ":watch-attr",
            ":others", ":if", ":has(",
        )

        /** [texts] are whole list files; their rules are merged in order. */
        fun parse(texts: List<String>): CosmeticFilters {
            val generic = LinkedHashSet<String>()
            val genericSeen = HashSet<String>()
            val byDomain = LinkedHashMap<String, LinkedHashSet<String>>()
            val exceptions = HashMap<String, MutableSet<String>>()
            val globalExceptions = HashSet<String>()

            for (text in texts) {
                text.lineSequence().forEach { raw ->
                    val line = trimRule(raw)
                    if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return@forEach
                    val hash = line.indexOf('#')
                    if (hash < 0) return@forEach
                    val rest = line.substring(hash)
                    val exception: Boolean
                    val selectorStart: Int
                    when {
                        rest.startsWith("##") -> {
                            exception = false
                            selectorStart = hash + 2
                        }
                        rest.startsWith("#@#") -> {
                            exception = true
                            selectorStart = hash + 3
                        }
                        // `#?#`, `#$#`, `#%#`, `#@?#`: procedural or scriptlet.
                        else -> return@forEach
                    }
                    val selector = trimRule(line.substring(selectorStart))
                    if (!isSupported(selector)) return@forEach
                    val domains = domains(line.substring(0, hash)) ?: return@forEach

                    if (domains.isEmpty()) {
                        if (exception) {
                            globalExceptions.add(selector)
                        } else if (genericSeen.add(selector)) {
                            generic.add(selector)
                        }
                        return@forEach
                    }

                    if (exception) {
                        for (domain in domains) exceptions.getOrPut(domain) { HashSet() }.add(selector)
                    } else {
                        for (domain in domains) byDomain.getOrPut(domain) { LinkedHashSet() }.add(selector)
                    }
                }
            }

            // An exception without a domain turns the selector off everywhere:
            // in the generic list and in every domain rule alike. The domain
            // exceptions stay keyed by their domain, so a lookup can cancel a
            // rule inherited from a parent domain too.
            val keptByDomain = HashMap<String, List<String>>()
            for ((domain, selectors) in byDomain) {
                val own = exceptions[domain].orEmpty()
                val kept = selectors.filter { it !in globalExceptions && it !in own }
                if (kept.isNotEmpty()) keptByDomain[domain] = kept
            }

            return CosmeticFilters(
                generic = generic.filter { it !in globalExceptions },
                byDomain = keptByDomain,
                exceptions = exceptions.mapValues { it.value.toSet() },
            )
        }

        /**
         * The rules as one style sheet: at most 500 selectors per rule. A
         * WebView silently drops a rule that is too long, so the selectors are
         * split.
         */
        fun css(selectors: List<String>): String = cssChunks(selectors).joinToString("\n")

        /**
         * The style sheet as single rules, each at most 500 selectors: the
         * script inserts them one by one, so a bad selector costs one rule only.
         */
        fun cssChunks(selectors: List<String>): List<String> {
            if (selectors.isEmpty()) return emptyList()
            val rules = ArrayList<String>()
            var start = 0
            while (start < selectors.size) {
                val end = minOf(start + 500, selectors.size)
                rules.add(selectors.subList(start, end).joinToString(",\n") + "{display:none!important}")
                start = end
            }
            return rules
        }

        /**
         * The domains before `##`, lowercased. Empty means the rule is generic.
         * A rule that negates a domain (`~shop.example`) is skipped whole: the
         * model has no way to say "everywhere but this site".
         */
        private fun domains(prefix: String): List<String>? {
            if (prefix.isEmpty()) return emptyList()
            val result = ArrayList<String>()
            for (rawDomain in prefix.split(',')) {
                val domain = trimRule(rawDomain).lowercase()
                if (domain.isEmpty() || !domain.all(::isDomainCharacter)) return null
                result.add(domain)
            }
            return result
        }

        /**
         * Only the ASCII padding a list may wrap a rule in. A no-break space
         * (U+00A0) is part of the selector, not padding, so it is kept.
         */
        private fun trimRule(text: String): String = text.trim(::isPadding)

        /** One of the five characters CSS counts as whitespace. */
        private fun isPadding(character: Char): Boolean =
            character == ' ' || character == '\t' || character == '\n' || character == '\u000C' || character == '\r'

        private fun isDomainCharacter(character: Char): Boolean =
            character in 'a'..'z' || character in '0'..'9' || character == '.' || character == '-' || character == '_'

        /**
         * The selector without the text inside quoted attribute values:
         * `[data-placement="rail:style"]` names its value, not a token the
         * browser would have to understand.
         */
        private fun withoutQuotedValues(selector: String): String = buildString {
            var quote: Char? = null
            for (character in selector) {
                val open = quote
                if (open != null) {
                    if (character == open) quote = null
                    continue
                }
                if (character == '"' || character == '\'') {
                    quote = character
                    continue
                }
                append(character)
            }
        }

        /** A combinator or a comma: it belongs between two selectors. */
        private fun isSeparator(character: Char): Boolean =
            character == '>' || character == '+' || character == '~' || character == ','

        /** Whether the selector is plain CSS a content blocker can inject. */
        private fun isSupported(selector: String): Boolean {
            if (selector.isEmpty()) return false
            // `##+js(...)` is a scriptlet and `##^script` an HTML filter; the
            // marker after `##` is all that is left once the prefix is out of
            // the way.
            if (selector.startsWith("+") || selector.startsWith("^")) return false
            val plain = withoutQuotedValues(selector)
            if (unsupportedTokens.any { plain.contains(it) }) return false
            // A combinator or a comma at either end addresses no element, and
            // two in a row (`div > > span`) is malformed too: a browser drops
            // the whole rule such a selector sits in.
            // CSS whitespace only: a no-break space belongs to the selector.
            val trimmed = trimRule(plain)
            if (trimmed.isEmpty() || isSeparator(trimmed.first()) || isSeparator(trimmed.last())) return false
            var previous: Char? = null
            for (character in plain) {
                if (isPadding(character)) continue
                if (isSeparator(character) && previous?.let(::isSeparator) == true) return false
                previous = character
            }

            var brackets = 0
            var parentheses = 0
            var quote: Char? = null
            for (character in selector) {
                val open = quote
                if (open != null) {
                    if (character == open) quote = null
                    continue
                }
                when (character) {
                    '"', '\'' -> quote = character
                    '[' -> brackets++
                    ']' -> {
                        if (--brackets < 0) return false
                    }
                    '(' -> parentheses++
                    ')' -> {
                        if (--parentheses < 0) return false
                    }
                    '{', '}', '\\' -> return false
                }
            }
            return quote == null && brackets == 0 && parentheses == 0
        }

        private fun normalize(host: String): String = host.lowercase().trimEnd('.')
    }
}
