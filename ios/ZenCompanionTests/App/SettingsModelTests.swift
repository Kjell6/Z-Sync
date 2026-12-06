import XCTest

@testable import ZenCompanion

@MainActor
final class SettingsModelTests: XCTestCase {
    private func makeModel(_ preferences: FakePreferences) -> SettingsModel {
        SettingsModel(
            searchEngine: FakeSettingsSearchEngine(),
            preferences: preferences,
            signerOut: FakeSignerOut()
        )
    }

    // MARK: - Launch destination

    func testLaunchDestinationIsTheTabSwitcherByDefaultAndPersists() {
        let prefs = FakePreferences()
        let model = makeModel(prefs)
        XCTAssertEqual(model.launchDestination, .tabs)

        model.launchDestination = .lastTab

        XCTAssertEqual(prefs.string(PreferenceKeys.launchDestination, scope: .standard), "last_tab")
        XCTAssertEqual(makeModel(prefs).launchDestination, .lastTab)
    }

    func testOldOpenIntoSearchChoiceReadsAsNewSearch() {
        let on = FakePreferences()
        on.setBool(true, PreferenceKeys.openIntoSearch, scope: .standard)
        XCTAssertEqual(makeModel(on).launchDestination, .search)

        let off = FakePreferences()
        off.setBool(false, PreferenceKeys.openIntoSearch, scope: .standard)
        XCTAssertEqual(makeModel(off).launchDestination, .tabs)
    }

    func testAStoredLaunchDestinationWinsOverTheOldKey() {
        let prefs = FakePreferences()
        prefs.setBool(true, PreferenceKeys.openIntoSearch, scope: .standard)
        prefs.setString(LaunchDestination.spaces.rawValue, PreferenceKeys.launchDestination, scope: .standard)

        XCTAssertEqual(makeModel(prefs).launchDestination, .spaces)
    }

    func testChoosingADestinationDropsTheOldKey() {
        let prefs = FakePreferences()
        prefs.setBool(true, PreferenceKeys.openIntoSearch, scope: .standard)
        let model = makeModel(prefs)

        model.launchDestination = .tabs

        XCTAssertFalse(prefs.hasObject(PreferenceKeys.openIntoSearch, scope: .standard))
    }

    // MARK: - Spaces full screen

    func testSpacesFullScreenIsOffByDefaultAndPersists() {
        let prefs = FakePreferences()
        let model = makeModel(prefs)
        XCTAssertFalse(model.spacesFullScreen)

        model.spacesFullScreen = true

        XCTAssertTrue(prefs.bool(PreferenceKeys.spacesFullScreen, scope: .standard))
        XCTAssertTrue(makeModel(prefs).spacesFullScreen)
    }

    func testSpacesFullScreenCanBeTurnedOffAgain() {
        let prefs = FakePreferences()
        prefs.setBool(true, PreferenceKeys.spacesFullScreen, scope: .standard)
        let model = makeModel(prefs)
        XCTAssertTrue(model.spacesFullScreen)

        model.spacesFullScreen = false

        XCTAssertFalse(prefs.bool(PreferenceKeys.spacesFullScreen, scope: .standard))
        XCTAssertFalse(makeModel(prefs).spacesFullScreen)
    }

    // MARK: - Browser controls mode

    func testControlsModeIsStandardByDefaultAndPersists() {
        let prefs = FakePreferences()
        let model = makeModel(prefs)
        XCTAssertEqual(model.browserControlsMode, .standard)

        model.browserControlsMode = .minimal

        XCTAssertEqual(prefs.string(PreferenceKeys.browserControlsMode, scope: .standard), "minimal")
        XCTAssertEqual(makeModel(prefs).browserControlsMode, .minimal)
    }

    func testOldMinimalModeSwitchReadsAsMinimal() {
        let prefs = FakePreferences()
        prefs.setBool(true, "browserMinimalMode", scope: .standard)

        XCTAssertEqual(makeModel(prefs).browserControlsMode, .minimal)
    }

    func testOldMinimalModeOffReadsAsStandard() {
        let prefs = FakePreferences()
        prefs.setBool(false, "browserMinimalMode", scope: .standard)

        XCTAssertEqual(makeModel(prefs).browserControlsMode, .standard)
    }

    func testStoredControlsModeWinsOverTheOldSwitch() {
        let prefs = FakePreferences()
        prefs.setBool(true, "browserMinimalMode", scope: .standard)
        prefs.setString(
            BrowserControlsMode.standard.rawValue,
            PreferenceKeys.browserControlsMode,
            scope: .standard
        )

        XCTAssertEqual(makeModel(prefs).browserControlsMode, .standard)
    }

    // MARK: - Tab layout

    func testTabLayoutIsTheAppSwitcherByDefaultAndPersists() {
        let prefs = FakePreferences()
        let model = makeModel(prefs)
        XCTAssertEqual(model.tabLayout, .appSwitcher)

        model.tabLayout = .grid

        XCTAssertEqual(prefs.string(PreferenceKeys.tabLayout, scope: .standard), "grid")
        XCTAssertEqual(makeModel(prefs).tabLayout, .grid)
    }

    // MARK: - Page zoom

    func testPageZoomIsFullSizeByDefaultAndPersists() {
        let prefs = FakePreferences()
        let model = makeModel(prefs)
        XCTAssertEqual(model.pageZoom, 100)

        model.pageZoom = 150

        XCTAssertEqual(prefs.string(PreferenceKeys.pageZoom, scope: .standard), "150")
        XCTAssertEqual(makeModel(prefs).pageZoom, 150)
    }

    func testAnUnknownPageZoomReadsAsFullSize() {
        let prefs = FakePreferences()
        prefs.setString("42", PreferenceKeys.pageZoom, scope: .standard)

        XCTAssertEqual(makeModel(prefs).pageZoom, 100)
    }

    // MARK: - Desktop site and link previews

    func testRequestDesktopSiteIsOffByDefaultAndPersists() {
        let prefs = FakePreferences()
        let model = makeModel(prefs)
        XCTAssertFalse(model.requestDesktopSite)

        model.requestDesktopSite = true

        XCTAssertTrue(prefs.bool(PreferenceKeys.requestDesktopSite, scope: .standard))
        XCTAssertTrue(makeModel(prefs).requestDesktopSite)
    }

    func testLinkPreviewsAreOnByDefaultAndPersistOff() {
        let on = FakePreferences()
        XCTAssertTrue(makeModel(on).linkPreviews)

        let prefs = FakePreferences()
        let model = makeModel(prefs)
        model.linkPreviews = false

        XCTAssertFalse(prefs.bool(PreferenceKeys.linkPreviews, scope: .standard))
        XCTAssertFalse(makeModel(prefs).linkPreviews)
    }

    // MARK: - Open space links

    func testOpenSpaceLinksAreOffByDefaultAndPersistToBothStores() {
        let prefs = FakePreferences()
        let model = makeModel(prefs)
        XCTAssertFalse(model.openSpaceLinksExternally)

        model.openSpaceLinksExternally = true

        XCTAssertTrue(prefs.bool(PreferenceKeys.openSpaceLinksExternally, scope: .appGroup))
        XCTAssertTrue(prefs.bool(PreferenceKeys.openSpaceLinksExternally, scope: .standard))
        XCTAssertTrue(makeModel(prefs).openSpaceLinksExternally)
    }

    func testOldGlobalExternalBrowserChoiceMigratesToSpaceLinks() {
        let on = FakePreferences()
        on.setBool(true, "always_open_links_externally", scope: .standard)
        XCTAssertTrue(makeModel(on).openSpaceLinksExternally)

        let off = FakePreferences()
        off.setBool(false, "always_open_links_externally", scope: .standard)
        XCTAssertFalse(makeModel(off).openSpaceLinksExternally)
    }

    func testNewSpaceLinkChoiceWinsOverTheOldKey() {
        let prefs = FakePreferences()
        prefs.setBool(true, "always_open_links_externally", scope: .standard)
        prefs.setBool(false, PreferenceKeys.openSpaceLinksExternally, scope: .standard)

        XCTAssertFalse(makeModel(prefs).openSpaceLinksExternally)
    }

    // MARK: - Signed-out access
    func testSignedOutHidesTheRowsThatNeedAnAccount() {
        let access = SettingsAccess(isSignedIn: false)

        XCTAssertFalse(access.showsAccountEmail)
        XCTAssertFalse(access.showsSignOut)
        XCTAssertFalse(access.showsSaveKind)
        XCTAssertFalse(access.showsEssentialsColumns)
        XCTAssertFalse(access.showsLaunchDestinationSpaces)
    }

    func testSignedInShowsTheAccountRows() {
        let access = SettingsAccess(isSignedIn: true)

        XCTAssertTrue(access.showsAccountEmail)
        XCTAssertTrue(access.showsSignOut)
        XCTAssertTrue(access.showsSaveKind)
        XCTAssertTrue(access.showsEssentialsColumns)
        XCTAssertTrue(access.showsLaunchDestinationSpaces)
    }
}

@MainActor
private final class FakeSettingsSearchEngine: SearchEngineProviding {
    nonisolated init() {}

    var current: ZenCompanion.SearchEngine = .duckDuckGo
    var custom: [ZenCompanion.SearchEngine] = []
}

@MainActor
private final class FakeSignerOut: SessionSigningOut {
    nonisolated init() {}

    private(set) var signOutCount = 0

    func signOut() { signOutCount += 1 }
}
