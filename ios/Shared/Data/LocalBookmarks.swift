import Foundation

/// Where the bookmarks page reads from: this app's own store, or the account's
/// Zen (Firefox Sync) bookmarks. Local is the default and works signed out.
enum BookmarksSource: String, CaseIterable, Equatable {
    case local
    case zen

    /// Zen bookmarks need an account. A stored choice of `zen` is kept when
    /// signing out (so it comes back on sign-in); it just reads as local
    /// until then. Demo mode carries the same data as signed in.
    static func effective(stored: BookmarksSource, isSignedIn: Bool, isDemo: Bool) -> BookmarksSource {
        stored == .zen && (isSignedIn || isDemo) ? .zen : .local
    }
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

    /// The saved bookmark for an address (trimmed, exact match), anywhere in
    /// the tree. Nil when the address is not saved.
    func bookmark(forURL url: String) -> BookmarkItem? {
        let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        return load().first { $0.kind == .bookmark && $0.url == trimmed }
    }

    func isBookmarked(url: String) -> Bool {
        bookmark(forURL: url) != nil
    }

    // MARK: - Writing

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
            if let existing = items.first(where: { $0.kind == .bookmark && $0.url == trimmedURL }) {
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

    /// Moves an entry to the end of `parentId`. A folder cannot go into
    /// itself or one of its own descendants. An unknown target means the top
    /// level.
    func move(id: String, toParent parentId: String?) throws {
        try coordinateWrite { fileURL in
            var items = load(from: fileURL)
            guard let index = items.firstIndex(where: { $0.id == id }) else { return }
            let target = resolvedParent(parentId, in: items)
            if let target {
                guard target != id else { return }
                guard !Self.descendantIDs(of: id, in: items).contains(target) else { return }
            }
            // The moved entry lands at the end of its destination, not in the
            // array slot it happened to hold before.
            var moved = items.remove(at: index)
            moved.parentId = target
            items.append(moved)
            try save(items, to: fileURL)
        }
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
