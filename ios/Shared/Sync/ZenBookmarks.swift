import Foundation

/// One node of the visible bookmark tree. Mirrors the shape the bookmarks
/// page renders: a folder with ordered children, a bookmark with a URL, or a
/// separator. The Firefox Sync wire format is flat (SPEC §7.6); this tree is
/// built from it by `ZenBookmarksTree`.
///
/// The model is deliberately I/O free and also `Codable`: the sync service
/// caches the last tree as JSON in the App Group.
struct BookmarkNode: Identifiable, Hashable, Codable {
    enum Kind: String, Codable, Hashable {
        case folder
        case bookmark
        case separator
    }

    let id: String
    let kind: Kind
    let title: String
    /// A bookmark's address; nil for folders and separators.
    let url: String?
    let children: [BookmarkNode]
    /// A contract root (`toolbar`, `menu`, `mobile`, `unfiled`).
    let isRoot: Bool
    /// The tree appends this record under `unfiled` as an orphan (SPEC §7.6
    /// tree rule 2) rather than placing it by a child edge. It has no writable
    /// edge of its own, so a drop that names it as a sibling is refused.
    let isAppended: Bool
    /// This folder exists only in the tree, not in the collection: the
    /// synthetic `unfiled` root of SPEC §7.6 tree rule 3. No write can name it
    /// as its destination, so the pickers never offer it.
    let isSynthetic: Bool

    init(
        id: String,
        kind: Kind,
        title: String,
        url: String? = nil,
        children: [BookmarkNode] = [],
        isRoot: Bool = false,
        isAppended: Bool = false,
        isSynthetic: Bool = false
    ) {
        self.id = id
        self.kind = kind
        self.title = title
        self.url = url
        self.children = children
        self.isRoot = isRoot
        self.isAppended = isAppended
        self.isSynthetic = isSynthetic
    }

    private enum CodingKeys: String, CodingKey {
        case id, kind, title, url, children, isRoot, isAppended, isSynthetic
    }

    /// A cache written before these markers existed decodes them as `false`;
    /// `BookmarksSyncService.readCacheFile` migrates such a tree instead of
    /// trusting the absent markers (see `migrated(from:)`).
    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = try container.decode(String.self, forKey: .id)
        kind = try container.decode(Kind.self, forKey: .kind)
        title = try container.decode(String.self, forKey: .title)
        url = try container.decodeIfPresent(String.self, forKey: .url)
        children = try container.decode([BookmarkNode].self, forKey: .children)
        isRoot = try container.decodeIfPresent(Bool.self, forKey: .isRoot) ?? false
        isAppended = try container.decodeIfPresent(Bool.self, forKey: .isAppended) ?? false
        isSynthetic = try container.decodeIfPresent(Bool.self, forKey: .isSynthetic) ?? false
    }

    /// True when this node or any descendant is a bookmark for `target`
    /// (already trimmed; see `BookmarkURL.same`).
    func containsBookmark(url target: String) -> Bool {
        if kind == .bookmark, BookmarkURL.same(url, target) { return true }
        return children.contains { $0.containsBookmark(url: target) }
    }

    /// A copy with `child` appended to this folder's children.
    func appendingChild(_ child: BookmarkNode) -> BookmarkNode {
        BookmarkNode(
            id: id,
            kind: kind,
            title: title,
            url: url,
            children: children + [child],
            isRoot: isRoot,
            isSynthetic: isSynthetic
        )
    }

    /// The same node marked as appended by the tree under `unfiled` (rule 2).
    func markingAppended() -> BookmarkNode {
        BookmarkNode(
            id: id,
            kind: kind,
            title: title,
            url: url,
            children: children,
            isRoot: isRoot,
            isAppended: true,
            isSynthetic: isSynthetic
        )
    }

    /// The same node marked as the display-only synthetic root (rule 3).
    func markingSynthetic() -> BookmarkNode {
        BookmarkNode(
            id: id,
            kind: kind,
            title: title,
            url: url,
            children: children,
            isRoot: isRoot,
            isAppended: isAppended,
            isSynthetic: true
        )
    }

    /// The first node with `id` anywhere in this subtree.
    func node(withID target: String) -> BookmarkNode? {
        if id == target { return self }
        for child in children {
            if let found = child.node(withID: target) { return found }
        }
        return nil
    }
}

/// Tree edits for the visible tree: the demo account's writes and the
/// page's optimistic moves. Never used to plan a sync write.
extension Array where Element == BookmarkNode {
    /// The tree without `id`, and the removed node.
    func removing(_ id: String) -> (tree: [BookmarkNode], node: BookmarkNode?) {
        var found: BookmarkNode?
        var result: [BookmarkNode] = []
        for node in self {
            if node.id == id, found == nil {
                found = node
                continue
            }
            if found == nil, !node.children.isEmpty {
                let nested = node.children.removing(id)
                if let removed = nested.node {
                    found = removed
                    result.append(node.replacingChildren(nested.tree))
                    continue
                }
            }
            result.append(node)
        }
        return (result, found)
    }

    /// The tree with `child` inserted into folder `folderID` at `index`
    /// (clamped, nil is the end). Nil when no such folder exists.
    func inserting(_ child: BookmarkNode, into folderID: String, at index: Int?) -> [BookmarkNode]? {
        var inserted = false
        let result = map { node -> BookmarkNode in
            guard !inserted else { return node }
            if node.id == folderID, node.kind == .folder {
                inserted = true
                var children = node.children
                let position = Swift.min(Swift.max(index ?? children.count, 0), children.count)
                children.insert(child, at: position)
                return node.replacingChildren(children)
            }
            guard !node.children.isEmpty, let nested = node.children.inserting(child, into: folderID, at: index) else {
                return node
            }
            inserted = true
            return node.replacingChildren(nested)
        }
        return inserted ? result : nil
    }

    /// The tree with `id` moved into `folderID` at `index` (position among
    /// the folder's children once `id` is out). Nil when the move is not
    /// possible: an unknown id or folder, or a folder into its own subtree.
    func moving(_ id: String, into folderID: String, at index: Int?) -> [BookmarkNode]? {
        guard id != folderID else { return nil }
        let removal = removing(id)
        guard let node = removal.node, node.node(withID: folderID) == nil else { return nil }
        return removal.tree.inserting(node, into: folderID, at: index)
    }

    /// The folder holding `id` and its position there; nil parent is the top.
    func location(of id: String, parent: String? = nil) -> (parent: String?, index: Int)? {
        for (offset, node) in enumerated() {
            if node.id == id { return (parent, offset) }
            if let found = node.children.location(of: id, parent: node.id) { return found }
        }
        return nil
    }
}

extension BookmarkNode {
    func replacingChildren(_ children: [BookmarkNode]) -> BookmarkNode {
        BookmarkNode(
            id: id,
            kind: kind,
            title: title,
            url: url,
            children: children,
            isRoot: isRoot,
            isAppended: isAppended,
            isSynthetic: isSynthetic
        )
    }
}

/// Result of saving a bookmark into whichever source is active.
enum BookmarkSaveResult: Equatable {
    /// The record (or local item) was written.
    case saved
    /// The address was already saved, so nothing was written.
    case alreadySaved
}

/// Why a cleartext bookmark record is not part of the visible tree. Raw
/// values match `expect.reason` in `bookmarks-decode-table`.
enum BookmarkDropReason: String, Equatable {
    case tombstone
    case missingId
    case missingParentid
    case missingBmkUri
    case unsupportedType
}

/// One kept cleartext record of the Firefox Sync `bookmarks` collection
/// (SPEC §7.6). `cleartext` is the record exactly as read: a rewrite starts
/// from it so unknown fields survive re-upload (§7.5 rule 5).
struct ZenBookmarkRecord {
    let id: String
    let kind: BookmarkNode.Kind
    /// Nil only for the `places` root, which has no parent.
    let parentid: String?
    let title: String
    let url: String?
    let children: [String]
    /// Milliseconds, when the wire carried a number.
    let dateAdded: Int64?
    let cleartext: [String: Any]
}

/// Decodes one cleartext `bookmarks` record (SPEC §7.6). The checks run in
/// contract order: tombstone, id, parentid, type.
enum ZenBookmarksDecoder {
    enum Outcome {
        case record(ZenBookmarkRecord)
        case dropped(BookmarkDropReason)
    }

    static func decode(_ cleartext: [String: Any]) -> Outcome {
        // 1. A JSON boolean `true` is a tombstone; the string "true" is not.
        if isTombstone(cleartext) { return .dropped(.tombstone) }

        // 2. id: non-empty string.
        guard let id = cleartext["id"] as? String, !id.isEmpty else {
            return .dropped(.missingId)
        }

        // 3. parentid: non-empty string, except the root `places`.
        let parentid: String?
        if id == "places" {
            parentid = nil
        } else if let raw = cleartext["parentid"] as? String, !raw.isEmpty {
            parentid = raw
        } else {
            return .dropped(.missingParentid)
        }

        // 4. type decides the node; unknown types are dropped, never guessed.
        let kind: BookmarkNode.Kind
        var url: String?
        var children: [String] = []
        switch cleartext["type"] as? String {
        case "bookmark":
            guard let uri = cleartext["bmkUri"] as? String, !uri.isEmpty else {
                return .dropped(.missingBmkUri)
            }
            kind = .bookmark
            url = uri
        case "folder":
            kind = .folder
            children = stringEntries(cleartext["children"])
        case "separator":
            kind = .separator
        default:
            return .dropped(.unsupportedType)
        }

        // 5. Optional fields (§3.1): title defaults to "", dateAdded is a
        //    number of milliseconds.
        let title = cleartext["title"] as? String ?? ""
        let dateAdded = milliseconds(cleartext["dateAdded"])

        return .record(ZenBookmarkRecord(
            id: id,
            kind: kind,
            parentid: parentid,
            title: title,
            url: url,
            children: children,
            dateAdded: dateAdded,
            cleartext: cleartext
        ))
    }

    /// Only the exact JSON boolean `true` is a tombstone (SPEC §7.6). The
    /// numeric `1` and the string `"true"` decode as ordinary records, so this
    /// cannot be `as? Bool`: Foundation bridges `NSNumber(1)` to `true`.
    static func isTombstone(_ cleartext: [String: Any]) -> Bool {
        guard let raw = cleartext["deleted"] as? NSNumber,
              CFGetTypeID(raw) == CFBooleanGetTypeID()
        else { return false }
        return raw.boolValue
    }

    /// String entries of a raw JSON list, in order; other entries are dropped
    /// (§3.1, §7.5).
    static func stringEntries(_ raw: Any?) -> [String] {
        (raw as? [Any])?.compactMap { $0 as? String } ?? []
    }

    /// A JSON number, excluding booleans (which bridge to NSNumber too).
    static func number(_ raw: Any?) -> NSNumber? {
        guard let n = raw as? NSNumber, CFGetTypeID(n) != CFBooleanGetTypeID() else { return nil }
        return n
    }

    /// Milliseconds from a JSON number, truncating toward zero and never
    /// trapping (§7.6 decoding rule 6): `Int64(_:)` on a Double outside its
    /// range (a synced `1e20`) would terminate the app, so an out-of-range or
    /// non-finite value reads as absent instead of being clamped or saturated.
    /// The raw cleartext keeps the original value for rewrites.
    static func milliseconds(_ raw: Any?) -> Int64? {
        guard let number = number(raw), number.doubleValue.isFinite else { return nil }
        return Int64(exactly: number.doubleValue.rounded(.towardZero))
    }
}

/// Builds the visible tree from kept records (SPEC §7.6 "Tree").
enum ZenBookmarksTree {
    /// The hidden `places` root first, then the visible roots in contract order.
    static let rootOrder = ["toolbar", "menu", "mobile", "unfiled"]
    static let allRootIDs: Set<String> = ["places", "toolbar", "menu", "mobile", "unfiled"]
    /// Root display titles are contract, not data: a synced root title is ignored.
    static let rootTitles: [String: String] = [
        "toolbar": "Bookmarks Toolbar",
        "menu": "Bookmarks Menu",
        "mobile": "Mobile Bookmarks",
        "unfiled": "Other Bookmarks",
    ]

    /// Decodes `records` (cleartext dictionaries) and builds the tree.
    static func build(_ records: [[String: Any]]) -> [BookmarkNode] {
        var kept: [String: ZenBookmarkRecord] = [:]
        for raw in records {
            guard case .record(let record) = ZenBookmarksDecoder.decode(raw) else { continue }
            // Duplicate ids: the first occurrence wins.
            if kept[record.id] == nil { kept[record.id] = record }
        }
        return build(kept: kept)
    }

    /// Tree from already-decoded records.
    static func build(kept: [String: ZenBookmarkRecord]) -> [BookmarkNode] {
        let folderIDs = Set(kept.values.filter { $0.kind == .folder }.map(\.id))

        // One index by parent, built once: a folder's unlisted children are
        // that folder's own bucket, sorted, instead of a scan of every record
        // per visited folder. Reserved ids are never child edges (§7.6), so
        // they stay out of the index entirely.
        var childrenByParent: [String: [ZenBookmarkRecord]] = [:]
        for record in kept.values {
            guard let parentid = record.parentid, !allRootIDs.contains(record.id) else { continue }
            childrenByParent[parentid, default: []].append(record)
        }
        for parentid in childrenByParent.keys {
            childrenByParent[parentid]?.sort(by: siblingOrder)
        }

        // A kept record whose parent is not a kept folder is an orphan and
        // lands at the end of `unfiled`. Roots are never orphans: their
        // parent is contractual, even when `places` is missing from a read.
        let orphanIDs = childrenByParent
            .filter { !folderIDs.contains($0.key) }
            .values
            .flatMap { $0 }
            .sorted(by: siblingOrder)
            .map(\.id)

        // Orphans `unfiled` appends though its own `children` never lists them
        // have no writable child edge; the page marks them so a drop cannot
        // name one as a sibling (rule 10).
        let listedByUnfiled = Set(kept["unfiled"]?.children ?? [])
        let appendedOrphanIDs = orphanIDs.filter { !listedByUnfiled.contains($0) }

        func childIDs(of folderID: String) -> [String] {
            var ids: [String] = []
            var listed = Set<String>()
            for id in kept[folderID]?.children ?? [] where kept[id] != nil {
                guard !allRootIDs.contains(id) else { continue }
                if listed.insert(id).inserted { ids.append(id) }
            }
            // Kept children missing from the array follow, by dateAdded then id.
            let unlisted = (childrenByParent[folderID] ?? []).filter { !listed.contains($0.id) }
            ids += unlisted.map(\.id)
            if folderID == "unfiled" {
                ids += orphanIDs
            }
            return ids
        }

        func node(_ id: String, visited: inout Set<String>) -> BookmarkNode? {
            guard let record = kept[id] else { return nil }
            // First encounter wins; a back edge in a folder cycle is dropped.
            guard visited.insert(id).inserted else { return nil }
            let title = rootTitles[id] ?? record.title
            switch record.kind {
            case .bookmark:
                return BookmarkNode(
                    id: id,
                    kind: .bookmark,
                    title: title,
                    url: record.url,
                    isRoot: allRootIDs.contains(id)
                )
            case .separator:
                return BookmarkNode(
                    id: id,
                    kind: .separator,
                    title: title,
                    isRoot: allRootIDs.contains(id)
                )
            case .folder:
                var children: [BookmarkNode] = []
                let appended = Set(appendedOrphanIDs)
                for childID in childIDs(of: id) {
                    if let child = node(childID, visited: &visited) {
                        let marked = id == "unfiled" && appended.contains(childID)
                        children.append(marked ? child.markingAppended() : child)
                    }
                }
                return BookmarkNode(
                    id: id,
                    kind: .folder,
                    title: title,
                    children: children,
                    isRoot: allRootIDs.contains(id)
                )
            }
        }

        var visited = Set<String>()
        var top: [BookmarkNode] = []
        for id in rootOrder {
            if kept[id]?.kind == .folder {
                guard let folder = node(id, visited: &visited), !folder.children.isEmpty else { continue }
                top.append(folder)
                continue
            }
            // No kept `unfiled` folder but orphans to show: a display-only
            // root holds them. It is never written (§7.6 tree rule 3).
            guard id == "unfiled", !orphanIDs.isEmpty else { continue }
            var children: [BookmarkNode] = []
            for childID in orphanIDs {
                if let child = node(childID, visited: &visited) {
                    children.append(child.markingAppended())
                }
            }
            guard !children.isEmpty else { continue }
            top.append(BookmarkNode(
                id: "unfiled",
                kind: .folder,
                title: rootTitles["unfiled"] ?? "Other Bookmarks",
                children: children,
                isRoot: true,
                isSynthetic: true
            ))
        }
        return top
    }

    /// The display order of a folder's unlisted children (§7.6 tree rule 1).
    static func siblingOrder(_ a: ZenBookmarkRecord, _ b: ZenBookmarkRecord) -> Bool {
        let first = a.dateAdded ?? 0
        let second = b.dateAdded ?? 0
        if first != second { return first < second }
        return a.id < b.id
    }
}

/// This client's immediately previous per-record POST outcome for the same
/// action (SPEC §7.6 `input.previous`). It drives the recovery rules: the ids
/// the server stored, and the ids it rejected.
struct BookmarkWriteResponse: Equatable {
    let success: [String]
    let failed: [String: String]

    /// The **normalized** failure map of SPEC §7.6 rule 1: every id this
    /// client's POST asked the server to write that is a key of `failed`
    /// (carrying the server's reason), plus every such id absent from
    /// `success` (carrying the synthetic reason `missing`). An id listed in
    /// neither field was not written, so a server answering
    /// `{"success": [<bookmark>], "failed": {}}` still leaves `mobile`
    /// unwritten. `requested` is the ids of that POST, so this is never read
    /// from the body alone.
    func normalizedFailures(requested: [String]) -> [String: String] {
        var failures: [String: String] = [:]
        for id in requested {
            if let reason = failed[id] {
                failures[id] = reason
            } else if !success.contains(id) {
                failures[id] = "missing"
            }
        }
        return failures
    }
}

/// Where a move lands among the destination's visible children: the first
/// slot, the end, or next to a sibling the page showed (§7.6 rule 10). A
/// sibling is a recorded relation, not a position, so the move keeps the
/// user's choice when the fresh read's order differs; one that is no longer a
/// displayed child of the destination falls back to the end. `start` is the
/// first slot itself: a drop under an open folder sends it instead of naming
/// that folder's first child, which may be another row in the fresh read.
enum BookmarkMovePlacement: Equatable {
    case start
    case end
    case before(String)
    case after(String)

    /// The sibling this placement names, or nil for the first slot and the end.
    var anchorID: String? {
        switch self {
        case .start, .end: return nil
        case .before(let sibling), .after(let sibling): return sibling
        }
    }

    /// The index this placement means among `siblings` — the destination's
    /// visible children with the moved id already out of them.
    func index(in siblings: [String]) -> Int {
        switch self {
        case .start:
            return 0
        case .end:
            return siblings.count
        case .before(let sibling):
            return siblings.firstIndex(of: sibling) ?? siblings.count
        case .after(let sibling):
            return siblings.firstIndex(of: sibling).map { $0 + 1 } ?? siblings.count
        }
    }
}

/// The single POST a bookmark edit needs, or why nothing is written.
enum BookmarkWritePlan {
    /// Cleartext records for one conditional `POST /storage/bookmarks`, in
    /// order. A 200 can still store only some of them (§7.2).
    case post([[String: Any]])
    /// The same address is already saved; nothing is sent.
    case alreadySaved
    /// A retry finds its own edit already applied; nothing is sent, and the
    /// action still reports success (`saved`, or `deleted` for a delete).
    case nothingToDo
    /// meta/global does not positively declare `engines.bookmarks.version == 2`.
    case readOnly
    /// The target record is gone (and no earlier POST of ours stored it).
    case notFound
    /// `mobile` is occupied by a record that cannot hold children; never
    /// overwrite it.
    case mobileOccupied
    /// The target is reserved, or not a bookmark or separator.
    case invalidTarget
    /// The freshly read record's URL differs from the caller's expected URL.
    case changed
    /// A delete retry finds the target live again: another device restored it
    /// after this client's tombstone was accepted. Nothing is sent and the
    /// bookmark stays where it is (§7.6 rule 7).
    case restored
}

/// Plans bookmark writes from the conflict-safe collection read (SPEC §7.6).
/// Pure: ids and clocks are injected so the contract vectors are exact.
enum ZenBookmarksWriter {
    static func allowsWrites(metaGlobal: [String: Any]?) -> Bool {
        // Deliberately stricter than §7.5 rule 1: a bookmark write needs a
        // positive version-2 gate, so absent/unparseable meta/global is read-only.
        guard let metaGlobal,
              let engines = metaGlobal["engines"] as? [String: Any],
              let bookmarks = engines["bookmarks"] as? [String: Any],
              let version = ZenBookmarksDecoder.number(bookmarks["version"]),
              version.doubleValue == 2
        else { return false }
        if let storage = metaGlobal["storageVersion"] {
            guard let number = ZenBookmarksDecoder.number(storage), number.doubleValue == 5 else {
                return false
            }
        }
        return true
    }

    /// Add: the new bookmark, then the rewritten `mobile` folder (or a fresh
    /// one under `places`). An address already saved anywhere is a no-op.
    /// `previous` is this client's last POST for the same add, if any: a
    /// bookmark that was stored while `mobile` was rejected is completed by
    /// rewriting only the folder, never by re-sending the bookmark.
    static func planAdd(
        collection: [[String: Any]],
        metaGlobal: [String: Any]?,
        id: String,
        bmkUri: String,
        title: String,
        dateAdded: Int64,
        parentid: String? = nil,
        previous: BookmarkWriteResponse? = nil
    ) -> BookmarkWritePlan {
        guard allowsWrites(metaGlobal: metaGlobal) else { return .readOnly }
        let kept = keptRecords(collection)
        // §7.6 rule 9: a named folder other than `mobile`.
        if let parentid, !parentid.isEmpty, parentid != "mobile" {
            return planAddToFolder(
                collection: collection,
                kept: kept,
                folderID: parentid,
                id: id,
                bmkUri: bmkUri,
                title: title,
                dateAdded: dateAdded,
                previous: previous
            )
        }

        // §7.6 rule 4 (recovery), evaluated before the duplicate no-op: a half
        // applied add must be finished even though its own bookmark now
        // matches the URI. The folder's failure is read from the normalized
        // map of rule 1, so a server that lists the bookmark in `success` and
        // leaves `mobile` out of both fields still has to answer for it.
        if let previous,
           previous.success.contains(id),
           previous.normalizedFailures(requested: [id, "mobile"])["mobile"] != nil {
            if let bookmark = kept[id] {
                // The bookmark was stored: complete the folder it belongs to,
                // and never re-send the bookmark itself.
                guard bookmark.kind == .bookmark, bookmark.parentid == "mobile" else {
                    return .nothingToDo
                }
                if let mobile = kept["mobile"] {
                    // A kept record under `mobile` that is not a folder cannot
                    // hold children: refuse instead of overwriting it.
                    guard mobile.kind == .folder else { return .mobileOccupied }
                    guard !mobile.children.contains(id) else { return .nothingToDo }
                    return .post([appending(id, to: mobile)])
                }
                // Absent or a tombstone is empty, a dropped record is not.
                if isOccupied(collection, id: "mobile") { return .mobileOccupied }
                return .post([freshMobile(id: id, dateAdded: dateAdded)])
            }
            // The bookmark is absent: rule 3 plans the whole add below.
        }

        if kept.values.contains(where: { $0.kind == .bookmark && $0.url == bmkUri }) {
            return .alreadySaved
        }

        let bookmark: [String: Any] = [
            "id": id,
            "type": "bookmark",
            "parentid": "mobile",
            "parentName": "mobile",
            "title": title,
            "bmkUri": bmkUri,
            "dateAdded": dateAdded,
            "tags": [] as [String],
        ]

        if let mobile = kept["mobile"] {
            // A kept record under `mobile` that is not a folder cannot hold
            // children: refuse instead of overwriting it (§7.6 rule 3).
            guard mobile.kind == .folder else { return .mobileOccupied }
            return .post([bookmark, appending(id, to: mobile)])
        }
        // A record under `mobile` that the decoder dropped (an unsupported
        // type, a missing parentid, …) occupies the id just as much as a
        // kept bookmark does. A tombstone is an absent record, not a value.
        if isOccupied(collection, id: "mobile") { return .mobileOccupied }

        return .post([bookmark, freshMobile(id: id, dateAdded: dateAdded)])
    }

    /// §7.6 rule 9: an add into a kept folder other than `mobile`. Recovery
    /// follows rule 4 with that folder, but only `mobile` is ever created.
    private static func planAddToFolder(
        collection: [[String: Any]],
        kept: [String: ZenBookmarkRecord],
        folderID: String,
        id: String,
        bmkUri: String,
        title: String,
        dateAdded: Int64,
        previous: BookmarkWriteResponse?
    ) -> BookmarkWritePlan {
        if let previous,
           previous.success.contains(id),
           previous.normalizedFailures(requested: [id, folderID])[folderID] != nil,
           let bookmark = kept[id] {
            guard bookmark.kind == .bookmark, bookmark.parentid == folderID else { return .nothingToDo }
            guard let folder = kept[folderID] else { return .notFound }
            guard folder.kind == .folder else { return .invalidTarget }
            guard !folder.children.contains(id) else { return .nothingToDo }
            return .post([appending(id, to: folder)])
        }

        guard folderID != "places" else { return .invalidTarget }
        guard let folder = kept[folderID] else { return .notFound }
        guard folder.kind == .folder else { return .invalidTarget }

        if kept.values.contains(where: { $0.kind == .bookmark && $0.url == bmkUri }) {
            return .alreadySaved
        }

        let bookmark: [String: Any] = [
            "id": id,
            "type": "bookmark",
            "parentid": folderID,
            "parentName": parentName(of: folder),
            "title": title,
            "bmkUri": bmkUri,
            "dateAdded": dateAdded,
            "tags": [] as [String],
        ]
        return .post([bookmark, appending(id, to: folder)])
    }

    /// §7.6 rule 10: move a kept bookmark, separator or folder into a kept
    /// folder at `placement` (the end by default). `placement` names the
    /// sibling relation the user chose, resolved against the destination's
    /// **visible** children — the ids its `children` lists, then the kept
    /// children that only name it through `parentid` — so a reorder of a folder
    /// whose stored `children` is partial, or whose order changed on the server
    /// before this write, still keeps the relation the page showed; a sibling
    /// that is no longer a visible child of the destination falls back to the
    /// end. An anchor the tree only appends under `unfiled` as an orphan is
    /// refused instead: placing next to it would rewrite a record the move
    /// does not own. `from` is the parent the caller saw when it planned the
    /// move, so a retry still clears it. `expectedBmkUri` pins the URL the
    /// caller matched the record by: when another client repointed the record
    /// in between, the move is `changed` and nothing is sent, so a caller that
    /// drops the other source's copy afterwards never does so for a URL the
    /// move did not place.
    static func planMove(
        collection: [[String: Any]],
        metaGlobal: [String: Any]?,
        id: String,
        parentid destinationID: String,
        placement: BookmarkMovePlacement = .end,
        from: String? = nil,
        expectedBmkUri: String? = nil
    ) -> BookmarkWritePlan {
        guard allowsWrites(metaGlobal: metaGlobal) else { return .readOnly }
        guard !ZenBookmarksTree.allRootIDs.contains(id) else { return .invalidTarget }
        guard destinationID != "places", destinationID != id else { return .invalidTarget }
        let kept = keptRecords(collection)
        guard let target = kept[id] else { return .notFound }
        if let expectedBmkUri, target.url != expectedBmkUri { return .changed }
        guard let destination = kept[destinationID] else { return .notFound }
        guard destination.kind == .folder else { return .invalidTarget }
        if target.kind == .folder,
           descendantIDs(of: id, in: kept, children: childIndex(kept)).contains(destinationID) {
            return .invalidTarget
        }
        if let anchor = placement.anchorID,
           !visibleChildIDs(of: destination, in: kept).contains(anchor),
           appendedUnder(anchor, destinationID: destinationID, kept: kept) {
            // Next to an orphan the tree appends under `unfiled`: that record
            // owns no edge a move may rewrite (rule 8), so the drop is refused.
            return .invalidTarget
        }

        var writes: [[String: Any]] = []
        // A folder that lists itself gets its own `children` cleaned in the
        // same record as its parent change: two records under one id would
        // overwrite one another by id on the server (rule 10).
        let selfListed = target.kind == .folder && target.children.contains(id)
        if target.parentid != destinationID || selfListed {
            var rewritten = target.cleartext
            if target.parentid != destinationID {
                rewritten["parentid"] = destinationID
                rewritten["parentName"] = parentName(of: destination)
            }
            if selfListed {
                rewritten["children"] = ZenBookmarksDecoder.stringEntries(rewritten["children"])
                    .filter { $0 != id }
            }
            writes.append(rewritten)
        }

        for sourceID in sourceIDs(
            of: id,
            target: target,
            from: from,
            destinationID: destinationID,
            kept: kept
        ) {
            if sourceID == id { continue } // merged into the target's own record above
            guard let source = kept[sourceID], source.kind == .folder, source.children.contains(id) else {
                continue
            }
            var rewritten = source.cleartext
            rewritten["children"] = ZenBookmarksDecoder.stringEntries(rewritten["children"]).filter { $0 != id }
            writes.append(rewritten)
        }

        let current = ZenBookmarksDecoder.stringEntries(destination.cleartext["children"])
        let children = movedChildIDs(of: id, into: destination, at: placement, kept: kept)
        if children != current {
            var rewritten = destination.cleartext
            rewritten["children"] = children
            writes.append(rewritten)
        }

        return writes.isEmpty ? .nothingToDo : .post(writes)
    }

    /// The folders a move clears `id` from, in POST order: the target's current
    /// parent, the caller's `from`, then every other kept folder whose
    /// `children` still lists the id, in ascending id order — each at most once
    /// and never the destination. The extra folders are what a retry needs: the
    /// first POST may have targeted a folder the caller's `from` never named
    /// (the caller only saw the displayed parent), and the fresh read still
    /// lists the id there, so the retry repairs that folder instead of
    /// reporting the move done (SPEC §7.6 rule 10).
    private static func sourceIDs(
        of id: String,
        target: ZenBookmarkRecord,
        from: String?,
        destinationID: String,
        kept: [String: ZenBookmarkRecord]
    ) -> [String] {
        var sources: [String] = []
        for candidate in [target.parentid, from].compactMap({ $0 })
        where candidate != destinationID && !sources.contains(candidate) {
            sources.append(candidate)
        }
        let listing = kept.values
            .filter { $0.kind == .folder && $0.children.contains(id) }
            .map(\.id)
            .sorted()
        for candidate in listing where candidate != destinationID && !sources.contains(candidate) {
            sources.append(candidate)
        }
        return sources
    }

    /// The `parentName` a child of `folder` carries: a root's id, otherwise
    /// the folder's title (§7.6 rule 9).
    private static func parentName(of folder: ZenBookmarkRecord) -> String {
        ZenBookmarksTree.allRootIDs.contains(folder.id) ? folder.id : folder.title
    }

    /// The destination's `children` with `id` at `placement` among its visible
    /// children: the visible order is the kept ids the array lists, then the
    /// kept children that only name the folder through `parentid` (by
    /// `dateAdded` then id — the tree's own order). Writing that order is what
    /// pins the position for the unlisted children too; a sibling that is not
    /// among them (deleted or moved away since the page was drawn) falls back
    /// to the end. Ids the array holds that are not visible (no kept record, or
    /// a reserved root) keep their entry after the visible ones, so a move never
    /// drops an edge it cannot place.
    private static func movedChildIDs(
        of id: String,
        into destination: ZenBookmarkRecord,
        at placement: BookmarkMovePlacement,
        kept: [String: ZenBookmarkRecord]
    ) -> [String] {
        var children = visibleChildIDs(of: destination, in: kept).filter { $0 != id }
        children.insert(id, at: placement.index(in: children))
        let placed = Set(children)
        let current = ZenBookmarksDecoder.stringEntries(destination.cleartext["children"])
        children += current.filter { !placed.contains($0) && $0 != id }
        return children
    }

    /// One folder's children in the order the page shows them (§7.6 tree rule
    /// 1): the kept ids its `children` lists, then the kept records whose
    /// `parentid` names it, each id once. Reserved ids are never child edges.
    static func visibleChildIDs(
        of folder: ZenBookmarkRecord,
        in kept: [String: ZenBookmarkRecord]
    ) -> [String] {
        var ids: [String] = []
        var listed = Set<String>()
        for childID in folder.children where !ZenBookmarksTree.allRootIDs.contains(childID) {
            guard kept[childID] != nil, listed.insert(childID).inserted else { continue }
            ids.append(childID)
        }
        let unlisted = kept.values
            .filter {
                $0.parentid == folder.id
                    && !ZenBookmarksTree.allRootIDs.contains($0.id)
                    && !listed.contains($0.id)
            }
            .sorted(by: ZenBookmarksTree.siblingOrder)
            .map(\.id)
        return ids + unlisted
    }

    /// One list of each id's children by `parentid`, built once per move so the
    /// descendant walk does not scan and sort the whole collection per folder
    /// (§7.6 tree rule 1). Order does not matter here: the cycle check only
    /// needs membership.
    private static func childIndex(
        _ kept: [String: ZenBookmarkRecord]
    ) -> [String: [String]] {
        var index: [String: [String]] = [:]
        for record in kept.values {
            guard let parentid = record.parentid,
                  !ZenBookmarksTree.allRootIDs.contains(record.id) else { continue }
            index[parentid, default: []].append(record.id)
        }
        return index
    }

    /// True when `id` only appears under `destinationID` because the tree
    /// appends it there as an orphan (§7.6 tree rule 2): its `parentid` names
    /// no kept folder, so it has no child edge of its own that a move could
    /// place next to.
    private static func appendedUnder(
        _ id: String,
        destinationID: String,
        kept: [String: ZenBookmarkRecord]
    ) -> Bool {
        guard destinationID == "unfiled", let record = kept[id], let parentid = record.parentid else {
            return false
        }
        return kept[parentid]?.kind != .folder
    }

    /// Every id reachable from `id` through both kinds of child edge in the
    /// fresh read. A partial remote move can leave a folder's `parentid`
    /// naming its parent while that parent's `children` omits it (SPEC §7.6
    /// tree rule 1 shows such a child anyway), and that edge alone makes the
    /// folder a descendant, so the check traverses both.
    private static func descendantIDs(
        of id: String,
        in kept: [String: ZenBookmarkRecord],
        children: [String: [String]]
    ) -> Set<String> {
        var result: Set<String> = []
        var pending = [id]
        while let current = pending.popLast() {
            guard let folder = kept[current], folder.kind == .folder else { continue }
            let edges = folder.children + (children[folder.id] ?? [])
            for child in edges where !ZenBookmarksTree.allRootIDs.contains(child) {
                guard kept[child] != nil, result.insert(child).inserted else { continue }
                pending.append(child)
            }
        }
        return result
    }

    /// Rename: re-upload the kept bookmark with only `title` changed.
    static func planRename(
        collection: [[String: Any]],
        metaGlobal: [String: Any]?,
        id: String,
        title: String
    ) -> BookmarkWritePlan {
        guard allowsWrites(metaGlobal: metaGlobal) else { return .readOnly }
        guard let record = keptRecords(collection)[id], record.kind == .bookmark else {
            return .notFound
        }
        var rewritten = record.cleartext
        rewritten["title"] = title
        return .post([rewritten])
    }

    /// Delete: the tombstone, then the folder named by the target's
    /// `parentid` with the id removed from `children`. Only that folder is
    /// rewritten, and only bookmarks and separators may be deleted.
    ///
    /// `expectedBmkUri` guards a URL-based removal (§7.6 rule 6): a record
    /// whose URL changed since the caller read it is not tombstoned.
    /// `previous` carries this client's last POST for the same delete: when
    /// the tombstone was stored but the parent rewrite was rejected, the retry
    /// repairs only that parent (§7.6 rule 7) and never re-sends the tombstone.
    /// A target another device restored after that tombstone is left where it
    /// is (`restored`, or `changed` when its URL differs).
    static func planDelete(
        collection: [[String: Any]],
        metaGlobal: [String: Any]?,
        id: String,
        expectedBmkUri: String? = nil,
        previous: BookmarkWriteResponse? = nil
    ) -> BookmarkWritePlan {
        guard allowsWrites(metaGlobal: metaGlobal) else { return .readOnly }
        // A root is never renamed, moved or deleted (§7.6 Reserved ids).
        guard !ZenBookmarksTree.allRootIDs.contains(id) else { return .invalidTarget }
        let kept = keptRecords(collection)

        // Rule 7: our tombstone is already stored, so it is never re-sent.
        // The fresh read decides the repair, and a target another device
        // brought back stays exactly where it is.
        if let previous, previous.success.contains(id) {
            if let live = kept[id] {
                // Restored: any live record under the id keeps its listed
                // position and its parent is not rewritten either.
                if let expectedBmkUri, live.url != expectedBmkUri { return .changed }
                return .restored
            }
            // The parent repair reads the normalized failure map of rule 1: a
            // folder the server left out of `success` was not rewritten. Only
            // folders that listed the id were part of that POST.
            let requested = [id] + kept.values
                .filter { $0.kind == .folder && $0.children.contains(id) }
                .map(\.id)
            let failedIDs = Set(previous.normalizedFailures(requested: requested).keys)
            let rewrites = failedParentRewrites(
                kept: kept,
                removing: id,
                failedIDs: failedIDs
            )
            return rewrites.isEmpty ? .nothingToDo : .post(rewrites)
        }

        guard let record = kept[id] else { return .notFound }
        guard record.kind == .bookmark || record.kind == .separator else {
            return .invalidTarget
        }
        if let expectedBmkUri, record.url != expectedBmkUri { return .changed }
        var writes: [[String: Any]] = [["id": id, "deleted": true]]
        if let parentid = record.parentid,
           let parent = kept[parentid],
           parent.kind == .folder,
           parent.children.contains(id) {
            var rewritten = parent.cleartext
            rewritten["children"] = ZenBookmarksDecoder.stringEntries(rewritten["children"])
                .filter { $0 != id }
            writes.append(rewritten)
        }
        return .post(writes)
    }

    /// The `mobile` folder rewritten with `id` appended (once), every other
    /// field unchanged (§7.5 rule 5): a retry stays idempotent (§7.2).
    private static func appending(_ id: String, to folder: ZenBookmarkRecord) -> [String: Any] {
        var rewritten = folder.cleartext
        var children = ZenBookmarksDecoder.stringEntries(rewritten["children"])
        if !children.contains(id) { children.append(id) }
        rewritten["children"] = children
        return rewritten
    }

    /// A fresh `mobile` root listing `id`, in rule 3's shape (§7.6 rules 3, 4).
    private static func freshMobile(id: String, dateAdded: Int64) -> [String: Any] {
        [
            "id": "mobile",
            "type": "folder",
            "parentid": "places",
            "parentName": "",
            "title": "mobile",
            "children": [id],
            "dateAdded": dateAdded,
        ]
    }

    /// True when a raw record under `id` exists and is not a tombstone. The
    /// decoder may have dropped it (an unsupported type, a missing parentid,
    /// …), but the id is still occupied: a tombstone is an absent record, a
    /// dropped one is not (§7.6 rule 3).
    private static func isOccupied(_ collection: [[String: Any]], id: String) -> Bool {
        collection.contains {
            ($0["id"] as? String) == id && !ZenBookmarksDecoder.isTombstone($0)
        }
    }

    /// Folders named in `failedIDs` that still list `id`, rewritten without
    /// it. Only a parent this client's last POST targeted is repaired.
    private static func failedParentRewrites(
        kept: [String: ZenBookmarkRecord],
        removing id: String,
        failedIDs: Set<String>
    ) -> [[String: Any]] {
        failedIDs.sorted().compactMap { failedID in
            guard failedID != id,
                  let folder = kept[failedID],
                  folder.kind == .folder,
                  folder.children.contains(id)
            else { return nil }
            var rewritten = folder.cleartext
            rewritten["children"] = ZenBookmarksDecoder.stringEntries(rewritten["children"])
                .filter { $0 != id }
            return rewritten
        }
    }

    private static func keptRecords(_ collection: [[String: Any]]) -> [String: ZenBookmarkRecord] {
        var kept: [String: ZenBookmarkRecord] = [:]
        for raw in collection {
            guard case .record(let record) = ZenBookmarksDecoder.decode(raw) else { continue }
            if kept[record.id] == nil { kept[record.id] = record }
        }
        return kept
    }
}

/// How the app decides two addresses are the same bookmark: exact, except a
/// bare origin matches with or without its trailing slash
/// (`https://www.wikipedia.org` is `https://www.wikipedia.org/`). The Sync
/// write rules (SPEC §7.6) still compare `bmkUri` exactly.
///
/// Android port: `BookmarkUrl` in `sync/ZenBookmarks.kt`.
enum BookmarkURL {
    static func same(_ a: String?, _ b: String?) -> Bool {
        guard let a, let b else { return false }
        return a == b || key(a) == key(b)
    }

    /// The address with a bare origin's trailing slash dropped.
    static func key(_ url: String) -> String {
        guard url.hasSuffix("/"),
              let parts = URLComponents(string: url),
              parts.host != nil, parts.path == "/",
              parts.query == nil, parts.fragment == nil
        else { return url }
        return String(url.dropLast())
    }
}
