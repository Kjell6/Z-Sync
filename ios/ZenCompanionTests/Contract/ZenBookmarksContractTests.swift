import XCTest

@testable import ZenCompanion

/// Contract conformance for the Firefox Sync `bookmarks` collection
/// (shared/contract/SPEC.md §7.6). Every vector under
/// `shared/contract/fixtures/bookmarks/` is a known-answer test: decode table,
/// tree building, and each write plan (including POST order and preserved
/// unknown fields).
final class ZenBookmarksContractTests: XCTestCase {
    // MARK: - Decode table

    func testDecodeTable() throws {
        let cases = ContractFixtures.cases("bookmarks-decode-table")
        XCTAssertFalse(cases.isEmpty, "the decode table must carry cases")
        for testCase in cases {
            let name = try XCTUnwrap(testCase["id"] as? String)
            let input = try XCTUnwrap(testCase["input"] as? [String: Any])
            let expect = try XCTUnwrap(testCase["expect"] as? [String: Any])

            let outcome = ZenBookmarksDecoder.decode(input)
            if expect["dropped"] as? Bool == true {
                guard case .dropped(let reason) = outcome else {
                    XCTFail("\(name): expected the record to be dropped")
                    continue
                }
                XCTAssertEqual(reason.rawValue, expect["reason"] as? String, name)
                continue
            }

            guard case .record(let record) = outcome else {
                XCTFail("\(name): expected a kept record")
                continue
            }
            XCTAssertEqual(record.kind.rawValue, expect["kind"] as? String, name)
            XCTAssertEqual(record.id, expect["id"] as? String, name)
            if let parentid = expect["parentid"] as? String {
                XCTAssertEqual(record.parentid, parentid, name)
            } else {
                XCTAssertNil(record.parentid, name)
            }
            XCTAssertEqual(record.title, expect["title"] as? String ?? "", name)
            if let bmkUri = expect["bmkUri"] as? String {
                XCTAssertEqual(record.url, bmkUri, name)
            } else {
                XCTAssertNil(record.url, name)
            }
            if let children = expect["children"] as? [String] {
                XCTAssertEqual(record.children, children, name)
            } else {
                XCTAssertEqual(record.children, [], name)
            }
            if let dateAdded = expect["dateAdded"] as? NSNumber {
                XCTAssertEqual(record.dateAdded, dateAdded.int64Value, name)
            } else {
                XCTAssertNil(record.dateAdded, name)
            }
            if let preserved = expect["preserved"] as? [String: Any] {
                for (key, value) in preserved {
                    assertJSONEqual(record.cleartext[key], value, "\(name): preserved.\(key)")
                }
            }
        }
    }

    // MARK: - Tree

    func testTree() throws {
        for testCase in ContractFixtures.cases("bookmarks-tree") {
            let name = try XCTUnwrap(testCase["id"] as? String)
            let input = try XCTUnwrap(testCase["input"] as? [String: Any])
            let records = try XCTUnwrap(input["records"] as? [[String: Any]])
            let expect = try XCTUnwrap(testCase["expect"] as? [String: Any])
            let top = try XCTUnwrap(expect["top"] as? [[String: Any]])

            let tree = ZenBookmarksTree.build(records)
            assertNodes(tree, top, path: "bookmarks-tree/\(name)")
            // The synthetic marker is part of the tree model, not of the wire:
            // `expect.synthetic` lists the top-level ids that carry it. A case
            // published without it says nothing about the marker.
            guard let listed = expect["synthetic"] as? [String] else { continue }
            let synthetic = Set(listed)
            for node in tree {
                XCTAssertEqual(
                    node.isSynthetic,
                    synthetic.contains(node.id),
                    "bookmarks-tree/\(name)[\(node.id)]: synthetic marker"
                )
            }
        }
    }

    // MARK: - Writes

    func testWriteVectors() throws {
        let singleCase = [
            "bookmarks-write-add",
            "bookmarks-write-add-duplicate",
            "bookmarks-write-add-mobile-occupied",
            "bookmarks-write-add-no-mobile",
            "bookmarks-write-delete",
            "bookmarks-write-delete-parent-only",
            "bookmarks-write-delete-parent-unlisted",
            "bookmarks-write-delete-url-changed",
            "bookmarks-write-rename",
        ]
        for name in singleCase {
            let fixture = ContractFixtures.json(name)
            let input = try XCTUnwrap(fixture["input"] as? [String: Any])
            let expect = try XCTUnwrap(fixture["expect"] as? [String: Any])
            assertWrite(input: input, expect: expect, name: name)
        }

        for name in [
            "bookmarks-write-readonly",
            "bookmarks-write-delete-reserved",
            "bookmarks-write-add-recovery",
            "bookmarks-write-delete-recovery",
            "bookmarks-write-add-folder",
            "bookmarks-write-move",
        ] {
            let cases = ContractFixtures.cases(name)
            XCTAssertFalse(cases.isEmpty, "\(name) must carry at least one case")
            for testCase in cases {
                let caseName = "\(name)/\(testCase["id"] as? String ?? "?")"
                let input = try XCTUnwrap(testCase["input"] as? [String: Any])
                let expect = try XCTUnwrap(testCase["expect"] as? [String: Any])
                assertWrite(input: input, expect: expect, name: caseName)
            }
        }
    }

    /// Write fixtures also pin the exact field set of every rewritten record,
    /// so whole-dictionary comparison covers "touch nothing else" and unknown
    /// field preservation.
    private func assertWrite(input: [String: Any], expect: [String: Any], name: String) {
        let collection = input["collection"] as? [[String: Any]] ?? []
        let metaGlobal = input["metaGlobal"] as? [String: Any]
        guard let action = input["action"] as? [String: Any],
              let type = action["type"] as? String,
              let expectedOutcome = expect["outcome"] as? String
        else {
            XCTFail("\(name): malformed fixture")
            return
        }
        let previous = writeResponse(input["previous"])

        let plan: BookmarkWritePlan
        switch type {
        case "add":
            plan = ZenBookmarksWriter.planAdd(
                collection: collection,
                metaGlobal: metaGlobal,
                id: action["id"] as? String ?? "",
                bmkUri: action["bmkUri"] as? String ?? "",
                title: action["title"] as? String ?? "",
                dateAdded: (action["dateAdded"] as? NSNumber)?.int64Value ?? 0,
                parentid: action["parentid"] as? String,
                previous: previous
            )
        case "rename":
            plan = ZenBookmarksWriter.planRename(
                collection: collection,
                metaGlobal: metaGlobal,
                id: action["id"] as? String ?? "",
                title: action["title"] as? String ?? ""
            )
        case "delete":
            plan = ZenBookmarksWriter.planDelete(
                collection: collection,
                metaGlobal: metaGlobal,
                id: action["id"] as? String ?? "",
                expectedBmkUri: action["expectedBmkUri"] as? String,
                previous: previous
            )
        case "move":
            plan = ZenBookmarksWriter.planMove(
                collection: collection,
                metaGlobal: metaGlobal,
                id: action["id"] as? String ?? "",
                parentid: action["parentid"] as? String ?? "",
                placement: movePlacement(action["placement"]),
                from: action["from"] as? String,
                expectedBmkUri: action["expectedBmkUri"] as? String
            )
        default:
            XCTFail("\(name): unknown action \(type)")
            return
        }

        let expectedPost = expect["post"] as? [[String: Any]]
        if case .post(let records) = plan {
            guard let expectedPost else {
                XCTFail("\(name): expected no POST, got \(records.count) records")
                return
            }
            XCTAssertEqual(records.count, expectedPost.count, "\(name): record count")
            for (index, pair) in zip(records, expectedPost).enumerated() {
                assertJSONEqual(
                    pair.0,
                    pair.1,
                    "\(name): post[\(index)]"
                )
            }
        } else {
            XCTAssertNil(expectedPost, "\(name): nothing may be posted")
        }
        XCTAssertEqual(outcomeLabel(for: plan, action: type), expectedOutcome, name)
    }

    /// A fixture's `placement`: `{start: true}`, `{end: true}`, `{before: id}`
    /// or `{after: id}`.
    private func movePlacement(_ raw: Any?) -> BookmarkMovePlacement {
        guard let object = raw as? [String: Any] else { return .end }
        if object["start"] as? Bool == true { return .start }
        if let sibling = object["before"] as? String { return .before(sibling) }
        if let sibling = object["after"] as? String { return .after(sibling) }
        return .end
    }

    /// The per-record body of this client's previous POST, when the fixture
    /// has one (`null` or absent means none).
    private func writeResponse(_ raw: Any?) -> BookmarkWriteResponse? {
        guard let object = raw as? [String: Any] else { return nil }
        return BookmarkWriteResponse(
            success: object["success"] as? [String] ?? [],
            failed: object["failed"] as? [String: String] ?? [:]
        )
    }

    /// The `expect.outcome` name of a plan. A POST's own verb depends on the
    /// action it completes.
    private func outcomeLabel(for plan: BookmarkWritePlan, action: String) -> String {
        switch plan {
        case .post:
            switch action {
            case "add": return "saved"
            case "rename": return "renamed"
            case "move": return "moved"
            default: return "deleted"
            }
        case .alreadySaved: return "alreadySaved"
        case .nothingToDo:
            // A retry that finds its own edit already applied reports the
            // edit's own verb (§7.6 rules 4 and 7).
            switch action {
            case "add": return "saved"
            case "rename": return "renamed"
            case "move": return "moved"
            default: return "deleted"
            }
        case .readOnly: return "readOnly"
        case .notFound: return "notFound"
        case .mobileOccupied: return "mobileOccupied"
        case .invalidTarget: return "invalidTarget"
        case .changed: return "changed"
        case .restored: return "restored"
        }
    }

    // MARK: - Helpers

    private func assertNodes(
        _ nodes: [BookmarkNode],
        _ expected: [[String: Any]],
        path: String,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        XCTAssertEqual(nodes.count, expected.count, "\(path): node count", file: file, line: line)
        for (index, pair) in zip(nodes, expected).enumerated() {
            let node = pair.0
            let vector = pair.1
            let where_ = "\(path)[\(index)]"
            XCTAssertEqual(node.id, vector["id"] as? String, "\(where_): id", file: file, line: line)
            XCTAssertEqual(node.title, vector["title"] as? String, "\(where_): title", file: file, line: line)
            XCTAssertEqual(node.kind.rawValue, vector["kind"] as? String, "\(where_): kind", file: file, line: line)
            assertNodes(
                node.children,
                vector["children"] as? [[String: Any]] ?? [],
                path: "\(where_).children",
                file: file,
                line: line
            )
        }
    }

    /// Compares two JSON values regardless of Swift/NSNumber representation.
    private func assertJSONEqual(
        _ actual: Any?,
        _ expected: Any?,
        _ message: String,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        XCTAssertEqual(jsonData(actual), jsonData(expected), message, file: file, line: line)
    }

    private func jsonData(_ value: Any?) -> Data? {
        guard let value else { return nil }
        return try? JSONSerialization.data(
            withJSONObject: value,
            options: [.sortedKeys, .fragmentsAllowed]
        )
    }
}

/// The conflict-safe write path for bookmarks (SPEC §7.2 / §7.6): one
/// conditional POST, a single re-read/retry on 412, using the stateful fake
/// transport from `ConflictSafeSyncTests`.
final class ZenBookmarksSyncTests: XCTestCase {
    private let keys = SyncCrypto.KeyBundle(
        encryptionKey: Data(repeating: 0x11, count: 32),
        hmacKey: Data(repeating: 0x22, count: 32)
    )
    /// The suite's own account stores and cache location: it must never sign
    /// the installed app out or delete its bookmark cache (the tests use
    /// explicit clients, keys and transports).
    private var previousSecureStore: AccountSecureStore!
    private var previousFileStore: AccountFileStore!
    private var cacheDirectory: URL!

    override func setUp() {
        super.setUp()
        previousSecureStore = AccountStore.secureStore
        previousFileStore = AccountStore.fileStore
        AccountStore.secureStore = ZenBookmarkTestSecureStore()
        AccountStore.fileStore = ZenBookmarkTestFileStore()
        AccountStore.clear()
        cacheDirectory = FileManager.default.temporaryDirectory
            .appendingPathComponent("ZenBookmarksSyncTests-\(UUID().uuidString)", isDirectory: true)
        BookmarksSyncService.cacheURLOverride = cacheDirectory.appendingPathComponent("cache.json")
        BookmarksSyncService.clearCache()
    }

    override func tearDown() {
        AccountStore.clear()
        BookmarksSyncService.clearCache()
        BookmarksSyncService.cacheURLOverride = nil
        AccountStore.secureStore = previousSecureStore
        AccountStore.fileStore = previousFileStore
        if let cacheDirectory { try? FileManager.default.removeItem(at: cacheDirectory) }
        super.tearDown()
    }

    func testAddRetriesOnceAfterConcurrentAppend() async throws {
        let server = MutableSyncServer()
        try server.seedRawCleartext(
            collection: "bookmarks",
            id: "mobile",
            cleartext: [
                "id": "mobile",
                "type": "folder",
                "parentid": "places",
                "parentName": "",
                "title": "mobile",
                "children": [] as [String],
                "dateAdded": 30,
            ],
            keys: keys
        )
        let meta: [String: Any] = [
            "storageVersion": 5,
            "engines": ["spaces": ["version": 3], "bookmarks": ["version": 2]],
        ]
        let metaPayload = try XCTUnwrap(
            String(data: JSONSerialization.data(withJSONObject: meta), encoding: .utf8)
        )
        server.setRecord(collection: "meta", id: "global", payload: metaPayload)

        var injected = false
        server.beforeWrite = { [keys] request in
            guard !injected, request.method == "POST" else { return }
            injected = true
            try? server.mutateCleartext(collection: "bookmarks", id: "mobile", keys: keys) { object in
                object["children"] = (object["children"] as? [String] ?? []) + ["external"]
            }
        }

        let client = SyncClient(
            creds: TokenServerCreds(
                uid: "uid-1",
                apiEndpoint: "https://sync.example.com/1.0/sync/1.5",
                hawkID: "hawk-id",
                hawkKey: Data("hawk-key".utf8),
                expiresAt: Date(timeIntervalSince1970: 4_000_000_000)
            ),
            defaultKeys: keys,
            collectionKeys: [:],
            transport: server
        )

        let result = try await BookmarksSyncService.add(
            client: client,
            url: "https://example.com/",
            title: "Example"
        )
        XCTAssertEqual(result, .saved)

        let posts = server.requests.filter { $0.method == "POST" }
        XCTAssertEqual(posts.count, 2, "a stale condition must be retried exactly once")
        for post in posts {
            XCTAssertNotNil(post.headers["X-If-Unmodified-Since"], "POSTs must be conditional")
        }

        let first = try postRecords(posts[0])
        XCTAssertEqual(first.count, 2)
        let newID = try XCTUnwrap(
            try first.map { try decrypt($0) }
                .first { $0["type"] as? String == "bookmark" }?["id"] as? String
        )

        let retry = try postRecords(posts[1])
        let retryBookmark = try XCTUnwrap(
            try retry.map { try decrypt($0) }.first { $0["id"] as? String == newID }
        )
        XCTAssertEqual(retryBookmark["bmkUri"] as? String, "https://example.com/")
        let retryMobile = try XCTUnwrap(
            try retry.map { try decrypt($0) }.first { $0["id"] as? String == "mobile" }
        )
        XCTAssertEqual(retryMobile["children"] as? [String], ["external", newID])

        let finalMobile = try XCTUnwrap(
            server.cleartext(collection: "bookmarks", id: "mobile", keys: keys)
        )
        XCTAssertEqual(finalMobile["children"] as? [String], ["external", newID])
    }

    /// A 200 that stores the tombstone and rejects the parent rewrite must not
    /// leave the parent listing the dead id: the retry finds only the
    /// tombstone and still finishes the delete (§7.2).
    func testDeleteFinishesTheParentRewriteWhenTheRetryFindsOnlyTheTombstone() async throws {
        let server = MutableSyncServer()
        try server.seedRawCleartext(
            collection: "bookmarks",
            id: "mobile",
            cleartext: [
                "id": "mobile",
                "type": "folder",
                "parentid": "places",
                "parentName": "",
                "title": "mobile",
                "children": ["b1"] as [String],
                "dateAdded": 30,
            ],
            keys: keys
        )
        try server.seedRawCleartext(
            collection: "bookmarks",
            id: "b1",
            cleartext: [
                "id": "b1",
                "type": "bookmark",
                "parentid": "mobile",
                "parentName": "mobile",
                "title": "One",
                "bmkUri": "https://one.example/",
                "dateAdded": 40,
            ],
            keys: keys
        )
        let meta: [String: Any] = [
            "storageVersion": 5,
            "engines": ["spaces": ["version": 3], "bookmarks": ["version": 2]],
        ]
        server.setRecord(
            collection: "meta",
            id: "global",
            payload: try XCTUnwrap(String(data: JSONSerialization.data(withJSONObject: meta), encoding: .utf8))
        )
        // The tombstone is stored; this POST's folder rewrite is rejected.
        server.forcedFailed = ["mobile": "invalid"]
        var posts = 0
        server.beforeWrite = { request in
            guard request.method == "POST" else { return }
            posts += 1
            if posts == 2 { server.forcedFailed = [:] }
        }

        let client = SyncClient(
            creds: TokenServerCreds(
                uid: "uid-1",
                apiEndpoint: "https://sync.example.com/1.0/sync/1.5",
                hawkID: "hawk-id",
                hawkKey: Data("hawk-key".utf8),
                expiresAt: Date(timeIntervalSince1970: 4_000_000_000)
            ),
            defaultKeys: keys,
            collectionKeys: [:],
            transport: server
        )

        try await BookmarksSyncService.delete(client: client, id: "b1")

        let postRequests = server.requests.filter { $0.method == "POST" }
        XCTAssertEqual(postRequests.count, 2, "the rejected parent rewrite is retried once")

        let retry = try postRecords(postRequests[1])
        XCTAssertEqual(retry.count, 1, "only the folder that still listed the id is rewritten")
        let retryMobile = try XCTUnwrap(try retry.map { try decrypt($0) }.first { $0["id"] as? String == "mobile" })
        XCTAssertEqual(retryMobile["children"] as? [String], [])

        let finalMobile = try XCTUnwrap(
            server.cleartext(collection: "bookmarks", id: "mobile", keys: keys)
        )
        XCTAssertEqual(finalMobile["children"] as? [String], [], "no dangling child id is left")
        let tombstone = try XCTUnwrap(server.cleartext(collection: "bookmarks", id: "b1", keys: keys))
        XCTAssertEqual(tombstone["deleted"] as? Bool, true)
    }

    private func postRecords(_ request: SyncHTTPRequest) throws -> [[String: Any]] {
        let body = try XCTUnwrap(request.body)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: body) as? [[String: Any]])
    }

    private func decrypt(_ bso: [String: Any]) throws -> [String: Any] {
        let payload = try XCTUnwrap(bso["payload"] as? String)
        let data = try SyncCrypto.decryptBSO(payloadJSON: payload, keys: keys)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    // MARK: - Credential renewal inside an edit (SPEC §7.6 rules 4, 7)

    /// A 401 on the retry's planning read must renew the credentials for that
    /// read only. Re-running the whole add would mint a new id and forget that
    /// the bookmark was already stored, which is the add-recovery input.
    func testAddRecoveryFinishesTheFolderAfterACredentialRenewal() async throws {
        let server = MutableSyncServer()
        try seedBookmarkServer(server)
        // The first POST stores the bookmark and rejects the folder rewrite;
        // the retry's planning read is then rejected by an expired token.
        server.forcedFailed = ["mobile": "conflict"]
        var posts = 0
        server.beforeWrite = { request in
            guard request.method == "POST" else { return }
            posts += 1
            if posts == 1 {
                server.unauthorizedRemaining = 1
            } else {
                server.forcedFailed = [:]
            }
        }
        let client = makeClient(transport: server)
        var renewals = 0

        let result = try await BookmarksSyncService.add(
            client: client,
            url: "https://example.com/",
            title: "Example",
            renewal: { _ in
                renewals += 1
                server.unauthorizedRemaining = 0
                return client
            }
        )

        XCTAssertEqual(result, .saved)
        XCTAssertEqual(renewals, 1, "the 401 renews the credentials once")
        let postRequests = server.requests.filter { $0.method == "POST" }
        XCTAssertEqual(postRequests.count, 2, "a renewal must not spend the POST retry budget")
        let first = try postRecords(postRequests[0])
        let newID = try XCTUnwrap(
            first.map { try decrypt($0) }.first { $0["type"] as? String == "bookmark" }?["id"] as? String
        )
        let retry = try postRecords(postRequests[1])
        XCTAssertEqual(retry.count, 1, "the accepted bookmark is never re-sent")
        let mobile = try XCTUnwrap(try decrypt(retry[0]))
        XCTAssertEqual(mobile["id"] as? String, "mobile")
        XCTAssertEqual(mobile["children"] as? [String], ["b-old", newID], "the same edit id is still used")
        let storedMobile = try XCTUnwrap(server.cleartext(collection: "bookmarks", id: "mobile", keys: keys))
        XCTAssertEqual(storedMobile["children"] as? [String], ["b-old", newID])
    }

    /// A 401 before any POST renews the credentials without spending a POST
    /// attempt: the edit plans and posts exactly once.
    func testA401BeforeAnyPostRenewsWithoutSpendingThePostBudget() async throws {
        let server = MutableSyncServer()
        try seedBookmarkServer(server)
        server.unauthorizedRemaining = 1
        let client = makeClient(transport: server)
        var renewals = 0

        let result = try await BookmarksSyncService.add(
            client: client,
            url: "https://example.com/",
            title: "Example",
            renewal: { _ in
                renewals += 1
                return client
            }
        )

        XCTAssertEqual(result, .saved)
        XCTAssertEqual(renewals, 1)
        XCTAssertEqual(server.requests.filter { $0.method == "POST" }.count, 1)
        let storedMobile = try XCTUnwrap(server.cleartext(collection: "bookmarks", id: "mobile", keys: keys))
        XCTAssertEqual((storedMobile["children"] as? [String])?.first, "b-old")
        XCTAssertEqual((storedMobile["children"] as? [String])?.count, 2, "the new bookmark is listed once")
    }

    /// The delete keeps its accepted-tombstone evidence across a renewal: the
    /// retry repairs the parent, it does not tombstone the target again.
    func testDeleteRecoveryKeepsTheTombstoneEvidenceAfterACredentialRenewal() async throws {
        let server = MutableSyncServer()
        try seedBookmarkServer(server, children: ["b1"], bookmarkID: "b1", url: "https://one.example/")
        server.forcedFailed = ["mobile": "invalid"]
        var posts = 0
        server.beforeWrite = { request in
            guard request.method == "POST" else { return }
            posts += 1
            if posts == 1 {
                server.unauthorizedRemaining = 1
            } else {
                server.forcedFailed = [:]
            }
        }
        let client = makeClient(transport: server)
        var renewals = 0

        try await BookmarksSyncService.delete(
            client: client,
            id: "b1",
            renewal: { _ in
                renewals += 1
                return client
            }
        )

        XCTAssertEqual(renewals, 1)
        let postRequests = server.requests.filter { $0.method == "POST" }
        XCTAssertEqual(postRequests.count, 2)
        let retry = try postRecords(postRequests[1])
        XCTAssertEqual(retry.count, 1, "the tombstone is not re-sent")
        let folder = try XCTUnwrap(try decrypt(retry[0]))
        XCTAssertEqual(folder["id"] as? String, "mobile")
        XCTAssertEqual(folder["children"] as? [String], [])
    }

    /// A blocking server whose collection read is one in-memory collection,
    /// with the `meta/global` gate a bookmark write needs.
    private func seedBookmarkServer(
        _ server: MutableSyncServer,
        children: [String] = ["b-old"],
        bookmarkID: String? = nil,
        url: String = "https://old.example/"
    ) throws {
        try server.seedRawCleartext(
            collection: "bookmarks",
            id: "mobile",
            cleartext: [
                "id": "mobile",
                "type": "folder",
                "parentid": "places",
                "parentName": "",
                "title": "mobile",
                "children": children,
                "dateAdded": 30,
            ],
            keys: keys
        )
        if let bookmarkID {
            try server.seedRawCleartext(
                collection: "bookmarks",
                id: bookmarkID,
                cleartext: [
                    "id": bookmarkID,
                    "type": "bookmark",
                    "parentid": "mobile",
                    "parentName": "mobile",
                    "title": "One",
                    "bmkUri": url,
                    "dateAdded": 40,
                ],
                keys: keys
            )
        } else {
            try server.seedRawCleartext(
                collection: "bookmarks",
                id: "b-old",
                cleartext: [
                    "id": "b-old",
                    "type": "bookmark",
                    "parentid": "mobile",
                    "parentName": "mobile",
                    "title": "Old",
                    "bmkUri": url,
                    "dateAdded": 40,
                ],
                keys: keys
            )
        }
        let meta: [String: Any] = [
            "storageVersion": 5,
            "engines": ["spaces": ["version": 3], "bookmarks": ["version": 2]],
        ]
        server.setRecord(
            collection: "meta",
            id: "global",
            payload: try XCTUnwrap(String(data: JSONSerialization.data(withJSONObject: meta), encoding: .utf8))
        )
    }

    private func makeClient(transport: SyncHTTPTransport) -> SyncClient {
        SyncClient(
            creds: TokenServerCreds(
                uid: "uid-1",
                apiEndpoint: "https://sync.example.com/1.0/sync/1.5",
                hawkID: "hawk-id",
                hawkKey: Data("hawk-key".utf8),
                expiresAt: Date(timeIntervalSince1970: 4_000_000_000)
            ),
            defaultKeys: keys,
            collectionKeys: [:],
            transport: transport
        )
    }
}

/// The strict planning read (SPEC §7.6 rule 2): a write is never planned from
/// a malformed page, a missing payload or a decrypted value that is not an
/// object — while a payload that decrypts to `{}` is a *valid* object the
/// decoder drops, not corruption.
final class ZenBookmarksStrictPlanningTests: XCTestCase {
    private let keys = SyncCrypto.KeyBundle(
        encryptionKey: Data(repeating: 0x11, count: 32),
        hmacKey: Data(repeating: 0x22, count: 32)
    )

    func testAZeroByteSuccessfulPageNeverPlansAWrite() async throws {
        let transport = FakeSyncTransport()
        transport.stubs = [.init(status: 200, body: Data())]
        try await assertWriteRefused(transport: transport) { error in
            guard case .network = error else { return XCTFail("expected .network, got \(error)") }
        }
    }

    func testAPageHoldingANonObjectNeverPlansAWrite() async throws {
        let transport = FakeSyncTransport()
        transport.stubs = [.init(status: 200, body: Data("[null]".utf8))]
        try await assertWriteRefused(transport: transport) { error in
            guard case .network = error else { return XCTFail("expected .network, got \(error)") }
        }
    }

    func testARecordWithoutAPayloadNeverPlansAWrite() async throws {
        let transport = FakeSyncTransport()
        transport.stubs = [.init(status: 200, body: Data("[{\"id\":\"x\"}]".utf8))]
        try await assertWriteRefused(transport: transport) { error in
            guard case .incompleteRead = error else { return XCTFail("expected .incompleteRead, got \(error)") }
        }
    }

    func testAPayloadThatIsNotAnObjectNeverPlansAWrite() async throws {
        let payload = try SyncCrypto.encryptBSO(plaintext: Data("[1,2]".utf8), keys: keys)
        let transport = FakeSyncTransport()
        transport.stubs = [
            .init(status: 200, body: try JSONSerialization.data(withJSONObject: [["id": "x", "payload": payload]])),
        ]
        try await assertWriteRefused(transport: transport) { error in
            guard case .incompleteRead = error else { return XCTFail("expected .incompleteRead, got \(error)") }
        }
    }

    /// A decrypted `{}` is a valid object: the decoder drops it for its
    /// missing id and the write proceeds from the other records.
    func testAPayloadThatDecryptsToTheEmptyObjectDoesNotAbortTheWrite() async throws {
        let server = MutableSyncServer()
        try server.seedRawCleartext(
            collection: "bookmarks",
            id: "mobile",
            cleartext: [
                "id": "mobile",
                "type": "folder",
                "parentid": "places",
                "parentName": "",
                "title": "mobile",
                "children": [] as [String],
                "dateAdded": 30,
            ],
            keys: keys
        )
        // A record whose cleartext is `{}`: a valid object with no id.
        try server.seedRawCleartext(collection: "bookmarks", id: "ghost", cleartext: [:], keys: keys)
        let meta: [String: Any] = [
            "storageVersion": 5,
            "engines": ["spaces": ["version": 3], "bookmarks": ["version": 2]],
        ]
        server.setRecord(
            collection: "meta",
            id: "global",
            payload: try XCTUnwrap(String(data: JSONSerialization.data(withJSONObject: meta), encoding: .utf8))
        )
        let client = SyncClient(
            creds: TokenServerCreds(
                uid: "uid-1",
                apiEndpoint: "https://sync.example.com/1.0/sync/1.5",
                hawkID: "hawk-id",
                hawkKey: Data("hawk-key".utf8),
                expiresAt: Date(timeIntervalSince1970: 4_000_000_000)
            ),
            defaultKeys: keys,
            collectionKeys: [:],
            transport: server
        )

        let result = try await BookmarksSyncService.add(
            client: client,
            url: "https://example.com/",
            title: "Example"
        )

        XCTAssertEqual(result, .saved)
        let posts = server.requests.filter { $0.method == "POST" }
        XCTAssertEqual(posts.count, 1)
        let body = try XCTUnwrap(posts[0].body)
        let records = try XCTUnwrap(JSONSerialization.jsonObject(with: body) as? [[String: Any]])
        XCTAssertEqual(records.count, 2, "the dropped empty object does not become a POST record")
        let storedMobile = try XCTUnwrap(server.cleartext(collection: "bookmarks", id: "mobile", keys: keys))
        XCTAssertEqual((storedMobile["children"] as? [String])?.count, 1)
    }

    /// Runs one add against `transport` and asserts it threw without a POST.
    private func assertWriteRefused(
        transport: SyncHTTPTransport,
        _ check: (SyncError) -> Void
    ) async throws {
        let client = SyncClient(
            creds: TokenServerCreds(
                uid: "uid-1",
                apiEndpoint: "https://sync.example.com/1.0/sync/1.5",
                hawkID: "hawk-id",
                hawkKey: Data("hawk-key".utf8),
                expiresAt: Date(timeIntervalSince1970: 4_000_000_000)
            ),
            defaultKeys: keys,
            collectionKeys: [:],
            transport: transport
        )
        do {
            _ = try await BookmarksSyncService.add(
                client: client,
                url: "https://example.com/",
                title: "Example"
            )
            XCTFail("a malformed planning read must refuse the write")
        } catch let error as SyncError {
            check(error)
        } catch {
            XCTFail("expected a SyncError, got \(error)")
        }
        if let transport = transport as? FakeSyncTransport {
            XCTAssertTrue(
                transport.requests.allSatisfy { $0.method == "GET" },
                "no request may follow a malformed planning page"
            )
        }
    }
}

/// Cache publication against sign-out (the privacy half of SPEC §7.6): a tree
/// read for the departing account must never be cached for the next one, and
/// the in-memory overrides a write leaves behind belong to that account too.
final class BookmarkCachePublicationTests: XCTestCase {
    private let keys = SyncCrypto.KeyBundle(
        encryptionKey: Data(repeating: 0x33, count: 32),
        hmacKey: Data(repeating: 0x44, count: 32)
    )
    private var previousSecureStore: AccountSecureStore!
    private var previousFileStore: AccountFileStore!
    private var previousZenEnabled: Any?
    private var previousCustomEnabled: Any?
    private var cacheDirectory: URL!

    override func setUp() {
        super.setUp()
        previousSecureStore = AccountStore.secureStore
        previousFileStore = AccountStore.fileStore
        AccountStore.secureStore = ZenBookmarkTestSecureStore()
        AccountStore.fileStore = ZenBookmarkTestFileStore()
        AccountStore.clear()
        cacheDirectory = FileManager.default.temporaryDirectory
            .appendingPathComponent("BookmarkCacheTests-\(UUID().uuidString)", isDirectory: true)
        BookmarksSyncService.cacheURLOverride = cacheDirectory.appendingPathComponent("cache.json")
        BookmarksSyncService.clearCache()
        previousZenEnabled = AppGroup.defaults.object(forKey: BookmarksSaving.zenEnabledKey)
        // These tests assert Zen's own state through `isBookmarked`, which
        // also answers for Custom: a Custom copy of the same address (left in
        // the shared App Group by the app) would decide the answer instead.
        // Custom is off for the suite and its stored preference restored after.
        previousCustomEnabled = AppGroup.defaults.object(forKey: BookmarksSaving.customEnabledKey)
        AppGroup.defaults.set(false, forKey: BookmarksSaving.customEnabledKey)
        BookmarksSaving.forgetPendingZenWrites()
        BookmarksSaving.refreshTreeOverride = nil
    }

    override func tearDown() {
        BookmarksSyncService.beforePublishHook = nil
        BookmarksSaving.refreshTreeOverride = nil
        BookmarksSaving.forgetPendingZenWrites()
        AccountStore.clear()
        BookmarksSyncService.clearCache()
        BookmarksSyncService.cacheURLOverride = nil
        if let previousZenEnabled {
            AppGroup.defaults.set(previousZenEnabled, forKey: BookmarksSaving.zenEnabledKey)
        } else {
            AppGroup.defaults.removeObject(forKey: BookmarksSaving.zenEnabledKey)
        }
        if let previousCustomEnabled {
            AppGroup.defaults.set(previousCustomEnabled, forKey: BookmarksSaving.customEnabledKey)
        } else {
            AppGroup.defaults.removeObject(forKey: BookmarksSaving.customEnabledKey)
        }
        AccountStore.secureStore = previousSecureStore
        AccountStore.fileStore = previousFileStore
        if let cacheDirectory { try? FileManager.default.removeItem(at: cacheDirectory) }
        super.tearDown()
    }

    /// A fetch that is still running when the user signs out must not publish
    /// its tree: `endAccount` cleared the cache, and the next account must not
    /// read the departed account's titles and URLs from disk.
    func testASignOutDuringPublicationDoesNotCacheTheDepartingTree() async throws {
        let server = MutableSyncServer()
        try seedTree(on: server)
        let client = makeClient(transport: server)
        let generation = AccountStore.currentGeneration
        // A reference type, so the `@Sendable` hook can set it.
        final class Flag: @unchecked Sendable { var raised = false }
        let reachedPublication = Flag()
        BookmarksSyncService.beforePublishHook = {
            // Exactly what sign-out does to the cache, between the in-flight
            // read and its commit.
            AccountStore.clear()
            BookmarksSyncService.clearCache()
            reachedPublication.raised = true
        }

        let tree = try await BookmarksSyncService.fetchTree(client: client, generation: generation)

        XCTAssertTrue(reachedPublication.raised, "the fetch must reach its publication point")
        XCTAssertEqual(tree.first?.id, "mobile", "the read itself still finished")
        XCTAssertNil(
            BookmarksSyncService.cachedTree(),
            "the departed account's tree must not be cached for the next one"
        )
    }

    /// The control: the same fetch with no sign-out publishes normally.
    func testAFetchPublishesWhileItsSignInIsCurrent() async throws {
        let server = MutableSyncServer()
        try seedTree(on: server)
        let client = makeClient(transport: server)
        let generation = AccountStore.currentGeneration

        _ = try await BookmarksSyncService.fetchTree(client: client, generation: generation)

        XCTAssertEqual(BookmarksSyncService.cachedTree()?.first?.id, "mobile")
    }

    /// An older read that finishes after a newer one must not put its stale
    /// tree back: the cache keeps the newest read's answer (SPEC §7.6 "Local
    /// snapshot cache").
    func testAnOlderReadDoesNotOverwriteANewerReadsCache() async throws {
        let server = MutableSyncServer()
        try seedTree(on: server)
        let olderClient = makeClient(transport: server)
        let newerClient = makeClient(transport: server)
        let generation = AccountStore.currentGeneration

        final class Gate: @unchecked Sendable {
            private let lock = NSLock()
            private let release = DispatchSemaphore(value: 0)
            private var parked = false

            /// Parks the first caller, and only the first, until `open()`.
            func parkIfFirst() {
                lock.lock()
                let first = !parked
                parked = first
                lock.unlock()
                if first { release.wait() }
            }

            /// Lock-protected: the hook writes it, the test task reads it.
            var hasParked: Bool {
                lock.lock()
                defer { lock.unlock() }
                return parked
            }

            func open() { release.signal() }
        }
        let gate = Gate()
        BookmarksSyncService.beforePublishHook = {
            // Only the first publication parks: it is the older read.
            gate.parkIfFirst()
        }
        let older = Task {
            try await BookmarksSyncService.fetchTree(client: olderClient, generation: generation)
        }
        while !gate.hasParked {
            try await Task.sleep(for: .milliseconds(10))
        }

        // Another device renamed the bookmark; a newer read caches that.
        try server.seedRawCleartext(
            collection: "bookmarks",
            id: "b-1",
            cleartext: [
                "id": "b-1",
                "type": "bookmark",
                "parentid": "mobile",
                "parentName": "mobile",
                "title": "Two",
                "bmkUri": "https://one.example/",
                "dateAdded": 40,
            ],
            keys: keys
        )
        _ = try await BookmarksSyncService.fetchTree(client: newerClient, generation: generation)
        XCTAssertEqual(BookmarksSyncService.cachedTree()?.first?.children.first?.title, "Two")

        gate.open()
        _ = try await older.value
        XCTAssertEqual(
            BookmarksSyncService.cachedTree()?.first?.children.first?.title,
            "Two",
            "the older read's tree must not replace the newer one"
        )
    }

    /// Publication is ordered by the collection version the read observed, not
    /// by which request started first. A read that restarted its pagination
    /// after a 412 keeps its read id but returns a newer state, so a read that
    /// merely started later must not discard it. A genuinely older snapshot
    /// that finishes late still loses (SPEC §7.6 "Local snapshot cache").
    func testANewerCollectionVersionOutranksAnEarlierReadID() {
        let generation = AccountStore.currentGeneration

        BookmarksSyncService.publish(
            cachedTree(title: "Second"), generation: generation, readID: 2, version: "100.00"
        )
        // The read that started first (id 1) restarted and now holds state 200.
        BookmarksSyncService.publish(
            cachedTree(title: "Restarted"), generation: generation, readID: 1, version: "200.00"
        )
        XCTAssertEqual(
            BookmarksSyncService.cachedTree()?.first?.children.first?.title,
            "Restarted",
            "a newer observed version must publish despite its earlier read id"
        )

        BookmarksSyncService.publish(
            cachedTree(title: "Stale"), generation: generation, readID: 3, version: "150.00"
        )
        XCTAssertEqual(
            BookmarksSyncService.cachedTree()?.first?.children.first?.title,
            "Restarted",
            "a genuinely older snapshot must not replace a newer one"
        )
    }

    /// An absent collection (HTTP 404) reports the timestamp sentinel "0". It
    /// is no version: a later read that finds every bookmark deleted must still
    /// replace a cache stored at a real version.
    func testTheMissingTimestampSentinelDoesNotRankAsVersionZero() {
        let generation = AccountStore.currentGeneration
        BookmarksSyncService.publish(
            cachedTree(title: "Before"), generation: generation, readID: 1, version: "100.00"
        )
        BookmarksSyncService.publish([], generation: generation, readID: 2, version: "0")
        XCTAssertEqual(BookmarksSyncService.cachedTree(), [], "the empty collection must replace the cache")
        XCTAssertNil(BookmarksSyncService.cacheVersion("0"))
        XCTAssertNil(BookmarksSyncService.cacheVersion(nil))
        XCTAssertEqual(BookmarksSyncService.cacheVersion("100.50"), 100.5)
    }

    /// The watermark advances only after the snapshot is really stored: a read
    /// whose cache write fails must not block an older read that succeeds
    /// afterwards, or a recovered disk leaves the cache stale or absent.
    func testAFailedCacheWriteDoesNotBlockAnOlderRead() throws {
        let generation = AccountStore.currentGeneration
        // A cache path that cannot be replaced: a non-empty directory.
        let blocked = cacheDirectory.appendingPathComponent("blocked.json")
        try FileManager.default.createDirectory(at: blocked, withIntermediateDirectories: true)
        try Data("x".utf8).write(to: blocked.appendingPathComponent("keep"))
        BookmarksSyncService.cacheURLOverride = blocked

        BookmarksSyncService.publish(
            cachedTree(title: "Lost"), generation: generation, readID: 10, version: "100.00"
        )
        XCTAssertNil(BookmarksSyncService.cachedTree(), "a failed write stores nothing")

        // The same publication path, now writable, from an older read.
        BookmarksSyncService.cacheURLOverride = cacheDirectory.appendingPathComponent("cache.json")
        BookmarksSyncService.publish(
            cachedTree(title: "Recovered"), generation: generation, readID: 9, version: "100.00"
        )

        XCTAssertEqual(
            BookmarksSyncService.cachedTree()?.first?.children.first?.title,
            "Recovered",
            "a failed write must not watermark an older read out"
        )
    }

    /// A tree cached before the `isAppended`/`isSynthetic` markers existed is
    /// migrated, not discarded (SPEC §8: each platform still migrates its own
    /// old caches), so an upgrade keeps the snapshot the list and the demo
    /// edits read. A migrated snapshot cannot say which `unfiled` children are
    /// appended orphans, so they are all marked appended and the root synthetic
    /// — it is never offered as a destination. The first fetch restores the
    /// exact markers.
    func testAnOlderCacheIsMigratedInsteadOfDiscarded() throws {
        let oldTree: [String: Any] = [
            "version": 1,
            "tree": [
                [
                    "id": "unfiled",
                    "kind": "folder",
                    "title": "Other Bookmarks",
                    "children": [
                        [
                            "id": "b-listed",
                            "kind": "bookmark",
                            "title": "Listed",
                            "url": "https://listed.example/",
                            "children": [],
                        ],
                    ],
                    "isRoot": true,
                ],
            ],
        ]
        let data = try JSONSerialization.data(withJSONObject: oldTree)
        try FileManager.default.createDirectory(
            at: BookmarksSyncService.cacheURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try data.write(to: BookmarksSyncService.cacheURL)

        let tree = try XCTUnwrap(BookmarksSyncService.cachedTree(), "an old cache must still read")
        XCTAssertEqual(tree.first?.id, "unfiled")
        XCTAssertEqual(tree.first?.children.first?.title, "Listed", "the snapshot is kept, not discarded")
        XCTAssertEqual(tree.first?.children.first?.isAppended, true, "a migrated child may be an orphan")
        XCTAssertEqual(tree.first?.isSynthetic, true, "a migrated root is not a destination")
    }

    /// A version-2 cache has the appended markers but no synthetic one: the
    /// markers survive and a root with an ordinary child stays writable.
    func testACacheWithAppendedMarkersKeepsThemWhenMigrated() throws {
        let oldTree: [String: Any] = [
            "version": 2,
            "tree": [
                [
                    "id": "unfiled",
                    "kind": "folder",
                    "title": "Other Bookmarks",
                    "isRoot": true,
                    "children": [
                        [
                            "id": "b-listed",
                            "kind": "bookmark",
                            "title": "Listed",
                            "url": "https://listed.example/",
                            "children": [],
                            "isAppended": false,
                        ],
                        [
                            "id": "b-orphan",
                            "kind": "bookmark",
                            "title": "Orphan",
                            "url": "https://orphan.example/",
                            "children": [],
                            "isAppended": true,
                        ],
                    ],
                ],
            ],
        ]
        let data = try JSONSerialization.data(withJSONObject: oldTree)
        try FileManager.default.createDirectory(
            at: BookmarksSyncService.cacheURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try data.write(to: BookmarksSyncService.cacheURL)

        let tree = try XCTUnwrap(BookmarksSyncService.cachedTree())
        XCTAssertEqual(tree.first?.children.map(\.isAppended), [false, true])
        XCTAssertEqual(
            tree.first?.isSynthetic,
            false,
            "a root that has an ordinary child exists in the collection"
        )
    }

    /// A save's refresh that fails after a sign-out must not record the
    /// address: the next sign-in would otherwise see it as bookmarked.
    func testASaveRefreshThatFailsAfterSignOutRecordsNothing() async throws {
        try signIn()
        useZenSource()
        XCTAssertTrue(AccountStore.isSignedIn)

        BookmarksSaving.refreshTreeOverride = {
            AccountStore.clear()
            throw URLError(.notConnectedToInternet)
        }
        await BookmarksSaving.refreshZenCache(pending: .saved("https://saved.example/"))

        // The next account signs in: nothing of the departed one remains.
        try signIn()
        XCTAssertFalse(
            BookmarksSaving.isBookmarked(url: "https://saved.example/"),
            "a failed refresh after sign-out must not mark the address for the next account"
        )
    }

    /// A failed refresh for the same sign-in keeps the save marked, so the
    /// Save tile does not contradict the confirmation it just showed.
    func testAFailedRefreshKeepsTheSaveMarkedForTheSameSignIn() async throws {
        try signIn()
        useZenSource()
        BookmarksSaving.refreshTreeOverride = { throw URLError(.notConnectedToInternet) }

        await BookmarksSaving.refreshZenCache(pending: .saved("https://saved.example/"))

        XCTAssertTrue(BookmarksSaving.isBookmarked(url: "https://saved.example/"))
    }

    /// A removal whose refresh fails keeps the page removed even though the
    /// stale cache still lists it (§7.6 rule 6's "not removed" for `changed`
    /// is the other half: that one never touches the cache).
    func testARemovalWhoseRefreshFailsStaysRemoved() async throws {
        try signIn()
        useZenSource()
        BookmarksSyncService.cache(bookmarkTree(url: "https://gone.example/"))
        XCTAssertTrue(BookmarksSaving.isBookmarked(url: "https://gone.example/"))

        BookmarksSaving.refreshTreeOverride = { throw URLError(.notConnectedToInternet) }
        await BookmarksSaving.refreshZenCache(pending: .removed("https://gone.example/"))

        XCTAssertFalse(
            BookmarksSaving.isBookmarked(url: "https://gone.example/"),
            "the cache must not resurrect a page whose removal landed"
        )
    }

    /// A successful refresh reconciles the overrides: they stop overriding.
    func testASuccessfulRefreshForgetsThePendingRemoval() async throws {
        try signIn()
        useZenSource()
        let url = "https://gone.example/"
        BookmarksSyncService.cache(bookmarkTree(url: url))
        BookmarksSaving.refreshTreeOverride = { throw URLError(.notConnectedToInternet) }
        await BookmarksSaving.refreshZenCache(pending: .removed(url))
        XCTAssertFalse(BookmarksSaving.isBookmarked(url: url))

        BookmarksSaving.refreshTreeOverride = { [] }
        await BookmarksSaving.refreshZenCache(pending: nil)
        // A later read still holding the page is authoritative again.
        BookmarksSyncService.cache(bookmarkTree(url: url))
        XCTAssertTrue(BookmarksSaving.isBookmarked(url: url))
    }

    // MARK: - Helpers

    private func signIn() throws {
        try AccountStore.save(
            AccountSnapshot(
                email: "a@b.c",
                uid: "uid-1",
                sessionTokenHex: String(repeating: "01", count: 32),
                kBHex: String(repeating: "ab", count: 32)
            )
        )
    }

    private func useZenSource() {
        AppGroup.defaults.set(true, forKey: BookmarksSaving.zenEnabledKey)
    }

    private func bookmarkTree(url: String) -> [BookmarkNode] {
        [BookmarkNode(
            id: "mobile",
            kind: .folder,
            title: "Mobile Bookmarks",
            children: [BookmarkNode(id: "b-1", kind: .bookmark, title: "Gone", url: url)],
            isRoot: true
        )]
    }

    /// One mobile root whose only bookmark carries [title]: a tree a test can
    /// tell apart from another publication's.
    private func cachedTree(title: String) -> [BookmarkNode] {
        [BookmarkNode(
            id: "mobile",
            kind: .folder,
            title: "Mobile Bookmarks",
            children: [BookmarkNode(id: "b-1", kind: .bookmark, title: title, url: "https://one.example/")],
            isRoot: true
        )]
    }

    private func seedTree(on server: MutableSyncServer) throws {
        try server.seedRawCleartext(
            collection: "bookmarks",
            id: "mobile",
            cleartext: [
                "id": "mobile",
                "type": "folder",
                "parentid": "places",
                "parentName": "",
                "title": "mobile",
                "children": ["b-1"] as [String],
                "dateAdded": 30,
            ],
            keys: keys
        )
        try server.seedRawCleartext(
            collection: "bookmarks",
            id: "b-1",
            cleartext: [
                "id": "b-1",
                "type": "bookmark",
                "parentid": "mobile",
                "parentName": "mobile",
                "title": "One",
                "bmkUri": "https://one.example/",
                "dateAdded": 40,
            ],
            keys: keys
        )
    }

    private func makeClient(transport: SyncHTTPTransport) -> SyncClient {
        SyncClient(
            creds: TokenServerCreds(
                uid: "uid-1",
                apiEndpoint: "https://sync.example.com/1.0/sync/1.5",
                hawkID: "hawk-id",
                hawkKey: Data("hawk-key".utf8),
                expiresAt: Date(timeIntervalSince1970: 4_000_000_000)
            ),
            defaultKeys: keys,
            collectionKeys: [:],
            transport: transport
        )
    }
}

/// In-memory Keychain stand-in for the bookmark sync suite.
private final class ZenBookmarkTestSecureStore: AccountSecureStore {    private var stored: Data?
    var lastReadWasTransientFailure = false

    func read() -> Data? { stored }
    func write(_ data: Data) -> Bool {
        stored = data
        return true
    }
    func delete() { stored = nil }
}

/// In-memory plaintext store stand-in: the suite never touches the App Group.
private final class ZenBookmarkTestFileStore: AccountFileStore {
    private var files: [URL: Data] = [:]

    func read(_ url: URL) -> Data? { files[url] }
    func write(_ data: Data, to url: URL) throws { files[url] = data }
    func remove(_ url: URL) { files[url] = nil }
    func exists(_ url: URL) -> Bool { files[url] != nil }
}

/// Destination pickers never offer the display-only synthetic `unfiled` root
/// (SPEC §7.6 tree rule 3): no kept record backs it, so the planner could only
/// refuse the write. Its children are real records and stay offered.
final class BookmarkDestinationFolderTests: XCTestCase {
    func testASyntheticUnfiledRootIsNotADestination() {
        let tree = [
            BookmarkNode(id: "mobile", kind: .folder, title: "Mobile Bookmarks", isRoot: true),
            BookmarkNode(
                id: "menu",
                kind: .folder,
                title: "Menu",
                children: [BookmarkNode(id: "f-work", kind: .folder, title: "Work")],
                isRoot: true
            ),
            BookmarkNode(
                id: "unfiled",
                kind: .folder,
                title: "Other Bookmarks",
                children: [BookmarkNode(
                    id: "f-orphan",
                    kind: .folder,
                    title: "Orphan Folder",
                    isAppended: true
                )],
                isRoot: true,
                isSynthetic: true
            ),
        ]

        let ids = BookmarkDestinationNames.folders(in: tree, source: .zen).map(\.id)

        XCTAssertEqual(ids, ["menu", "f-work", "f-orphan"])
        XCTAssertFalse(ids.contains("unfiled"), "the synthetic root is never a destination")
    }

    func testAKeptUnfiledRootIsADestination() {
        let tree = [
            BookmarkNode(id: "mobile", kind: .folder, title: "Mobile Bookmarks", isRoot: true),
            BookmarkNode(
                id: "unfiled",
                kind: .folder,
                title: "Other Bookmarks",
                children: [BookmarkNode(id: "b-1", kind: .bookmark, title: "One", url: "https://one.example/")],
                isRoot: true
            ),
        ]

        let ids = BookmarkDestinationNames.folders(in: tree, source: .zen).map(\.id)

        XCTAssertEqual(ids, ["unfiled"])
    }
}
