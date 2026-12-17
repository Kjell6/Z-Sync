import XCTest

@testable import ZenCompanion

final class LinkCleaningTests: XCTestCase {
    /// The cases both apps share: `shared/contract/protection/link-cleaning.json`.
    func testLinkCleaningFollowsTheSharedCases() throws {
        let cases = try XCTUnwrap(ContractFixtures.json("link-cleaning")["cases"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for entry in cases {
            let name = entry["name"] as? String ?? "?"
            XCTAssertEqual(LinkCleaning.clean(try XCTUnwrap(entry["url"] as? String)), entry["expect"] as? String, name)
        }
    }

    private let tracked = "https://example.com/a?fbclid=1"
    private let clean = "https://example.com/a"
    private let start = Date(timeIntervalSince1970: 1_000_000)

    func testATrackedLinkLoadsCleaned() {
        var cleaner = LinkCleaner()
        XCTAssertEqual(cleaner.cleaned(tracked, now: start) { _ in true }, clean)
        XCTAssertNil(cleaner.cleaned(clean, now: start) { _ in true })
    }

    func testASiteWithBlockingOffIsLeftAlone() {
        var cleaner = LinkCleaner()
        XCTAssertNil(cleaner.cleaned(tracked, now: start) { $0 != "example.com" })
        // The page behind a redirect counts too.
        XCTAssertNil(cleaner.cleaned("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2F", now: start) { $0 != "example.com" })
    }

    func testASiteThatSendsTheReaderBackGetsTheTrackedAddress() {
        var cleaner = LinkCleaner()
        XCTAssertEqual(cleaner.cleaned(tracked, now: start) { _ in true }, clean)
        // The site redirects to the tracked address again: it loads as it is.
        XCTAssertNil(cleaner.cleaned(tracked, now: start.addingTimeInterval(1)) { _ in true })
        // Later, the same link is cleaned again.
        XCTAssertEqual(cleaner.cleaned(tracked, now: start.addingTimeInterval(60)) { _ in true }, clean)
    }

    func testTurningBlockingOffBringsBackTheLinkAsItWas() {
        var cleaner = LinkCleaner()
        XCTAssertEqual(cleaner.cleaned(tracked, now: start) { _ in true }, clean)
        // Still on: the page stays.
        XCTAssertNil(cleaner.original(of: clean + "#top") { _ in true })
        // Off for the site: the original loads, and is let through once.
        XCTAssertEqual(cleaner.original(of: clean + "#top") { _ in false }, tracked)
        XCTAssertNil(cleaner.cleaned(tracked, now: start.addingTimeInterval(60)) { _ in true })
        XCTAssertEqual(cleaner.cleaned(tracked, now: start.addingTimeInterval(61)) { _ in true }, clean)
    }

    func testAnotherPageHasNoOriginalToGoBackTo() {
        var cleaner = LinkCleaner()
        XCTAssertEqual(cleaner.cleaned(tracked, now: start) { _ in true }, clean)
        XCTAssertNil(cleaner.original(of: "https://other.example/") { _ in false })
        var fresh = LinkCleaner()
        XCTAssertNil(fresh.original(of: clean) { _ in false })
    }
}
