import Foundation

extension Notification.Name {
    /// Posted on the main queue after any bookmark write in this process
    /// (either source), so open lists and the browser menu refresh.
    static let bookmarksDidChange = Notification.Name("de.kjell.zencompanion.bookmarksDidChange")
}

/// What the browser's Save tile needs from the active source, with no UI and
/// no settings of its own. Tests hand in their own, so they never touch the
/// real bookmark file.
@MainActor
protocol BrowserBookmarksProviding {
    /// Whether the active source already holds this address; never networked.
    func isBookmarked(url: String) -> Bool
    func save(url: String, title: String) async throws -> BookmarkSaveResult
    /// False when the source held no such bookmark.
    func remove(url: String) async throws -> Bool
}

/// The real sources behind `BrowserBookmarksProviding`.
@MainActor
struct LiveBrowserBookmarks: BrowserBookmarksProviding {
    nonisolated init() {}

    func isBookmarked(url: String) -> Bool { BookmarksSaving.isBookmarked(url: url) }

    func save(url: String, title: String) async throws -> BookmarkSaveResult {
        try await BookmarksSaving.save(url: url, title: title)
    }

    func remove(url: String) async throws -> Bool {
        try await BookmarksSaving.remove(url: url)
    }
}

/// One entry point for "save this page as a bookmark": writes to whichever
/// source the settings choose. Local is the default and always available;
/// Zen routes through Firefox Sync. The stored choice is read from the App
/// Group first so the Share Extension sees the same setting.
///
/// Android port: the bookmarks source switch in `BrowserSettings` and the
/// equivalent repository call.
enum BookmarksSaving {
    /// `PreferenceKeys.bookmarksSource` in the app target, which the Share
    /// Extension does not compile.
    static let sourceKey = "bookmarksSource"

    /// The source the user actually gets right now: a stored `zen` falls back
    /// to local while signed out (SPEC §7.6 / design B).
    static func activeSource() -> BookmarksSource {
        let stored: BookmarksSource
        if let raw = AppGroup.defaults.string(forKey: sourceKey), let value = BookmarksSource(rawValue: raw) {
            stored = value
        } else if let raw = UserDefaults.standard.string(forKey: sourceKey),
                  let value = BookmarksSource(rawValue: raw) {
            stored = value
        } else {
            stored = .local
        }
        return BookmarksSource.effective(
            stored: stored,
            isSignedIn: AccountStore.isSignedIn,
            isDemo: AccountStore.isDemo
        )
    }

    /// Saves a page to the active source. `.alreadySaved` means the address
    /// was already there and nothing was written. Throws when the write or a
    /// local file write failed, so no caller reports a save that did not land.
    static func save(url: String, title: String) async throws -> BookmarkSaveResult {
        let source = activeSource()
        let result = try await saveWithoutNotifying(url: url, title: title, source: source)
        if result == .saved || result == .alreadySaved {
            // `.alreadySaved` refreshes too: the server holds the page but
            // this cache may not, and the Save tile reads the cache.
            if source == .zen, !runsInShareExtension {
                await refreshZenCache(pending: url)
            }
            if result == .saved { notifyChanged() }
        }
        return result
    }

    /// Removes a page from the active source; false when it held no such
    /// bookmark. Zen can throw (a read-only account, the network), like `save`.
    static func remove(url: String) async throws -> Bool {
        let source = activeSource()
        let removed = try await removeWithoutNotifying(url: url, source: source)
        if removed {
            if source == .zen, !runsInShareExtension { await refreshZenCache(pending: nil) }
            notifyChanged()
        }
        return removed
    }

    /// True inside the Share Extension. There the post-write tree refresh is
    /// skipped: the extension already reads and POSTs, and can be suspended
    /// mid-flight; the app reloads the tree when it comes back to the front
    /// (the bookmarks page refreshes on activation, and the Save tile re-reads
    /// on the change notification it gets from the next in-app write).
    static var runsInShareExtension: Bool {
        Bundle.main.bundlePath.hasSuffix(".appex")
    }

    /// Re-reads the active source after a write. The Zen tree lives in a cache
    /// that a write's re-read can miss, so this is what brings the new entry
    /// (or its removal) into `isBookmarked`.
    ///
    /// This is the single owner of the post-write refresh: the sync service's
    /// write paths do not fetch the collection themselves.
    static func refresh() async {
        if activeSource() == .zen { await refreshZenCache(pending: nil) }
    }

    /// A bookmark write's failure, as the browser toast and the sheet show it.
    static func errorText(_ error: Error) -> String {
        if let bookmarksError = error as? BookmarksSyncError {
            switch bookmarksError {
            case .readOnly: return String(localized: "bookmark.zen_read_only")
            default: return bookmarksError.localizedDescription
            }
        }
        // A local file write that failed (a full disk, a read-only container).
        if error is CocoaError {
            return String(localized: "error.storage_unavailable")
        }
        return error.zenUserMessage
    }

    /// Tells open bookmark lists and menus to reload.
    static func notifyChanged() {
        DispatchQueue.main.async {
            NotificationCenter.default.post(name: .bookmarksDidChange, object: nil)
        }
    }

    /// Addresses this process wrote to the Zen source whose post-write refresh
    /// failed. The cache does not hold them yet, so `isBookmarked` answers
    /// from here until a refresh confirms the tree (a failed refresh must not
    /// flip the Save tile back to "Add Bookmark").
    private static let pendingLock = NSLock()
    private static var pendingZenURLs: Set<String> = []

    /// Test seam and sign-out hook: forgets the unconfirmed writes.
    static func forgetPendingZenSaves() {
        pendingLock.lock()
        pendingZenURLs.removeAll()
        pendingLock.unlock()
    }

    private static func isPendingZenSave(_ url: String) -> Bool {
        pendingLock.lock()
        defer { pendingLock.unlock() }
        return pendingZenURLs.contains(url)
    }

    private static func saveWithoutNotifying(
        url: String,
        title: String,
        source: BookmarksSource
    ) async throws -> BookmarkSaveResult {
        switch source {
        case .local:
            if LocalBookmarksStore.shared.bookmark(forURL: url) != nil {
                return .alreadySaved
            }
            try LocalBookmarksStore.shared.addBookmark(url: url, title: title)
            return .saved
        case .zen:
            return try await BookmarksSyncService.add(url: url, title: title)
        }
    }

    private static func removeWithoutNotifying(url: String, source: BookmarksSource) async throws -> Bool {
        switch source {
        case .local:
            guard let item = LocalBookmarksStore.shared.bookmark(forURL: url) else { return false }
            try LocalBookmarksStore.shared.delete(id: item.id)
            return true
        case .zen:
            // The cached tree names the record to tombstone; without a cache
            // the tree is fetched first (this read caches what it sees). The
            // address itself is passed along so a record renamed on another
            // device is not deleted by mistake (§7.6 rule 6).
            let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
            let tree: [BookmarkNode]
            if let cached = BookmarksSyncService.cachedTree() {
                tree = cached
            } else {
                tree = try await BookmarksSyncService.fetchTree()
            }
            if let id = bookmarkID(in: tree, url: trimmed) {
                return try await deleteZenBookmark(id: id, url: trimmed)
            }
            // A write whose post-write refresh failed left the cache without
            // the address; read the collection once before saying it is gone.
            guard isPendingZenSave(trimmed) || tree.isEmpty else { return false }
            guard let fresh = try? await BookmarksSyncService.fetchTree(),
                  let id = bookmarkID(in: fresh, url: trimmed)
            else { return false }
            return try await deleteZenBookmark(id: id, url: trimmed)
        }
    }

    /// Deletes the record, reporting `false` (the page is not bookmarked
    /// here any more) when the record turned out to hold another address.
    private static func deleteZenBookmark(id: String, url: String) async throws -> Bool {
        do {
            try await BookmarksSyncService.delete(id: id, expectedBmkUri: url)
            return true
        } catch BookmarksSyncError.changed {
            return false
        }
    }

    /// Fetches and caches the Zen tree. When the fetch fails and this write
    /// created `pending`, the address stays bookmarked in memory so the Save
    /// tile does not contradict the confirmation it just showed.
    private static func refreshZenCache(pending url: String?) async {
        do {
            let tree = try await BookmarksSyncService.fetchTree()
            BookmarksSyncService.cache(tree)
            forgetPendingZenSaves()
        } catch {
            guard let url else { return }
            let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { return }
            pendingLock.lock()
            pendingZenURLs.insert(trimmed)
            pendingLock.unlock()
        }
    }

    /// The first bookmark node for `url`, its children included.
    private static func bookmarkID(in nodes: [BookmarkNode], url: String) -> String? {
        for node in nodes {
            if node.kind == .bookmark, node.url == url { return node.id }
            if let found = bookmarkID(in: node.children, url: url) { return found }
        }
        return nil
    }

    /// Whether the active source already holds this address. The Zen source
    /// answers from the last cached tree; no network is touched.
    static func isBookmarked(url: String) -> Bool {
        switch activeSource() {
        case .local:
            return LocalBookmarksStore.shared.isBookmarked(url: url)
        case .zen:
            let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
            if let tree = BookmarksSyncService.cachedTree(),
               tree.contains(where: { $0.containsBookmark(url: trimmed) }) {
                return true
            }
            return isPendingZenSave(trimmed)
        }
    }
}
