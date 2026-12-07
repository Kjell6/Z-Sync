import Foundation
import os

/// Errors a bookmark write surfaces. Read-only is contract behavior (SPEC
/// §7.6): without `engines.bookmarks.version == 2` in meta/global no request is
/// sent at all.
enum BookmarksSyncError: LocalizedError, Equatable {
    case readOnly
    case notFound
    case notDeletable

    var errorDescription: String? {
        switch self {
        case .readOnly: "Zen bookmarks are read-only for this account."
        case .notFound: "That bookmark is no longer there."
        case .notDeletable: "That item cannot be deleted."
        }
    }
}

/// Reads and writes the Firefox Sync `bookmarks` collection (SPEC §7.6),
/// the collection behind the Zen bookmark source. Reads decrypt with the
/// collection key and build the visible tree; writes plan from a conflict-safe
/// read and send one conditional POST, retrying once on 412 or a partial
/// outcome exactly like `SpacesSyncService.addTabConflictSafe` (§7.2).
///
/// Demo mode serves `DemoCatalog.bookmarks` with in-memory mutations.
enum BookmarksSyncService {
    static let collection = "bookmarks"

    private static let log = Logger(subsystem: "de.kjell.zencompanion", category: "bookmarks")

    // MARK: - Tree cache

    private static let cacheVersion = 1

    static var cacheURL: URL {
        AppGroup.container.appendingPathComponent("bookmarks-sync-cache.json")
    }

    private struct CachedTree: Codable {
        let version: Int
        let tree: [BookmarkNode]
    }

    /// The tree from the last successful read or write, or nil when none is
    /// cached yet (or the cache is from another schema).
    static func cachedTree() -> [BookmarkNode]? {
        guard let data = try? Data(contentsOf: cacheURL),
              let file = try? JSONDecoder().decode(CachedTree.self, from: data),
              file.version == cacheVersion
        else { return nil }
        return file.tree
    }

    static func cache(_ tree: [BookmarkNode]) {
        let file = CachedTree(version: cacheVersion, tree: tree)
        guard let data = try? JSONEncoder().encode(file) else { return }
        try? FileManager.default.createDirectory(
            at: cacheURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try? data.write(to: cacheURL, options: [.atomic, .completeFileProtection])
    }

    /// Test seam: forgets the cached tree.
    static func clearCache() {
        try? FileManager.default.removeItem(at: cacheURL)
    }

    // MARK: - Reading

    static func fetchTree() async throws -> [BookmarkNode] {
        if AccountStore.isDemo { return demoTree() }
        return try await AccountStore.withClient { client in
            try await fetchTree(client: client)
        }
    }

    static func fetchTree(client: SyncClient) async throws -> [BookmarkNode] {
        // The conflict-safe collection read, like every write path and like
        // Android's `fetchTree`: one consistent server state, never two
        // spliced together by a writer active during pagination.
        let (records, _) = try await client.getCollectionWithMetadata(collection: collection)
        let cleartexts = try await decrypt(records, client: client, strict: false)
        let tree = ZenBookmarksTree.build(cleartexts)
        cache(tree)
        return tree
    }

    // MARK: - Writing

    static func add(url: String, title: String) async throws -> BookmarkSaveResult {
        let trimmedURL = url.trimmingCharacters(in: .whitespacesAndNewlines)
        if AccountStore.isDemo { return demoAdd(url: trimmedURL, title: title) }
        return try await AccountStore.withClient { client in
            try await add(client: client, url: trimmedURL, title: title)
        }
    }

    static func add(
        client: SyncClient,
        url: String,
        title: String
    ) async throws -> BookmarkSaveResult {
        let bmkUri = url.trimmingCharacters(in: .whitespacesAndNewlines)
        // Both stay stable across the retry so the write is idempotent (§7.2).
        let newID = randomBookmarkID()
        let now = Self.nowMilliseconds

        for attempt in 0..<2 {
            let (records, lastModified) = try await client.getCollectionWithMetadata(collection: collection)
            let cleartexts = try await decrypt(records, client: client, strict: true)
            let meta = try await metaGlobal(client: client)

            var plan = ZenBookmarksWriter.planAdd(
                collection: cleartexts,
                metaGlobal: meta,
                id: newID,
                bmkUri: bmkUri,
                title: title,
                dateAdded: now
            )
            if case .alreadySaved = plan {
                // §7.2: a retry that finds its own edit half-applied must
                // complete the missing records. Another device's duplicate
                // still wins and stays a no-op.
                let oursIsStored = cleartexts.contains {
                    ($0["id"] as? String) == newID && ($0["bmkUri"] as? String) == bmkUri
                }
                if attempt > 0, oursIsStored {
                    plan = ZenBookmarksWriter.planAdd(
                        collection: cleartexts,
                        metaGlobal: meta,
                        id: newID,
                        bmkUri: bmkUri,
                        title: title,
                        dateAdded: now,
                        ignoreDuplicate: true
                    )
                } else {
                    return .alreadySaved
                }
            }

            switch plan {
            case .alreadySaved:
                return .alreadySaved
            case .readOnly:
                throw BookmarksSyncError.readOnly
            case .notFound:
                throw BookmarksSyncError.notFound
            case .post(let objects):
                switch try await post(objects, client: client, ifUnmodifiedSince: lastModified) {
                case .applied:
                    _ = try? await fetchTree(client: client)
                    return .saved
                case .retry:
                    if attempt == 1 { throw SyncError.conflict }
                }
            }
        }
        throw SyncError.conflict
    }

    static func rename(id: String, title: String) async throws {
        if AccountStore.isDemo {
            demoRename(id: id, title: title)
            return
        }
        try await AccountStore.withClient { client in
            try await rename(client: client, id: id, title: title)
        }
    }

    static func rename(client: SyncClient, id: String, title: String) async throws {
        try await conditionalWrite(client: client) { records, meta in
            ZenBookmarksWriter.planRename(
                collection: records,
                metaGlobal: meta,
                id: id,
                title: title
            )
        }
    }

    static func delete(id: String) async throws {
        if AccountStore.isDemo {
            demoDelete(id: id)
            return
        }
        try await AccountStore.withClient { client in
            try await delete(client: client, id: id)
        }
    }

    static func delete(client: SyncClient, id: String) async throws {
        try await conditionalWrite(client: client, removingID: id) { records, meta in
            ZenBookmarksWriter.planDelete(collection: records, metaGlobal: meta, id: id)
        }
    }

    /// Rename/delete share one shape: read with metadata, plan, one conditional
    /// POST, single retry on 412 or a partial outcome (§7.2).
    ///
    /// `removingID` is the record a delete tombstones: when the retry's read no
    /// longer has it (our own tombstone was stored, the parent rewrite was
    /// not), the folders that still list it are rewritten instead, so the
    /// delete completes rather than reporting a false "no longer there".
    private static func conditionalWrite(
        client: SyncClient,
        removingID: String? = nil,
        _ plan: ([[String: Any]], [String: Any]?) -> BookmarkWritePlan
    ) async throws {
        for attempt in 0..<2 {
            let (records, lastModified) = try await client.getCollectionWithMetadata(collection: collection)
            let cleartexts = try await decrypt(records, client: client, strict: true)
            let meta = try await metaGlobal(client: client)

            switch plan(cleartexts, meta) {
            case .alreadySaved:
                return
            case .readOnly:
                throw BookmarksSyncError.readOnly
            case .notFound:
                // The first read still had the record; a retry no longer
                // does because our own tombstone was stored. Finish any
                // parent rewrite the server rejected (§7.2).
                guard attempt > 0, let removingID else { throw BookmarksSyncError.notFound }
                let cleanup = ZenBookmarksWriter.planRemoveFromParents(
                    collection: cleartexts,
                    id: removingID
                )
                if cleanup.isEmpty { return }
                switch try await post(cleanup, client: client, ifUnmodifiedSince: lastModified) {
                case .applied:
                    _ = try? await fetchTree(client: client)
                    return
                case .retry:
                    if attempt == 1 { throw SyncError.conflict }
                }
            case .post(let objects):
                switch try await post(objects, client: client, ifUnmodifiedSince: lastModified) {
                case .applied:
                    _ = try? await fetchTree(client: client)
                    return
                case .retry:
                    if attempt == 1 { throw SyncError.conflict }
                }
            }
        }
        throw SyncError.conflict
    }

    private enum PostResult {
        case applied
        case retry
    }

    private static func post(
        _ objects: [[String: Any]],
        client: SyncClient,
        ifUnmodifiedSince: String?
    ) async throws -> PostResult {
        let records = objects.map {
            SyncWriteRecord(id: $0["id"] as? String ?? "", cleartext: $0)
        }
        let outcome = try await client.postRecords(
            collection: collection,
            records: records,
            ifUnmodifiedSince: ifUnmodifiedSince
        )
        switch outcome {
        case .applied:
            return .applied
        case .preconditionFailed, .partialFailure:
            return .retry
        }
    }

    // MARK: - Reading helpers

    private static func decrypt(
        _ records: [[String: Any]],
        client: SyncClient,
        strict: Bool
    ) async throws -> [[String: Any]] {
        var cleartexts: [[String: Any]] = []
        for record in records {
            do {
                cleartexts.append(try await client.decryptRecord(collection: collection, record: record))
            } catch {
                let id = record["id"] as? String ?? "?"
                log.error("bookmarks sync: decrypt failed for \(id, privacy: .public)")
                // A write must never plan from a partial view (§7.5 rule 2).
                if strict { throw SyncError.incompleteRead }
            }
        }
        return cleartexts
    }

    /// The parsed meta/global payload, or nil when the record is absent or
    /// unparseable. Both read as read-only for bookmark writes (§7.6).
    private static func metaGlobal(client: SyncClient) async throws -> [String: Any]? {
        guard let payload = try await client.metaGlobalPayload(),
              let data = payload.data(using: .utf8),
              let meta = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        else { return nil }
        return meta
    }

    // MARK: - Demo mode

    private static let demoLock = NSLock()
    private static var demoTreeStorage: [BookmarkNode]?

    /// Test seam: reseeds the demo tree from `DemoCatalog.bookmarks`.
    static func resetDemoTree() {
        demoLock.lock()
        demoTreeStorage = nil
        demoLock.unlock()
    }

    private static func demoTree() -> [BookmarkNode] {
        demoLock.lock()
        defer { demoLock.unlock() }
        if let stored = demoTreeStorage { return stored }
        // Demo edits live in the tree cache too, so the Save tile
        // (`cachedTree`) and a page's first read agree with the list. A real
        // account's cache cannot leak in here: signing out drops it (see
        // `LiveSessionSigningOut.endAccount`).
        let seeded = cachedTree() ?? DemoCatalog.bookmarks
        demoTreeStorage = seeded
        return seeded
    }

    private static func updateDemoTree(_ change: (inout [BookmarkNode]) -> Void) {
        demoLock.lock()
        defer { demoLock.unlock() }
        var tree = demoTreeStorage ?? cachedTree() ?? DemoCatalog.bookmarks
        change(&tree)
        demoTreeStorage = tree
        // One store, not two: without this the app's next read (the browser's
        // Save tile, or a page created after the edit) would still see the
        // tree from before the write.
        cache(tree)
    }

    private static func demoAdd(url: String, title: String) -> BookmarkSaveResult {
        if demoTree().contains(where: { $0.containsBookmark(url: url) }) {
            return .alreadySaved
        }
        let bookmark = BookmarkNode(
            id: randomBookmarkID(),
            kind: .bookmark,
            title: title,
            url: url
        )
        updateDemoTree { tree in
            tree = tree.map { root in
                root.id == "mobile" ? root.appendingChild(bookmark) : root
            }
        }
        return .saved
    }

    private static func demoRename(id: String, title: String) {
        updateDemoTree { tree in
            tree = rename(in: tree, id: id, title: title).nodes
        }
    }

    private static func demoDelete(id: String) {
        updateDemoTree { tree in
            tree = remove(in: tree, id: id).nodes
        }
    }

    private static func rename(
        in nodes: [BookmarkNode],
        id: String,
        title: String
    ) -> (nodes: [BookmarkNode], changed: Bool) {
        var changed = false
        let result = nodes.map { node -> BookmarkNode in
            if node.id == id, node.kind == .bookmark {
                changed = true
                return BookmarkNode(
                    id: node.id,
                    kind: node.kind,
                    title: title,
                    url: node.url,
                    children: node.children,
                    isRoot: node.isRoot
                )
            }
            guard !node.children.isEmpty else { return node }
            let nested = rename(in: node.children, id: id, title: title)
            guard nested.changed else { return node }
            changed = true
            return BookmarkNode(
                id: node.id,
                kind: node.kind,
                title: node.title,
                url: node.url,
                children: nested.nodes,
                isRoot: node.isRoot
            )
        }
        return (result, changed)
    }

    private static func remove(
        in nodes: [BookmarkNode],
        id: String
    ) -> (nodes: [BookmarkNode], removed: Bool) {
        var removed = false
        var result: [BookmarkNode] = []
        for node in nodes {
            if node.id == id, node.kind == .bookmark || node.kind == .separator {
                removed = true
                continue
            }
            guard !node.children.isEmpty else {
                result.append(node)
                continue
            }
            let nested = remove(in: node.children, id: id)
            if nested.removed {
                removed = true
                result.append(BookmarkNode(
                    id: node.id,
                    kind: node.kind,
                    title: node.title,
                    url: node.url,
                    children: nested.nodes,
                    isRoot: node.isRoot
                ))
            } else {
                result.append(node)
            }
        }
        return (result, removed)
    }

    // MARK: - Random id and clock

    private static let idAlphabet = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_")

    /// 12 characters from the base64url alphabet (SPEC §7.6).
    static func randomBookmarkID() -> String {
        var generator = SystemRandomNumberGenerator()
        return String((0..<12).map { _ in idAlphabet.randomElement(using: &generator)! })
    }

    private static var nowMilliseconds: Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }
}
