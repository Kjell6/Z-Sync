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

    func testHTTPSOnlyKeepsTheWayBackAndTheLoopGuard() {
        var cleaner = LinkCleaner()
        let plain = "http://example.com/a?fbclid=1"
        XCTAssertEqual(cleaner.cleaned(plain, now: start) { _ in true }, "http://example.com/a")
        // HTTPS-only sends it back over https://: still the same address.
        XCTAssertNil(cleaner.cleaned("https://example.com/a?fbclid=1", now: start) { _ in true })
        XCTAssertEqual(cleaner.original(of: "https://example.com/a") { _ in false }, plain)
    }

    func testWithoutBlockingOnlyTheSamePageComesBack() {
        var cleaner = LinkCleaner()
        let wrapper = "https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com%2F"
        XCTAssertEqual(cleaner.cleaned(wrapper, now: start) { _ in true }, "https://example.com/")
        // Reload without blocking: the redirect link would leave the page.
        XCTAssertNil(cleaner.original(of: "https://example.com/", samePageOnly: true) { _ in false })
        XCTAssertEqual(cleaner.original(of: "https://example.com/") { _ in false }, wrapper)
        XCTAssertEqual(cleaner.cleaned(tracked, now: start) { _ in true }, clean)
        XCTAssertEqual(cleaner.original(of: clean, samePageOnly: true) { _ in false }, tracked)
    }

    func testARedirectLinkOnItsOwnSiteIsNotTheSamePage() {
        var cleaner = LinkCleaner()
        let wrapper = "https://www.google.com/url?q=https%3A%2F%2Fwww.google.com%2Fsearch%3Fq%3Dcats"
        XCTAssertEqual(cleaner.cleaned(wrapper, now: start) { _ in true }, "https://www.google.com/search?q=cats")
        XCTAssertNil(cleaner.original(of: "https://www.google.com/search?q=cats", samePageOnly: true) { _ in false })
        // A wrapper that leads to its own path is still a wrapper.
        let samePath = "https://www.google.com/url?q=https%3A%2F%2Fwww.google.com%2Furl%3Ffoo%3Dbar"
        XCTAssertEqual(cleaner.cleaned(samePath, now: start) { _ in true }, "https://www.google.com/url?foo=bar")
        XCTAssertNil(cleaner.original(of: "https://www.google.com/url?foo=bar", samePageOnly: true) { _ in false })
    }

    func testABlockedCleaningIsJudgedAnew() {
        var cleaner = LinkCleaner()
        XCTAssertEqual(cleaner.cleaned(tracked, now: start) { _ in true }, clean)
        cleaner.forget()
        XCTAssertEqual(cleaner.cleaned(tracked, now: start) { _ in true }, clean)
    }

    func testAnIPv6HostIsReadAsURLGivesIt() {
        let address = "https://[2001:db8::1]:8443/a?fbclid=1"
        XCTAssertEqual(LinkCleaning.host(address), URL(string: address)?.host)
        XCTAssertEqual(LinkCleaning.host("https://user@example.com:443/a"), "example.com")
    }

    func testTheBypassFollowsOnlyTheUpgradeToHTTPS() {
        XCTAssertTrue(LinkCleaner.sameOrUpgraded("https://example.com/a", "https://example.com/a#x"))
        XCTAssertTrue(LinkCleaner.sameOrUpgraded("http://example.com/a", "https://example.com/a"))
        XCTAssertFalse(LinkCleaner.sameOrUpgraded("https://example.com/a", "http://example.com/a"))
    }
}
