package de.kjell.zencompanion.ui.screens

import java.net.URI
import java.util.Collections

/**
 * HTTPS-only mode: a page on `http://` is loaded over `https://` instead.
 * Where the site has no HTTPS the reader is asked before it is opened as it
 * was typed (see [BrowserPageError.HTTPS_UNAVAILABLE]).
 */
internal object HttpsOnly {
    /**
     * Hosts the reader chose to open over HTTP, until the app closes. Not
     * saved: the next launch asks again.
     */
    private val exceptions: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** Names that can only be reached on the reader's own network, where no certificate can exist. */
    private val LOCAL_SUFFIXES = listOf(".local", ".localhost", ".internal", ".lan", ".home.arpa")

    /**
     * The `https://` address that stands in for [url], or null when [url]
     * loads as it is: it is not `http://`, its host is local or a bare IP
     * address, it names a port of its own (a development server), or the
     * reader chose to continue over HTTP for its host.
     */
    fun upgrade(url: String, except: Set<String> = exceptions): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        if (!"http".equals(uri.scheme, ignoreCase = true)) return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (isLocal(host) || exceptionKey(host) in except) return null
        if (uri.port != -1 && uri.port != 80) return null
        return withScheme(uri, "https", uri.rawAuthority.removeSuffix(":80"))
    }

    /** The same address over HTTP: where "Continue over HTTP" goes. */
    fun downgrade(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        if (!"https".equals(uri.scheme, ignoreCase = true)) return null
        return withScheme(uri, "http", uri.rawAuthority)
    }

    /** [uri] under another scheme, its escapes untouched. */
    private fun withScheme(uri: URI, scheme: String, authority: String): String = buildString {
        append(scheme).append("://").append(authority)
        uri.rawPath?.let(::append)
        uri.rawQuery?.let { append('?').append(it) }
        uri.rawFragment?.let { append('#').append(it) }
    }

    /** The reader chose to open [host] over HTTP. */
    fun allow(host: String) {
        exceptions.add(exceptionKey(host))
    }

    /** What an exception for a site is stored under. */
    fun exceptionKey(host: String): String = host.lowercase().trimEnd('.')

    /** A single-label name, a local suffix, or an IP address. */
    private fun isLocal(host: String): Boolean {
        val name = exceptionKey(host)
        if ('.' !in name || ':' in name) return true
        if (LOCAL_SUFFIXES.any { name.endsWith(it) }) return true
        return name.split('.').all { it.toIntOrNull() != null }
    }
}
