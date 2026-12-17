package de.kjell.zencompanion.data

import java.net.URLDecoder

/**
 * Link cleaning: before a page loads, tracking parameters (`utm_*`, `fbclid`,
 * `gclid`, …) come off its address, and Facebook, Instagram and Google
 * redirect links and AMP viewers give way to the page they point to. Returns
 * null when the address stays as it is, and whenever it is unsure: a link must
 * always open. Pure text, so it runs the same in unit tests; the cases are
 * `shared/contract/protection/link-cleaning.json`.
 *
 * Based on FarPrince's web tracking protection (issue #197).
 * iOS port: `LinkCleaning` in `Browser/ContentBlocking/LinkCleaning.swift`.
 */
internal object LinkCleaning {
    /** Parameters that only say where a click came from. Names compare in lower case. */
    private val trackingParameters = setOf(
        "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "twclid", "ttclid",
        "yclid", "ysclid", "li_fat_id", "igshid", "mc_eid", "mc_cid", "_hsenc", "_hsmi", "mkt_tok",
        "vero_id", "vero_conv", "oly_enc_id", "oly_anon_id", "_openstat", "wickedid",
    )
    private const val TRACKING_PREFIX = "utm_"

    /** Parameters the AMP viewers add to the page's own address. */
    private val ampParameters = setOf("amp_js_v", "amp_gsa", "usqp", "amp_lite")

    /**
     * A signed address: the server checks the query against a signature, so
     * taking a parameter off would break it. Its query stays as written.
     */
    private val signatureParameters = setOf(
        "signature", "sig", "x-amz-signature", "x-goog-signature", "hmac", "hash", "token", "expires",
    )

    private val facebookRedirectHosts = setOf(
        "l.facebook.com", "lm.facebook.com", "l.messenger.com", "www.facebook.com", "facebook.com",
    )

    /** `google.com`, a country domain (`google.de`) or a second-level one (`google.com.au`, `google.co.uk`). */
    private val googleHost = Regex("google\\.(?:[a-z]{2,3}|com?\\.[a-z]{2})")

    private val ampCachePath = Regex("^/[cvi]/s/")

    private val plainHost = Regex("[a-z0-9._-]+|\\[[0-9a-f:.]+]")

    fun clean(url: String): String? {
        var current = url
        // An unwrapped address can itself be a wrapper (a redirect to an AMP viewer).
        repeat(2) {
            current = step(current) ?: return current.takeIf { it != url }
        }
        return current.takeIf { it != url }
    }

    /** The host the rules read from [url], or null for an address they leave alone. */
    fun host(url: String): String? = split(url)?.host

    /** True when [url] is a redirect link or AMP viewer, not just a page with parameters. */
    fun unwraps(url: String): Boolean = split(url)?.let { ampTarget(it) != null || redirectTarget(it) != null } == true

    private fun step(url: String): String? {
        val parts = split(url) ?: return null
        ampTarget(parts)?.let { return strippedUrl(it, ampParameters) ?: it }
        redirectTarget(parts)?.let { return strippedUrl(it) ?: it }
        return stripped(parts)
    }

    /** An address cut into the pieces the rules read; the query stays as written. */
    private class Parts(
        val host: String,
        val path: String,
        val query: String?,
        val fragment: String?,
        /** Everything before the path: scheme, user, host and port as written. */
        val origin: String,
    )

    private fun split(url: String): Parts? {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return null
        val scheme = url.substring(0, schemeEnd).lowercase()
        if (scheme != "http" && scheme != "https") return null
        var rest = url.substring(schemeEnd + 3)
        var fragment: String? = null
        rest.indexOf('#').takeIf { it >= 0 }?.let {
            fragment = rest.substring(it + 1)
            rest = rest.substring(0, it)
        }
        var query: String? = null
        rest.indexOf('?').takeIf { it >= 0 }?.let {
            query = rest.substring(it + 1)
            rest = rest.substring(0, it)
        }
        val slash = rest.indexOf('/')
        val authority = if (slash >= 0) rest.substring(0, slash) else rest
        val path = if (slash >= 0) rest.substring(slash) else ""
        val hostAndPort = authority.substringAfterLast('@')
        // An IPv6 host's colons are not a port. With its brackets, as
        // `Uri.getHost` gives it and the site switches store it.
        val host = (
            if (hostAndPort.startsWith('[')) hostAndPort.substringBefore(']', "") + "]" else hostAndPort.substringBefore(':')
            ).lowercase().takeUnless { it == "]" }.orEmpty()
        // Only a host written as browsers send it (ASCII, IPv6 in brackets):
        // anything else is left alone, and the address loads as it is.
        if (!plainHost.matches(host)) return null
        return Parts(host, path, query, fragment, url.substring(0, schemeEnd + 3) + authority)
    }

    private fun rebuild(parts: Parts, query: String?): String = buildString {
        append(parts.origin)
        append(parts.path)
        if (!query.isNullOrEmpty()) append('?').append(query)
        parts.fragment?.let { append('#').append(it) }
    }

    private fun name(piece: String): String = decode(piece.substringBefore('=')).lowercase()

    private fun isTracking(name: String): Boolean = name in trackingParameters || name.startsWith(TRACKING_PREFIX)

    /** [url] without its tracking parameters, or null when it had none. */
    private fun strippedUrl(url: String, extra: Set<String> = emptySet()): String? =
        split(url)?.let { stripped(it, extra) }

    private fun stripped(parts: Parts, extra: Set<String> = emptySet()): String? {
        val query = parts.query ?: return null
        val pieces = query.split('&')
        val names = pieces.map(::name)
        if (names.any { it in signatureParameters }) return null
        val kept = pieces.filterIndexed { i, _ -> !isTracking(names[i]) && names[i] !in extra }
        if (kept.size == pieces.size) return null
        return rebuild(parts, kept.joinToString("&"))
    }

    /** The page behind a social or search redirect, when the address names one. */
    private fun redirectTarget(parts: Parts): String? = when {
        parts.host in facebookRedirectHosts && parts.path == "/l.php" -> queryValue(parts, "u")
        parts.host == "l.instagram.com" && parts.path == "/" -> queryValue(parts, "u")
        googleHost.matches(parts.host.removePrefix("www.")) && parts.path == "/url" ->
            queryValue(parts, "url") ?: queryValue(parts, "q")
        else -> null
    }

    /** The decoded value of one parameter when it is an http(s) address with a host. */
    private fun queryValue(parts: Parts, name: String): String? {
        val piece = parts.query?.split('&')?.firstOrNull { it.substringBefore('=') == name } ?: return null
        val value = decode(piece.substringAfter('=', ""))
        return value.takeIf { split(it) != null }
    }

    /** Percent-decoded; a `+` stays a plus, as an address's own does. */
    private fun decode(text: String): String =
        runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)

    /** The address an AMP viewer or cache wraps, as an https address. */
    private fun ampTarget(parts: Parts): String? {
        val inner = when {
            (parts.host == "www.google.com" || parts.host == "google.com") && parts.path.startsWith("/amp/s/") ->
                parts.path.removePrefix("/amp/s/")
            (parts.host == "cdn.ampproject.org" || parts.host.endsWith(".cdn.ampproject.org")) &&
                ampCachePath.containsMatchIn(parts.path) ->
                parts.path.substring(5)
            else -> return null
        }
        // The first piece must look like a host: "localhost-only" is not one.
        val host = inner.substringBefore('/')
        if (!host.contains('.') || host.startsWith('.') || host.endsWith('.')) return null
        val target = "https://" + inner + (parts.query?.let { "?$it" } ?: "") + (parts.fragment?.let { "#$it" } ?: "")
        return target.takeIf { split(it) != null }
    }
}

/**
 * Link cleaning for one browser view: when it applies, and the ways back to
 * the link as it was. A site that sends the reader straight back to the
 * tracked address gets it: the second time it loads as it is. And when the
 * reader turns blocking off for the page, or reloads it without blocking, the
 * page that loads is the one the link named.
 *
 * iOS port: `LinkCleaner` in `Browser/ContentBlocking/LinkCleaning.swift`.
 */
internal class LinkCleaner(private val clock: () -> Long) {
    private class Cleaned(val original: String, val cleaned: String, val at: Long, val unwrapped: Boolean)

    private var last: Cleaned? = null

    /** The original address the next load lets through as it is. */
    private var passThrough: String? = null

    /**
     * The address to load instead of [url], or null to load it as it is.
     * [allowed] says whether a host has tracker blocking on; the page the
     * reader is on and both ends of the link must.
     */
    fun cleaned(url: String, allowed: (host: String?) -> Boolean): String? {
        if (passThrough?.let { sameAddress(it, url) } == true) {
            passThrough = null
            return null
        }
        val now = clock()
        last?.let {
            if (sameAddress(it.original, url) && now - it.at in 0..RETURN_WINDOW_MS) return null
            // Cleaned already: this is the cleaned load itself, as it was decided.
            if (sameAddress(it.cleaned, url)) return null
        }
        val cleaned = LinkCleaning.clean(url) ?: return null
        if (!allowed(host(url)) || !allowed(host(cleaned))) return null
        last = Cleaned(url, cleaned, now, LinkCleaning.unwraps(url))
        return cleaned
    }

    /**
     * The link as it was, when [current] is the page it was cleaned into and
     * cleaning no longer applies to it ([allowed] as above). Loading it then
     * lets it through once. [samePageOnly]: only a link that named this
     * same page (its tracking parameters taken off), not a redirect link or
     * AMP viewer, whose own load would leave the page.
     */
    fun original(current: String?, samePageOnly: Boolean = false, allowed: (host: String?) -> Boolean): String? {
        val last = last ?: return null
        if (current == null || !sameAddress(current, last.cleaned)) return null
        if (samePageOnly && last.unwrapped) return null
        if (allowed(host(last.original)) && allowed(host(last.cleaned))) return null
        passThrough = last.original
        this.last = null
        return last.original
    }

    private fun host(url: String): String? = LinkCleaning.host(url)

    /** The cleaning just decided was not loaded: forget it, so a repeat is judged anew. */
    fun forget() {
        last = null
    }


    companion object {
        /** How soon a site's way back to the tracked address counts as one. */
        private const val RETURN_WINDOW_MS = 10_000L

        private val scheme = Regex("^https?://", RegexOption.IGNORE_CASE)

        /**
         * The same page: HTTPS-only may load an http:// address over https://,
         * and the fragment never leaves the browser.
         */
        fun sameAddress(a: String, b: String): Boolean = key(a) == key(b)

        /** [page] is [shown], or the https:// address HTTPS-only loaded for an http:// one. */
        fun sameOrUpgraded(shown: String, page: String): Boolean {
            val a = shown.substringBefore('#')
            val b = page.substringBefore('#')
            return a == b || (a.startsWith("http://", ignoreCase = true) && b.equals("https://" + a.substring(7), ignoreCase = false))
        }

        private fun key(url: String): String = url.substringBefore('#').replaceFirst(scheme, "")
    }
}
