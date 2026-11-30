import WebKit
import XCTest

@testable import ZenCompanion

@MainActor
final class BackgroundPlaybackTests: XCTestCase {
    func testApplyTurnsOnPlaybackFlags() {
        let configuration = WKWebViewConfiguration()
        // Start from the opposite of what apply sets, whatever WebKit's defaults are.
        configuration.allowsInlineMediaPlayback = false
        configuration.allowsPictureInPictureMediaPlayback = false
        configuration.allowsAirPlayForMediaPlayback = false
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
