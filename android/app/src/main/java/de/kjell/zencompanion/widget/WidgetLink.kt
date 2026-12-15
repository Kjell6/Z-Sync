package de.kjell.zencompanion.widget

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * The links the home-screen widgets open the app with: `tara://widget/<action>`
 * (iOS `WidgetLink`, same form). Built by the widgets, parsed by the app, so
 * both sides agree on one form. `zsync://` is the app's older scheme and is
 * accepted the same way.
 */
sealed interface WidgetLink {
    data object Search : WidgetLink
    data object Tabs : WidgetLink
    data object Spaces : WidgetLink
    data object Bookmarks : WidgetLink
    /** The search essentials in Settings, from an empty essentials widget. */
    data object Essentials : WidgetLink
    data class Space(val id: String) : WidgetLink
    data class Open(val url: String) : WidgetLink

    val uri: String
        get() = PREFIX + when (this) {
            Search -> "search"
            Tabs -> "tabs"
            Spaces -> "spaces"
            Bookmarks -> "bookmarks"
            Essentials -> "essentials"
            is Space -> "space?id=" + encode(id)
            is Open -> "open?url=" + encode(url)
        }

    companion object {
        private const val PREFIX = "tara://widget/"

        /** The widget link [raw] names, null for any other link. */
        fun parse(raw: String?): WidgetLink? {
            if (raw == null) return null
            val schemeEnd = raw.indexOf("://")
            if (schemeEnd <= 0) return null
            val scheme = raw.substring(0, schemeEnd).lowercase()
            if (scheme != "tara" && scheme != "zsync") return null
            val rest = raw.substring(schemeEnd + 3)
            val slash = rest.indexOf('/')
            if (slash <= 0 || !rest.substring(0, slash).equals("widget", ignoreCase = true)) return null
            val pathAndQuery = rest.substring(slash + 1)
            val path = pathAndQuery.substringBefore('?').lowercase()
            val query = pathAndQuery.substringAfter('?', "")
            fun value(name: String): String? = query.split('&')
                .firstOrNull { it.substringBefore('=') == name }
                ?.substringAfter('=', "")
                ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            return when (path) {
                "search" -> Search
                "tabs" -> Tabs
                "spaces" -> Spaces
                "bookmarks" -> Bookmarks
                "essentials" -> Essentials
                "space" -> value("id")?.takeIf { it.isNotEmpty() }?.let(::Space)
                "open" -> value("url")?.takeIf(::isWebAddress)?.let(::Open)
                else -> null
            }
        }

        private fun isWebAddress(url: String): Boolean {
            val scheme = url.substringBefore("://", "").lowercase()
            val host = url.substringAfter("://", "").substringBefore('/')
            return (scheme == "http" || scheme == "https") && host.isNotEmpty()
        }

        private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
    }
}
