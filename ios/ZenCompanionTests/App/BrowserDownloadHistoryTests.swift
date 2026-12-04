import UIKit
import XCTest

@testable import ZenCompanion

@MainActor
final class BrowserDownloadHistoryTests: XCTestCase {
    private func makeFile() -> URL {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathComponent("browser-downloads.json")
        addTeardownBlock { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        return file
    }

    private func record(_ name: String, at seconds: TimeInterval = 0) -> BrowserDownloadRecord {
        BrowserDownloadRecord(
            id: UUID(),
            fileName: name,
            pageAddress: URL(string: "https://example.com/files"),
            fileAddress: URL(string: "https://example.com/files/\(name)"),
            finishedAt: Date(timeIntervalSince1970: seconds),
            byteCount: 1_024,
            outcome: .saved,
            failureReason: nil,
            bookmark: Data("bookmark".utf8)
        )
    }

    func testANewRecordGoesOnTop() {
        var records = BrowserDownloadRecords()
        records.add(record("first.pdf", at: 1))
        records.add(record("second.pdf", at: 2))
        XCTAssertEqual(records.entries.map(\.fileName), ["second.pdf", "first.pdf"])
    }

    func testTheListStopsAtTheCapAndTheOldestGoes() {
        var records = BrowserDownloadRecords()
        for number in 0...BrowserDownloadRecords.maxEntries {
            records.add(record("file-\(number).pdf", at: TimeInterval(number)))
        }
        XCTAssertEqual(records.entries.count, BrowserDownloadRecords.maxEntries)
        XCTAssertEqual(records.entries.first?.fileName, "file-500.pdf")
        XCTAssertEqual(records.entries.last?.fileName, "file-1.pdf")
    }

    func testRemoveTakesOnlyItsOwnRecord() {
        var records = BrowserDownloadRecords()
        let kept = record("kept.pdf", at: 1)
        let removed = record("removed.pdf", at: 2)
        records.add(kept)
        records.add(removed)
        records.remove(id: removed.id)
        XCTAssertEqual(records.entries, [kept])
    }

    func testRemoveAllEmptiesTheList() {
        var records = BrowserDownloadRecords()
        records.add(record("first.pdf"))
        records.add(record("second.pdf"))
        records.removeAll()
        XCTAssertTrue(records.entries.isEmpty)
    }

    func testTheStoreReadsBackWhatItWrote() {
        let file = makeFile()
        let first = record("first.pdf", at: 1)
        let second = record("second.pdf", at: 2)
        let store = BrowserDownloadHistoryStore(fileURL: file)
        store.record(first)
        store.record(second)
        XCTAssertEqual(store.records, [second, first])

        let reopened = BrowserDownloadHistoryStore(fileURL: file)
        XCTAssertEqual(reopened.records, [second, first])
    }

    func testACorruptFileLoadsAsAnEmptyList() throws {
        let file = makeFile()
        try FileManager.default.createDirectory(
            at: file.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try Data("not a download list".utf8).write(to: file)
        let store = BrowserDownloadHistoryStore(fileURL: file)
        XCTAssertTrue(store.records.isEmpty)
    }
}
