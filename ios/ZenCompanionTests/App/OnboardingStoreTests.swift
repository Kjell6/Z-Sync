import XCTest

@testable import ZenCompanion

@MainActor
final class FirstLaunchTests: XCTestCase {
    private func recorded(_ preferences: FakePreferences) -> String? {
        preferences.string(PreferenceKeys.firstLaunchVersion, scope: .standard)
    }

    func testFreshInstallRecordsItsVersion() {
        let preferences = FakePreferences()
        FirstLaunch.record(preferences: preferences, currentVersion: "1.8", hasAccount: { false })
        XCTAssertEqual(recorded(preferences), "1.8")
    }

    func testAnEarlierVersionsFootprintsMarkAnUpdate() {
        for (key, scope) in FirstLaunch.earlierVersionFootprints {
            let preferences = FakePreferences()
            preferences.setString("1", key, scope: scope)
            FirstLaunch.record(preferences: preferences, currentVersion: "1.8", hasAccount: { false })
            XCTAssertEqual(recorded(preferences), PreferenceKeys.updatedFromEarlierVersion, key)
        }
    }

    func testAStoredAccountMarksAnUpdate() {
        let preferences = FakePreferences()
        FirstLaunch.record(preferences: preferences, currentVersion: "1.8", hasAccount: { true })
        XCTAssertEqual(recorded(preferences), PreferenceKeys.updatedFromEarlierVersion)
    }

    func testFirstLaunchIsRecordedOnlyOnce() {
        let preferences = FakePreferences()
        FirstLaunch.record(preferences: preferences, currentVersion: "1.8", hasAccount: { false })
        // Later launches write preferences of their own; that is not an update.
        preferences.setBool(true, PreferenceKeys.didShowShareExtensionTip, scope: .standard)
        FirstLaunch.record(preferences: preferences, currentVersion: "1.9", hasAccount: { true })
        XCTAssertEqual(recorded(preferences), "1.8")
    }
}

@MainActor
final class OnboardingStoreTests: XCTestCase {
    private func store(firstLaunch: String?, finishedOldOnboarding: Bool = false) -> OnboardingStore {
        let preferences = FakePreferences()
        if let firstLaunch {
            preferences.setString(firstLaunch, PreferenceKeys.firstLaunchVersion, scope: .standard)
        }
        if finishedOldOnboarding {
            preferences.setBool(true, PreferenceKeys.didCompleteOnboarding, scope: .standard)
        }
        return OnboardingStore(preferences: preferences)
    }

    func testFreshInstallOpensOnTheWelcome() {
        XCTAssertEqual(store(firstLaunch: "1.8").pending, .welcome)
    }

    func testReaderOfAnEarlierVersionOpensOnTheNews() {
        XCTAssertEqual(store(firstLaunch: PreferenceKeys.updatedFromEarlierVersion).pending, .update)
    }

    func testReaderWhoInstalled17AndFinishedItsOnboardingOpensOnTheNews() {
        XCTAssertEqual(store(firstLaunch: "1.7", finishedOldOnboarding: true).pending, .update)
    }

    func testItRunsOnceForEveryone() {
        for firstLaunch in ["1.8", PreferenceKeys.updatedFromEarlierVersion] {
            let preferences = FakePreferences()
            preferences.setString(firstLaunch, PreferenceKeys.firstLaunchVersion, scope: .standard)
            OnboardingStore(preferences: preferences).markCompleted()
            XCTAssertNil(OnboardingStore(preferences: preferences).pending)
        }
    }

    func testUnrecordedFirstLaunchStaysQuiet() {
        XCTAssertNil(store(firstLaunch: nil).pending)
    }
}

@MainActor
final class OnboardingPathTests: XCTestCase {
    private typealias Page = OnboardingView.Page

    func testDefaultBrowserPageComesAfterTheZenPagesAndBeforeTheStart() {
        XCTAssertEqual(
            Page.path(usesZen: false, offersDefaultBrowser: true).suffix(4),
            [.fork, .defaultBrowser, .start, .more]
        )
        XCTAssertEqual(
            Page.path(usesZen: true, offersDefaultBrowser: true).suffix(5),
            [.fork, .spaces, .defaultBrowser, .start, .more]
        )
    }

    func testTheDefaultBrowserIsNotAskedForAgain() {
        for usesZen in [false, true] {
            let pages = Page.path(usesZen: usesZen, offersDefaultBrowser: false)
            XCTAssertFalse(pages.contains(.defaultBrowser))
            XCTAssertEqual(
                Page.path(usesZen: usesZen, offersDefaultBrowser: true).filter { $0 != .defaultBrowser },
                pages
            )
        }
    }
}
