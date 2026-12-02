import UIKit
import XCTest

@testable import ZenCompanion

@MainActor
final class ClosedPagesTests: XCTestCase {
    private func makeStore(file: URL? = nil) -> ClosedPagesStore {
        ClosedPagesStore(fileURL: file ?? makeFile(), saveDelay: .zero)
    }

    private func makeFile() -> URL {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathComponent("closed-pages.json")
        addTeardownBlock { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        return file
    }

    private func url(_ text: String) -> URL { URL(string: text)! }

    private func date(_ seconds: TimeInterval) -> Date { Date(timeIntervalSince1970: seconds) }

    private let day: TimeInterval = 24 * 60 * 60

    func testANewCloseGoesOnTop() {
        let store = makeStore()
        store.record(url: url("https://a.example"), title: "A", reason: .manual, at: date(1))
        store.record(url: url("https://b.example"), title: "B", reason: .automatic, at: date(2))
        XCTAssertEqual(store.entries.map(\.url), ["https://b.example", "https://a.example"])
        XCTAssertEqual(store.entries.map(\.title), ["B", "A"])
        XCTAssertEqual(store.entries.map(\.reason), [.automatic, .manual])
        XCTAssertEqual(store.entries.map(\.closedAt), [date(2), date(1)])
    }

    func testOnlyWebPagesAreKept() {
        let store = makeStore()
        store.record(url: url("about:blank"), title: "", reason: .manual)
        store.record(url: url("blob:https://example.com/1"), title: "", reason: .manual)
        store.record(url: nil, title: "Nothing", reason: .automatic)
        XCTAssertTrue(store.entries.isEmpty)
    }

    func testAnAddressNeverKeepsItsPassword() {
        let store = makeStore()
        store.record(url: url("https://reader:secret@example.com/private"), title: "Private", reason: .manual)
        XCTAssertEqual(store.entries.map(\.url), ["https://example.com/private"])
    }

    func testASecondCloseOfTheSamePageReplacesTheOneOnTop() {
        let store = makeStore()
        store.record(url: url("https://a.example"), title: "A", reason: .manual, at: date(100))
        let first = store.entries[0].id
        store.record(url: url("https://a.example"), title: nil, reason: .automatic, at: date(101))
        XCTAssertEqual(store.entries.count, 1, "One page, told twice")
        XCTAssertEqual(store.entries[0].id, first, "The entry keeps the id it had")
        XCTAssertEqual(store.entries[0].title, "A", "A title that arrived first is no loss")
        XCTAssertEqual(store.entries[0].reason, .automatic)
        XCTAssertEqual(store.entries[0].closedAt, date(101))
    }

    func testARepeatCloseAfterTwoSecondsIsANewEntry() {
        let store = makeStore()
        store.record(url: url("https://a.example"), title: "A", reason: .manual, at: date(100))
        store.record(url: url("https://a.example"), title: "A", reason: .manual, at: date(103))
        XCTAssertEqual(store.entries.count, 2)
    }

    func testARepeatOfAnOlderPageIsANewEntry() {
        let store = makeStore()
        store.record(url: url("https://a.example"), title: "A", reason: .manual, at: date(100))
        store.record(url: url("https://b.example"), title: "B", reason: .manual, at: date(101))
        store.record(url: url("https://a.example"), title: "A", reason: .manual, at: date(101.5))
        XCTAssertEqual(store.entries.map(\.url), ["https://a.example", "https://b.example", "https://a.example"])
    }

    func testTheListStopsAtTheCapAndTheOldestGoes() {
        let store = makeStore()
        for index in 0...ClosedPagesStore.maxEntries {
            store.record(url: url("https://example.com/\(index)"), title: "\(index)", reason: .manual, at: date(TimeInterval(index)))
        }
        XCTAssertEqual(store.entries.count, ClosedPagesStore.maxEntries)
        XCTAssertEqual(store.entries.first?.url, "https://example.com/\(ClosedPagesStore.maxEntries)")
        XCTAssertFalse(store.entries.contains { $0.url == "https://example.com/0" })
    }

    func testPruneDropsWhatIsOlderThanThirtyDays() {
        let store = makeStore()
        store.record(url: url("https://old.example"), title: "Old", reason: .manual, at: date(0))
        store.record(url: url("https://new.example"), title: "New", reason: .manual, at: date(29 * day))
        XCTAssertEqual(store.entries.count, 2)
        store.prune(now: date(30 * day + 1))
        XCTAssertEqual(store.entries.map(\.title), ["New"])
        store.prune(now: date(29 * day + 31 * day))
        XCTAssertTrue(store.entries.isEmpty)
    }

    func testTheListIsPrunedAsItIsRead() throws {
        let file = makeFile()
        try FileManager.default.createDirectory(
            at: file.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        let stored = [
            ClosedPage(id: UUID(), url: "https://old.example", title: "Old", closedAt: date(0), reason: .manual),
            ClosedPage(id: UUID(), url: "https://new.example", title: "New", closedAt: Date(), reason: .automatic),
        ]
        try JSONEncoder().encode(stored).write(to: file)
        let store = makeStore(file: file)
        XCTAssertEqual(store.entries.map(\.title), ["New"])
        XCTAssertFalse(try String(contentsOf: file, encoding: .utf8).contains("old.example"))
    }

    func testAStoredFileLosesItsLoginsAndNonWebPages() throws {
        let file = makeFile()
        try FileManager.default.createDirectory(
            at: file.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        let stored = [
            ClosedPage(
                id: UUID(),
                url: "https://reader:secret@example.com/private",
                title: "Private",
                closedAt: Date(),
                reason: .manual
            ),
            ClosedPage(id: UUID(), url: "about:blank", title: nil, closedAt: Date(), reason: .manual),
        ]
        try JSONEncoder().encode(stored).write(to: file)
        let store = makeStore(file: file)
        XCTAssertEqual(store.entries.map(\.url), ["https://example.com/private"])
        XCTAssertFalse(try String(contentsOf: file, encoding: .utf8).contains("secret"))
    }

    func testRemoveHandsBackThePageAndLeavesTheOthers() {
        let store = makeStore()
        store.record(url: url("https://a.example"), title: "A", reason: .manual, at: date(1))
        store.record(url: url("https://b.example"), title: "B", reason: .manual, at: date(2))
        let removed = store.remove(id: store.entries[0].id)
        XCTAssertEqual(removed?.title, "B")
        XCTAssertEqual(store.entries.map(\.title), ["A"])
        XCTAssertNil(store.remove(id: UUID()))
        XCTAssertEqual(store.entries.map(\.title), ["A"])
    }

    func testRemoveAllEmptiesTheListAndTheFile() throws {
        let file = makeFile()
        let store = makeStore(file: file)
        store.record(url: url("https://a.example"), title: "A", reason: .manual)
        store.saveNow()
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path))
        store.removeAll()
        XCTAssertTrue(store.entries.isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
        // Nothing is waiting to bring the list back.
        NotificationCenter.default.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
    }

    func testClosedPagesSurviveARelaunchStayOutOfBackupsAndGoAwayWithRemoveAll() throws {
        let file = makeFile()
        let store = makeStore(file: file)
        store.record(url: url("https://example.com"), title: "Example", reason: .automatic)
        store.saveNow()
        XCTAssertEqual(makeStore(file: file).entries.map(\.title), ["Example"])
        XCTAssertEqual(try file.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, true)
        store.removeAll()
        XCTAssertTrue(makeStore(file: file).entries.isEmpty)
    }

    func testTheReasonIsStoredAsItsName() throws {
        let page = ClosedPage(id: UUID(), url: "https://example.com", title: nil, closedAt: date(1), reason: .automatic)
        let data = try JSONEncoder().encode([page])
        let text = String(decoding: data, as: UTF8.self)
        XCTAssertTrue(text.contains("\"automatic\""))
        XCTAssertEqual(try JSONDecoder().decode([ClosedPage].self, from: data), [page])
        XCTAssertEqual(ClosedPageReason.manual.rawValue, "manual")
    }
}
