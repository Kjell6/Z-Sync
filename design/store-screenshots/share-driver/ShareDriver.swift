import XCTest

/// Shares the page open in Safari with Tara and stops on Tara's sheet. The
/// picture is kept as an attachment: once the test ends, Safari is gone.
final class ShareDriver: XCTestCase {
    @MainActor
    func testShare() throws {
        continueAfterFailure = false
        let safari = XCUIApplication(bundleIdentifier: "com.apple.mobilesafari")
        safari.launch()
        safari.open(URL(string: "http://127.0.0.1:8765/okerlo.com/")!)
        XCTAssertTrue(safari.webViews.staticTexts["ochre"].waitForExistence(timeout: 30))
        sleep(2)

        let share = safari.buttons["ShareButton"].firstMatch
        if !share.waitForExistence(timeout: 3) {
            let more = safari.buttons["MoreMenuButton"].firstMatch
            if more.exists { more.tap() }
        }
        if !share.waitForExistence(timeout: 5) { print(safari.debugDescription) }
        share.tap()

        let tara = safari.cells.matching(NSPredicate(format: "label CONTAINS[c] 'Tara'")).firstMatch
        if !tara.waitForExistence(timeout: 10) { print(safari.debugDescription) }
        tara.tap()

        let pin = safari.buttons["Pin Tab"].firstMatch
        if !pin.waitForExistence(timeout: 15) { print(safari.debugDescription) }
        XCTAssertTrue(pin.exists)
        sleep(3)
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot(), quality: .original)
        picture.name = "share"
        picture.lifetime = .keepAlways
        add(picture)
    }
}
