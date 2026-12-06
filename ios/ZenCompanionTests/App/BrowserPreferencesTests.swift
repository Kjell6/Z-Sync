import XCTest

@testable import ZenCompanion

/// The settings that steer the browser: page zoom, request desktop site and
/// link previews. The values are read from the same store the settings sheet
/// writes, so what the reader picks is what a page starts with.
@MainActor
final class BrowserPreferencesTests: XCTestCase {
    func testPageZoomReadsTheStoredLevel() {
        let preferences = FakePreferences()
        XCTAssertEqual(PageZoomSetting.stored(in: preferences), 1, accuracy: 0.001)

        preferences.setString("150", PreferenceKeys.pageZoom, scope: .standard)
        XCTAssertEqual(PageZoomSetting.stored(in: preferences), 1.5, accuracy: 0.001)
    }

    func testPageZoomFallsBackToDefaultForUnusableValues() {
        let preferences = FakePreferences()
        // No longer offered, and no number at all: both read as 100%.
        preferences.setString("120", PreferenceKeys.pageZoom, scope: .standard)
        XCTAssertEqual(PageZoomSetting.stored(in: preferences), 1, accuracy: 0.001)

        preferences.setString("large", PreferenceKeys.pageZoom, scope: .standard)
        XCTAssertEqual(PageZoomSetting.stored(in: preferences), 1, accuracy: 0.001)
    }

    func testEveryOfferedZoomLevelFitsTheBrowserLimits() {
        for level in SettingsModel.pageZoomLevels {
            let zoom = PageZoomSetting.zoom(percent: level)
            XCTAssertEqual(zoom, Double(level) / 100, accuracy: 0.001)
            XCTAssertGreaterThanOrEqual(zoom, MiniBrowserTools.zoomMin)
            XCTAssertLessThanOrEqual(zoom, MiniBrowserTools.zoomMax)
        }
    }

    func testLinkPreviewsAreOnUntilStoredOff() {
        let preferences = FakePreferences()
        XCTAssertTrue(LinkPreviewsSetting.enabled(in: preferences))

        preferences.setBool(true, PreferenceKeys.linkPreviews, scope: .standard)
        XCTAssertTrue(LinkPreviewsSetting.enabled(in: preferences))

        preferences.setBool(false, PreferenceKeys.linkPreviews, scope: .standard)
        XCTAssertFalse(LinkPreviewsSetting.enabled(in: preferences))
    }

    func testANewPageStartsWithTheReaderSettings() {
        let preferences = FakePreferences()
        preferences.setString("175", PreferenceKeys.pageZoom, scope: .standard)
        preferences.setBool(true, PreferenceKeys.requestDesktopSite, scope: .standard)

        let model = MiniBrowserModel(initialURL: nil, preferences: preferences)

        XCTAssertEqual(model.pageZoom, 1.75, accuracy: 0.001)
        XCTAssertTrue(model.requestsDesktopSite)
        XCTAssertTrue(model.linkPreviewsEnabled)
    }

    func testEveryOfferedZoomLevelReachesAnOpenPageAsItIs() {
        let model = MiniBrowserModel(initialURL: nil, preferences: FakePreferences())

        for level in SettingsModel.pageZoomLevels {
            model.applyPageZoomSetting(PageZoomSetting.zoom(percent: level))
            XCTAssertEqual(model.pageZoom, Double(level) / 100, accuracy: 0.001)
            XCTAssertEqual(MiniBrowserTools.zoomPercentLabel(model.pageZoom), "\(level)%")
        }
    }

    func testGlobalZoomChangeOnlyMovesPagesThatStillFollowedIt() {
        // A page still on the previous global level was following it.
        let follower = PageZoomSetting.zoom(following: 1, to: 1.5, page: 1)
        XCTAssertEqual(follower ?? 0, 1.5, accuracy: 0.001)

        // A page the reader zoomed from its own page menu has an override.
        XCTAssertNil(PageZoomSetting.zoom(following: 1, to: 1.5, page: 0.5))

        // The level itself is not re-quantised on the way in.
        let exact = PageZoomSetting.zoom(following: 1, to: 0.85, page: 1)
        XCTAssertEqual(exact ?? 0, 0.85, accuracy: 0.001)
    }
}
