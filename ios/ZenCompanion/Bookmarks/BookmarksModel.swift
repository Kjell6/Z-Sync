import Foundation
import Observation

/// The Zen (Firefox Sync) side of the bookmarks page, as the model needs it.
/// A protocol so the page's model can be tested without a network or a cached
/// tree in the App Group.
protocol ZenBookmarksProviding {
    func cachedTree() -> [BookmarkNode]?
    func fetchTree() async throws -> [BookmarkNode]
    func rename(id: String, title: String) async throws
    func delete(id: String) async throws
}

/// The real Zen bookmarks: the cached tree first, then the sync service.
struct LiveZenBookmarks: ZenBookmarksProviding {
    func cachedTree() -> [BookmarkNode]? { BookmarksSyncService.cachedTree() }
    func fetchTree() async throws -> [BookmarkNode] { try await BookmarksSyncService.fetchTree() }
    func rename(id: String, title: String) async throws {
        try await BookmarksSyncService.rename(id: id, title: title)
    }
    func delete(id: String) async throws {
        try await BookmarksSyncService.delete(id: id)
    }
}

/// One row of the bookmarks page, whichever source it comes from. Folders
/// open in place; bookmarks open in the browser.
struct BookmarkRow: Identifiable, Equatable {
    enum Kind: Equatable {
        case bookmark
        case folder
        case separator
    }

    let id: String
    let kind: Kind
    let title: String
    let url: String?
    /// A Zen contract root (`toolbar`, `menu`, …). Roots read like folders and
    /// never rename or delete.
    let isRoot: Bool

    var isFolder: Bool { kind == .folder }
}

/// The bookmarks page's state: which source is shown, the folder the reader
/// is inside, the rows of that folder and the Zen tree behind them.
///
/// Local bookmarks are read from the App Group file again on every load
/// because the Share Extension is a second process that may have written in
/// the meantime. Zen bookmarks show the cached tree at once and then refresh
/// from Firefox Sync; a failed refresh keeps the tree on screen and only adds
/// the error message, so a read-only account still sees its bookmarks.
@MainActor
@Observable
final class BookmarksModel {
    private let store: LocalBookmarksStore
    private let sourceProvider: () -> BookmarksSource
    private let zen: any ZenBookmarksProviding
    /// Holds the change observer. A small box so the observer is removed when
    /// the model goes, without touching actor state from `deinit`.
    private final class ChangeObserver {
        var token: NSObjectProtocol?
        var signedOutToken: NSObjectProtocol?
        deinit {
            if let token { NotificationCenter.default.removeObserver(token) }
            if let signedOutToken { NotificationCenter.default.removeObserver(signedOutToken) }
        }
    }
    private let changeObserver = ChangeObserver()

    /// Bumped by every Zen refresh: a completion that is no longer the newest
    /// one must not publish its tree, error or loading state.
    private var refreshGeneration = 0

    /// The source in effect right now (a stored `zen` while signed out reads
    /// as local, see `BookmarksSource.effective`).
    private(set) var source: BookmarksSource

    /// The folder the reader has opened, outermost first. Empty is the root.
    private(set) var trail: [BookmarkRow] = []

    /// The rows directly inside the open folder, in saved order.
    private(set) var localRows: [BookmarkItem] = []
    private(set) var zenRows: [BookmarkNode] = []
    private(set) var zenTree: [BookmarkNode] = []

    private(set) var loading = false
    private(set) var error: String?

    /// The page is the one on screen. Zen bookmarks go to the network only
    /// while it is: a write from the browser or the Share Extension while the
    /// page is closed only marks the tree stale, and the fetch happens when
    /// the page appears (Android gates on `isActive` the same way).
    private(set) var isActive = false

    init(
        store: LocalBookmarksStore = .shared,
        source: @escaping () -> BookmarksSource = { BookmarksSaving.activeSource() },
        zen: any ZenBookmarksProviding = LiveZenBookmarks()
    ) {
        self.store = store
        self.sourceProvider = source
        self.zen = zen
        self.source = source()
        if self.source == .zen {
            self.zenTree = zen.cachedTree() ?? []
            self.zenRows = self.zenTree
        }
        localRows = store.children(of: nil)
        changeObserver.token = NotificationCenter.default.addObserver(
            forName: .bookmarksDidChange,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in await self?.bookmarksChanged() }
        }
        // Signing out (or a session expiring) changes the effective source:
        // a Zen sheet that is open must switch to local at once, not keep
        // showing the departed account's rows until it is closed.
        changeObserver.signedOutToken = NotificationCenter.default.addObserver(
            forName: .zenCompanionSignedOut,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in await self?.sessionChanged() }
        }
    }

    // MARK: - What the page draws

    var rows: [BookmarkRow] {
        switch source {
        case .local:
            return localRows.map { item in
                BookmarkRow(
                    id: item.id,
                    kind: item.kind == .folder ? .folder : .bookmark,
                    title: item.title,
                    url: item.url,
                    isRoot: false
                )
            }
        case .zen:
            return zenRows.map { node in
                BookmarkRow(
                    id: node.id,
                    kind: node.kind == .separator
                        ? .separator
                        : (node.kind == .folder ? .folder : .bookmark),
                    title: node.title,
                    url: node.url,
                    isRoot: node.isRoot
                )
            }
        }
    }

    var folderTitle: String? { trail.last?.title }

    var canGoBack: Bool { !trail.isEmpty }

    /// The small caption under the page title: the local source's own name
    /// reads as "In This App", Zen's as "Zen".
    var sourceCaption: String {
        switch source {
        case .local: return String(localized: "bookmarks.source_caption.local")
        case .zen: return String(localized: "bookmarks.source_caption.zen")
        }
    }

    /// Only local bookmarks can be edited from this page; Zen folders are
    /// read-only, and local folders get the full menu.
    var isLocal: Bool { source == .local }

    var showsEmptyState: Bool {
        !loading && rows.isEmpty && error == nil
    }

    // MARK: - Loading

    /// Reads the active source: the local file straight away, Zen from the
    /// cached tree first and then the network.
    func load() async {
        let active = sourceProvider()
        if active != source {
            source = active
            trail = []
        }
        switch source {
        case .local:
            loading = false
            error = nil
            reloadLocal()
        case .zen:
            if zenTree.isEmpty, let cached = zen.cachedTree() {
                zenTree = cached
            }
            reloadZen()
            await refreshZen()
        }
    }

    /// The page came on screen (the pager settled on it, or the sheet opened)
    /// or went off it. Becoming visible is when a stale Zen tree refreshes.
    func setActive(_ active: Bool) async {
        guard isActive != active else { return }
        isActive = active
        guard active else { return }
        await load()
    }

    /// A write happened somewhere in the app (the browser menu, the share
    /// sheet's own in-process path, another page). The local file is cheap to
    /// read back; Zen waits for the page to be on screen, so a save from the
    /// mini-browser never reads the whole collection for a page nobody sees.
    func bookmarksChanged() async {
        guard isActive else {
            if source == .local { reloadLocal() }
            return
        }
        await load()
    }

    /// The account ended somewhere in the app. Re-resolve the source right
    /// away; a stored `zen` now reads as local, and the sheet shows this
    /// phone's own bookmarks instead of the departed account's tree.
    private func sessionChanged() async {
        let active = sourceProvider()
        guard active != source else { return }
        source = active
        trail = []
        error = nil
        await load()
    }

    /// Pull-to-refresh for the Zen source. Local bookmarks have no server to
    /// ask, so a pull only reads the file again.
    func refresh() async {
        switch source {
        case .local:
            reloadLocal()
        case .zen:
            await refreshZen()
        }
    }

    private func refreshZen() async {
        // Only the Zen source reads the collection: a completion that arrives
        // after the model switched to local must not show a Zen error or trim
        // a local trail against `zenTree`.
        guard source == .zen else { return }
        refreshGeneration += 1
        let generation = refreshGeneration
        // The source that asked for this read: a completion after switching to
        // local must not apply the Zen tree or the trail cleanup.
        let capturedSource = source
        loading = zenTree.isEmpty && zenRows.isEmpty
        error = nil
        do {
            let tree = try await zen.fetchTree()
            guard generation == refreshGeneration, source == capturedSource else { return }
            zenTree = tree
        } catch {
            guard generation == refreshGeneration, source == capturedSource else { return }
            self.error = error.zenUserMessage
        }
        guard generation == refreshGeneration, source == capturedSource else { return }
        loading = false
        reloadZen()
        trimTrailToExistingFolders()
    }

    private func reloadLocal() {
        trimLocalTrail()
        let parent = trail.last?.id
        localRows = store.children(of: parent)
    }

    private func reloadZen() {
        let parent = trail.last?.id
        if let parent {
            zenRows = node(in: zenTree, id: parent)?.children ?? []
        } else {
            zenRows = zenTree
        }
    }

    private func node(in nodes: [BookmarkNode], id: String) -> BookmarkNode? {
        for node in nodes {
            if node.id == id { return node }
            if let found = self.node(in: node.children, id: id) { return found }
        }
        return nil
    }

    /// A folder may have been renamed or deleted elsewhere: keep the trail but
    /// drop the folders that are no longer in the tree, so the page never
    /// shows a folder that does not exist. Comparing the whole trail (not its
    /// count) also picks up a folder that was renamed without its depth
    /// changing.
    private func trimTrailToExistingFolders() {
        guard !trail.isEmpty else { return }
        var valid: [BookmarkRow] = []
        for entry in trail {
            guard let node = node(in: zenTree, id: entry.id), node.kind == .folder else { break }
            valid.append(BookmarkRow(
                id: node.id,
                kind: .folder,
                title: node.title,
                url: nil,
                isRoot: node.isRoot
            ))
        }
        if valid != trail {
            trail = valid
            reloadZen()
        }
    }

    /// The same for the local file: the Share Extension (or another delete)
    /// can take a folder away under the reader.
    private func trimLocalTrail() {
        guard !trail.isEmpty else { return }
        var valid: [BookmarkRow] = []
        var parent: String?
        for entry in trail {
            guard let item = store.children(of: parent).first(where: { $0.id == entry.id && $0.kind == .folder })
            else { break }
            valid.append(BookmarkRow(
                id: item.id,
                kind: .folder,
                title: item.title,
                url: nil,
                isRoot: false
            ))
            parent = item.id
        }
        if valid != trail {
            trail = valid
        }
    }

    // MARK: - Folder navigation

    func enter(_ row: BookmarkRow) {
        guard row.isFolder else { return }
        trail.append(row)
        switch source {
        case .local: reloadLocal()
        case .zen: reloadZen()
        }
    }

    func goBack() {
        guard !trail.isEmpty else { return }
        trail.removeLast()
        switch source {
        case .local: reloadLocal()
        case .zen: reloadZen()
        }
    }

    func goToRoot() {
        guard !trail.isEmpty else { return }
        trail = []
        switch source {
        case .local: reloadLocal()
        case .zen: reloadZen()
        }
    }

    // MARK: - Writes

    func rename(id: String, title: String) async {
        switch source {
        case .local:
            do {
                try store.rename(id: id, title: title)
                reloadLocal()
                BookmarksSaving.notifyChanged()
            } catch {
                // A failed write stays visible: the error is set and no
                // change notification reloads it away.
                self.error = BookmarksSaving.errorText(error)
            }
        case .zen:
            // The source that issued the write: a completion after a sign-out
            // switched the page to local must not refresh (that would show a
            // Zen error and trim the local trail against the Zen tree).
            let origin = source
            do {
                try await zen.rename(id: id, title: title)
                // The write landed either way, so other views still reload.
                BookmarksSaving.notifyChanged()
                guard source == origin else { return }
                await refreshZen()
            } catch {
                guard source == origin else { return }
                self.error = BookmarksSaving.errorText(error)
            }
        }
    }

    func delete(id: String) async {
        switch source {
        case .local:
            do {
                try store.delete(id: id)
                reloadLocal()
                BookmarksSaving.notifyChanged()
            } catch {
                self.error = BookmarksSaving.errorText(error)
            }
        case .zen:
            let origin = source
            do {
                try await zen.delete(id: id)
                BookmarksSaving.notifyChanged()
                guard source == origin else { return }
                await refreshZen()
            } catch {
                guard source == origin else { return }
                self.error = BookmarksSaving.errorText(error)
            }
        }
    }

    /// Local only: the Zen source is read-only apart from rename and delete.
    func move(id: String, toParent parentId: String?) {
        guard source == .local else { return }
        do {
            try store.move(id: id, toParent: parentId)
            reloadLocal()
            BookmarksSaving.notifyChanged()
        } catch {
            self.error = BookmarksSaving.errorText(error)
        }
    }

    /// Local only: a new folder inside the folder the reader has open.
    func newFolder(title: String) {
        guard source == .local else { return }
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        do {
            try store.addFolder(title: trimmed, parentId: trail.last?.id)
            reloadLocal()
            BookmarksSaving.notifyChanged()
        } catch {
            self.error = BookmarksSaving.errorText(error)
        }
    }

    // MARK: - Move destinations

    /// Every folder a local bookmark or folder can move into: the top level
    /// first, then the whole folder tree with its path as the title. The moved
    /// item and everything under it are left out (nothing can move into
    /// itself).
    func moveDestinations(for id: String?) -> [BookmarkRow] {
        guard source == .local else { return [] }
        let excluded: Set<String> = {
            guard let id else { return [] }
            var ids: Set<String> = [id]
            var pending = [id]
            while let current = pending.popLast() {
                for item in store.children(of: current) {
                    if ids.insert(item.id).inserted { pending.append(item.id) }
                }
            }
            return ids
        }()

        var destinations: [BookmarkRow] = [
            BookmarkRow(
                id: "",
                kind: .folder,
                title: String(localized: "bookmarks.top_level"),
                url: nil,
                isRoot: false
            )
        ]
        func walk(_ parentId: String?, path: String) {
            for item in store.children(of: parentId) where item.kind == .folder {
                guard !excluded.contains(item.id) else { continue }
                let title = path.isEmpty ? item.title : "\(path) / \(item.title)"
                destinations.append(BookmarkRow(
                    id: item.id,
                    kind: .folder,
                    title: title,
                    url: nil,
                    isRoot: false
                ))
                walk(item.id, path: title)
            }
        }
        walk(nil, path: "")
        return destinations
    }
}

extension BookmarksSource {
    /// The settings choice's own label.
    var title: String {
        switch self {
        case .local: return String(localized: "bookmarks.source_option.local")
        case .zen: return String(localized: "bookmarks.source_option.zen")
        }
    }
}
