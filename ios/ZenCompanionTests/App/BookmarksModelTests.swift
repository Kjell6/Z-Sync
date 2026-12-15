import XCTest

@testable import ZenCompanion

/// A bookmarks page's model against the real local store, on a temporary
/// file, and against a stubbed Zen source: loading, folders opening in place,
/// drag-and-drop moves and the edits the page offers.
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
        zen: any ZenBookmarksProviding = StubZenBookmarks(),
        toolbarOnly: Bool = false
    ) -> BookmarksModel {
        BookmarksModel(source: source, store: store, zen: zen, toolbarOnly: toolbarOnly)
    }

    /// Bounded polling for a task's effect, so a test never asserts after a
    /// fixed sleep. The condition runs on the main actor between attempts.
    private func awaitUntil(
        _ message: String,
        timeout: Duration = .seconds(2),
        _ condition: @escaping () -> Bool
    ) async {
        let deadline = ContinuousClock.now + timeout
        while ContinuousClock.now < deadline {
            if condition() { return }
            try? await Task.sleep(for: .milliseconds(10))
        }
        XCTFail(message)
    }

    private static let zenTree: [ZenCompanion.BookmarkNode] = [
        ZenCompanion.BookmarkNode(id: "toolbar", kind: .folder, title: "Bookmarks Toolbar", children: [
            ZenCompanion.BookmarkNode(id: "f-work", kind: .folder, title: "Work", children: [
                ZenCompanion.BookmarkNode(id: "b-a", kind: .bookmark, title: "A", url: "https://a.example"),
            ]),
        ], isRoot: true),
        ZenCompanion.BookmarkNode(id: "mobile", kind: .folder, title: "Mobile Bookmarks", children: [
            ZenCompanion.BookmarkNode(id: "b-m1", kind: .bookmark, title: "M1", url: "https://m1.example"),
            ZenCompanion.BookmarkNode(id: "b-m2", kind: .bookmark, title: "M2", url: "https://m2.example"),
        ], isRoot: true),
    ]

    func testLoadShowsTheTopLevelInSavedOrder() async throws {
        try store.addFolder(title: "Reading", parentId: nil)
        try store.addBookmark(url: "https://a.example", title: "A")
        try store.addBookmark(url: "https://b.example", title: "B")
        let model = makeModel()

        await model.load()

        XCTAssertEqual(model.rows.map(\.title), ["Reading", "A", "B"])
        XCTAssertEqual(model.rows.map(\.kind), [.folder, .bookmark, .bookmark])
        XCTAssertEqual(model.rows.map(\.level), [0, 0, 0])
        XCTAssertTrue(model.isLocal)
    }

    func testAFolderOpensInPlaceWithItsChildrenUnderIt() async throws {
        let folder = try store.addFolder(title: "Reading", parentId: nil)
        try store.addBookmark(url: "https://one.example", title: "One", parentId: folder.id)
        try store.addBookmark(url: "https://two.example", title: "Two", parentId: folder.id)
        try store.addBookmark(url: "https://outside.example", title: "Outside")
        let model = makeModel()
        await model.load()

        model.toggle(model.rows[0])

        XCTAssertEqual(model.rows.map(\.title), ["Reading", "One", "Two", "Outside"])
        XCTAssertEqual(model.rows.map(\.level), [0, 1, 1, 0])
        XCTAssertTrue(model.rows[0].isExpanded)
        XCTAssertEqual(model.rows[1].opensGroup, [true])
        XCTAssertEqual(model.rows[1].closesGroup, [false])
        XCTAssertEqual(model.rows[2].opensGroup, [false])
        XCTAssertEqual(model.rows[2].closesGroup, [true])
        XCTAssertEqual(model.rows[2].parentId, folder.id)
        XCTAssertEqual(model.rows[2].index, 1)

        model.toggle(model.rows[0])

        XCTAssertEqual(model.rows.map(\.title), ["Reading", "Outside"])
    }

    func testNestedOpenFoldersStackTheirBackgrounds() async throws {
        let outer = try store.addFolder(title: "Outer", parentId: nil)
        let inner = try store.addFolder(title: "Inner", parentId: outer.id)
        try store.addBookmark(url: "https://deep.example", title: "Deep", parentId: inner.id)
        let model = makeModel()
        await model.load()

        model.expand(outer.id)
        model.expand(inner.id)

        XCTAssertEqual(model.rows.map(\.title), ["Outer", "Inner", "Deep"])
        XCTAssertEqual(model.rows[2].groups, [outer.id, inner.id])
        XCTAssertEqual(model.rows[2].opensGroup, [false, true])
        XCTAssertEqual(model.rows[2].closesGroup, [true, true])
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
        XCTAssertTrue(model.showsEmptyState)
    }

    func testDroppingABookmarkOnAFolderMovesItInAndOpensTheFolder() async throws {
        let folder = try store.addFolder(title: "Reading", parentId: nil)
        let item = try store.addBookmark(url: "https://a.example", title: "A")
        let model = makeModel()
        await model.load()

        await model.move(id: item.id, toParent: folder.id)

        XCTAssertEqual(store.children(of: folder.id).map(\.id), [item.id])
        XCTAssertEqual(model.rows.map(\.title), ["Reading", "A"])
        XCTAssertEqual(model.rows[1].level, 1, "the folder it went into opens")
    }

    func testDroppingBetweenRowsReordersTheLevel() async throws {
        let a = try store.addBookmark(url: "https://a.example", title: "A")
        try store.addBookmark(url: "https://b.example", title: "B")
        let c = try store.addBookmark(url: "https://c.example", title: "C")
        let model = makeModel()
        await model.load()

        await model.move(id: c.id, toParent: nil, index: 0)
        XCTAssertEqual(model.rows.map(\.title), ["C", "A", "B"])

        await model.move(id: a.id, toParent: nil, index: 2)
        XCTAssertEqual(model.rows.map(\.title), ["C", "B", "A"])
        XCTAssertEqual(store.children(of: nil).map(\.title), ["C", "B", "A"])
    }

    func testAFolderNeverDropsIntoItsOwnSubtree() async throws {
        let outer = try store.addFolder(title: "Outer", parentId: nil)
        let inner = try store.addFolder(title: "Inner", parentId: outer.id)
        let model = makeModel()
        await model.load()

        XCTAssertFalse(model.canDrop(outer.id, into: inner.id))
        XCTAssertFalse(model.canDrop(outer.id, into: outer.id))
        XCTAssertTrue(model.canDrop(inner.id, into: nil))
    }

    func testMoveDestinationsOfferTopLevelAndSkipTheMovedFolder() async throws {
        let outer = try store.addFolder(title: "Outer", parentId: nil)
        try store.addFolder(title: "Inner", parentId: outer.id)
        let other = try store.addFolder(title: "Other", parentId: nil)
        let model = makeModel()
        await model.load()

        let destinations = model.moveDestinations(for: outer.id)

        XCTAssertEqual(destinations.map(\.folderId), [nil, other.id])
        XCTAssertTrue(destinations[0].isCurrent)
    }

    func testNewFolderLandsAtTheTopLevel() async throws {
        let model = makeModel()
        await model.load()

        model.newFolder(title: "  Fresh  ")

        XCTAssertEqual(model.rows.map(\.title), ["Fresh"])
        XCTAssertEqual(model.rows.first?.kind, .folder)
    }

    /// A folder's own menu makes a subfolder; the header action still makes
    /// top-level ones.
    func testANewFolderCanGoInsideAFolder() async throws {
        let outer = try store.addFolder(title: "Outer", parentId: nil)
        let model = makeModel()
        await model.load()

        model.newFolder(title: "Inner", parentId: outer.id)

        XCTAssertEqual(store.children(of: outer.id).map(\.title), ["Inner"])
        XCTAssertEqual(store.children(of: nil).map(\.title), ["Outer"], "the parent stays where it was")
        XCTAssertTrue(model.expanded.contains(outer.id), "the folder it went into opens")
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

    // MARK: - Zen

    func testZenShowsTheCachedTreeWhenTheRefreshFails() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .failure(URLError(.notConnectedToInternet)))
        let model = makeModel(source: .zen, zen: zen)

        await model.load()

        XCTAssertEqual(model.rows.map(\.title), ["Work", "Mobile Bookmarks"])
        XCTAssertNotNil(model.error, "a failed refresh keeps the tree and says why")
        XCTAssertFalse(model.showsEmptyState)
    }

    func testZenToolbarOnlyShowsTheToolbarContentsAtTheTopLevel() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen, toolbarOnly: true)
        await model.load()

        XCTAssertEqual(model.rows.map(\.title), ["Work"], "the roots are hidden, their folders are not")
        XCTAssertEqual(model.rows.map(\.parentId), ["toolbar"], "the top level stands for the toolbar")
        XCTAssertTrue(model.canDrop("b-m1", into: nil), "dropping at the end lands in the toolbar")
        XCTAssertFalse(model.canDrop("toolbar", into: nil), "roots never move")
        XCTAssertFalse(model.showsEmptyState)
    }

    private static func root(_ id: String, _ children: [ZenCompanion.BookmarkNode]) -> ZenCompanion.BookmarkNode {
        ZenCompanion.BookmarkNode(id: id, kind: .folder, title: id, children: children, isRoot: true)
    }

    private static func link(_ url: String) -> ZenCompanion.BookmarkNode {
        ZenCompanion.BookmarkNode(id: url, kind: .bookmark, title: url, url: url)
    }

    private static func folder(_ urls: [String]) -> ZenCompanion.BookmarkNode {
        ZenCompanion.BookmarkNode(id: "f-menu", kind: .folder, title: "Mozilla Firefox", children: urls.map(link))
    }

    private static let firefoxLinks = [
        "https://support.mozilla.org/products/firefox",
        "https://support.mozilla.org/kb/customize-firefox-controls-buttons-and-toolbars?utm_source=firefox-browser",
        "https://www.mozilla.org/de/contribute/",
        "https://www.mozilla.org/about/",
    ]

    func testTheToolbarsContentsSitOnThePageAboveTheOtherRoots() {
        let toolbar = Self.root("toolbar", [Self.link("https://t.example")])
        let menu = Self.root("menu", [Self.link("https://m.example")])
        let layout = BookmarksLayout(tree: [toolbar, menu], toolbarOnly: false)

        XCTAssertEqual(layout.entries.map(\.id), ["https://t.example"])
        XCTAssertEqual(layout.parent, "toolbar")
        XCTAssertEqual(layout.folders.map(\.id), ["menu"])
    }

    func testAMenuWithOnlyFirefoxsLinksIsHidden() {
        let toolbar = Self.root("toolbar", [Self.link("https://t.example")])
        func folders(_ menu: [ZenCompanion.BookmarkNode]) -> [String] {
            BookmarksLayout(tree: [toolbar, Self.root("menu", menu)], toolbarOnly: false).folders.map(\.id)
        }

        XCTAssertEqual(folders([Self.folder(Self.firefoxLinks)]), [])
        XCTAssertEqual(folders([Self.folder(Self.firefoxLinks), Self.link("https://own.example")]), ["menu"])
        XCTAssertEqual(folders([Self.folder(Self.firefoxLinks + ["https://www.mozilla.org/firefox/"])]), ["menu"])
        XCTAssertEqual(
            folders([Self.folder(Self.firefoxLinks + ["https://developer.mozilla.org/"])]), ["menu"],
            "a changed folder is the user's own, also with links Firefox knows"
        )
        XCTAssertEqual(folders([Self.folder(Array(Self.firefoxLinks.dropLast()))]), ["menu"])
        XCTAssertEqual(folders([Self.folder([])]), ["menu"], "an empty folder is the user's own")
        XCTAssertEqual(folders([Self.link("https://developer.mozilla.org/")]), ["menu"])

        let other = Self.root("unfiled", [Self.folder(Self.firefoxLinks)])
        XCTAssertEqual(
            BookmarksLayout(tree: [toolbar, other], toolbarOnly: false).folders.map(\.id), ["unfiled"],
            "Firefox puts its links only in the menu"
        )
        XCTAssertTrue(BookmarksLayout(tree: [Self.root("menu", [Self.folder(Self.firefoxLinks)])], toolbarOnly: false).isEmpty)
    }

    func testASingleRootWithoutAToolbarShowsItsContents() {
        let menu = Self.root("menu", [Self.folder(Self.firefoxLinks)])
        let mobile = Self.root("mobile", [Self.link("https://m.example")])
        let single = BookmarksLayout(tree: [menu, mobile], toolbarOnly: false)
        XCTAssertEqual(single.entries.map(\.id), ["https://m.example"])
        XCTAssertEqual(single.parent, "mobile")
        XCTAssertTrue(single.folders.isEmpty)

        let other = Self.root("unfiled", [Self.link("https://o.example")])
        let two = BookmarksLayout(tree: [mobile, other], toolbarOnly: false)
        XCTAssertEqual(two.folders.map(\.id), ["mobile", "unfiled"])
        XCTAssertNil(two.parent)

        XCTAssertTrue(
            BookmarksLayout(tree: [mobile], toolbarOnly: true).isEmpty,
            "the tree leaves out an empty toolbar: the page is empty then"
        )
    }

    func testToolbarOnlySavesIntoTheToolbarByDefault() {
        func target(_ folderId: String?) -> String? {
            ZenCompanion.BookmarksSaving.inToolbar(
                ZenCompanion.BookmarkDestination(source: .zen, folderId: folderId), tree: Self.zenTree
            ).folderId
        }
        XCTAssertEqual(target(nil), "toolbar", "Mobile Bookmarks is hidden")
        XCTAssertEqual(target("mobile"), "toolbar")
        XCTAssertEqual(target("f-work"), "f-work")

        let unknown = ZenCompanion.BookmarksSaving.inToolbar(ZenCompanion.BookmarkDestination(source: .zen), tree: [])
        XCTAssertEqual(unknown.folderId, "toolbar", "nothing cached yet, or an empty toolbar")
    }

    func testZenToolbarOnlyMoveDestinationsOfferOnlyTheToolbarAndItsFolders() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen, toolbarOnly: true)
        await model.load()

        let fromMobile = model.moveDestinations(for: "b-m1")
        XCTAssertEqual(fromMobile.map(\.folderId), ["toolbar", "f-work"])
        XCTAssertEqual(fromMobile.map(\.depth), [0, 1])
        XCTAssertEqual(fromMobile.map(\.title), ["Bookmarks Toolbar", "Work"])

        let fromWork = model.moveDestinations(for: "b-a")
        XCTAssertEqual(fromWork.map(\.folderId), ["toolbar", "f-work"])
        XCTAssertFalse(fromWork[0].isCurrent)
        XCTAssertTrue(fromWork[1].isCurrent)

        // Moving a folder leaves it and everything below it out: only the toolbar remains.
        XCTAssertEqual(model.moveDestinations(for: "f-work").map(\.folderId), ["toolbar"])

        // Off, every root is offered.
        let all = makeModel(source: .zen, zen: zen, toolbarOnly: false)
        await all.load()
        XCTAssertEqual(all.moveDestinations(for: "b-m1").map(\.folderId), ["toolbar", "f-work", "mobile"])
    }

    func testZenRowsAllowOnlyWhatTheContractAllows() async {
        let model = makeModel(source: .zen, zen: StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree)))
        await model.load()
        let rows = Dictionary(uniqueKeysWithValues: model.rows.map { ($0.id, $0) })

        XCTAssertFalse(model.canMove(rows["mobile"]!), "roots never move")
        XCTAssertTrue(model.canMove(rows["f-work"]!), "a Zen folder may move")
        XCTAssertFalse(model.canRename(rows["f-work"]!), "Zen folders keep their names")
        XCTAssertFalse(model.canDelete(rows["f-work"]!), "Zen folders are never deleted")
        XCTAssertTrue(model.canDrop("b-m1", into: nil), "the top level stands for the toolbar")
    }

    func testAZenMoveSendsTheOriginalParent() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        await model.move(id: "b-m2", toParent: "f-work", index: 0)

        XCTAssertEqual(zen.moves.count, 1)
        XCTAssertEqual(zen.moves.first?.id, "b-m2")
        XCTAssertEqual(zen.moves.first?.parentid, "f-work")
        XCTAssertEqual(zen.moves.first?.placement, .start)
        XCTAssertEqual(zen.moves.first?.from, "mobile")
    }

    /// A1: a drop carries the sibling relation, not a position read off the
    /// page, so a fresh read whose order changed keeps the user's choice.
    func testAZenMoveSendsTheDroppedRelationInsteadOfAnIndex() async throws {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        await model.move(id: "b-m1", toParent: "mobile", index: nil, anchor: .after("b-m2"))

        XCTAssertEqual(zen.moves.first?.placement, .after("b-m2"))

        // The first slot is a relation of its own, not "before the page's
        // first child": the fresh read's first child may differ.
        await model.move(id: "b-m1", toParent: "mobile", index: 0)

        XCTAssertEqual(zen.moves.last?.placement, .start)
    }

    /// A4: two failed moves whose reconciliation reads overlap are both undone
    /// when every read fails. The older read is superseded, but its undo must
    /// not be dropped: the last failing read reverts every pending move.
    func testOverlappingFailedMovesAreBothUndoneWhenTheirRereadsFail() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        zen.moveError = URLError(.notConnectedToInternet)
        zen.fetchError = URLError(.notConnectedToInternet)
        zen.blocksMoves = true
        zen.blocksFetches = true
        let base = zen.fetches

        let first = Task { await model.move(id: "b-m1", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m1")
        let second = Task { await model.move(id: "b-m2", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m2")

        zen.releaseMove("b-m1")
        await zen.waitUntilFetchStarted(base + 1)
        zen.releaseMove("b-m2")
        await zen.waitUntilFetchStarted(base + 2)
        XCTAssertEqual(model.tree.location(of: "b-m1")?.parent, "f-work")
        XCTAssertEqual(model.tree.location(of: "b-m2")?.parent, "f-work")

        zen.releaseFetch()
        zen.releaseFetch()
        await first.value
        await second.value

        XCTAssertEqual(model.tree.location(of: "b-m1")?.parent, "mobile")
        XCTAssertEqual(model.tree.location(of: "b-m2")?.parent, "mobile")
        // Both came out of `mobile` at index 0: the undo must restore their
        // sibling order too, not only their parent ([b-m1, b-m2]).
        XCTAssertEqual(
            model.tree.compactMap { $0.node(withID: "mobile") }.first?.children.map(\.id),
            ["b-m1", "b-m2"]
        )
        XCTAssertNotNil(model.error)
    }

    func testAFailedZenMovePutsTheTreeBack() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        zen.moveError = URLError(.notConnectedToInternet)
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        await model.move(id: "b-m2", toParent: "f-work")

        XCTAssertEqual(model.tree, Self.zenTree)
        XCTAssertNotNil(model.error)
    }

    /// Two moves in flight: the earlier one's failure must not put its stale
    /// whole-tree snapshot back over the later one (or the other way round).
    func testAFailedZenMoveDoesNotRestoreAStaleTreeOverAnotherMove() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        zen.moveError = URLError(.notConnectedToInternet)
        zen.blocksMoves = true
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        let first = Task { await model.move(id: "b-m1", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m1")
        let second = Task { await model.move(id: "b-m2", toParent: "f-work", index: 0) }
        await zen.waitUntilMoveStarted("b-m2")

        // A finishes first, then B: neither failure may leave the other's
        // optimistic placement on screen.
        zen.releaseMove("b-m1")
        await first.value
        zen.releaseMove("b-m2")
        await second.value

        XCTAssertEqual(model.tree, Self.zenTree)
        XCTAssertNotNil(model.error)
    }

    /// Signing out while a Zen move is awaiting its answer: the failed write
    /// must not bring the departed account's tree back.
    func testSigningOutDuringAFailedZenMoveLeavesThePageEmpty() async throws {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        zen.moveError = URLError(.notConnectedToInternet)
        zen.blocksMoves = true
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        let move = Task { await model.move(id: "b-m1", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m1")
        NotificationCenter.default.post(name: .zenCompanionSignedOut, object: nil)
        // The observer starts its own task: wait for the cleared page, not a
        // fixed delay, before the move is allowed to resume.
        await awaitUntil("the signed-out page cleared") { model.tree.isEmpty }

        zen.releaseMove("b-m1")
        await move.value

        XCTAssertTrue(model.tree.isEmpty, "the departed account's tree never comes back")
        XCTAssertNil(model.error)
    }

    /// F44: signing out while the failed move's recovery read runs must keep
    /// the departed account's error off the page.
    func testSigningOutDuringTheFailedMovesRecoveryReadLeavesNoError() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        // Gate only the reads and writes under test: a fetch blocked during
        // `load` would never be released.
        zen.moveError = URLError(.notConnectedToInternet)
        zen.fetchError = URLError(.notConnectedToInternet)
        zen.blocksMoves = true
        zen.blocksFetches = true
        let base = zen.fetches

        let move = Task { await model.move(id: "b-m1", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m1")
        zen.releaseMove("b-m1")
        await zen.waitUntilFetchStarted(base + 1)

        // The recovery read is in flight when the account ends.
        NotificationCenter.default.post(name: .zenCompanionSignedOut, object: nil)
        await awaitUntil("the signed-out page cleared") { model.tree.isEmpty }

        zen.releaseFetch()
        await move.value

        XCTAssertTrue(model.tree.isEmpty)
        XCTAssertNil(model.error, "the departed account's error never lands")
    }

    /// F45: a pull-to-refresh that supersedes a failed move's recovery read and
    /// then fails itself must still undo the rejected move.
    func testAFailedRefreshAppliesThePendingUndo() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        // Gate only the reads and writes under test: a fetch blocked during
        // `load` would never be released.
        zen.moveError = URLError(.notConnectedToInternet)
        zen.fetchError = URLError(.notConnectedToInternet)
        zen.blocksMoves = true
        zen.blocksFetches = true
        let base = zen.fetches

        let move = Task { await model.move(id: "b-m1", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m1")
        zen.releaseMove("b-m1")
        await zen.waitUntilFetchStarted(base + 1)
        XCTAssertEqual(model.tree.location(of: "b-m1")?.parent, "f-work")

        // The refresh's own read supersedes the recovery read; both fail.
        let refreshing = Task { await model.refresh() }
        await zen.waitUntilFetchStarted(base + 2)
        zen.releaseFetch()
        zen.releaseFetch()
        await refreshing.value
        // The move's own follow-up reads are not under test: let them through.
        zen.blocksFetches = false
        zen.releaseAllFetches()
        await move.value

        XCTAssertEqual(
            model.tree.location(of: "b-m1")?.parent,
            "mobile",
            "the rejected move does not stay on screen"
        )
        XCTAssertNotNil(model.error)
    }

    /// F46/X3: the undo follows the order the moves were applied, not the
    /// order their failed writes and reads came back. `b-m2` fails first here,
    /// and both rows started from index 0.
    func testFailedMovesUndoInReverseMoveOrderWhateverOrderTheirFailuresComeBack() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        zen.moveError = URLError(.notConnectedToInternet)
        zen.fetchError = URLError(.notConnectedToInternet)
        zen.blocksMoves = true
        zen.blocksFetches = true
        let base = zen.fetches

        let first = Task { await model.move(id: "b-m1", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m1")
        let second = Task { await model.move(id: "b-m2", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m2")

        // The second move fails first, and its recovery read is the older one.
        zen.releaseMove("b-m2")
        await zen.waitUntilFetchStarted(base + 1)
        zen.releaseMove("b-m1")
        await zen.waitUntilFetchStarted(base + 2)

        zen.releaseFetch()
        zen.releaseFetch()
        await first.value
        await second.value

        XCTAssertEqual(model.tree.location(of: "b-m1")?.parent, "mobile")
        XCTAssertEqual(model.tree.location(of: "b-m2")?.parent, "mobile")
        XCTAssertEqual(
            model.tree.compactMap { $0.node(withID: "mobile") }.first?.children.map(\.id),
            ["b-m1", "b-m2"],
            "the original sibling order comes back"
        )
        XCTAssertNotNil(model.error)
    }

    /// A refresh that fails while another move is still in flight must not
    /// undo the earlier failed move alone: both rows left `mobile` from index
    /// 0, and undoing them in two batches would bring them back swapped.
    func testAFailedRefreshWaitsForMovesStillInFlightBeforeUndoing() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        zen.moveError = URLError(.notConnectedToInternet)
        zen.fetchError = URLError(.notConnectedToInternet)
        zen.blocksMoves = true
        zen.blocksFetches = true
        let base = zen.fetches

        let first = Task { await model.move(id: "b-m1", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m1")
        let second = Task { await model.move(id: "b-m2", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m2")

        // m1 fails; a pull to refresh supersedes its recovery read and fails.
        zen.releaseMove("b-m1")
        await zen.waitUntilFetchStarted(base + 1)
        let refreshing = Task { await model.refresh() }
        await zen.waitUntilFetchStarted(base + 2)
        zen.releaseFetch()
        zen.releaseFetch()
        await refreshing.value
        await first.value

        // m2 fails too, and so does its recovery read.
        zen.releaseMove("b-m2")
        await zen.waitUntilFetchStarted(base + 3)
        zen.blocksFetches = false
        zen.releaseAllFetches()
        await second.value

        XCTAssertEqual(
            model.tree.compactMap { $0.node(withID: "mobile") }.first?.children.map(\.id),
            ["b-m1", "b-m2"],
            "the original sibling order comes back"
        )
    }

    /// A confirmed move of a row replaces an older failed move of that row:
    /// a later failing read must not put the row back where it once was.
    func testAConfirmedMoveDropsTheOlderUndoOfTheSameRow() async {
        let zen = StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree))
        let model = makeModel(source: .zen, zen: zen)
        await model.load()

        zen.moveError = URLError(.notConnectedToInternet)
        zen.fetchError = URLError(.notConnectedToInternet)
        zen.blocksMoves = true
        zen.blocksFetches = true
        let base = zen.fetches

        let first = Task { await model.move(id: "b-m1", toParent: "f-work") }
        await zen.waitUntilMoveStarted("b-m1")
        let second = Task { await model.move(id: "b-m1", toParent: "f-work", index: 0) }
        // m1's first move fails; its recovery read parks.
        zen.releaseMove("b-m1")
        await zen.waitUntilFetchStarted(base + 1)
        // The second move of the same row is confirmed; its read fails.
        zen.moveError = nil
        while zen.moves.count < 2 { try? await Task.sleep(for: .milliseconds(10)) }
        zen.releaseMove("b-m1")
        await zen.waitUntilFetchStarted(base + 2)
        zen.blocksFetches = false
        zen.releaseAllFetches()
        await first.value
        await second.value

        XCTAssertEqual(model.tree.location(of: "b-m1")?.parent, "f-work", "the confirmed placement stays")
    }

    /// Saving from the mini-browser must not fetch the whole Zen collection
    /// while the page is not on screen; the fetch waits for it.
    func testAZenWriteWhileThePageIsClosedDoesNotReadTheCollection() async {
        let zen = CountingZenBookmarks(tree: Self.zenTree)
        let model = makeModel(source: .zen, zen: zen)

        await model.bookmarksChanged()
        XCTAssertEqual(zen.fetches, 0, "a closed page only marks the tree stale")

        await model.setActive(true)
        XCTAssertEqual(zen.fetches, 1, "appearing is when the tree refreshes")

        await model.bookmarksChanged()
        XCTAssertEqual(zen.fetches, 2, "on screen, a write refreshes at once")
    }

    func testSigningOutClearsTheZenPage() async {
        let model = makeModel(source: .zen, zen: StubZenBookmarks(cached: Self.zenTree, result: .success(Self.zenTree)))
        await model.load()
        XCTAssertFalse(model.rows.isEmpty)

        NotificationCenter.default.post(name: .zenCompanionSignedOut, object: nil)
        await awaitUntil("the signed-out page cleared") { model.rows.isEmpty }

        XCTAssertTrue(model.rows.isEmpty)
    }

    /// A folder title that is only spaces (the decoder keeps it) still gets
    /// a readable name, and the stored title is left as it is.
    func testAnOrphanAppendedUnderUnfiledIsMarked() {
        let tree = ZenBookmarksTree.build([
            [
                "id": "unfiled", "type": "folder", "parentid": "places",
                "title": "unfiled", "children": ["b-a"] as [String],
            ],
            [
                "id": "b-a", "type": "bookmark", "parentid": "unfiled",
                "title": "A", "bmkUri": "https://a.example/",
            ],
            [
                "id": "b-o", "type": "bookmark", "parentid": "gone",
                "title": "O", "bmkUri": "https://o.example/",
            ],
        ])

        XCTAssertEqual(tree.first?.children.map(\.id), ["b-a", "b-o"])
        XCTAssertEqual(tree.first?.children.map(\.isAppended), [false, true])
    }

    /// A folder title that is only spaces (the decoder keeps it) still gets
    /// a readable name, and the stored title is left as it is.
    func testAWhitespaceOnlyFolderTitleUsesTheFallbackName() {
        let blank = BookmarkNode(id: "f-blank", kind: .folder, title: "  \n ")
        XCTAssertEqual(
            BookmarkDestinationNames.folderName(blank),
            String(localized: "bookmarks.untitled_folder")
        )

        let named = BookmarkNode(id: "f-work", kind: .folder, title: " Work ")
        XCTAssertEqual(BookmarkDestinationNames.folderName(named), " Work ")
    }
}

/// A Zen bookmarks stub: no network, no App Group cache.
private final class StubZenBookmarks: ZenCompanion.ZenBookmarksProviding {
    struct Move: Equatable {
        let id: String
        let parentid: String
        let placement: ZenCompanion.BookmarkMovePlacement
        let from: String?
    }

    var cached: [ZenCompanion.BookmarkNode]?
    var result: Result<[ZenCompanion.BookmarkNode], Error>
    var moveError: Error?
    private(set) var moves: [Move] = []

    /// Every move waits for `releaseMove(_:)` before it answers: lets a test
    /// keep two moves in flight at once.
    var blocksMoves = false
    private var moveWaiters: [(id: String, continuation: CheckedContinuation<Void, Never>)] = []
    private var startWaiters: [(id: String, continuation: CheckedContinuation<Void, Never>)] = []

    /// The reconciliation read's own failure, and a gate so two of them can
    /// overlap: every fetch parks at the gate until `releaseFetch()`.
    var fetchError: Error?
    var blocksFetches = false
    private(set) var fetches = 0
    private var fetchWaiters: [CheckedContinuation<Void, Never>] = []
    /// The stub runs off the main actor: a release can come before the read
    /// or move it is meant for has parked. It is kept as a credit then.
    private let gate = NSLock()
    private var fetchCredits = 0
    private var moveCredits: [String: Int] = [:]

    init(cached: [ZenCompanion.BookmarkNode]? = nil, result: Result<[ZenCompanion.BookmarkNode], Error> = .success([])) {
        self.cached = cached
        self.result = result
    }

    func cachedTree() -> [ZenCompanion.BookmarkNode]? { cached }
    func fetchTree() async throws -> [ZenCompanion.BookmarkNode] {
        if blocksFetches {
            await withCheckedContinuation { continuation in
                gate.lock()
                fetches += 1
                if fetchCredits > 0 {
                    fetchCredits -= 1
                    gate.unlock()
                    continuation.resume()
                } else {
                    fetchWaiters.append(continuation)
                    gate.unlock()
                }
            }
        } else {
            gate.lock()
            fetches += 1
            gate.unlock()
        }
        if let fetchError { throw fetchError }
        return try result.get()
    }
    func rename(id: String, title: String) async throws {}
    func delete(id: String) async throws {}
    func move(id: String, parentid: String, placement: ZenCompanion.BookmarkMovePlacement, from: String?) async throws {
        gate.lock()
        moves.append(Move(id: id, parentid: parentid, placement: placement, from: from))
        let started = startWaiters.filter { $0.id == id }
        startWaiters.removeAll { $0.id == id }
        gate.unlock()
        for waiter in started { waiter.continuation.resume() }
        if blocksMoves {
            await withCheckedContinuation { continuation in
                gate.lock()
                if let credit = moveCredits[id], credit > 0 {
                    moveCredits[id] = credit - 1
                    gate.unlock()
                    continuation.resume()
                } else {
                    moveWaiters.append((id, continuation))
                    gate.unlock()
                }
            }
        }
        if let moveError { throw moveError }
    }

    /// Waits until `move` for `id` has started and is awaiting its answer.
    func waitUntilMoveStarted(_ id: String) async {
        await withCheckedContinuation { continuation in
            gate.lock()
            if moves.contains(where: { $0.id == id }) {
                gate.unlock()
                continuation.resume()
            } else {
                startWaiters.append((id, continuation))
                gate.unlock()
            }
        }
    }

    func releaseMove(_ id: String) {
        gate.lock()
        guard let index = moveWaiters.firstIndex(where: { $0.id == id }) else {
            moveCredits[id, default: 0] += 1
            gate.unlock()
            return
        }
        let waiter = moveWaiters.remove(at: index)
        gate.unlock()
        waiter.continuation.resume()
    }

    /// Waits until the `count`-th fetch has started and is parked at the gate.
    func waitUntilFetchStarted(_ count: Int) async {
        while fetches < count {
            try? await Task.sleep(for: .milliseconds(10))
        }
    }

    /// Lets the oldest parked fetch answer (with its error, if any).
    func releaseFetch() {
        gate.lock()
        guard !fetchWaiters.isEmpty else {
            fetchCredits += 1
            gate.unlock()
            return
        }
        let waiter = fetchWaiters.removeFirst()
        gate.unlock()
        waiter.resume()
    }

    /// Lets every parked fetch answer (later ones too: the gate is open).
    func releaseAllFetches() {
        gate.lock()
        let waiters = fetchWaiters
        fetchWaiters.removeAll()
        gate.unlock()
        for waiter in waiters { waiter.resume() }
    }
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
    func move(id: String, parentid: String, placement: ZenCompanion.BookmarkMovePlacement, from: String?) async throws {}
}
