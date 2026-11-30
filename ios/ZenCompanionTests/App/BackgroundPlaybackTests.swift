import WebKit
import XCTest

@testable import ZenCompanion

@MainActor
final class BackgroundPlaybackTests: XCTestCase {
    func testApplyTurnsOnPlaybackFlags() {
        let configuration = WKWebViewConfiguration()
        XCTAssertFalse(configuration.allowsPictureInPictureMediaPlayback)
        BackgroundPlayback.apply(to: configuration)
        XCTAssertTrue(configuration.allowsInlineMediaPlayback)
        XCTAssertTrue(configuration.allowsPictureInPictureMediaPlayback)
        XCTAssertTrue(configuration.allowsAirPlayForMediaPlayback)
    }

    func testApplyAddsOneVisibilityScript() {
        let configuration = WKWebViewConfiguration()
        BackgroundPlayback.apply(to: configuration)
        XCTAssertEqual(configuration.userContentController.userScripts.count, 1)
        let script = configuration.userContentController.userScripts[0]
        XCTAssertEqual(script.source, BackgroundPlayback.visibilityScript)
        XCTAssertEqual(script.injectionTime, .atDocumentStart)
        XCTAssertFalse(script.isForMainFrameOnly)
    }

    func testScriptHidesThePageAndSwallowsTheEvents() {
        let script = BackgroundPlayback.visibilityScript
        for needle in [
            "visibilityState",
            "webkitVisibilityState",
            "'hidden', false",
            "'visible'",
            "visibilitychange",
            "webkitvisibilitychange",
            "stopImmediatePropagation",
        ] {
            XCTAssertTrue(script.contains(needle), "missing \(needle)")
        }
    }
}
