import Foundation
import Observation

/// The Zen (Firefox Sync) side of a bookmarks page, as the model needs it.
/// A protocol so the page's model can be tested without a network or a cached
/// tree in the App Group.
protocol ZenBookmarksProviding {
    func cachedTree() -> [BookmarkNode]?
    func fetchTree() async throws -> [BookmarkNode]
    func rename(id: String, title: String) async throws
    func delete(id: String) async throws
    func move(id: String, parentid: String, placement: BookmarkMovePlacement, from: String?) async throws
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
    func move(id: String, parentid: String, placement: BookmarkMovePlacement, from: String?) async throws {
        try await BookmarksSyncService.move(id: id, parentid: parentid, placement: placement, from: from)
    }
}

/// One visible row of a bookmarks page. Folders expand in place, so a row
/// knows the chain of open folders around it: the page draws one rounded
/// background per open folder, without indenting the rows.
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
    /// never rename, move or delete.
    let isRoot: Bool
    /// The folder holding the row; nil is the page's top level.
    var parentId: String? = nil
    /// The tree appends it under `unfiled` as an orphan: no writable sibling slot.
    var isAppended = false
    /// The row's position among its parent's children.
    var index: Int = 0
    /// The open folders the row sits in, outermost first. Empty at the top.
    var groups: [String] = []
    /// Per entry of `groups`: the row opens / closes that folder's background.
    var opensGroup: [Bool] = []
    var closesGroup: [Bool] = []
    /// A folder row that is open.
    var isExpanded = false
    /// The row has children (folders only).
    var hasChildren = false

    var isFolder: Bool { kind == .folder }
    var level: Int { groups.count }
}

/// What a bookmarks page shows at its top level. Zen's roots are not shown as
/// they are synced: the Bookmarks Toolbar's contents sit right on the page,
/// never in a folder of their own, and the other roots follow as folders when
/// they hold something of the user's. Custom has no roots and shows its tree.
///
/// Android port: `BookmarksLayout` in `ui/bookmarks/BookmarksModel.kt`.
struct BookmarksLayout {
    /// The rows right on the page, children of `parent`.
    let entries: [BookmarkNode]
    /// The root the top level stands for: moves and drops there land in it.
    /// Nil for Custom, and for a Zen tree with no toolbar and several roots.
    let parent: String?
    /// The other roots, shown as folders under `entries`.
    let folders: [BookmarkNode]

    var isEmpty: Bool { entries.isEmpty && folders.isEmpty }

    init(tree: [BookmarkNode], toolbarOnly: Bool) {
        guard tree.contains(where: \.isRoot) else {
            (entries, parent, folders) = (tree, nil, [])
            return
        }
        let toolbar = Self.toolbar(in: tree)
        let others = tree.filter {
            $0.id != Self.toolbarID && !$0.children.isEmpty && !Self.holdsOnlyFirefoxDefaults($0)
        }
        if toolbarOnly {
            // A tree without the toolbar is one whose toolbar is empty.
            (entries, parent, folders) = (toolbar?.children ?? [], Self.toolbarID, [])
        } else if toolbar?.children.isEmpty ?? true, others.count == 1 {
            // A single folder on an otherwise empty page: show what it holds.
            (entries, parent, folders) = (others[0].children, others[0].id, [])
        } else {
            (entries, parent, folders) = (toolbar?.children ?? [], toolbar?.id, others)
        }
    }

    static let toolbarID = "toolbar"

    static func toolbar(in tree: [BookmarkNode]) -> BookmarkNode? {
        tree.first { $0.id == toolbarID && $0.isRoot }
    }

    // MARK: - Firefox's default bookmarks

    /// Whether the Bookmarks Menu holds nothing but the folder of links every
    /// new Firefox profile starts with. Any change to that folder, a link
    /// added or removed, makes it the user's own, like anything else in the menu.
    static func holdsOnlyFirefoxDefaults(_ root: BookmarkNode) -> Bool {
        guard root.id == "menu" else { return false }
        return root.children.allSatisfy { child in
            switch child.kind {
            case .separator: return true
            case .bookmark: return false
            case .folder:
                let links = child.children.map { $0.kind == .bookmark ? firefoxLink($0.url) : nil }
                let known = Set(links.compactMap { $0 })
                return known.count == links.count && firefoxDefaults.contains(known)
            }
        }
    }

    /// The folders in Firefox's `default-bookmarks.html`: release, and Nightly
    /// with and without the link it also had in the toolbar. Addresses are
    /// without scheme, query and trailing slash.
    private static let firefoxDefaults: [Set<String>] = [
        [
            "support.mozilla.org/products/firefox",
            "support.mozilla.org/kb/customize-firefox-controls-buttons-and-toolbars",
            "www.mozilla.org/contribute",
            "www.mozilla.org/about",
        ],
        nightlyDefaults,
        nightlyDefaults.union(["www.mozilla.org/contribute"]),
    ]
    private static let nightlyDefaults: Set<String> = [
        "about:crashes",
        "blog.nightly.mozilla.org",
        "bugzilla.mozilla.org",
        "developer.mozilla.org",
        "addons.mozilla.org/firefox/addon/nightly-tester-tools",
        "planet.mozilla.org",
    ]

    /// `url` as `firefoxDefaults` spells it, or nil when it is none of them.
    private static func firefoxLink(_ url: String?) -> String? {
        guard let url else { return nil }
        if url == "about:crashes" { return url }
        guard let parts = URLComponents(string: url), let host = parts.host?.lowercased() else { return nil }
        let path = parts.path.split(separator: "/").map(String.init)
        // Older profiles carry the language: /en-US/about/.
        let hasLanguage = path.first?.wholeMatch(of: /[a-z]{2,3}(-[A-Za-z]{2,4})?/) != nil
        return [path, hasLanguage ? Array(path.dropFirst()) : path]
            .map { ([host] + $0).joined(separator: "/") }
            .first { link in firefoxDefaults.contains { $0.contains(link) } }
    }
}

/// One bookmarks page: a single source (Custom or Zen), its whole tree, and
/// which folders are open.
///
/// Custom bookmarks are read from the App Group file again on every load
/// because the Share Extension is a second process that may have written in
/// the meantime. Zen bookmarks show the cached tree at once and then refresh
/// from Firefox Sync; a failed refresh keeps the tree on screen and only adds
/// the error message, so a read-only account still sees its bookmarks.
@MainActor
@Observable
final class BookmarksModel {
    let source: BookmarksSource
    private let store: LocalBookmarksStore
    private let zen: any ZenBookmarksProviding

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

    /// Bumped when the account ends. A write that was in flight for the
    /// departing account must not touch the page when it comes back.
    private var sessionToken = 0

    /// Failed Zen moves whose undo no fresh tree has confirmed yet, oldest
    /// applied first: two moves can fail and their rereads overlap, and the
    /// last failing read is what puts every one of them back. `order` is when
    /// this model applied the optimistic move — two moves can start from the
    /// same index and fail in either order, and only undoing them
    /// newest-applied first restores the sibling order (§F46/X3).
    private var pendingReverts: [(id: String, origin: (parent: String?, index: Int), order: Int)] = []
    /// Numbers the optimistic Zen moves: only [pendingReverts] order uses it.
    private var moveOrder = 0
    /// Zen moves whose write has not answered yet. Pending undos wait for the
    /// last of them: an undo of the same parent split into two batches would
    /// reinsert same-index siblings in the wrong order, and the sort only
    /// orders entries undone together.
    private var zenMovesInFlight = 0

    private(set) var tree: [BookmarkNode] = []
    /// Open folders. Kept while the app runs; a folder that disappears just
    /// stops matching.
    private(set) var expanded: Set<String> = []

    /// Zen only: the page shows just the Bookmarks Toolbar's contents and
    /// hides the other roots (Bookmarks Menu, Mobile, Other).
    /// Read again on every `bookmarksDidChange`, which the setting posts.
    private(set) var toolbarOnly: Bool

    private(set) var loading = false
    private(set) var error: String?

    /// The page is the one on screen. Zen bookmarks go to the network only
    /// while it is (Android gates on `isActive` the same way).
    private(set) var isActive = false

    init(
        source: BookmarksSource,
        store: LocalBookmarksStore = .shared,
        zen: any ZenBookmarksProviding = LiveZenBookmarks(),
        toolbarOnly: Bool = BookmarksSaving.zenToolbarOnly
    ) {
        self.source = source
        self.toolbarOnly = toolbarOnly
        self.store = store
        self.zen = zen
        switch source {
        case .local: tree = store.tree()
        case .zen: tree = zen.cachedTree() ?? []
        }
        #if DEBUG
        expanded = StoreScreenshots.openFolders
        #endif
        changeObserver.token = NotificationCenter.default.addObserver(
            forName: .bookmarksDidChange,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in await self?.bookmarksChanged() }
        }
        // Signing out ends the Zen page's account: the departed account's rows
        // must not stay on screen.
        changeObserver.signedOutToken = NotificationCenter.default.addObserver(
            forName: .zenCompanionSignedOut,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in self?.sessionEnded() }
        }
    }

    // MARK: - What the page draws

    var isLocal: Bool { source == .local }

    /// What the page's top level shows (see `BookmarksLayout`).
    var layout: BookmarksLayout { BookmarksLayout(tree: tree, toolbarOnly: source == .zen && toolbarOnly) }

    /// The visible rows: the tree with every open folder's children right
    /// under it.
    var rows: [BookmarkRow] {
        var out: [BookmarkRow] = []
        func walk(_ nodes: [BookmarkNode], parent: String?, groups: [String]) {
            for (index, node) in nodes.enumerated() {
                let open = node.kind == .folder && expanded.contains(node.id)
                out.append(BookmarkRow(
                    id: node.id,
                    kind: Self.kind(node.kind),
                    title: node.title,
                    url: node.url,
                    isRoot: node.isRoot,
                    parentId: parent,
                    isAppended: node.isAppended,
                    index: index,
                    groups: groups,
                    isExpanded: open,
                    hasChildren: !node.children.isEmpty
                ))
                if open {
                    walk(node.children, parent: node.id, groups: groups + [node.id])
                }
            }
        }
        let layout = layout
        walk(layout.entries, parent: layout.parent, groups: [])
        walk(layout.folders, parent: nil, groups: [])
        // Where each open folder's background starts and ends.
        for i in out.indices {
            let groups = out[i].groups
            let previous = i > 0 ? out[i - 1].groups : []
            let next = i + 1 < out.count ? out[i + 1].groups : []
            out[i].opensGroup = groups.indices.map { k in !(previous.count > k && previous[k] == groups[k]) }
            out[i].closesGroup = groups.indices.map { k in !(next.count > k && next[k] == groups[k]) }
        }
        return out
    }

    private static func kind(_ kind: BookmarkNode.Kind) -> BookmarkRow.Kind {
        switch kind {
        case .folder: return .folder
        case .bookmark: return .bookmark
        case .separator: return .separator
        }
    }

    var showsEmptyState: Bool {
        !loading && layout.isEmpty && error == nil
    }

    func toggle(_ row: BookmarkRow) {
        guard row.isFolder else { return }
        if expanded.contains(row.id) { expanded.remove(row.id) } else { expanded.insert(row.id) }
    }

    func expand(_ id: String) { expanded.insert(id) }

    // MARK: - What each row allows

    /// Custom: everything but roots (there are none). Zen: bookmarks only;
    /// Zen folders keep their names.
    func canRename(_ row: BookmarkRow) -> Bool {
        guard !row.isRoot, row.kind != .separator else { return false }
        return isLocal || row.kind == .bookmark
    }

    /// Zen never deletes a folder (§7.6 rule 6).
    func canDelete(_ row: BookmarkRow) -> Bool {
        guard !row.isRoot else { return false }
        return isLocal || row.kind != .folder
    }

    /// Roots never move (§7.6 rule 10).
    func canMove(_ row: BookmarkRow) -> Bool { !row.isRoot }

    // MARK: - Loading

    /// Reads the source: the Custom file straight away, Zen from the cached
    /// tree first and then the network.
    func load() async {
        switch source {
        case .local:
            loading = false
            error = nil
            tree = store.tree()
        case .zen:
            if tree.isEmpty, let cached = zen.cachedTree() { tree = cached }
            await refreshZen()
        }
    }

    func setActive(_ active: Bool) async {
        guard isActive != active else { return }
        isActive = active
        guard active else { return }
        await load()
    }

    /// A write happened somewhere in the app. The Custom file is cheap to read
    /// back; Zen waits for the page to be on screen.
    func bookmarksChanged() async {
        toolbarOnly = BookmarksSaving.zenToolbarOnly
        guard isActive else {
            if source == .local { tree = store.tree() }
            return
        }
        await load()
    }

    private func sessionEnded() {
        guard source == .zen else { return }
        sessionToken += 1
        refreshGeneration += 1
        pendingReverts.removeAll()
        tree = []
        error = nil
        loading = false
    }

    /// Pull to refresh. Custom bookmarks have no server to ask.
    func refresh() async {
        switch source {
        case .local: tree = store.tree()
        case .zen: await refreshZen()
        }
    }

    private func refreshZen() async {
        refreshGeneration += 1
        let generation = refreshGeneration
        loading = tree.isEmpty
        error = nil
        do {
            let fresh = try await zen.fetchTree()
            guard generation == refreshGeneration else { return }
            tree = fresh
            pendingReverts.removeAll()
        } catch {
            guard generation == refreshGeneration else { return }
            self.error = error.zenUserMessage
            // No fresh tree is coming from this read, and a failed move may be
            // waiting for exactly this one: put it back instead of leaving the
            // rejected placement on screen.
            applyPendingReverts()
        }
        guard generation == refreshGeneration else { return }
        loading = false
    }

    // MARK: - Writes

    func rename(id: String, title: String) async {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        switch source {
        case .local:
            do {
                try store.rename(id: id, title: trimmed)
                tree = store.tree()
                BookmarksSaving.notifyChanged()
            } catch {
                self.error = BookmarksSaving.errorText(error)
            }
        case .zen:
            do {
                try await zen.rename(id: id, title: trimmed)
                BookmarksSaving.notifyChanged()
                await refreshZen()
            } catch {
                self.error = BookmarksSaving.errorText(error)
            }
        }
    }

    func delete(id: String) async {
        switch source {
        case .local:
            do {
                try store.delete(id: id)
                tree = store.tree()
                BookmarksSaving.notifyChanged()
            } catch {
                self.error = BookmarksSaving.errorText(error)
            }
        case .zen:
            do {
                try await zen.delete(id: id)
                BookmarksSaving.notifyChanged()
                await refreshZen()
            } catch {
                self.error = BookmarksSaving.errorText(error)
            }
        }
    }

    /// Whether `id` may land in `parent` (nil is the top level). A folder
    /// never goes into itself or its own subtree; Zen's top level holds only
    /// its roots.
    func canDrop(_ id: String, into parent: String?) -> Bool {
        let parent = parent ?? layout.parent
        guard id != parent else { return false }
        if source == .zen, parent == nil { return false }
        guard let node = tree.lazy.compactMap({ $0.node(withID: id) }).first, !node.isRoot else { return false }
        if let parent, node.node(withID: parent) != nil { return false }
        // No record backs the synthetic `unfiled`: nothing can be written there.
        if source == .zen, tree.contains(where: { $0.id == parent && $0.isSynthetic }) { return false }
        return true
    }

    /// Moves an entry into `parent` at `index` (its position among the
    /// parent's children once it is out of them; nil is the end), or next to
    /// `anchor` when the drag flow sends the sibling relation it dropped on —
    /// an index read off the page does not survive a fresh read whose order
    /// changed, while "after this row" does (§7.6 rule 10). The page shows the
    /// move at once; a Zen write that fails puts the tree back.
    func move(id: String, toParent parent: String?, index: Int? = nil, anchor: BookmarkMovePlacement? = nil) async {
        // Zen's top level stands for the root whose contents it shows.
        let parent = parent ?? layout.parent
        guard canDrop(id, into: parent) else { return }
        let before = tree
        let from = tree.location(of: id)?.parent
        let origin = before.location(of: id)
        moveOrder += 1
        let order = moveOrder
        // The relation is read from the page as drawn: the optimistic move
        // below already puts the entry where it will be.
        let placement = anchor ?? parent.map { movePlacement(of: id, in: $0, at: index, tree: before) } ?? .end
        if let parent {
            guard let moved = tree.moving(id, into: parent, at: index) else { return }
            tree = moved
            expanded.insert(parent)
        } else {
            let removal = tree.removing(id)
            guard let node = removal.node else { return }
            var top = removal.tree
            top.insert(node, at: min(max(index ?? top.count, 0), top.count))
            tree = top
        }
        switch source {
        case .local:
            do {
                try store.move(id: id, toParent: parent, index: index)
                tree = store.tree()
                BookmarksSaving.notifyChanged()
            } catch {
                tree = before
                self.error = BookmarksSaving.errorText(error)
            }
        case .zen:
            guard let parent else { return }
            let session = sessionToken
            zenMovesInFlight += 1
            do {
                try await zen.move(id: id, parentid: parent, placement: placement, from: from)
                zenMovesInFlight -= 1
                // Signing out meanwhile: the page is gone and the departed
                // account's tree must not be published by this completion.
                guard session == sessionToken else { return }
                // This row is where the server now has it: an older failed
                // move of the same row must not put it back.
                pendingReverts.removeAll { $0.id == id }
                BookmarksSaving.notifyChanged()
                await refreshZen()
            } catch {
                zenMovesInFlight -= 1
                guard session == sessionToken else { return }
                // A failed write may still have landed in part on the other
                // devices, and another move may have run meanwhile: a whole
                // tree snapshot is never put back. The server is read again;
                // when that read fails too, every failed move still pending is
                // undone, one entry at a time.
                if let origin { pendingReverts.append((id: id, origin: origin, order: order)) }
                await reconcileFailedMove()
                // Signing out while the recovery read ran clears the page: the
                // departed account's error must not land on it.
                guard session == sessionToken else { return }
                self.error = BookmarksSaving.errorText(error)
            }
        }
    }

    /// The sibling relation `index` means among `parent`'s displayed children,
    /// with the moved entry out of them: the row it lands before, or the end.
    /// The page sends the relation rather than the position, so the user's
    /// choice survives an order change on the server (§7.6 rule 10).
    private func movePlacement(
        of id: String,
        in parent: String,
        at index: Int?,
        tree: [BookmarkNode]
    ) -> BookmarkMovePlacement {
        let siblings = (tree.lazy.compactMap { $0.node(withID: parent) }.first?.children ?? [])
            .map(\.id)
            .filter { $0 != id }
        guard let index, index >= 0, index < siblings.count else { return .end }
        if index == 0 { return .start }
        return .before(siblings[index])
    }

    /// A failed Zen move's tree: the server's answer when it can be read
    /// (authoritative), otherwise every failed move still pending is put back
    /// where it was, against the tree on screen, so another move's placement
    /// survives.
    private func reconcileFailedMove() async {
        refreshGeneration += 1
        let generation = refreshGeneration
        do {
            let fresh = try await zen.fetchTree()
            guard generation == refreshGeneration else { return }
            tree = fresh
            pendingReverts.removeAll()
            return
        } catch {
            // An earlier, now-superseded reconciliation left its move in
            // `pendingReverts`: no fresh tree was published, so this one
            // undoes them all instead of dropping an undo on the floor.
            guard generation == refreshGeneration else { return }
        }
        applyPendingReverts()
    }

    /// Puts every failed move a fresh tree has not confirmed back where it was,
    /// newest applied move first: a later move recorded its origin index in a
    /// tree the earlier moves were already out of, so undoing them in failure
    /// order would reverse same-index siblings ([b-m1, b-m2] would come back
    /// as [b-m2, b-m1]).
    private func applyPendingReverts() {
        // A move still in flight settles with its own read: the undo waits
        // for it, so every pending entry is undone in one ordered batch.
        guard !pendingReverts.isEmpty, zenMovesInFlight == 0 else { return }
        var reverted = tree
        for pending in pendingReverts.sorted(by: { $0.order > $1.order }) {
            guard let parent = pending.origin.parent,
                  let moved = reverted.moving(pending.id, into: parent, at: pending.origin.index)
            else { continue }
            reverted = moved
        }
        pendingReverts.removeAll()
        tree = reverted
    }

    /// Custom only: a new folder, at the top level or inside `parentId`.
    func newFolder(title: String, parentId: String? = nil) {
        guard source == .local else { return }
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        do {
            try store.addFolder(title: trimmed, parentId: parentId)
            if let parentId { expanded.insert(parentId) }
            tree = store.tree()
            BookmarksSaving.notifyChanged()
        } catch {
            self.error = BookmarksSaving.errorText(error)
        }
    }

    // MARK: - Move destinations

    /// One place in the Move menu: nil id is the Custom top level.
    struct MoveDestination: Identifiable, Equatable {
        let folderId: String?
        let title: String
        let depth: Int
        let isCurrent: Bool
        var id: String { folderId ?? "" }
    }

    /// Every folder the entry can move into, outer folders first; the entry
    /// itself and its subtree are left out. Custom starts with the top level.
    /// A toolbar-only Zen page offers only the toolbar root, as its top level,
    /// and the folders below it.
    func moveDestinations(for id: String) -> [MoveDestination] {
        let current = tree.location(of: id)?.parent
        var out: [MoveDestination] = []
        if source == .local {
            out.append(MoveDestination(
                folderId: nil,
                title: String(localized: "bookmarks.top_level"),
                depth: 0,
                isCurrent: current == nil
            ))
        }
        var visited = Set<String>()
        func walk(_ nodes: [BookmarkNode], depth: Int) {
            for node in nodes where node.kind == .folder && node.id != id && visited.insert(node.id).inserted {
                // No record backs the synthetic `unfiled` (§7.6 tree rule 3).
                if node.isSynthetic {
                    walk(node.children, depth: depth)
                    continue
                }
                out.append(MoveDestination(
                    folderId: node.id,
                    title: BookmarkDestinationNames.folderName(node),
                    depth: depth,
                    isCurrent: node.id == current
                ))
                walk(node.children, depth: depth + 1)
            }
        }
        let hidesOtherRoots = source == .zen && toolbarOnly
        walk(hidesOtherRoots ? tree.filter { $0.id == BookmarksLayout.toolbarID } : tree, depth: 0)
        return out
    }
}
