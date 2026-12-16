import Foundation

/// The two bookmark sources: the app's own ("Custom", kept on the phone and
/// working signed out) and the account's Zen (Firefox Sync) bookmarks. Each
/// has its own switch in Settings and its own page in the pager.
enum BookmarksSource: String, CaseIterable, Equatable, Hashable {
    case local
    case zen

    /// Zen bookmarks need an account (demo mode carries the same data). A
    /// switched-on Zen source is kept on sign-out and comes back on sign-in.
    static func isEffective(_ source: BookmarksSource, enabled: Bool, isSignedIn: Bool, isDemo: Bool) -> Bool {
        switch source {
        case .local: return enabled
        case .zen: return enabled && (isSignedIn || isDemo)
        }
    }
}

/// Where a bookmark is saved: a source plus a folder in it. A nil folder is
/// the Custom top level, or Zen's Mobile Bookmarks.
struct BookmarkDestination: Equatable, Hashable {
    let source: BookmarksSource
    var folderId: String?

    init(source: BookmarksSource, folderId: String? = nil) {
        self.source = source
        let trimmed = folderId?.trimmingCharacters(in: .whitespacesAndNewlines)
        // Zen's `mobile` is the source's own root: the same place as nil.
        if trimmed?.isEmpty ?? true || (source == .zen && trimmed == "mobile") {
            self.folderId = nil
        } else {
            self.folderId = trimmed
        }
    }

    /// `custom`, `custom:<id>`, `zen` or `zen:<id>`.
    var storageValue: String {
        let prefix = source == .local ? "custom" : "zen"
        guard let folderId else { return prefix }
        return "\(prefix):\(folderId)"
    }

    init?(storageValue: String) {
        let parts = storageValue.split(separator: ":", maxSplits: 1).map(String.init)
        guard let head = parts.first else { return nil }
        switch head {
        case "custom": self.init(source: .local, folderId: parts.count > 1 ? parts[1] : nil)
        case "zen": self.init(source: .zen, folderId: parts.count > 1 ? parts[1] : nil)
        default: return nil
        }
    }

    /// The Zen folder id this destination writes to.
    var zenParentID: String { folderId ?? "mobile" }
}

/// One entry of the local bookmarks: a page, or a folder that holds others.
/// `parentId` nil means the top level. Order inside a folder is the order of
/// the stored array, which is why the whole list is kept as one array.
struct BookmarkItem: Codable, Equatable, Identifiable {
    enum Kind: String, Codable {
        case bookmark
        case folder
    }

    let id: String
    let kind: Kind
    var title: String
    /// A bookmark's address; always nil for a folder.
    var url: String?
    var parentId: String?
    var dateAdded: Int64
}

/// The bookmarks kept on this phone, in the App Group so the Share Extension
/// can write them too. One JSON file, rewritten atomically after every change.
/// The file is read again before each mutation because the extension is a
/// second process: whatever it wrote in the meantime must not be lost.
///
/// Android port: `LocalBookmarks` in `data/LocalBookmarks.kt`.
final class LocalBookmarksStore {
    static let shared = LocalBookmarksStore()

    private static let version = 1
    private let fileURL: URL

    init(fileURL: URL = AppGroup.container.appendingPathComponent("bookmarks.json")) {
        self.fileURL = fileURL
    }

    // MARK: - Reading

    /// The items directly inside `parentId`, in their saved order.
    func children(of parentId: String?) -> [BookmarkItem] {
        load().filter { $0.parentId == parentId }
    }

    /// The saved bookmark for an address (trimmed, `BookmarkURL.same`),
    /// anywhere in the tree. Nil when the address is not saved.
    func bookmark(forURL url: String) -> BookmarkItem? {
        let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        return load().first { $0.kind == .bookmark && BookmarkURL.same($0.url, trimmed) }
    }

    func isBookmarked(url: String) -> Bool {
        bookmark(forURL: url) != nil
    }

    /// Every entry, in saved order.
    func items() -> [BookmarkItem] {
        load()
    }

    // MARK: - Writing

    /// Changes the whole list in one write, for an import: all of it lands or
    /// none of it.
    func rewrite(_ change: (inout [BookmarkItem]) -> Void) throws {
        try coordinateWrite { fileURL in
            var items = load(from: fileURL)
            change(&items)
            try save(items, to: fileURL)
        }
    }

    /// Saves a page at the end of its folder. An address already saved
    /// anywhere is returned as it is, so no duplicate is made. An empty title
    /// becomes the address's host.
    ///
    /// Throws when the file could not be written: callers must not report a
    /// save that did not land.
    @discardableResult
    func addBookmark(url: String, title: String, parentId: String? = nil) throws -> BookmarkItem {
        let trimmedURL = url.trimmingCharacters(in: .whitespacesAndNewlines)
        return try coordinateWrite { fileURL in
            var items = load(from: fileURL)
            if let existing = items.first(where: { $0.kind == .bookmark && BookmarkURL.same($0.url, trimmedURL) }) {
                return existing
            }
            let trimmedTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
            let item = BookmarkItem(
                id: UUID().uuidString,
                kind: .bookmark,
                title: trimmedTitle.isEmpty ? (URL(string: trimmedURL)?.host ?? trimmedURL) : trimmedTitle,
                url: trimmedURL,
                parentId: resolvedParent(parentId, in: items),
                dateAdded: Self.now
            )
            items.append(item)
            try save(items, to: fileURL)
            return item
        }
    }

    /// Saves an empty folder at the end of its parent.
    @discardableResult
    func addFolder(title: String, parentId: String? = nil) throws -> BookmarkItem {
        try coordinateWrite { fileURL in
            var items = load(from: fileURL)
            let item = BookmarkItem(
                id: UUID().uuidString,
                kind: .folder,
                title: title.trimmingCharacters(in: .whitespacesAndNewlines),
                url: nil,
                parentId: resolvedParent(parentId, in: items),
                dateAdded: Self.now
            )
            items.append(item)
            try save(items, to: fileURL)
            return item
        }
    }

    /// Renames an entry. An empty title is ignored.
    func rename(id: String, title: String) throws {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        try coordinateWrite { fileURL in
            var items = load(from: fileURL)
            guard let index = items.firstIndex(where: { $0.id == id }) else { return }
            guard items[index].title != trimmed else { return }
            items[index].title = trimmed
            try save(items, to: fileURL)
        }
    }

    /// Moves an entry into `parentId` at `index`: its position among that
    /// folder's entries once it is out of them (nil, or past the end, is the
    /// end). A folder cannot go into itself or one of its own descendants. An
    /// unknown target means the top level, unless `validatingParent` is set: a
    /// caller that promised a folder then gets `notFound` instead of a move
    /// into the top level.
    func move(id: String, toParent parentId: String?, index: Int? = nil, validatingParent: Bool = false) throws {
        try coordinateWrite { fileURL in
            var items = load(from: fileURL)
            guard let current = items.firstIndex(where: { $0.id == id }) else { return }
            let target = try validatedParent(parentId, in: items, validating: validatingParent)
            if let target {
                guard target != id else { return }
                guard !Self.descendantIDs(of: id, in: items).contains(target) else { return }
            }
            var moved = items.remove(at: current)
            moved.parentId = target
            // Order inside a folder is array order, so the entry lands right
            // before the sibling that will follow it, or after the last one.
            let siblings = items.indices.filter { items[$0].parentId == target }
            let position = index.map { max(0, $0) } ?? siblings.count
            if position < siblings.count {
                items.insert(moved, at: siblings[position])
            } else {
                items.append(moved)
            }
            try save(items, to: fileURL)
        }
    }

    /// Every entry as a tree, in saved order: the same shape the Zen source
    /// builds, so the page and the destination menu draw both alike.
    func tree() -> [BookmarkNode] {
        let items = load()
        var byParent: [String?: [BookmarkItem]] = [:]
        for item in items { byParent[item.parentId, default: []].append(item) }
        func nodes(_ parent: String?, visited: Set<String>) -> [BookmarkNode] {
            (byParent[parent] ?? []).compactMap { item in
                guard !visited.contains(item.id) else { return nil }
                return BookmarkNode(
                    id: item.id,
                    kind: item.kind == .folder ? .folder : .bookmark,
                    title: item.title,
                    url: item.url,
                    children: item.kind == .folder ? nodes(item.id, visited: visited.union([item.id])) : []
                )
            }
        }
        return nodes(nil, visited: [])
    }

    /// Deletes an entry; a folder takes everything under it along.
    func delete(id: String) throws {
        try coordinateWrite { fileURL in
            var items = load(from: fileURL)
            guard items.contains(where: { $0.id == id }) else { return }
            var removed: Set<String> = []
            var pending = [id]
            while let current = pending.popLast() {
                guard removed.insert(current).inserted else { continue }
                for item in items where item.parentId == current {
                    pending.append(item.id)
                }
            }
            items.removeAll { removed.contains($0.id) }
            try save(items, to: fileURL)
        }
    }

    /// Runs a read-modify-write of the file inside one `NSFileCoordinator`
    /// write. The Share Extension is a second process writing the same App
    /// Group file; without this, two overlapping adds each read the file
    /// before the other's write and the last writer silently drops a
    /// bookmark. Apple's coordinator is cross-process and serializes by URL,
    /// which is exactly what the two processes share.
    ///
    /// A failed coordination (it reports why) still lets the write happen:
    /// losing coordination is better than losing the user's bookmark. A
    /// failure from the body itself always propagates.
    private func coordinateWrite<T>(_ body: (URL) throws -> T) throws -> T {
        var result: T?
        var thrown: Error?
        var coordinationError: NSError?
        NSFileCoordinator(filePresenter: nil).coordinate(
            writingItemAt: fileURL,
            options: .forMerging,
            error: &coordinationError
        ) { url in
            do {
                result = try body(url)
            } catch {
                thrown = error
            }
        }
        if let thrown { throw thrown }
        if let result { return result }
        return try body(fileURL)
    }

    // MARK: - File

    /// Everything the file holds, with unknown or broken entries skipped.
    private func load() -> [BookmarkItem] {
        load(from: fileURL)
    }

    private func load(from fileURL: URL) -> [BookmarkItem] {
        guard let data = try? Data(contentsOf: fileURL),
              let object = try? JSONSerialization.jsonObject(with: data),
              let root = object as? [String: Any],
              let rawItems = root["items"] as? [[String: Any]]
        else { return [] }

        var seen = Set<String>()
        var items: [BookmarkItem] = []
        for raw in rawItems {
            guard let item = BookmarkItem(json: raw), seen.insert(item.id).inserted else { continue }
            items.append(item)
        }
        // A parent that is not an existing folder (or is the item itself)
        // would hide the entry; it belongs on the top level instead.
        let folderIDs = Set(items.filter { $0.kind == .folder }.map(\.id))
        return items.map { item in
            var item = item
            if let parentId = item.parentId, (!folderIDs.contains(parentId) || parentId == item.id) {
                item.parentId = nil
            }
            return item
        }
    }

    private func save(_ items: [BookmarkItem], to fileURL: URL) throws {
        let file: [String: Any] = ["version": Self.version, "items": items.map(\.jsonObject)]
        let data = try JSONSerialization.data(withJSONObject: file, options: [.sortedKeys])
        try FileManager.default.createDirectory(
            at: fileURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try data.write(to: fileURL, options: [.atomic, .completeFileProtection])
    }

    /// A parent id only counts when it names a folder that is still there;
    /// otherwise the entry goes to the top level.
    private func resolvedParent(_ parentId: String?, in items: [BookmarkItem]) -> String? {
        guard let parentId, items.contains(where: { $0.id == parentId && $0.kind == .folder }) else {
            return nil
        }
        return parentId
    }

    /// `resolvedParent`, but a caller that was promised a folder gets an error
    /// instead of a silent move into the top level.
    private func validatedParent(
        _ parentId: String?,
        in items: [BookmarkItem],
        validating: Bool
    ) throws -> String? {
        guard let parentId else { return nil }
        if items.contains(where: { $0.id == parentId && $0.kind == .folder }) { return parentId }
        if validating { throw BookmarksSyncError.notFound }
        return nil
    }

    private static func descendantIDs(of id: String, in items: [BookmarkItem]) -> Set<String> {
        var result: Set<String> = []
        var pending = [id]
        while let current = pending.popLast() {
            for item in items where item.parentId == current {
                if result.insert(item.id).inserted { pending.append(item.id) }
            }
        }
        return result
    }

    private static var now: Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }
}

private extension BookmarkItem {
    /// One entry from the file, or nil when it cannot be understood.
    init?(json raw: [String: Any]) {
        guard let id = raw["id"] as? String, !id.isEmpty else { return nil }
        guard let rawKind = raw["kind"] as? String, let kind = Kind(rawValue: rawKind) else { return nil }
        let title = raw["title"] as? String ?? ""
        let url = kind == .bookmark ? (raw["url"] as? String) : nil
        let parentId = raw["parentId"] as? String
        let dateAdded = (raw["dateAdded"] as? NSNumber)?.int64Value ?? 0
        self.init(id: id, kind: kind, title: title, url: url, parentId: parentId, dateAdded: dateAdded)
    }

    var jsonObject: [String: Any] {
        var object: [String: Any] = [
            "id": id,
            "kind": kind.rawValue,
            "title": title,
            "dateAdded": dateAdded,
        ]
        if let url { object["url"] = url }
        if let parentId { object["parentId"] = parentId }
        return object
    }
}
