import XCTest

@testable import ZenCompanion

/// What reaches the archive when a page goes, and what does not: a page the
/// reader closed is remembered, a private one, a new tab nothing was ever
/// loaded in and a page that moved into a space are not.
@MainActor
final class ClosedPagesRecordingTests: XCTestCase {
    private let a = URL(string: "https://a.example/")!
    private let b = URL(string: "https://b.example/")!

    private func tempDirectory() -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        return url
    }

    private func tempFile() -> URL {
        tempDirectory().appendingPathComponent("closed-pages.json")
    }

    private func closedStore() -> ClosedPagesStore {
        ClosedPagesStore(fileURL: tempFile(), saveDelay: .zero)
    }

    private func store(
        preferences: FakePreferences = FakePreferences(),
        now: @escaping () -> Date = Date.init,
        closedPages: ClosedPagesStore
    ) -> OpenPagesStore {
        OpenPagesStore(
            directory: tempDirectory(),
            preferences: preferences,
            now: now,
            closedPages: closedPages,
            makeModel: { MiniBrowserModel(initialURL: $0, preferences: preferences) }
        )
    }

    private func choosing() -> FakePreferences {
        let preferences = FakePreferences()
        preferences.setBool(true, PreferenceKeys.keepOnlyChosenPages, scope: .standard)
        return preferences
    }

    // MARK: - What the reader closed

    func testClosingAPageFromTheMenuRemembersIt() {
        let closed = closedStore()
        let pages = store(closedPages: closed)
        let page = pages.open(url: a, title: "A")

        pages.close(page.id)

        XCTAssertEqual(closed.entries.map(\.url), ["https://a.example/"])
        XCTAssertEqual(closed.entries.map(\.title), ["A"])
        XCTAssertEqual(closed.entries.map(\.reason), [.manual])
    }

    func testAPageThatClosedItselfIsRememberedAsTheReaderClosingIt() {
        let closed = closedStore()
        let pages = store(closedPages: closed)
        let page = pages.open(url: a, title: "A")

        pages.pageRequestedClose(page.model)

        XCTAssertEqual(closed.entries.map(\.url), ["https://a.example/"])
        XCTAssertEqual(closed.entries.map(\.reason), [.manual])
    }

    func testCloseAllRemembersEveryPage() {
        let closed = closedStore()
        let pages = store(closedPages: closed)
        pages.open(url: a, title: "A")
        pages.open(url: b, title: "B")

        pages.closeAll()

        XCTAssertEqual(closed.entries.map(\.url), ["https://b.example/", "https://a.example/"])
        XCTAssertEqual(closed.entries.map(\.reason), [.manual, .manual])
    }

    // MARK: - What is left out

    func testAPrivatePageIsNeverRemembered() {
        let closed = closedStore()
        let pages = store(closedPages: closed)
        let page = pages.open(url: a, title: "A")
        page.model.makePrivate(UUID())

        pages.close(page.id)

        XCTAssertTrue(closed.entries.isEmpty)
    }

    func testANewTabWithoutAnAddressIsNeverRemembered() {
        let closed = closedStore()
        let pages = store(closedPages: closed)
        let blank = pages.open(url: nil)

        pages.endEmptyAddress(blank.id)

        XCTAssertTrue(pages.pages.isEmpty)
        XCTAssertTrue(closed.entries.isEmpty)
    }

    func testAPagePinnedIntoASpaceHasNotClosed() {
        let closed = closedStore()
        let pages = store(closedPages: closed)
        let kept = pages.open(url: a, title: "A")
        pages.toggleKeep(kept.id)
        _ = pages.open(url: b, title: "B")

        pages.pageWasPinned(kept.model, url: a)

        XCTAssertNil(pages.page(kept.id), "It left the list")
        XCTAssertTrue(closed.entries.isEmpty, "It moved into the space, it did not close")
    }

    // MARK: - What the browser closed by itself

    func testAPageThatRunsOutOfItsLifetimeIsRememberedAsAutomatic() {
        let closed = closedStore()
        let preferences = FakePreferences()
        preferences.setString(KeptPageLifetime.day.rawValue, PreferenceKeys.keptPageLifetime, scope: .standard)
        var clock = Date(timeIntervalSince1970: 1_000_000)
        let pages = store(preferences: preferences, now: { clock }, closedPages: closed)
        let page = pages.open(url: a, title: "A")
        pages.toggleKeep(page.id)
        pages.endBrowserSession()

        clock += 86_400
        pages.closeExpired()

        XCTAssertTrue(pages.pages.isEmpty)
        XCTAssertEqual(closed.entries.map(\.url), ["https://a.example/"])
        XCTAssertEqual(closed.entries.map(\.reason), [.automatic])
    }

    func testAPageTheBrowserLetsGoOfAtTheEndIsRememberedAsAutomatic() {
        let closed = closedStore()
        let pages = store(preferences: choosing(), closedPages: closed)
        pages.open(url: a, title: "A")
        pages.open(url: b, title: "B")

        pages.endBrowserSession()

        XCTAssertTrue(pages.pages.isEmpty)
        XCTAssertEqual(closed.entries.map(\.url), ["https://b.example/", "https://a.example/"])
        XCTAssertEqual(closed.entries.map(\.reason), [.automatic, .automatic])
    }

    func testAPageThatStaysIsNotRemembered() {
        let closed = closedStore()
        let pages = store(closedPages: closed)
        pages.open(url: a, title: "A")

        pages.endBrowserSession()

        XCTAssertEqual(pages.pages.count, 1, "Every page stays by default")
        XCTAssertTrue(closed.entries.isEmpty)
    }

    func testAnAddressKeepsNoLoginWhenItIsRemembered() {
        let closed = closedStore()
        let pages = store(closedPages: closed)
        let page = pages.open(url: URL(string: "https://reader:secret@a.example/private")!, title: "A")

        pages.close(page.id)

        XCTAssertEqual(closed.entries.map(\.url), ["https://a.example/private"])
    }
}
