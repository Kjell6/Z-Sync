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
    /// was already there and nothing was written.
    static func save(url: String, title: String) async throws -> BookmarkSaveResult {
        let source = activeSource()
        let result = try await saveWithoutNotifying(url: url, title: title, source: source)
        if result == .saved {
            if source == .zen, !runsInShareExtension { await refreshZenCache() }
            notifyChanged()
        }
        return result
    }

    /// Removes a page from the active source; false when it held no such
    /// bookmark. Zen can throw (a read-only account, the network), like `save`.
    static func remove(url: String) async throws -> Bool {
        let source = activeSource()
        let removed = try await removeWithoutNotifying(url: url, source: source)
        if removed {
            if source == .zen, !runsInShareExtension { await refreshZenCache() }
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
    static func refresh() async {
        if activeSource() == .zen { await refreshZenCache() }
    }

    /// A bookmark write's failure, as the browser toast and the sheet show it.
    static func errorText(_ error: Error) -> String {
        if let bookmarksError = error as? BookmarksSyncError {
            return bookmarksError == .readOnly
                ? String(localized: "bookmark.zen_read_only")
                : bookmarksError.localizedDescription
        }
        return error.zenUserMessage
    }

    /// Tells open bookmark lists and menus to reload.
    static func notifyChanged() {
        DispatchQueue.main.async {
            NotificationCenter.default.post(name: .bookmarksDidChange, object: nil)
        }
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
            LocalBookmarksStore.shared.addBookmark(url: url, title: title)
            return .saved
        case .zen:
            return try await BookmarksSyncService.add(url: url, title: title)
        }
    }

    private static func removeWithoutNotifying(url: String, source: BookmarksSource) async throws -> Bool {
        switch source {
        case .local:
            guard let item = LocalBookmarksStore.shared.bookmark(forURL: url) else { return false }
            LocalBookmarksStore.shared.delete(id: item.id)
            return true
        case .zen:
            // The cached tree names the record to tombstone; without a cache
            // the tree is fetched first (this read caches what it sees).
            let tree: [BookmarkNode]
            if let cached = BookmarksSyncService.cachedTree() {
                tree = cached
            } else {
                tree = try await BookmarksSyncService.fetchTree()
            }
            let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let id = bookmarkID(in: tree, url: trimmed) else { return false }
            try await BookmarksSyncService.delete(id: id)
            return true
        }
    }

    private static func refreshZenCache() async {
        guard let tree = try? await BookmarksSyncService.fetchTree() else { return }
        BookmarksSyncService.cache(tree)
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
            guard let tree = BookmarksSyncService.cachedTree() else { return false }
            let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
            return tree.contains { $0.containsBookmark(url: trimmed) }
        }
    }
}
