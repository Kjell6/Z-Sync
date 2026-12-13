import StoreKitTest
import UIKit
import XCTest

@testable import ZenCompanion

@MainActor
private final class FakeIconSwitcher: AppIconSwitching {
    var currentName: String?
    private(set) var requested: [String?] = []

    func setIcon(named name: String?) async throws {
        requested.append(name)
        currentName = name
    }
}

@MainActor
final class SupporterStoreTests: XCTestCase {
    private var midnight: AppIconChoice {
        AppIconChoice.all.first { $0.alternateName == "AppIconMidnight" }!
    }

    private func makeSession() throws -> SKTestSession {
        let session = try SKTestSession(configurationFileNamed: "Tips")
        session.resetToDefaultState()
        session.clearTransactions()
        session.disableDialogs = true
        return session
    }

    // MARK: - Catalog

    func testOnlyThePrimaryIconIsFree() {
        XCTAssertEqual(AppIconChoice.all.filter(\.isFree), [AppIconChoice.standard])
    }

    func testEveryExtraIconShipsInTheApp() throws {
        let icons = Bundle.main.infoDictionary?["CFBundleIcons"] as? [String: Any]
        let alternates = try XCTUnwrap(icons?["CFBundleAlternateIcons"] as? [String: Any])
        let extras = AppIconChoice.all.compactMap(\.alternateName)

        XCTAssertEqual(Set(alternates.keys), Set(extras))
    }

    /// The test run is Debug, so the Release list is read from project.yml.
    func testReleaseShipsExactlyTheFinalIcons() throws {
        let projectFile = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("project.yml")
        let yml = try String(contentsOf: projectFile, encoding: .utf8)
        func names(in config: String) throws -> Set<String> {
            let block = try XCTUnwrap(yml.components(separatedBy: "        \(config):\n").dropFirst().first)
            let line = try XCTUnwrap(block.split(separator: "\n").first { $0.contains("ALTERNATE_APPICON_NAMES") })
            return Set(line.split(separator: ":")[1].split(separator: " ").map(String.init))
        }

        XCTAssertEqual(try names(in: "Release"), Set(AppIconChoice.final.compactMap(\.alternateName)))
        XCTAssertEqual(
            try names(in: "Debug"),
            Set((AppIconChoice.final + AppIconChoice.placeholders).compactMap(\.alternateName))
        )
    }

    func testEveryIconHasAPreview() {
        for choice in AppIconChoice.all {
            XCTAssertNotNil(UIImage(named: choice.id), choice.id)
        }
    }

    // MARK: - Locking

    func testLockedIconIsNotApplied() async {
        let switcher = FakeIconSwitcher()
        let store = SupporterStore(iconSwitcher: switcher, preferences: FakePreferences())

        let applied = await store.choose(midnight)

        XCTAssertFalse(applied)
        XCTAssertTrue(switcher.requested.isEmpty)
    }

    func testPrimaryIconCanAlwaysBeChosenBack() async {
        let switcher = FakeIconSwitcher()
        switcher.currentName = "AppIconMidnight"
        let store = SupporterStore(iconSwitcher: switcher, preferences: FakePreferences())

        let applied = await store.choose(.standard)

        XCTAssertTrue(applied)
        XCTAssertEqual(switcher.requested, [nil])
        XCTAssertTrue(store.isCurrent(.standard))
    }

    func testAnEarlierTipIsRememberedOnTheDevice() {
        let preferences = FakePreferences()
        preferences.setBool(true, PreferenceKeys.supporterUnlocked, scope: .standard)

        let store = SupporterStore(iconSwitcher: FakeIconSwitcher(), preferences: preferences)

        XCTAssertFalse(store.isLocked(midnight))
    }

    // MARK: - Purchases

    func testTipsLoadInPriceOrder() async throws {
        let session = try makeSession()
        let store = SupporterStore(iconSwitcher: FakeIconSwitcher(), preferences: FakePreferences())

        await store.loadProducts()

        XCTAssertEqual(store.loadState, .ready)
        XCTAssertEqual(store.tips.map(\.id), SupporterStore.tipProductIDs)
        withExtendedLifetime(session) {}
    }

    func testATipUnlocksTheIconsAndCanBeGivenAgain() async throws {
        let session = try makeSession()
        let preferences = FakePreferences()
        let switcher = FakeIconSwitcher()
        let store = SupporterStore(iconSwitcher: switcher, preferences: preferences)
        await store.loadProducts()
        let smallest = try XCTUnwrap(store.tips.first)
        XCTAssertTrue(store.isLocked(midnight))

        await store.purchase(smallest)
        await store.purchase(smallest)

        XCTAssertNil(store.notice)
        XCTAssertTrue(store.isSupporter)
        XCTAssertTrue(preferences.bool(PreferenceKeys.supporterUnlocked, scope: .standard))
        XCTAssertEqual(session.allTransactions().filter { $0.productIdentifier == smallest.id }.count, 2)

        let applied = await store.choose(midnight)
        XCTAssertTrue(applied)
        XCTAssertEqual(switcher.requested, ["AppIconMidnight"])
    }
}
