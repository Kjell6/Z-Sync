import Foundation
import os

/// Errors a bookmark write surfaces. Read-only is contract behavior (SPEC
/// §7.6): without `engines.bookmarks.version == 2` in meta/global no request is
/// sent at all.
enum BookmarksSyncError: LocalizedError, Equatable {
    case readOnly
    case notFound
    case notDeletable
    /// A move the contract refuses: a root, or a folder into itself.
    case notMovable
    /// A URL-based removal found the record under another address: nothing
    /// was deleted (SPEC §7.6 rule 6).
    case changed
    /// A delete retry found the target live again: another device restored it
    /// after this client's tombstone was accepted, so nothing was deleted
    /// (SPEC §7.6 rule 7).
    case restored
    /// A kept record holds `mobile` without being a folder; an add refuses
    /// instead of overwriting it.
    case mobileOccupied
    /// The account ended while this fetch was in flight: its result belongs
    /// to the previous session and must not be cached or shown.
    case sessionEnded

    var errorDescription: String? {
        switch self {
        case .readOnly: "Zen bookmarks are read-only for this account."
        case .notFound: "That bookmark is no longer there."
        case .notDeletable: "That item cannot be deleted."
        case .notMovable: "That item cannot be moved there."
        case .changed: "That bookmark has changed since it was read."
        case .restored: "That bookmark was restored on another device."
        case .mobileOccupied: "The Mobile Bookmarks folder is in an unexpected state."
        case .sessionEnded: "You were signed out."
        }
    }
}

/// One bookmark edit's connected client plus the way its credentials are
/// renewed. A 401 renews them and retries *only that request*: the semantic
/// edit keeps its new id, its partial POST result and its retry budget, which
/// `AccountStore.withClient` would discard by re-running the whole closure
/// (SPEC §7.6 rules 4 and 7). A 401 before any POST therefore costs no POST
/// attempt at all.
struct BookmarkEditSession {
    private(set) var client: SyncClient
    private let renew: (SyncClient) async throws -> SyncClient

    init(
        client: SyncClient,
        renew: @escaping (SyncClient) async throws -> SyncClient = BookmarkEditSession.renewCredentials
    ) {
        self.client = client
        self.renew = renew
    }

    /// The production renewal: drop the rejected token-server credentials and
    /// connect again. A sign-out during the exchange still fails the edit.
    static func renewCredentials(_ client: SyncClient) async throws -> SyncClient {
        AccountStore.invalidateCreds()
        return try await AccountStore.connect()
    }

    /// Runs one request, renewing the credentials once when the storage
    /// server rejects them with a 401. A second 401 is final.
    mutating func run<T>(_ request: (SyncClient) async throws -> T) async throws -> T {
        do {
            return try await request(client)
        } catch SyncError.unauthorized {
            client = try await renew(client)
            return try await request(client)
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

    /// Bumped when the cached tree's shape changes. Version 3 added
    /// `isSynthetic`: the display-only `unfiled` root of SPEC §7.6 tree rule 3
    /// is never a write destination, and a version-2 tree cannot say which
    /// `unfiled` folder it is. An older cache is migrated on read
    /// (`migrated(_:from:)`), never discarded: SPEC §8 allows a cache shape
    /// change "provided each platform still migrates its own old caches", and
    /// discarding would empty the bookmarks list (and the demo edits) of an
    /// upgrade until a fetch succeeds.
    private static let cacheVersion = 3

    /// The version that added the `isAppended` marker: an older snapshot cannot
    /// tell an appended orphan from a listed child of `unfiled`.
    private static let appendedMarkerVersion = 2

    /// The oldest cache shape this build can migrate.
    private static let oldestCacheVersion = 1

    /// Test seam: a cache file of the test's own instead of the App Group's,
    /// so a suite never reads or deletes the installed app's tree.
    static var cacheURLOverride: URL?

    /// Test seam: runs just before a fetched tree is committed, so a test can
    /// sign out between the fetch and its publication.
    static var beforePublishHook: (@Sendable () -> Void)?

    static var cacheURL: URL {
        cacheURLOverride ?? AppGroup.container.appendingPathComponent("bookmarks-sync-cache.json")
    }

    /// Serializes the final cache commit with `clearCache()`. A fetch that
    /// finishes after a sign-out must not write the departed account's tree
    /// back (`LiveSessionSigningOut.endAccount` clears the cache through the
    /// same lock), so the generation is checked *inside* it.
    private static let cacheLock = NSLock()

    private struct CachedTree: Codable {
        let version: Int
        let tree: [BookmarkNode]
    }

    /// Numbers reads so an older one cannot overwrite a newer read's cache.
    /// Guarded by `cacheLock`.
    private static var readSequence = 0
    private static var cachedReadID = 0

    /// The remote collection version (`X-Last-Modified`) the cached tree was
    /// read at, when its publisher knew it. Guarded by `cacheLock`.
    private static var cachedVersion: Double?

    /// The tree from the last successful read or write, or nil when none is
    /// cached yet (or the cache is from a schema this build cannot migrate).
    static func cachedTree() -> [BookmarkNode]? {
        // Demo mode never fetches, so its tree is the cache: the Save tile and
        // the destination menus see the demo folders from the first launch.
        if AccountStore.isDemo { return demoTree() }
        return readCacheFile()
    }

    /// The tree on disk, without the demo shortcut (the demo tree seeds
    /// itself from here).
    private static func readCacheFile() -> [BookmarkNode]? {
        cacheLock.lock()
        defer { cacheLock.unlock() }
        guard let data = try? Data(contentsOf: cacheURL),
              let file = try? JSONDecoder().decode(CachedTree.self, from: data),
              file.version >= oldestCacheVersion,
              file.version <= cacheVersion
        else { return nil }
        guard file.version < cacheVersion else { return file.tree }
        return migrated(file.tree, from: file.version)
    }

    /// Converts a cache an older build wrote (SPEC §8: the platforms must
    /// migrate their own old caches). A migrated snapshot cannot say which
    /// `unfiled` children are appended orphans, and it cannot say whether its
    /// `unfiled` root exists in the collection at all, so it MUST NOT offer a
    /// write the planner would refuse:
    ///
    /// - a shape without `isAppended` marks every child of the `unfiled` root
    ///   appended: a drop that names one as its sibling is refused;
    /// - a shape without `isSynthetic` marks the `unfiled` root synthetic when
    ///   all of its children are appended, so it is never offered as a
    ///   destination (after the step above that holds for every migrated root).
    ///
    /// The first successful fetch restores the exact markers.
    private static func migrated(_ tree: [BookmarkNode], from version: Int) -> [BookmarkNode] {
        var tree = tree
        if version < appendedMarkerVersion {
            tree = tree.map { node in
                node.id == "unfiled"
                    ? node.replacingChildren(node.children.map { $0.markingAppended() })
                    : node
            }
        }
        return tree.map { node in
            guard node.id == "unfiled", !node.children.isEmpty,
                  node.children.allSatisfy(\.isAppended)
            else { return node }
            return node.markingSynthetic()
        }
    }

    /// True when a read that observed `version` supersedes the cached tree.
    ///
    /// The observed collection version decides first: a read that restarted
    /// its pagination after a 412 may keep its original read id while holding
    /// a newer state, and it must still publish. A genuinely older snapshot
    /// that finishes late loses on its version. `readID` only breaks ties —
    /// the same version, or a publisher that knows no version (a demo edit).
    /// The collection version a read observed, for cache ordering only. The
    /// missing-timestamp sentinel `"0"` (an absent collection, HTTP 404) is
    /// no version: ordering it as 0 would keep a tree whose bookmarks were
    /// all deleted. Conditional writes keep sending the raw sentinel.
    static func cacheVersion(_ lastModified: String?) -> Double? {
        guard let value = lastModified.flatMap({ Double($0) }), value > 0 else { return nil }
        return value
    }

    static func supersedesCache(
        version: Double?,
        readID: Int,
        cachedVersion: Double?,
        cachedReadID: Int
    ) -> Bool {
        if let version, let cachedVersion {
            if version < cachedVersion { return false }
            if version > cachedVersion { return true }
        }
        return readID > cachedReadID
    }

    /// The single publication path for a fetched tree: a tree read under
    /// `generation` (the sign-in that started the read) is written only while
    /// that sign-in is still current, with the check and the write inside the
    /// lock `clearCache()` takes. Checking before the lock leaves the gap the
    /// review found — sign-out clearing between the check and the write — and
    /// a second writer outside this path could bypass the check entirely.
    ///
    /// `readID` orders overlapping reads whose collection version it does not
    /// know: a read that started earlier holds older data, so it never
    /// overwrites what a later read already stored (a stale refresh finishing
    /// after a newer one). A caller with no read of its own (a demo edit)
    /// passes `nil` and counts as the newest. `version` is the collection
    /// version the read observed (`X-Last-Modified`); when both it and the
    /// cached tree's version are known it decides, so a read that restarted
    /// its pagination after a 412 publishes its newer state even though it
    /// kept its original read id.
    static func publish(
        _ tree: [BookmarkNode],
        generation: Int,
        readID: Int? = nil,
        version: String? = nil
    ) {
        beforePublishHook?()
        cacheLock.lock()
        defer { cacheLock.unlock() }
        guard AccountStore.isCurrent(generation) else { return }
        let read: Int
        if let readID {
            read = readID
        } else {
            readSequence += 1
            read = readSequence
        }
        let observed = cacheVersion(version)
        guard supersedesCache(
            version: observed,
            readID: read,
            cachedVersion: cachedVersion,
            cachedReadID: cachedReadID
        ) else { return }
        // The watermark advances only once the snapshot is really on disk: a
        // failed write (no space, protection) must not make a later, older
        // read look superseded, or the cache stays stale or absent.
        guard writeCacheFile(tree) else { return }
        cachedReadID = read
        cachedVersion = observed
    }

    /// Issues the id for a read that starts now (higher than any earlier one).
    static func nextReadID() -> Int {
        cacheLock.lock()
        defer { cacheLock.unlock() }
        readSequence += 1
        return readSequence
    }

    /// Publishes a tree that belongs to the current sign-in (demo edits, or a
    /// caller with no fetch of its own).
    static func cache(_ tree: [BookmarkNode]) {
        publish(tree, generation: AccountStore.currentGeneration)
    }

    /// Writes [tree] as the cached snapshot. Returns false (and leaves the
    /// published file untouched) when encoding or the rename fails.
    @discardableResult
    private static func writeCacheFile(_ tree: [BookmarkNode]) -> Bool {
        let file = CachedTree(version: cacheVersion, tree: tree)
        guard let data = try? JSONEncoder().encode(file) else { return false }
        try? FileManager.default.createDirectory(
            at: cacheURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        // `options: .atomic` writes to a unique temporary file next to the
        // cache and renames it into place, so two concurrent refreshes never
        // share one inode: the later rename publishes a whole snapshot.
        do {
            try data.write(to: cacheURL, options: [.atomic, .completeFileProtection])
            return true
        } catch {
            log.error("bookmarks sync: cache write failed")
            return false
        }
    }

    /// Test seam and sign-out hook: forgets the cached tree. Takes the same
    /// lock a publication does, so a read finishing now cannot re-create it.
    static func clearCache() {
        cacheLock.lock()
        defer { cacheLock.unlock() }
        try? FileManager.default.removeItem(at: cacheURL)
        // The ordering state goes with the tree: the next account's collection
        // versions are its own, so a stale watermark must not reject them.
        cachedReadID = 0
        cachedVersion = nil
    }

    // MARK: - Reading

    static func fetchTree() async throws -> [BookmarkNode] {
        if AccountStore.isDemo { return demoTree() }
        // The cache belongs to the account that started this read, so its
        // generation is captured *before* the client is acquired: `connect()`
        // can straddle a sign-out (or an account switch) and hand back the
        // departed account's client, and the guard inside `fetchTree(client:)`
        // would then compare against the new generation. Publishing checks the
        // same generation again under the cache lock.
        let generation = AccountStore.currentGeneration
        return try await AccountStore.withClient { client in
            try await fetchTree(client: client, generation: generation)
        }
    }

    static func fetchTree(client: SyncClient, generation: Int) async throws -> [BookmarkNode] {
        // The id is taken before the network: an older read that finishes
        // later must not overwrite the cache a newer read already wrote.
        let readID = nextReadID()
        // The conflict-safe collection read, like every write path and like
        // Android's `fetchTree`: one consistent server state, never two
        // spliced together by a writer active during pagination. Its version
        // is the state this read observed, and publication is ordered by it.
        let (records, lastModified) = try await client.getCollectionWithMetadata(collection: collection)
        let cleartexts = try await decrypt(records, client: client, strict: false)
        guard AccountStore.isCurrent(generation) else { throw BookmarksSyncError.sessionEnded }
        let tree = ZenBookmarksTree.build(cleartexts)
        // The one publication path: no caller writes the tree again.
        publish(tree, generation: generation, readID: readID, version: lastModified)
        return tree
    }

    // MARK: - Writing

    /// `parentid` nil (or `mobile`) saves into Mobile Bookmarks; any other
    /// kept folder is §7.6 rule 9.
    static func add(url: String, title: String, parentid: String? = nil) async throws -> BookmarkSaveResult {
        let trimmedURL = url.trimmingCharacters(in: .whitespacesAndNewlines)
        if AccountStore.isDemo { return demoAdd(url: trimmedURL, title: title, parentid: parentid) }
        // Not `withClient`: a 401 must renew the credentials for the rejected
        // request, not restart the edit (a new id would lose the partial POST
        // result the recovery rules need, §7.6 rule 4).
        return try await AccountStore.withClientWithoutRestart { client in
            try await add(client: client, url: trimmedURL, title: title, parentid: parentid)
        }
    }

    static func add(
        client: SyncClient,
        url: String,
        title: String,
        parentid: String? = nil,
        renewal: @escaping (SyncClient) async throws -> SyncClient = BookmarkEditSession.renewCredentials
    ) async throws -> BookmarkSaveResult {
        let bmkUri = url.trimmingCharacters(in: .whitespacesAndNewlines)
        // Both stay stable across the retry so the write is idempotent (§7.2).
        let newID = randomBookmarkID()
        let now = Self.nowMilliseconds
        // The previous POST's per-record outcome, when part of it applied: it
        // tells the recovery rules which record is still missing (§7.6 rule 4).
        var previous: BookmarkWriteResponse?
        var session = BookmarkEditSession(client: client, renew: renewal)

        for attempt in 0..<2 {
            let read = try await planningRead(&session)

            let plan = ZenBookmarksWriter.planAdd(
                collection: read.cleartexts,
                metaGlobal: read.meta,
                id: newID,
                bmkUri: bmkUri,
                title: title,
                dateAdded: now,
                parentid: parentid,
                previous: previous
            )

            switch plan {
            case .alreadySaved:
                return .alreadySaved
            case .nothingToDo:
                // A retry completed an add whose bookmark was already stored.
                return .saved
            case .readOnly:
                throw BookmarksSyncError.readOnly
            case .notFound:
                throw BookmarksSyncError.notFound
            case .invalidTarget:
                throw BookmarksSyncError.notDeletable
            case .changed, .restored:
                // An add plan never yields either; refuse rather than guess.
                throw BookmarksSyncError.notDeletable
            case .mobileOccupied:
                throw BookmarksSyncError.mobileOccupied
            case .post(let objects):
                let result = try await session.run {
                    try await post(objects, client: $0, ifUnmodifiedSince: read.lastModified)
                }
                switch result {
                case .applied:
                    return .saved
                case .conflict:
                    // A 412 stored nothing: the next read plans from scratch.
                    previous = nil
                    if attempt == 1 { throw SyncError.conflict }
                case .partial(let response):
                    previous = response
                    if attempt == 1 { throw SyncError.conflict }
                }
            }
        }
        throw SyncError.conflict
    }

    /// Moves a bookmark, separator or non-root folder into `parentid` at
    /// `placement` among the destination's visible children (the end by
    /// default), §7.6 rule 10. `from` is the parent the caller saw, so a retry
    /// still clears it. `expectedBmkUri` pins the URL the caller matched the
    /// record by; a record repointed meanwhile is refused (`changed`).
    static func move(
        id: String,
        parentid: String,
        placement: BookmarkMovePlacement = .end,
        from: String? = nil,
        expectedBmkUri: String? = nil
    ) async throws {
        if AccountStore.isDemo {
            demoMove(id: id, parentid: parentid, placement: placement)
            return
        }
        try await AccountStore.withClientWithoutRestart { client in
            try await move(
                client: client,
                id: id,
                parentid: parentid,
                placement: placement,
                from: from,
                expectedBmkUri: expectedBmkUri
            )
        }
    }

    static func move(
        client: SyncClient,
        id: String,
        parentid: String,
        placement: BookmarkMovePlacement,
        from: String?,
        expectedBmkUri: String? = nil,
        renewal: @escaping (SyncClient) async throws -> SyncClient = BookmarkEditSession.renewCredentials
    ) async throws {
        var session = BookmarkEditSession(client: client, renew: renewal)
        for attempt in 0..<2 {
            let read = try await planningRead(&session)
            switch ZenBookmarksWriter.planMove(
                collection: read.cleartexts,
                metaGlobal: read.meta,
                id: id,
                parentid: parentid,
                placement: placement,
                from: from,
                expectedBmkUri: expectedBmkUri
            ) {
            case .readOnly:
                throw BookmarksSyncError.readOnly
            case .notFound:
                throw BookmarksSyncError.notFound
            case .changed:
                // Another client repointed the record to a different URL: the
                // move did not place the one the caller meant (§7.6 rule 10).
                throw BookmarksSyncError.changed
            case .invalidTarget, .restored, .mobileOccupied:
                throw BookmarksSyncError.notMovable
            case .alreadySaved, .nothingToDo:
                return
            case .post(let objects):
                let result = try await session.run {
                    try await post(objects, client: $0, ifUnmodifiedSince: read.lastModified)
                }
                switch result {
                case .applied:
                    return
                case .conflict, .partial:
                    // The next read re-plans the same move; the planner repairs
                    // every folder the fresh read still lists the id in, so a
                    // source folder the first POST included is not lost (§7.6
                    // rule 10).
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
        try await AccountStore.withClientWithoutRestart { client in
            try await rename(client: client, id: id, title: title)
        }
    }

    static func rename(
        client: SyncClient,
        id: String,
        title: String,
        renewal: @escaping (SyncClient) async throws -> SyncClient = BookmarkEditSession.renewCredentials
    ) async throws {
        var session = BookmarkEditSession(client: client, renew: renewal)
        for attempt in 0..<2 {
            let read = try await planningRead(&session)

            switch ZenBookmarksWriter.planRename(
                collection: read.cleartexts,
                metaGlobal: read.meta,
                id: id,
                title: title
            ) {
            case .readOnly:
                throw BookmarksSyncError.readOnly
            case .notFound:
                throw BookmarksSyncError.notFound
            case .invalidTarget, .changed, .restored, .mobileOccupied:
                throw BookmarksSyncError.notDeletable
            case .alreadySaved, .nothingToDo:
                return
            case .post(let objects):
                let result = try await session.run {
                    try await post(objects, client: $0, ifUnmodifiedSince: read.lastModified)
                }
                switch result {
                case .applied:
                    return
                case .conflict, .partial:
                    if attempt == 1 { throw SyncError.conflict }
                }
            }
        }
        throw SyncError.conflict
    }

    /// `id` is a bookmark selected by its id (a list row). The browser menu
    /// removes by URL and passes `expectedBmkUri` so a record that changed on
    /// another device is not tombstoned by mistake (§7.6 rule 6).
    static func delete(id: String, expectedBmkUri: String? = nil) async throws {
        if AccountStore.isDemo {
            demoDelete(id: id)
            return
        }
        try await AccountStore.withClientWithoutRestart { client in
            try await delete(client: client, id: id, expectedBmkUri: expectedBmkUri)
        }
    }

    static func delete(
        client: SyncClient,
        id: String,
        expectedBmkUri: String? = nil,
        renewal: @escaping (SyncClient) async throws -> SyncClient = BookmarkEditSession.renewCredentials
    ) async throws {
        // The previous POST's per-record outcome: a 200 that stored the
        // tombstone but rejected the parent folder is completed by rewriting
        // only that folder (§7.6 rule 7). A credential renewal keeps it.
        var previous: BookmarkWriteResponse?
        var session = BookmarkEditSession(client: client, renew: renewal)

        for attempt in 0..<2 {
            let read = try await planningRead(&session)

            switch ZenBookmarksWriter.planDelete(
                collection: read.cleartexts,
                metaGlobal: read.meta,
                id: id,
                expectedBmkUri: expectedBmkUri,
                previous: previous
            ) {
            case .alreadySaved, .nothingToDo:
                return
            case .readOnly:
                throw BookmarksSyncError.readOnly
            case .notFound:
                throw BookmarksSyncError.notFound
            case .invalidTarget:
                throw BookmarksSyncError.notDeletable
            case .changed:
                throw BookmarksSyncError.changed
            case .restored:
                // Another device brought the bookmark back: report it as not
                // removed instead of claiming a delete (§7.6 rule 7).
                throw BookmarksSyncError.restored
            case .mobileOccupied:
                throw BookmarksSyncError.mobileOccupied
            case .post(let objects):
                let result = try await session.run {
                    try await post(objects, client: $0, ifUnmodifiedSince: read.lastModified)
                }
                switch result {
                case .applied:
                    return
                case .conflict:
                    // A 412 alone is not evidence that this call stored the
                    // tombstone, so the recovery path starts over.
                    previous = nil
                    if attempt == 1 { throw SyncError.conflict }
                case .partial(let response):
                    previous = response
                    if attempt == 1 { throw SyncError.conflict }
                }
            }
        }
        throw SyncError.conflict
    }

    private enum PostResult {
        case applied
        /// 412: nothing of this POST was stored.
        case conflict
        /// 2xx with records the server rejected: they are the recovery input.
        case partial(BookmarkWriteResponse)
    }

    /// One conflict-safe planning read: the decrypted collection and the
    /// meta/global the write gate reads (§7.6 rule 2).
    private struct PlanningRead {
        let cleartexts: [[String: Any]]
        let lastModified: String?
        let meta: [String: Any]?
    }

    private static func planningRead(_ session: inout BookmarkEditSession) async throws -> PlanningRead {
        try await session.run { client in
            let (records, lastModified) = try await client.getCollectionWithMetadata(collection: collection)
            let cleartexts = try await decrypt(records, client: client, strict: true)
            let meta = try await metaGlobal(client: client)
            return PlanningRead(cleartexts: cleartexts, lastModified: lastModified, meta: meta)
        }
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
        case .preconditionFailed:
            return .conflict
        case .partialFailure(let succeeded, let failed):
            return .partial(BookmarkWriteResponse(success: succeeded, failed: failed))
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
            if strict {
                // SPEC §7.6 rule 2: a planning read aborts on a missing
                // payload, a decryption failure or a decrypted value that is
                // not a JSON object. A payload that decrypts to the empty
                // object `{}` is a *valid object*: the decoder drops it for
                // its missing id and the write proceeds from the rest.
                do {
                    let cleartext = try await client.decryptRecordObject(collection: collection, record: record)
                    cleartexts.append(cleartext)
                } catch {
                    let id = record["id"] as? String ?? "?"
                    log.error("bookmarks sync: planning read failed for \(id, privacy: .public)")
                    throw SyncError.incompleteRead
                }
                continue
            }
            do {
                cleartexts.append(try await client.decryptRecord(collection: collection, record: record))
            } catch {
                let id = record["id"] as? String ?? "?"
                log.error("bookmarks sync: decrypt failed for \(id, privacy: .public)")
                // A display read may skip an undecryptable record; a write may
                // not (§7.5 rule 2).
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
        let seeded = readCacheFile() ?? DemoCatalog.bookmarks
        demoTreeStorage = seeded
        return seeded
    }

    private static func updateDemoTree(_ change: (inout [BookmarkNode]) -> Void) {
        demoLock.lock()
        defer { demoLock.unlock() }
        var tree = demoTreeStorage ?? readCacheFile() ?? DemoCatalog.bookmarks
        change(&tree)
        demoTreeStorage = tree
        // One store, not two: without this the app's next read (the browser's
        // Save tile, or a page created after the edit) would still see the
        // tree from before the write.
        cache(tree)
    }

    private static func demoAdd(url: String, title: String, parentid: String?) -> BookmarkSaveResult {
        if demoTree().contains(where: { $0.containsBookmark(url: url) }) {
            return .alreadySaved
        }
        let bookmark = BookmarkNode(
            id: randomBookmarkID(),
            kind: .bookmark,
            title: title,
            url: url
        )
        let target = (parentid?.isEmpty ?? true) ? "mobile" : parentid!
        updateDemoTree { tree in
            tree = tree.inserting(bookmark, into: target, at: nil) ?? tree.map { root in
                root.id == "mobile" ? root.appendingChild(bookmark) : root
            }
        }
        return .saved
    }

    private static func demoMove(id: String, parentid: String, placement: BookmarkMovePlacement) {
        updateDemoTree { tree in
            let destination = tree.lazy.compactMap { $0.node(withID: parentid) }.first
            let siblings = (destination?.children ?? []).map(\.id).filter { $0 != id }
            tree = tree.moving(id, into: parentid, at: placement.index(in: siblings)) ?? tree
        }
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
                    isRoot: node.isRoot,
                    isAppended: node.isAppended,
                    isSynthetic: node.isSynthetic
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
                isRoot: node.isRoot,
                isAppended: node.isAppended,
                isSynthetic: node.isSynthetic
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
