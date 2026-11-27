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

    // MARK: - Open into search

    func testOpenIntoSearchIsOffByDefaultAndPersists() {
        let prefs = FakePreferences()
        let model = makeModel(prefs)
        XCTAssertFalse(model.openIntoSearch)

        model.openIntoSearch = true

        XCTAssertTrue(prefs.bool(PreferenceKeys.openIntoSearch, scope: .standard))
        XCTAssertTrue(makeModel(prefs).openIntoSearch)
    }

    // MARK: - Signed-out access

    func testSignedOutHidesTheRowsThatNeedAnAccount() {
        let access = SettingsAccess(isSignedIn: false)

        XCTAssertFalse(access.showsAccountEmail)
        XCTAssertFalse(access.showsSignOut)
        XCTAssertFalse(access.showsSaveKind)
        XCTAssertFalse(access.showsEssentialsColumns)
    }

    func testSignedInShowsTheAccountRows() {
        let access = SettingsAccess(isSignedIn: true)

        XCTAssertTrue(access.showsAccountEmail)
        XCTAssertTrue(access.showsSignOut)
        XCTAssertTrue(access.showsSaveKind)
        XCTAssertTrue(access.showsEssentialsColumns)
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
