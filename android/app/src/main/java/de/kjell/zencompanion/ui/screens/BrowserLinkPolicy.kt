package de.kjell.zencompanion.ui.screens

import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import de.kjell.zencompanion.ui.browser.PopupBlocking
import de.kjell.zencompanion.ui.browser.isPageLocalDownload
import de.kjell.zencompanion.ui.browser.isWebDownload

internal enum class BrowserLinkAction {
    LOAD_IN_WEBVIEW,

    /** A tapped link whose app takes it at once, with no question. */
    OPEN_NOW,

    /** A tapped link to another app, confirmed first: "Ask before opening apps" is on. */
    ASK,

    /** A page tried to open another app without a tap; drop it, as Chrome does. */
    BLOCK,
}

/**
 * Schemes the reader asked for in the clearest way a page can offer: writing a
 * mail, placing a call, opening a message thread. A tap on these goes straight
 * to the system's app, as it always has.
 */
private val DIRECT_APP_SCHEMES = setOf("mailto", "tel", "sms", "smsto", "mms")

/** The notice's button for a link that opens another app. */
internal const val OPEN_IN_APP_ACTION = "Open"

/**
 * The notice for a tapped link that leaves the browser: "Open in Instagram?",
 * or "Open in app?" when no app answered the scheme.
 */
internal fun openInAppMessage(appLabel: String?): String {
    val label = appLabel?.trim()?.takeIf { it.isNotEmpty() }
    return if (label == null) "Open in app?" else "Open in $label?"
}

/**
 * Schemes the WebView renders itself: http(s) plus the page-internal ones.
 * Every other scheme belongs to another app, and letting the WebView try it
 * ends on its own `net::ERR_UNKNOWN_URL_SCHEME` page, which leaves the
 * browser stranded on a dead document.
 */
private val WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "file", "javascript")

/** True when the WebView may load this scheme at all. */
internal fun schemeLoadsInWebView(scheme: String?): Boolean =
    scheme?.lowercase() in WEB_SCHEMES

/** Same question for a whole URL, as typed into the bar or sent by a page. */
internal fun loadsInWebView(url: String): Boolean =
    schemeLoadsInWebView(url.trim().substringBefore(':', missingDelimiterValue = ""))

/** True when a URL with [scheme] loads in the WebView instead of another app. */
internal fun isWebScheme(scheme: String?): Boolean = scheme == null || scheme.lowercase() in WEB_SCHEMES

/**
 * How the WebView answers a navigation by scheme and by what the page did.
 *
 * An `http`/`https` link loads here; whether its app takes it instead is
 * [webLinkAction]'s question. Another scheme only leaves the app from a tap
 * in the main frame — a page can start it on its own, which is dropped, as is
 * a tap inside an iframe. A tap on a mail, dialer or messages scheme goes
 * straight out; a link to any other app opens it at once, or is confirmed
 * first when [askBeforeApps] is on.
 */
internal fun browserLinkAction(
    scheme: String?,
    hasGesture: Boolean,
    isMainFrame: Boolean,
    askBeforeApps: Boolean,
): BrowserLinkAction {
    val normalizedScheme = scheme?.lowercase()
    if (normalizedScheme == null || normalizedScheme in WEB_SCHEMES) {
        return BrowserLinkAction.LOAD_IN_WEBVIEW
    }
    if (!hasGesture || !isMainFrame) return BrowserLinkAction.BLOCK
    return if (normalizedScheme in DIRECT_APP_SCHEMES || !askBeforeApps) {
        BrowserLinkAction.OPEN_NOW
    } else {
        BrowserLinkAction.ASK
    }
}

/**
 * Whether a tapped web link goes to the app installed for it (an app link,
 * such as YouTube for `youtube.com`), as Chrome and Safari hand it over.
 * Only a tap in the main frame that leads to another site counts: a page
 * moving on its own, a frame, or a link within the site the reader is on
 * stays in the browser.
 *
 * [OPEN_NOW][BrowserLinkAction.OPEN_NOW] means "try the app": the system
 * finds it, and the link loads here when there is none. Asking needs the app
 * first, so [hasApp] is asked only then, and last, since it queries the system.
 */
internal fun webLinkAction(
    fromUrl: String?,
    toUrl: String,
    hasGesture: Boolean,
    isMainFrame: Boolean,
    askBeforeApps: Boolean,
    hasApp: () -> Boolean,
): BrowserLinkAction {
    if (!hasGesture || !isMainFrame) return BrowserLinkAction.LOAD_IN_WEBVIEW
    val target = webHost(toUrl) ?: return BrowserLinkAction.LOAD_IN_WEBVIEW
    val current = fromUrl?.let(::webHost)
    if (current != null && PopupBlocking.isSameSite(current, target)) return BrowserLinkAction.LOAD_IN_WEBVIEW
    if (!askBeforeApps) return BrowserLinkAction.OPEN_NOW
    return if (hasApp()) BrowserLinkAction.ASK else BrowserLinkAction.LOAD_IN_WEBVIEW
}

/** The host of an `http`/`https` address, or null; plain Java, so tests run it. */
private fun webHost(url: String): String? {
    val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    return uri.host?.lowercase()?.takeIf { it.isNotEmpty() }
}

/**
 * The address a `VIEW` intent from another app hands to Tara Browser, or null when
 * it is not a link Tara Browser opens. Any app on the device can send the intent, so
 * only the data URI counts and nothing else in it is read. Two forms pass:
 * an `http`/`https` link, and Tara Browser's own `tara://open?url=` link (or the
 * older `zsync://open?url=`).
 */
internal fun incomingWebLink(action: String?, scheme: String?, data: String?): String? {
    if (action != Intent.ACTION_VIEW) return null
    val normalized = scheme?.lowercase()
    if (normalized in OWN_LINK_SCHEMES) return ownWebLink(data)
    if (normalized != "http" && normalized != "https") return null
    return sameTabUrl(data)
}

/**
 * Schemes of Tara Browser's own `<scheme>://open?url=` link. `tara` is the
 * current name; `zsync` shipped first (v1.6) and stays so existing Shortcuts
 * keep working. Must match the intent filter in AndroidManifest.xml.
 */
internal val OWN_LINK_SCHEMES = setOf("tara", "zsync")

/**
 * The page a `tara://open?url=<percent-encoded address>` link (or the older
 * `zsync://` one) names, or null
 * when it is anything else: another host or path, a missing or extra
 * parameter, or a target that is not an `http`/`https` address with a host.
 * A Shortcut or a link can open a page in Tara Browser this way before the system
 * offers the app as a browser.
 *
 * Parsed as text rather than with `android.net.Uri`, so the query stays raw
 * until its single value is decoded: an encoded `&` inside the target must not
 * split it into parameters (and this stays a pure function for the tests).
 */
internal fun ownWebLink(raw: String?): String? {
    val link = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val schemeEnd = link.indexOf(':')
    if (schemeEnd <= 0) return null
    if (link.substring(0, schemeEnd).lowercase() !in OWN_LINK_SCHEMES) return null
    val rest = link.substring(schemeEnd + 1)
    if (!rest.startsWith("//")) return null

    // The authority runs to the first slash, query or fragment.
    val afterSlashes = rest.substring(2)
    val authorityEnd = afterSlashes.indexOfFirst { it == '/' || it == '?' || it == '#' }
    val host = if (authorityEnd < 0) afterSlashes else afterSlashes.substring(0, authorityEnd)
    if (!host.equals("open", ignoreCase = true)) return null
    val afterHost = if (authorityEnd < 0) "" else afterSlashes.substring(authorityEnd)

    // The path is either absent or a bare slash; a fragment only counts when
    // it follows the query.
    val fragmentStart = afterHost.indexOf('#')
    val queryStart = afterHost.indexOf('?')
    val pathEnd = minOf(
        if (queryStart >= 0) queryStart else afterHost.length,
        if (fragmentStart >= 0) fragmentStart else afterHost.length,
    )
    val path = afterHost.substring(0, pathEnd)
    if (path.isNotEmpty() && path != "/") return null
    if (queryStart < 0 || (fragmentStart in 0 until queryStart)) return null
    val query = afterHost.substring(
        queryStart + 1,
        if (fragmentStart > queryStart) fragmentStart else afterHost.length,
    )

    // Exactly one parameter, named `url`: nothing else is accepted.
    if (query.isEmpty() || query.contains('&')) return null
    if (query.substringBefore('=') != "url") return null
    val encoded = query.substringAfter('=', missingDelimiterValue = "")
    if (encoded.isEmpty()) return null

    val target = decodeQueryValue(encoded) ?: return null
    return webAddressWithHost(target)
}

/**
 * Percent-decodes one query value. A `+` stays a plus — in an address it is a
 * space only in form encoding, which this link does not use.
 */
private fun decodeQueryValue(raw: String): String? = runCatching {
    java.net.URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8.name())
}.getOrNull()

/** The address when it is `http`/`https` and names a host, or null. */
private fun webAddressWithHost(raw: String): String? {
    val address = sameTabUrl(raw) ?: return null
    val rest = address.substringAfter(':')
    if (!rest.startsWith("//")) return null
    val host = rest.substring(2).takeWhile { it != '/' && it != '?' && it != '#' }
    return address.takeIf { host.isNotEmpty() }
}

/** The http(s) address of a link, or null for anything else. */
internal fun sameTabUrl(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val scheme = trimmed.substringBefore(':', missingDelimiterValue = "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    return trimmed
}

/**
 * The web address of a link under the finger. Only plain links count:
 * for an image link the hit test reports the image, not the link, so the popup finds it.
 */
internal fun tappedLinkUrl(hitType: Int, extra: String?): String? {
    if (hitType != WebView.HitTestResult.SRC_ANCHOR_TYPE) return null
    return sameTabUrl(extra)
}

/**
 * What a long press found: the link's actions, then the image's below a
 * divider. An image link carries both; a plain image only its own address.
 */
internal data class BrowserHitMenu(
    /** The link under the finger, for the three link actions. */
    val link: String? = null,
    /** The image's own address, for the image actions. */
    val image: String? = null,
) {
    /** The address the menu names: the link when there is one. */
    val title: String get() = link ?: image?.let(::menuTitle).orEmpty()

    /** The link block is in the menu: an image link offers both. */
    val hasLinkActions: Boolean get() = link != null

    /** A web image opens as a page of its own. */
    val canOpenImage: Boolean get() = image?.let(::isWebDownload) == true

    /** A web image downloads as itself; a page-local one is read by its page. */
    val canSaveImage: Boolean
        get() = image?.let { isWebDownload(it) || isPageLocalDownload(it) } == true

    /** A page-local address dies with its page: only web ones are worth copying. */
    val canCopyImage: Boolean get() = image?.let(::isWebDownload) == true

    /** Whether the image block has anything in it at all. */
    val hasImageActions: Boolean get() = canOpenImage || canSaveImage || canCopyImage
}

/**
 * The menu for a press on an image, which may sit inside a link. The hit test
 * reports only the image, so the link comes from the page itself. Both arrive
 * together and make one menu: the link's actions, then the image's below them.
 * Null when neither side has an action, so no empty menu opens.
 */
internal fun imageAnchorMenu(link: String?, image: String?): BrowserHitMenu? {
    val menu = BrowserHitMenu(
        link = sameTabUrl(link),
        image = image?.trim()?.takeIf { it.isNotEmpty() },
    )
    return menu.takeIf { it.hasLinkActions || it.hasImageActions }
}

/**
 * The menu a long press opens, or null when the press is left to the page.
 *
 * The hit test names a link's own address, an image's source, and for an image
 * inside a link only the image; that link is read from the page beforehand and
 * passed in as [linkOfImage]. A press that would open no menu at all must not
 * consume the press, or the web view's own long press never runs.
 */
internal fun longPressMenu(hitType: Int, extra: String?, linkOfImage: String?): BrowserHitMenu? =
    when (hitType) {
        WebView.HitTestResult.SRC_ANCHOR_TYPE -> tappedLinkUrl(hitType, extra)?.let { BrowserHitMenu(link = it) }
        WebView.HitTestResult.IMAGE_TYPE ->
            BrowserHitMenu(image = extra?.trim().orEmpty()).takeIf { it.hasImageActions }
        WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> imageAnchorMenu(linkOfImage, extra)
        else -> null
    }

/** An address as a menu names it: a data: image's payload is far too long to show. */
private fun menuTitle(address: String): String =
    if (address.length <= MENU_ADDRESS_LIMIT) address else address.take(MENU_ADDRESS_LIMIT - 1) + '…'

private const val MENU_ADDRESS_LIMIT = 300

/** The page's host for blocking and download questions, or null for a blank or non-web page. */
internal fun pageHost(url: String): String? {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    return uri.host?.takeIf { it.isNotEmpty() }
}
