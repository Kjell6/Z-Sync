import XCTest

@testable import ZenCompanion

/// The bookmarks page's model against the real local store, on a temporary
/// file: loading, folder navigation and the edits the page offers.
@MainActor
final class BookmarksModelTests: XCTestCase {
    private var directory: URL!
    private var store: ZenCompanion.LocalBookmarksStore!

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("BookmarksModelTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        store = ZenCompanion.LocalBookmarksStore(fileURL: directory.appendingPathComponent("bookmarks.json"))
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: directory)
    }

    private func makeModel(
        source: ZenCompanion.BookmarksSource = .local,
        zen: any ZenBookmarksProviding = StubZenBookmarks()
    ) -> BookmarksModel {
        BookmarksModel(store: store, source: { source }, zen: zen)
    }

    func testLoadShowsTheTopLevelInSavedOrder() async throws {
        try store.addFolder(title: "Reading", parentId: nil)
        try store.addBookmark(url: "https://a.example", title: "A")
        try store.addBookmark(url: "https://b.example", title: "B")
        let model = makeModel()

        await model.load()

        XCTAssertEqual(model.rows.map(\.title), ["Reading", "A", "B"])
        XCTAssertEqual(model.rows.map(\.kind), [.folder, .bookmark, .bookmark])
        XCTAssertNil(model.folderTitle)
        XCTAssertFalse(model.canGoBack)
        XCTAssertEqual(model.source, .local)
        XCTAssertEqual(model.sourceCaption, String(localized: "bookmarks.source_caption.local"))
    }

    func testEnteringAFolderShowsItsChildrenAndGoBackReturns() async throws {
        let folder = try store.addFolder(title: "Reading", parentId: nil)
        try store.addBookmark(url: "https://inside.example", title: "Inside", parentId: folder.id)
        try store.addBookmark(url: "https://outside.example", title: "Outside")
        let model = makeModel()
        await model.load()

        model.enter(model.rows[0])

        XCTAssertEqual(model.folderTitle, "Reading")
        XCTAssertTrue(model.canGoBack)
        XCTAssertEqual(model.rows.map(\.title), ["Inside"])

        model.goBack()

        XCTAssertNil(model.folderTitle)
        XCTAssertFalse(model.canGoBack)
        XCTAssertEqual(model.rows.map(\.title), ["Reading", "Outside"])
    }

    func testRenameWritesThroughToTheFile() async throws {
        let item = try store.addBookmark(url: "https://a.example", title: "A")
        let model = makeModel()
        await model.load()

        await model.rename(id: item.id, title: "Renamed")

        XCTAssertEqual(model.rows.first?.title, "Renamed")
        XCTAssertEqual(store.children(of: nil).first?.title, "Renamed")
    }

    func testDeletingAFolderTakesItsContents() async throws {
        let folder = try store.addFolder(title: "Gone", parentId: nil)
        try store.addBookmark(url: "https://inside.example", title: "Inside", parentId: folder.id)
        let model = makeModel()
        await model.load()

        await model.delete(id: folder.id)

        XCTAssertTrue(model.rows.isEmpty)
        XCTAssertTrue(store.children(of: nil).isEmpty)
        XCTAssertTrue(model.showsEmptyState)
    }

    func testMovingABookmarkIntoAFolder() async throws {
        let folder = try store.addFolder(title: "Reading", parentId: nil)
        let item = try store.addBookmark(url: "https://a.example", title: "A")
        let model = makeModel()
        await model.load()

        model.move(id: item.id, toParent: folder.id)

        XCTAssertEqual(model.rows.map(\.title), ["Reading"])
        XCTAssertEqual(store.children(of: folder.id).map(\.title), ["A"])
    }

    func testMoveDestinationsOfferTopLevelAndSkipTheMovedFolder() async throws {
        let outer = try store.addFolder(title: "Outer", parentId: nil)
        let inner = try store.addFolder(title: "Inner", parentId: outer.id)
        try store.addBookmark(url: "https://a.example", title: "A")
        let model = makeModel()
        await model.load()

        let forOuter = model.moveDestinations(for: outer.id)

        XCTAssertEqual(forOuter.first?.title, String(localized: "bookmarks.top_level"))
        XCTAssertFalse(forOuter.contains { $0.id == outer.id }, "a folder cannot move into itself")
        XCTAssertFalse(forOuter.contains { $0.id == inner.id }, "a folder cannot move into its own child")

        let forBookmark = model.moveDestinations(for: nil)
        XCTAssertTrue(forBookmark.contains { $0.id == outer.id })
        XCTAssertTrue(forBookmark.contains { $0.id == inner.id })
    }

    func testNewFolderLandsInsideTheOpenFolder() async throws {
        let folder = try store.addFolder(title: "Reading", parentId: nil)
        let model = makeModel()
        await model.load()
        model.enter(model.rows[0])

        model.newFolder(title: "  Later  ")

        XCTAssertEqual(model.rows.map(\.title), ["Later"])
        XCTAssertEqual(store.children(of: folder.id).map(\.title), ["Later"])
    }

    func testASecondProcessWritingShowsUpOnTheNextLoad() async throws {
        try store.addBookmark(url: "https://a.example", title: "A")
        let model = makeModel()
        await model.load()
        XCTAssertEqual(model.rows.count, 1)

        // The Share Extension is another process writing the same file.
        try ZenCompanion.LocalBookmarksStore(fileURL: directory.appendingPathComponent("bookmarks.json"))
            .addBookmark(url: "https://b.example", title: "B")
        await model.load()

        XCTAssertEqual(model.rows.map(\.title), ["A", "B"])
    }

    func testZenShowsTheCachedTreeWhenTheRefreshFails() async {
        let tree = [
            ZenCompanion.BookmarkNode(
                id: "mobile",
                kind: .folder,
                title: "Mobile Bookmarks",
                children: [
                    ZenCompanion.BookmarkNode(id: "b1", kind: .bookmark, title: "One", url: "https://one.example"),
                ],
                isRoot: true
            ),
        ]
        let zen = StubZenBookmarks(cached: tree, result: .failure(URLError(.notConnectedToInternet)))
        let model = makeModel(source: .zen, zen: zen)

        await model.load()

        XCTAssertEqual(model.rows.map(\.title), ["Mobile Bookmarks"])
        XCTAssertNotNil(model.error, "a failed refresh keeps the tree and says why")
        XCTAssertFalse(model.showsEmptyState)
        XCTAssertEqual(model.sourceCaption, String(localized: "bookmarks.source_caption.zen"))
    }

    /// Saving from the mini-browser must not fetch the whole Zen collection
    /// while the bookmarks page is not on screen; the fetch waits for it.
    func testAZenWriteWhileThePageIsClosedDoesNotReadTheCollection() async {
        let zen = CountingZenBookmarks(tree: [
            ZenCompanion.BookmarkNode(
                id: "mobile",
                kind: .folder,
                title: "Mobile Bookmarks",
                children: [],
                isRoot: true
            ),
        ])
        let model = makeModel(source: .zen, zen: zen)

        await model.bookmarksChanged()
        XCTAssertEqual(zen.fetches, 0, "a closed page only marks the tree stale")

        await model.setActive(true)
        XCTAssertEqual(zen.fetches, 1, "appearing is when the tree refreshes")

        await model.bookmarksChanged()
        XCTAssertEqual(zen.fetches, 2, "on screen, a write refreshes at once")
    }

    /// A folder renamed elsewhere updates the trail's title even though the
    /// trail's depth did not change.
    func testARenamedFolderUpdatesTheTrailTitle() async {
        let zen = RenameableZenBookmarks(tree: [
            ZenCompanion.BookmarkNode(
                id: "f1",
                kind: .folder,
                title: "Old Name",
                children: [
                    ZenCompanion.BookmarkNode(id: "b1", kind: .bookmark, title: "One", url: "https://one.example"),
                ]
            ),
        ])
        let model = makeModel(source: .zen, zen: zen)
        await model.load()
        model.enter(model.rows[0])
        XCTAssertEqual(model.folderTitle, "Old Name")

        zen.tree = [
            ZenCompanion.BookmarkNode(
                id: "f1",
                kind: .folder,
                title: "New Name",
                children: [
                    ZenCompanion.BookmarkNode(id: "b1", kind: .bookmark, title: "One", url: "https://one.example"),
                ]
            ),
        ]
        await model.refresh()

        XCTAssertEqual(model.folderTitle, "New Name")
        XCTAssertEqual(model.rows.map(\.title), ["One"])
    }

    /// A Zen rename that finishes after a sign-out switched the page to local
    /// must not refresh: the local page shows no Zen error, and the local
    /// trail is not trimmed against the Zen tree.
    func testAZenRenameThatFinishesAfterSignOutIsIgnored() async throws {
        let zen = SourceSwitchingZenBookmarks()
        var source = ZenCompanion.BookmarksSource.zen
        let model = BookmarksModel(store: store, source: { source }, zen: zen)
        try store.addFolder(title: "Local Folder", parentId: nil)
        zen.onWrite = {
            source = .local
            await model.load()
        }
        zen.writeError = ZenCompanion.BookmarksSyncError.notFound
        await model.load()
        XCTAssertEqual(model.source, .zen)

        await model.rename(id: "b1", title: "Renamed")

        XCTAssertEqual(model.source, .local)
        XCTAssertNil(model.error, "a Zen write finishing after sign-out must not show its error here")
        XCTAssertEqual(model.rows.map(\.title), ["Local Folder"])
    }

    /// The same for a delete that succeeds: it must not refresh (and so must
    /// not trim the folder the reader has opened in the local source).
    func testAZenDeleteThatFinishesAfterSignOutDoesNotTrimTheLocalTrail() async throws {
        let zen = SourceSwitchingZenBookmarks()
        var source = ZenCompanion.BookmarksSource.zen
        let model = BookmarksModel(store: store, source: { source }, zen: zen)
        try store.addFolder(title: "Local Folder", parentId: nil)
        zen.onWrite = {
            source = .local
            await model.load()
            if let folder = model.rows.first { model.enter(folder) }
        }
        await model.load()
        model.enter(model.rows[0])
        XCTAssertEqual(model.folderTitle, "Mobile Bookmarks")

        await model.delete(id: "b1")

        XCTAssertEqual(model.source, .local)
        XCTAssertEqual(model.folderTitle, "Local Folder", "the local folder stays open")
        XCTAssertNil(model.error)
    }
}

/// A Zen stub that runs a side effect while a write is in flight, so a test
/// can sign out (and switch the page to local) before it completes.
private final class SourceSwitchingZenBookmarks: ZenCompanion.ZenBookmarksProviding {
    var onWrite: (@MainActor () async -> Void)?
    var writeError: Error?

    func cachedTree() -> [ZenCompanion.BookmarkNode]? {
        [ZenCompanion.BookmarkNode(
            id: "mobile",
            kind: .folder,
            title: "Mobile Bookmarks",
            children: [],
            isRoot: true
        )]
    }

    func fetchTree() async throws -> [ZenCompanion.BookmarkNode] { cachedTree() ?? [] }

    func rename(id: String, title: String) async throws {
        await onWrite?()
        if let writeError { throw writeError }
    }

    func delete(id: String) async throws {
        await onWrite?()
        if let writeError { throw writeError }
    }
}

/// A Zen stub whose tree the test can change between reads.
private final class RenameableZenBookmarks: ZenCompanion.ZenBookmarksProviding {    var tree: [ZenCompanion.BookmarkNode]

    init(tree: [ZenCompanion.BookmarkNode]) {
        self.tree = tree
    }

    func cachedTree() -> [ZenCompanion.BookmarkNode]? { tree }
    func fetchTree() async throws -> [ZenCompanion.BookmarkNode] { tree }
    func rename(id: String, title: String) async throws {}
    func delete(id: String) async throws {}
}

/// A Zen bookmarks stub: no network, no App Group cache.
private final class StubZenBookmarks: ZenCompanion.ZenBookmarksProviding {
    var cached: [ZenCompanion.BookmarkNode]?
    var result: Result<[ZenCompanion.BookmarkNode], Error>

    init(cached: [ZenCompanion.BookmarkNode]? = nil, result: Result<[ZenCompanion.BookmarkNode], Error> = .success([])) {
        self.cached = cached
        self.result = result
    }

    func cachedTree() -> [ZenCompanion.BookmarkNode]? { cached }
    func fetchTree() async throws -> [ZenCompanion.BookmarkNode] { try result.get() }
    func rename(id: String, title: String) async throws {}
    func delete(id: String) async throws {}
}

/// Counts how often the network read runs, so the page's activity gate can be
/// asserted.
private final class CountingZenBookmarks: ZenCompanion.ZenBookmarksProviding {
    private let tree: [ZenCompanion.BookmarkNode]
    private(set) var fetches = 0

    init(tree: [ZenCompanion.BookmarkNode]) {
        self.tree = tree
    }

    func cachedTree() -> [ZenCompanion.BookmarkNode]? { nil }
    func fetchTree() async throws -> [ZenCompanion.BookmarkNode] {
        fetches += 1
        return tree
    }
    func rename(id: String, title: String) async throws {}
    func delete(id: String) async throws {}
}
