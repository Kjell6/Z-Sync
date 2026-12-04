import Foundation
import Observation
import UIKit

/// One download this browser finished, kept after its capsule has gone. A saved
/// one carries a bookmark to the file in Files; the file itself stays the
/// reader's, so the list can point at it without owning it.
struct BrowserDownloadRecord: Codable, Identifiable, Equatable {
    enum Outcome: String, Codable {
        case saved
        case failed
        case cancelled
    }

    let id: UUID
    var fileName: String
    /// The page the file was downloaded from, shown by its host; nil if unknown.
    var pageAddress: URL?
    /// The file's own address, used for the host when the page is unknown.
    var fileAddress: URL?
    var finishedAt: Date
    /// -1 when unknown.
    var byteCount: Int64
    var outcome: Outcome
    var failureReason: String?
    /// Bookmark of the saved file in Files, to open it again. Saved records only.
    var bookmark: Data?

    var host: String? { pageAddress?.host() ?? fileAddress?.host() }
}

/// The finished downloads in the order the list shows them: newest first, and
/// never more than `maxEntries`. Plain data, so the order and the cap are
/// testable without a file.
struct BrowserDownloadRecords: Equatable {
    static let maxEntries = 500

    private(set) var entries: [BrowserDownloadRecord] = []

    /// A new result goes on top; the oldest goes once the list is full.
    mutating func add(_ record: BrowserDownloadRecord) {
        entries.insert(record, at: 0)
        if entries.count > Self.maxEntries {
            entries.removeLast(entries.count - Self.maxEntries)
        }
    }

    mutating func remove(id: UUID) {
        entries.removeAll { $0.id == id }
    }

    mutating func removeAll() {
        entries = []
    }
}

/// The downloads the browser has finished, on this phone only: it never enters
/// Zen's data and stays out of device backups. Every change is written at once,
/// because a file the reader just saved must still be listed after the app is
/// ended from the background.
///
/// Android port: `BrowserDownloadHistory` in `data/BrowserDownloadHistory.kt`.
@MainActor
@Observable
final class BrowserDownloadHistoryStore {
    static let shared = BrowserDownloadHistoryStore()

    /// Newest first.
    var records: [BrowserDownloadRecord] { list.entries }

    @ObservationIgnored private let fileURL: URL
    private var list = BrowserDownloadRecords()

    init(fileURL: URL = BrowserDownloadHistoryStore.defaultFileURL) {
        self.fileURL = fileURL
        let decoder = JSONDecoder()
        let stored = (try? Data(contentsOf: fileURL)).flatMap {
            try? decoder.decode([BrowserDownloadRecord].self, from: $0)
        } ?? []
        // The file is newest first, and adding puts each one back on top: the
        // loaded list keeps that order and trims a file that is over the cap.
        var loaded = BrowserDownloadRecords()
        for record in stored.reversed() {
            loaded.add(record)
        }
        list = loaded
    }

    func record(_ record: BrowserDownloadRecord) {
        list.add(record)
        write()
    }

    func remove(id: UUID) {
        list.remove(id: id)
        write()
    }

    func removeAll() {
        list.removeAll()
        write()
    }

    private func write() {
        guard let data = try? JSONEncoder().encode(list.entries) else { return }
        try? FileManager.default.createDirectory(
            at: fileURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        guard (try? data.write(to: fileURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])) != nil else { return }
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var url = fileURL
        try? url.setResourceValues(values)
    }

    nonisolated static var defaultFileURL: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("browser-downloads.json")
    }
}
