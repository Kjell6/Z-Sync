import XCTest

@testable import ZenCompanion

final class PopupBlockingTests: XCTestCase {
    private let page = URL(string: "https://www.example.com/article")!
    private let otherSite = URL(string: "https://news.org/story")!
    private let sameSite = URL(string: "https://shop.example.com/offer")!

    // MARK: - Popups

    func testUntappedUnsizedCrossSitePopupIsBlocked() {
        XCTAssertTrue(
            PopupBlocking.blocksPopup(
                linkTapped: false,
                from: page,
                to: otherSite,
                sized: false
            )
        )
    }

    func testTappedPopupOpens() {
        XCTAssertFalse(
            PopupBlocking.blocksPopup(
                linkTapped: true,
                from: page,
                to: otherSite,
                sized: false
            )
        )
    }

    func testSizedCrossSitePopupOpens() {
        // Sign-in and payment windows are sized: the page means them.
        XCTAssertFalse(
            PopupBlocking.blocksPopup(
                linkTapped: false,
                from: page,
                to: otherSite,
                sized: true
            )
        )
    }

    func testSameSitePopupOpens() {
        XCTAssertFalse(
            PopupBlocking.blocksPopup(
                linkTapped: false,
                from: page,
                to: sameSite,
                sized: false
            )
        )
    }

    func testPopupWithoutAHostOpens() {
        // `about:blank` and `data:` windows have no host to compare.
        for raw in ["about:blank", "data:text/plain,hi"] {
            XCTAssertFalse(
                PopupBlocking.blocksPopup(
                    linkTapped: false,
                    from: page,
                    to: URL(string: raw)!,
                    sized: false
                ),
                raw
            )
        }
    }

    func testPopupWithoutAPageHostOpens() {
        XCTAssertFalse(
            PopupBlocking.blocksPopup(
                linkTapped: false,
                from: nil,
                to: otherSite,
                sized: false
            )
        )
    }

    func testRootDotDoesNotMakeAnotherSite() {
        // The trailing dot is the DNS root, not a different host.
        XCTAssertFalse(
            PopupBlocking.blocksPopup(
                linkTapped: false,
                from: URL(string: "https://www.example.com./")!,
                to: URL(string: "https://shop.example.com/")!,
                sized: false
            )
        )
    }

    func testAddressesAreComparedWholeInsteadOfByTheirLastLabels() {
        // The last labels of an IPv4 address are not a site suffix: the two
        // networks are different sites.
        XCTAssertTrue(
            PopupBlocking.blocksPopup(
                linkTapped: false,
                from: URL(string: "http://192.168.0.1/")!,
                to: URL(string: "http://10.0.0.1/")!,
                sized: false
            )
        )
        XCTAssertFalse(
            PopupBlocking.blocksPopup(
                linkTapped: false,
                from: URL(string: "http://192.168.0.1/")!,
                to: URL(string: "http://192.168.0.1/admin")!,
                sized: false
            )
        )
        XCTAssertTrue(
            PopupBlocking.blocksPopup(
                linkTapped: false,
                from: URL(string: "http://[2001:db8::1]/")!,
                to: URL(string: "http://[2001:db8::2]/")!,
                sized: false
            )
        )
        XCTAssertFalse(
            PopupBlocking.blocksPopup(
                linkTapped: false,
                from: URL(string: "http://[2001:db8::1]/")!,
                to: URL(string: "http://[2001:db8::1]/other")!,
                sized: false
            )
        )
    }

    // MARK: - Redirects

    /// A loaded page that leaves the app alone for long enough.
    private func blocksRedirect(
        from page: URL?,
        to target: URL,
        navigationInFlight: Bool = false,
        pageFinishedAt: CFTimeInterval = 90,
        lastTouchAt: CFTimeInterval = 90,
        appLoadAt: CFTimeInterval = 90,
        now: CFTimeInterval = 100
    ) -> Bool {
        PopupBlocking.blocksRedirect(
            from: page,
            to: target,
            navigationInFlight: navigationInFlight,
            pageFinishedAt: pageFinishedAt,
            lastTouchAt: lastTouchAt,
            appLoadAt: appLoadAt,
            now: now
        )
    }

    func testSettledRedirectToAnotherSiteIsBlocked() {
        XCTAssertTrue(blocksRedirect(from: page, to: otherSite))
    }

    func testRedirectWhileLoadingOpens() {
        XCTAssertFalse(
            blocksRedirect(from: page, to: otherSite, navigationInFlight: true)
        )
    }

    func testRedirectRightAfterPageFinishedOpens() {
        XCTAssertFalse(
            blocksRedirect(from: page, to: otherSite, pageFinishedAt: 98)
        )
    }

    func testRedirectAtTheSettleBoundaryOpens() {
        XCTAssertFalse(
            blocksRedirect(from: page, to: otherSite, pageFinishedAt: 100 - PopupBlocking.settleTime)
        )
    }

    func testRedirectAfterARecentTouchOpens() {
        XCTAssertFalse(
            blocksRedirect(from: page, to: otherSite, lastTouchAt: 98)
        )
    }

    func testRedirectAtTheTouchBoundaryOpens() {
        XCTAssertFalse(
            blocksRedirect(from: page, to: otherSite, lastTouchAt: 100 - PopupBlocking.touchWindow)
        )
    }

    func testRedirectAfterARecentAppLoadOpens() {
        XCTAssertFalse(
            blocksRedirect(from: page, to: otherSite, appLoadAt: 98)
        )
    }

    func testRedirectAtTheAppLoadBoundaryOpens() {
        XCTAssertFalse(
            blocksRedirect(from: page, to: otherSite, appLoadAt: 100 - PopupBlocking.touchWindow)
        )
    }

    func testRedirectOnTheSameSiteOpens() {
        XCTAssertFalse(blocksRedirect(from: page, to: sameSite))
    }

    func testRedirectBeforeAnyPageFinishedOpens() {
        XCTAssertFalse(
            blocksRedirect(from: page, to: otherSite, pageFinishedAt: 0)
        )
    }

    func testRedirectWithoutAHostOpens() {
        XCTAssertFalse(
            blocksRedirect(from: page, to: URL(string: "about:blank")!)
        )
    }

    func testRedirectWithoutAPageHostOpens() {
        XCTAssertFalse(blocksRedirect(from: nil, to: otherSite))
    }

    func testConstants() {
        XCTAssertEqual(PopupBlocking.touchWindow, 5)
        XCTAssertEqual(PopupBlocking.settleTime, 3)
    }
}
