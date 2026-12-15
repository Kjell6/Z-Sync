import Foundation

extension Notification.Name {
    /// Posted on the main queue after any bookmark write in this process
    /// (either source), so open lists and the browser menu refresh.
    static let bookmarksDidChange = Notification.Name("de.kjell.zencompanion.bookmarksDidChange")
}

/// What the browser's Save tile needs from the bookmark sources, with no UI
/// and no settings of its own. Tests hand in their own, so they never touch
/// the real bookmark file.
@MainActor
protocol BrowserBookmarksProviding {
    /// The sources switched on and usable right now, Custom first.
    func effectiveSources() -> [BookmarksSource]
    /// Where the page is saved in `source`, if it is; never networked.
    func destination(of url: String, in source: BookmarksSource) -> BookmarkDestination?
    /// Where the next save goes.
    func defaultDestination() -> BookmarkDestination?
    func save(url: String, title: String, to destination: BookmarkDestination) async throws -> BookmarkSaveResult
    /// False when the source held no such bookmark.
    func remove(url: String, from source: BookmarksSource) async throws -> Bool
    /// Moves the saved page to another place, across sources too.
    func move(url: String, title: String, from: BookmarkDestination, to: BookmarkDestination) async throws
    /// A source's tree without the network, for the destination menu.
    func tree(for source: BookmarksSource) -> [BookmarkNode]
    /// Reads Zen's folders and caches them; false when the read failed.
    @discardableResult func refreshZenTree() async -> Bool
    /// Confirms a page `destination` already holds really sits in its folder,
    /// moving it there when it does not; throws when the copy is missing.
    func confirmPlacement(url: String, to destination: BookmarkDestination) async throws
}

extension BrowserBookmarksProviding {
    /// Every effective source that holds the page.
    func sources(holding url: String) -> [BookmarksSource] {
        effectiveSources().filter { destination(of: url, in: $0) != nil }
    }

    @discardableResult
    func refreshZenTree() async -> Bool { false }

    func confirmPlacement(url: String, to destination: BookmarkDestination) async throws {}
}

/// The real sources behind `BrowserBookmarksProviding`.
@MainActor
struct LiveBrowserBookmarks: BrowserBookmarksProviding {
    nonisolated init() {}

    func effectiveSources() -> [BookmarksSource] { BookmarksSaving.effectiveSources() }

    func destination(of url: String, in source: BookmarksSource) -> BookmarkDestination? {
        BookmarksSaving.destination(of: url, in: source)
    }

    func defaultDestination() -> BookmarkDestination? { BookmarksSaving.lastDestination() }

    func save(url: String, title: String, to destination: BookmarkDestination) async throws -> BookmarkSaveResult {
        try await BookmarksSaving.save(url: url, title: title, to: destination)
    }

    func remove(url: String, from source: BookmarksSource) async throws -> Bool {
        try await BookmarksSaving.remove(url: url, from: source)
    }

    func move(url: String, title: String, from: BookmarkDestination, to: BookmarkDestination) async throws {
        try await BookmarksSaving.move(url: url, title: title, from: from, to: to)
    }

    func tree(for source: BookmarksSource) -> [BookmarkNode] {
        BookmarksSaving.tree(for: source) ?? []
    }

    @discardableResult
    func refreshZenTree() async -> Bool {
        await BookmarksSaving.refresh()
        return BookmarksSaving.tree(for: .zen) != nil
    }

    func confirmPlacement(url: String, to destination: BookmarkDestination) async throws {
        try await BookmarksSaving.confirmPlacement(url: url, to: destination)
    }
}

/// One entry point for "save this page as a bookmark", for either source:
/// Custom (the app's own file) or Zen (Firefox Sync). Each source has its own
/// switch; both, one or none can be on. The switches live in the App Group so
/// the Share Extension sees the same settings.
///
/// Android port: `BookmarksSaving` in `data/BookmarksSaving.kt`.
enum BookmarksSaving {
    /// The single source choice before the two switches. Read once to seed
    /// them: a stored `zen` turns Zen on and Custom off.
    static let legacySourceKey = "bookmarksSource"
    static let customEnabledKey = "bookmarksCustomEnabled"
    static let zenEnabledKey = "bookmarksZenEnabled"
    static let lastDestinationKey = "bookmarksLastDestination"
    static let zenToolbarOnlyKey = "bookmarksZenToolbarOnly"

    /// The Zen page shows only the Bookmarks Toolbar's contents. Off by default.
    static var zenToolbarOnly: Bool { storedBool(zenToolbarOnlyKey) ?? false }

    private static func storedBool(_ key: String) -> Bool? {
        if AppGroup.defaults.object(forKey: key) != nil { return AppGroup.defaults.bool(forKey: key) }
        if UserDefaults.standard.object(forKey: key) != nil { return UserDefaults.standard.bool(forKey: key) }
        return nil
    }

    private static var legacyZen: Bool {
        let raw = AppGroup.defaults.string(forKey: legacySourceKey)
            ?? UserDefaults.standard.string(forKey: legacySourceKey)
        return raw == BookmarksSource.zen.rawValue
    }

    /// The switch as stored, before the account is looked at. Custom is on
    /// and Zen off by default; a phone that used the old single choice keeps
    /// what it had.
    static func isEnabled(_ source: BookmarksSource) -> Bool {
        switch source {
        case .local: return storedBool(customEnabledKey) ?? !legacyZen
        case .zen: return storedBool(zenEnabledKey) ?? legacyZen
        }
    }

    static func setEnabled(_ source: BookmarksSource, _ enabled: Bool) {
        let key = source == .local ? customEnabledKey : zenEnabledKey
        AppGroup.defaults.set(enabled, forKey: key)
        UserDefaults.standard.set(enabled, forKey: key)
        notifyChanged()
    }

    /// The sources switched on and usable now, Custom first. Zen needs an
    /// account (or demo mode).
    static func effectiveSources() -> [BookmarksSource] {
        BookmarksSource.allCases.filter {
            BookmarksSource.isEffective(
                $0,
                enabled: isEnabled($0),
                isSignedIn: AccountStore.isSignedIn,
                isDemo: AccountStore.isDemo
            )
        }
    }

    /// Where the next save goes: the last place used, while its source is
    /// still on and its folder still there; otherwise the first effective
    /// source's root. Nil when no source is on.
    static func lastDestination() -> BookmarkDestination? {
        guard let destination = storedDestination() else { return nil }
        guard destination.source == .zen, zenToolbarOnly else { return destination }
        return inToolbar(destination, tree: tree(for: .zen) ?? [])
    }

    /// With Bookmarks Toolbar only, a save into a root the page hides would
    /// vanish: the default is the toolbar then, unless the folder is in it.
    static func inToolbar(_ destination: BookmarkDestination, tree: [BookmarkNode]) -> BookmarkDestination {
        // A tree leaves out an empty toolbar, and nothing may be cached yet:
        // the toolbar is the place either way.
        let toolbar = tree.first { $0.id == toolbarID }
        if let folderId = destination.folderId, toolbar?.node(withID: folderId) != nil { return destination }
        return BookmarkDestination(source: .zen, folderId: toolbarID)
    }

    /// The Bookmarks Toolbar root: always a place to save in, also while the
    /// tree does not list it.
    static let toolbarID = "toolbar"

    private static func storedDestination() -> BookmarkDestination? {
        let sources = effectiveSources()
        guard let first = sources.first else { return nil }
        if let raw = AppGroup.defaults.string(forKey: lastDestinationKey),
           let stored = BookmarkDestination(storageValue: raw),
           sources.contains(stored.source) {
            if let folderId = stored.folderId {
                if tree(for: stored.source)?.contains(where: { $0.node(withID: folderId)?.kind == .folder }) == true {
                    return stored
                }
                return BookmarkDestination(source: stored.source)
            }
            return stored
        }
        return BookmarkDestination(source: first)
    }

    static func rememberDestination(_ destination: BookmarkDestination) {
        AppGroup.defaults.set(destination.storageValue, forKey: lastDestinationKey)
    }

    /// The tree a source shows without touching the network: the Custom file,
    /// or the cached Zen tree. Nil when Zen has nothing cached yet.
    static func tree(for source: BookmarksSource) -> [BookmarkNode]? {
        switch source {
        case .local: return LocalBookmarksStore.shared.tree()
        case .zen: return BookmarksSyncService.cachedTree()
        }
    }

    /// Saves a page to `destination` and remembers it as the next default.
    /// `.alreadySaved` means the address was already in that source and
    /// nothing was written. Throws when the write failed, so no caller
    /// reports a save that did not land.
    static func save(url: String, title: String, to destination: BookmarkDestination) async throws -> BookmarkSaveResult {
        let result = try await saveWithoutNotifying(url: url, title: title, destination: destination)
        rememberDestination(destination)
        if result == .saved || result == .alreadySaved {
            // `.alreadySaved` refreshes too: the server holds the page but
            // this cache may not, and the Save tile reads the cache.
            if destination.source == .zen, !runsInShareExtension {
                await refreshZenCache(pending: .saved(url))
            }
            if result == .saved { notifyChanged() }
        }
        return result
    }

    /// Removes a page from `source`; false when it held no such bookmark. Zen
    /// can throw (a read-only account, the network), like `save`.
    static func remove(url: String, from source: BookmarksSource) async throws -> Bool {
        let removed = try await removeWithoutNotifying(url: url, source: source)
        if removed {
            if source == .zen, !runsInShareExtension {
                // The tree the cache still holds names the removed page until
                // the next read lands, so the removal is remembered even when
                // that read fails (otherwise the Save tile would re-bookmark).
                await refreshZenCache(pending: .removed(url))
            }
            notifyChanged()
        }
        return removed
    }

    /// Moves a saved page to another place. Inside one source it is that
    /// source's move; across sources the page is saved in the new one first
    /// and only then removed from the old one, so a failure never loses it.
    static func move(url: String, title: String, from: BookmarkDestination, to: BookmarkDestination) async throws {
        guard from != to else { return }
        rememberDestination(to)
        let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        if from.source == to.source {
            switch to.source {
            case .local:
                // A page that is gone, or a folder deleted after the sheet
                // opened, is a refused move: the caller must not report it as
                // done.
                guard let item = LocalBookmarksStore.shared.bookmark(forURL: trimmed) else {
                    throw BookmarksSyncError.notFound
                }
                try LocalBookmarksStore.shared.move(id: item.id, toParent: to.folderId, validatingParent: true)
            case .zen:
                var tree = try await zenTree()
                var node = bookmarkNode(in: tree, url: trimmed)
                if node == nil, isPendingZenSave(trimmed) {
                    // A save whose post-write refresh failed left the cache
                    // without the page: read the collection once before
                    // calling it gone. A failed read throws rather than
                    // reporting the bookmark as missing.
                    tree = try await BookmarksSyncService.fetchTree()
                    node = bookmarkNode(in: tree, url: trimmed)
                }
                guard let node else { throw BookmarksSyncError.notFound }
                let parent = tree.location(of: node.id)?.parent
                // The URL the record was matched by: a record another client
                // repointed meanwhile is refused instead of moved.
                try await BookmarksSyncService.move(
                    id: node.id,
                    parentid: to.zenParentID,
                    from: parent,
                    expectedBmkUri: node.url ?? trimmed
                )
                if !runsInShareExtension { await refreshZenCache(pending: nil) }
            }
            notifyChanged()
            return
        }
        let result = try await save(url: url, title: title, to: to)
        if result == .alreadySaved {
            // The destination already held the page, so `save` wrote nothing.
            // Move that copy into the chosen folder first: removing the
            // origin would otherwise leave the page somewhere else entirely.
            try await confirmPlacement(url: trimmed, to: to)
        }
        _ = try await remove(url: url, from: from.source)
    }

    /// Confirms that the copy `destination`'s source holds really sits in its
    /// folder, moving it there when it does not, and throws when the copy
    /// cannot be found: a caller must never drop one copy for a placement it
    /// did not verify. The Zen planner decides whether a write is needed — a
    /// displayed parent that already matches is not proof that the record is
    /// stored there, and it repairs stale source listings too (§7.6 rule 10).
    static func confirmPlacement(url: String, to destination: BookmarkDestination) async throws {
        switch destination.source {
        case .local:
            guard let item = LocalBookmarksStore.shared.bookmark(forURL: url) else {
                // The save just reported the page as present: a copy that
                // vanished means the origin must stay.
                throw BookmarksSyncError.notFound
            }
            guard item.parentId != destination.folderId else { return }
            // Strict: a folder that disappeared after the sheet opened must keep
            // the origin, not put the copy at the top level.
            try LocalBookmarksStore.shared.move(
                id: item.id,
                toParent: destination.folderId,
                validatingParent: true
            )
            notifyChanged()
        case .zen:
            // The save reported the copy from a fresh read, so it may be newer
            // than the cached tree: resolve it from the server, never from the
            // cache, or a stale cache would report it missing (or move the
            // wrong folder) and the origin would still be deleted.
            let tree = try await BookmarksSyncService.fetchTree()
            guard let node = bookmarkNode(in: tree, url: url) else {
                throw BookmarksSyncError.notFound
            }
            let parent = tree.location(of: node.id)?.parent
            // The planner rechecks the matched URL on its own read: a record
            // another client repointed meanwhile throws `changed`, so the
            // caller keeps the origin.
            try await BookmarksSyncService.move(
                id: node.id,
                parentid: destination.zenParentID,
                from: parent,
                expectedBmkUri: node.url ?? url
            )
            if !runsInShareExtension { await refreshZenCache(pending: nil) }
            notifyChanged()
        }
    }

    /// The cached Zen tree, or a fresh read when nothing is cached.
    private static func zenTree() async throws -> [BookmarkNode] {
        if let cached = BookmarksSyncService.cachedTree() { return cached }
        return try await BookmarksSyncService.fetchTree()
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
        if effectiveSources().contains(.zen) { await refreshZenCache(pending: nil) }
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
    ///
    /// Removals are kept the same way: a delete that landed but whose refresh
    /// failed leaves the old URL in the cache, and the Save tile must still
    /// answer "not bookmarked". Both sets belong to the sign-in that recorded
    /// them, so a refresh that finishes after a sign-out cannot leave an
    /// override for the next account.
    enum PendingZenWrite {
        case saved(String)
        case removed(String)
    }

    private static let pendingLock = NSLock()
    private static var pendingZenSaves: Set<String> = []
    private static var pendingZenRemovals: Set<String> = []
    /// The sign-in the two sets belong to. A different account starts clean.
    private static var pendingZenGeneration: Int?

    /// Test seam and sign-out hook: forgets the unconfirmed writes.
    static func forgetPendingZenWrites() {
        pendingLock.lock()
        pendingZenSaves.removeAll()
        pendingZenRemovals.removeAll()
        pendingZenGeneration = nil
        pendingLock.unlock()
    }

    /// True when this sign-in saved `url` and its refresh has not confirmed
    /// the tree yet. A set left by an earlier sign-in never answers.
    private static func isPendingZenSave(_ url: String) -> Bool {
        let generation = AccountStore.currentGeneration
        pendingLock.lock()
        defer { pendingLock.unlock() }
        guard pendingZenGeneration == generation, AccountStore.isCurrent(generation) else {
            return false
        }
        return pendingZenSaves.contains(url)
    }

    private static func isPendingZenRemoval(_ url: String) -> Bool {
        let generation = AccountStore.currentGeneration
        pendingLock.lock()
        defer { pendingLock.unlock() }
        guard pendingZenGeneration == generation, AccountStore.isCurrent(generation) else {
            return false
        }
        return pendingZenRemovals.contains(url)
    }

    /// Remembers a write whose refresh failed, but only for the sign-in that
    /// started it: inserting after a sign-out would leave the departed
    /// account's address bookmarked for the next account.
    private static func recordPendingZenWrite(_ write: PendingZenWrite, generation: Int) {
        let url: String
        switch write {
        case .saved(let value), .removed(let value):
            url = value.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        guard !url.isEmpty else { return }
        pendingLock.lock()
        defer { pendingLock.unlock() }
        guard AccountStore.isCurrent(generation) else { return }
        if pendingZenGeneration != generation {
            pendingZenSaves.removeAll()
            pendingZenRemovals.removeAll()
            pendingZenGeneration = generation
        }
        switch write {
        case .saved:
            pendingZenRemovals.remove(url)
            pendingZenSaves.insert(url)
        case .removed:
            pendingZenSaves.remove(url)
            pendingZenRemovals.insert(url)
        }
    }

    private static func saveWithoutNotifying(
        url: String,
        title: String,
        destination: BookmarkDestination
    ) async throws -> BookmarkSaveResult {
        switch destination.source {
        case .local:
            if LocalBookmarksStore.shared.bookmark(forURL: url) != nil {
                return .alreadySaved
            }
            try LocalBookmarksStore.shared.addBookmark(url: url, title: title, parentId: destination.folderId)
            return .saved
        case .zen:
            return try await BookmarksSyncService.add(url: url, title: title, parentid: destination.folderId)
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
            if let node = bookmarkNode(in: tree, url: trimmed) {
                // The record's own address goes into the guard: a saved
                // `…/page` must still match a lookup for `…/page/`, and a
                // later server-side rename must still read as changed.
                return try await deleteZenBookmark(id: node.id, url: node.url ?? trimmed)
            }
            // A write whose post-write refresh failed left the cache without
            // the address; read the collection once before saying it is gone.
            // A failed read throws instead of reading as "not there": the
            // caller shows the error rather than claiming no bookmark.
            guard isPendingZenSave(trimmed) || tree.isEmpty else { return false }
            let fresh = try await BookmarksSyncService.fetchTree()
            guard let node = bookmarkNode(in: fresh, url: trimmed) else { return false }
            return try await deleteZenBookmark(id: node.id, url: node.url ?? trimmed)
        }
    }

    /// Deletes the record, reporting `false` (the page is not bookmarked here
    /// any more) when the record turned out to hold another address — or was
    /// restored by another device. Only a record actually tombstoned reads as
    /// removed.
    private static func deleteZenBookmark(id: String, url: String) async throws -> Bool {
        do {
            try await BookmarksSyncService.delete(id: id, expectedBmkUri: url)
            return true
        } catch BookmarksSyncError.changed, BookmarksSyncError.restored {
            return false
        }
    }

    /// Test seam: the post-write refresh's tree read. Production fetches the
    /// Zen tree (which publishes it); a test hands in its own so it can fail
    /// or pause the refresh without a network.
    static var refreshTreeOverride: (() async throws -> [BookmarkNode])?

    /// Fetches and publishes the Zen tree (one publication path, see
    /// `BookmarksSyncService.publish`). A success reconciles every pending
    /// override. A failure keeps this write's override — a saved address stays
    /// bookmarked, a removed one stays removed — but only for the sign-in that
    /// started the refresh: signing out meanwhile must not leave it for the
    /// next account.
    static func refreshZenCache(pending write: PendingZenWrite?) async {
        let generation = AccountStore.currentGeneration
        do {
            if let refreshTreeOverride {
                _ = try await refreshTreeOverride()
            } else {
                _ = try await BookmarksSyncService.fetchTree()
            }
            if AccountStore.isCurrent(generation) { forgetPendingZenWrites() }
        } catch {
            guard let write else { return }
            recordPendingZenWrite(write, generation: generation)
        }
    }

    /// The first bookmark node for `url`, its children included.
    private static func bookmarkNode(in nodes: [BookmarkNode], url: String) -> BookmarkNode? {
        for node in nodes {
            if node.kind == .bookmark, BookmarkURL.same(node.url, url) { return node }
            if let found = bookmarkNode(in: node.children, url: url) { return found }
        }
        return nil
    }

    /// Where `source` holds this address, if it does. The Zen source answers
    /// from the last cached tree and this process's unconfirmed writes; no
    /// network is touched.
    static func destination(of url: String, in source: BookmarksSource) -> BookmarkDestination? {
        let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        switch source {
        case .local:
            guard let item = LocalBookmarksStore.shared.bookmark(forURL: trimmed) else { return nil }
            return BookmarkDestination(source: .local, folderId: item.parentId)
        case .zen:
            // A removal whose refresh failed wins over the stale cache: the
            // page is not bookmarked here any more.
            if isPendingZenRemoval(trimmed) { return nil }
            if let tree = BookmarksSyncService.cachedTree(),
               let node = bookmarkNode(in: tree, url: trimmed) {
                return BookmarkDestination(source: .zen, folderId: tree.location(of: node.id)?.parent)
            }
            return isPendingZenSave(trimmed) ? BookmarkDestination(source: .zen) : nil
        }
    }

    /// Whether any effective source holds this address.
    static func isBookmarked(url: String) -> Bool {
        effectiveSources().contains { destination(of: url, in: $0) != nil }
    }
}
