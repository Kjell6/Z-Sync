// Adapted from Leo9481's Tara Browser fork (MIT).
import WebKit

/// Runs the shared page-translation script with a JavaScript namespace of its
/// own, so the page's scripts cannot see or change the script's globals. The
/// DOM it writes is shared: the page's own scripts can still read translated
/// text and attributes, exactly as a reader can.
///
/// Native is only a text translator here: the script decides what to send and
/// when, and this type carries the calls and answers of that interface.
@MainActor
final class PageTranslationScriptRunner: PageTranslationScripting {
    /// The world the script and its messages live in.
    static let world = WKContentWorld.world(name: PageTranslationMessage.worldName)

    /// The page whose script this runs; nil while the page sleeps.
    weak var webView: WKWebView?

    /// Read once from the bundle, which flattens resources to its root.
    private var source: String?

    func prepare() async throws -> PageTranslationPreparation {
        guard let webView else { throw PageTranslationScriptError.noPage }
        try await inject(into: webView)
        let answer = try await webView.callAsyncJavaScript(
            "return window.__zTranslate.prepare();",
            arguments: [:],
            in: nil,
            contentWorld: Self.world
        )
        guard let answer = answer as? [String: Any] else { throw PageTranslationScriptError.badAnswer }
        return PageTranslationPreparation(
            language: answer["lang"] as? String,
            sample: answer["sample"] as? String ?? "",
            count: answer["count"] as? Int ?? 0
        )
    }

    @discardableResult
    func begin(run: Int, maxInFlight: Int) async throws -> Int {
        guard let webView else { throw PageTranslationScriptError.noPage }
        // A run only starts on a page `prepare()` read, which also delivered
        // the script; a page that navigated meanwhile has neither.
        let answer = try await webView.callAsyncJavaScript(
            "if (!window.__zTranslate) throw new Error('no page translation script');"
                + " return window.__zTranslate.begin({ run: run, maxInFlight: maxInFlight });",
            arguments: ["run": run, "maxInFlight": maxInFlight],
            in: nil,
            contentWorld: Self.world
        )
        guard let answer = answer as? [String: Any] else { throw PageTranslationScriptError.badAnswer }
        return answer["visible"] as? Int ?? 0
    }

    @discardableResult
    func deliver(run: Int, request: Int, items: [(index: Int, text: String?)]) async throws -> Int {
        guard let webView, !items.isEmpty else { return 0 }
        // One call per hop: the pairs the engine answered together go to the
        // page together, and the page answers how many of them it wrote.
        let answer = try await webView.callAsyncJavaScript(
            "if (!window.__zTranslate) return 0;"
                + " return window.__zTranslate.deliver(run, request, items);",
            arguments: [
                "run": run,
                "request": request,
                "items": items.map { item -> [Any] in
                    let text: Any = item.text.map { $0 as Any } ?? NSNull()
                    return [item.index, text]
                },
            ],
            in: nil,
            contentWorld: Self.world
        )
        return (answer as? NSNumber)?.intValue ?? 0
    }

    func restore() async throws {
        guard let webView else { return }
        // Guarded in the page: a document that never translated has no script
        // in its world, and a new document replaced the one that had it.
        _ = try await webView.callAsyncJavaScript(
            "return window.__zTranslate ? window.__zTranslate.restore() : 0;",
            arguments: [:],
            in: nil,
            contentWorld: Self.world
        )
    }

    @discardableResult
    func eager() async throws -> Int {
        guard let webView else { return 0 }
        // A document that never translated has no script, and one written
        // before `eager` existed has none to call: both leave the run lazy.
        let answer = try await webView.callAsyncJavaScript(
            "return window.__zTranslate && window.__zTranslate.eager"
                + " ? window.__zTranslate.eager() : 0;",
            arguments: [:],
            in: nil,
            contentWorld: Self.world
        )
        return (answer as? NSNumber)?.intValue ?? 0
    }

    /// The site this page belongs to, for the browser's translation cache: the
    /// host of the address the web view is showing, lowercased.
    var site: String? { webView?.url?.host?.lowercased() }

    /// On demand, and once per document: nothing runs on a page the reader
    /// never asked to translate. The script keeps one instance when it is
    /// evaluated again.
    private func inject(into webView: WKWebView) async throws {
        if source == nil {
            guard let url = Bundle.main.url(forResource: "page-translation", withExtension: "js"),
                  let text = try? String(contentsOf: url, encoding: .utf8) else {
                throw PageTranslationScriptError.missingScript
            }
            source = text
        }
        guard let source else { throw PageTranslationScriptError.missingScript }
        try await Self.evaluate(source, in: webView)
    }

    /// `evaluateJavaScript(_:in:in:)` otherwise returns nothing and answers
    /// later: the script must be in place before `prepare()` runs.
    private static func evaluate(_ source: String, in webView: WKWebView) async throws {
        try await withCheckedThrowingContinuation { continuation in
            webView.evaluateJavaScript(source, in: nil, in: world) { result in
                switch result {
                case .success:
                    continuation.resume()
                case .failure(let error):
                    continuation.resume(throwing: error)
                }
            }
        }
    }
}

/// Receives what the page script reports while a page is translated. The
/// handler itself lives on the page's content controller, in the script's own
/// world.
final class PageTranslationHandler: NSObject, WKScriptMessageHandler {
    private weak var translator: PageTranslator?

    init(translator: PageTranslator) {
        self.translator = translator
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        // WebKit calls this on the main thread, and the messages have to reach
        // the translator in the order the script posted them: no task per
        // message. A `route` message is not the translator's business.
        MainActor.assumeIsolated {
            guard let translator else { return }
            if let ask = PageTranslationMessage.textRequest(from: message.body) {
                // The site is the frame's own, not the web view's address,
                // which may already show the next document mid-navigation.
                translator.receive(ask, site: message.frameInfo.request.url?.host?.lowercased())
            } else if let ready = PageTranslationMessage.ready(from: message.body) {
                translator.receive(ready)
            }
        }
    }
}
