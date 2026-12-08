import XCTest

@testable import ZenCompanion

@MainActor
final class LocalBookmarksStoreTests: XCTestCase {
    private func makeStore(file: URL? = nil) -> LocalBookmarksStore {
        LocalBookmarksStore(fileURL: file ?? makeFile())
    }

    private func makeFile() -> URL {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathComponent("bookmarks.json")
        addTeardownBlock { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        return file
    }

    // MARK: - Adding

    func testBookmarksKeepTheirOrderAndTheSameAddressIsNotAddedTwice() throws {
        let store = makeStore()
        let first = try store.addBookmark(url: "https://a.example", title: "A")
        let second = try store.addBookmark(url: "https://b.example", title: "B")

        let again = try store.addBookmark(url: "  https://a.example  ", title: "A again")

        XCTAssertEqual(again, first)
        XCTAssertEqual(store.children(of: nil).map(\.id), [first.id, second.id])
        XCTAssertEqual(store.children(of: nil).map(\.title), ["A", "B"])
    }

    func testABareOriginMatchesWithOrWithoutItsTrailingSlash() throws {
        let store = makeStore()
        let saved = try store.addBookmark(url: "https://www.wikipedia.org", title: "Wikipedia")

        XCTAssertEqual(store.bookmark(forURL: "https://www.wikipedia.org/"), saved)
        XCTAssertEqual(try store.addBookmark(url: "https://www.wikipedia.org/", title: "Again"), saved)
        XCTAssertEqual(store.children(of: nil).count, 1)
        // A path keeps its exact match.
        XCTAssertNil(store.bookmark(forURL: "https://www.wikipedia.org/wiki/"))
        XCTAssertFalse(BookmarkURL.same("https://a.example/x", "https://a.example/x/"))
        XCTAssertFalse(BookmarkURL.same("https://a.example/?q=1", "https://a.example?q=1"))
    }

    func testAnEmptyTitleBecomesTheAddressHost() throws {
        let store = makeStore()
        let item = try store.addBookmark(url: "https://www.example.com/page", title: "   ")
        XCTAssertEqual(item.title, "www.example.com")
    }

    func testNewItemsGoToTheEndOfTheirFolder() throws {
        let store = makeStore()
        let folder = try store.addFolder(title: "Reading")
        let one = try store.addBookmark(url: "https://one.example", title: "One", parentId: folder.id)
        let two = try store.addBookmark(url: "https://two.example", title: "Two", parentId: folder.id)

        XCTAssertEqual(store.children(of: folder.id).map(\.id), [one.id, two.id])
        XCTAssertEqual(store.children(of: nil).map(\.id), [folder.id])
    }

    func testTheSameAddressIsNotAddedTwiceInAnotherFolder() throws {
        let store = makeStore()
        let folder = try store.addFolder(title: "Reading")
        let top = try store.addBookmark(url: "https://a.example", title: "A")

        let inside = try store.addBookmark(url: "https://a.example", title: "A", parentId: folder.id)

        XCTAssertEqual(inside.id, top.id)
        XCTAssertTrue(store.children(of: folder.id).isEmpty)
        XCTAssertEqual(store.children(of: nil).map(\.id), [folder.id, top.id])
    }

    func testAFolderIsAddedWithItsKindAndShowsUpInItsParent() throws {
        let store = makeStore()
        let outer = try store.addFolder(title: "Outer")
        let inner = try store.addFolder(title: "Inner", parentId: outer.id)

        XCTAssertEqual(inner.kind, .folder)
        XCTAssertNil(inner.url)
        XCTAssertEqual(inner.parentId, outer.id)
        XCTAssertEqual(store.children(of: outer.id).map(\.id), [inner.id])
    }

    // MARK: - Rename and move

    func testRenameChangesOnlyTheTitle() throws {
        let store = makeStore()
        let item = try store.addBookmark(url: "https://a.example", title: "A")

        try store.rename(id: item.id, title: "  New name  ")

        let renamed = store.children(of: nil).first
        XCTAssertEqual(renamed?.title, "New name")
        XCTAssertEqual(renamed?.url, "https://a.example")
        XCTAssertEqual(renamed?.dateAdded, item.dateAdded)
    }

    func testAnEmptyRenameIsIgnored() throws {
        let store = makeStore()
        let item = try store.addBookmark(url: "https://a.example", title: "A")

        try store.rename(id: item.id, title: "   ")

        XCTAssertEqual(store.children(of: nil).first?.title, "A")
    }

    func testMovePutsAnItemIntoAnotherFolderAndBackToTheTop() throws {
        let store = makeStore()
        let folder = try store.addFolder(title: "Reading")
        let item = try store.addBookmark(url: "https://a.example", title: "A")

        try store.move(id: item.id, toParent: folder.id)
        XCTAssertEqual(store.children(of: folder.id).map(\.id), [item.id])
        XCTAssertEqual(store.children(of: nil).map(\.id), [folder.id])

        try store.move(id: item.id, toParent: nil)
        XCTAssertEqual(store.children(of: nil).map(\.id), [folder.id, item.id])
        XCTAssertTrue(store.children(of: folder.id).isEmpty)
    }

    func testAFolderCannotMoveIntoItselfOrItsOwnDescendant() throws {
        let store = makeStore()
        let outer = try store.addFolder(title: "Outer")
        let inner = try store.addFolder(title: "Inner", parentId: outer.id)
        let deepest = try store.addFolder(title: "Deepest", parentId: inner.id)

        try store.move(id: outer.id, toParent: outer.id)
        try store.move(id: outer.id, toParent: inner.id)
        try store.move(id: outer.id, toParent: deepest.id)

        XCTAssertNil(outer.parentId)
        XCTAssertEqual(store.children(of: nil).map(\.id), [outer.id])
        XCTAssertEqual(store.children(of: outer.id).map(\.id), [inner.id])
        XCTAssertEqual(store.children(of: inner.id).map(\.id), [deepest.id])
    }

    func testAMoveToAMissingFolderLeavesTheItemAtTheTop() throws {
        let store = makeStore()
        let folder = try store.addFolder(title: "Reading")
        let item = try store.addBookmark(url: "https://a.example", title: "A", parentId: folder.id)

        try store.move(id: item.id, toParent: "not-a-folder")

        XCTAssertEqual(store.children(of: nil).map(\.id), [folder.id, item.id])
        XCTAssertTrue(store.children(of: folder.id).isEmpty)
    }

    /// F41: a caller that was promised a folder gets an error instead of a
    /// silent move to the top level.
    func testAMoveValidatingAMissingFolderThrowsAndKeepsTheEntry() throws {
        let store = makeStore()
        let folder = try store.addFolder(title: "Reading")
        let item = try store.addBookmark(url: "https://a.example", title: "A")
        try store.delete(id: folder.id)

        XCTAssertThrowsError(try store.move(id: item.id, toParent: folder.id, validatingParent: true))
        XCTAssertNil(store.children(of: nil).first?.parentId)
        XCTAssertEqual(store.children(of: nil).map(\.id), [item.id])

        // A nil parent is an explicit top-level destination and stays valid.
        try store.move(id: item.id, toParent: nil, validatingParent: true)
        XCTAssertNil(store.children(of: nil).first?.parentId)
    }

    /// A moved entry lands at the end of its destination, not in the array
    /// slot it held before (A precedes B in the file, so it follows B).
    func testAMoveAppendsTheEntryToTheDestination() throws {
        let store = makeStore()
        let a = try store.addBookmark(url: "https://a.example", title: "A")
        let folder = try store.addFolder(title: "Reading")
        let b = try store.addBookmark(url: "https://b.example", title: "B", parentId: folder.id)

        try store.move(id: a.id, toParent: folder.id)

        XCTAssertEqual(store.children(of: folder.id).map(\.id), [b.id, a.id])
        XCTAssertEqual(store.children(of: nil).map(\.id), [folder.id])
    }

    /// A write that cannot land reports it; nothing claims a save that did
    /// not happen.
    func testAFailedWriteThrows() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: directory) }
        // A file where the store needs a directory: creating it and writing
        // the file both fail.
        let blocker = directory.appendingPathComponent("blocker")
        try Data("not a directory".utf8).write(to: blocker)
        let store = LocalBookmarksStore(fileURL: blocker.appendingPathComponent("bookmarks.json"))

        XCTAssertThrowsError(try store.addBookmark(url: "https://a.example", title: "A"))
        XCTAssertThrowsError(try store.addFolder(title: "Reading"))
        XCTAssertTrue(store.children(of: nil).isEmpty)
    }

    // MARK: - Deleting

    func testDeletingAFolderTakesEveryDescendant() throws {
        let store = makeStore()
        let outer = try store.addFolder(title: "Outer")
        let inner = try store.addFolder(title: "Inner", parentId: outer.id)
        try store.addBookmark(url: "https://a.example", title: "A", parentId: inner.id)
        let other = try store.addBookmark(url: "https://b.example", title: "B")

        try store.delete(id: outer.id)

        XCTAssertEqual(store.children(of: nil).map(\.id), [other.id])
        XCTAssertTrue(store.children(of: inner.id).isEmpty)
    }

    func testDeletingABookmarkKeepsTheFolder() throws {
        let store = makeStore()
        let folder = try store.addFolder(title: "Reading")
        let item = try store.addBookmark(url: "https://a.example", title: "A", parentId: folder.id)

        try store.delete(id: item.id)

        XCTAssertEqual(store.children(of: nil).map(\.id), [folder.id])
        XCTAssertTrue(store.children(of: folder.id).isEmpty)
    }

    // MARK: - File

    func testTwoStoresOnOneFileReadItBeforeWriting() throws {
        let file = makeFile()
        let app = LocalBookmarksStore(fileURL: file)
        let extensionStore = LocalBookmarksStore(fileURL: file)

        let fromApp = try app.addBookmark(url: "https://a.example", title: "A")
        let fromExtension = try extensionStore.addBookmark(url: "https://b.example", title: "B")

        XCTAssertEqual(app.children(of: nil).map(\.id), [fromApp.id, fromExtension.id])
    }

    func testACorruptedFileReadsAsEmptyAndCanBeWrittenAgain() throws {
        let file = makeFile()
        try? FileManager.default.createDirectory(
            at: file.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try? Data("not json".utf8).write(to: file)
        let store = LocalBookmarksStore(fileURL: file)

        XCTAssertTrue(store.children(of: nil).isEmpty)

        let item = try store.addBookmark(url: "https://a.example", title: "A")
        XCTAssertEqual(store.children(of: nil).map(\.id), [item.id])
    }

    func testBrokenEntriesAreSkippedAndUnknownParentsGoToTheTop() {
        let file = makeFile()
        try? FileManager.default.createDirectory(
            at: file.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        let contents: [String: Any] = [
            "version": 1,
            "items": [
                ["id": "folder", "kind": "folder", "title": "Reading", "dateAdded": 1],
                ["id": "page", "kind": "bookmark", "title": "Page", "url": "https://a.example",
                 "parentId": "folder", "dateAdded": 2],
                ["id": "page", "kind": "bookmark", "title": "Duplicate id", "url": "https://b.example",
                 "dateAdded": 3],
                ["id": "unknown", "kind": "separator", "title": "?", "dateAdded": 4],
                ["kind": "bookmark", "title": "No id", "url": "https://c.example", "dateAdded": 5],
                ["id": "orphan", "kind": "bookmark", "title": "Orphan", "url": "https://d.example",
                 "parentId": "gone", "dateAdded": 6],
            ],
        ]
        let data = try? JSONSerialization.data(withJSONObject: contents)
        try? data?.write(to: file)
        let store = LocalBookmarksStore(fileURL: file)

        XCTAssertEqual(store.children(of: "folder").map(\.id), ["page"])
        XCTAssertEqual(store.children(of: nil).map(\.id), ["folder", "orphan"])
        XCTAssertEqual(store.bookmark(forURL: "https://d.example")?.parentId, nil)
    }

    func testBookmarkForURLIgnoresFoldersAndWhitespace() throws {
        let store = makeStore()
        let item = try store.addBookmark(url: "https://a.example", title: "A")
        try store.addFolder(title: "Reading")

        XCTAssertEqual(store.bookmark(forURL: " https://a.example ")?.id, item.id)
        XCTAssertTrue(store.isBookmarked(url: "https://a.example"))
        XCTAssertFalse(store.isBookmarked(url: "https://b.example"))
    }

    // MARK: - Moving with an index

    func testMoveWithAnIndexPlacesTheEntryAmongItsNewSiblings() throws {
        let store = makeStore()
        let folder = try store.addFolder(title: "F", parentId: nil)
        let a = try store.addBookmark(url: "https://a.example", title: "A", parentId: folder.id)
        try store.addBookmark(url: "https://b.example", title: "B", parentId: folder.id)
        let c = try store.addBookmark(url: "https://c.example", title: "C")

        try store.move(id: c.id, toParent: folder.id, index: 1)
        XCTAssertEqual(store.children(of: folder.id).map(\.title), ["A", "C", "B"])

        try store.move(id: a.id, toParent: folder.id, index: 99)
        XCTAssertEqual(store.children(of: folder.id).map(\.title), ["C", "B", "A"])
    }

    func testTheTreeMirrorsTheFile() throws {
        let store = makeStore()
        let folder = try store.addFolder(title: "F", parentId: nil)
        try store.addBookmark(url: "https://a.example", title: "A", parentId: folder.id)
        try store.addBookmark(url: "https://b.example", title: "B")

        let tree = store.tree()

        XCTAssertEqual(tree.map(\.title), ["F", "B"])
        XCTAssertEqual(tree.first?.children.map(\.title), ["A"])
        XCTAssertEqual(tree.first?.kind, .folder)
    }

    // MARK: - Source switches

    func testZenIsEffectiveOnlyWithAnAccount() {
        XCTAssertTrue(BookmarksSource.isEffective(.zen, enabled: true, isSignedIn: true, isDemo: false))
        XCTAssertFalse(BookmarksSource.isEffective(.zen, enabled: true, isSignedIn: false, isDemo: false))
        XCTAssertTrue(BookmarksSource.isEffective(.zen, enabled: true, isSignedIn: false, isDemo: true))
        XCTAssertFalse(BookmarksSource.isEffective(.zen, enabled: false, isSignedIn: true, isDemo: false))
        XCTAssertTrue(BookmarksSource.isEffective(.local, enabled: true, isSignedIn: false, isDemo: false))
    }

    func testCustomIsOnAndZenOffByDefaultAndBothPersist() {
        let preferences = BookmarksTestPreferences()
        let model = makeSettingsModel(preferences)
        XCTAssertTrue(model.bookmarksCustomEnabled)
        XCTAssertFalse(model.bookmarksZenEnabled)

        model.bookmarksZenEnabled = true
        model.bookmarksCustomEnabled = false

        XCTAssertTrue(preferences.bool(BookmarksSaving.zenEnabledKey, scope: .appGroup))
        XCTAssertFalse(preferences.bool(BookmarksSaving.customEnabledKey, scope: .appGroup))
        let reloaded = makeSettingsModel(preferences)
        XCTAssertTrue(reloaded.bookmarksZenEnabled)
        XCTAssertFalse(reloaded.bookmarksCustomEnabled)
    }

    func testTheOldZenChoiceTurnsZenOnAndCustomOff() {
        let preferences = BookmarksTestPreferences()
        preferences.setString(BookmarksSource.zen.rawValue, PreferenceKeys.bookmarksSource, scope: .appGroup)

        let model = makeSettingsModel(preferences)

        XCTAssertTrue(model.bookmarksZenEnabled)
        XCTAssertFalse(model.bookmarksCustomEnabled)
    }

    func testDestinationsRoundTripThroughStorage() {
        let values = [
            BookmarkDestination(source: .local),
            BookmarkDestination(source: .local, folderId: "abc"),
            BookmarkDestination(source: .zen),
            BookmarkDestination(source: .zen, folderId: "f:1"),
        ]
        for value in values {
            XCTAssertEqual(BookmarkDestination(storageValue: value.storageValue), value)
        }
        XCTAssertEqual(BookmarkDestination(source: .zen, folderId: "mobile"), BookmarkDestination(source: .zen))
    }

    private func makeSettingsModel(_ preferences: BookmarksTestPreferences) -> SettingsModel {
        SettingsModel(
            searchEngine: BookmarksTestSearchEngine(),
            preferences: preferences,
            signerOut: BookmarksTestSignerOut()
        )
    }
}

@MainActor
private final class BookmarksTestPreferences: PreferencesStoring {
    nonisolated init() {}

    private var strings: [String: String] = [:]
    private var bools: [String: Bool] = [:]
    private var objects: Set<String> = []

    private func scoped(_ key: String, _ scope: PreferenceScope) -> String {
        "\(scope == .standard ? "standard" : "appGroup").\(key)"
    }

    func string(_ key: String, scope: PreferenceScope) -> String? { strings[scoped(key, scope)] }
    func bool(_ key: String, scope: PreferenceScope) -> Bool { bools[scoped(key, scope)] ?? false }
    func hasObject(_ key: String, scope: PreferenceScope) -> Bool { objects.contains(scoped(key, scope)) }

    func setString(_ value: String?, _ key: String, scope: PreferenceScope) {
        let id = scoped(key, scope)
        strings[id] = value
        if value != nil { objects.insert(id) } else { objects.remove(id) }
    }

    func setBool(_ value: Bool, _ key: String, scope: PreferenceScope) {
        let id = scoped(key, scope)
        bools[id] = value
        objects.insert(id)
    }

    func remove(_ key: String, scope: PreferenceScope) {
        strings[scoped(key, scope)] = nil
        bools[scoped(key, scope)] = nil
        objects.remove(scoped(key, scope))
    }
}

@MainActor
private final class BookmarksTestSearchEngine: SearchEngineProviding {
    nonisolated init() {}

    var current: ZenCompanion.SearchEngine = .duckDuckGo
    var custom: [ZenCompanion.SearchEngine] = []
}

@MainActor
private final class BookmarksTestSignerOut: SessionSigningOut {
    nonisolated init() {}

    func signOut() {}
}
