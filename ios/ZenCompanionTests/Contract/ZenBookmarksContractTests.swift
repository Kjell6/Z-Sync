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
            default: return "deleted"
            }
        case .alreadySaved: return "alreadySaved"
        case .nothingToDo: return "saved"
        case .readOnly: return "readOnly"
        case .notFound: return "notFound"
        case .mobileOccupied: return "mobileOccupied"
        case .invalidTarget: return "invalidTarget"
        case .changed: return "changed"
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
}

/// In-memory Keychain stand-in for the bookmark sync suite.
private final class ZenBookmarkTestSecureStore: AccountSecureStore {
    private var stored: Data?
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
