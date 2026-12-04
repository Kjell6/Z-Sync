import Foundation
import Observation
import UIKit

/// Why a page was closed: by the reader, or by the browser itself.
enum ClosedPageReason: String, Codable, CaseIterable {
    case manual
    case automatic
}

/// One page the reader closed, kept so it can be opened again. A page closed
/// twice is two entries, unless the second close follows at once.
struct ClosedPage: Codable, Identifiable, Equatable {
    /// A UUID of its own, so two entries of one address stay apart.
    let id: UUID
    var url: String
    /// The page's title, when it had one.
    var title: String?
    var closedAt: Date
    var reason: ClosedPageReason

    /// The site's name as the history rows print it: no `www`, no scheme.
    var host: String {
        let host = URL(string: url)?.host ?? url
        return host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    }
}

/// The pages closed in the browser, on this phone only: it never enters Zen's
/// data and stays out of device backups. It is the phone's, not the account's,
/// so signing out keeps it.
///
/// Private pages are never recorded here: the store knows nothing of privacy,
/// and the caller leaves a private page out.
///
/// Android port: `ClosedPages` in `data/ClosedPages.kt`.
@MainActor
@Observable
final class ClosedPagesStore {
    static let shared = ClosedPagesStore()

    /// How many pages are kept; a new close pushes the oldest out.
    static let maxEntries = 100
    /// A page closed longer ago than this is gone.
    static let maxAge: TimeInterval = 30 * 24 * 60 * 60
    /// Two closes of one page this close together are one close.
    static let duplicateInterval: TimeInterval = 2

    /// Newest first.
    private(set) var entries: [ClosedPage]

    @ObservationIgnored private let fileURL: URL
    @ObservationIgnored private let saveDelay: Duration
    @ObservationIgnored private var saveTask: Task<Void, Never>?
    @ObservationIgnored private var backgroundObserver: NSObjectProtocol?

    init(fileURL: URL = ClosedPagesStore.defaultFileURL, saveDelay: Duration = .seconds(1), now: Date = Date()) {
        self.fileURL = fileURL
        self.saveDelay = saveDelay
        let decoder = JSONDecoder()
        let stored = (try? Data(contentsOf: fileURL)).flatMap { try? decoder.decode([ClosedPage].self, from: $0) } ?? []
        // Only web pages are kept and a stored address loses its login, the
        // same rule history uses; the file is written again below when that
        // changed anything. The list is pruned as it is read.
        let loaded = Self.pruned(Self.cleaned(stored), now: now)
        entries = loaded
        // The app may be ended while in the background, before the save is due.
        backgroundObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didEnterBackgroundNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.saveNow() }
        }
        if loaded != stored {
            // Nothing waits to be saved here: the loaded list is what goes.
            write(loaded)
        }
    }

    /// Remembers a page the reader closed. Only a web page is kept, and the
    /// address loses its login, exactly as history does it.
    func record(url: URL?, title: String? = nil, reason: ClosedPageReason, at date: Date = Date()) {
        guard let address = BrowserHistoryStore.address(of: url) else { return }
        let name = title.flatMap { $0.isEmpty ? nil : $0 }
        var updated = entries
        if let top = updated.first, top.url == address,
           date.timeIntervalSince(top.closedAt) >= 0,
           date.timeIntervalSince(top.closedAt) <= Self.duplicateInterval {
            // The page's own close, told twice: it stays one entry, under the
            // id it already has.
            updated[0] = ClosedPage(
                id: top.id,
                url: address,
                title: name ?? top.title,
                closedAt: date,
                reason: reason
            )
        } else {
            updated.insert(
                ClosedPage(id: UUID(), url: address, title: name, closedAt: date, reason: reason),
                at: 0
            )
        }
        entries = Self.pruned(updated, now: date)
        scheduleSave()
    }

    /// Drops what is older than 30 days, and what a full list pushes out.
    func prune(now: Date = Date()) {
        let pruned = Self.pruned(entries, now: now)
        guard pruned != entries else { return }
        entries = pruned
        scheduleSave()
    }

    /// Takes one page out of the list and hands it back, or nil when it was
    /// not there.
    @discardableResult
    func remove(id: UUID) -> ClosedPage? {
        guard let index = entries.firstIndex(where: { $0.id == id }) else { return nil }
        let removed = entries.remove(at: index)
        scheduleSave()
        return removed
    }

    func removeAll() {
        entries = []
        saveTask?.cancel()
        saveTask = nil
        try? FileManager.default.removeItem(at: fileURL)
    }

    /// Writes a waiting save right away. Nothing is waiting after `removeAll`,
    /// so this cannot bring a removed list back.
    func saveNow() {
        guard saveTask != nil else { return }
        saveTask?.cancel()
        saveTask = nil
        write(entries)
    }

    /// [pages] without what is not a web page, and with every login taken out
    /// of the address.
    nonisolated static func cleaned(_ pages: [ClosedPage]) -> [ClosedPage] {
        pages.compactMap { page in
            guard let address = BrowserHistoryStore.address(of: URL(string: page.url)) else { return nil }
            guard address != page.url else { return page }
            return ClosedPage(id: page.id, url: address, title: page.title, closedAt: page.closedAt, reason: page.reason)
        }
    }

    /// [pages] newest first, without what is older than `maxAge`, and no more
    /// than `maxEntries`.
    nonisolated static func pruned(_ pages: [ClosedPage], now: Date) -> [ClosedPage] {
        let oldest = now.addingTimeInterval(-maxAge)
        return Array(
            pages
                .filter { $0.closedAt >= oldest }
                .sorted { $0.closedAt > $1.closedAt }
                .prefix(maxEntries)
        )
    }

    private func scheduleSave() {
        saveTask?.cancel()
        let delay = saveDelay
        saveTask = Task { [weak self] in
            try? await Task.sleep(for: delay)
            guard !Task.isCancelled, let self else { return }
            self.saveTask = nil
            self.write(self.entries)
        }
    }

    private func write(_ pages: [ClosedPage]) {
        guard let data = try? JSONEncoder().encode(pages) else { return }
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
            .appendingPathComponent("closed-pages.json")
    }
}
