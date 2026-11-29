// Adapted from Leo9481's Z-Sync fork (MIT).
import WebKit

/// Runs the shared page-translation script with a JavaScript namespace of its
/// own, so the page's scripts cannot see or change the script's globals. The
/// DOM it writes is shared: the page's own scripts can still read translated
/// text and attributes, exactly as a reader can.
@MainActor
final class PageTranslationScriptRunner: PageTranslationScripting {
    /// The world the script and its messages live in.
    static let world = WKContentWorld.world(name: PageTranslationMessage.worldName)

    /// The page whose script this runs; nil while the page sleeps.
    weak var webView: WKWebView?

    /// Read once from the bundle, which flattens resources to its root.
    private var source: String?

    func start() async throws -> PageTextSnapshot {
        guard let webView else { throw PageTranslationScriptError.noPage }
        try await inject(into: webView)
        let answer = try await webView.callAsyncJavaScript(
            "return window.__zTranslate.start();",
            arguments: [:],
            in: nil,
            contentWorld: Self.world
        )
        guard let snapshot = PageTranslationMessage.snapshot(from: answer) else {
            throw PageTranslationScriptError.badAnswer
        }
        return snapshot
    }

    func apply(_ results: [PageTextResult]) async throws -> Int {
        guard let webView, !results.isEmpty else { return 0 }
        let answer = try await webView.callAsyncJavaScript(
            "return window.__zTranslate.apply(results);",
            arguments: ["results": results.map { ["id": $0.id, "text": $0.text, "source": $0.source] }],
            in: nil,
            contentWorld: Self.world
        )
        // The script answers how many results it wrote. A page that took none
        // of them had already changed that text, and that is not a write.
        return (answer as? NSNumber)?.intValue ?? 0
    }

    func restore() async throws {
        guard let webView else { return }
        // Asked first: a page that never translated has nothing to restore, and
        // the script is not even in its world.
        let active = try await webView.callAsyncJavaScript(
            "return !!(window.__zTranslate && window.__zTranslate.isActive());",
            arguments: [:],
            in: nil,
            contentWorld: Self.world
        )
        guard (active as? Bool) == true else { return }
        _ = try await webView.callAsyncJavaScript(
            "return window.__zTranslate.restore();",
            arguments: [:],
            in: nil,
            contentWorld: Self.world
        )
    }

    func fill() async throws {
        guard let webView else { return }
        // The answer is how many units the page posted, and those arrive as
        // messages of their own: only the call itself matters here.
        _ = try await webView.callAsyncJavaScript(
            "return window.__zTranslate.fill();",
            arguments: [:],
            in: nil,
            contentWorld: Self.world
        )
    }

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
    /// later: the script must be in place before `start()` runs.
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
        // the queue in the order the script posted them: no task per message.
        MainActor.assumeIsolated {
            guard let translator else { return }
            if let units = PageTranslationMessage.units(from: message.body) {
                translator.receive(units: units)
            } else if let drop = PageTranslationMessage.drop(from: message.body) {
                translator.drop(ids: drop.ids, seq: drop.seq)
            }
        }
    }
}
