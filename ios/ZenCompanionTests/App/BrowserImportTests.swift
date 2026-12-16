import BrowserKit
import XCTest

@testable import ZenCompanion

// Shared/ is compiled into the tests too: the app's own types are meant here.
private typealias AppBookmark = ZenCompanion.BookmarkItem
private typealias AppBookmarksStore = ZenCompanion.LocalBookmarksStore

@MainActor
final class BrowserImportTests: XCTestCase {
    private typealias Bookmark = BrowserImportBatch.Bookmark

    private func makeFolder() -> URL {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        addTeardownBlock { try? FileManager.default.removeItem(at: folder) }
        return folder
    }

    private func folder(_ id: String, _ title: String, in parent: String? = nil) -> Bookmark {
        Bookmark(id: id, parentID: parent, isFolder: true, title: title)
    }

    private func page(_ name: String, in parent: String? = nil) -> Bookmark {
        Bookmark(id: name, parentID: parent, title: name, url: "https://\(name).example/page")
    }

    private func batch(_ bookmarks: [Bookmark], reading: [String] = []) -> BrowserImportBatch {
        var batch = BrowserImportBatch()
        bookmarks.forEach { batch.add($0) }
        reading.forEach { batch.add(BrowserImportBatch.ReadingListItem(title: $0, url: "https://\($0).example/page")) }
        return batch
    }

    private func merge(_ batch: BrowserImportBatch, into items: [AppBookmark] = []) -> [AppBookmark] {
        BrowserImport.merge(batch, into: items, readingListTitle: "Reading List").items
    }

    /// The tree as indented lines, read back the way the bookmarks page does.
    private func outline(_ items: [AppBookmark], in parent: String? = nil, depth: Int = 0) -> [String] {
        items.filter { $0.parentId == parent }.flatMap { item in
            [String(repeating: "  ", count: depth) + item.title]
                + (item.kind == .folder ? outline(items, in: item.id, depth: depth + 1) : [])
        }
    }

    private func date(_ seconds: TimeInterval) -> Date { Date(timeIntervalSince1970: seconds) }

    // MARK: - Folders

    func testFoldersKeepTheirPlaceAndOrder() {
        let items = merge(batch([
            page("first"), folder("a", "A"), page("a1", in: "a"),
            folder("b", "B", in: "a"), page("b1", in: "b"), page("a2", in: "a"), page("last"),
        ]))
        XCTAssertEqual(outline(items), ["first", "A", "  a1", "  B", "    b1", "  a2", "last"])
    }

    func testAPageMayArriveBeforeItsFolder() {
        let items = merge(batch([page("b1", in: "b"), folder("b", "B", in: "a"), folder("a", "A")]))
        XCTAssertEqual(outline(items), ["A", "  B", "    b1"])
    }

    /// Safari sends its bookmarks shuffled, with running numbers.
    func testNumberedBookmarksAreSortedByTheirNumber() {
        let items = merge(batch([
            Bookmark(id: "10", parentID: "2", title: "c", url: "https://c.example"),
            Bookmark(id: "12", title: "last", url: "https://last.example"),
            Bookmark(id: "9", parentID: "2", title: "b", url: "https://b.example"),
            folder("2", "Favorites"),
            Bookmark(id: "4", parentID: "2", title: "a", url: "https://a.example"),
        ]))
        XCTAssertEqual(outline(items), ["Favorites", "  a", "  b", "  c", "last"])
    }

    func testAFolderOfTheSameNameIsUsedAgain() {
        let before = merge(batch([folder("x", "Recipes"), page("old", in: "x"), folder("y", "Other"), page("other", in: "y")]))
        let items = merge(batch([folder("r", "Recipes"), page("new", in: "r"), folder("n", "Recipes", in: "r"), page("deep", in: "n")]), into: before)
        XCTAssertEqual(outline(items), ["Recipes", "  old", "  new", "  Recipes", "    deep", "Other", "  other"])
        XCTAssertEqual(Array(items.prefix(before.count)), before)
    }

    func testFoldersWithNothingNewAreNotMade() {
        let before = merge(batch([page("saved")]))
        let items = merge(batch([folder("e", "Empty"), folder("k", "Known"), page("saved", in: "k")]), into: before)
        XCTAssertEqual(items, before)
    }

    func testLostAndCircularParentsLoseNoPage() {
        let items = merge(batch([
            page("lost", in: "missing"),
            folder("a", "A", in: "b"), folder("b", "B", in: "a"), page("inA", in: "a"), page("inB", in: "b"),
            folder("self", "Self", in: "self"), page("inSelf", in: "self"),
        ]))
        XCTAssertEqual(Set(items.filter { $0.kind == .bookmark }.map(\.title)), ["lost", "inA", "inB", "inSelf"])
        XCTAssertEqual(outline(items).count, items.count)
    }

    // MARK: - Duplicates

    func testASecondImportAddsOnlyWhatIsNew() {
        let first = batch([folder("a", "A"), page("one", in: "a")], reading: ["read"])
        let once = merge(first)
        let again = BrowserImport.merge(first, into: once, readingListTitle: "Reading List")
        XCTAssertEqual(again.items, once)
        XCTAssertEqual(again.bookmarks, BrowserImport.Count(new: 0, known: 1))
        XCTAssertEqual(again.readingList, BrowserImport.Count(new: 0, known: 1))

        let more = merge(batch([folder("a", "A"), page("one", in: "a"), page("two", in: "a")]), into: once)
        XCTAssertEqual(outline(more), ["A", "  one", "  two", "Reading List", "  read"])
    }

    func testAnAddressIsSavedOnceAndABareOriginIgnoresItsSlash() {
        let items = merge(batch([
            Bookmark(id: "1", title: "One", url: "https://a.example"),
            Bookmark(id: "2", title: "Two", url: "https://a.example/"),
            page("read"),
        ], reading: ["read"]))
        XCTAssertEqual(outline(items), ["One", "read"])
    }

    func testOnlyWebPagesComeIn() {
        let result = BrowserImport.merge(batch([
            Bookmark(id: "1", title: "Script", url: "javascript:alert(1)"),
            Bookmark(id: "2", title: "None", url: nil),
            Bookmark(id: "3", title: " ", url: "https://a.example/x"),
        ]), into: [], readingListTitle: "Reading List")
        XCTAssertEqual(result.items.map(\.title), ["a.example"])
        XCTAssertEqual(result.bookmarks, BrowserImport.Count(new: 1, known: 0))
    }

    // MARK: - History

    func testVisitsOfOnePageBecomeOneEntry() {
        var batch = BrowserImportBatch()
        let url = URL(string: "https://user:secret@a.example/x")!
        batch.addVisit(url, title: "Old", at: date(1), visits: 4, loaded: true)
        batch.addVisit(URL(string: "https://a.example/x#part")!, title: "", at: date(5), visits: 2, loaded: true)
        batch.addVisit(URL(string: "https://b.example")!, title: "Failed", at: date(5), visits: 1, loaded: false)
        batch.addVisit(URL(string: "about:blank")!, title: "", at: date(5), visits: 1, loaded: true)
        XCTAssertEqual(Array(batch.history.values), [
            BrowserVisit(url: "https://a.example/x", title: "Old", lastVisited: date(5), visits: 4),
        ])
        XCTAssertEqual(batch.received, 4)
    }

    func testAHugeVisitCountIsCapped() {
        var batch = BrowserImportBatch()
        batch.addVisit(URL(string: "https://a.example")!, title: "", at: date(1), visits: .max, loaded: true)
        XCTAssertEqual(batch.history.values.first?.visits, BrowserImportBatch.maxVisitCount)
    }

    func testAVisitFromTheFutureCountsAsNow() {
        var batch = BrowserImportBatch()
        batch.addVisit(URL(string: "https://a.example/")!, title: "", at: date(900), visits: 1, loaded: true, now: date(100))
        XCTAssertEqual(batch.history.values.first?.lastVisited, date(100))
    }

    func testHistoryIsSortedInByDateAndKnownPagesStayAsTheyAre() throws {
        let store = BrowserHistoryStore(fileURL: makeFolder().appendingPathComponent("history.json"), saveDelay: .zero)
        store.record(URL(string: "https://a.example/"), title: "A", at: date(10))
        let imported = [
            "https://a.example/": BrowserVisit(url: "https://a.example/", title: "Other A", lastVisited: date(30), visits: 3),
            "https://b.example/": BrowserVisit(url: "https://b.example/", title: "B", lastVisited: date(20), visits: 1),
        ]
        try store.add(imported)
        let once = store.visits
        XCTAssertEqual(once.map(\.title), ["B", "A"])
        XCTAssertEqual(once.map(\.visits), [1, 1])
        try store.add(imported)
        XCTAssertEqual(store.visits, once)
    }

    func testTheNewestPagesStayWhenTheHistoryIsFull() {
        let limit = BrowserHistoryStore.maxEntries
        var imported: [String: BrowserVisit] = [:]
        for index in 0..<(limit + 10) {
            let url = "https://a.example/\(index)"
            imported[url] = BrowserVisit(url: url, title: "", lastVisited: date(Double(index)), visits: 1)
        }
        let merged = BrowserHistoryStore.merged([], with: imported)
        XCTAssertEqual(merged.count, limit)
        XCTAssertEqual(merged.first?.url, "https://a.example/\(limit + 9)")
        XCTAssertEqual(merged.last?.url, "https://a.example/10")
    }

    func testAnImportNeverPushesOutThePhonesOwnPages() {
        let limit = BrowserHistoryStore.maxEntries
        let own = (1..<limit).reversed().map {
            BrowserVisit(url: "https://own.example/\($0)", title: "", lastVisited: date(Double($0)), visits: 1)
        }
        let imported = Dictionary(uniqueKeysWithValues: [1, 2].map { index in
            let url = "https://new.example/\(index)"
            return (url, BrowserVisit(url: url, title: "", lastVisited: date(Double(limit + index)), visits: 1))
        })
        let merged = BrowserHistoryStore.merged(own, with: imported)
        XCTAssertEqual(merged.first?.url, "https://new.example/2")
        XCTAssertEqual(Array(merged.dropFirst()), own)
        XCTAssertEqual(BrowserHistoryStore.merged(merged, with: imported), merged)
    }

    // MARK: - The import as a whole

    private struct Stores {
        let bookmarks: AppBookmarksStore
        let history: BrowserHistoryStore
    }

    private func makeStores(bookmarksFile: URL? = nil) -> Stores {
        let folder = makeFolder()
        return Stores(
            bookmarks: AppBookmarksStore(fileURL: bookmarksFile ?? folder.appendingPathComponent("bookmarks.json")),
            history: BrowserHistoryStore(fileURL: folder.appendingPathComponent("history.json"), saveDelay: .zero)
        )
    }

    private func sample() -> BrowserImportBatch {
        var batch = batch([folder("a", "A"), page("one", in: "a")], reading: ["read"])
        batch.sourceName = "Safari"
        batch.addVisit(URL(string: "https://h.example/")!, title: "H", at: date(1), visits: 2, loaded: true)
        return batch
    }

    func testNothingIsWrittenBeforeTheReaderConfirms() async throws {
        let stores = makeStores()
        let sample = sample()
        var shown = 0
        let model = BrowserImportModel(bookmarks: stores.bookmarks, history: stores.history, bookmarksAdded: { shown += 1 }) { _ in sample }
        await model.start().value

        let one = BrowserImport.Count(new: 1, known: 0)
        let summary = BrowserImport.Summary(bookmarks: one, readingList: one, history: one)
        XCTAssertEqual(model.phase, .review(summary))
        XCTAssertEqual(model.sourceName, "Safari")
        XCTAssertTrue(stores.bookmarks.items().isEmpty)
        XCTAssertTrue(stores.history.visits.isEmpty)

        model.save()
        model.save()
        XCTAssertEqual(model.phase, .finished(summary))
        XCTAssertEqual(outline(stores.bookmarks.items()), ["A", "  one", "Reading List", "  read"])
        XCTAssertEqual(stores.history.visits.map(\.title), ["H"])
        XCTAssertEqual(shown, 1)

        let again = BrowserImportModel(bookmarks: stores.bookmarks, history: stores.history, bookmarksAdded: {}) { _ in sample }
        await again.start().value
        guard case .review(let second) = again.phase else { return XCTFail("\(again.phase)") }
        XCTAssertFalse(second.hasNews)
    }

    func testABrokenTransferChangesNothing() async {
        let stores = makeStores()
        let sample = sample()
        let model = BrowserImportModel(bookmarks: stores.bookmarks, history: stores.history, bookmarksAdded: {}) { progress in
            await progress(sample)
            throw CocoaError(.fileReadCorruptFile)
        }
        await model.start().value
        XCTAssertEqual(model.phase, .readFailed)
        XCTAssertEqual(model.received, sample.received)
        model.save()
        XCTAssertTrue(stores.bookmarks.items().isEmpty)
        XCTAssertTrue(stores.history.visits.isEmpty)
    }

    func testLeavingHalfwayStopsTheReading() async {
        let stores = makeStores()
        let sample = sample()
        let model = BrowserImportModel(bookmarks: stores.bookmarks, history: stores.history, bookmarksAdded: {}) { _ in
            try await Task.sleep(for: .seconds(60))
            return sample
        }
        let reading = model.start()
        model.cancel()
        await reading.value
        XCTAssertEqual(model.phase, .reading)
        model.save()
        XCTAssertTrue(stores.bookmarks.items().isEmpty)
    }

    func testUnsavableBookmarksLeaveTheHistoryAlone() async throws {
        // A file where the folder should be: nothing can be written there.
        let blocked = makeFolder()
        try Data().write(to: blocked)
        let stores = makeStores(bookmarksFile: blocked.appendingPathComponent("bookmarks.json"))
        let sample = sample()
        let model = BrowserImportModel(bookmarks: stores.bookmarks, history: stores.history, bookmarksAdded: { XCTFail("not added") }) { _ in sample }
        await model.start().value
        model.save()
        XCTAssertEqual(model.phase, .saveFailed)
        XCTAssertTrue(stores.history.visits.isEmpty)
    }

    func testUnsavableHistoryIsReportedAndStaysAsItWas() async throws {
        let blocked = makeFolder()
        try Data().write(to: blocked)
        let stores = Stores(
            bookmarks: makeStores().bookmarks,
            history: BrowserHistoryStore(fileURL: blocked.appendingPathComponent("history.json"), saveDelay: .zero)
        )
        let sample = sample()
        let model = BrowserImportModel(bookmarks: stores.bookmarks, history: stores.history, bookmarksAdded: {}) { _ in sample }
        await model.start().value
        model.save()
        XCTAssertEqual(model.phase, .historyFailed)
        XCTAssertEqual(stores.bookmarks.items().count, 4)
        XCTAssertTrue(stores.history.visits.isEmpty)
    }

    func testTheResultCountsWhatWasReallyAdded() async throws {
        let stores = makeStores()
        let sample = sample()
        let model = BrowserImportModel(bookmarks: stores.bookmarks, history: stores.history, bookmarksAdded: {}) { _ in sample }
        await model.start().value
        // Saved from the share sheet while the import waits for its button.
        try stores.bookmarks.rewrite { $0 = self.merge(self.batch([self.page("one")])) }
        model.save()
        guard case .finished(let summary) = model.phase else { return XCTFail("\(model.phase)") }
        XCTAssertEqual(summary.bookmarks, BrowserImport.Count(new: 0, known: 1))
        XCTAssertEqual(summary.readingList, BrowserImport.Count(new: 1, known: 0))
    }

    // MARK: - Apple's types

    func testAppleTypesAreMapped() throws {
        guard #available(iOS 26.4, *) else { throw XCTSkip("The transfer needs iOS 26.4") }
        let url = URL(string: "https://a.example/x")!
        var batch = BrowserImportBatch()
        batch.add(BEBrowserDataBookmark(isFolder: true, title: "F", identifier: "f", url: nil, parentIdentifier: nil))
        batch.add(BEBrowserDataBookmark(isFolder: false, title: "P", identifier: "p", url: url, parentIdentifier: "f"))
        batch.add(BEBrowserDataReadingListItem(title: "R", url: url, dateOfLastVisit: nil))
        batch.add(BEBrowserDataHistoryVisit(
            url: url, dateOfLastVisit: date(7), title: nil, loadedSuccessfully: true, httpGet: true,
            redirectSourceURL: nil, redirectSourceDateOfVisit: nil,
            redirectDestinationURL: nil, redirectDestinationDateOfVisit: nil, visitCount: 3
        ))
        // Belongs to the other browser: left out.
        batch.add(BEBrowserDataExtension(displayName: "E", developerName: "D", identifier: "e", storeIdentifier: "1"))

        XCTAssertEqual(batch.bookmarks, [folder("f", "F"), Bookmark(id: "p", parentID: "f", title: "P", url: url.absoluteString)])
        XCTAssertEqual(batch.readingList, [.init(title: "R", url: url.absoluteString)])
        XCTAssertEqual(Array(batch.history.values), [BrowserVisit(url: url.absoluteString, title: "", lastVisited: date(7), visits: 3)])
        XCTAssertEqual(batch.received, 4)
        XCTAssertEqual(BrowserImportTransfer.activityType, BEBrowserDataImportManager.userActivityType)
    }

    func testSafariIsNamedThoughItsExportRunsInSettings() {
        XCTAssertEqual(BrowserImportBatch.sourceName(bundleID: "com.apple.mobilesafari", name: "Settings"), "Safari")
        XCTAssertEqual(BrowserImportBatch.sourceName(bundleID: "org.example", name: "Example"), "Example")
        XCTAssertNil(BrowserImportBatch.sourceName(bundleID: nil, name: nil))
    }

    /// Without the entry the system never lists the app as a destination.
    func testTheAppIsRegisteredForTheTransfer() {
        let types = Bundle.main.object(forInfoDictionaryKey: "NSUserActivityTypes") as? [String]
        XCTAssertEqual(types, [BrowserImportTransfer.activityType])
    }
}
