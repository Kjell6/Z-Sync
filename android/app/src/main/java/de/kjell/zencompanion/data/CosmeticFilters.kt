package de.kjell.zencompanion.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The page element rules of one EasyList-format filter list: plain CSS
 * selectors (`##selector` / `domains##selector`), domain-scoped procedural
 * operators (`:has-text()`, `:upward()`, `:style()`), domain-scoped scriptlets
 * (`##+js(...)`), and the exceptions (`#@#` / `#@?#`) that undo them.
 *
 * Mirrored on iOS in `CosmeticFilters.swift`; both read the same files.
 */
class CosmeticFilters(
    /** Selectors that apply on every site, in list order. */
    val generic: List<String>,
    /**
     * Selectors from negated-domain rules (`~site.example##.ad`): apply on
     * every site except the listed domains and their subdomains.
     */
    val genericExcluded: Map<String, Set<String>> = emptyMap(),
    /** Selectors listed for certain domains only. */
    val byDomain: Map<String, List<String>>,
    /**
     * `#@#` exceptions by the domain that names them. An exception covers that
     * domain and its subdomains: it cancels a generic selector and a rule
     * inherited from a parent domain alike.
     */
    val exceptions: Map<String, Set<String>>,
    /** Domain-scoped procedural cosmetic rules. */
    val proceduralByDomain: Map<String, List<ProceduralRule>> = emptyMap(),
    /** `#@#` / `#@?#` exceptions for procedural rules, by domain. */
    val proceduralExceptions: Map<String, Set<ProceduralRule>> = emptyMap(),
    /** Domain-scoped scriptlet rules. */
    val scriptletsByDomain: Map<String, List<ScriptletRule>> = emptyMap(),
    /** `#@#` exceptions for scriptlets, by domain. */
    val scriptletExceptions: Map<String, Set<ScriptletRule>> = emptyMap(),
) {
    /** A domain-scoped procedural cosmetic rule (`:has-text()`, `:upward()`, `:style()`). */
    data class ProceduralRule(
        val selector: String,
        val hasText: String? = null,
        val upward: String? = null,
        val style: String? = null,
    )

    /** A domain-scoped uBO/AdGuard scriptlet (`##+js(name, arg1, ...)`). */
    data class ScriptletRule(
        val name: String,
        val args: List<String>,
    )

    private val genericSet = generic.toHashSet()

    /** Procedural rules that apply to [host] (and its parent domains), minus exceptions. */
    fun proceduralRules(host: String): List<ProceduralRule> {
        if (proceduralByDomain.isEmpty()) return emptyList()
        val hostSuffixes = BlockList.suffixes(normalize(host)).toList()
        val excepted = HashSet<ProceduralRule>()
        for (domain in hostSuffixes) excepted.addAll(proceduralExceptions[domain].orEmpty())
        val seen = HashSet<ProceduralRule>()
        val result = ArrayList<ProceduralRule>()
        for (domain in hostSuffixes) {
            val rules = proceduralByDomain[domain] ?: continue
            for (rule in rules) if (rule !in excepted && seen.add(rule)) result.add(rule)
        }
        return result
    }

    /** Scriptlets that apply to [host] (and its parent domains), minus exceptions. */
    fun scriptlets(host: String): List<ScriptletRule> {
        if (scriptletsByDomain.isEmpty()) return emptyList()
        val hostSuffixes = BlockList.suffixes(normalize(host)).toList()
        val excepted = HashSet<ScriptletRule>()
        for (domain in hostSuffixes) excepted.addAll(scriptletExceptions[domain].orEmpty())
        val seen = HashSet<ScriptletRule>()
        val result = ArrayList<ScriptletRule>()
        for (domain in hostSuffixes) {
            val rules = scriptletsByDomain[domain] ?: continue
            for (rule in rules) if (rule !in excepted && seen.add(rule)) result.add(rule)
        }
        return result
    }

    /** JSON payload `{"p":[...],"s":[...]}` for [host], or empty string when none. */
    fun runtimePayloadJSON(host: String): String {
        val proc = proceduralRules(host)
        val scr = scriptlets(host)
        if (proc.isEmpty() && scr.isEmpty()) return ""
        val root = JSONObject()
        val pArr = JSONArray()
        for (rule in proc) {
            val obj = JSONObject().put("s", rule.selector)
            rule.hasText?.let { obj.put("t", it) }
            rule.upward?.let { obj.put("u", it) }
            rule.style?.let { obj.put("st", it) }
            pArr.put(obj)
        }
        val sArr = JSONArray()
        for (rule in scr) {
            sArr.put(JSONObject().put("n", rule.name).put("a", JSONArray(rule.args)))
        }
        root.put("p", pArr).put("s", sArr)
        return root.toString()
    }

    /**
     * The selectors that apply to [host]: the domain-scoped ones for the host
     * and every parent domain (`sub.a.com` → `sub.a.com`, `a.com`), plus any
     * negated-domain generic rules that do not exclude [host], deduplicated,
     * minus the ones an exception cancels on the host or one of its parents.
     */
    fun selectors(host: String): List<String> {
        val normalized = normalize(host)
        val hostSuffixes = BlockList.suffixes(normalized).toList()
        val excepted = exceptionsFor(hostSuffixes)
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        for (domain in hostSuffixes) {
            val selectors = byDomain[domain] ?: continue
            for (selector in selectors) {
                if (selector in excepted) continue
                if (seen.add(selector)) result.add(selector)
            }
        }
        if (genericExcluded.isNotEmpty()) {
            for (selector in genericExcluded.keys.sorted()) {
                if (selector in excepted) continue
                val excluded = genericExcluded[selector] ?: continue
                if (hostSuffixes.any { it in excluded }) continue
                if (seen.add(selector)) result.add(selector)
            }
        }
        return result
    }

    /** Generic selectors that must be left out on [host] and its subdomains. */
    fun excludedGeneric(host: String): Set<String> {
        val hostSuffixes = BlockList.suffixes(normalize(host)).toList()
        return exceptionsFor(hostSuffixes).filterTo(HashSet()) { it in genericSet }
    }

    /** Every exception that covers [host]: from its own domain and its parents. */
    private fun exceptionsFor(hostSuffixes: List<String>): Set<String> {
        val result = HashSet<String>()
        for (domain in hostSuffixes) {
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
            ":others", ":if",
        )

        /** [texts] are whole list files; their rules are merged in order. */
        fun parse(texts: List<String>): CosmeticFilters {
            val generic = LinkedHashSet<String>()
            val genericSeen = HashSet<String>()
            val genericExcluded = HashMap<String, Set<String>>()
            val byDomain = LinkedHashMap<String, LinkedHashSet<String>>()
            val exceptions = HashMap<String, MutableSet<String>>()
            val globalExceptions = HashSet<String>()
            val proceduralByDomain = HashMap<String, LinkedHashSet<ProceduralRule>>()
            val proceduralExceptions = HashMap<String, MutableSet<ProceduralRule>>()
            val scriptletsByDomain = HashMap<String, LinkedHashSet<ScriptletRule>>()
            val scriptletExceptions = HashMap<String, MutableSet<ScriptletRule>>()

            for (text in texts) {
                text.lineSequence().forEach { raw ->
                    val line = trimRule(raw)
                    if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return@forEach
                    val hash = line.indexOf('#')
                    if (hash < 0) return@forEach
                    val rest = line.substring(hash)
                    val exception: Boolean
                    val extendedMarker: Boolean
                    val selectorStart: Int
                    when {
                        rest.startsWith("##") -> {
                            exception = false
                            extendedMarker = false
                            selectorStart = hash + 2
                        }
                        rest.startsWith("#@#") -> {
                            exception = true
                            extendedMarker = false
                            selectorStart = hash + 3
                        }
                        rest.startsWith("#?#") -> {
                            exception = false
                            extendedMarker = true
                            selectorStart = hash + 3
                        }
                        rest.startsWith("#@?#") -> {
                            exception = true
                            extendedMarker = true
                            selectorStart = hash + 4
                        }
                        else -> return@forEach
                    }
                    val selector = trimRule(line.substring(selectorStart))
                    val parsedDomains = domains(line.substring(0, hash)) ?: return@forEach

                    // Domain-scoped scriptlets: `domain##+js(name, arg1, ...)`
                    if (!extendedMarker && selector.startsWith("+js(") && selector.endsWith(")")) {
                        if (parsedDomains.included.isEmpty()) return@forEach
                        val scriptlet = parseScriptlet(selector) ?: return@forEach
                        if (exception) {
                            if (parsedDomains.excluded.isNotEmpty()) return@forEach
                            for (domain in parsedDomains.included) {
                                scriptletExceptions.getOrPut(domain) { HashSet() }.add(scriptlet)
                            }
                        } else {
                            for (domain in parsedDomains.included) {
                                scriptletsByDomain.getOrPut(domain) { LinkedHashSet() }.add(scriptlet)
                            }
                            for (excluded in parsedDomains.excluded) {
                                scriptletExceptions.getOrPut(excluded) { HashSet() }.add(scriptlet)
                            }
                        }
                        return@forEach
                    }

                    // Domain-scoped procedural rules (`:has-text()`, `:upward()`, `:style()`).
                    if (parsedDomains.included.isNotEmpty()) {
                        val procedural = parseProcedural(selector)
                        if (procedural != null) {
                            if (exception) {
                                if (parsedDomains.excluded.isNotEmpty()) return@forEach
                                for (domain in parsedDomains.included) {
                                    proceduralExceptions.getOrPut(domain) { HashSet() }.add(procedural)
                                }
                            } else {
                                for (domain in parsedDomains.included) {
                                    proceduralByDomain.getOrPut(domain) { LinkedHashSet() }.add(procedural)
                                }
                                for (excluded in parsedDomains.excluded) {
                                    proceduralExceptions.getOrPut(excluded) { HashSet() }.add(procedural)
                                }
                            }
                            return@forEach
                        }
                    }

                    if (extendedMarker) return@forEach
                    if (!isSupported(selector)) return@forEach

                    if (parsedDomains.included.isEmpty() && parsedDomains.excluded.isEmpty()) {
                        if (exception) {
                            globalExceptions.add(selector)
                        } else if (genericSeen.add(selector)) {
                            generic.add(selector)
                            genericExcluded.remove(selector)
                        }
                        return@forEach
                    }

                    if (exception) {
                        if (parsedDomains.excluded.isNotEmpty()) return@forEach
                        for (domain in parsedDomains.included) exceptions.getOrPut(domain) { HashSet() }.add(selector)
                        return@forEach
                    }

                    if (parsedDomains.included.isEmpty()) {
                        if (selector in genericSeen) return@forEach
                        val excluded = parsedDomains.excluded.toSet()
                        val existing = genericExcluded[selector]
                        if (existing != null) {
                            val overlap = existing intersect excluded
                            if (overlap.isEmpty()) {
                                genericExcluded.remove(selector)
                                if (genericSeen.add(selector)) generic.add(selector)
                            } else {
                                genericExcluded[selector] = overlap
                            }
                        } else {
                            genericExcluded[selector] = excluded
                        }
                        return@forEach
                    }

                    for (domain in parsedDomains.included) {
                        byDomain.getOrPut(domain) { LinkedHashSet() }.add(selector)
                    }
                    for (excluded in parsedDomains.excluded) {
                        exceptions.getOrPut(excluded) { HashSet() }.add(selector)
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
            val keptGenericExcluded = genericExcluded.filterKeys { it !in globalExceptions }
            val keptProcedural = HashMap<String, List<ProceduralRule>>()
            for ((domain, rules) in proceduralByDomain) {
                val own = proceduralExceptions[domain].orEmpty()
                val kept = rules.filter { it !in own }
                if (kept.isNotEmpty()) keptProcedural[domain] = kept
            }
            val keptScriptlets = HashMap<String, List<ScriptletRule>>()
            for ((domain, rules) in scriptletsByDomain) {
                val own = scriptletExceptions[domain].orEmpty()
                val kept = rules.filter { it !in own }
                if (kept.isNotEmpty()) keptScriptlets[domain] = kept
            }

            return CosmeticFilters(
                generic = generic.filter { it !in globalExceptions },
                genericExcluded = keptGenericExcluded,
                byDomain = keptByDomain,
                exceptions = exceptions.mapValues { it.value.toSet() },
                proceduralByDomain = keptProcedural,
                proceduralExceptions = proceduralExceptions.mapValues { it.value.toSet() },
                scriptletsByDomain = keptScriptlets,
                scriptletExceptions = scriptletExceptions.mapValues { it.value.toSet() },
            )
        }

        private val scriptletAliases = mapOf(
            "set-constant" to "set-constant", "set" to "set-constant",
            "abort-on-property-read" to "abort-on-property-read", "aopr" to "abort-on-property-read",
            "abort-on-property-write" to "abort-on-property-write", "aopw" to "abort-on-property-write",
            "abort-current-inline-script" to "abort-current-inline-script", "acis" to "abort-current-inline-script",
            "no-settimeout-if" to "no-settimeout-if", "nostif" to "no-settimeout-if",
            "no-setinterval-if" to "no-setinterval-if", "nosiif" to "no-setinterval-if",
            "remove-attr" to "remove-attr", "ra" to "remove-attr",
            "remove-class" to "remove-class", "rc" to "remove-class",
            "json-prune" to "json-prune",
            "nobab" to "nobab", "bab-defuser" to "nobab",
        )

        private fun parseScriptlet(raw: String): ScriptletRule? {
            val inner = trimRule(raw.substring(4, raw.length - 1))
            if (inner.isEmpty()) return null
            val parts = inner.split(',').map(::trimRule)
            val canonical = scriptletAliases[parts.first().lowercase()] ?: return null
            return ScriptletRule(canonical, parts.drop(1))
        }

        private val disallowedProceduralTokens = listOf(
            ":-abp-", ":xpath", ":remove", ":matches-css", ":matches-path",
            ":min-text-length", ":watch-attr", ":others", ":if",
        )

        private fun parseProcedural(selector: String): ProceduralRule? {
            if (selector.startsWith("+") || selector.startsWith("^")) return null
            val plain = withoutQuotedValues(selector)
            if (":has-text(" !in plain && ":upward(" !in plain && ":style(" !in plain) return null
            if (disallowedProceduralTokens.any { it in plain }) return null
            var baseEnd = selector.length
            var hasText: String? = null
            var upward: String? = null
            var style: String? = null
            var cursor = 0
            while (cursor < selector.length) {
                val op = when {
                    selector.startsWith(":has-text(", cursor) -> ":has-text("
                    selector.startsWith(":upward(", cursor) -> ":upward("
                    selector.startsWith(":style(", cursor) -> ":style("
                    else -> {
                        cursor++
                        continue
                    }
                }
                if (baseEnd == selector.length) baseEnd = cursor
                val argStart = cursor + op.length
                val close = matchingParen(selector, argStart) ?: return null
                val arg = trimRule(selector.substring(argStart, close))
                if (arg.isEmpty()) return null
                when (op) {
                    ":has-text(" -> hasText = arg
                    ":upward(" -> upward = arg
                    ":style(" -> style = arg
                }
                cursor = close + 1
            }
            val base = trimRule(selector.substring(0, baseEnd))
            if (base.isEmpty() || !isSupported(base)) return null
            return ProceduralRule(base, hasText, upward, style)
        }

        private fun matchingParen(text: String, start: Int): Int? {
            var depth = 1
            var i = start
            while (i < text.length) {
                when (text[i]) {
                    '(' -> depth++
                    ')' -> if (--depth == 0) return i
                }
                i++
            }
            return null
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

        private data class ParsedDomains(val included: List<String>, val excluded: List<String>)

        /**
         * The domains before `##`, split into positive (`a.com`) and negated
         * (`~b.com`) lists, lowercased. Both empty means the rule is generic.
         */
        private fun domains(prefix: String): ParsedDomains? {
            if (prefix.isEmpty()) return ParsedDomains(emptyList(), emptyList())
            val included = ArrayList<String>()
            val excluded = ArrayList<String>()
            for (rawDomain in prefix.split(',')) {
                val trimmed = trimRule(rawDomain).lowercase()
                val negated = trimmed.startsWith("~")
                val domain = if (negated) trimmed.substring(1) else trimmed
                if (domain.isEmpty() || !domain.all(::isDomainCharacter)) return null
                if (negated) excluded.add(domain) else included.add(domain)
            }
            return ParsedDomains(included, excluded)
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
