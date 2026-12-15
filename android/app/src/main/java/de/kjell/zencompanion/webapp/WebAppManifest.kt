package de.kjell.zencompanion.webapp

import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/** How a page added to the Home Screen opens. */
internal enum class WebAppDisplay {
    /** A window of its own, without the browser's bar. */
    STANDALONE,

    /** The same, with the system bars hidden too. */
    FULLSCREEN,

    /** An ordinary tab. */
    BROWSER,
    ;

    companion object {
        /** `minimal-ui` has no window here, so it falls back to the browser, as the spec says. */
        fun fromManifest(value: String?): WebAppDisplay? = when (value?.lowercase()) {
            "standalone" -> STANDALONE
            "fullscreen" -> FULLSCREEN
            "browser", "minimal-ui" -> BROWSER
            else -> null
        }
    }
}

internal data class WebAppIcon(val url: String, val size: Int, val maskable: Boolean)

/** What a page says about itself as a Home Screen app. */
internal data class WebApp(
    val name: String,
    val startUrl: String,
    /** Addresses that belong to the app; everything else shows the bar that leads back. */
    val scope: String,
    val display: WebAppDisplay,
    /** Best first. */
    val icons: List<WebAppIcon>,
    /** ARGB, or null when the site names none. */
    val themeColor: Int?,
    val backgroundColor: Int?,
)

/** What the page's own `<head>` says, read by [PAGE_FACTS_SCRIPT]. */
internal data class PageFacts(
    val manifestUrl: String? = null,
    /** `crossorigin="use-credentials"`: the manifest needs the page's sign-in. */
    val manifestCredentials: Boolean = false,
    val name: String? = null,
    /** `apple-mobile-web-app-capable`: an app of its own without a manifest. */
    val capable: Boolean = false,
    val themeColor: String? = null,
    val icons: List<WebAppIcon> = emptyList(),
)

/** Answers with JSON text, so the result arrives as one string. */
internal const val PAGE_FACTS_SCRIPT = """
(function () {
  function meta(name) {
    var tag = document.querySelector('meta[name="' + name + '" i]');
    return tag && tag.content ? String(tag.content).slice(0, 200) : null;
  }
  function web(address) { return /^https?:/i.test(address) && address.length < 2000; }
  var manifest = document.querySelector('link[rel~="manifest" i]');
  var icons = [];
  document.querySelectorAll('link[rel~="apple-touch-icon" i],link[rel~="apple-touch-icon-precomposed" i],link[rel~="icon" i]')
    .forEach(function (link) {
      if (icons.length < 12 && web(link.href)) {
        icons.push({
          src: link.href,
          sizes: String(link.getAttribute('sizes') || '').slice(0, 60),
          touch: /apple-touch-icon/i.test(link.rel)
        });
      }
    });
  return JSON.stringify({
    manifest: manifest && web(manifest.href) ? manifest.href : null,
    credentials: !!manifest && /^use-credentials$/i.test(manifest.getAttribute('crossorigin') || ''),
    name: meta('apple-mobile-web-app-title') || meta('application-name'),
    capable: /^yes$/i.test(meta('apple-mobile-web-app-capable') || meta('mobile-web-app-capable') || ''),
    theme: meta('theme-color'),
    icons: icons
  });
})()
"""

/** An Apple touch icon without `sizes` is at least this big in practice. */
private const val TOUCH_ICON_SIZE = 180

/** [json] is what the page answered: untrusted, so anything odd is left out. */
internal fun parsePageFacts(json: String?): PageFacts {
    val root = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return PageFacts()
    return PageFacts(
        manifestUrl = root.text("manifest"),
        manifestCredentials = root.optBoolean("credentials"),
        name = root.text("name"),
        capable = root.optBoolean("capable"),
        themeColor = root.text("theme"),
        icons = root.optJSONArray("icons").objects().mapNotNull { icon ->
            val url = icon.text("src")?.takeIf { webUrl(it) != null } ?: return@mapNotNull null
            val declared = iconSize(icon.text("sizes"))
            WebAppIcon(
                url = url,
                size = if (declared == 0 && icon.optBoolean("touch")) TOUCH_ICON_SIZE else declared,
                maskable = false,
            )
        },
    )
}

/**
 * The Home Screen app for [pageUrl]. Without a usable [manifest] the page's own
 * facts decide, and a page that names neither opens as a tab.
 */
internal fun webAppFor(pageUrl: String, pageTitle: String, facts: PageFacts, manifest: String?): WebApp {
    val root = manifest?.let { runCatching { JSONObject(it) }.getOrNull() }
    val base = facts.manifestUrl ?: pageUrl
    val display = root?.let(::manifestDisplay)
        ?: if (facts.capable) WebAppDisplay.STANDALONE else WebAppDisplay.BROWSER
    // Only an app has a start page of its own; a bookmark keeps the very page
    // that was shared. A start page on another origin is not the site's to name.
    val startUrl = root?.text("start_url")
        ?.takeIf { display != WebAppDisplay.BROWSER }
        ?.let { resolveUrl(base, it) }
        ?.takeIf { sameOrigin(it, pageUrl) }
        ?: pageUrl
    val scope = root?.text("scope")
        ?.let { resolveUrl(base, it) }
        ?.takeIf { inScope(it, startUrl) }
        ?: if (root != null) directoryOf(startUrl) else originOf(startUrl)
    val manifestIcons = root?.optJSONArray("icons").objects().mapNotNull { icon ->
        val url = icon.text("src")?.let { resolveUrl(base, it) } ?: return@mapNotNull null
        val purposes = (icon.text("purpose") ?: "any").lowercase().split(' ')
        // A monochrome icon is a silhouette for the system to tint.
        if ("any" !in purposes && "maskable" !in purposes) return@mapNotNull null
        WebAppIcon(url, iconSize(icon.text("sizes")), maskable = "maskable" in purposes)
    }
    return WebApp(
        name = listOf(root?.text("short_name"), root?.text("name"), facts.name, pageTitle.trim())
            .firstOrNull { !it.isNullOrEmpty() }
            ?: webUrl(pageUrl)?.host.orEmpty(),
        startUrl = startUrl,
        scope = scope,
        display = display,
        icons = rankedIcons(manifestIcons) + rankedIcons(facts.icons),
        themeColor = parseHexColor(root?.text("theme_color") ?: facts.themeColor),
        backgroundColor = parseHexColor(root?.text("background_color")),
    )
}

/** Whether [url] belongs to the app. An `https` page is in an `http` scope: it is the same site, upgraded. */
internal fun inScope(scope: String, url: String): Boolean {
    val outer = webUrl(scope) ?: return false
    val inner = webUrl(url) ?: return false
    val sameScheme = outer.protocol == inner.protocol ||
        (outer.protocol == "http" && inner.protocol == "https" && outer.port == -1 && inner.port == -1)
    if (!sameScheme || !outer.host.equals(inner.host, ignoreCase = true)) return false
    if (outer.protocol == inner.protocol && outer.portOrDefault() != inner.portOrDefault()) return false
    return inner.path.ifEmpty { "/" }.startsWith(outer.path.ifEmpty { "/" })
}

/** A document that is not the app's own. [webUrl] is null for one only its creator can open. */
internal data class OutsidePage(val host: String, val webUrl: String?)

/** What the bar names for [url], or null while the app itself shows. */
internal fun outsidePage(scope: String, url: String): OutsidePage? {
    if (url.startsWith("blob:", ignoreCase = true)) {
        // Its address carries the origin that made it, or "null" for a sandbox.
        val creator = webUrl(url.drop("blob:".length))
        if (creator != null && inScope(originOf(scope), creator.toString())) return null
        return OutsidePage(creator?.host ?: "blob:", webUrl = null)
    }
    val host = webUrl(url)?.host ?: return null
    return if (inScope(scope, url)) null else OutsidePage(host, url)
}

/** `#rgb`, `#rrggbb` or `#rrggbbaa` as opaque ARGB; a bar cannot be see-through. */
internal fun parseHexColor(value: String?): Int? {
    val hex = value?.trim()?.takeIf { it.startsWith("#") }?.drop(1) ?: return null
    val rgb = when (hex.length) {
        3, 4 -> hex.take(3).map { "$it$it" }.joinToString("")
        6, 8 -> hex.take(6)
        else -> return null
    }
    return rgb.toIntOrNull(16)?.let { it or (0xFF shl 24) }
}

private fun manifestDisplay(root: JSONObject): WebAppDisplay {
    val override = root.optJSONArray("display_override")
    val wanted = (0 until (override?.length() ?: 0)).map { override?.optString(it) } + root.text("display")
    return wanted.firstNotNullOfOrNull(WebAppDisplay::fromManifest) ?: WebAppDisplay.BROWSER
}

/** Closest to a launcher icon from above, then the largest; at the same size the maskable one fills the shape. */
private fun rankedIcons(icons: List<WebAppIcon>): List<WebAppIcon> = icons.sortedWith(
    compareBy<WebAppIcon> { it.size < LAUNCHER_ICON_SIZE }
        .thenBy { if (it.size < LAUNCHER_ICON_SIZE) -it.size else it.size }
        .thenBy { !it.maskable },
)

private const val LAUNCHER_ICON_SIZE = 192

/** The widest of `"48x48 192x192"`; `any` (an SVG) counts as launcher size; 0 when unknown. */
private fun iconSize(sizes: String?): Int = sizes.orEmpty().lowercase().split(' ').maxOf { size ->
    if (size == "any") LAUNCHER_ICON_SIZE else size.substringBefore('x').toIntOrNull() ?: 0
}

private fun webUrl(address: String): URL? = runCatching { URL(address) }.getOrNull()
    ?.takeIf { (it.protocol == "http" || it.protocol == "https") && !it.host.isNullOrEmpty() }

internal fun resolveUrl(base: String, address: String): String? =
    runCatching { URL(URL(base), address).toString() }.getOrNull()?.takeIf { webUrl(it) != null }

private fun URL.portOrDefault(): Int = if (port == -1) defaultPort else port

internal fun sameOrigin(one: String, other: String): Boolean {
    val a = webUrl(one) ?: return false
    val b = webUrl(other) ?: return false
    return a.protocol == b.protocol &&
        a.host.equals(b.host, ignoreCase = true) &&
        a.portOrDefault() == b.portOrDefault()
}

internal fun originOf(url: String): String = webUrl(url)?.let { "${it.protocol}://${it.authority}/" } ?: url

private fun directoryOf(url: String): String {
    val parsed = webUrl(url) ?: return url
    return originOf(url) + parsed.path.removePrefix("/").substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
}

private fun JSONObject.text(key: String): String? =
    (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)
