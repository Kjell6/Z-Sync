package de.kjell.zencompanion.ui.browser

import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceResponse
import de.kjell.zencompanion.data.BlockCategory
import de.kjell.zencompanion.data.BlockResourceType
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.LinkCleaner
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
        // HTTPS-only may load the page shown as the original over https://.
        if (originalPage?.let { LinkCleaner.sameOrUpgraded(it, withoutFragment) } == false) originalPage = null
        pageUrl = withoutFragment
        pageHost = runCatching { Uri.parse(url).host }.getOrNull()
        val current = documents.incrementAndGet()
        blocked.clear()
        onBlockedCountChange(current, 0)
    }

    /** True when the request should get an empty response instead. */
    fun shouldBlock(
        url: Uri,
        isMainFrame: Boolean,
        headers: Map<String, String> = emptyMap(),
    ): Boolean {
        if (isMainFrame) {
            pageStarted(url.toString())
            return false
        }
        if (originalPage != null) return false
        val scheme = url.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return false
        val host = url.host ?: return false
        val document = documents.get()
        val urlString = url.toString()
        val resourceType = BlockResourceType.infer(urlString, headers)
        ContentBlocking.blockedCategory(host, pageHost, settings, resourceType, urlString) ?: return false
        // A request from the previous document is still blocked, not counted.
        if (document == documents.get() && blocked.add(urlString)) onBlockedCountChange(document, blocked.size)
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

    /** Procedural cosmetic rules and scriptlets for a frame, as JSON or empty string. */
    fun cosmeticRuntime(frameHost: String?): String {
        if (originalPage != null) return ""
        return ContentBlocking.cosmeticRuntime(frameHost, pageHost, settings)
    }
}

/** The page's element-hiding rules, asked by [COSMETIC_SCRIPT] per document. */
internal class CosmeticBridge(private val blocker: PageBlocker) {
    @JavascriptInterface
    fun css(host: String?): String = blocker.cosmeticCSS(host)

    @JavascriptInterface
    fun runtime(host: String?): String = blocker.cosmeticRuntime(host)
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
          // The lists are read now: a document that opened before them gets
          // its procedural rules and scriptlets late rather than never. Hooks
          // still catch later calls; script that already ran stays as it was.
          runRuntime();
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
        function runRuntime() {
          if (window.__taraRuntimeApplied) return;
          var raw = '';
          try { raw = ZenCosmetic.runtime(location.hostname || ''); } catch (e) { return; }
          // Empty: no rules for this frame. "loading": ask() calls again.
          if (!raw || raw === 'loading') return;
          var cfg = null;
          try { cfg = JSON.parse(raw); } catch (e) { return; }
          if (!cfg) return;
          Object.defineProperty(window, '__taraRuntimeApplied', { value: true });
          var S = cfg.s || [], P = cfg.p || [];
          function toVal(v) {
            if (v === 'true') return true; if (v === 'false') return false; if (v === 'null') return null;
            if (v === 'undefined' || v === '') return undefined; if (v === 'noopFunc') return function () {};
            if (v === 'trueFunc') return function () { return true; }; if (v === 'falseFunc') return function () { return false; };
            if (v === 'emptyObj') return {}; if (v === 'emptyArr') return [];
            if (v === "''" || v === '""') return '';
            var n = Number(v); return isNaN(n) ? v : n;
          }
          function setPath(root, path, desc) {
            var parts = path.split('.'), cur = root;
            for (var i = 0; i < parts.length - 1; i++) {
              var k = parts[i]; if (!cur || typeof cur !== 'object') return;
              if (!(k in cur)) cur[k] = {}; cur = cur[k];
            }
            if (cur && typeof cur === 'object') Object.defineProperty(cur, parts[parts.length - 1], desc);
          }
          function toRe(s) {
            if (!s) return null;
            if (s.length > 2 && s[0] === '/' && s[s.length - 1] === '/') { try { return new RegExp(s.slice(1, -1)); } catch (e) { return null; } }
            return s;
          }
          function matchStr(text, needle) {
            if (!needle) return true;
            return needle instanceof RegExp ? needle.test(text) : String(text).indexOf(needle) !== -1;
          }
          function pruneObj(obj, paths) {
            if (!obj || typeof obj !== 'object') return obj;
            for (var i = 0; i < paths.length; i++) {
              var parts = paths[i].split('.'), cur = obj;
              for (var j = 0; j < parts.length - 1 && cur && typeof cur === 'object'; j++) cur = cur[parts[j]];
              if (cur && typeof cur === 'object') delete cur[parts[parts.length - 1]];
            }
            return obj;
          }
          for (var i = 0; i < S.length; i++) {
            (function (r) {
            var n = r.n, a = r.a || [];
            try {
              if (n === 'set-constant' && a[0]) {
                var val = toVal(a[1] || '');
                setPath(window, a[0], { get: function () { return val; }, set: function () {}, configurable: true });
              } else if (n === 'abort-on-property-read' && a[0]) {
                var magic = 'tara_abort_' + Math.random();
                setPath(window, a[0], { get: function () { throw new ReferenceError(magic); }, set: function () {}, configurable: true });
              } else if (n === 'abort-on-property-write' && a[0]) {
                var magicW = 'tara_abort_' + Math.random();
                setPath(window, a[0], { get: function () { return undefined; }, set: function () { throw new ReferenceError(magicW); }, configurable: true });
              } else if (n === 'abort-current-inline-script' && a[0]) {
                var needle = toRe(a[1]);
                setPath(window, a[0], { get: function () {
                  var cs = document.currentScript;
                  if (cs && !cs.src && matchStr(cs.textContent || '', needle)) throw new ReferenceError('tara_acis');
                  return undefined;
                }, set: function () {}, configurable: true });
              } else if (n === 'no-settimeout-if' || n === 'no-setinterval-if') {
                var fnName = n === 'no-settimeout-if' ? 'setTimeout' : 'setInterval';
                var orig = window[fnName], nd = toRe(a[0]), dl = a[1] ? Number(a[1]) : null;
                window[fnName] = function (cb, ms) {
                  var s = typeof cb === 'function' ? cb.toString() : String(cb);
                  if (matchStr(s, nd) && (dl === null || Number(ms) === dl)) return 0;
                  return orig.apply(this, arguments);
                };
              } else if (n === 'json-prune' && a[0]) {
                var paths = a[0].split(/\s+/).filter(Boolean);
                var origParse = JSON.parse;
                JSON.parse = function () { return pruneObj(origParse.apply(this, arguments), paths); };
                if (window.Response && Response.prototype.json) {
                  var origJson = Response.prototype.json;
                  Response.prototype.json = function () { return origJson.apply(this, arguments).then(function (d) { return pruneObj(d, paths); }); };
                }
              } else if (n === 'nobab') {
                var noop = function () {};
                window.BlockAdBlock = window.FuckAdBlock = function () { this.on = this.onDetected = this.onNotDetected = this.check = this.setOption = noop; };
                window.blockAdBlock = window.fuckAdBlock = new window.BlockAdBlock();
              }
            } catch (e) {}
            })(S[i]);
          }
          var attrRules = S.filter(function (x) { return (x.n === 'remove-attr' || x.n === 'remove-class') && x.a && x.a[0]; });
          if (P.length || attrRules.length) {
            var compiled = P.map(function (r) { return { s: r.s, t: r.t ? toRe(r.t) : null, u: r.u || null, st: r.st || null }; });
            function applyAll() {
              for (var i = 0; i < compiled.length; i++) {
                var r = compiled[i], els;
                try { els = document.querySelectorAll(r.s); } catch (e) { continue; }
                for (var j = 0; j < els.length; j++) {
                  var el = els[j];
                  if (r.t && !matchStr(el.textContent || '', r.t)) continue;
                  var target = el;
                  if (r.u) {
                    var steps = parseInt(r.u, 10);
                    if (!isNaN(steps) && String(steps) === r.u) {
                      for (var k = 0; k < steps && target; k++) target = target.parentElement;
                    } else {
                      try { target = el.closest(r.u); } catch (e) { target = null; }
                    }
                  }
                  if (!target) continue;
                  if (r.st) { target.style.cssText += ';' + r.st; }
                  else { target.style.setProperty('display', 'none', 'important'); }
                }
              }
              for (var m = 0; m < attrRules.length; m++) {
                var ar = attrRules[m], names = ar.a[0].split('|'), sel = ar.a[1] || '*', nodes;
                try { nodes = document.querySelectorAll(sel); } catch (e) { continue; }
                for (var p = 0; p < nodes.length; p++) {
                  for (var q = 0; q < names.length; q++) {
                    if (ar.n === 'remove-attr') nodes[p].removeAttribute(names[q]);
                    else nodes[p].classList.remove(names[q]);
                  }
                }
              }
            }
            var timer = null;
            function schedule() { if (!timer) timer = setTimeout(function () { timer = null; applyAll(); }, 150); }
            if (document.readyState === 'loading') { document.addEventListener('DOMContentLoaded', applyAll, { once: true }); }
            else { applyAll(); }
            new MutationObserver(schedule).observe(document.documentElement || document, { childList: true, subtree: true });
          }
        }
        runRuntime();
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
