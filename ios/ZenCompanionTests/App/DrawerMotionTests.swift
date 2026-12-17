import XCTest

@testable import ZenCompanion

/// The drawer's motion as numbers, without a view: how far it travels, where
/// the finger puts it, where it comes to rest, and how fast the spring starts.
final class DrawerMotionTests: XCTestCase {
    // MARK: - Travel

    func testTravelIsAshareOfTheWidth() {
        XCTAssertEqual(DrawerMotion.travel(forWidth: 402), 402 * 0.88, accuracy: 0.001)
        XCTAssertEqual(DrawerMotion.travel(forWidth: 390), 343.2, accuracy: 0.001)
    }

    func testTravelStopsOnAWideScreen() {
        XCTAssertEqual(DrawerMotion.travel(forWidth: 1024), 560)
        XCTAssertEqual(DrawerMotion.travel(forWidth: 640), 560)
        XCTAssertEqual(DrawerMotion.travel(forWidth: 636), 559.68, accuracy: 0.001)
    }

    func testNoTravelOnAZeroWidth() {
        XCTAssertEqual(DrawerMotion.travel(forWidth: 0), 0)
    }

    func testFullScreenTravelIsTheWholeWidth() {
        XCTAssertEqual(DrawerMotion.travel(forWidth: 402, fullScreen: true), 402)
        // No 560 cap on a wide screen: the spaces take all of it.
        XCTAssertEqual(DrawerMotion.travel(forWidth: 1024, fullScreen: true), 1024)
        XCTAssertEqual(DrawerMotion.travel(forWidth: 640, fullScreen: true), 640)
        XCTAssertEqual(DrawerMotion.travel(forWidth: 0, fullScreen: true), 0)
    }

    func testTravelWithoutFullScreenStaysTheShare() {
        XCTAssertEqual(DrawerMotion.travel(forWidth: 402, fullScreen: false), 402 * 0.88, accuracy: 0.001)
        XCTAssertEqual(DrawerMotion.travel(forWidth: 1024, fullScreen: false), 560)
        // The same as no flag at all, so existing callers keep their motion.
        XCTAssertEqual(
            DrawerMotion.travel(forWidth: 402, fullScreen: false),
            DrawerMotion.travel(forWidth: 402)
        )
    }

    /// Landscape keeps the sensor housing in the side insets, and the drawer is
    /// laid out inside them. Full screen the card has to clear them too, or a
    /// strip of the browser stays at the leading edge.
    func testFullScreenTravelClearsTheSideInsets() {
        // iPhone 17 in landscape: 874 points the window, 62 either side.
        XCTAssertEqual(DrawerMotion.travel(forWidth: 750, fullScreen: true, sideInsets: 124), 874)
        XCTAssertEqual(DrawerMotion.travel(forWidth: 402, fullScreen: true, sideInsets: 0), 402)
        // Nothing adds an inset that is not there, nor a negative one.
        XCTAssertEqual(DrawerMotion.travel(forWidth: 750, fullScreen: true, sideInsets: -10), 750)
    }

    func testSideInsetsLeaveTheShareAlone() {
        // With a strip of browser left on purpose, the insets change nothing.
        XCTAssertEqual(DrawerMotion.travel(forWidth: 750, fullScreen: false, sideInsets: 124), 560)
        XCTAssertEqual(
            DrawerMotion.travel(forWidth: 402, fullScreen: false, sideInsets: 124),
            DrawerMotion.travel(forWidth: 402)
        )
    }

    /// The card is the whole window in landscape, so past the safe area's
    /// trailing edge it travels the inset further and leaves the same strip.
    func testTrailingInsetLengthensTheShare() {
        XCTAssertEqual(DrawerMotion.travel(forWidth: 750, sideInsets: 124, trailingInset: 62), 622)
        XCTAssertEqual(DrawerMotion.travel(forWidth: 402, trailingInset: 0), DrawerMotion.travel(forWidth: 402))
        // Full screen already clears both insets: nothing on top of that.
        XCTAssertEqual(
            DrawerMotion.travel(forWidth: 750, fullScreen: true, sideInsets: 124, trailingInset: 62), 874
        )
    }

    // MARK: - Progress

    func testProgressFromClosedFollowsTheFinger() {
        let travel: CGFloat = 400
        XCTAssertEqual(DrawerMotion.progress(restingOpen: false, translation: 0, travel: travel), 0)
        XCTAssertEqual(DrawerMotion.progress(restingOpen: false, translation: 200, travel: travel), 0.5)
        XCTAssertEqual(
            DrawerMotion.progress(restingOpen: false, translation: 40, travel: travel), 0.1, accuracy: 0.001
        )
    }

    func testProgressFromClosedStaysWithinTheWay() {
        let travel: CGFloat = 400
        XCTAssertEqual(DrawerMotion.progress(restingOpen: false, translation: -100, travel: travel), 0)
        XCTAssertEqual(DrawerMotion.progress(restingOpen: false, translation: 600, travel: travel), 1)
    }

    func testProgressFromOpenFollowsTheFingerBack() {
        let travel: CGFloat = 400
        XCTAssertEqual(DrawerMotion.progress(restingOpen: true, translation: 0, travel: travel), 1)
        XCTAssertEqual(DrawerMotion.progress(restingOpen: true, translation: -200, travel: travel), 0.5)
    }

    func testProgressFromOpenStaysWithinTheWay() {
        let travel: CGFloat = 400
        XCTAssertEqual(DrawerMotion.progress(restingOpen: true, translation: 100, travel: travel), 1)
        XCTAssertEqual(DrawerMotion.progress(restingOpen: true, translation: -600, travel: travel), 0)
    }

    func testProgressWithoutTravelStaysWhereItRested() {
        XCTAssertEqual(DrawerMotion.progress(restingOpen: false, translation: 200, travel: 0), 0)
        XCTAssertEqual(DrawerMotion.progress(restingOpen: true, translation: -200, travel: 0), 1)
    }

    // MARK: - Coming to rest

    func testASlowReleaseFromClosedCommitsPastTheFraction() {
        XCTAssertFalse(DrawerMotion.settlesOpen(restingOpen: false, progress: 0.349, velocity: 0))
        XCTAssertTrue(DrawerMotion.settlesOpen(restingOpen: false, progress: 0.351, velocity: 0))
        XCTAssertFalse(DrawerMotion.settlesOpen(restingOpen: false, progress: 0, velocity: 0))
        XCTAssertTrue(DrawerMotion.settlesOpen(restingOpen: false, progress: 1, velocity: 0))
    }

    func testASlowReleaseFromOpenComesBackPastTheFraction() {
        XCTAssertFalse(DrawerMotion.settlesOpen(restingOpen: true, progress: 0.649, velocity: 0))
        XCTAssertTrue(DrawerMotion.settlesOpen(restingOpen: true, progress: 0.651, velocity: 0))
        XCTAssertFalse(DrawerMotion.settlesOpen(restingOpen: true, progress: 0, velocity: 0))
        XCTAssertTrue(DrawerMotion.settlesOpen(restingOpen: true, progress: 1, velocity: 0))
    }

    func testAFlickDecidesAgainstThePosition() {
        // A flick toward open opens even from the start of the way.
        XCTAssertTrue(DrawerMotion.settlesOpen(restingOpen: false, progress: 0.01, velocity: 400))
        // A flick toward closed closes even from the open position.
        XCTAssertFalse(DrawerMotion.settlesOpen(restingOpen: true, progress: 0.99, velocity: -400))
        // The flick overrides the resting state too.
        XCTAssertTrue(DrawerMotion.settlesOpen(restingOpen: true, progress: 0.5, velocity: 400))
        XCTAssertFalse(DrawerMotion.settlesOpen(restingOpen: false, progress: 0.5, velocity: -400))
    }

    // MARK: - Closing from the edge

    func testTheCloseEdgeZoneHugsTheDrawerInnerEdge() {
        let innerEdge: CGFloat = 300
        XCTAssertTrue(DrawerMotion.startsInCloseEdgeZone(x: 300, innerEdge: innerEdge))
        XCTAssertTrue(DrawerMotion.startsInCloseEdgeZone(x: 330, innerEdge: innerEdge))
        XCTAssertFalse(DrawerMotion.startsInCloseEdgeZone(x: 299.9, innerEdge: innerEdge))
        XCTAssertFalse(DrawerMotion.startsInCloseEdgeZone(x: 330.1, innerEdge: innerEdge))
    }

    func testThereIsNoCloseEdgeZoneWithoutADrawer() {
        XCTAssertFalse(DrawerMotion.startsInCloseEdgeZone(x: 0, innerEdge: 0))
    }

    func testAnOverswipePastTheFirstSpaceClosesTheDrawer() {
        XCTAssertFalse(DrawerMotion.overswipeCloses(overscroll: 59.9, velocity: 0))
        XCTAssertTrue(DrawerMotion.overswipeCloses(overscroll: 60, velocity: 0))
        // A fling toward closing closes at once; one back toward open keeps it.
        XCTAssertTrue(DrawerMotion.overswipeCloses(overscroll: 0, velocity: -400))
        XCTAssertFalse(DrawerMotion.overswipeCloses(overscroll: 80, velocity: 400))
    }

    // MARK: - The spring

    func testTheFingerSpeedCarriesOverInTravels() {
        XCTAssertEqual(DrawerMotion.startVelocity(velocity: 400, travel: 400, towardOpen: true), 1)
        XCTAssertEqual(DrawerMotion.startVelocity(velocity: -800, travel: 400, towardOpen: false), -2)
    }

    func testSpeedAwayFromTheTargetIsNotCarriedOver() {
        XCTAssertEqual(DrawerMotion.startVelocity(velocity: -400, travel: 400, towardOpen: true), 0)
        XCTAssertEqual(DrawerMotion.startVelocity(velocity: 400, travel: 400, towardOpen: false), 0)
    }

    func testTheStartSpeedIsCapped() {
        XCTAssertEqual(DrawerMotion.startVelocity(velocity: 4000, travel: 400, towardOpen: true), 8)
        XCTAssertEqual(DrawerMotion.startVelocity(velocity: -4000, travel: 400, towardOpen: false), -8)
        XCTAssertEqual(DrawerMotion.startVelocity(velocity: 400, travel: 0, towardOpen: true), 0)
    }

    func testTheSpringStartsWhereTheFingerLeftIt() {
        let step = DrawerMotion.spring(start: 0.3, velocity: 2, target: 1, time: 0)
        XCTAssertEqual(step.position, 0.3, accuracy: 0.0001)
        XCTAssertEqual(step.velocity, 2, accuracy: 0.0001)
    }

    func testTheGlideNeverPassesTheTarget() {
        // A fast flick close to the target would swing the spring past it;
        // the glide stops on the target instead. Both directions.
        for (start, target, sign) in [(CGFloat(0), CGFloat(1), CGFloat(1)), (1, 0, -1)] {
            for offset: CGFloat in [0, 0.4, 0.9] {
                for speed: CGFloat in [0, 2, 8] {
                    let from = start + offset * (target - start)
                    var time = 0.0
                    var arrived = false
                    while time < 2, !arrived {
                        let step = DrawerMotion.glide(start: from, velocity: sign * speed, target: target, time: time)
                        XCTAssertGreaterThanOrEqual(step.position, 0)
                        XCTAssertLessThanOrEqual(step.position, 1)
                        arrived = step.arrived
                        time += 1.0 / 120
                    }
                    XCTAssertTrue(arrived, "from \(from) at \(speed) never arrived")
                    let last = DrawerMotion.glide(start: from, velocity: sign * speed, target: target, time: time)
                    XCTAssertEqual(last.position, target)
                }
            }
        }
    }

    func testTheSpringComesToRestInAboutHalfASecondToASecond() {
        var time = 0.0
        while time < 3 {
            let step = DrawerMotion.spring(start: 1, velocity: 0, target: 0, time: time)
            if DrawerMotion.isAtRest(position: step.position, velocity: step.velocity, target: 0) { break }
            time += 1.0 / 120
        }
        XCTAssertGreaterThan(time, 0.5)
        XCTAssertLessThan(time, 1.2)
    }

    // MARK: - The launch

    /// "Open app to: New search" closes the spaces over the page without the
    /// glide: the drawer is simply where it ends up.
    @MainActor
    func testTheLaunchClosesTheDrawerWithoutAGlide() {
        let drawer = SpacesDrawer(isOpen: true)
        drawer.showRequestedPage(animated: false)
        XCTAssertFalse(drawer.isOpen)
        XCTAssertEqual(drawer.progress, 0)
        XCTAssertEqual(drawer.pageRequests, 1)
    }
}
