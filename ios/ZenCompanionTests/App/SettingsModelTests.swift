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

    // MARK: - Browser minimal mode

    func testBrowserMinimalModeIsOffByDefaultAndPersists() {
        let prefs = FakePreferences()
        let model = makeModel(prefs)
        XCTAssertFalse(model.browserMinimalMode)

        model.browserMinimalMode = true

        XCTAssertTrue(prefs.bool(PreferenceKeys.browserMinimalMode, scope: .standard))
        XCTAssertTrue(makeModel(prefs).browserMinimalMode)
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
