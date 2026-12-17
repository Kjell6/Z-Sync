package de.kjell.zencompanion.data

/**
 * Resource types a domain rule may be limited to, mirrored on iOS in
 * `BlockList.swift`.
 */
enum class BlockResourceType(val mask: Int) {
    SCRIPT(1 shl 0),
    IMAGE(1 shl 1),
    STYLESHEET(1 shl 2),
    XMLHTTPREQUEST(1 shl 3),
    SUBDOCUMENT(1 shl 4),
    MEDIA(1 shl 5),
    FONT(1 shl 6),
    PING(1 shl 7),
    OTHER(1 shl 8),
    ;

    companion object {
        val ALL_MASK: Int = entries.fold(0) { acc, type -> acc or type.mask }

        fun fromOption(option: String): BlockResourceType? = when (option) {
            "script" -> SCRIPT
            "image" -> IMAGE
            "stylesheet", "css" -> STYLESHEET
            "xmlhttprequest", "xhr", "fetch" -> XMLHTTPREQUEST
            "subdocument", "frame" -> SUBDOCUMENT
            "media" -> MEDIA
            "font" -> FONT
            "ping", "beacon" -> PING
            "object", "websocket", "other" -> OTHER
            else -> null
        }

        /**
         * Infers the request's resource type from WebView headers and URL path
         * extension. Returns null when the type cannot be determined.
         */
        fun infer(url: String, headers: Map<String, String>): BlockResourceType? {
            var dest: String? = null
            var accept: String? = null
            for ((k, v) in headers) {
                when {
                    k.equals("Sec-Fetch-Dest", ignoreCase = true) -> dest = v.lowercase()
                    k.equals("Accept", ignoreCase = true) -> accept = v.lowercase()
                }
            }
            when (dest) {
                "script", "worker", "sharedworker", "serviceworker" -> return SCRIPT
                "image" -> return IMAGE
                "style" -> return STYLESHEET
                "iframe", "frame", "fencedframe" -> return SUBDOCUMENT
                "audio", "video", "track" -> return MEDIA
                "font" -> return FONT
                "empty" -> return XMLHTTPREQUEST
                "object", "embed" -> return OTHER
            }
            if (accept != null) {
                when {
                    accept.startsWith("text/css") -> return STYLESHEET
                    accept.startsWith("image/") -> return IMAGE
                    accept.startsWith("text/html") -> return SUBDOCUMENT
                    accept.startsWith("font/") || "application/font" in accept -> return FONT
                    accept.startsWith("audio/") || accept.startsWith("video/") -> return MEDIA
                }
            }
            val path = url.substringBefore('?').substringBefore('#')
            val dot = path.lastIndexOf('.')
            if (dot > path.lastIndexOf('/')) {
                when (path.substring(dot + 1).lowercase()) {
                    "js", "mjs" -> return SCRIPT
                    "css" -> return STYLESHEET
                    "png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "avif" -> return IMAGE
                    "woff", "woff2", "ttf", "otf", "eot" -> return FONT
                    "mp4", "webm", "m3u8", "mp3", "ogg" -> return MEDIA
                }
            }
            return null
        }
    }
}

/**
 * The domain and URL-path rules of one EasyList-format filter list (EasyList
 * for ads, EasyPrivacy for trackers). Keeps whole-domain rules (`||ads.example^`)
 * and URL/path rules (`||site.example/ads/`, `/pagead/`) with optional
 * third/first-party, resource-type and `$domain=` scopes, plus exceptions.
 * Raw regex rules, popups and page blocks are skipped.
 *
 * Mirrored on iOS in `BlockList.swift`; both read the same files.
 */
class BlockList(
    /** Blocked wherever they load. */
    val anywhere: Set<String>,
    /** Blocked only when loaded by a page on another site. */
    val thirdParty: Set<String>,
    /** Domain rules limited by resource type, first-party load, or `$domain=`. */
    val scoped: Map<String, List<ScopedRule>> = emptyMap(),
    /** URL/path blocking rules indexed by their rarest/longest token. */
    val urlIndex: Map<String, List<UrlRule>> = emptyMap(),
    /** All URL/path blocking rules. */
    val urlRules: List<UrlRule> = emptyList(),
    /** URL/path exception rules (`@@...`) that undo blocks. */
    val urlExceptions: List<UrlRule> = emptyList(),
    /** Exceptions: never blocked. */
    private val allowedEverywhere: Set<String>,
    /** Exceptions: never blocked when the page is on the same site. */
    private val allowedFirstParty: Set<String>,
    /** Exceptions: blocked domain to the sites where it is allowed. */
    private val allowedOn: Map<String, Set<String>>,
    /** Sites the list leaves alone entirely (`$document` exceptions). */
    private val allowedPages: Set<String>,
    /** The list's own version line, e.g. `202610242150`. */
    val version: String?,
) {
    /** A whole-domain blocking rule with extra conditions. */
    data class ScopedRule(
        val loadType: LoadType,
        /** Null means all default subresource types. */
        val resourceTypeMask: Int?,
        val includeDomains: Set<String>,
        val excludeDomains: Set<String>,
    ) {
        enum class LoadType { ANY, THIRD_PARTY, FIRST_PARTY }
    }

    /** A URL/path blocking or exception rule (`||site.example/ads/`, `/pagead/`). */
    data class UrlRule(
        val pattern: String,
        val anchorDomain: String?,
        val token: String,
        val scope: ScopedRule,
    )

    val ruleCount: Int get() = anywhere.size + thirdParty.size + scoped.values.sumOf { it.size } + urlRules.size

    /**
     * True when a request to [requestHost] (optionally with full [requestUrl])
     * from a page on [pageHost] is blocked.
     */
    fun blocks(
        requestHost: String,
        pageHost: String?,
        resourceType: BlockResourceType? = null,
        requestUrl: String? = null,
    ): Boolean {
        val request = requestHost.lowercase().trimEnd('.')
        val page = pageHost?.lowercase()?.trimEnd('.')
        if (page != null && matchesSuffix(page, allowedPages)) return false
        val thirdPartyRequest = page != null && !isSameSite(request, page)
        val loweredUrl = requestUrl?.lowercase()
        val listed = matchesSuffix(request, anywhere) ||
            (thirdPartyRequest && matchesSuffix(request, thirdParty)) ||
            matchesScoped(request, page, thirdPartyRequest, resourceType) ||
            (loweredUrl != null && matchesUrlRules(loweredUrl, request, page, thirdPartyRequest, resourceType))
        if (!listed) return false
        if (matchesSuffix(request, allowedEverywhere)) return false
        if (!thirdPartyRequest && matchesSuffix(request, allowedFirstParty)) return false
        if (page != null) {
            for (domain in suffixes(request)) {
                val sites = allowedOn[domain] ?: continue
                if (matchesSuffix(page, sites)) return false
            }
        }
        if (loweredUrl != null && matchesUrlExceptions(loweredUrl, request, page, thirdPartyRequest, resourceType)) {
            return false
        }
        return true
    }

    private fun matchesScope(
        rule: ScopedRule,
        page: String?,
        thirdParty: Boolean,
        resourceType: BlockResourceType?,
    ): Boolean {
        when (rule.loadType) {
            ScopedRule.LoadType.ANY -> Unit
            ScopedRule.LoadType.THIRD_PARTY -> if (page == null || !thirdParty) return false
            ScopedRule.LoadType.FIRST_PARTY -> if (page == null || thirdParty) return false
        }
        val mask = rule.resourceTypeMask
        if (mask != null && (resourceType == null || (mask and resourceType.mask) == 0)) return false
        if (rule.includeDomains.isNotEmpty() && (page == null || !matchesSuffix(page, rule.includeDomains))) return false
        if (rule.excludeDomains.isNotEmpty() && page != null && matchesSuffix(page, rule.excludeDomains)) return false
        return true
    }

    private fun matchesScoped(
        request: String,
        page: String?,
        thirdParty: Boolean,
        resourceType: BlockResourceType?,
    ): Boolean {
        if (scoped.isEmpty()) return false
        for (domain in suffixes(request)) {
            val rules = scoped[domain] ?: continue
            for (rule in rules) {
                if (matchesScope(rule, page, thirdParty, resourceType)) return true
            }
        }
        return false
    }

    private fun matchesUrlRules(
        url: String,
        requestHost: String,
        page: String?,
        thirdParty: Boolean,
        resourceType: BlockResourceType?,
    ): Boolean {
        if (urlIndex.isEmpty()) return false
        val checked = HashSet<String>()
        // The "" bucket holds the few rules with no token that is a whole
        // word of the URL; they are tried for every request.
        for (token in listOf("") + tokens(url)) {
            if (!checked.add(token)) continue
            val bucket = urlIndex[token] ?: continue
            for (rule in bucket) {
                val anchor = rule.anchorDomain
                if (anchor != null && !matchesDomain(requestHost, anchor)) continue
                if (!matchesScope(rule.scope, page, thirdParty, resourceType)) continue
                if (matchesPattern(rule.pattern, url)) return true
            }
        }
        return false
    }

    private fun matchesUrlExceptions(
        url: String,
        requestHost: String,
        page: String?,
        thirdParty: Boolean,
        resourceType: BlockResourceType?,
    ): Boolean {
        if (urlExceptions.isEmpty()) return false
        for (rule in urlExceptions) {
            val anchor = rule.anchorDomain
            if (anchor != null && !matchesDomain(requestHost, anchor)) continue
            val effectiveScope = if (resourceType == null && rule.scope.resourceTypeMask != null) {
                rule.scope.copy(resourceTypeMask = null)
            } else {
                rule.scope
            }
            if (!matchesScope(effectiveScope, page, thirdParty, resourceType)) continue
            if (matchesPattern(rule.pattern, url)) return true
        }
        return false
    }

    companion object {
        /**
         * Request types a rule may be limited to. An exception limited to some
         * types still allows all of them so the app never over-blocks.
         */
        private val requestTypes = setOf(
            "script", "image", "stylesheet", "css", "xmlhttprequest", "xhr", "fetch",
            "subdocument", "frame", "ping", "beacon", "media", "font", "object", "other", "websocket",
        )
        private val domainRule = Regex("""^(@@)?\|\|([a-z0-9._-]+)\^(?:\$(.*))?$""")
        private val siteName = Regex("""^[a-z0-9._-]+$""")

        fun parse(text: String): BlockList {
            val anywhere = HashSet<String>()
            val thirdParty = HashSet<String>()
            val scopedSeen = HashMap<String, HashSet<ScopedRule>>()
            val scoped = HashMap<String, MutableList<ScopedRule>>()
            val urlSeen = HashSet<UrlRule>()
            val urlRules = ArrayList<UrlRule>()
            val urlIndex = HashMap<String, MutableList<UrlRule>>()
            val urlExceptionSeen = HashSet<UrlRule>()
            val urlExceptions = ArrayList<UrlRule>()
            val allowedEverywhere = HashSet<String>()
            val allowedFirstParty = HashSet<String>()
            val allowedOn = HashMap<String, MutableSet<String>>()
            val allowedPages = HashSet<String>()
            var version: String? = null

            text.lineSequence().forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("[")) return@forEach
                if (line.startsWith("!")) {
                    if (version == null) version = line.headerValue("! Version:")
                    return@forEach
                }
                if ("##" in line || "#@#" in line || "#?#" in line || "#$#" in line || "#%#" in line) return@forEach
                val lower = line.lowercase()
                val match = if (lower.startsWith("||") || lower.startsWith("@@||")) domainRule.matchEntire(lower) else null
                if (match != null) {
                    val exception = match.groupValues[1].isNotEmpty()
                    val domain = match.groupValues[2].trim('.')
                    if (domain.isEmpty() || '.' !in domain) return@forEach
                    val options = match.groupValues[3].split(',').map { it.trim() }.filter { it.isNotEmpty() }

                    if (!exception) {
                        val scope = parseScope(options) ?: return@forEach
                        if (scope.resourceTypeMask == null && scope.includeDomains.isEmpty() && scope.excludeDomains.isEmpty() &&
                            scope.loadType != ScopedRule.LoadType.FIRST_PARTY
                        ) {
                            (if (scope.loadType == ScopedRule.LoadType.THIRD_PARTY) thirdParty else anywhere).add(domain)
                        } else if (scopedSeen.getOrPut(domain) { HashSet() }.add(scope)) {
                            scoped.getOrPut(domain) { ArrayList() }.add(scope)
                        }
                        return@forEach
                    }

                    if (options.isEmpty()) {
                        allowedEverywhere.add(domain)
                        return@forEach
                    }
                    val sites = options.firstOrNull { it.startsWith("domain=") }
                        ?.removePrefix("domain=")
                        ?.split('|')
                        // Only plain names: iOS writes these into its rule list.
                        ?.filter { siteName.matches(it) }
                    when {
                        sites != null -> if (sites.isNotEmpty()) allowedOn.getOrPut(domain) { HashSet() }.addAll(sites)
                        "document" in options -> allowedPages.add(domain)
                        "~third-party" in options || "1p" in options -> allowedFirstParty.add(domain)
                        options.any { it in requestTypes || it == "third-party" || it == "3p" } -> allowedEverywhere.add(domain)
                        // Element hiding and the like: nothing to undo here.
                        else -> Unit
                    }
                    return@forEach
                }

                val parsed = parseUrlRule(lower) ?: return@forEach
                if (parsed.first) {
                    if (urlExceptionSeen.add(parsed.second)) urlExceptions.add(parsed.second)
                } else if (urlSeen.add(parsed.second)) {
                    urlRules.add(parsed.second)
                    urlIndex.getOrPut(parsed.second.token) { ArrayList() }.add(parsed.second)
                }
            }

            return BlockList(
                anywhere = anywhere,
                thirdParty = thirdParty,
                scoped = scoped,
                urlIndex = urlIndex,
                urlRules = urlRules,
                urlExceptions = urlExceptions,
                allowedEverywhere = allowedEverywhere,
                allowedFirstParty = allowedFirstParty,
                allowedOn = allowedOn,
                allowedPages = allowedPages,
                version = version,
            )
        }

        private fun parseScope(options: List<String>): ScopedRule? {
            var loadType = ScopedRule.LoadType.ANY
            var positiveMask = 0
            var negatedMask = 0
            val includeDomains = HashSet<String>()
            val excludeDomains = HashSet<String>()

            for (option in options) {
                when {
                    option == "third-party" || option == "3p" -> {
                        if (loadType == ScopedRule.LoadType.FIRST_PARTY) return null
                        loadType = ScopedRule.LoadType.THIRD_PARTY
                    }
                    option == "~third-party" || option == "1p" || option == "~3p" -> {
                        if (loadType == ScopedRule.LoadType.THIRD_PARTY) return null
                        loadType = ScopedRule.LoadType.FIRST_PARTY
                    }
                    option == "all" || option == "important" -> Unit
                    option.startsWith("domain=") -> {
                        val entries = option.removePrefix("domain=").split('|')
                        if (entries.isEmpty()) return null
                        for (entry in entries) {
                            val negated = entry.startsWith("~")
                            val name = if (negated) entry.substring(1) else entry
                            if (name.isEmpty() || '.' !in name || !siteName.matches(name)) return null
                            if (negated) excludeDomains.add(name) else includeDomains.add(name)
                        }
                    }
                    option.startsWith("~") -> {
                        val type = BlockResourceType.fromOption(option.substring(1)) ?: return null
                        negatedMask = negatedMask or type.mask
                    }
                    else -> {
                        val type = BlockResourceType.fromOption(option) ?: return null
                        positiveMask = positiveMask or type.mask
                    }
                }
            }

            if (includeDomains.isNotEmpty() && excludeDomains.isNotEmpty()) return null
            if (positiveMask != 0 && negatedMask != 0) return null

            val resourceTypeMask: Int? = when {
                positiveMask != 0 -> positiveMask
                negatedMask != 0 -> (BlockResourceType.ALL_MASK and negatedMask.inv()).takeIf { it != 0 } ?: return null
                else -> null
            }

            return ScopedRule(
                loadType = loadType,
                resourceTypeMask = resourceTypeMask,
                includeDomains = includeDomains.toSet(),
                excludeDomains = excludeDomains.toSet(),
            )
        }

        private val commonTokens = setOf(
            "http", "https", "www", "com", "net", "org", "html", "htm", "php", "asp", "jsp", "css", "png", "jpg", "gif",
        )

        private fun parseUrlRule(line: String): Pair<Boolean, UrlRule>? {
            val exception = line.startsWith("@@")
            val rest = if (exception) line.substring(2) else line
            if (rest.isEmpty()) return null

            var pattern = rest
            var options = emptyList<String>()
            val dollar = rest.lastIndexOf('$')
            if (dollar >= 0) {
                val after = rest.substring(dollar + 1)
                if (after.isNotEmpty() && '/' !in after && '?' !in after && ' ' !in after) {
                    pattern = rest.substring(0, dollar)
                    options = after.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                }
            }

            if (pattern.isEmpty()) return null
            if (isRawRegex(pattern)) return null
            if (!pattern.all { it.code in 0x21..0x7E && it != '"' }) return null

            val scope = parseScope(options) ?: return null

            var anchorDomain: String? = null
            if (pattern.startsWith("||")) {
                val afterAnchor = pattern.substring(2)
                var end = 0
                while (end < afterAnchor.length && isDomainChar(afterAnchor[end])) end++
                val candidate = afterAnchor.substring(0, end).trim('.')
                if ('.' in candidate) anchorDomain = candidate
            }

            val token = bestToken(pattern, anchorDomain != null) ?: return null
            return exception to UrlRule(pattern, anchorDomain, token, scope)
        }

        private fun isRawRegex(pattern: String): Boolean {
            if (pattern.length <= 2 || !pattern.startsWith("/") || !pattern.endsWith("/")) return false
            var escaped = false
            var hasRegexMeta = false
            for (i in 1 until pattern.length - 1) {
                val c = pattern[i]
                if (escaped) {
                    escaped = false
                    hasRegexMeta = true
                    continue
                }
                if (c == '\\') {
                    escaped = true
                    hasRegexMeta = true
                    continue
                }
                if (c == '/') return false
                if (c in "[](){}+?^\$|") hasRegexMeta = true
            }
            return hasRegexMeta
        }

        private fun isDomainChar(c: Char): Boolean =
            c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '-' || c == '_'

        /**
         * Only a token with a separator on both sides is a whole word of every
         * URL the rule matches (`*banner|` also matches `/mybanner`); a rule
         * without one gets "", the bucket tried for every request.
         */
        private fun bestToken(pattern: String, hasAnchor: Boolean): String? {
            val minLength = if (hasAnchor) 3 else 4
            val all = boundedTokens(pattern).filter { it.first.length >= minLength }
            if (all.isEmpty()) return null
            var best: String? = null
            var fallback: String? = null
            for ((token, bounded) in all) {
                if (!bounded) continue
                if (token !in commonTokens) {
                    if (best == null || token.length > best.length) best = token
                } else if (fallback == null || token.length > fallback.length) {
                    fallback = token
                }
            }
            return best ?: fallback ?: ""
        }

        /** The tokens of a pattern, each with whether a separator (not `*`,
         * not the pattern's end) stands on both sides. */
        private fun boundedTokens(pattern: String): List<Pair<String, Boolean>> {
            fun isAlnum(c: Char) = c in 'a'..'z' || c in '0'..'9'
            val result = ArrayList<Pair<String, Boolean>>()
            var i = 0
            while (i < pattern.length) {
                if (!isAlnum(pattern[i])) { i++; continue }
                val start = i
                while (i < pattern.length && isAlnum(pattern[i])) i++
                if (i - start < 3) continue
                val before = start > 0 && pattern[start - 1] != '*'
                val after = i < pattern.length && pattern[i] != '*'
                result.add(pattern.substring(start, i) to (before && after))
            }
            return result
        }

        internal fun tokens(text: String): List<String> {
            val result = ArrayList<String>()
            var start = -1
            for (i in text.indices) {
                val c = text[i]
                val alnum = c in 'a'..'z' || c in '0'..'9'
                if (alnum) {
                    if (start < 0) start = i
                } else if (start >= 0) {
                    if (i - start >= 3) result.add(text.substring(start, i))
                    start = -1
                }
            }
            if (start >= 0 && text.length - start >= 3) result.add(text.substring(start))
            return result
        }

        private fun matchesDomain(host: String, domain: String): Boolean =
            host == domain || host.endsWith(".$domain")

        /** Matches an ABP pattern (`||`, `|`, `*`, `^`) against a lowercased URL. */
        internal fun matchesPattern(pattern: String, url: String): Boolean {
            var pStart = 0
            var pEnd = pattern.length
            val anchorEnd = pEnd > 0 && pattern[pEnd - 1] == '|'
            if (anchorEnd) pEnd--

            if (pEnd >= 2 && pattern[0] == '|' && pattern[1] == '|') {
                pStart = 2
                val schemeSep = url.indexOf("://")
                if (schemeSep < 0) return false
                val hostStart = schemeSep + 3
                var hostEnd = hostStart
                while (hostEnd < url.length) {
                    val c = url[hostEnd]
                    if (c == '/' || c == '?' || c == '#') break
                    hostEnd++
                }
                var pos = hostStart
                while (pos < hostEnd) {
                    if (matchAt(pattern, pStart, pEnd, url, pos, anchorEnd)) return true
                    while (pos < hostEnd && url[pos] != '.') pos++
                    if (pos < hostEnd) pos++
                }
                return false
            }

            if (pEnd >= 1 && pattern[0] == '|') {
                return matchAt(pattern, 1, pEnd, url, 0, anchorEnd)
            }

            // A leading `*` already tries every start position itself, unless
            // the pattern is anchored at the end: `matchAt` gives up on the
            // first occurrence that does not end the URL.
            if (!anchorEnd && pEnd > pStart && pattern[pStart] == '*') {
                return matchAt(pattern, pStart, pEnd, url, 0, anchorEnd)
            }
            for (pos in 0..url.length) {
                if (matchAt(pattern, pStart, pEnd, url, pos, anchorEnd)) return true
            }
            return false
        }

        private fun isSeparatorChar(c: Char): Boolean =
            !(c in 'a'..'z' || c in '0'..'9' || c == '_' || c == '.' || c == '%' || c == '-')

        private fun matchAt(
            p: String,
            pStart: Int,
            pEnd: Int,
            u: String,
            uStart: Int,
            anchorEnd: Boolean,
        ): Boolean {
            var pi = pStart
            var ui = uStart
            var starP = -1
            var starU = 0
            while (pi < pEnd) {
                val pc = p[pi]
                when {
                    pc == '*' -> {
                        starP = pi
                        starU = ui
                        pi++
                    }
                    pc == '^' -> when {
                        ui == u.length -> pi++
                        isSeparatorChar(u[ui]) -> {
                            pi++
                            ui++
                        }
                        starP != -1 -> {
                            starU++
                            ui = starU
                            pi = starP + 1
                        }
                        else -> return false
                    }
                    ui < u.length && u[ui] == pc -> {
                        pi++
                        ui++
                    }
                    starP != -1 && starU < u.length -> {
                        starU++
                        ui = starU
                        pi = starP + 1
                    }
                    else -> return false
                }
            }
            return !anchorEnd || ui == u.length
        }

        /**
         * The list's version from its header alone, the same value [parse]
         * finds, without reading the rules. Stops at the first rule line.
         */
        fun headerVersion(reader: java.io.Reader): String? {
            val lines = (reader as? java.io.BufferedReader ?: reader.buffered()).lineSequence()
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("[")) continue
                if (!line.startsWith("!")) return null
                line.headerValue("! Version:")?.let { return it }
            }
            return null
        }

        /** `! Version: 1` and Peter Lowe's `!Version: 1` both name a value. */
        private fun String.headerValue(prefix: String): String? {
            val name = prefix.trimStart('!').trim()
            val rest = removePrefix("!").trimStart()
            if (!rest.startsWith(name, ignoreCase = true)) return null
            return rest.substring(name.length).trim().ifEmpty { null }
        }

        /** `a.b.example.com`, `b.example.com`, `example.com`: never the bare top-level domain. */
        internal fun suffixes(host: String): Sequence<String> = sequence {
            var rest = host
            while ('.' in rest) {
                yield(rest)
                rest = rest.substringAfter('.')
            }
        }

        // Walks the dots by index rather than through [suffixes]: this runs
        // several times for every request that misses the match cache.
        private fun matchesSuffix(host: String, set: Set<String>): Boolean {
            if (set.isEmpty()) return false
            var start = 0
            while (host.indexOf('.', start) >= 0) {
                if (host.substring(start) in set) return true
                start = host.indexOf('.', start) + 1
            }
            return false
        }

        /**
         * Second-level labels that are part of the suffix under a two-letter
         * country domain: `co` in `co.uk`, `com` in `com.au`. Only these keep
         * three labels in a site name, so a short site name such as `zdf` in
         * `zdf.de` stays a site of its own.
         */
        private val genericSecondLevelLabels = setOf(
            "co", "com", "org", "net", "ac", "gov", "edu", "or", "ne", "go", "mil", "gob", "nom", "sch",
        )

        /**
         * Complete suffixes whose second-level label is part of the suffix
         * only under that exact country domain: `id.au`, `asn.au`. The same
         * label is a normal site name under every other country domain, so
         * `cdn.id.de` stays a part of `id.de`.
         */
        private val countrySecondLevelSuffixes = setOf("id.au", "asn.au")

        /**
         * Whether two hosts belong to the same site, for third-party rules.
         *
         * shortcut: compares the last two labels, or three when the last
         * label is a two-letter country domain and the one before it is a
         * generic second-level label such as `co` in `co.uk`, or when the
         * last two labels are one of the complete suffixes listed separately
         * such as `id.au`, instead of reading the Public Suffix List. Both
         * hosts of one site share their last two labels, so the rule never
         * splits a site in two; two sites under a public suffix that isn't
         * listed here count as one, which only makes a rule not fire. Upgrade
         * if that misses real trackers.
         */
        internal fun isSameSite(a: String, b: String): Boolean = siteOf(a) == siteOf(b)

        private val ipv4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

        private fun siteOf(host: String): String {
            // A trailing dot is the DNS root, and an address has no labels to
            // share: the whole address is the site, as on iOS.
            val name = host.trimEnd('.')
            if (name.isEmpty() || ':' in name || ipv4.matches(name)) return name
            // By index, so no label list is built: the last two labels, or the
            // last three for the exceptions below.
            val lastDot = name.lastIndexOf('.')
            val secondDot = name.lastIndexOf('.', lastDot - 1)
            if (lastDot < 0 || secondDot < 0) return name
            val twoLabels = name.substring(secondDot + 1)
            val countryDomain = name.length - lastDot - 1 == 2
            val genericSecondLevel = name.substring(secondDot + 1, lastDot) in genericSecondLevelLabels
            val completeSuffix = twoLabels in countrySecondLevelSuffixes
            if (!((countryDomain && genericSecondLevel) || completeSuffix)) return twoLabels
            return name.substring(name.lastIndexOf('.', secondDot - 1) + 1)
        }
    }
}
