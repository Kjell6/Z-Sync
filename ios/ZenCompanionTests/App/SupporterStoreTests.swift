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
    /// Any locked icon will do.
    private var extraIcon: AppIconChoice { AppIconChoice.extras[0] }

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

    func testEveryIconHasAPreview() {
        for choice in AppIconChoice.all {
            XCTAssertNotNil(UIImage(named: choice.id), choice.id)
        }
    }

    // MARK: - Locking

    func testLockedIconIsNotApplied() async {
        let switcher = FakeIconSwitcher()
        let store = SupporterStore(iconSwitcher: switcher, preferences: FakePreferences())

        let applied = await store.choose(extraIcon)

        XCTAssertFalse(applied)
        XCTAssertTrue(switcher.requested.isEmpty)
    }

    func testPrimaryIconCanAlwaysBeChosenBack() async {
        let switcher = FakeIconSwitcher()
        switcher.currentName = extraIcon.alternateName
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

        XCTAssertFalse(store.isLocked(extraIcon))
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
        // As at launch: without a Transaction.updates listener StoreKit warns
        // on purchase and may not hand the result back.
        store.start()
        await store.loadProducts()
        let smallest = try XCTUnwrap(store.tips.first)
        XCTAssertTrue(store.isLocked(extraIcon))

        await store.purchase(smallest)
        await store.purchase(smallest)

        XCTAssertNil(store.notice)
        XCTAssertTrue(store.isSupporter)
        XCTAssertTrue(preferences.bool(PreferenceKeys.supporterUnlocked, scope: .standard))
        XCTAssertEqual(session.allTransactions().filter { $0.productIdentifier == smallest.id }.count, 2)

        let applied = await store.choose(extraIcon)
        XCTAssertTrue(applied)
        XCTAssertEqual(switcher.requested, [extraIcon.alternateName])
    }
}
