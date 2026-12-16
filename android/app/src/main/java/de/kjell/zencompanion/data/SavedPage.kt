package de.kjell.zencompanion.data

import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.ZenSpaces

/**
 * Where the page being shared is saved already, as the share sheet's pill
 * says it.
 *
 * iOS port: `SavedPage` in `Shared/Data/SavedPage.swift`.
 */
enum class SavedPage {
    PINNED, ESSENTIAL, BOOKMARKED;

    companion object {
        /**
         * For each space id, whether it holds [url] already: as a pinned tab
         * (its folders and split views included) or as an essential it shows.
         * Normal tabs come and go and a live folder fills itself, so neither
         * counts.
         */
        fun places(url: String, snapshot: ZenSpaces.ZenSnapshot): Map<String, SavedPage> {
            val key = PageAddress.key(url)
            fun holds(tabs: List<ZenSpaces.ZenTab>): Boolean = tabs.any { PageAddress.key(it.url) == key }
            fun holds(folder: ZenSpaces.ZenFolder): Boolean =
                folder.live == null && (holds(folder.tabs) || folder.subfolders.orEmpty().any { holds(it) })
            return buildMap {
                for (space in snapshot.spaces) {
                    val pinned = space.pinned.any { item ->
                        when (item) {
                            is ZenSpaces.ZenItem.Tab -> holds(listOf(item.tab))
                            is ZenSpaces.ZenItem.Folder -> holds(item.folder)
                            is ZenSpaces.ZenItem.Split -> holds(item.split.tabs)
                        }
                    }
                    if (pinned) {
                        put(space.id, PINNED)
                    } else if (holds(snapshot.essentialsFor(space))) {
                        put(space.id, ESSENTIAL)
                    }
                }
            }
        }

        /** The bookmark sources whose tree holds [url], in whatever folder. */
        fun sourcesHolding(
            url: String,
            trees: Map<BookmarksSource, List<BookmarkNode>>,
        ): Set<BookmarksSource> {
            val key = PageAddress.key(url)
            fun holds(nodes: List<BookmarkNode>): Boolean = nodes.any { node ->
                val address = node.url
                (node.kind == BookmarkNodeKind.BOOKMARK && address != null && PageAddress.key(address) == key) ||
                    holds(node.children)
            }
            return trees.filterValues { holds(it) }.keys
        }
    }
}

/**
 * When two links count as the same one. Only what never changes the page is
 * ignored: http or https, a leading "www.", a trailing slash, an anchor in the
 * page and known tracking parameters. Everything else, such as the video in
 * `?v=`, is part of the address. It only compares: what is saved is always the
 * link as it was shared.
 *
 * Taken apart by hand, not with `java.net.URI`, which refuses some addresses
 * iOS's `URL` accepts, so both platforms agree. The two test suites share
 * their cases.
 */
object PageAddress {
    fun key(raw: String): String {
        val trimmed = raw.trim()
        val separator = trimmed.indexOf("://")
        if (separator < 0) return trimmed
        val scheme = trimmed.substring(0, separator).lowercase()
        if (scheme != "http" && scheme != "https") return trimmed

        val rest = trimmed.substring(separator + 3)
        val address = rest.substringBefore('#')
        val fragment = rest.substringAfter('#', "")
        val location = address.substringBefore('?')
        val query = address.substringAfter('?', "")

        val host = location.substringBefore('/').lowercase()
            .removeSuffix(if (scheme == "http") ":80" else ":443")
            .removePrefix("www.")
        val path = location.substring(location.substringBefore('/').length).trimEnd('/')

        val parameters = query.split('&').filter { it.isNotEmpty() && !isTracking(it, host) }
        return escaped(
            buildString {
                append(host).append(path)
                if (parameters.isNotEmpty()) append('?').append(parameters.joinToString("&"))
                if (isRoute(fragment)) append('#').append(fragment)
            },
        )
    }

    /**
     * A fragment that says more than where to scroll: `#/inbox` and `#gid=2`
     * are pages of their own, `#history` and a text highlight are not.
     */
    private fun isRoute(fragment: String): Boolean =
        !fragment.startsWith(":~:") && fragment.any { it == '/' || it == '!' || it == '=' }

    /** Parameters that only say where a click came from. */
    private val tracking = setOf(
        "fbclid", "gclid", "gbraid", "wbraid", "dclid", "gad_source", "gad_campaignid", "srsltid",
        "msclkid", "twclid", "ttclid", "yclid", "igsh", "igshid", "mc_cid", "mc_eid",
        "_hsenc", "_hsmi", "mkt_tok", "vero_id", "oly_anon_id", "oly_enc_id",
    )

    /** Short names other sites use for real content: share marks only here. */
    private val trackingBySite = mapOf(
        "youtube.com" to setOf("si", "feature", "pp"),
        "youtu.be" to setOf("si", "feature"),
        "spotify.com" to setOf("si"),
        "x.com" to setOf("s", "t"),
        "twitter.com" to setOf("s", "t"),
    )

    private fun isTracking(parameter: String, host: String): Boolean {
        val name = parameter.substringBefore('=').lowercase()
        if (name.startsWith("utm_") || name in tracking) return true
        return trackingBySite.any { (site, names) -> name in names && (host == site || host.endsWith(".$site")) }
    }

    /**
     * One spelling for the same characters: `ü` and `%c3%bc` are `%C3%BC`, and
     * `|` is `%7C`, as some apps share a link while a synced one keeps its own
     * spelling.
     */
    private fun escaped(text: String): String {
        if (text.all { it in PLAIN }) return text
        val bytes = text.toByteArray(Charsets.UTF_8)
        fun hexAt(index: Int): Char? =
            bytes.getOrNull(index)?.toInt()?.toChar()?.takeIf { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        return buildString(bytes.size) {
            var index = 0
            while (index < bytes.size) {
                val byte = bytes[index].toInt() and 0xFF
                val first = hexAt(index + 1)
                val second = hexAt(index + 2)
                if (byte == '%'.code && first != null && second != null) {
                    append('%').append(first.uppercaseChar()).append(second.uppercaseChar())
                    index += 3
                    continue
                }
                if (byte.toChar() in PLAIN) {
                    append(byte.toChar())
                } else {
                    append('%').append(HEX[byte shr 4]).append(HEX[byte and 15])
                }
                index += 1
            }
        }
    }

    private const val HEX = "0123456789ABCDEF"

    /** What an address may spell out; everything else is escaped. */
    private val PLAIN =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#@!$&'()*+,;=".toSet()
}
