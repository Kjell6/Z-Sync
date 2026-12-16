import Foundation
import Observation

/// One import, from the first entry to the saved result. Everything is read
/// before anything is written, and the reader confirms what they see: up to
/// that tap, leaving changes nothing.
@MainActor
@Observable
final class BrowserImportModel {
    typealias Progress = @Sendable (BrowserImportBatch) async -> Void

    enum Phase: Equatable {
        case reading
        case review(BrowserImport.Summary)
        case finished(BrowserImport.Summary)
        /// The other browser's data did not arrive in full.
        case readFailed
        /// The phone could not store the bookmarks; nothing was changed.
        case saveFailed
        /// The bookmarks are stored, the history could not be.
        case historyFailed
    }

    private(set) var phase: Phase = .reading
    private(set) var sourceName: String?
    private(set) var received = 0
    private(set) var hasExtensions = false

    @ObservationIgnored private let read: (@escaping Progress) async throws -> BrowserImportBatch
    @ObservationIgnored private let bookmarks: LocalBookmarksStore
    @ObservationIgnored private let history: BrowserHistoryStore
    /// Bookmarks were added: their page is switched on and shows them.
    @ObservationIgnored private let bookmarksAdded: () -> Void
    @ObservationIgnored private var batch: BrowserImportBatch?
    @ObservationIgnored private var task: Task<Void, Never>?

    init(
        bookmarks: LocalBookmarksStore = .shared,
        history: BrowserHistoryStore = .shared,
        bookmarksAdded: @escaping () -> Void = BrowserImportModel.showBookmarks,
        read: @escaping (@escaping Progress) async throws -> BrowserImportBatch
    ) {
        self.bookmarks = bookmarks
        self.history = history
        self.bookmarksAdded = bookmarksAdded
        self.read = read
    }

    @discardableResult
    func start() -> Task<Void, Never> {
        let task = Task {
            do {
                let batch = try await read { [weak self] batch in await self?.show(batch) }
                try Task.checkCancellation()
                show(batch)
                self.batch = batch
                phase = .review(summary(of: batch))
            } catch {
                if !Task.isCancelled { phase = .readFailed }
            }
        }
        self.task = task
        return task
    }

    /// The sheet is gone. Only the reading can still be running.
    func cancel() {
        task?.cancel()
        batch = nil
    }

    /// Adds everything that is new. The bookmarks go first: if they cannot be
    /// stored, the history stays as it was too.
    func save() {
        guard case .review = phase, let batch else { return }
        self.batch = nil
        var summary = summary(of: batch)
        if summary.bookmarks.new + summary.readingList.new > 0 {
            do {
                try bookmarks.rewrite { items in
                    let merged = BrowserImport.merge(batch, into: items, readingListTitle: Self.readingListTitle)
                    items = merged.items
                    // The share extension may have saved one of them since.
                    summary.bookmarks = merged.bookmarks
                    summary.readingList = merged.readingList
                }
            } catch {
                phase = .saveFailed
                return
            }
            bookmarksAdded()
        }
        do {
            try history.add(batch.history)
            phase = .finished(summary)
        } catch {
            phase = .historyFailed
        }
    }

    private func show(_ batch: BrowserImportBatch) {
        sourceName = batch.sourceName
        received = batch.received
        hasExtensions = batch.extensions > 0
    }

    private func summary(of batch: BrowserImportBatch) -> BrowserImport.Summary {
        let merged = BrowserImport.merge(batch, into: bookmarks.items(), readingListTitle: Self.readingListTitle)
        let known = Set(history.visits.map(\.url))
        let after = BrowserHistoryStore.merged(history.visits, with: batch.history)
        return BrowserImport.Summary(
            bookmarks: merged.bookmarks,
            readingList: merged.readingList,
            history: BrowserImport.Count(
                new: after.lazy.filter { !known.contains($0.url) }.count,
                known: batch.history.keys.lazy.filter { known.contains($0) }.count
            ),
            historyWasCut: known.union(batch.history.keys).count > after.count
        )
    }

    private static var readingListTitle: String { String(localized: "import.reading_list") }

    /// Added bookmarks nobody can see would look lost.
    private static func showBookmarks() {
        if BookmarksSaving.isEnabled(.local) {
            BookmarksSaving.notifyChanged()
        } else {
            BookmarksSaving.setEnabled(.local, true)
        }
    }
}
