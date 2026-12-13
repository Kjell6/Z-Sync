package de.kjell.zencompanion.ui.browser

import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceResponse
import de.kjell.zencompanion.data.BlockCategory
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.CookieBannerMode
import de.kjell.zencompanion.data.blockingSiteKey
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The answer for a blocked request: the WebView turns a body it can't read
 * into a network error, so the page's `fetch` fails and its `onerror` runs,
 * the same as Safari's content blocker on iOS. An empty 200 would look like a
 * request that worked, and pages (and blocker tests) would count it as loaded.
 */
internal fun blockedResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", UnreadableBody)

private object UnreadableBody : InputStream() {
    override fun available(): Int = throw IOException("blocked")
    override fun read(): Int = throw IOException("blocked")
    override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("blocked")
}

/**
 * Blocking for one quick-browser WebView. The WebView asks it about every
 * request on a background thread, so the page it is on and the switches are
 * kept in volatile fields rather than read from Compose state.
 */
class PageBlocker(
    /** The count for one document; `generation` tells a late update apart. */
    private val onBlockedCountChange: (generation: Int, count: Int) -> Unit,
) {
    @Volatile
    var settings: ContentBlockingSettings = ContentBlockingSettings()

    @Volatile
    private var pageUrl: String? = null

    @Volatile
    private var pageHost: String? = null

    /** The page that "Restore original page" reloads, without blocking. */
    @Volatile
    private var originalPage: String? = null

    private val blocked = ConcurrentHashMap.newKeySet<String>()
    private val documents = AtomicInteger(0)

    /** Changes with every document, so a count from the previous one can be dropped. */
    val generation: Int get() = documents.get()

    val showingOriginal: Boolean get() = originalPage != null

    /** The host shown as the original page, or null. */
    val originalHost: String? get() = originalPage?.let { runCatching { Uri.parse(it).host }.getOrNull() }

    /** A main-frame load started. Counting starts over for the new document. */
    fun pageStarted(url: String, isReload: Boolean = true) {
        val withoutFragment = url.substringBefore('#')
        if (!isReload && withoutFragment == pageUrl) return
        if (originalPage != null && originalPage != withoutFragment) originalPage = null
        pageUrl = withoutFragment
        pageHost = runCatching { Uri.parse(url).host }.getOrNull()
        val current = documents.incrementAndGet()
        blocked.clear()
        onBlockedCountChange(current, 0)
    }

    /** True when the request should get an empty response instead. */
    fun shouldBlock(url: Uri, isMainFrame: Boolean): Boolean {
        if (isMainFrame) {
            pageStarted(url.toString())
            return false
        }
        if (originalPage != null) return false
        val scheme = url.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return false
        val host = url.host ?: return false
        val document = documents.get()
        ContentBlocking.blockedCategory(host, pageHost, settings) ?: return false
        // A request from the previous document is still blocked, not counted.
        if (document == documents.get() && blocked.add(url.toString())) onBlockedCountChange(document, blocked.size)
        return true
    }

    /** Reload the current page once with nothing blocked. */
    fun restoreOriginal(currentUrl: String) {
        originalPage = currentUrl.substringBefore('#')
    }

    fun blockAgain() {
        originalPage = null
    }

    /**
     * The cookie banner script for the switches, or null when it should not
     * run at all. Sites turned off, and the page shown as the original, are
     * left alone by a check at the top of the script.
     */
    fun consentScript(bundle: String?, settings: ContentBlockingSettings): String? {
        if (bundle == null || !settings.isOn(BlockCategory.COOKIE_BANNERS)) return null
        val skip = settings.cookieBannerSitesOff() + listOfNotNull(originalHost?.let(::blockingSiteKey))
        return consentScriptSource(bundle, skip, settings.cookieBannerMode)
    }

    /**
     * The element rules for a frame's document as [COSMETIC_SCRIPT] reads them.
     * The switch and the site's own off switch follow the top page; nothing
     * applies while the page is shown as the original.
     */
    fun cosmeticCSS(frameHost: String?): String {
        if (originalPage != null) return "[]"
        return ContentBlocking.cosmeticCSS(frameHost, pageHost, settings)
    }
}

/** The page's element-hiding rules, asked by [COSMETIC_SCRIPT] per document. */
internal class CosmeticBridge(private val blocker: PageBlocker) {
    @JavascriptInterface
    fun css(host: String?): String = blocker.cosmeticCSS(host)
}

/**
 * Builds one stylesheet per document from the ad list's element rules and
 * inserts each chunk on its own, so a selector the browser rejects costs its
 * chunk only. Runs in every frame; a frame with no rules gets "[]" and stops,
 * while a page that opens before the lists are read asks again for a few
 * seconds instead of leaving the rules unapplied.
 */
internal val COSMETIC_SCRIPT = """
    (function () {
      try {
        if (window.__zenCosmeticApplied) return;
        // A second injection waits for the loop already running instead of
        // starting another one.
        if (window.__zenCosmeticAsking) return;
        window.__zenCosmeticAsking = true;
        var attempts = 0;
        function styleIn(parent) {
          var style = document.createElement('style');
          parent.appendChild(style);
          return style;
        }
        function add(sheet, rule) {
          try { sheet.insertRule(rule, sheet.cssRules.length); return true; } catch (e) { return false; }
        }
        function fill(sheet, chunks) {
          for (var i = 0; i < chunks.length; i++) {
            var chunk = String(chunks[i]);
            if (add(sheet, chunk)) continue;
            // One bad selector must not drop the rest of its chunk.
            var body = chunk.lastIndexOf('{');
            var selectors = (body >= 0 ? chunk.slice(0, body) : chunk).split(',\n');
            for (var j = 0; j < selectors.length; j++) {
              add(sheet, selectors[j] + '{display:none!important}');
            }
          }
        }
        // A page that allows only its own styles (`style-src 'self'`) blocks an
        // inline <style>, but not a stylesheet the app builds. False when the
        // WebView cannot build one.
        function adopted(chunks) {
          try {
            if (typeof CSSStyleSheet !== 'function' || !document.adoptedStyleSheets) return false;
            var sheet = new CSSStyleSheet();
            fill(sheet, chunks);
            document.adoptedStyleSheets = document.adoptedStyleSheets.concat(sheet);
            return true;
          } catch (e) { return false; }
        }
        // Marks the document by the outcome: applied, or free for a later
        // injection to try again.
        function settle(applied) {
          if (applied) window.__zenCosmeticApplied = true;
          else window.__zenCosmeticAsking = false;
        }
        // True when the rules reached the document, null when they wait for it.
        function insert(chunks) {
          var parent = document.head || document.documentElement;
          if (!parent) {
            document.addEventListener('DOMContentLoaded', function () { settle(insert(chunks) !== false); }, false);
            return null;
          }
          if (adopted(chunks)) return true;
          var text = chunks.join('\n');
          var style = styleIn(parent);
          var sheet = style.sheet || null;
          if (sheet) {
            fill(sheet, chunks);
            return true;
          }
          // A strict page policy can leave the element without a sheet. Each
          // chunk is a complete rule, so the text block still applies them
          // where the policy allows a style element at all.
          style.textContent = text;
          if (style.sheet) return true;
          // No sheet either way: the page cannot take the rules, and it is
          // left as it is.
          if (style.parentNode) style.parentNode.removeChild(style);
          return false;
        }
        function ask() {
          var raw = null;
          try { raw = ZenCosmetic.css(location.hostname || ''); } catch (e) { return; }
          // The lists may still be read at startup: keep asking for a few
          // seconds, and only then say the rules were applied.
          if (raw === 'loading') {
            if (++attempts <= 20) { setTimeout(ask, 250); return; }
            // Still not there: a later injection may try again.
            window.__zenCosmeticAsking = false;
            return;
          }
          var chunks = null;
          try { chunks = JSON.parse(raw); } catch (e) { return; }
          if (!chunks || !chunks.length) {
            window.__zenCosmeticApplied = true;
            return;
          }
          // A document that could not take the rules is not marked as applied:
          // a later injection gets its chance.
          var result = insert(chunks);
          if (result !== null) settle(result);
        }
        ask();
      } catch (e) {}
    })()
""".trimIndent()

/**
 * Wraps the autoconsent bundle so it does nothing on the sites in [skip]. The
 * check uses the top page's host, which frames read from `ancestorOrigins`.
 * [mode] selects the banner answer: accept switches the bundle's auto action
 * to opt-in, and teaches its heuristic detector how to take that path.
 */
internal fun consentScriptSource(
    bundle: String,
    skip: Set<String>,
    mode: CookieBannerMode = CookieBannerMode.DECLINE,
): String {
    val sites = skip.sorted().joinToString(",") { "\"" + it.replace("\\", "").replace("\"", "") + "\"" }
    return """
        (function () {
          var skip = [$sites];
          var host = location.hostname;
          try {
            var a = location.ancestorOrigins;
            if (a && a.length) host = new URL(a[a.length - 1]).hostname;
          } catch (e) {}
          host = host.toLowerCase().replace(/^www\./, '');
          if (skip.indexOf(host) !== -1) return;
    """.trimIndent() + "\n" + acceptingSource(bundle, mode) + "\n})();"
}

/**
 * The bundle with its auto action on opt-in. Known consent managers already
 * implement opt-in; the heuristic detector only implements opt-out, so its own
 * method is replaced to click the button it classified as "accept". Should a
 * later bundle no longer contain those exact strings, it runs unchanged; a test
 * checks the bundled one. The iOS app does the same.
 */
private fun acceptingSource(bundle: String, mode: CookieBannerMode): String {
    if (mode != CookieBannerMode.ACCEPT) return bundle
    val rest = """openCmp(){throw new Error("Not Implemented")}async test(){let e=this.getTargetButton()"""
    return bundle
        .replace("""autoAction:"optOut",isMainWorld""", """autoAction:"optIn",isMainWorld""")
        .replace(
            """optIn(){throw new Error("Not Implemented")}$rest""",
            """optIn(){let e=this.popups[0],t=e&&e.buttons.find(function(i){return i.regexClassification==="accept"});return t?this.clickElement(t.element):Promise.resolve(!1)}$rest""",
        )
}
