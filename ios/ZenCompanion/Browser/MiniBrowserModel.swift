import AVFoundation
import Foundation
import Observation
import SwiftUI
import WebKit

/// Page-tool rules for the bottom browser card.
///
/// Android port: copy these constants into `MiniBrowserViewModel` rather than
/// inventing new ones from the layout. Zoom is a fraction of 1.0 (1.0 = 100%),
/// held between 0.5 and 2.0; the menu's buttons step it along a 10 % ladder,
/// while a page always keeps the exact level it was given. Forward is visible
/// only when the page can go forward and the address field is not being
/// edited.
enum MiniBrowserTools {
    static let zoomMin = 0.5
    static let zoomMax = 2.0
    static let defaultZoom = 1.0

    /// A zoom inside the browser's limits, without snapping it to the menu's
    /// 10 % steps. The settings offer levels (85 %, 115 %, 175 %, ...) that
    /// are not on that grid and must render as themselves.
    static func plainZoom(_ value: Double) -> Double {
        let clamped = min(zoomMax, max(zoomMin, value))
        return (clamped * 100).rounded() / 100
    }

    static func zoomPercentLabel(_ value: Double) -> String {
        "\(Int((plainZoom(value) * 100).rounded()))%"
    }

    /// The next level on the menu's 10 % ladder in [direction], whatever the
    /// page sits on now. A settings level between two rungs (85 %, 115 %, ...)
    /// steps onto the next one (90 % / 80 %, 120 % / 110 %), so both buttons
    /// always move by the same rung. The ends clamp to the browser's limits.
    static func steppedZoom(_ value: Double, up: Bool) -> Double {
        let percent = Int((plainZoom(value) * 100).rounded())
        // Integer division floors, which is the rung below; the ones above and
        // below the value are the neighbouring multiples of ten.
        let rung = up ? (percent / 10 + 1) * 10 : ((percent - 1) / 10) * 10
        return plainZoom(Double(rung) / 100)
    }

    static func canZoomIn(_ value: Double) -> Bool {
        plainZoom(value) < zoomMax - 0.001
    }

    static func canZoomOut(_ value: Double) -> Bool {
        plainZoom(value) > zoomMin + 0.001
    }

}

/// The bottom bar's hide-on-scroll rule.
///
/// Only the reader's own scrolling may tuck the bar away. A back or forward
/// restore, a layout change, the chrome's own clearance or a page's script
/// moves the offset without a finger; none of those may hide the bar, they
/// only become the new baseline.
///
/// Android port: `barScrollStep` in `ui/screens/MiniBrowserWebView.kt`.
enum MiniBrowserBarScroll {
    /// What one offset change does to the bar.
    enum Decision: Equatable {
        case keep
        case show
        case hide
    }

    /// The decision for one offset change, with the downward travel to carry
    /// into the next event.
    static func decision(
        delta: CGFloat,
        scrollY: CGFloat,
        viewportHeight: CGFloat,
        contentHeight: CGFloat,
        downRun: CGFloat,
        isUserDriven: Bool
    ) -> (decision: Decision, downRun: CGFloat) {
        // A navigation's restored offset is not the reader scrolling.
        guard isUserDriven else { return (.keep, 0) }
        // A short page, or the very top of a long one, always keeps the bar.
        guard contentHeight - viewportHeight > 60, scrollY > 40 else { return (.show, 0) }
        if delta > 0.5 {
            let run = downRun + delta
            return (run > 24 && scrollY > 80 ? .hide : .keep, run)
        }
        if delta < -2 { return (.show, 0) }
        return (.keep, downRun)
    }

    /// Whether a scroll view's offset move comes from the reader: a drag, or
    /// the deceleration that follows one.
    static func isReaderScroll(isDragging: Bool, isDecelerating: Bool) -> Bool {
        isDragging || isDecelerating
    }
}

/// The pull-to-refresh spinner's contrast.
///
/// The spinner sits on the page, not on the app's chrome, so its tint follows
/// the page's own colour: a dark spinner on a light page, a light one on a
/// dark page. A page with no known colour gets a mid grey that reads on both
/// white and black.
///
/// Android port: `pullRefreshTint` in `ui/screens/MiniBrowserWebView.kt`.
enum MiniBrowserRefresh {
    /// The spinner's tint over a page of the given brightness; nil means the
    /// page has no colour the spinner could follow.
    static func spinnerTint(pageIsDark: Bool?) -> UIColor {
        switch pageIsDark {
        case .some(true): return UIColor(white: 0.92, alpha: 1)
        case .some(false): return UIColor(white: 0.22, alpha: 1)
        case .none: return UIColor(white: 0.55, alpha: 1)
        }
    }
}

/// The reader's "Page zoom" setting: the zoom a new page starts at, as a
/// percentage of the page's own size. A page keeps its zoom for its lifetime,
/// and its menu changes it for that page alone.
@MainActor
enum PageZoomSetting {
    /// The stored level as a zoom factor (1.0 = 100%). A missing or no longer
    /// offered level reads as 100%, the same as the settings sheet does.
    static func zoom(percent: Int) -> Double {
        SettingsModel.pageZoomLevels.contains(percent)
            ? Double(percent) / 100
            : MiniBrowserTools.defaultZoom
    }

    /// The zoom the stored setting asks for.
    static func stored(in preferences: PreferencesStoring) -> Double {
        guard let raw = preferences.string(PreferenceKeys.pageZoom, scope: .standard),
              let percent = Int(raw) else {
            return MiniBrowserTools.defaultZoom
        }
        return zoom(percent: percent)
    }
}

/// The reader's "Link previews" setting. On when nothing is stored, so both
/// a fresh install and an upgrade keep the long-press preview. The one reader
/// of the default: the settings sheet and the browser both start from here.
@MainActor
enum LinkPreviewsSetting {
    static func enabled(in preferences: PreferencesStoring) -> Bool {
        preferences.hasObject(PreferenceKeys.linkPreviews, scope: .standard)
            ? preferences.bool(PreferenceKeys.linkPreviews, scope: .standard)
            : true
    }
}

/// Page zoom of a loaded page.
///
/// A browser's page zoom reflows the page: the layout narrows, text wraps
/// earlier, and images scale with it, so nothing runs off the screen.
/// `WKWebView.pageZoom` alone does not: WebKit scales the rendered page and
/// keeps the layout width, so at 150% the right edge is cut and the page pans
/// sideways instead (Safari's own zoom avoids this with the private
/// `_viewScale`). The public way to the same result is the page's viewport:
/// laid out at `width / zoom` and zoomed back to the screen, the page wraps at
/// the zoomed size and still fits. At 100% the page keeps its own viewport.
/// Desktop mode ignores the viewport, so it keeps `pageZoom` for its scaling.
///
/// Android port: `PageZoomScript` in `ui/screens/MiniBrowserWebView.kt` still
/// applies a CSS root zoom, since Android's WebView has no reflowing page zoom.
enum PageZoomScript {
    /// A page's viewport for one zoom level: the width the page lays out at,
    /// and the scale that fills the screen back up.
    struct Viewport: Equatable {
        let layoutWidth: Int
        let scale: Double

        var content: String { "width=\(layoutWidth), initial-scale=\(scale)" }
    }

    /// Applies [zoom] (1.0 = 100%) to [webView]. Idempotent, so it is safe to
    /// ask again after every navigation.
    @MainActor
    static func apply(_ zoom: Double, to webView: WKWebView, desktop: Bool) {
        let value = MiniBrowserTools.plainZoom(zoom)
        let screenWidth = Int(webView.bounds.width.rounded())
        // Any apply makes every earlier one stale, however this one ends: a
        // reset, a new zoom, or a page woken with a fresh web view.
        let generation = nextApply(for: webView)
        if desktop {
            if abs(webView.pageZoom - value) > 0.001 { webView.pageZoom = value }
            webView.evaluateJavaScript(source(viewport: nil))
            return
        }
        if abs(webView.pageZoom - 1) > 0.001 { webView.pageZoom = 1 }
        let requested = viewport(zoom: value, screenWidth: screenWidth)
        // The page lays out at the zoomed width, then reports the width it
        // cannot go below: most mobile sites stop at 320 points. A page that
        // cannot fit the zoom is laid out at its own width and scaled to the
        // screen instead, so nothing runs off the right edge.
        webView.evaluateJavaScript(source(viewport: requested, reportWidth: true)) { width, _ in
            MainActor.assumeIsolated {
                // The reader may have zoomed or reset while the page laid
                // out: that answer is about a zoom the page no longer has.
                guard isCurrent(generation, of: webView) else { return }
                guard let asked = requested,
                      let pageWidth = (width as? NSNumber)?.intValue,
                      let fitted = fitted(requested: asked, pageWidth: pageWidth, screenWidth: screenWidth) else { return }
                webView.evaluateJavaScript(source(viewport: fitted))
            }
        }
    }

    /// The count of applies per web view, kept with the view itself so a page
    /// woken on a fresh view starts asking again from one.
    private final class ApplyGeneration {
        var count = 0
    }

    private static let generationKey = UnsafeMutablePointer<UInt8>.allocate(capacity: 1)

    @MainActor
    private static func generation(of webView: WKWebView) -> ApplyGeneration {
        if let held = objc_getAssociatedObject(webView, generationKey) as? ApplyGeneration {
            return held
        }
        let fresh = ApplyGeneration()
        objc_setAssociatedObject(webView, generationKey, fresh, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        return fresh
    }

    /// Marks a new apply on [webView] and returns it: only the newest one's
    /// width answer may change the page.
    @MainActor
    private static func nextApply(for webView: WKWebView) -> Int {
        let held = generation(of: webView)
        held.count += 1
        return held.count
    }

    /// Whether [generation] is still the newest apply on [webView].
    @MainActor
    private static func isCurrent(_ generation: Int, of webView: WKWebView) -> Bool {
        self.generation(of: webView).count == generation
    }

    /// The viewport a page lays out at for [zoom] on a screen of [screenWidth]
    /// points, or nil at 100%, where its own stands.
    static func viewport(zoom: Double, screenWidth: Int) -> Viewport? {
        guard abs(zoom - MiniBrowserTools.defaultZoom) > 0.001, screenWidth > 0 else { return nil }
        return viewport(layoutWidth: Int((Double(screenWidth) / zoom).rounded()), screenWidth: screenWidth)
    }

    /// The viewport for a page laid out [layoutWidth] points wide, scaled to
    /// fill [screenWidth].
    static func viewport(layoutWidth: Int, screenWidth: Int) -> Viewport? {
        guard layoutWidth > 0, screenWidth > 0 else { return nil }
        let scale = (Double(screenWidth) / Double(layoutWidth) * 1000).rounded() / 1000
        return Viewport(layoutWidth: layoutWidth, scale: scale)
    }

    /// The viewport a page that laid out [pageWidth] wide really needs, when
    /// that is wider than [requested] asked for: its own width, so nothing
    /// runs off the right edge. Never past the screen itself, so a single
    /// fixed-wide table cannot shrink the page below full size. Nil when the
    /// asked width already holds.
    ///
    /// Only a zoom that narrows the layout is fitted: its asked width is the
    /// narrower one, and a site that cannot go below 320 points gets laid out
    /// at that instead. Zoomed out, the asked width is already wider than the
    /// screen, and fitting a wide element there would lay the page out at the
    /// screen's width — undoing the zoom-out the reader asked for.
    static func fitted(requested: Viewport, pageWidth: Int, screenWidth: Int) -> Viewport? {
        guard requested.layoutWidth < screenWidth else { return nil }
        guard pageWidth > requested.layoutWidth + 1 else { return nil }
        guard let fitted = viewport(layoutWidth: min(pageWidth, screenWidth), screenWidth: screenWidth),
              fitted != requested else { return nil }
        return fitted
    }

    /// The script that gives the document [viewport], remembering the page's
    /// own so 100% puts it back exactly. With [reportWidth] it answers the
    /// document's own width, laid out at that viewport.
    static func source(viewport: Viewport?, reportWidth: Bool = false) -> String {
        let content = viewport.map { "'\($0.content)'" } ?? "null"
        // ES5 only: the script runs in whatever WebKit the phone has.
        return """
        (function () {
          // Only the top document: a frame is laid out with its parent.
          try {
            if (window.self !== window.top) return null;
          } catch (e) {
            return null;
          }
          var content = \(content);
          var meta = document.querySelector('meta[name="viewport"]');
          if (content === null) {
            if (!meta || !meta.hasAttribute('data-zs-zoom')) return null;
            var original = meta.getAttribute('data-zs-original');
            if (original) meta.setAttribute('content', original);
            else meta.parentNode.removeChild(meta);
            meta.removeAttribute('data-zs-original');
            meta.removeAttribute('data-zs-zoom');
            return null;
          }
          if (!meta) {
            meta = document.createElement('meta');
            meta.setAttribute('name', 'viewport');
            (document.head || document.documentElement).appendChild(meta);
          } else if (!meta.hasAttribute('data-zs-zoom')) {
            meta.setAttribute('data-zs-original', meta.getAttribute('content') || '');
          }
          meta.setAttribute('data-zs-zoom', '1');
          meta.setAttribute('content', content);
          // Reading the width here lays the document out, so the answer is
          // the width it settles on rather than the one before the change.
          return \(reportWidth ? "document.documentElement.scrollWidth" : "null");
        })()
        """
    }
}

/// One block of extracted article text, in document order.
struct ReaderBlock: Equatable, Identifiable {
    let id: Int
    /// Lowercase source tag: "h1"…"h6", "p", "li", "blockquote", "pre".
    let kind: String
    let text: String
}

/// A page lifted into a plain reading view.
struct ReaderArticle: Equatable {
    let title: String
    let site: String
    let byline: String
    let blocks: [ReaderBlock]
}

/// Finds the article on a page and returns it as text. The script runs inside
/// the page, so it stays self-contained and ES5-only: WKWebView here and
/// Android's WebView evaluate the same source.
enum ReaderExtractor {
    static let script = #"""
    (function () {
      var BLOCK_SELECTOR = 'h1,h2,h3,h4,h5,h6,p,li,blockquote,pre';
      var NOISE = { NAV: 1, ASIDE: 1, FOOTER: 1, HEADER: 1, FORM: 1, BUTTON: 1, DIALOG: 1 };
      // ARIA landmarks that are chrome around an article, not the article.
      var NOISE_ROLES = { banner: 1, complementary: 1, navigation: 1, contentinfo: 1, search: 1, menu: 1, menubar: 1, dialog: 1, alertdialog: 1 };
      // Chrome headings that survive the noise filter but say nothing in a reader.
      var JUNK_HEADINGS = { contents: 1, 'table of contents': 1, 'inhaltsverzeichnis': 1, inhalt: 1, menu: 1, navigation: 1 };

      function textOf(el) {
        if (!el) return '';
        var raw = el.innerText;
        if (raw === undefined || raw === null) raw = el.textContent || '';
        return String(raw).replace(/\s+/g, ' ').trim();
      }

      function isVisible(el) {
        try {
          var s = window.getComputedStyle(el);
          if (!s) return true;
          if (s.display === 'none' || s.visibility === 'hidden') return false;
          if (parseFloat(s.opacity) === 0) return false;
        } catch (e) {}
        return true;
      }

      function role(el) {
        var explicit = el.getAttribute && el.getAttribute('role');
        return explicit ? String(explicit).toLowerCase() : '';
      }

      // Cookie walls, donation banners and newsletter pop-ups paint over the
      // article, and their text often outscores the real one. Everything
      // pinned to the viewport is chrome, never the story. Memoised per run:
      // thousands of candidates share the same ancestors, and
      // getComputedStyle is the expensive part of this pass.
      var overlayMemo = new Map();
      function isOverlay(el) {
        if (overlayMemo.has(el)) return overlayMemo.get(el);
        var pinned = false;
        try {
          var s = window.getComputedStyle(el);
          if (s && (s.position === 'fixed' || s.position === 'sticky')) pinned = true;
        } catch (e) {}
        if (!pinned && el !== document.body && el.parentElement) pinned = isOverlay(el.parentElement);
        overlayMemo.set(el, pinned);
        return pinned;
      }

      // Landmarks and overlays that are not the article: walking up from a
      // block (or a candidate container) tells us whether it belongs to one.
      function inNoiseChrome(el, stopAt) {
        var node = el;
        while (node && node !== stopAt) {
          if (NOISE_ROLES[role(node)]) return true;
          if (node.getAttribute && node.getAttribute('aria-hidden') === 'true') return true;
          node = node.parentElement;
        }
        return false;
      }

      function linkShare(el) {
        var total = textOf(el).length;
        if (total === 0) return 1;
        var links = el.querySelectorAll('a');
        var len = 0;
        for (var i = 0; i < links.length; i++) len += textOf(links[i]).length;
        return len / total;
      }

      function meta(selector) {
        var el = document.querySelector(selector);
        if (!el) return '';
        var value = el.content !== undefined && el.content !== null ? el.content : textOf(el);
        return String(value).replace(/\s+/g, ' ').trim();
      }

      var candidates = document.querySelectorAll('article, main, [role="main"], section, div, td');
      function collect(skipChrome) {
        var scored = [];
        for (var i = 0; i < candidates.length; i++) {
          var el = candidates[i];
          if (!isVisible(el)) continue;
          if (skipChrome && (isOverlay(el) || inNoiseChrome(el, document.body))) continue;
          var length = textOf(el).length;
          if (length < 300) continue;
          var share = linkShare(el);
          if (share > 0.6 && length < 2000) continue;
          scored.push({ el: el, length: length, score: length - 1.2 * length * share + 30 * el.querySelectorAll('p').length });
        }
        return scored;
      }

      // Overlay filtering is the usual answer, but a site that pins its whole
      // layout (an app shell) would then have no candidates at all: fall back
      // to the unfiltered scan rather than declaring the page unreadable.
      var scored = collect(true);
      if (scored.length === 0) scored = collect(false);
      if (scored.length === 0) return null;

      var longest = 0;
      for (var l = 0; l < scored.length; l++) {
        if (scored[l].length > longest) longest = scored[l].length;
      }

      var winner = scored[0];
      for (var s = 1; s < scored.length; s++) {
        if (scored[s].score > winner.score) winner = scored[s];
      }

      // The whole page usually wins on raw text. Prefer the most nested
      // container that still holds nearly all of it, so the article body wins
      // over the shell around it.
      var chosen = winner.el;
      var deepest = -1;
      for (var c = 0; c < scored.length; c++) {
        if (scored[c].length < longest * 0.85) continue;
        var depth = 0;
        var node = scored[c].el;
        while (node) { depth++; node = node.parentElement; }
        if (depth > deepest) { deepest = depth; chosen = scored[c].el; }
      }

      function insideNoise(el) {
        var p = el.parentElement;
        while (p && p !== chosen) {
          if (NOISE[(p.tagName || '').toUpperCase()]) return true;
          if (NOISE_ROLES[role(p)]) return true;
          if (p.getAttribute && p.getAttribute('aria-hidden') === 'true') return true;
          p = p.parentElement;
        }
        return false;
      }

      function insideBlock(el) {
        var p = el.parentElement;
        while (p && p !== chosen) {
          var tag = (p.tagName || '').toLowerCase();
          if (tag === 'li' || tag === 'blockquote' || tag === 'pre' || tag === 'figcaption') return true;
          p = p.parentElement;
        }
        return false;
      }

      var blocks = [];
      var nodes = chosen.querySelectorAll(BLOCK_SELECTOR);
      for (var b = 0; b < nodes.length; b++) {
        var node = nodes[b];
        if (!isVisible(node)) continue;
        if (insideNoise(node) || insideBlock(node)) continue;
        var text = textOf(node);
        if (text.length < 2) continue;
        if (linkShare(node) > 0.7) continue;
        var tag = node.tagName.toLowerCase();
        if (tag === 'h1' || tag === 'h2' || tag === 'h3') {
          if (JUNK_HEADINGS[text.toLowerCase()]) continue;
        }
        blocks.push({ kind: tag, text: text });
      }

      var merged = [];
      for (var m = 0; m < blocks.length; m++) {
        var previous = merged[merged.length - 1];
        if (previous && previous.text === blocks[m].text) continue;
        merged.push(blocks[m]);
      }
      if (merged.length === 0) return null;

      var title = meta('meta[property="og:title"]') || meta('meta[name="twitter:title"]');
      if (!title) {
        var heading = document.querySelector('h1');
        title = heading ? textOf(heading) : '';
      }
      if (!title) title = String(document.title || '').trim();

      var byline = meta('meta[name="author"]') || meta('meta[property="article:author"]');
      if (!byline) {
        var author = document.querySelector('[rel="author"], .author, .byline');
        if (author) byline = textOf(author).slice(0, 80);
      }

      var site = meta('meta[property="og:site_name"]') || location.hostname.replace(/^www\./, '');

      return { title: title, site: site, byline: byline, blocks: merged };
    })()
    """#

    /// The script wrapped so the page hands back one JSON string.
    static var jsonScript: String { "JSON.stringify(\(script))" }

    /// Parses the page's payload. Nil means the page has no article to lift.
    static func article(from payload: String?) -> ReaderArticle? {
        guard let payload, let data = payload.data(using: .utf8),
              let raw = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        let entries = raw["blocks"] as? [[String: Any]] ?? []
        let blocks = entries.enumerated().compactMap { index, entry -> ReaderBlock? in
            guard let text = entry["text"] as? String, !text.isEmpty else { return nil }
            return ReaderBlock(id: index, kind: (entry["kind"] as? String) ?? "p", text: text)
        }
        guard !blocks.isEmpty else { return nil }
        return ReaderArticle(
            title: (raw["title"] as? String) ?? "",
            site: (raw["site"] as? String) ?? "",
            byline: (raw["byline"] as? String) ?? "",
            blocks: blocks
        )
    }
}

/// One row of the address field's list: a page from the history, a phrase
/// the engine suggests, or the one row the field always has — what the typed
/// text itself would do.
struct AddressSuggestion: Identifiable, Equatable {
    /// The page the row opens, or nil for a search phrase.
    let visit: BrowserVisit?
    /// What the row prints: the page's name, or the phrase itself.
    let text: String
    /// The text the row puts in the field and submits, for the row that acts on
    /// what was typed ("Go to example.com"). Nil for the rows that name a page
    /// or a phrase.
    var submit: String? = nil
    /// The glyph before the text. Nil draws the page's favicon, or a magnifier
    /// for a phrase.
    var symbol: String? = nil

    var id: String {
        if let visit { return "history:\(visit.url)" }
        if let submit { return "action:\(submit)" }
        return "search:\(text)"
    }

    static func page(_ visit: BrowserVisit) -> AddressSuggestion {
        AddressSuggestion(visit: visit, text: visit.title.isEmpty ? visit.host : visit.title)
    }

    static func phrase(_ text: String) -> AddressSuggestion {
        AddressSuggestion(visit: nil, text: text)
    }

    /// What the typed text opens: an address, shown by its host, or the phrase
    /// searched for. The one row that has to be there: an address is never sent
    /// to the engine and a fresh install has no history, so without it the
    /// field opened onto nothing at all.
    static func typed(_ text: String, isAddress: Bool) -> AddressSuggestion {
        if isAddress {
            let host = URL(string: text)?.host ?? text
            return AddressSuggestion(
                visit: nil,
                text: String(localized: "browser.go_to \(host)"),
                submit: text,
                symbol: "arrow.right"
            )
        }
        return AddressSuggestion(
            visit: nil,
            text: String(localized: "browser.error.search_for \(text)"),
            submit: text,
            symbol: "magnifyingglass"
        )
    }
}

/// A short notice with one action, drawn above the bottom chrome: the page
/// did something on its own, and the reader can still go there after all.
/// Generic on purpose: any feature can hand the browser model one of these.
struct BrowserActionNotice: Identifiable {
    let id = UUID()
    let message: String
    let actionTitle: String
    let action: () -> Void
}

/// State owner for the mini-browser: web-view progress/URL state fed by KVO,
/// the address field text, URL/search resolution and the pin-save banner state
/// machine. Replaces the former `MiniBrowserState` + view state in
/// `MiniBrowserView`.
@MainActor
@Observable
final class MiniBrowserModel {
    // MARK: Web-view state (updated by `MiniBrowserRepresentable`'s KVO)
    var currentURL: URL?
    var pageTitle: String = ""
    var isLoading: Bool = false
    var estimatedProgress: Double = 0.0
    var canGoBack: Bool = false
    var canGoForward: Bool = false
    var themeColor: Color?

    /// Expanded page menu on the bottom card.
    var menuExpanded = false
    /// The system find bar is up. It brings its own field and buttons, so the
    /// browser's bar and dock step aside until it is gone.
    private(set) var findBarShown = false
    /// Reading view: the article lifted out of the page, or nil for the page
    /// itself. The script below finds it; a page without an article returns nil.
    private(set) var readerArticle: ReaderArticle?
    /// A reader extraction is in flight (the row shows a spinner).
    private(set) var readerLoading = false
    /// Bumped when the reader closes or the page moves on, so an answer for a
    /// page the reader has left cannot open it.
    @ObservationIgnored private var readerRequest = 0
    /// The page scrolled down far enough to tuck the bottom bar away. Fed by
    /// the web view; the view ANDs it with the states that must keep the bar
    /// (editing the address, an open menu, a live toast).
    private(set) var scrollHidesBar = false
    /// The page's own request for the desktop site. A new page starts from the
    /// setting; changing it here never reaches another page.
    var requestsDesktopSite = false
    /// 1.0 is 100%. Always inside `MiniBrowserTools` limits.
    private(set) var pageZoom: Double = MiniBrowserTools.defaultZoom

    /// The web view and zoom last set on it, so repeated view updates do not
    /// set the same zoom again.
    @ObservationIgnored private weak var zoomedWebView: WKWebView?
    @ObservationIgnored private var appliedPageZoom: Double?
    /// The width the zoom was last laid out against. Rotating the phone or
    /// resizing the window lays the page out anew, so the zoom goes on again
    /// for the new width.
    @ObservationIgnored private var appliedZoomWidth: CGFloat?

    /// A private page's own website data, which no other page sees; nil for
    /// a normal page. A private page leaves no history. Chosen while the page
    /// is still new, before anything has loaded in it; it stays like any other.
    private(set) var privateDataID: UUID?
    var isPrivate: Bool { privateDataID != nil }
    /// What the private tab lock opens: this page alone, even when a popup
    /// shares its opener's website data.
    var privateLockID: UUID? { isPrivate ? lockKey : nil }
    private let lockKey = UUID()

    /// A preview card's model, not a page yet: it leaves no history while it
    /// is only being looked at. Becomes false when the preview opens as a page,
    /// which records that visit once then.
    @ObservationIgnored var isPreview = false

    /// The page's live web view; nil while the page sleeps. Owned here, not by
    /// the view, so the page survives being off screen.
    var webView: WKWebView?
    /// Keeps the delegates alive with the web view.
    @ObservationIgnored private var driver: MiniBrowserWebDriver?
    /// The open pages this page belongs to; nil outside the browser.
    @ObservationIgnored weak var host: MiniBrowserPageHost?

    // MARK: Address field
    var addressText: String = ""
    /// Suggestions for the text being typed. Empty hides the list.
    var suggestions: [String] = []
    /// Pages from the history for the same text, above the suggestions.
    var historySuggestions: [BrowserVisit] = []
    /// What the panel draws, as one ordered array: the history matches first,
    /// then the engine's phrases the history does not already name. Worked out
    /// from both parts every time it is read, so an answer that arrives late
    /// can only add rows: it can never take the pages on screen away.
    var suggestionRows: [AddressSuggestion] {
        let rows = historySuggestions.map(AddressSuggestion.page)
        // The history row already prints the page's name and address, so a
        // phrase that repeats either one is the same row twice.
        var named = Set(historySuggestions.flatMap {
            [$0.title.lowercased(), $0.displayAddress.lowercased()]
        })
        let unseen = suggestions.filter { named.insert($0.lowercased()).inserted }
        let listed = rows + SearchSuggestions.fitting(unseen, beside: rows.count).map(AddressSuggestion.phrase)
        guard listed.isEmpty, let typedRow else { return listed }
        return [typedRow]
    }

    /// The row that says what the text in the field would do. Only when nothing
    /// else is offered: a typed address never goes to the engine, and a fresh
    /// install has no history, so the sheet would otherwise hold no rows at all.
    private var typedRow: AddressSuggestion? {
        let text = addressText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return nil }
        return .typed(text, isAddress: BrowserInput.typedURL(text) != nil)
    }

    /// Set while a suggestion was just chosen or the field was submitted, so
    /// the text change that follows does not send another suggest request.
    @ObservationIgnored private var suggestionsSuspended = false
    @ObservationIgnored private var suggestionTask: Task<Void, Never>?
    @ObservationIgnored private var suggestionGeneration = 0

    // MARK: Error panel
    /// Set while a panel covers the web view because the page couldn't load.
    private(set) var pageError: BrowserPageError?
    /// The address that failed. The address bar, Safari and the panel's
    /// buttons act on it rather than on the page underneath.
    private(set) var failedURL: URL?
    /// The document on screen came in under the reader's certificate
    /// exception: its connection is not secure, whatever its address says.
    /// Read from the certificate the committed page actually has, and replaced
    /// by the next document's own answer.
    private(set) var loadedUnderCertificateException = false

    /// The leaf certificate each host last presented to a server-trust
    /// challenge, as its SHA-256 fingerprint. The reader's answer names that
    /// certificate, so accepting the insecure page stores this one. In memory
    /// only, like the page it belongs to.
    @ObservationIgnored private var presentedCertificateFingerprints: [String: String] = [:]

    // MARK: Pin banner
    var showPinBanner = false
    var pinnedDestination = PinDestination(spaceId: "")
    var hasPendingPinSave = false
    /// The page the user pinned, captured when the banner opened, so a later
    /// navigation can't swap in another page before the save commits.
    private var pendingPin: (url: URL, title: String)?
    /// The address saved from this page, which does not stay as an open page too.
    private(set) var pinnedURL: URL?
    /// `canGoBack` starts over with the next web view; a sleeping page still
    /// remembers having been browsed.
    private(set) var sleptWithBackHistory = false
    /// How the pending save will be written (pinned vs normal). Captured when
    /// the banner is triggered and kept honest against the capability.
    private(set) var pinSaveKind: SaveKind = .pinned
    /// Short-lived message for a refusal or a dead end (no spaces to pin to,
    /// no article to read). Rendered in the same bottom toast as the banner.
    var pinNotice: String?
    /// The page's open questions, oldest first. The view shows the first.
    private(set) var dialogs: [BrowserDialog] = []

    /// A locked private page asks nothing: its questions are answered as
    /// dismissed, the way a page going to sleep answers them.
    func dropDialogs() {
        dialogs = []
    }

    /// A locked private page shows nothing of itself: the find bar goes,
    /// and with it the hidden dock comes back.
    func endFindOnPage() {
        guard findBarShown else { return }
        webView?.findInteraction?.dismissFindNavigator()
        findBarShown = false
        translation.findInPageClosed()
    }
    /// SF Symbol shown with `pinNotice`.
    private(set) var pinNoticeSymbol = "pin.slash.fill"
    /// A notice with a button, for something the page tried on its own.
    var actionNotice: BrowserActionNotice?
    /// The link the press on this page is still looking at: a card over it, or
    /// the link loaded in place inside a preview. Its lift must not follow the
    /// link again, however long the finger stays down.
    @ObservationIgnored var peekingLink: URL?

    // MARK: Bookmarks
    /// The page is in an effective bookmark source: the Save tile reads filled.
    private(set) var isBookmarked = false
    /// A bookmark write is running: the Save tile's bookmark row stays quiet.
    private(set) var bookmarkBusy = false
    /// The bookmark sources switched on and usable, Custom first.
    private(set) var bookmarkSources: [BookmarksSource] = []
    /// Where the page is saved (the first source holding it).
    private(set) var bookmarkDestination: BookmarkDestination?
    /// The sources' folders for the bookmark sheet.
    private(set) var bookmarkTrees: [BookmarksSource: [BookmarkNode]] = [:]

    // MARK: Page translation
    /// This page's translation, on the device. Nothing it keeps leaves memory:
    /// a private page translates like any other and writes nothing down.
    let translation: PageTranslator
    /// The page side of the translation, fed the live web view.
    @ObservationIgnored private let translationScript: PageTranslationScriptRunner

    // MARK: Content blocking
    /// Ads and trackers blocked on the current page (close, not exact, on iOS).
    private(set) var blockedCount = 0
    /// The page was reloaded once with nothing blocked.
    private(set) var showingOriginal = false
    /// The site's own blocking switches, as a page inside the open menu.
    var menuSiteSettings = false
    @ObservationIgnored private var originalPage: URL?
    @ObservationIgnored private var countedResources = Set<String>()
    /// Reported addresses looked at for this document, counted or not.
    @ObservationIgnored private var checkedResources = 0
    @ObservationIgnored private var appliedBlocking: BlockingConfiguration?
    /// Whether the scripts on the web view include the desktop viewport.
    @ObservationIgnored private var appliedDesktopViewport = false
    /// The force-dark script on the web view, by whether it darkens; nil
    /// while the setting is off.
    @ObservationIgnored private var appliedForceDark: Bool?
    @ObservationIgnored let blocker: ContentBlocker

    /// Scroll offset captured when the reader asked for a reload.
    @ObservationIgnored private var reloadScrollY: CGFloat?
    @ObservationIgnored private var pinBannerDismissTask: Task<Void, Never>?
    @ObservationIgnored private var pinNoticeDismissTask: Task<Void, Never>?
    @ObservationIgnored private var actionNoticeDismissTask: Task<Void, Never>?
    @ObservationIgnored private(set) var pinSaveTask: Task<Void, Never>?

    private(set) var initialURL: URL?
    private let pinWriter: PinWriting
    private let urlOpener: URLOpening
    private let searchEngine: SearchEngineProviding
    private let haptics: HapticsPlaying
    private let preferences: PreferencesStoring
    /// Whether this account can write normal tabs at all. Without it the save
    /// row offers pinned only, like the share sheet.
    var allowsNormalTabs: Bool
    /// Whether saving into a space is offered at all. Signed out there is no
    /// space to save to, so the pin control and every pin path stay off.
    var canSave = true {
        didSet {
            // A pin tapped before the account went is never written for the next one.
            if !canSave {
                hasPendingPinSave = false
                pendingPin = nil
            }
        }
    }
    private let suggestionClient: SearchSuggestionFetching
    /// The phone's answers, or this private page's own.
    private(set) var sitePermissions: SitePermissionStore
    @ObservationIgnored private let savedSitePermissions: SitePermissionStore
    /// The site's own answer for translation, in memory on a private page.
    private(set) var siteTranslationRules: SiteTranslationRules
    @ObservationIgnored private let savedSiteTranslationRules: SiteTranslationRules
    /// This document was already looked at for automatic translation: once is
    /// enough, a new commit asks again.
    @ObservationIgnored private var checkedAutoTranslation = false
    /// Numbers committed documents. A task scheduled for one document checks
    /// this before it acts, so a newer document's own rule decides for itself
    /// instead of inheriting the old document's request.
    @ObservationIgnored private var documentGeneration = 0
    private let history: BrowserHistoryStore
    /// The address last put in the history.
    @ObservationIgnored private var lastRecordedVisit: String?
    private let suggestionDebounce: Duration
    /// The active bookmark source, read through a seam so tests stay off disk.
    private let bookmarks: BrowserBookmarksProviding
    /// Holds the bookmarks-change observer, so it is removed with the model
    /// without touching actor state from `deinit`.
    private final class BookmarkChangeObserver {
        var token: NSObjectProtocol?
        deinit {
            if let token { NotificationCenter.default.removeObserver(token) }
        }
    }
    @ObservationIgnored private let bookmarkChangeObserver = BookmarkChangeObserver()

    init(
        initialURL: URL?,
        pinWriter: PinWriting = AppServices.pinWriter,
        urlOpener: URLOpening = AppServices.urlOpener,
        searchEngine: SearchEngineProviding = AppServices.searchEngine,
        haptics: HapticsPlaying = AppServices.haptics,
        preferences: PreferencesStoring = AppServices.preferences,
        bookmarks: BrowserBookmarksProviding = LiveBrowserBookmarks(),
        allowsNormalTabs: Bool = false,
        suggestionClient: SearchSuggestionFetching = LiveSearchSuggestionClient(),
        suggestionDebounce: Duration = SearchSuggestions.debounce,
        blocker: ContentBlocker = .shared,
        sitePermissions: SitePermissionStore = .shared,
        siteTranslationRules: SiteTranslationRules = SiteTranslationRuleStore.shared,
        history: BrowserHistoryStore = .shared,
        /// The tests hand a translator in; the app builds one on the page's
        /// own script, so the browser and the translator share the web view.
        translation: PageTranslator? = nil
    ) {
        let translationScript = PageTranslationScriptRunner()
        self.translationScript = translationScript
        self.history = history
        self.initialURL = initialURL
        self.sitePermissions = sitePermissions
        savedSitePermissions = sitePermissions
        self.siteTranslationRules = siteTranslationRules
        savedSiteTranslationRules = siteTranslationRules
        self.blocker = blocker
        self.pinWriter = pinWriter
        self.urlOpener = urlOpener
        self.searchEngine = searchEngine
        self.haptics = haptics
        self.preferences = preferences
        self.bookmarks = bookmarks
        self.allowsNormalTabs = allowsNormalTabs
        self.suggestionClient = suggestionClient
        self.suggestionDebounce = suggestionDebounce
        self.translation = translation ?? PageTranslator(script: translationScript, preferences: preferences)
        // The tab remembers the site it translated, private page or not: the
        // memory is in memory only, and goes with the tab.
        self.translation.host = { [weak self] in self?.translationScript.site }
        if translation == nil {
            // The site's cache is shared by every normal page. A private page
            // names no site, so what it reads never reaches that cache; the
            // page can turn private after it opened, so this is asked each time.
            self.translation.site = { [weak self] in
                guard let self, !self.isPrivate else { return nil }
                return self.translationScript.site
            }
        }
        // A page that stays in its own language says why, in the browser's toast.
        self.translation.onFailure = { [weak self] failure, language in
            self?.showTranslationFailure(failure, language: language)
        }
        // The settings decide where a new page starts. The page menu still
        // changes either for this page alone.
        pageZoom = PageZoomSetting.stored(in: preferences)
        requestsDesktopSite = preferences.bool(PreferenceKeys.requestDesktopSite, scope: .standard)
        // A bookmark written anywhere in the app (the menu, the share
        // extension's own process excepted) lands in the open menu too.
        bookmarkChangeObserver.token = NotificationCenter.default.addObserver(
            forName: .bookmarksDidChange,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in self?.refreshBookmarkState() }
        }
    }

    /// The persisted "save shared tabs as" choice. AppGroup first, standard
    /// fallback; unknown values mean `.pinned`.
    var saveKind: SaveKind { Self.storedSaveKind(preferences) }

    /// Same read for callers without a browser, such as the home list.
    static func storedSaveKind(_ preferences: PreferencesStoring) -> SaveKind {
        let key = PreferenceKeys.saveKind
        if let raw = preferences.string(key, scope: .appGroup), let value = SaveKind(rawValue: raw) {
            return value
        }
        if let raw = preferences.string(key, scope: .standard), let value = SaveKind(rawValue: raw) {
            return value
        }
        return .pinned
    }

    /// A new tab opens with the search field focused instead of loading a page.
    var opensWithSearch: Bool { initialURL == nil && currentURL == nil && failedURL == nil }

    /// The page's own address, leaving out what the address field holds. Nil
    /// for a new page nothing has loaded in yet.
    var pageURL: URL? { currentURL ?? initialURL }

    // MARK: - URL resolution

    /// Precedence: live page URL → the web view's URL → the initial URL →
    /// whatever the address field currently resolves to.
    var effectiveURL: URL? {
        if pageError != nil, let failedURL {
            return failedURL
        }
        if let current = currentURL {
            return current
        }
        if let webURL = webView?.url {
            return webURL
        }
        if let initialURL {
            return initialURL
        }
        return BrowserInput.resolve(addressText, engine: searchEngine.current)
    }

    /// Host shown in the address field and under the page title. Empty when
    /// nothing is loaded.
    var pageHost: String {
        guard let url = effectiveURL else { return "" }
        return BrowserInput.displayText(for: url)
    }

    var canZoomIn: Bool { MiniBrowserTools.canZoomIn(pageZoom) }
    var canZoomOut: Bool { MiniBrowserTools.canZoomOut(pageZoom) }
    /// The percent readout doubles as "back to 100%" once the page is zoomed.
    var canResetZoom: Bool { abs(pageZoom - MiniBrowserTools.defaultZoom) > 0.001 }

    // MARK: - Loading

    func loadInitial() {
        if let initialURL {
            load(url: initialURL)
            addressText = BrowserInput.displayText(for: initialURL)
        }
    }

    // MARK: - Web view lifecycle

    /// Takes on a new web view. The page's own settings go on it first.
    func adopt(_ webView: WKWebView, driver: MiniBrowserWebDriver) {
        self.webView = webView
        self.driver = driver
        translationScript.webView = webView
        applyWebpagePreferences()
        applyForceDarkStyle()
        // A woken page brings its colour along: the new control starts on it.
        updateRefreshTint()
    }

    /// Turns a new page private or back. Its web view belongs to the other
    /// kind of website data, so a fresh one takes its place.
    func setPrivate(_ on: Bool) {
        guard isPrivate != on, opensWithSearch else { return }
        let previous = privateDataID
        makePrivate(on ? UUID() : nil)
        // Made private by the one holding the phone: it opens without Face ID.
        if let id = privateLockID { PrivateTabLock.shared.didOpenPrivately(id) }
        if webView != nil {
            sleep()
            wake()
        }
        // Nothing has loaded in it, and no popup of a new page can share it.
        if let previous { PrivateBrowsing.discard(previous) }
    }

    /// A page opened from a private one is private too, with data of its own.
    /// A popup shares its opener's: its sign-in is for that page.
    func inheritPrivacy(from opener: MiniBrowserModel?, sharingData: Bool) {
        guard let id = opener?.privateDataID else { return }
        makePrivate(sharingData ? id : UUID())
        if let own = privateLockID, let openerLock = opener?.privateLockID {
            PrivateTabLock.shared.didOpenPrivately(own, from: openerLock)
        }
    }

    /// A private page read back as the app starts, or made private now. Its
    /// answers to sites live in memory only, its own.
    func makePrivate(_ id: UUID?) {
        privateDataID = id
        sitePermissions = id == nil ? savedSitePermissions : SitePermissionStore.inMemory()
        siteTranslationRules = id == nil ? savedSiteTranslationRules : SiteTranslationRuleStore.inMemory()
    }

    /// Gives the page a web view again: from [history] when there is one, at
    /// its last address otherwise. Nothing happens to a page that is awake.
    /// [onScreen] says whether this is the tab in front: a page woken beside
    /// the one on screen is out of sight from its first document, so an
    /// automatic translation waits for the reader to look at it.
    func wake(history: Any? = nil, onScreen: Bool = true) {
        guard webView == nil else { return }
        // The appearance may have changed while the page slept.
        deviceIsDark = Self.deviceAppearanceIsDark
        // Set before the web view can finish loading: that is when its document
        // asks to be translated, and Apple's session belongs to the page in
        // front.
        translation.pageWillLoad(onScreen: onScreen)
        let view = MiniBrowserWebDriver.attach(to: self)
        // A restored page can start without asking the navigation delegate
        // first, so its lists and scripts go on before the state comes back.
        if let url = pageURL { prepareBlocking(for: url) }
        if let url = pageURL { addressText = BrowserInput.displayText(for: url) }
        // Every page's first navigation starts here, so the sign-in cookies of
        // the default store are back before its first request goes out: a
        // site answering a missing session cookie signs the reader out for
        // good. A private page has its own store and is never carried over.
        guard !isPrivate else {
            startLoading(view, history: history)
            return
        }
        let cookies = BrowserSessionCookies.shared
        guard !cookies.hasRestored else {
            startLoading(view, history: history)
            return
        }
        Task { @MainActor [weak self] in
            await cookies.restore()
            // A page put to sleep again in the meantime has its own web view
            // by now, and this one must not start loading after it.
            guard let self, self.webView === view else { return }
            // An address the reader submitted while waiting has already
            // started; the old page must not replace it.
            guard view.url == nil, !view.isLoading else { return }
            self.startLoading(view, history: history)
        }
    }

    /// The first navigation of a woken page: its saved history when there is
    /// one, its address otherwise.
    private func startLoading(_ view: WKWebView, history: Any?) {
        if let history {
            view.interactionState = history
        } else if let url = pageURL {
            load(url: url)
        }
    }

    /// Lets the web view go and returns its history, so `wake` can bring it
    /// back. The title, address and page settings stay on the model.
    @discardableResult
    func sleep() -> Any? {
        guard let webView else { return nil }
        let history = webView.interactionState
        webView.stopLoading()
        webView.configuration.userContentController.removeAllScriptMessageHandlers()
        webView.removeFromSuperview()
        self.webView = nil
        driver = nil
        translationScript.webView = nil
        resetTranslationDocument()
        // The next web view starts without the lists and without the zoom.
        appliedBlocking = nil
        appliedForceDark = nil
        zoomedWebView = nil
        appliedPageZoom = nil
        appliedZoomWidth = nil
        reloadScrollY = nil
        isLoading = false
        estimatedProgress = 0
        // The questions went with the page; dropping them answers WebKit.
        dialogs = []
        findBarShown = false
        translation.findInPageClosed()
        sleptWithBackHistory = canGoBack
        canGoBack = false
        canGoForward = false
        return history
    }

    /// The page left the screen: its sound stops with it.
    func didLeaveScreen() {
        // Out of sight is out of translation too: Apple's session belongs to
        // the page the reader is looking at, so an automatic run waits to be
        // asked again when the tab comes back.
        translation.pageDidLeaveScreen()
        webView?.pauseAllMediaPlayback(completionHandler: nil)
        collapseMenu()
        setScrollHidesBar(false)
    }

    /// The peek this page raised with a long press is over: the press's
    /// release guard goes with it, so a later tap is never mistaken for it.
    func peekEnded() {
        driver?.peekEnded()
    }

    /// Brings a page back from the list with what was saved about it. The page
    /// keeps the zoom it was left at: the global Page zoom setting only starts
    /// a new page, never overrides one that already exists. The same holds for
    /// its desktop choice: the setting seeds new pages, and a page saved with
    /// one of its own keeps it.
    func restore(title: String, zoom: Double? = nil, desktop: Bool? = nil) {
        pageTitle = title
        if let zoom { pageZoom = MiniBrowserTools.plainZoom(zoom) }
        if let desktop { requestsDesktopSite = desktop }
    }

    /// For a page kept from an earlier run: coming back to it is not a visit.
    func markAddressAsVisited() {
        lastRecordedVisit = BrowserHistoryStore.address(of: pageURL)
    }

    func load(url: URL) {
        // A typed or synced mailto:/tel: is an explicit request to leave the
        // browser; the page navigation policy only lets taps through.
        guard BrowserNavigationPolicy.loadsInWebView(url) else {
            urlOpener.open(url)
            return
        }
        appLoadAt = CACurrentMediaTime()
        webView?.load(URLRequest(url: url))
    }

    /// When the app itself last sent the page somewhere (the address bar, a
    /// synced tab, an allowed redirect): never a redirect to block.
    @ObservationIgnored var appLoadAt: CFTimeInterval = 0

    /// A popup or redirect the page tried without a tap: a notice says so,
    /// with a button to go there after all.
    func showBlockedNavigation(to url: URL, popup: Bool) {
        let site = url.host.map { $0.hasPrefix("www.") ? String($0.dropFirst(4)) : $0 } ?? url.absoluteString
        let message = popup ? "Popup blocked · \(site)" : "Redirect blocked · \(site)"
        showActionNotice(BrowserActionNotice(message: message, actionTitle: "Open anyway") { [weak self] in
            guard let self else { return }
            if popup {
                self.host?.openInNewPage(url, from: self)
            } else {
                self.load(url: url)
            }
        })
    }

    /// "HTTPS-only mode" in Settings, read on every navigation.
    var httpsOnly: Bool {
        preferences.bool(PreferenceKeys.httpsOnly, scope: .standard)
    }

    /// Hosts the reader chose to open over HTTP, for as long as this page lives.
    @ObservationIgnored private var httpsExceptions: Set<String> = []

    /// The address HTTPS-only mode loaded in place of an `http://` one. A load
    /// that fails on it says the site has no HTTPS rather than that it is down.
    @ObservationIgnored private var upgradedLoad: URL?

    /// The `https://` address to load instead of `url`, or nil when the page
    /// loads as asked. Remembers the upgrade for `loadDidFail`.
    func httpsUpgrade(for url: URL) -> URL? {
        guard httpsOnly else {
            upgradedLoad = nil
            return nil
        }
        guard let secure = HTTPSOnly.upgrade(url, except: httpsExceptions) else { return nil }
        upgradedLoad = secure
        return secure
    }

    /// Tracking parameters, redirect links and AMP viewers taken off the
    /// main-frame loads of this page.
    @ObservationIgnored private var linkCleaner = LinkCleaner()

    /// The address to load in place of `url`: tracking parameters, redirect
    /// links and AMP viewers off. Nil to load it as it is.
    func cleanedLink(for url: URL) -> URL? {
        let allowed = linkCleaningAllowed(page: webView?.url)
        return linkCleaner.cleaned(url.absoluteString, allowed: allowed).flatMap { URL(string: $0) }
    }

    /// The cleaned link was blocked as a redirect, not loaded.
    func cleanedLinkBlocked() { linkCleaner.forget() }

    /// Link cleaning follows tracker blocking: off in Settings, for the page
    /// the reader is on, for a host the link leads to, or while the page shows
    /// without blocking, the link loads as it is.
    private func linkCleaningAllowed(page: URL?) -> (String?) -> Bool {
        let settings = blocker.settings
        let on = originalPage == nil && settings.isOn(.trackers, host: page?.host)
        return { host in on && settings.isOn(.trackers, host: host) }
    }

    /// The reader chose to open a site that has no HTTPS as it was typed: its
    /// host loads over HTTP from now on in this page.
    func continueOverHTTP() {
        guard pageError == .httpsUnavailable,
              let url = failedURL, let host = url.host, !host.isEmpty,
              let plain = HTTPSOnly.downgrade(url) else { return }
        httpsExceptions.insert(HTTPSOnly.exceptionKey(host))
        upgradedLoad = nil
        load(url: plain)
    }

    /// An app link the reader tapped, handed over after they agreed. [appName]
    /// is nil for a scheme this browser does not recognise.
    func confirmExternalOpen(_ url: URL, appName: String?) {
        let message = appName.map { "Open in \($0)?" } ?? "Open in app?"
        showActionNotice(BrowserActionNotice(message: message, actionTitle: "Open") { [weak self] in
            self?.openExternally(url)
        })
    }

    /// Offers the link to the app that owns its scheme. When nothing takes it
    /// the page stays where it is and the toast says why - silently doing
    /// nothing reads like a broken browser.
    func openExternally(_ url: URL) {
        ExternalBrowser.open(url) { [weak self] opened in
            guard !opened else { return }
            Task { @MainActor in
                self?.showNotice(String(localized: "browser.link_unavailable"))
            }
        }
    }

    /// Long press → "Open in App": only an app claiming the web address may
    /// take it, so a site whose app is not installed keeps its page. The
    /// notice then offers to load the link here instead.
    func openInApp(_ url: URL) {
        ExternalBrowser.openUniversalLink(url) { [weak self] opened in
            guard !opened else { return }
            Task { @MainActor in
                guard let self else { return }
                self.showActionNotice(BrowserActionNotice(
                    message: "No app opens this link",
                    actionTitle: "Open here"
                ) { [weak self] in
                    self?.load(url: url)
                })
            }
        }
    }

    /// Shows [notice] and takes it away again after a while, unless the reader
    /// acts on it or closes it first.
    func showActionNotice(_ notice: BrowserActionNotice, duration: TimeInterval = 6.0) {
        actionNoticeDismissTask?.cancel()
        withAnimation(.spring(response: 0.38, dampingFraction: 0.86)) {
            actionNotice = notice
        }
        actionNoticeDismissTask = Task {
            try? await Task.sleep(nanoseconds: UInt64(duration * 1_000_000_000))
            guard !Task.isCancelled else { return }
            dismissActionNotice()
        }
    }

    /// The reader tapped the notice's button: run it, notice first. Only the
    /// notice the reader saw runs; one a page put in its place meanwhile does not.
    func runActionNotice(_ shown: BrowserActionNotice) {
        guard let notice = actionNotice, notice.id == shown.id else { return }
        dismissActionNotice()
        notice.action()
    }

    func dismissActionNotice() {
        actionNoticeDismissTask?.cancel()
        actionNoticeDismissTask = nil
        guard actionNotice != nil else { return }
        withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) {
            actionNotice = nil
        }
    }

    func reload(fromTop: Bool = false) {
        // After a failed load the web view still holds the old page;
        // reloading means trying the failed address again.
        if pageError != nil {
            retryFailedLoad()
            return
        }
        // Keep the reader where they were. WebKit's own restore can land at
        // the end of a long document, and a page with an anchor (`#cite_note…`)
        // jumps to it, which reads as "reload throws me to the bottom". A pull
        // starts at the top, so it asks for the top: leaving nothing to
        // restore would let WebKit's own landing place win.
        reloadScrollY = fromTop ? topScrollY : webView?.scrollView.contentOffset.y
        webView?.reload()
    }

    /// The reload a long press offers: the page from the network, not from
    /// WebKit's cache, so a site that changed shows it. Same scroll handling
    /// as a plain reload; a failed load retries its address without the cache.
    func hardReload() {
        if pageError != nil {
            retryFailedLoad(ignoringCache: true)
            return
        }
        reloadScrollY = webView?.scrollView.contentOffset.y
        webView?.reloadFromOrigin()
    }

    /// The other reload a long press offers: the page once without this host's
    /// blocking. The bypass is the temporary one the menu used to offer — it
    /// lasts until the reader leaves the page, where `prepareBlocking` turns
    /// blocking back on, or until they change the site's switches.
    func reloadWithoutBlocking() {
        // Only a page that is showing can be reloaded without blocking: an
        // error panel keeps the web view on the page underneath, and a page
        // that failed has nothing to reload.
        guard pageError == nil, currentURL != nil else { return }
        originalPage = currentURL.map(Self.withoutFragment)
        showingOriginal = true
        reloadForBlocking()
    }

    /// Whether blocking is on for this page's host right now. Only then does
    /// "Reload without Blocking" have something to lift, so the reload menu
    /// only offers it then. A failed load has no page to reload.
    var offersReloadWithoutBlocking: Bool {
        guard !showingOriginal, pageError == nil, currentURL != nil,
              let host = blockingHost else { return false }
        return blocker.settings.isOn(.ads, host: host)
            || blocker.settings.isOn(.trackers, host: host)
    }

    /// The page's top edge in the scroll view's offset. A top inset moves it
    /// below zero, so a literal 0 is not the top.
    private var topScrollY: CGFloat? {
        guard let scrollView = webView?.scrollView else { return nil }
        return -scrollView.adjustedContentInset.top
    }

    /// Puts the page back where it was before the reload, once the new
    /// document has laid out. Nil unless a reload is in flight.
    func restoreScrollAfterReload() {
        guard let y = reloadScrollY, let scrollView = webView?.scrollView else { return }
        reloadScrollY = nil
        // Everything above the top edge is out of bounds; the bottom stays
        // where the content ends.
        let topY = -scrollView.adjustedContentInset.top
        let maxY = max(topY, scrollView.contentSize.height - scrollView.bounds.height)
        let target = min(max(topY, y), maxY)
        guard abs(scrollView.contentOffset.y - target) > 1 else { return }
        scrollView.setContentOffset(
            CGPoint(x: scrollView.contentOffset.x, y: target),
            animated: false
        )
    }

    // MARK: - Scroll handover

    /// Where a link preview was read to, waiting for this page to load the
    /// same link: the page then opens at that spot instead of at the top.
    /// A JSON anchor from `scrollAnchor()`.
    @ObservationIgnored var pendingScrollAnchor: String?
    /// The offset the handover set, so the late re-apply after the load can
    /// tell whether the reader has scrolled on since.
    @ObservationIgnored private var handedOverScrollY: CGFloat?

    /// The reader's spot in this page, kept so it survives a reflow at
    /// another width: the element at the top edge (by its path from the
    /// body) and how far into it, plus the share of the page as a fallback.
    /// Nil at the top: nothing to carry over.
    func scrollAnchor() async -> String? {
        guard let webView else { return nil }
        let result = try? await webView.evaluateJavaScript(Self.scrollAnchorScript)
        return result as? String
    }

    /// Scrolls to `pendingScrollAnchor`. `final` is the last try, once the
    /// page has finished; earlier tries keep the anchor for it. The final
    /// one stays away if the reader has scrolled since.
    func applyPendingScrollAnchor(final: Bool) async {
        guard let anchor = pendingScrollAnchor, let webView else { return }
        if final {
            pendingScrollAnchor = nil
            if let set = handedOverScrollY,
               abs(webView.scrollView.contentOffset.y - set) > 2 {
                handedOverScrollY = nil
                return
            }
        }
        _ = try? await webView.evaluateJavaScript(Self.applyScrollAnchorScript(anchor))
        handedOverScrollY = final ? nil : webView.scrollView.contentOffset.y
    }

    private static let scrollAnchorScript = """
    (() => {
      const root = document.scrollingElement || document.documentElement;
      const max = root.scrollHeight - innerHeight;
      if (scrollY < 4 || max <= 0) return null;
      const top = 8;
      const el = document.elementFromPoint(innerWidth / 2, top);
      const anchor = { ratio: scrollY / max, top: top, path: null, frac: 0 };
      if (el && document.body && document.body.contains(el)) {
        const path = [];
        let n = el;
        while (n && n !== document.body) {
          const p = n.parentElement;
          if (!p) break;
          path.unshift(Array.prototype.indexOf.call(p.children, n));
          n = p;
        }
        if (n === document.body) {
          const r = el.getBoundingClientRect();
          anchor.path = path;
          anchor.frac = r.height > 0 ? (top - r.top) / r.height : 0;
        }
      }
      return JSON.stringify(anchor);
    })()
    """

    private static func applyScrollAnchorScript(_ anchor: String) -> String {
        """
        ((a) => {
          const root = document.scrollingElement || document.documentElement;
          const max = Math.max(0, root.scrollHeight - innerHeight);
          let y = null;
          if (a.path && document.body) {
            let n = document.body;
            for (const i of a.path) { n = n ? n.children[i] : null; }
            if (n) {
              const r = n.getBoundingClientRect();
              if (r.width > 0 || r.height > 0) {
                y = r.top + scrollY + a.frac * r.height - a.top;
              }
            }
          }
          if (y === null) y = a.ratio * max;
          window.scrollTo(0, Math.max(0, Math.min(y, max)));
          return scrollY;
        })(\(anchor))
        """
    }

    func stopLoading() {
        webView?.stopLoading()
    }

    func goBack() {
        // A failed load leaves the last good page current under the error
        // panel. Back first reveals that page,
        // instead of stepping history behind a panel that stays painted.
        if pageError != nil,
           BrowserPageError.exit(
               currentURL: webView?.url,
               failedURL: failedURL,
               canGoBack: webView?.canGoBack ?? false
           ) == .reveal {
            clearPageError()
            return
        }
        webView?.goBack()
    }

    func goForward() {
        webView?.goForward()
    }

    func openCurrentInExternalBrowser() {
        if let url = effectiveURL {
            urlOpener.open(url)
        }
    }

    // MARK: - Bookmarks

    /// The page the bookmark actions act on: a live http(s) page, not an
    /// error panel and not a blank tab.
    var canBookmarkPage: Bool {
        guard pageError == nil, let url = effectiveURL else { return false }
        return ["http", "https"].contains(url.scheme?.lowercased() ?? "")
    }

    /// Whether the Save tile offers a bookmark at all.
    var offersBookmarks: Bool { !bookmarkSources.isEmpty }

    /// Re-reads the sources and whether the page is in one of them. Cheap:
    /// the Zen source answers from its cached tree, nothing is fetched.
    func refreshBookmarkState() {
        let sources = bookmarks.effectiveSources()
        if bookmarkSources != sources { bookmarkSources = sources }
        var found: BookmarkDestination?
        if canBookmarkPage, let url = effectiveURL {
            for source in sources {
                if let place = bookmarks.destination(of: url.absoluteString, in: source) {
                    found = place
                    break
                }
            }
        }
        if bookmarkDestination != found { bookmarkDestination = found }
        let marked = found != nil
        if isBookmarked != marked { isBookmarked = marked }
    }

    /// What the bookmark sheet starts from: the page's title, and where it
    /// is saved already, or where the last bookmark went.
    struct BookmarkDraft: Identifiable {
        let id = UUID()
        var title: String
        let url: String
        var destination: BookmarkDestination
        /// Where the page is saved already; nil for a new bookmark.
        let existing: BookmarkDestination?
        let sources: [BookmarksSource]
        let trees: [BookmarksSource: [BookmarkNode]]
    }

    /// The sheet's starting point, or nil when the page cannot be saved.
    /// Reads Zen's folders first when the browser has no cached tree: Save
    /// can open before the bookmarks page ever did, and a cache-only read
    /// would offer just the root. A failed read keeps the root fallback.
    func prepareBookmarkDraft() async -> BookmarkDraft? {
        refreshBookmarkState()
        if bookmarkSources.contains(.zen), bookmarks.tree(for: .zen).isEmpty {
            await bookmarks.refreshZenTree()
            refreshBookmarkState()
        }
        return makeBookmarkDraft()
    }

    /// The sheet's starting point, or nil when the page cannot be saved.
    func makeBookmarkDraft() -> BookmarkDraft? {
        refreshBookmarkState()
        guard canBookmarkPage, let url = effectiveURL,
              let start = bookmarkDestination ?? bookmarks.defaultDestination() else { return nil }
        reloadBookmarkTrees()
        // A page restored without its load yet has no title: the host stands in.
        var title = pageTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        if title.isEmpty { title = url.host() ?? url.absoluteString }
        // An existing bookmark keeps the title it was saved with: the sheet
        // cannot edit it, and a cross-source move writes this title.
        if let existing = bookmarkDestination,
           let saved = savedBookmarkTitle(for: url.absoluteString, at: existing),
           !saved.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            title = saved
        }
        return BookmarkDraft(
            title: title,
            url: url.absoluteString,
            destination: start,
            existing: bookmarkDestination,
            sources: bookmarkSources,
            trees: bookmarkTrees
        )
    }

    /// The title a saved bookmark carries in `destination`'s tree; nil when
    /// the tree is not cached or does not hold the page.
    private func savedBookmarkTitle(for url: String, at destination: BookmarkDestination) -> String? {
        guard let tree = bookmarkTrees[destination.source] else { return nil }
        return bookmarkNode(in: tree, url: url)?.title
    }

    private func bookmarkNode(in nodes: [BookmarkNode], url: String) -> BookmarkNode? {
        for node in nodes {
            if node.kind == .bookmark, BookmarkURL.same(node.url, url) { return node }
            if let found = bookmarkNode(in: node.children, url: url) { return found }
        }
        return nil
    }

    /// The sheet's ✓: saves a new bookmark, or moves a saved one to the
    /// chosen place. Returns the error text, nil on success.
    func commitBookmark(_ draft: BookmarkDraft) async -> String? {
        guard !bookmarkBusy else { return nil }
        bookmarkBusy = true
        defer {
            bookmarkBusy = false
            refreshBookmarkState()
        }
        let title = draft.title.trimmingCharacters(in: .whitespacesAndNewlines)
        do {
            if let existing = draft.existing {
                if existing != draft.destination {
                    try await bookmarks.move(url: draft.url, title: title, from: existing, to: draft.destination)
                } else {
                    // A matching destination can come from the last read (or
                    // from the pending-save fallback), not from the server: a
                    // folder's children can list a record whose parentid is
                    // elsewhere. Confirm the placement before reporting the
                    // sheet's place as done; a failed read keeps the sheet open.
                    try await bookmarks.confirmPlacement(url: draft.url, to: draft.destination)
                }
            } else {
                let result = try await bookmarks.save(url: draft.url, title: title, to: draft.destination)
                if result == .alreadySaved {
                    // The page was already in that source, somewhere the
                    // draft did not know (no cached tree). Put it where the
                    // sheet says instead of confirming the wrong place; the
                    // confirmation reads the fresh location and throws when
                    // the copy is gone.
                    try await bookmarks.confirmPlacement(url: draft.url, to: draft.destination)
                }
            }
            isBookmarked = true
            bookmarkDestination = draft.destination
            UINotificationFeedbackGenerator().notificationOccurred(.success)
            return nil
        } catch {
            return BookmarksSaving.errorText(error)
        }
    }

    private func reloadBookmarkTrees() {
        var trees: [BookmarksSource: [BookmarkNode]] = [:]
        for source in bookmarkSources { trees[source] = bookmarks.tree(for: source) }
        bookmarkTrees = trees
    }

    // MARK: - Page menu

    /// Opens the page menu only when there is a page to act on. Closing is
    /// always allowed.
    func toggleMenu() {
        if menuExpanded {
            collapseMenu()
            return
        }
        guard effectiveURL != nil else { return }
        // Opening the menu re-reads the active source: the setting, the file
        // or the Zen tree may have changed since the page loaded.
        refreshBookmarkState()
        menuExpanded = true
        haptics.selectionChanged()
    }

    func collapseMenu() {
        menuExpanded = false
        menuSiteSettings = false
    }

    /// The minimized bar was tapped: it opens, and the page stops rolling so
    /// its momentum cannot fold the bar away again.
    func expandBarFromTap() {
        driver?.stopScrollForBar()
        setScrollHidesBar(false)
    }

    /// Scroll-driven bar visibility. No-op when the value is unchanged so a
    /// long scroll does not re-render on every frame.
    func setScrollHidesBar(_ hidden: Bool) {
        guard scrollHidesBar != hidden else { return }
        scrollHidesBar = hidden
    }

    // MARK: - Reader

    /// Toggles the reading view. Leaves the page loaded, so closing it is
    /// instant and the page keeps its scroll position.
    func toggleReader() {
        if readerArticle != nil {
            closeReader()
            return
        }
        loadReader()
    }

    func closeReader() {
        readerRequest += 1
        readerLoading = false
        withAnimation(.easeInOut(duration: 0.2)) {
            readerArticle = nil
        }
    }

    private func loadReader() {
        guard let webView, webView.url != nil, !readerLoading else { return }
        readerLoading = true
        let request = readerRequest
        Task { @MainActor [weak self] in
            guard let self else { return }
            let payload = await self.pageScriptAnswer(ReaderExtractor.jsonScript, within: .seconds(5))
            // The page changed or the reader was closed while this ran, so the
            // article and the "no article" notice both belong to a page that
            // is no longer showing.
            guard request == self.readerRequest else { return }
            self.readerLoading = false
            guard let article = ReaderExtractor.article(from: payload) else {
                self.readerArticle = nil
                self.showPinNotice(
                    String(localized: "browser.reader_unavailable"),
                    symbol: "doc.plaintext"
                )
                return
            }
            withAnimation(.easeInOut(duration: 0.2)) {
                self.readerArticle = article
            }
        }
    }

    /// The one place a page's zoom is set: the reader's Page zoom setting as
    /// a page starts it, the menu's buttons, and the readout's reset. The
    /// level is taken as it is, never snapped to the menu's 10 % steps: 85 %
    /// renders at 85 %, as the settings sheet shows it, and any value is held
    /// inside the browser's limits.
    func applyPageZoomSetting(_ value: Double) {
        let next = MiniBrowserTools.plainZoom(value)
        guard abs(next - pageZoom) > 0.001 else { return }
        pageZoom = next
        applyPageZoom()
    }

    // MARK: - Page translation

    /// Apple's translation runs on the device and needs iOS 18. It is offered
    /// for a live web document only: a failed navigation, a local file or a new
    /// tab with nothing loaded has no page to translate.
    var canTranslatePage: Bool {
        guard PageTranslator.isAvailable, pageError == nil else { return false }
        // The runner acts on the document the web view holds. An address that
        // failed, or one that only sits in the address field, is not one.
        guard let url = webView?.url ?? currentURL else { return false }
        return ["http", "https"].contains(url.scheme?.lowercased() ?? "")
    }

    /// The switch in Settings: pages are translated without a tap.
    private var translationAutoEnabled: Bool {
        preferences.bool(PreferenceKeys.translationAuto, scope: .standard)
    }

    /// The reader's rules for this address: the switch in Settings and the
    /// site's own answer, or the site this tab translated already (the way
    /// Safari keeps translating within a site). Nil when nothing translates
    /// this page without a tap.
    private func autoTranslation(to url: URL?) -> PageTranslationTrigger? {
        guard PageTranslator.isAvailable else { return nil }
        let rule = url?.host.map { siteTranslationRules.rule(for: $0) } ?? .default
        return translation.autoTranslation(rule: rule, autoEnabled: translationAutoEnabled, url: url)
    }

    /// The document has settled: the reader's rules, or the site this tab
    /// translated already, decide whether it is translated without a tap.
    /// Asked once per document.
    func translatePageIfNeeded() {
        guard !checkedAutoTranslation else { return }
        checkedAutoTranslation = true
        let generation = documentGeneration
        guard autoTranslation(to: effectiveURL) != nil else { return }
        Task { [weak self] in
            // Another document may have committed before this ran: it decides
            // for itself, and its rule may be to leave it alone. The rule may
            // also have changed to Never since it was read.
            guard let self, self.documentGeneration == generation else { return }
            guard let trigger = self.autoTranslation(to: self.effectiveURL) else { return }
            await self.translation.autoTranslate(trigger: trigger)
        }
    }

    /// The page moved to another address within its own document (a SPA
    /// route). The same rules as a fresh document apply.
    func pageRouteDidChange(_ url: URL?) {
        guard autoTranslation(to: url) != nil else { return }
        let generation = documentGeneration
        Task { [weak self] in
            // The document that asked may be gone, and the current one's rule
            // decides for itself.
            guard let self, self.documentGeneration == generation else { return }
            await self.translation.routeChanged(trigger: self.autoTranslation(to: self.effectiveURL))
        }
    }

    /// The page came to the front: it is the tab on screen now. A document the
    /// reader's rules, or the site this tab translated, asked to translate
    /// while it was in the background starts its run here, which is what
    /// Android does with "Always translate" too. The rules and the tab's
    /// memory are asked again first: they may have changed while the page was
    /// away, and this document's answer is the one that counts.
    func pageDidBecomeActive() {
        translation.pageDidBecomeActive { [weak self] in
            guard let self else { return nil }
            return self.autoTranslation(to: self.effectiveURL)
        }
    }

    /// The reader tapped the translation row. The action is the one that made
    /// sense for the document on screen; a document that commits before the
    /// task runs drops it, and the new one decides for itself.
    func translationRowTapped() {
        let generation = documentGeneration
        let showsOriginal: Bool
        switch translation.state {
        case .preparing, .translating, .translated: showsOriginal = true
        case .idle, .failed: showsOriginal = false
        }
        Task { @MainActor [weak self] in
            guard let self, self.documentGeneration == generation else { return }
            if showsOriginal {
                await self.translation.showOriginal()
            } else {
                await self.translation.translate()
            }
        }
    }

    /// The reader picked this site's rule in the menu. The rule is already
    /// saved; the page on screen follows it at once, so "Always translate"
    /// starts the same run a tap on "Translate page" does and "Never
    /// translate" puts the original back. "Default" leaves the page alone.
    func siteTranslationRuleChanged(_ rule: SiteTranslationRule) {
        let generation = documentGeneration
        Task { [weak self] in
            // The action belongs to the document it was picked on, and the
            // rule may have changed again since: decide from the current rule
            // and this document's current state.
            guard let self, self.documentGeneration == generation else { return }
            let host = self.effectiveURL?.host
            let current = host.map { self.siteTranslationRules.rule(for: $0) } ?? .default
            // "Never" ends the tab's memory of translating the site too,
            // whatever the page on screen is doing: it must not come back if
            // the rule changes again later.
            if current == .never { self.translation.forgetRememberedSite(forHost: host) }
            switch PageTranslator.pageAction(for: current, state: self.translation.state) {
            case .translate: await self.translation.translateFromRule()
            case .showOriginal: await self.translation.showOriginal()
            case .none: break
            }
        }
    }

    /// WebKit put a document back from its back/forward cache. It comes back
    /// exactly as it went, translated text and script state included, while the
    /// tab around it has moved on. The document starts over, its script is
    /// asked for the page's own text, and the automatic rules then decide
    /// whether it is translated again: a site this tab translates reads its
    /// text from the cache almost at once.
    /// [loadedUnderCertificateException] is read from the restored document's
    /// own trust on the way back in: the page it replaced left its own answer,
    /// which says nothing about this one.
    func pageDidRestoreFromCache(loadedUnderCertificateException: Bool) {
        self.loadedUnderCertificateException = loadedUnderCertificateException
        let host = webView?.url?.host ?? currentURL?.host
        documentGeneration &+= 1
        // The document gets its own look at the automatic rules, taken once the
        // page has its own text back.
        checkedAutoTranslation = false
        let generation = documentGeneration
        Task { @MainActor [weak self] in
            // Another document may have committed before this ran: it starts
            // over with its own state, not this document's.
            guard let self, self.documentGeneration == generation else { return }
            await self.translation.resetForRestoredDocument(host: host)
            guard self.documentGeneration == generation else { return }
            self.translatePageIfNeeded()
        }
    }

    /// The document went: its translation state and every task scheduled for it
    /// go with it, and the next document decides for itself. [host] is the site
    /// the new document is on: leaving the site ends the tab's memory of
    /// translating it.
    private func resetTranslationDocument(host: String? = nil) {
        documentGeneration &+= 1
        translation.reset(host: host)
    }

    /// Says why the page stayed as it is, in the same bottom toast as the
    /// reader's "no article".
    func showTranslationFailure(_ failure: PageTranslationFailure, language: String?) {
        let text: String
        switch failure {
        case .sameLanguage:
            text = String(format: String(localized: "browser.translate.same_language"), language ?? "")
        case .unknownLanguage:
            text = String(localized: "browser.translate.unknown_language")
        case .unsupportedPair:
            text = String(localized: "browser.translate.unsupported")
        case .engine:
            // A timeout or a page script that failed says nothing about the
            // language pair: invite another try instead.
            text = String(localized: "browser.translate.failed")
        }
        showNotice(text, symbol: "translate")
    }

    /// Back to 100%, the way a browser resets its zoom.
    func resetPageZoom() {
        guard abs(pageZoom - MiniBrowserTools.defaultZoom) > 0.001 else { return }
        applyPageZoomSetting(MiniBrowserTools.defaultZoom)
    }

    func zoomIn() {
        guard canZoomIn else { return }
        applyPageZoomSetting(MiniBrowserTools.steppedZoom(pageZoom, up: true))
        haptics.selectionChanged()
    }

    func zoomOut() {
        guard canZoomOut else { return }
        applyPageZoomSetting(MiniBrowserTools.steppedZoom(pageZoom, up: false))
        haptics.selectionChanged()
    }

    func toggleDesktopSite() {
        requestsDesktopSite.toggle()
        applyWebpagePreferences()
        // The page keeps the choice: it is written with the page now, so a
        // relaunch brings it back the way the reader left it.
        host?.pageDidChange(self)
        haptics.selectionChanged()
        if webView?.url != nil {
            webView?.reload()
        }
    }

    /// System find bar. The page menu closes so the two bars do not stack.
    func presentFindOnPage() {
        collapseMenu()
        guard let webView else { return }
        webView.isFindInteractionEnabled = true
        webView.findInteraction?.presentFindNavigator(showingReplace: false)
        findBarShown = true
        // A match can be anywhere on the page: a run that is going translates
        // all of it now, so the reader does not scroll to text still waiting.
        translation.findInPageOpened()
        guard let miniWebView = webView as? MiniBrowserWebView else { return }
        miniWebView.findBarDidClose = { [weak self] in
            guard let self, self.findBarShown else { return }
            self.findBarShown = false
            self.translation.findInPageClosed()
        }
        // The find bar and the pull-to-refresh control share the top of the
        // page; the control waits until the bar is gone.
        miniWebView.findNavigatorDidPresent()
    }

    /// There is a page to print: it is loaded, nothing covers it, and it is
    /// not the reader.
    var canPrint: Bool {
        guard pageError == nil, readerArticle == nil else { return false }
        return pageURL != nil || webView?.url != nil
    }

    /// A loaded web page that is not private: a Home Screen icon would outlive
    /// the private page it came from.
    var canAddToHomeScreen: Bool {
        guard !isPrivate, pageError == nil, let url = webView?.url ?? pageURL else { return false }
        return ShareLink.httpURL(from: url) != nil
    }

    /// The system share sheet for the page. A printable page also hands its
    /// print formatter and job name over, so the sheet offers Print the way
    /// Safari's does.
    func presentShare() {
        guard let url = effectiveURL else { return }
        var items: [Any] = [url]
        if canPrint, let webView {
            let info = UIPrintInfo(dictionary: nil)
            info.jobName = Self.printJobName(title: pageTitle, url: pageURL ?? webView.url)
            info.outputType = .general
            items += [info, webView.viewPrintFormatter()]
        }
        // The system builds "Add to Home Screen" from the web view itself:
        // manifest, icon and web app. It offers it only to an app with the
        // default-browser entitlement (docs/pending-approvals.md).
        if canAddToHomeScreen, let webView {
            items.append(webView)
        }
        guard let presenter = BrowserDownloads.topViewController() else { return }
        let sheet = UIActivityViewController(activityItems: items, applicationActivities: nil)
        // iPad shows the sheet as a popover; it points at the bottom bar.
        if let popover = sheet.popoverPresentationController {
            popover.sourceView = presenter.view
            popover.sourceRect = CGRect(
                x: presenter.view.bounds.midX,
                y: presenter.view.bounds.maxY - 80,
                width: 1,
                height: 1
            )
            popover.permittedArrowDirections = .down
        }
        presenter.present(sheet, animated: true)
    }

    /// What the print dialog calls the job: the page's name, or its host when
    /// the page has no title.
    static func printJobName(title: String, url: URL?) -> String {
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        return name.isEmpty ? (url?.host ?? "") : name
    }

    /// Copies the current page URL. Returns false when there is nothing to copy.
    @discardableResult
    func copyCurrentLink() -> Bool {
        guard let url = effectiveURL else { return false }
        UIPasteboard.general.url = url
        haptics.selectionChanged()
        return true
    }

    /// Copies a link the page's context menu offers, not only this page's own
    /// address.
    func copyLink(_ url: URL) {
        UIPasteboard.general.url = url
        haptics.selectionChanged()
    }

    /// The system share sheet for one link, from a long press: the page's own
    /// share also offers Print, which a link has no form of.
    func presentShare(link url: URL) {
        guard let presenter = BrowserDownloads.topViewController() else { return }
        let sheet = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        if let popover = sheet.popoverPresentationController {
            popover.sourceView = presenter.view
            popover.sourceRect = CGRect(
                x: presenter.view.bounds.midX,
                y: presenter.view.bounds.maxY - 80,
                width: 1,
                height: 1
            )
            popover.permittedArrowDirections = .down
        }
        presenter.present(sheet, animated: true)
    }

    /// Keeps WebKit's desktop mode aligned with the model. Called again when
    /// the web view is (re)attached.
    func applyWebpagePreferences() {
        guard let webView else { return }
        webView.configuration.defaultWebpagePreferences.preferredContentMode =
            requestsDesktopSite ? .desktop : .mobile
        // The Safari-style app name carries `Mobile`, so desktop mode sends
        // a whole Mac user agent instead (see `BrowserNavigationPolicy`).
        webView.customUserAgent = requestsDesktopSite
            ? BrowserNavigationPolicy.desktopUserAgent(systemVersion: UIDevice.current.systemVersion)
            : nil
    }

    /// The reader's "Link previews" setting, live: a long press on a link
    /// previews the page only while it is on. Read each time, so a change in
    /// Settings reaches a page that is already open.
    var linkPreviewsEnabled: Bool { LinkPreviewsSetting.enabled(in: preferences) }

    /// Puts the current zoom into the loaded document. A page keeps its zoom
    /// for its lifetime; the settings only start a new page. A woken page gets
    /// a new web view, so this runs again for it (see
    /// `MiniBrowserRepresentable`). Also runs when the web view's own width
    /// changes, since the page lays out at `width / zoom`: a rotation would
    /// otherwise leave the document laid out for the old width. Skipped when
    /// the same web view already shows this zoom at this width, so repeated
    /// SwiftUI updates cost nothing.
    func applyPageZoom(force: Bool = false) {
        guard let webView else { return }
        let width = webView.bounds.width
        let widthChanged = width > 0 && abs(width - (appliedZoomWidth ?? 0)) > 0.5
        guard force || zoomedWebView !== webView || appliedPageZoom != pageZoom || widthChanged else { return }
        zoomedWebView = webView
        appliedPageZoom = pageZoom
        appliedZoomWidth = width
        PageZoomScript.apply(pageZoom, to: webView, desktop: requestsDesktopSite)
    }

    /// The page's own width settled on something new: the phone turned, the
    /// window resized. The zoom is laid out against the width, so it goes on
    /// again for the new one.
    func pageWidthDidChange(_ width: CGFloat) {
        guard width > 0 else { return }
        applyPageZoom()
    }

    // MARK: - Address field intents

    func submitAddress() {
        suggestionsSuspended = true
        cancelSuggestionRequest()
        guard let url = BrowserInput.resolve(addressText, engine: searchEngine.current) else { return }
        load(url: url)
    }

    /// A tapped suggestion searches; only an explicit http(s) address loads
    /// directly (see `SearchSuggestions.target`).
    func selectSuggestion(_ suggestion: String) {
        suggestionsSuspended = true
        cancelSuggestionRequest()
        addressText = suggestion
        guard let url = SearchSuggestions.target(of: suggestion, engine: searchEngine.current) else { return }
        load(url: url)
    }

    /// A page from the history, picked while typing an address.
    func openVisit(_ visit: BrowserVisit) {
        suggestionsSuspended = true
        cancelSuggestionRequest()
        loadVisit(visit)
    }

    /// A page from the history, picked outside the address field.
    func loadVisit(_ visit: BrowserVisit) {
        guard let url = URL(string: visit.url) else { return }
        load(url: url)
    }

    /// Puts the page in the history. A reload, or a page coming back from
    /// sleep, is at the same address and so is no new visit.
    func recordVisit() {
        guard !isPrivate, !isPreview, pageError == nil,
              let address = BrowserHistoryStore.address(of: currentURL),
              address != lastRecordedVisit else { return }
        lastRecordedVisit = address
        history.record(currentURL, title: pageTitle)
    }

    /// The preview became a page: its visit counts from now on.
    func recordVisitOnceAsPage() {
        isPreview = false
        recordVisit()
    }

    /// Asks for suggestions when [isEditing] and the text is a search query.
    /// A URL, blank text, a custom engine, or a closed field sends nothing.
    func refreshSuggestions(isEditing: Bool) {
        if !isEditing || suggestionsSuspended {
            if !isEditing { suggestionsSuspended = false }
            cancelSuggestionRequest()
            return
        }
        // Keep the current list until the new answer arrives, so it does not
        // flicker on every keystroke.
        cancelSuggestionRequest(keepingList: true)
        // Local, so it answers right away and also for a typed address.
        let visits = history.suggestions(for: addressText, excluding: currentURL)
        animateSuggestions { historySuggestions = visits }
        guard let url = SearchSuggestions.requestURL(for: addressText, engine: searchEngine.current) else {
            animateSuggestions { suggestions = [] }
            return
        }
        let generation = suggestionGeneration
        let client = suggestionClient
        let debounce = suggestionDebounce
        suggestionTask = Task {
            if debounce > .zero {
                try? await Task.sleep(for: debounce)
            }
            guard !Task.isCancelled, generation == suggestionGeneration else { return }
            do {
                let data = try await client.fetch(url)
                guard !Task.isCancelled, generation == suggestionGeneration else { return }
                let parsed = SearchSuggestions.parse(data)
                animateSuggestions { suggestions = parsed }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, generation == suggestionGeneration else { return }
                animateSuggestions { suggestions = [] }
            }
        }
    }

    /// The list arrives on its own, so nobody else animates it. The change
    /// has to be one transaction for the whole screen: the column grows
    /// upwards as the list comes, and animated only from inside, its new
    /// place is taken at once and the address field jumps up and springs back.
    /// Short and ease-out, so a row never kicks the bar.
    private func animateSuggestions(_ change: () -> Void) {
        let motion: Animation = UIAccessibility.isReduceMotionEnabled
            ? .easeOut(duration: 0.12)
            : .easeOut(duration: 0.26)
        withAnimation(motion, change)
    }

    /// Test seam. Production never waits on the suggest request.
    func waitForSuggestions() async {
        await suggestionTask?.value
    }

    private func cancelSuggestionRequest(keepingList: Bool = false) {
        suggestionTask?.cancel()
        suggestionTask = nil
        suggestionGeneration += 1
        if !keepingList {
            animateSuggestions {
                if !suggestions.isEmpty { suggestions = [] }
                if !historySuggestions.isEmpty { historySuggestions = [] }
            }
        }
    }

    /// Drops the previous page's title when the document changes.
    func updateCurrentURL(_ url: URL?) {
        if !PageTitle.sameDocument(currentURL, url) {
            pageTitle = ""
            // A fresh document starts at the top with the bar in place, and
            // ends the reading view.
            scrollHidesBar = false
            readerRequest += 1
            readerArticle = nil
            readerLoading = false
        }
        let movedToAnotherAddress = currentURL != url
        currentURL = url
        // The Save tile asks the new page's source only when the page changed.
        if movedToAnotherAddress {
            refreshBookmarkState()
        }
        if url != nil { host?.pageDidChange(self) }
        // A single-page site changes its address without loading anything. The
        // web view is asked too: WebKit publishes its new address and its
        // loading state together, and the address can arrive first.
        if !isLoading, webView?.isLoading != true { recordVisit() }
    }

    /// Keeps a real document title. URL-shaped WebKit titles are ignored so
    /// they cannot replace the page name.
    func adoptPageTitle(_ raw: String) {
        guard let title = PageTitle.usable(raw, url: currentURL ?? webView?.url) else { return }
        pageTitle = title
        host?.pageDidChange(self)
        // A private page leaves no trace in the history, its titles included.
        if !isPrivate, let lastRecordedVisit, lastRecordedVisit == BrowserHistoryStore.address(of: currentURL) {
            history.updateTitle(title, of: lastRecordedVisit)
        }
    }

    func currentURLDidChange(_ url: URL?, isAddressFocused: Bool) {
        if let url {
            // A failed load puts the old page's address back; the bar keeps
            // showing the address that failed.
            if !isAddressFocused && pageError == nil {
                addressText = BrowserInput.displayText(for: url)
            }
            // Leaving the pinned page saves it now instead of letting the
            // banner timer save whatever page is showing later.
            if hasPendingPinSave, let pinned = pendingPin?.url, !PageTitle.sameDocument(pinned, url) {
                pinBannerDismissTask?.cancel()
                commitPendingPinSave()
                // Only a real navigation ends the confirmation. A same-document
                // change (an anchor, an SPA route) keeps the save pending and
                // must not hide the row before it commits.
                showPinBanner = false
            }
        }
    }

    /// Full URL for the editor. Call only while no address field is first
    /// responder. Writing the focused field from the focus callback deadlocks
    /// the keyboard queue, and the scene-update watchdog kills the app.
    func prepareAddressForEditing() {
        guard let url = effectiveURL else { return }
        let full = url.absoluteString
        guard addressText != full else { return }
        addressText = full
    }

    /// Short host label for the collapsed bar. Call after the editor is gone.
    func restoreAddressDisplay() {
        guard let url = effectiveURL else { return }
        let display = BrowserInput.displayText(for: url)
        guard addressText != display else { return }
        addressText = display
    }

    // MARK: - Error panel

    /// A load failed before the page appeared.
    func loadDidFail(_ error: Error) {
        let nsError = error as NSError
        let failing = nsError.userInfo[NSURLErrorFailingURLErrorKey] as? URL
            ?? (nsError.userInfo[NSURLErrorFailingURLStringErrorKey] as? String).flatMap(URL.init(string:))
        let upgraded = failing?.scheme?.lowercased() == "https" && PageTitle.sameDocument(failing, upgradedLoad)
        let found = upgraded
            ? BrowserPageError.forUpgradedLoadFailure(domain: nsError.domain, code: nsError.code)
            : BrowserPageError.forLoadFailure(domain: nsError.domain, code: nsError.code)
        guard let kind = found else { return }
        pageError = kind
        failedURL = failing ?? webView?.url ?? currentURL
    }

    func webContentProcessDidTerminate() {
        pageError = .crashed
        failedURL = webView?.url ?? currentURL
    }

    /// A new page replaced whatever failed. A document the reader's certificate
    /// exception loaded keeps saying its connection is not secure; the next
    /// document's commit says otherwise for itself.
    func pageDidCommit(loadedUnderCertificateException: Bool) {
        self.loadedUnderCertificateException = loadedUnderCertificateException
        upgradedLoad = nil
        clearPageError()
        countedResources.removeAll()
        checkedResources = 0
        blockedCount = 0
        // Whatever was translated belongs to the document this one replaced.
        // Its site, when it is another one, ends the tab's memory of the last.
        resetTranslationDocument(host: webView?.url?.host ?? currentURL?.host)
        // The new document gets its own look at the automatic rules.
        checkedAutoTranslation = false
    }

    /// The settled document's own trust was read after its commit: it is the
    /// final word on whether that connection is not secure.
    func documentCertificateDidResolve(loadedUnderCertificateException: Bool) {
        guard self.loadedUnderCertificateException != loadedUnderCertificateException else { return }
        self.loadedUnderCertificateException = loadedUnderCertificateException
    }

    /// Whether the certificate a page's own connection presented is the one the
    /// reader accepted for that host: the document loaded only because of their
    /// exception. Only the certificate decides, so a load WebKit serves from a
    /// reused TLS session - with no challenge at all - is judged the same.
    func isPageCertificateTrusted(host: String?, fingerprint: String?) -> Bool {
        guard let host, let fingerprint else { return false }
        return sitePermissions.isCertificateTrusted(host: host, fingerprint: fingerprint)
    }

    /// The error panel went without a new document taking its place. The page
    /// on screen is the one that was there before, translated text and all, so
    /// its translation state stays: Show original keeps working on it.
    private func clearPageError() {
        pageError = nil
        failedURL = nil
    }

    // MARK: - Content blocking

    /// The page's host for blocking, or nil for a blank or non-web page.
    var blockingHost: String? {
        guard let url = effectiveURL, ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { return nil }
        return url.host
    }

    /// A main-frame load is about to start: the lists and scripts for its site
    /// go on the web view first. Leaving the page shown as the original turns
    /// blocking back on.
    func prepareBlocking(for url: URL) {
        let page = Self.withoutFragment(url)
        // HTTPS-only may load the page shown as the original over https://.
        if let shown = originalPage, !LinkCleaner.sameOrUpgraded(shown.absoluteString, page.absoluteString) {
            originalPage = nil
            showingOriginal = false
        }
        applyBlocking(host: url.host)
    }

    /// Resources the page reported. WebKit doesn't say what it blocked, so the
    /// count is the reported resources an active list matches.
    func resourcesLoaded(_ urls: [String], page: URL?) {
        guard originalPage == nil, let host = currentURL?.host, page?.host == host else { return }
        for raw in urls where checkedResources < Self.maxCheckedResources {
            checkedResources += 1
            guard !countedResources.contains(raw), let url = URL(string: raw), blocker.blocks(url, pageHost: host) else { continue }
            countedResources.insert(raw)
        }
        if blockedCount != countedResources.count { blockedCount = countedResources.count }
    }

    /// Opens the site's switches as a page inside the menu. The panel stays one
    /// surface instead of stacking a second sheet on top of it.
    func openSiteSettings() {
        menuExpanded = true
        menuSiteSettings = true
    }

    /// Back to the menu's own page. The menu stays open.
    func closeSiteSettings() {
        menuSiteSettings = false
    }

    /// A switch changed in Site Settings: the page reloads with it.
    func blockingSettingsDidChange() {
        reloadForBlocking()
    }

    /// The reader moved a switch while the page was loaded without blocking.
    /// The switch describes the next load, so the bypass ends with the change:
    /// otherwise the switch could read on over a page that is still unblocked,
    /// and it would stay off for the rest of the visit.
    func endBlockingBypass() {
        guard originalPage != nil || showingOriginal else { return }
        originalPage = nil
        showingOriginal = false
    }

    private func reloadForBlocking() {
        // A page that came from a cleaned link, now without tracker blocking:
        // the link loads as it was instead.
        if let current = webView?.url,
           let original = linkCleaner.original(
               of: current.absoluteString,
               samePageOnly: originalPage != nil,
               allowed: linkCleaningAllowed(page: current)
           )
               .flatMap({ URL(string: $0) }) {
            if originalPage != nil { originalPage = Self.withoutFragment(original) }
            applyBlocking(host: original.host)
            appLoadAt = CACurrentMediaTime()
            webView?.load(URLRequest(url: original))
            return
        }
        applyBlocking(host: currentURL?.host)
        webView?.reload()
    }

    private func applyBlocking(host: String?) {
        guard let controller = webView?.configuration.userContentController else { return }
        let configuration = blocker.configuration(host: host, original: originalPage != nil)
        // The force-dark script follows the setting, its schedule and the
        // page's privacy, so a change of any of them re-applies every script.
        let forceDarkState: Bool? = forceDark ? forceDarkActive : nil
        guard configuration != appliedBlocking
            || requestsDesktopSite != appliedDesktopViewport
            || forceDarkState != appliedForceDark else { return }
        appliedBlocking = configuration
        appliedDesktopViewport = requestsDesktopSite
        appliedForceDark = forceDarkState
        blocker.apply(configuration, to: controller)
        // `apply` clears every user script, these included.
        BrowserGeolocation.addScript(to: controller)
        BrowserPageShow.addScript(to: controller)
        BackgroundPlayback.addScript(to: controller)
        controller.addUserScript(WKUserScript(
            source: BlockedResourceReport.script,
            injectionTime: .atDocumentStart,
            forMainFrameOnly: true,
            in: BlockedResourceReport.world
        ))
        if requestsDesktopSite {
            controller.addUserScript(WKUserScript(
                source: DesktopViewportScript.source,
                injectionTime: .atDocumentStart,
                forMainFrameOnly: true,
                in: .page
            ))
        }
        if let forceDarkState {
            controller.addUserScript(WKUserScript(
                source: ForceDarkScript.source(active: forceDarkState),
                injectionTime: .atDocumentStart,
                forMainFrameOnly: true,
                in: .page
            ))
        }
    }

    // MARK: - Force dark

    /// "Force dark mode" is on. Pages are darkened by the bundled Dark Reader,
    /// and a site that is dark by itself keeps its own look.
    var forceDark: Bool { preferences.bool(PreferenceKeys.forceDark, scope: .standard) }

    /// Always, or only while the device's own appearance is dark.
    var forceDarkSchedule: ForceDarkSchedule { ForceDarkSchedule.stored(in: preferences) }

    /// The app's own appearance, not a page's override. Read from the key
    /// window as the page is made; the browser view keeps it current after.
    @ObservationIgnored private var deviceIsDark = MiniBrowserModel.deviceAppearanceIsDark

    /// Whether this page is darkened now. A private page is dark anyway, so
    /// the schedule never leaves it light.
    var forceDarkActive: Bool {
        forceDark && (forceDarkSchedule == .always || deviceIsDark || isPrivate)
    }

    /// The `prefers-color-scheme` a page sees. A private page is dark whatever
    /// the system says; so is a page darkened for good, so a site with a dark
    /// mode of its own shows it.
    var webInterfaceStyle: UIUserInterfaceStyle {
        isPrivate || (forceDarkActive && forceDarkSchedule == .always) ? .dark : .unspecified
    }

    /// The system's own appearance, from the key window: what "When the device
    /// is dark" follows before the browser view has seen it.
    static var deviceAppearanceIsDark: Bool {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .first(where: \.isKeyWindow)?
            .traitCollection.userInterfaceStyle == .dark
    }

    /// The settings or the device's appearance changed: this page follows
    /// without a reload. [isDark] is the app's appearance as the browser view
    /// sees it.
    func applyForceDark(deviceIsDark isDark: Bool) {
        deviceIsDark = isDark
        guard let webView else { return }
        // Any defaults write lands here: only a real change reaches the page.
        let state: Bool? = forceDark ? forceDarkActive : nil
        guard state != appliedForceDark || webView.overrideUserInterfaceStyle != webInterfaceStyle else { return }
        // The script for the next document goes on first. A page that was
        // already open before the setting changed has no wrapper yet, so the
        // whole source goes into this document once the toggle finds none.
        applyBlocking(host: blockingHost)
        applyForceDarkStyle()
        let active = forceDarkActive
        webView.evaluateJavaScript(ForceDarkScript.toggle(active: active)) { result, _ in
            guard active, (result as? Bool) != true else { return }
            webView.evaluateJavaScript(ForceDarkScript.source(active: true))
        }
    }

    private func applyForceDarkStyle() {
        guard let webView, webView.overrideUserInterfaceStyle != webInterfaceStyle else { return }
        webView.overrideUserInterfaceStyle = webInterfaceStyle
    }

    /// Per document. A page reports at most 2,000 addresses; this also bounds
    /// the work if something reports more.
    private static let maxCheckedResources = 5_000

    private static func withoutFragment(_ url: URL) -> URL {
        guard var components = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return url }
        components.fragment = nil
        return components.url ?? url
    }

    /// Keeps the address bar on the failed address while the panel shows,
    /// and back on the live page once it's gone.
    func pageErrorDidChange(isAddressFocused: Bool) {
        guard !isAddressFocused, let url = failedURL ?? currentURL else { return }
        addressText = BrowserInput.displayText(for: url)
    }

    /// The reader chose to visit a site whose certificate isn't valid: this
    /// certificate is remembered for its host, so the browser goes past this
    /// one without asking again, and the failed address is tried again with
    /// their own exception. A certificate the host presents later is a
    /// different one: the insecure page shows again.
    func proceedToUntrustedSite() {
        guard pageError == .insecure, let host = failedURL?.host, !host.isEmpty else { return }
        // Without a certificate to name there is nothing to trust: the load
        // below stops at the same error rather than granting the host a pass.
        if let fingerprint = presentedCertificateFingerprints[SitePermissionStore.certificateHost(host)] {
            sitePermissions.trustCertificate(host: host, fingerprint: fingerprint)
        }
        retryFailedLoad()
    }

    /// A server-trust challenge presented this leaf certificate for the host:
    /// the paper trail the reader's answer is pinned to.
    func rememberCertificateFingerprint(_ fingerprint: String, host: String) {
        let host = SitePermissionStore.certificateHost(host)
        guard !host.isEmpty, !fingerprint.isEmpty else { return }
        presentedCertificateFingerprints[host] = fingerprint.lowercased()
    }

    /// Retries the address that failed, or the page itself when none was kept.
    /// [ignoringCache] is the long press's hard reload: the failed address is
    /// tried again from the network rather than from any cache.
    func retryFailedLoad(ignoringCache: Bool = false) {
        guard let failedURL else {
            if ignoringCache {
                webView?.reloadFromOrigin()
            } else {
                webView?.reload()
            }
            return
        }
        guard ignoringCache else {
            load(url: failedURL)
            return
        }
        appLoadAt = CACurrentMediaTime()
        webView?.load(URLRequest(url: failedURL, cachePolicy: .reloadIgnoringLocalAndRemoteCacheData))
    }



    // MARK: - Pin save state machine

    func triggerPinBanner(spaces: [ZenSpace], fallbackSpace: ZenSpace) {
        // Signed out there is no account and no space to save into.
        guard canSave, let url = effectiveURL, pageError == nil else { return }
        guard !spaces.isEmpty else {
            // There is no attached destination, so refuse instead of writing
            // to an unattached workspace id (fallbackSpace is not in sync).
            refusePinWithoutSpaces()
            return
        }
        pinNoticeDismissTask?.cancel()
        pinNotice = nil
        // The saved setting is the default for this save; the row can change it.
        pinSaveKind = allowsNormalTabs ? saveKind : .pinned
        if pinnedDestination.spaceId.isEmpty
            || !spaces.contains(where: { $0.id == pinnedDestination.spaceId }) {
            pinnedDestination = PinDestination(
                spaceId: spaces.first(where: { $0.id == fallbackSpace.id })?.id
                    ?? spaces.first?.id
                    ?? fallbackSpace.id
            )
        }
        // A normal save ignores folders; never leave a stale folder selected.
        if pinSaveKind == .normal {
            pinnedDestination = PinDestination(spaceId: pinnedDestination.spaceId)
        }
        hasPendingPinSave = true
        pendingPin = (url: url, title: pageTitle)

        haptics.pinSucceeded()

        withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) {
            showPinBanner = true
        }

        // Auto-dismiss banner after initial 5.0s and then commit save
        restartBannerDismissTimer(after: 5.0)
    }

    /// No spaces to pin into: keep the write path off and tell the user with
    /// the same bottom-toast language as the pin banner.
    private func refusePinWithoutSpaces() {
        hasPendingPinSave = false
        pendingPin = nil
        withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) {
            showPinBanner = false
        }
        showPinNotice(String(localized: "browser.pin_no_space"))
    }

    func present(_ kind: BrowserDialog.Kind) {
        // A preview card shows no dialogs (alerts, sign-in, permissions,
        // downloads). Dropping the request lets its answer go with its
        // fallback at once, so the page never waits on a question nobody sees.
        guard !isPreview else { return }
        dialogs.append(BrowserDialog(kind: kind))
    }

    func dismissDialog(_ dialog: BrowserDialog) {
        dialogs.removeAll { $0.id == dialog.id }
    }

    /// Runs a site's request through the remembered answer or the browser's
    /// question. [completion] hears true only for an allowed site whose kinds
    /// the system has not refused; the system's own dialog comes after that.
    func requestPermission(_ kinds: [SitePermission], host: String, completion: @escaping (Bool) -> Void) {
        let store = sitePermissions
        // The site asked: Site Settings offers these kinds from now on,
        // whatever the answer turns out to be.
        store.markAsked(for: kinds, host: host)
        switch store.decision(for: kinds, host: host) {
        case .grant:
            completion(allowedBySystem(kinds, host: host))
        case .deny:
            completion(false)
        case .ask:
            let answer = DialogAnswer<Bool?>(fallback: nil) { [weak self] allowed in
                guard let allowed else {
                    // Nobody answered: the site hears no for the rest of this run.
                    store.markUnanswered(for: kinds, host: host)
                    completion(false)
                    return
                }
                store.set(allowed ? .allow : .block, for: kinds, host: host)
                completion(allowed && (self?.allowedBySystem(kinds, host: host) ?? false))
            }
            present(.permission(host: host, kinds: kinds, answer))
        }
    }

    /// True while the system may still say yes. When it already said no it
    /// shows nothing more, so the browser explains where to change that.
    private func allowedBySystem(_ kinds: [SitePermission], host: String) -> Bool {
        let off = kinds.filter { kind in
            switch kind {
            case .camera: Self.isCaptureOff(.video)
            case .microphone: Self.isCaptureOff(.audio)
            case .location: BrowserLocation.shared.isOffForApp
            }
        }
        guard !off.isEmpty else { return true }
        // Explained once per site per run: asking again just hears the refusal.
        if sitePermissions.shouldExplainSystemAccess(host: host) {
            present(.systemAccessOff(kinds: off))
        }
        return false
    }

    private static func isCaptureOff(_ media: AVMediaType) -> Bool {
        switch AVCaptureDevice.authorizationStatus(for: media) {
        case .denied, .restricted: true
        default: false
        }
    }

    /// Bottom toast for the browser itself, same language as the pin notice.
    func showNotice(_ text: String, symbol: String = "exclamationmark.circle") {
        showPinNotice(text, symbol: symbol)
    }

    private func showPinNotice(_ text: String, symbol: String = "pin.slash.fill", duration: TimeInterval = 4.0) {
        pinNotice = text
        pinNoticeSymbol = symbol
        pinNoticeDismissTask?.cancel()
        pinNoticeDismissTask = Task {
            let nanoseconds = UInt64(duration * 1_000_000_000)
            try? await Task.sleep(nanoseconds: nanoseconds)
            guard !Task.isCancelled else { return }
            withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) {
                pinNotice = nil
            }
        }
    }

    /// Per-save pinned/normal choice. Nothing is persisted: the next save
    /// starts from the setting again, as in the share sheet.
    func selectPinSaveKind(_ kind: SaveKind) {
        guard kind != pinSaveKind else { return }
        guard kind == .pinned || allowsNormalTabs else { return }
        pinSaveKind = kind
        // A normal save always lands at the space root.
        if kind == .normal {
            pinnedDestination = PinDestination(spaceId: pinnedDestination.spaceId)
        }
        haptics.selectionChanged()
        restartBannerDismissTimer(after: 1.0)
    }

    func selectPinDestination(_ destination: PinDestination) {
        pinnedDestination = pinSaveKind == .normal
            ? PinDestination(spaceId: destination.spaceId)
            : destination
        hasPendingPinSave = true

        haptics.selectionChanged()

        // 1.0s confirmation after user explicitly selected a destination
        restartBannerDismissTimer(after: 1.0)
    }

    /// Keep the banner alive while the picker is open.
    func pinMenuWillOpen() {
        pinBannerDismissTask?.cancel()
    }

    func pinMenuDidDismiss() {
        restartBannerDismissTimer(after: 1.5)
    }

    func commitPendingPinSave() {
        guard canSave,
              hasPendingPinSave,
              let pin = pendingPin ?? effectiveURL.map({ (url: $0, title: pageTitle) })
        else {
            return
        }
        hasPendingPinSave = false
        pendingPin = nil
        // Still on the pinned page: the live title, or one that loaded after
        // the tap, wins over the one captured when the banner opened.
        let stillOnPage = PageTitle.sameDocument(pin.url, effectiveURL)
        let fallbackTitle = stillOnPage && !pageTitle.isEmpty ? pageTitle : pin.title
        let target = pinnedDestination
        let kind = pinSaveKind
        pinnedURL = pin.url

        pinSaveTask = Task(priority: .userInitiated) {
            // document.title is the browser tab name. WebKit's `title` is often
            // still the URL when the pin is saved.
            let live = stillOnPage ? await liveDocumentTitle(for: pin.url) : nil
            let titleToSave = PageTitle.headline(live ?? fallbackTitle, url: pin.url)
            // Decoupled task with userInitiated priority guarantees completion even if view/sheet is dismissed.
            do {
                let outcome = try await pinWriter.addTab(
                    url: pin.url,
                    title: titleToSave,
                    to: target.spaceId,
                    folderId: kind == .normal ? nil : target.folderId,
                    kind: kind
                )
                if outcome.fellBackToPinned {
                    showPinNotice(String(localized: "share.saved.fallback_pinned"), duration: 6.0)
                }
                // Pinned, the page belongs to the space.
                host?.pageWasPinned(self, url: pin.url)
            } catch {
                // It never reached the space, so the page is not its to give up.
                pinnedURL = nil
                showPinNotice("\(String(localized: "browser.pin_failed")) \(error.zenUserMessage)", duration: 6.0)
            }
        }
    }

    /// Runs one script in the page, or nil when it does not answer within
    /// `limit`. A web content process that died or a page that slept never
    /// calls back, and the caller must not wait on it.
    private func pageScriptAnswer(_ script: String, within limit: Duration) async -> String? {
        guard let webView else { return nil }
        let answer = ScriptAnswer()
        return await withCheckedContinuation { continuation in
            answer.wait(continuation)
            webView.evaluateJavaScript(script) { result, _ in
                let value = result as? String
                Task { @MainActor in answer.finish(value) }
            }
            Task { @MainActor in
                try? await Task.sleep(for: limit)
                answer.finish(nil)
            }
        }
    }

    /// The page's own `document.title`, or nil when the page does not answer
    /// within a second. A web content process that died or a page that slept
    /// never calls back, and the pin waiting on it must still save with the
    /// title it already has.
    private func liveDocumentTitle(for url: URL) async -> String? {
        let payload = await pageScriptAnswer(PageTitle.documentTitleScript, within: .seconds(1))
        return PageTitle.pickDocumentTitle(payload, url: url)
    }

    /// Test/await seam for the decoupled pin write; production never waits.
    func waitForPinSave() async {
        await pinSaveTask?.value
    }

    private func restartBannerDismissTimer(after seconds: Double = 5.0) {
        pinBannerDismissTask?.cancel()
        pinBannerDismissTask = Task {
            let nanoseconds = UInt64(seconds * 1_000_000_000)
            try? await Task.sleep(nanoseconds: nanoseconds)
            guard !Task.isCancelled else { return }
            commitPendingPinSave()
            withAnimation(.spring(response: 0.35, dampingFraction: 0.85)) {
                showPinBanner = false
            }
        }
    }

    // MARK: - Theme color

    /// The page's colour, as the top area and the bar use it. The
    /// pull-to-refresh spinner follows it as well: it has to contrast with the
    /// page behind it, not with the app's own theme.
    func setThemeColor(_ color: Color?) {
        // Read again on every scroll pause: an unchanged colour must not
        // restart the bar's colour animation.
        guard themeColor != color else { return }
        themeColor = color
        updateRefreshTint()
    }

    private func updateRefreshTint() {
        (webView as? MiniBrowserWebView)?.refreshControl?.tintColor = MiniBrowserRefresh.spinnerTint(
            pageIsDark: themeColor.map(\.isDarkBackground)
        )
    }

    /// The page's colour from its own answer, or none when the answer is not
    /// a colour this app reads.
    func updateThemeColor(from string: String?) {
        setThemeColor(Self.parsedThemeColor(string))
    }

    /// A colour named in the page's answer, or nil for one it does not name in
    /// a form this app reads.
    private static func parsedThemeColor(_ string: String?) -> Color? {
        guard let string = string?.trimmingCharacters(in: .whitespacesAndNewlines), !string.isEmpty else {
            return nil
        }
        if string.starts(with: "#") {
            return Color(hex: string)
        }
        if string.starts(with: "rgb") {
            return Color(cssRGB: string)
        }
        return nil
    }
}

/// Settles one script answer. The page's answer and the waiting limit can both
/// arrive, and a continuation may only be resumed once, so the first one wins.
private final class ScriptAnswer: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<String?, Never>?
    private var finished = false

    /// Takes the lookup's continuation. A lookup already settled resumes it
    /// with no answer.
    func wait(_ continuation: CheckedContinuation<String?, Never>) {
        lock.lock()
        if finished {
            lock.unlock()
            continuation.resume(returning: nil)
            return
        }
        self.continuation = continuation
        lock.unlock()
    }

    /// The page's answer, or nil for the limit. Later answers are dropped.
    func finish(_ answer: String?) {
        lock.lock()
        guard !finished else {
            lock.unlock()
            return
        }
        finished = true
        let waiting = continuation
        continuation = nil
        lock.unlock()
        waiting?.resume(returning: answer)
    }
}

/// Loads one suggest response. Failures throw; the model turns them into an empty list.
protocol SearchSuggestionFetching: Sendable {
    func fetch(_ url: URL) async throws -> Data
}

/// Ephemeral session: suggest requests do not send or store browser cookies.
struct LiveSearchSuggestionClient: SearchSuggestionFetching {
    /// A suggest answer is a short list; anything far bigger is not one.
    static let maxBodySize = 64 * 1024

    func fetch(_ url: URL) async throws -> Data {
        var request = URLRequest(url: url)
        request.timeoutInterval = 4
        request.setValue("application/json, text/javascript, */*", forHTTPHeaderField: "Accept")
        let (bytes, response) = try await SearchSuggestionSession.shared.bytes(for: request)
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }
        // The limit is enforced while the answer arrives, so a huge body is
        // never held in memory: a known length is refused before the first byte.
        guard http.expectedContentLength <= Int64(Self.maxBodySize) else {
            throw URLError(.dataLengthExceedsMaximum)
        }
        var data = Data(capacity: Self.maxBodySize)
        for try await byte in bytes {
            data.append(byte)
            guard data.count <= Self.maxBodySize else {
                throw URLError(.dataLengthExceedsMaximum)
            }
        }
        return data
    }
}

private enum SearchSuggestionSession {
    static let shared: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 4
        config.timeoutIntervalForResource = 4
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.httpShouldSetCookies = false
        config.httpCookieAcceptPolicy = .never
        return URLSession(configuration: config)
    }()
}
