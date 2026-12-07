import XCTest

@testable import ZenCompanion

/// The essentials row in the search layer: its grid rule, where its tiles come
/// from, and the custom set kept on the phone.
@MainActor
final class SearchEssentialsTests: XCTestCase {
    private func tab(_ id: String) -> ZenCompanion.ZenTab {
        ZenCompanion.ZenTab(id: id, url: "https://\(id).example", title: id)
    }

    private func space(_ id: String, containerGuid: String? = nil) -> ZenCompanion.ZenSpace {
        ZenCompanion.ZenSpace(id: id, name: id, containerGuid: containerGuid)
    }

    private func ids(_ tiles: [SearchEssential]) -> [String] { tiles.map(\.url) }

    // MARK: Grid

    func testColumnsKeepAtMostFiveAndEvenRows() {
        let expected = [0: 1, 1: 1, 4: 4, 5: 5, 6: 3, 7: 4, 8: 4, 9: 5, 10: 5, 11: 4, 15: 5, 20: 5]
        for (count, columns) in expected {
            XCTAssertEqual(SearchEssentialsStore.columnCount(forItemCount: count), columns, "\(count) items")
        }
    }

    // MARK: Source

    func testSignedOutAlwaysShowsCustom() {
        let store = SearchEssentialsStore(preferences: FakePreferences())
        store.setSource(.zen)
        XCTAssertEqual(store.source(signedIn: false), .custom)
        XCTAssertEqual(store.source(signedIn: true), .zen)
    }

    func testSignedInDefaultsToZen() {
        let store = SearchEssentialsStore(preferences: FakePreferences())
        XCTAssertEqual(store.source(signedIn: true), .zen)
        XCTAssertFalse(store.acceptsAdditions(signedIn: true))
        XCTAssertTrue(store.acceptsAdditions(signedIn: false))
    }

    func testTurnedOffShowsNothingAndTakesNoAdditions() {
        let store = SearchEssentialsStore(preferences: FakePreferences())
        store.addCustom(url: URL(string: "https://a.example")!, title: "A")
        store.isEnabled = false
        XCTAssertTrue(store.tiles(snapshot: .empty, signedIn: false).isEmpty)
        XCTAssertFalse(store.acceptsAdditions(signedIn: false))
    }

    // MARK: Zen

    func testSharedModeShowsEverySetAndNoContainers() {
        let snapshot = ZenCompanion.ZenSnapshot(
            spaces: [space("a"), space("b", containerGuid: "work")],
            essentials: ["default": [tab("x")], "work": [tab("y")]],
            separateEssentialsPref: false,
            fetchedAt: .distantPast
        )
        let store = SearchEssentialsStore(preferences: FakePreferences())
        XCTAssertEqual(ids(store.tiles(snapshot: snapshot, signedIn: true)), ["https://x.example", "https://y.example"])
        XCTAssertTrue(SearchEssentialsStore.containers(in: snapshot).isEmpty)
    }

    func testContainerModeShowsTheChosenContainer() {
        let snapshot = ZenCompanion.ZenSnapshot(
            spaces: [space("Home"), space("Work", containerGuid: "work"), space("Office", containerGuid: "work")],
            essentials: ["default": [tab("x")], "work": [tab("y")]],
            separateEssentialsPref: true,
            fetchedAt: .distantPast
        )
        let store = SearchEssentialsStore(preferences: FakePreferences())
        XCTAssertEqual(ids(store.tiles(snapshot: snapshot, signedIn: true)), ["https://x.example"])

        let containers = SearchEssentialsStore.containers(in: snapshot)
        XCTAssertEqual(containers.map(\.key), ["default", "work"])
        XCTAssertEqual(containers.last?.title, "Work, Office")

        store.zenContainer = "work"
        XCTAssertEqual(ids(store.tiles(snapshot: snapshot, signedIn: true)), ["https://y.example"])

        store.zenContainer = "gone"
        XCTAssertEqual(store.resolvedContainer(in: snapshot), "default")
    }

    // MARK: Custom set

    func testAddingIgnoresDuplicatesAndNonWebAddresses() {
        let store = SearchEssentialsStore(preferences: FakePreferences())
        XCTAssertTrue(store.addCustom(url: URL(string: "https://www.example.com/")!, title: "Example"))
        XCTAssertFalse(store.addCustom(url: URL(string: "http://example.com#top")!, title: "Again"))
        XCTAssertFalse(store.addCustom(url: URL(string: "about:blank")!, title: ""))
        XCTAssertTrue(store.containsCustom(url: URL(string: "https://example.com")))
        XCTAssertEqual(store.custom.count, 1)
    }

    func testTypedAddressGetsAScheme() {
        let store = SearchEssentialsStore(preferences: FakePreferences())
        XCTAssertTrue(store.addCustom(typed: "  github.com ", title: ""))
        XCTAssertFalse(store.addCustom(typed: "not an address", title: ""))
        // A refusal says why: the address is already there, or is no address.
        XCTAssertTrue(store.containsCustom(typed: "https://github.com/"))
        XCTAssertFalse(store.containsCustom(typed: "not an address"))
        XCTAssertEqual(store.custom.first?.url, "https://github.com")
        XCTAssertEqual(store.custom.first?.displayTitle, "github.com")
    }

    func testTheSetStopsAtTheLimit() {
        let store = SearchEssentialsStore(preferences: FakePreferences())
        for index in 0..<SearchEssentialsStore.customLimit {
            XCTAssertTrue(store.addCustom(url: URL(string: "https://site\(index).example")!, title: ""))
        }
        XCTAssertFalse(store.addCustom(url: URL(string: "https://one-more.example")!, title: ""))
    }

    func testMoveRenameRemoveAndPersist() {
        let preferences = FakePreferences()
        let store = SearchEssentialsStore(preferences: preferences)
        store.addCustom(url: URL(string: "https://a.example")!, title: "A")
        store.addCustom(url: URL(string: "https://b.example")!, title: "B")
        let first = store.custom[0].id
        store.moveCustom(id: first, by: 1)
        XCTAssertEqual(store.custom.map(\.title), ["B", "A"])
        store.renameCustom(id: first, title: " Alpha ")
        store.removeCustom(url: URL(string: "https://www.b.example/"))

        let reloaded = SearchEssentialsStore(preferences: preferences)
        XCTAssertEqual(reloaded.custom.map(\.title), ["Alpha"])
    }
}
