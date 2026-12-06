import Foundation

extension Notification.Name {
    /// Posted on the main queue after any bookmark write in this process
    /// (either source), so open lists and the browser menu refresh.
    static let bookmarksDidChange = Notification.Name("de.kjell.zencompanion.bookmarksDidChange")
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
        let result = try await saveWithoutNotifying(url: url, title: title)
        if result == .saved { notifyChanged() }
        return result
    }

    /// Tells open bookmark lists and menus to reload.
    static func notifyChanged() {
        DispatchQueue.main.async {
            NotificationCenter.default.post(name: .bookmarksDidChange, object: nil)
        }
    }

    private static func saveWithoutNotifying(url: String, title: String) async throws -> BookmarkSaveResult {
        switch activeSource() {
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
