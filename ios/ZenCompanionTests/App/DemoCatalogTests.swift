import XCTest
@testable import ZenCompanion

final class DemoCatalogTests: XCTestCase {
    func testSnapshotCoversCoreSurfaces() {
        let snap = DemoCatalog.snapshot
        XCTAssertGreaterThanOrEqual(snap.spaces.count, 3)
        XCTAssertTrue(snap.spaces.contains { !$0.pinned.isEmpty })
        XCTAssertTrue(snap.spaces.contains { !$0.tabs.isEmpty })
        XCTAssertTrue(snap.spaces.contains { space in
            space.pinned.contains { item in
                if case .folder = item { return true }
                return false
            }
        })
        XCTAssertTrue(snap.spaces.contains { space in
            space.pinned.contains { item in
                if case .split = item { return true }
                return false
            }
        })
        XCTAssertEqual(snap.essentials.count, snap.spaces.count)
        XCTAssertTrue(snap.spaces.contains { space in
            space.pinned.contains { item in
                if case .folder(let folder) = item {
                    return !(folder.subfolders ?? []).isEmpty
                }
                return false
            }
        })
    }

    func testActivityHasHistory() {
        XCTAssertFalse(DemoCatalog.activity.history.isEmpty)
    }

    func testBookmarksCoverToolbarMobileAndANestedFolder() {
        let tree = DemoCatalog.bookmarks
        let toolbar = tree.first { $0.id == "toolbar" }
        XCTAssertNotNil(toolbar)
        XCTAssertEqual(toolbar?.kind, BookmarkNode.Kind.folder)
        XCTAssertTrue(toolbar?.isRoot == true)
        XCTAssertEqual(toolbar?.children.filter { $0.kind == .bookmark }.count, 3)
        XCTAssertTrue(toolbar?.children.contains { $0.kind == .folder && !$0.children.isEmpty } == true)

        let mobile = tree.first { $0.id == "mobile" }
        XCTAssertEqual(mobile?.children.filter { $0.kind == .bookmark }.count, 2)
        XCTAssertTrue(tree.allSatisfy { $0.isRoot })
    }

    /// Demo mode serves the same tree with in-memory mutations: add, duplicate,
    /// rename and delete, without touching the network. The cache is the
    /// suite's own file, seeded with the sample tree: the test must not read
    /// or write the installed app's App Group cache.
    func testDemoBookmarksMutateInMemory() async throws {
        let cacheDirectory = FileManager.default.temporaryDirectory
            .appendingPathComponent("DemoCatalogTests-\(UUID().uuidString)", isDirectory: true)
        BookmarksSyncService.cacheURLOverride = cacheDirectory.appendingPathComponent("cache.json")
        BookmarksSyncService.resetDemoTree()
        BookmarksSyncService.cache(DemoCatalog.bookmarks)
        AccountStore.secureStore = DemoBookmarkSecureStore()
        AccountStore.clear()
        defer {
            AccountStore.clear()
            AccountStore.secureStore = KeychainSecureStore()
            BookmarksSyncService.resetDemoTree()
            BookmarksSyncService.clearCache()
            BookmarksSyncService.cacheURLOverride = nil
            try? FileManager.default.removeItem(at: cacheDirectory)
        }
        try AccountStore.save(DemoCatalog.account)
        XCTAssertTrue(AccountStore.isDemo)

        let saved = try await BookmarksSyncService.add(url: "https://demo.example/page", title: "Demo Page")
        XCTAssertEqual(saved, .saved)
        let again = try await BookmarksSyncService.add(url: "https://demo.example/page", title: "Demo Page")
        XCTAssertEqual(again, .alreadySaved)

        var tree = try await BookmarksSyncService.fetchTree()
        let mobile = try XCTUnwrap(tree.first { $0.id == "mobile" })
        let added = try XCTUnwrap(mobile.children.first { $0.url == "https://demo.example/page" })
        XCTAssertEqual(added.title, "Demo Page")
        XCTAssertEqual(added.id.count, 12)

        try await BookmarksSyncService.rename(id: added.id, title: "Renamed")
        tree = try await BookmarksSyncService.fetchTree()
        XCTAssertEqual(findNode(added.id, in: tree)?.title, "Renamed")

        try await BookmarksSyncService.delete(id: added.id)
        tree = try await BookmarksSyncService.fetchTree()
        XCTAssertNil(findNode(added.id, in: tree))
    }

    private func findNode(_ id: String, in nodes: [BookmarkNode]) -> BookmarkNode? {
        for node in nodes {
            if node.id == id { return node }
            if let found = findNode(id, in: node.children) { return found }
        }
        return nil
    }

    func testLegacyAccountDecodesWithoutDemoFlag() throws {
        let json = """
        {"email":"a@b.c","uid":"u","sessionTokenHex":"aa","kBHex":"bb"}
        """.data(using: .utf8)!
        let snap = try JSONDecoder().decode(AccountSnapshot.self, from: json)
        XCTAssertFalse(snap.isDemo)
        XCTAssertEqual(snap.email, "a@b.c")
    }

    func testDemoAccountRoundTrips() throws {
        let data = try JSONEncoder().encode(DemoCatalog.account)
        let snap = try JSONDecoder().decode(AccountSnapshot.self, from: data)
        XCTAssertTrue(snap.isDemo)
        XCTAssertEqual(snap.uid, "demo")
    }
}

final class FxASocialAuthTests: XCTestCase {
    func testBlocksAppleAndGoogleAuthHosts() {
        XCTAssertTrue(FxASocialAuth.shouldBlock(URL(string: "https://appleid.apple.com/auth/authorize")!))
        XCTAssertTrue(FxASocialAuth.shouldBlock(URL(string: "https://accounts.google.com/o/oauth2/v2/auth")!))
    }

    func testAllowsMozillaAccounts() {
        XCTAssertFalse(FxASocialAuth.shouldBlock(URL(string: "https://accounts.firefox.com/?service=sync")!))
        XCTAssertFalse(FxASocialAuth.shouldBlock(URL(string: "https://api.accounts.firefox.com/v1/account/status")!))
    }
}

/// In-memory keychain stand-in so the demo bookmark test never touches the
/// real Keychain (a demo account must not leak into other suites).
private final class DemoBookmarkSecureStore: AccountSecureStore {
    var stored: Data?
    var lastReadWasTransientFailure = false

    func read() -> Data? { stored }
    func write(_ data: Data) -> Bool {
        stored = data
        return true
    }
    func delete() { stored = nil }
}
