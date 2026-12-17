import UIKit
import XCTest

@testable import ZenCompanion

@MainActor
final class WhatsNewTests: XCTestCase {
    private let release = WhatsNewRelease(version: "2.1", title: "", subtitle: "", items: [])

    private func preferences(
        firstLaunch: String? = "2.0", onboarded: Bool = true, shown: String? = nil
    ) -> FakePreferences {
        let preferences = FakePreferences()
        if let firstLaunch {
            preferences.setString(firstLaunch, PreferenceKeys.firstLaunchVersion, scope: .standard)
        }
        if onboarded { OnboardingStore(preferences: preferences).markCompleted() }
        if let shown {
            preferences.setString(shown, PreferenceKeys.whatsNewShownVersion, scope: .standard)
        }
        return preferences
    }

    private func presents(_ preferences: FakePreferences, running version: String = "2.1") -> Bool {
        WhatsNewStore(preferences: preferences, currentVersion: version, release: release).shouldPresent
    }

    func testReaderOfAnEarlierVersionSeesThemOnce() {
        for firstLaunch in ["2.0", PreferenceKeys.updatedFromEarlierVersion] {
            let preferences = preferences(firstLaunch: firstLaunch, shown: "1.6")
            XCTAssertTrue(presents(preferences))
            WhatsNewStore(preferences: preferences, currentVersion: "2.1", release: release).markPresented()
            XCTAssertFalse(presents(preferences))
            XCTAssertFalse(presents(preferences, running: "2.1.1"))
        }
    }

    func testASkippedReleaseStillShowsThem() {
        XCTAssertTrue(presents(preferences(), running: "2.1.1"))
        XCTAssertTrue(presents(preferences(), running: "2.10"))
    }

    func testNothingBeforeTheirRelease() {
        let preferences = preferences()
        XCTAssertFalse(presents(preferences, running: "2.0"))

        // The onboarding finished in that build says nothing about later notes.
        WhatsNewStore(preferences: preferences, currentVersion: "2.0", release: release).markPresented()
        XCTAssertTrue(presents(preferences))
    }

    func testFreshInstallSkipsThem() {
        XCTAssertFalse(presents(preferences(firstLaunch: "2.1")))
        XCTAssertFalse(presents(preferences(firstLaunch: "2.1"), running: "2.2"))
        XCTAssertFalse(presents(preferences(firstLaunch: nil)))
    }

    func testTheOnboardingComesFirst() {
        XCTAssertFalse(presents(preferences(onboarded: false)))
    }

    func testEveryNoteHasASymbolThatExists() {
        for item in WhatsNewRelease.latest.items {
            XCTAssertNotNil(UIImage(systemName: item.symbol), item.symbol)
        }
    }

    func testALeftDefaultPageWaitsUntilShown() {
        let preferences = FakePreferences()
        let store = WhatsNewStore(preferences: preferences, currentVersion: "2.1", release: release)
        XCTAssertFalse(store.defaultPagePending)

        store.setDefaultPagePending(true)
        XCTAssertTrue(WhatsNewStore(preferences: preferences, currentVersion: "2.1", release: release).defaultPagePending)

        store.setDefaultPagePending(false)
        XCTAssertFalse(store.defaultPagePending)
    }
}
