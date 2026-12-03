import WebKit
import XCTest

@testable import ZenCompanion

@MainActor
final class OpenPagesTests: XCTestCase {
    private let a = URL(string: "https://a.example/")!
    private let b = URL(string: "https://b.example/")!
    private let c = URL(string: "https://c.example/")!

    private func tempDirectory() -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        return url
    }

    private func store(
        directory: URL? = nil,
        preferences: FakePreferences = FakePreferences(),
        now: @escaping () -> Date = Date.init,
        closedPages: ClosedPagesStore? = nil
    ) -> OpenPagesStore {
        OpenPagesStore(
            directory: directory ?? tempDirectory(),
            preferences: preferences,
            now: now,
            closedPages: closedPages ?? closedStore(),
            makeModel: { MiniBrowserModel(initialURL: $0, preferences: preferences) }
        )
    }

    /// The archive's list for a test, on a file of its own so no test writes
    /// the reader's own.
    private func closedStore() -> ClosedPagesStore {
        ClosedPagesStore(fileURL: tempFile(), saveDelay: .zero)
    }

    private func tempFile() -> URL {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
            .appendingPathComponent("closed-pages.json")
        addTeardownBlock { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        return file
    }

    private func choosing() -> FakePreferences {
        let preferences = FakePreferences()
        preferences.setBool(true, PreferenceKeys.keepOnlyChosenPages, scope: .standard)
        return preferences
    }

    // MARK: - Like any browser

    func testKeptPageLosesItsWayBackWhenItsOpenerGoesWithTheBrowser() {
        let pages = store(preferences: choosing())
        let opener = pages.open(url: a, title: "A")
        let linked = pages.open(url: b, title: "B")
        linked.openerID = opener.id
        pages.toggleKeep(linked.id)

        pages.endBrowserSession()

        XCTAssertEqual(pages.pages.map(\.id), [linked.id])
        XCTAssertNil(linked.openerID)
    }

    func testLoadedPageSurvivesTheAppEndingWithoutWarning() {
        let directory = tempDirectory()
        let pages = store(directory: directory)
        let loaded = pages.open(url: a, title: "A")

        pages.pageDidFinishLoading(loaded.model)

        XCTAssertEqual(store(directory: directory).pages.map(\.url), [a])
    }

    func testLoadedPageIsNotSavedWhenOnlyChosenPagesStay() {
        let directory = tempDirectory()
        let pages = store(directory: directory, preferences: choosing())
        let loaded = pages.open(url: a, title: "A")

        pages.pageDidFinishLoading(loaded.model)

        XCTAssertTrue(store(directory: directory).pages.isEmpty)
    }

    func testPagesStayWhenTheBrowserCloses() {
        let directory = tempDirectory()
        let pages = store(directory: directory)
        let page = pages.open(url: a, title: "A")

        pages.endBrowserSession()

        XCTAssertEqual(pages.pages.map(\.id), [page.id])
        XCTAssertNil(pages.activeID)
        XCTAssertNil(page.model.webView, "A closed browser holds no web views")
        XCTAssertEqual(store(directory: directory).pages.map(\.url), [a])
    }

    func testAnUntouchedTabFromASpaceDoesNotStay() {
        let pages = store()
        pages.open(url: a, openedFromSpace: true)
        pages.endBrowserSession()
        XCTAssertTrue(pages.pages.isEmpty)
    }

    func testAnEmptyNewPageDoesNotStay() {
        let pages = store()
        pages.open(url: nil)
        pages.endBrowserSession()
        XCTAssertTrue(pages.pages.isEmpty)
    }

    func testPagesCloseAfterAMonthByDefault() {
        var clock = Date(timeIntervalSince1970: 1_000_000)
        let pages = store(now: { clock })
        pages.open(url: a)
        pages.endBrowserSession()

        clock += 29 * 86_400
        pages.closeExpired()
        XCTAssertEqual(pages.pages.count, 1)

        clock += 86_400
        pages.closeExpired()
        XCTAssertTrue(pages.pages.isEmpty)
    }

    func testClosingTheBrowserOnlyRefreshesThePageOnScreen() {
        var clock = Date(timeIntervalSince1970: 1_000_000)
        let pages = store(now: { clock })
        let idle = pages.open(url: a)
        let used = pages.open(url: b)

        clock += 20 * 86_400
        pages.endBrowserSession()
        XCTAssertEqual(idle.lastUsedAt, Date(timeIntervalSince1970: 1_000_000))
        XCTAssertEqual(used.lastUsedAt, clock)

        clock += 10 * 86_400
        pages.closeExpired()
        XCTAssertEqual(pages.pages.map(\.id), [used.id], "An idle page runs out even if the browser is in use")
    }

    func testAPageThatWasPinnedStaysOnceTheUserBrowsesOn() {
        let pages = store()
        let page = pages.open(url: a)
        pages.endBrowserSession()
        pages.activate(page.id)

        pages.pageWasPinned(page.model, url: a)
        XCTAssertFalse(page.isKept, "Pinned, it belongs to the space")

        page.model.updateCurrentURL(b)
        pages.endBrowserSession()
        XCTAssertEqual(pages.pages.map(\.id), [page.id])
    }

    // MARK: - Keep only chosen pages

    func testOnlyChosenPagesStay() {
        let pages = store(preferences: choosing())
        let kept = pages.open(url: a)
        pages.open(url: b)
        pages.toggleKeep(kept.id)

        pages.endBrowserSession()

        XCTAssertEqual(pages.pages.map(\.id), [kept.id])
    }

    func testChosenPagesSurviveARestartAndOthersDoNot() {
        let directory = tempDirectory()
        let preferences = choosing()
        let pages = store(directory: directory, preferences: preferences)
        let kept = pages.open(url: a, title: "A")
        pages.open(url: b, title: "B")
        pages.toggleKeep(kept.id)

        let reopened = store(directory: directory, preferences: preferences)

        XCTAssertEqual(reopened.pages.map(\.id), [kept.id])
        XCTAssertEqual(reopened.pages.first?.url, a)
        XCTAssertEqual(reopened.pages.first?.model.pageTitle, "A")
        XCTAssertNil(reopened.activeID)
    }

    func testTappingKeptAgainLetsThePageGo() {
        let directory = tempDirectory()
        let preferences = choosing()
        let pages = store(directory: directory, preferences: preferences)
        let page = pages.open(url: a)
        pages.toggleKeep(page.id)
        pages.toggleKeep(page.id)

        XCTAssertFalse(page.isKept)
        XCTAssertTrue(store(directory: directory, preferences: preferences).pages.isEmpty)
    }

    func testANewPageCannotBeKept() {
        let pages = store(preferences: choosing())
        let page = pages.open(url: nil)
        XCTAssertFalse(pages.canKeep(page))
        pages.toggleKeep(page.id)
        XCTAssertFalse(page.isKept)
    }

    func testLeavePolicy() {
        func action(
            isKept: Bool = false,
            keepEvery: Bool = true,
            url: URL? = URL(string: "https://a.example/"),
            failed: Bool = false,
            pinned: Bool = false,
            released: Bool = false,
            fromSpace: Bool = false,
            browsedAway: Bool = false
        ) -> LeaveAction {
            KeptPagesPolicy.onLeave(
                isKept: isKept, keepEveryPage: keepEvery, url: url, failed: failed, pinnedHere: pinned,
                releasedHere: released, openedFromSpace: fromSpace, browsedAway: browsedAway
            )
        }
        XCTAssertEqual(action(isKept: true, keepEvery: false), .update)
        XCTAssertEqual(action(keepEvery: false), .discard)
        XCTAssertEqual(action(), .keep)
        XCTAssertEqual(action(url: URL(string: "about:blank")), .discard)
        XCTAssertEqual(action(url: nil), .discard)
        XCTAssertEqual(action(failed: true), .discard)
        XCTAssertEqual(action(pinned: true), .discard)
        XCTAssertEqual(action(released: true), .discard)
        XCTAssertEqual(action(fromSpace: true), .discard)
        XCTAssertEqual(action(fromSpace: true, browsedAway: true), .keep)
    }

    // MARK: - Switching and closing

    func testNeighboursFollowTheRecencyOrder() {
        let pages = store()
        _ = pages.open(url: a)
        let second = pages.open(url: b)
        let third = pages.open(url: c)

        pages.activate(second.id)

        XCTAssertEqual(pages.recencyOrder.last?.id, second.id)
        XCTAssertEqual(pages.neighbours.previous?.id, third.id)
        XCTAssertNil(pages.neighbours.next)
    }

    func testClosingTheActivePageBringsBackTheOneUsedLast() {
        var clock = Date(timeIntervalSince1970: 1_000)
        func tick() { clock = clock.addingTimeInterval(1) }
        let pages = store(now: { clock })
        let first = pages.open(url: a)
        tick()
        let second = pages.open(url: b)
        tick()
        _ = pages.open(url: c)
        tick()
        pages.activate(first.id)
        tick()
        pages.activate(second.id)

        pages.close(second.id)

        XCTAssertEqual(pages.activeID, first.id)
    }

    func testSwitchingKeepsTheOrderSoSwipingBackReturns() {
        let pages = store()
        _ = pages.open(url: a)
        let second = pages.open(url: b)
        let third = pages.open(url: c)

        pages.beginSwitching()
        pages.activate(second.id)

        XCTAssertEqual(pages.neighbours.next?.id, third.id)
        // The deck shows the same order: the page swiped to is not in front.
        XCTAssertEqual(pages.deckOrder.last?.id, third.id)

        pages.releaseSwitchingOrder()
        XCTAssertEqual(pages.deckOrder.last?.id, second.id)
    }

    func testAMovedPageKeepsItsPlaceAcrossARestart() {
        let directory = tempDirectory()
        let pages = store(directory: directory)
        let first = pages.open(url: a)
        let second = pages.open(url: b)
        let third = pages.open(url: c)
        [first, second, third].forEach { pages.toggleKeep($0.id) }

        pages.move(first.id, onto: third.id)
        XCTAssertEqual(pages.pages.map(\.id), [second.id, third.id, first.id])

        pages.move(third.id, onto: second.id)
        XCTAssertEqual(pages.pages.map(\.id), [third.id, second.id, first.id])
        XCTAssertEqual(store(directory: directory).pages.map(\.id), [third.id, second.id, first.id])
    }

    func testClosingTheActivePageShowsItsOpenerFirst() {
        let pages = store()
        let opener = pages.open(url: a)
        let other = pages.open(url: b)
        pages.activate(opener.id)
        pages.openInNewPage(c, from: opener.model)

        XCTAssertEqual(pages.pages.map(\.url), [a, c, b], "A link's page sits right after its opener")
        XCTAssertEqual(pages.active?.openerID, opener.id)

        pages.close(pages.activeID!)

        XCTAssertEqual(pages.activeID, opener.id)
        XCTAssertEqual(pages.pages.map(\.id), [opener.id, other.id])
    }

    func testClosingTheLastPageLeavesNothingOnScreen() {
        let pages = store()
        let page = pages.open(url: a)
        XCTAssertFalse(pages.close(page.id))
        XCTAssertNil(pages.activeID)
    }

    func testOnlyTheMostRecentPagesStayLive() {
        var clock = Date(timeIntervalSince1970: 1_000)
        let pages = store(now: {
            clock += 1
            return clock
        })
        let oldest = pages.open(url: a)
        let others = (0..<OpenPagesStore.liveLimit).map { pages.open(url: URL(string: "https://\($0).example/")!) }

        XCTAssertNil(oldest.model.webView)
        XCTAssertEqual(pages.pages.filter { $0.model.webView != nil }.count, OpenPagesStore.liveLimit)
        XCTAssertNotNil(others.last?.model.webView)

        pages.activate(oldest.id)
        XCTAssertNotNil(oldest.model.webView, "A sleeping page wakes when it is shown")
    }

    func testAPageKeepsItsAddressWhileAsleep() {
        let model = MiniBrowserModel(initialURL: a, preferences: FakePreferences())
        model.restore(title: "A")
        model.wake()
        model.sleep()
        XCTAssertNil(model.webView)
        XCTAssertEqual(model.pageURL, a)
        XCTAssertEqual(model.pageTitle, "A")
    }

    func testPinningAKeptPageTakesItOutOfTheList() {
        let directory = tempDirectory()
        let pages = store(directory: directory)
        let page = pages.open(url: a)
        pages.toggleKeep(page.id)

        pages.pageWasPinned(page.model, url: a)

        XCTAssertFalse(page.isKept)
        XCTAssertTrue(store(directory: directory).pages.isEmpty)
    }

    func testAPinOfAnEarlierAddressLeavesAMovedPageKept() {
        let pages = store()
        let page = pages.open(url: a)
        pages.toggleKeep(page.id)
        page.model.updateCurrentURL(b)

        pages.pageWasPinned(page.model, url: a)

        XCTAssertTrue(page.isKept)
    }

    // MARK: - A new page left without an address

    func testCancellingANewPagesAddressPutsThePageBeforeBack() {
        let pages = store()
        let first = pages.open(url: a)
        let blank = pages.open(url: nil)

        XCTAssertEqual(pages.emptyAddressEnding(of: blank.id), .back(previousID: first.id))

        pages.endEmptyAddress(blank.id)

        XCTAssertNil(pages.page(blank.id), "The empty tab goes")
        XCTAssertEqual(pages.activeID, first.id, "The page that was there comes back")
    }

    func testANewPageAloneEndsItsEditAtTheOverview() {
        let pages = store()
        let blank = pages.open(url: nil)

        XCTAssertEqual(pages.emptyAddressEnding(of: blank.id), .overview)

        let left = pages.endEmptyAddress(blank.id)

        XCTAssertNil(left, "The overview takes its place")
        XCTAssertNil(pages.activeID)
        XCTAssertTrue(pages.pages.isEmpty)
    }

    func testCancellingALoadedPagesAddressKeepsThePage() {
        let pages = store()
        _ = pages.open(url: a)
        let loaded = pages.open(url: b)

        XCTAssertNil(pages.emptyAddressEnding(of: loaded.id))

        let left = pages.endEmptyAddress(loaded.id)

        XCTAssertEqual(left?.id, loaded.id)
        XCTAssertEqual(pages.activeID, loaded.id)
        XCTAssertEqual(pages.pages.count, 2)
    }

    func testAPageWrittenWithoutAnAddressIsNotWrittenOrRestored() throws {
        let directory = tempDirectory()
        let pages = store(directory: directory)
        let blank = pages.open(url: nil)
        // Even marked to stay, it has nothing to reopen.
        blank.keptAt = Date()
        pages.writeKeptPages()

        XCTAssertTrue(store(directory: directory).pages.isEmpty)

        // A file from an older build may hold one anyway.
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let now = Date().timeIntervalSinceReferenceDate
        let written = """
        [{"id":"gone","url":null,"title":"","keptAt":\(now),"lastUsedAt":\(now)},
         {"id":"kept","url":"https://a.example/","title":"A","keptAt":\(now),"lastUsedAt":\(now)}]
        """
        try Data(written.utf8).write(to: directory.appendingPathComponent("pages.json"), options: .atomic)

        let reopened = store(directory: directory)
        XCTAssertEqual(reopened.pages.map(\.url), [a])
        XCTAssertEqual(reopened.pages.map(\.id), ["kept"])
    }

    // MARK: - Closing by themselves

    func testKeptPagesCloseAfterTheChosenPeriod() {
        let preferences = FakePreferences()
        preferences.setString(KeptPageLifetime.day.rawValue, PreferenceKeys.keptPageLifetime, scope: .standard)
        var clock = Date(timeIntervalSince1970: 1_000_000)
        let directory = tempDirectory()
        let pages = store(directory: directory, preferences: preferences, now: { clock })
        let old = pages.open(url: a)
        pages.toggleKeep(old.id)
        pages.endBrowserSession()

        clock += 86_400 - 1
        pages.closeExpired()
        XCTAssertEqual(pages.pages.count, 1)

        clock += 1
        pages.closeExpired()
        XCTAssertTrue(pages.pages.isEmpty)
        XCTAssertTrue(store(directory: directory, preferences: preferences, now: { clock }).pages.isEmpty)
    }

    func testThePageOnScreenNeverExpires() {
        let preferences = FakePreferences()
        preferences.setString(KeptPageLifetime.day.rawValue, PreferenceKeys.keptPageLifetime, scope: .standard)
        var clock = Date(timeIntervalSince1970: 1_000_000)
        let pages = store(preferences: preferences, now: { clock })
        let page = pages.open(url: a)
        pages.toggleKeep(page.id)

        clock += 10 * 86_400
        pages.closeExpired()

        XCTAssertEqual(pages.activeID, page.id)
    }

    func testPagesStayForeverWhenAskedTo() {
        let preferences = FakePreferences()
        preferences.setString(KeptPageLifetime.never.rawValue, PreferenceKeys.keptPageLifetime, scope: .standard)
        var clock = Date(timeIntervalSince1970: 1_000_000)
        let pages = store(preferences: preferences, now: { clock })
        let page = pages.open(url: a)
        pages.endBrowserSession()

        clock += 365 * 86_400
        pages.closeExpired()

        XCTAssertEqual(pages.pages.map(\.id), [page.id])
    }

    func testCloseAllLeavesNothingOnDisk() {
        let directory = tempDirectory()
        let pages = store(directory: directory)
        let page = pages.open(url: a)
        pages.toggleKeep(page.id)

        pages.closeAll()

        XCTAssertTrue(pages.pages.isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: directory.path))
    }

    // MARK: - Last tab

    func testReopenLastUsedBringsBackThePageOnScreenLast() {
        let directory = tempDirectory()
        let pages = store(directory: directory)
        pages.open(url: a, title: "A")
        pages.open(url: b, title: "B")
        pages.endBrowserSession()
        XCTAssertNil(pages.activeID)

        let reopened = store(directory: directory)

        XCTAssertTrue(reopened.reopenLastUsed())
        XCTAssertEqual(reopened.active?.url, b, "the page used last is the one that comes back")
    }

    func testReopenLastUsedLeavesTheTabSwitcherWhenNoPageStayed() {
        let pages = store()

        XCTAssertFalse(pages.reopenLastUsed())
        XCTAssertNil(pages.activeID)
    }

    // MARK: - Previews and history

    /// A history of its own, so a recorded visit does not reach the app's file.
    private func makeHistory() -> BrowserHistoryStore {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathComponent("history.json")
        addTeardownBlock { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        return BrowserHistoryStore(fileURL: file, saveDelay: .zero)
    }

    /// A store whose pages record into [history].
    private func store(history: BrowserHistoryStore) -> OpenPagesStore {
        let preferences = FakePreferences()
        return OpenPagesStore(
            directory: tempDirectory(),
            preferences: preferences,
            now: Date.init,
            closedPages: closedStore(),
            makeModel: {
                MiniBrowserModel(initialURL: $0, preferences: preferences, history: history)
            }
        )
    }

    /// A preview is looked at, not opened: its load leaves no browser history.
    func testAPreviewLeavesNoHistory() {
        let history = makeHistory()
        let pages = store(history: history)
        pages.startPeek(url: a, title: nil)
        pages.peek?.updateCurrentURL(a)

        pages.peek?.recordVisit()

        XCTAssertTrue(history.visits.isEmpty)
    }

    /// Opened as a page, the address it shows is recorded, exactly once.
    func testAPreviewOpenedAsAPageIsRecordedOnce() {
        let history = makeHistory()
        let pages = store(history: history)
        pages.startPeek(url: a, title: nil)
        pages.peek?.updateCurrentURL(a)

        let page = pages.openPeekAsPage()

        XCTAssertEqual(page?.url, a)
        XCTAssertEqual(history.visits.map(\.url), [a.absoluteString])
        XCTAssertEqual(history.visits.first?.visits, 1)

        page?.model.recordVisit()
        XCTAssertEqual(history.visits.count, 1, "A later load of the same page adds no second entry")
    }

    // MARK: - Private pages

    /// Each private page has its own store: a sign-in in one never shows in another.
    func testPrivatePagesGetStoresOfTheirOwn() {
        let first = PrivateBrowsing.dataStore(UUID())
        let second = PrivateBrowsing.dataStore(UUID())
        XCTAssertFalse(first === second)
        XCTAssertFalse(first === WKWebsiteDataStore.default())
    }

    /// A store's first use looks for leftovers, which WebKit only answers
    /// safely once it is up; and a closed page's store goes.
    func testPrivateStoreComesAndGoesWithItsPage() async throws {
        let id = UUID()
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = PrivateBrowsing.dataStore(id)
        var webView: WKWebView? = WKWebView(frame: .zero, configuration: configuration)
        XCTAssertNotNil(webView)
        try await Task.sleep(for: .milliseconds(500))
        webView = nil
        PrivateBrowsing.discard(id)
        try await Task.sleep(for: .milliseconds(500))
    }

    // MARK: - Saving while the browser stays up

    func testSavingStayingPagesKeepsThePageOnScreenAndSavesIt() {
        let directory = tempDirectory()
        let pages = store(directory: directory)
        let page = pages.open(url: a, title: "A")

        pages.saveStayingPages()

        XCTAssertEqual(pages.activeID, page.id, "The page on screen stays the current one")
        XCTAssertNotNil(page.model.webView, "It is not put to sleep like a closing browser would")
        XCTAssertTrue(page.isKept, "With every page kept, a web page would stay")
        XCTAssertEqual(store(directory: directory).pages.map(\.url), [a], "And it is saved as such")
    }

    func testSavingStayingPagesKeepsNothingWhenOnlyChosenPagesStay() {
        let directory = tempDirectory()
        let pages = store(directory: directory, preferences: choosing())
        let page = pages.open(url: a, title: "A")

        pages.saveStayingPages()

        XCTAssertEqual(pages.activeID, page.id)
        XCTAssertFalse(page.isKept)
        XCTAssertTrue(store(directory: directory).pages.isEmpty)
    }

    /// A private link preview shares its opener's store: the store is in use
    /// while the preview is up, and goes with the preview.
    func testAPrivatePreviewKeepsItsStoreUntilItEnds() {
        let pages = store(preferences: choosing())
        let opener = pages.open(url: a)
        let id = UUID()
        opener.model.makePrivate(id)
        _ = PrivateBrowsing.dataStore(id)
        addTeardownBlock { PrivateBrowsing.discard(id) }

        pages.startPeek(url: b, title: nil, origin: .link(from: opener.model))
        XCTAssertEqual(pages.peek?.privateDataID, id, "The preview shares the opener's store")

        // The opener closes while the card is up: its store is still needed.
        pages.endBrowserSession()
        XCTAssertTrue(pages.pages.isEmpty)
        XCTAssertTrue(PrivateBrowsing.holds(id))

        pages.endPeek()
        XCTAssertFalse(PrivateBrowsing.holds(id), "The store went with the preview")
    }

    /// The X on a new tab drops the keyboard before the slide starts. The
    /// reverse order is what left the keyboard up until the slide finished.
    func testTheKeyboardLetsGoBeforeThePageSlidesBack() {
        var events: [String] = []

        NewTabCloseTransition.run(
            resign: { events.append("resign") },
            slide: { events.append("slide") }
        )

        XCTAssertEqual(events, ["resign", "slide"])
    }
}
