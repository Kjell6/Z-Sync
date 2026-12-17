import XCTest

@testable import ZenCompanion

/// The chrome's widths as numbers, without a view: the bar and dock stay a bar
/// on a wide window, the spaces keep the same column, and the address sheet
/// still reaches the glass when the phone lies sideways.
final class ChromeMetricsTests: XCTestCase {
    /// The widest iPhone upright (402 on an iPhone 17, 440 on the Max). A cap
    /// below this would narrow the bar on a phone held in portrait, which
    /// never looked any other way.
    private let widestPortraitPhone: CGFloat = 440
    /// The narrowest window the app runs in sideways, so the cap still leaves
    /// air on both sides rather than touching one.
    private let narrowestLandscapeWindow: CGFloat = 620

    // MARK: - The bar and the dock

    func testTheChromeStaysABarRatherThanAStrip() {
        XCTAssertGreaterThan(MiniBrowserChromeMetrics.maxWidth, widestPortraitPhone)
        XCTAssertLessThan(MiniBrowserChromeMetrics.maxWidth, narrowestLandscapeWindow)
    }

    func testTheSpacesKeepTheBrowsersColumn() {
        XCTAssertEqual(SpacesLayout.maxWidth, MiniBrowserChromeMetrics.maxWidth)
    }

    /// Sideways on an iPhone the spaces are the same column as upright: the
    /// drawer stops at its cap, never at 88% of a wide window.
    func testTheDrawerStopsAtItsCapSideways() {
        XCTAssertEqual(DrawerMotion.travel(forWidth: 750), DrawerMotion.maxTravel)
        XCTAssertGreaterThan(DrawerMotion.travel(forWidth: 750), widestPortraitPhone)
    }

    // MARK: - The address sheet

    /// An iPhone 17 sideways: a 874pt window whose browser pane is a 750pt
    /// strip between the sensor housing's 62pt insets.
    private let landscapePane = CGRect(x: 62, y: 0, width: 750, height: 382)
    /// The bar inside that pane: 560pt wide, centred.
    private let landscapeBar = CGRect(x: 157, y: 318, width: 560, height: 44)

    func testTheSheetSpansTheWindowSideways() {
        let width = MiniBrowserChromeMetrics.sheetWindowWidth(
            pane: landscapePane, windowWidth: 874
        )
        XCTAssertEqual(width, 874)
        let reach = MiniBrowserChromeMetrics.sheetReach(
            barFrame: landscapeBar, windowWidth: width
        )
        XCTAssertEqual(reach.leading, 157)
        XCTAssertEqual(reach.trailing, 874 - 717)
    }

    /// Upright the pane is the window, so the sheet covers the bar's own margin
    /// and nothing more: the same 16pt either side as before.
    func testTheSheetKeepsThePortraitMargin() {
        let pane = CGRect(x: 0, y: 0, width: 402, height: 778)
        let width = MiniBrowserChromeMetrics.sheetWindowWidth(pane: pane, windowWidth: 402)
        XCTAssertEqual(width, 402)
        let bar = CGRect(x: 16, y: 700, width: 370, height: 44)
        let reach = MiniBrowserChromeMetrics.sheetReach(barFrame: bar, windowWidth: width)
        XCTAssertEqual(reach.leading, 16)
        XCTAssertEqual(reach.trailing, 16)
    }

    /// The browser in a sheet narrower than the window keeps its own edges:
    /// the sheet under the bar must not spill onto the page behind it.
    func testANarrowerPaneKeepsItsOwnWidth() {
        let pane = CGRect(x: 100, y: 120, width: 700, height: 500)
        XCTAssertEqual(
            MiniBrowserChromeMetrics.sheetWindowWidth(pane: pane, windowWidth: 874), 700
        )
    }

    func testNoMeasurementReachesNowhere() {
        let none = MiniBrowserChromeMetrics.SheetReach(leading: 0, trailing: 0)
        XCTAssertEqual(MiniBrowserChromeMetrics.sheetReach(barFrame: .zero, windowWidth: 874), none)
        XCTAssertEqual(
            MiniBrowserChromeMetrics.sheetReach(barFrame: landscapeBar, windowWidth: 0), none
        )
        XCTAssertEqual(
            MiniBrowserChromeMetrics.sheetWindowWidth(pane: .zero, windowWidth: 874), 0
        )
        XCTAssertEqual(
            MiniBrowserChromeMetrics.sheetWindowWidth(pane: landscapePane, windowWidth: 0), 750
        )
    }

    // MARK: - Minimal mode

    /// The ordinary chrome is the two rows and the air between them; minimal
    /// mode keeps the dock alone, so the page gets exactly the bar's height
    /// back (44pt row + 8pt spacing).
    func testTheMinimalChromeIsTheDockAlone() {
        XCTAssertEqual(
            MiniBrowserChromeMetrics.height(minimal: false),
            MiniBrowserChromeMetrics.navBarHeight
                + MiniBrowserChromeMetrics.rowSpacing
                + MiniBrowserChromeMetrics.dockHeight
        )
        XCTAssertEqual(
            MiniBrowserChromeMetrics.height(minimal: true),
            MiniBrowserChromeMetrics.dockHeight
        )
        XCTAssertEqual(
            MiniBrowserChromeMetrics.height(minimal: false)
                - MiniBrowserChromeMetrics.height(minimal: true),
            MiniBrowserChromeMetrics.navBarHeight + MiniBrowserChromeMetrics.rowSpacing
        )
    }

    func testTheClearanceFollowsTheChromeOnScreen() {
        XCTAssertEqual(
            MiniBrowserChromeMetrics.height(minimal: false, above: 20),
            MiniBrowserChromeMetrics.height(minimal: false) + 20
        )
        XCTAssertEqual(
            MiniBrowserChromeMetrics.height(minimal: true, above: 20),
            MiniBrowserChromeMetrics.dockHeight + 20
        )
    }

    /// A toast keeps its old 132pt over the normal chrome; over the dock alone
    /// it sits 80pt up on an iPhone with a home indicator (20 + 44 + 16).
    func testToastsFollowTheChromeOnScreen() {
        XCTAssertEqual(MiniBrowserChromeMetrics.toastLift(minimal: false, bottomPadding: 20), 132)
        XCTAssertEqual(
            MiniBrowserChromeMetrics.toastLift(minimal: true, bottomPadding: 20),
            20 + MiniBrowserChromeMetrics.dockHeight + MiniBrowserChromeMetrics.toastAir
        )
    }
}

/// The chrome's drag rule, apart from the gesture: what the top bar and the
/// dock each read from a finger.
final class BrowserChromeGestureTests: XCTestCase {
    func testSidewaysDragsSwitchPages() {
        XCTAssertEqual(
            BrowserChromeGestures.classify(CGSize(width: -60, height: 10), allowsUp: true),
            .sideways
        )
        XCTAssertEqual(
            BrowserChromeGestures.classify(CGSize(width: 60, height: -10), allowsUp: true),
            .sideways
        )
    }

    /// Upwards pulls the pages up only where that is allowed: not on the dock
    /// over the overview, where the page is already on its card.
    func testUpwardsOnlyPullsWhereItIsAllowed() {
        let up = CGSize(width: 4, height: -60)
        XCTAssertEqual(BrowserChromeGestures.classify(up, allowsUp: true), .up)
        XCTAssertEqual(BrowserChromeGestures.classify(up, allowsUp: false), .none)
    }

    func testAShallowDragIsNothingYet() {
        XCTAssertEqual(
            BrowserChromeGestures.classify(CGSize(width: 10, height: 9), allowsUp: true),
            .none
        )
        // Downwards is never a pull; it is not sideways either.
        XCTAssertEqual(
            BrowserChromeGestures.classify(CGSize(width: -9, height: 10), allowsUp: true),
            .none
        )
    }
}
