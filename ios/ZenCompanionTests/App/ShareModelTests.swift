import XCTest

@testable import ZenCompanion

@MainActor
final class ShareModelTests: XCTestCase {
    private func space(_ id: String, folders: [ZenCompanion.ZenFolder] = []) -> ZenCompanion.ZenSpace {
        ZenCompanion.ZenSpace(
            id: id,
            name: id,
            pinned: folders.map { .folder($0) }
        )
    }

    private func snapshot(
        _ spaces: [ZenCompanion.ZenSpace],
        capability: ZenCompanion.NormalTabsCapability = .absent
    ) -> ZenCompanion.ZenSnapshot {
        ZenCompanion.ZenSnapshot(
            spaces: spaces,
            normalTabsCapability: capability,
            fetchedAt: Date(timeIntervalSince1970: 0)
        )
    }

    private func makeModel(
        session: FakeShareSession,
        url: URL? = URL(string: "https://example.com"),
        pageTitle: String = "Example"
    ) -> ZenCompanion.ShareModel {
        ZenCompanion.ShareModel(session: session, pageTitle: pageTitle, url: url, sleep: { _ in })
    }

    func testCachedSnapshotStartsInPick() async {
        let space = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space]),
            fresh: snapshot([space])
        )
        let model = makeModel(session: session)

        await model.bootstrap()

        XCTAssertEqual(model.phase, .pick)
        XCTAssertEqual(model.spaces.map(\.id), ["s1"])
        XCTAssertEqual(model.destination, ZenCompanion.PinDestination(spaceId: "s1"))
    }

    func testEmptyFreshSnapshotIsIgnored() async {
        let cached = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([cached]),
            fresh: snapshot([])
        )
        let model = makeModel(session: session)

        await model.bootstrap()

        XCTAssertEqual(model.spaces.map(\.id), ["s1"])
        XCTAssertEqual(model.phase, .pick)
    }

    /// No cache and no synced spaces: the sheet explains instead of spinning.
    func testNoCacheAndNoSpacesFailsInsteadOfSpinning() async {
        let session = FakeShareSession(signedIn: true, cached: nil, fresh: snapshot([]))
        let model = makeModel(session: session)

        await model.bootstrap()

        XCTAssertEqual(model.phase, .failed)
        XCTAssertEqual(model.error, "no spaces")
    }

    /// A refresh landing mid-save keeps the sheet in `.saving`, and a second
    /// tap while saving writes nothing.
    func testRefreshAndSecondTapDuringSaveDoNotSaveTwice() async {
        let space = space("s1")
        let session = FakeShareSession(signedIn: true, cached: snapshot([space]), fresh: snapshot([space]))
        let model = makeModel(session: session)
        await model.bootstrap()

        var phaseAfterRefresh: ZenCompanion.ShareModel.Phase?
        session.duringAddTab = {
            await model.refreshSpaces()
            phaseAfterRefresh = model.phase
            await model.save()
        }
        await model.save()

        XCTAssertEqual(phaseAfterRefresh, .saving)
        XCTAssertEqual(session.added.count, 1)
        XCTAssertEqual(model.phase, .saved)
    }

    /// A refresh that lands after a failed write must not hide the failure.
    ///
    /// The cached snapshot shows the picker before the bootstrap refresh
    /// returns, so a fast tap can fail the write while that refresh is still
    /// in flight. Re-enabling `.pick` there dropped the error line.
    func testRefreshAfterAFailedSaveKeepsTheError() async {
        let space = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space]),
            fresh: snapshot([space])
        )
        let model = makeModel(session: session)
        await model.bootstrap()

        session.failAddTab = true
        await model.save()
        XCTAssertEqual(model.phase, .failed)

        await model.refreshSpaces()

        XCTAssertEqual(model.phase, .failed)
        XCTAssertNotNil(model.error)
    }

    func testVanishedFolderFallsBackToSpaceRoot() async {
        let withFolder = space("s1", folders: [ZenCompanion.ZenFolder(id: "gone", name: "Gone")])
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([withFolder]),
            fresh: snapshot([withFolder])
        )
        let model = makeModel(session: session)
        await model.bootstrap()
        model.selectDestination(ZenCompanion.PinDestination(spaceId: "s1", folderId: "gone"))
        XCTAssertEqual(model.destination.folderId, "gone")

        session.fresh = snapshot([space("s1")])
        await model.refreshSpaces()

        XCTAssertEqual(model.destination, ZenCompanion.PinDestination(spaceId: "s1"))
    }

    func testSaveAddsTabAndFinishesAfterSleep() async {
        let space = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space]),
            fresh: snapshot([space])
        )
        let model = makeModel(
            session: session,
            url: URL(string: "https://example.com/page"),
            pageTitle: "Page"
        )
        await model.bootstrap()

        await model.save()

        XCTAssertEqual(model.phase, .saved)
        XCTAssertEqual(session.added.count, 1)
        XCTAssertEqual(session.added[0].url, URL(string: "https://example.com/page"))
        XCTAssertEqual(session.added[0].title, "Page")
        XCTAssertEqual(session.added[0].spaceId, "s1")
        XCTAssertEqual(session.lastSpace, "s1")
        XCTAssertTrue(model.didFinish)
    }

    func testNormalSaveIgnoresFolderAndShowsFallbackNotice() async {
        let space = space("s1", folders: [ZenCompanion.ZenFolder(id: "folder-1", name: "Folder")])
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space], capability: .enabled),
            fresh: snapshot([space], capability: .enabled),
            saveKind: .normal,
            fallBackToPinned: true
        )
        let model = makeModel(
            session: session,
            url: URL(string: "https://example.com/page"),
            pageTitle: "Page"
        )
        await model.bootstrap()

        XCTAssertTrue(model.hideFolders)
        model.selectDestination(ZenCompanion.PinDestination(spaceId: "s1", folderId: "folder-1"))
        XCTAssertEqual(model.destination, ZenCompanion.PinDestination(spaceId: "s1"))

        await model.save()

        XCTAssertEqual(model.phase, .saved)
        XCTAssertTrue(model.savedAsPinnedFallback)
        XCTAssertEqual(session.added.count, 1)
        XCTAssertEqual(session.added[0].kind, .normal)
        XCTAssertNil(session.added[0].folderId)
        XCTAssertTrue(model.didFinish)
    }

    func testPerShareNormalChoiceSavesNormalAndLeavesTheSavedDefaultAlone() async {
        let space = space("s1", folders: [ZenCompanion.ZenFolder(id: "folder-1", name: "Folder")])
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space], capability: .enabled),
            fresh: snapshot([space], capability: .enabled),
            saveKind: .pinned
        )
        let model = makeModel(session: session)
        await model.bootstrap()

        XCTAssertTrue(model.allowsNormalTabs)
        model.selectDestination(ZenCompanion.PinDestination(spaceId: "s1", folderId: "folder-1"))
        model.selectSaveKind(.normal)

        XCTAssertEqual(model.saveKind, .normal)
        XCTAssertEqual(model.destination, ZenCompanion.PinDestination(spaceId: "s1"))

        await model.save()

        XCTAssertEqual(session.added.count, 1)
        XCTAssertEqual(session.added[0].kind, .normal)
        XCTAssertNil(session.added[0].folderId)

        // The next share starts from the persisted setting again.
        let next = makeModel(session: session)
        await next.bootstrap()
        XCTAssertEqual(next.saveKind, .pinned)
    }

    func testPinnedOverrideForOneShareDoesNotChangeTheSavedDefault() async {
        let space = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space], capability: .enabled),
            fresh: snapshot([space], capability: .enabled),
            saveKind: .normal
        )
        let model = makeModel(session: session)
        await model.bootstrap()
        XCTAssertEqual(model.saveKind, .normal)

        model.selectSaveKind(.pinned)
        XCTAssertEqual(model.saveKind, .pinned)

        await model.save()

        XCTAssertEqual(session.added.first?.kind, .pinned)
        let next = makeModel(session: session)
        await next.bootstrap()
        XCTAssertEqual(next.saveKind, .normal)
    }

    /// Without a proven normal-tabs capability the sheet must not offer or
    /// write normal records, even if the stored default says normal.
    func testCapabilityDisabledForcesPinnedAndHidesTheChoice() async {
        let space = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space], capability: .disabled),
            fresh: snapshot([space], capability: .disabled),
            saveKind: .normal
        )
        let model = makeModel(session: session)
        await model.bootstrap()

        XCTAssertFalse(model.allowsNormalTabs)
        XCTAssertEqual(model.saveKind, .pinned)

        model.selectSaveKind(.normal)
        XCTAssertEqual(model.saveKind, .pinned)

        await model.save()
        XCTAssertEqual(session.added.first?.kind, .pinned)
    }

    /// The common older-browser case: no readable prefs record at all still
    /// writes pinned, even when the stored default says normal.
    func testAbsentCapabilitySavesPinnedEvenWhenTheSavedDefaultIsNormal() async {
        let space = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space], capability: .absent),
            fresh: snapshot([space], capability: .absent),
            saveKind: .normal
        )
        let model = makeModel(session: session)
        await model.bootstrap()

        XCTAssertFalse(model.allowsNormalTabs)
        XCTAssertEqual(model.saveKind, .pinned)

        await model.save()
        XCTAssertEqual(session.added.first?.kind, .pinned)
    }

    /// A capability that arrives with the fresh snapshot applies the saved
    /// default, but never replaces a choice the user already made.
    func testFreshCapabilityAppliesTheSavedDefaultUnlessTheUserChose() async {
        let space = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space], capability: .absent),
            fresh: snapshot([space], capability: .enabled),
            saveKind: .normal
        )
        let model = makeModel(session: session)
        XCTAssertFalse(model.allowsNormalTabs)
        XCTAssertEqual(model.saveKind, .pinned)

        await model.bootstrap()

        XCTAssertTrue(model.allowsNormalTabs)
        XCTAssertEqual(model.saveKind, .normal)

        model.selectSaveKind(.pinned)
        session.fresh = snapshot([space], capability: .enabled)
        await model.refreshSpaces()

        XCTAssertEqual(model.saveKind, .pinned)
    }

    /// A capability downgrade must not throw away a folder the user picked
    /// while normal tabs were still allowed.
    func testCapabilityDowngradeKeepsThePickedFolder() async {
        let space = space("s1", folders: [ZenCompanion.ZenFolder(id: "folder-1", name: "Folder")])
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space], capability: .enabled),
            fresh: snapshot([space], capability: .enabled)
        )
        let model = makeModel(session: session)
        await model.bootstrap()
        model.selectDestination(ZenCompanion.PinDestination(spaceId: "s1", folderId: "folder-1"))
        XCTAssertEqual(model.destination.folderId, "folder-1")

        session.fresh = snapshot([space], capability: .disabled)
        await model.refreshSpaces()

        XCTAssertFalse(model.allowsNormalTabs)
        XCTAssertEqual(model.saveKind, .pinned)
        XCTAssertEqual(model.destination, ZenCompanion.PinDestination(spaceId: "s1", folderId: "folder-1"))
    }

    func testSaveWithNoSpacesFailsWithoutWrite() async {
        let session = FakeShareSession(
            signedIn: true,
            cached: nil,
            fresh: snapshot([])
        )
        let model = makeModel(session: session)
        await model.bootstrap()

        await model.save()

        XCTAssertEqual(model.phase, .failed)
        XCTAssertEqual(model.error, "no spaces")
        XCTAssertTrue(session.added.isEmpty)
        XCTAssertNil(session.lastSpace)
    }

    func testHttpOnlyShareURLs() {
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: URL(string: "https://example.com")!),
            URL(string: "https://example.com")
        )
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: URL(string: "HTTP://EXAMPLE.COM")!),
            URL(string: "HTTP://EXAMPLE.COM")
        )
        XCTAssertNil(ZenCompanion.ShareLink.httpURL(from: URL(string: "file:///tmp/x")!))
        XCTAssertNil(ZenCompanion.ShareLink.httpURL(from: URL(string: "javascript:alert(1)")!))
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: " https://ok.example " as NSString),
            URL(string: "https://ok.example")
        )
    }

    func testSharedTextKeepsALinkInTheMiddle() {
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: "look at this https://example.com/a nice" as NSString),
            URL(string: "https://example.com/a")
        )
    }

    func testSharedTextTakesTheFirstOfTwoLinks() {
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(
                from: "https://first.example/a and https://second.example/b" as NSString
            ),
            URL(string: "https://first.example/a")
        )
    }

    func testSharedTextWithoutALinkHasNone() {
        XCTAssertNil(ZenCompanion.ShareLink.httpURL(from: "nothing to see here" as NSString))
        XCTAssertNil(ZenCompanion.ShareLink.httpURL(from: "write to hi@example.com" as NSString))
        XCTAssertNil(ZenCompanion.ShareLink.httpURL(from: "file:///tmp/x" as NSString))
    }

    func testSharedLinkEndingASentenceOrSittingInBrackets() {
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: "read https://example.com/a. now" as NSString),
            URL(string: "https://example.com/a")
        )
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: "read (https://example.com/b) now" as NSString),
            URL(string: "https://example.com/b")
        )
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: "(https://example.com/b)" as NSString),
            URL(string: "https://example.com/b")
        )
        // Only the unmatched bracket goes; the pair inside the path stays.
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(
                from: "(https://en.wikipedia.org/wiki/Function_(mathematics))" as NSString
            ),
            URL(string: "https://en.wikipedia.org/wiki/Function_(mathematics)")
        )
    }

    /// A sentence mark right after the address never belongs to it, but a
    /// query or a trailing slash does.
    func testSharedLinkKeepsQueryAndTrailingSlash() {
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: "see https://example.com/a?b=c." as NSString),
            URL(string: "https://example.com/a?b=c")
        )
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: "https://example.com/path/" as NSString),
            URL(string: "https://example.com/path/")
        )
    }

    func testSharedLinkInQuotesOrFollowedByPunctuation() {
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: "he said \"https://example.com/q\"" as NSString),
            URL(string: "https://example.com/q")
        )
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: "look (https://example.com/r)." as NSString),
            URL(string: "https://example.com/r")
        )
    }

    /// A mark the sentence added inside its quotes is the address's own.
    func testSharedLinkInQuotesKeepsItsOwnMark() {
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(
                from: "he said \"https://example.com/search?q=wow!\"" as NSString
            ),
            URL(string: "https://example.com/search?q=wow!")
        )
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: "\"https://example.com/search?q=wow!\"" as NSString),
            URL(string: "https://example.com/search?q=wow!")
        )
    }

    /// A Unicode domain has a host, so iOS keeps the link too; Foundation
    /// stores the domain in its punycode form.
    func testSharedLinkWithUnicodeDomainIsAccepted() {
        let url = ZenCompanion.ShareLink.httpURL(from: "https://bücher.example/a" as NSString)
        XCTAssertEqual(url?.path, "/a")
        XCTAssertFalse(url?.host?.isEmpty ?? true)

        let withPort = ZenCompanion.ShareLink.httpURL(from: "https://bücher.example:8080/a" as NSString)
        XCTAssertEqual(withPort?.path, "/a")
        XCTAssertEqual(withPort?.port, 8080)
        XCTAssertFalse(withPort?.host?.isEmpty ?? true)
    }

    /// A port that is not digits makes the address no link at all.
    func testSharedLinkWithAnInvalidPortIsSkipped() {
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(
                from: "https://example.com:bad/a https://valid.example/b" as NSString
            ),
            URL(string: "https://valid.example/b")
        )
        XCTAssertNil(ZenCompanion.ShareLink.httpURL(from: "https://example.com:bad/a" as NSString))
    }

    /// A long run of closing brackets is dropped without a recount per mark.
    func testManyTrailingBracketsAreDropped() {
        let text = "https://example.com/a" + String(repeating: ")", count: 100_000)
        XCTAssertEqual(
            ZenCompanion.ShareLink.httpURL(from: text as NSString),
            URL(string: "https://example.com/a")
        )
    }

    func testHeadlineTitlePrefersPageTitleThenHost() {
        let url = URL(string: "https://pin.example/page")!
        XCTAssertEqual(ZenCompanion.ShareLink.headlineTitle(pageTitle: "Pinned Page", url: url), "Pinned Page")
        XCTAssertEqual(ZenCompanion.ShareLink.headlineTitle(pageTitle: "pin.example", url: url), "pin.example")
        XCTAssertEqual(ZenCompanion.ShareLink.headlineTitle(pageTitle: "  ", url: url), "pin.example")
        XCTAssertEqual(
            ZenCompanion.ShareLink.headlineTitle(pageTitle: "", url: URL(string: "https://example.com/path")),
            "example.com"
        )
        XCTAssertEqual(
            ZenCompanion.ShareLink.headlineTitle(pageTitle: "https://pin.example/page/", url: url),
            "pin.example"
        )
    }

    func testSaveReplacesUrlShapedTitleWithResolvedPageTitle() async {
        let space = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space]),
            fresh: snapshot([space])
        )
        let model = ZenCompanion.ShareModel(
            session: session,
            pageTitle: "https://pin.example/page/",
            url: URL(string: "https://pin.example/page"),
            sleep: { _ in },
            titleResolver: { _, _ in "Pinned Page" }
        )
        await model.resolveSharedTitle()
        XCTAssertEqual(model.pageTitle, "Pinned Page")
        XCTAssertEqual(model.headlineTitle, "Pinned Page")

        await model.bootstrap()
        await model.save()

        XCTAssertEqual(session.added.first?.title, "Pinned Page")
    }

    func testSaveFallsBackToHostWhenTheOnlyNameIsTheUrl() async {
        let space = space("s1")
        let session = FakeShareSession(
            signedIn: true,
            cached: snapshot([space]),
            fresh: snapshot([space])
        )
        let model = makeModel(
            session: session,
            url: URL(string: "https://pin.example/page"),
            pageTitle: "https://pin.example/page"
        )
        await model.bootstrap()
        await model.save()

        XCTAssertEqual(session.added.first?.title, "pin.example")
    }

    func testSignedOutSkipsRefresh() async {
        let session = FakeShareSession(
            signedIn: false,
            cached: snapshot([space("s1")]),
            fresh: snapshot([space("s1")])
        )
        let model = makeModel(session: session)

        await model.bootstrap()

        XCTAssertEqual(model.phase, .signedOut)
        XCTAssertEqual(session.refreshCount, 0)
        XCTAssertTrue(model.spaces.isEmpty)
    }

    // MARK: - Bookmarks

    /// Signed out, "Add to Bookmarks" still works: it opens the bookmark
    /// picker at the last destination, saves there and closes the sheet on
    /// the same beat as a save.
    func testBookmarkSaveWorksSignedOutAndCloses() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        let model = makeModel(
            session: session,
            url: URL(string: "https://example.com/page"),
            pageTitle: "Page"
        )

        model.startBookmark()
        XCTAssertTrue(model.isPickingBookmark)
        XCTAssertEqual(model.bookmarkDestination, ZenCompanion.BookmarkDestination(source: .local))
        XCTAssertFalse(model.bookmarkPickerReturnsToSpaces, "signed out, Cancel closes the sheet")
        await model.saveBookmark()

        XCTAssertEqual(model.phase, .saved)
        XCTAssertTrue(model.bookmarkSaved)
        XCTAssertFalse(model.bookmarkAlreadySaved)
        XCTAssertEqual(session.bookmarked.map(\.url), ["https://example.com/page"])
        XCTAssertEqual(session.bookmarked.map(\.title), ["Page"])
        XCTAssertTrue(model.didFinish)
    }

    /// A bookmark save is remembered: the next share opens on the bookmarks.
    func testTheNextShareOpensWhereTheLastOneWent() async {
        let space = space("s1")
        let session = FakeShareSession(signedIn: true, cached: snapshot([space]), fresh: snapshot([space]))
        let first = makeModel(session: session, url: URL(string: "https://example.com/a"))
        await first.bootstrap()
        first.restoreLastMode()
        XCTAssertFalse(first.isPickingBookmark, "a first share opens on Pin")

        first.startBookmark()
        await first.saveBookmark()
        XCTAssertTrue(session.lastWasBookmark)

        let second = makeModel(session: session, url: URL(string: "https://example.com/b"))
        await second.bootstrap()
        second.restoreLastMode()
        XCTAssertTrue(second.isPickingBookmark)
    }

    /// Opened on the bookmarks before the page title came in, the untouched
    /// field takes the title once it arrives; an edited one keeps the edit.
    func testTheTitleFieldFollowsALateTitleUntilEdited() {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"), pageTitle: "")
        model.startBookmark()
        let early = model.bookmarkTitle

        model.pageTitle = "Late Title"
        model.followResolvedTitle()
        XCTAssertNotEqual(early, "Late Title")
        XCTAssertEqual(model.bookmarkTitle, "Late Title")

        model.bookmarkTitle = "Mine"
        model.pageTitle = "Other"
        model.followResolvedTitle()
        XCTAssertEqual(model.bookmarkTitle, "Mine")
    }

    /// Switching back to Pin and pinning makes Pin the start again.
    func testPinningAfterABookmarkMakesPinTheStartAgain() async {
        let space = space("s1")
        let session = FakeShareSession(signedIn: true, cached: snapshot([space]), fresh: snapshot([space]))
        session.lastWasBookmark = true
        let model = makeModel(session: session)
        await model.bootstrap()
        model.restoreLastMode()
        XCTAssertTrue(model.isPickingBookmark)

        model.cancelBookmark()
        await model.save()

        XCTAssertFalse(session.lastWasBookmark)
    }

    func testThePickedFolderIsWhereTheBookmarkGoes() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.sources = [.local, .zen]
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        model.startBookmark()
        model.selectBookmarkDestination(ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"))
        await model.saveBookmark()

        XCTAssertEqual(session.bookmarked.first?.destination, ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"))
        XCTAssertEqual(model.bookmarkSources, [.local, .zen])
    }

    func testNoSourceOnHidesBookmarks() {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.sources = []
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        XCTAssertFalse(model.offersBookmarks)
        model.startBookmark()
        XCTAssertFalse(model.isPickingBookmark)
    }

    func testAlreadyBookmarkedPageSaysSo() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.bookmarkResult = .alreadySaved
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        model.startBookmark()
        await model.saveBookmark()

        XCTAssertEqual(model.phase, .saved)
        XCTAssertTrue(model.bookmarkSaved)
        XCTAssertTrue(model.bookmarkAlreadySaved)
        XCTAssertTrue(model.didFinish)
    }

    func testBookmarkFailureShowsTheSheetsError() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.failBookmark = true
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        model.startBookmark()
        await model.saveBookmark()

        XCTAssertEqual(model.phase, .failed)
        XCTAssertEqual(model.error, "no bookmark")
        XCTAssertTrue(model.isPickingBookmark, "the form stays to try again")
        XCTAssertTrue(model.canSaveBookmark)
        XCTAssertFalse(model.bookmarkSaved)
        XCTAssertFalse(model.didFinish)
    }

    // MARK: - The bookmark picker and the spaces request

    /// A spaces refresh that lands while the bookmark picker is up must not
    /// replace the bookmark save state (the extension restores Bookmark mode
    /// while the spaces request is still running).
    func testASpacesRefreshDoesNotReplaceTheBookmarkSaveState() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))
        model.startBookmark()

        model.phase = .bookmarkSaving
        await model.refreshSpaces()
        XCTAssertEqual(model.phase, .bookmarkSaving)
        XCTAssertNil(model.error)

        model.phase = .saved
        await model.refreshSpaces()
        XCTAssertEqual(model.phase, .saved, "the confirmation survives the close delay")
    }

    /// The spaces failure is kept for the Pin view instead of being lost.
    func testAFailedSpacesRefreshShowsWhenThePinViewComesBack() async {
        let session = FakeShareSession(signedIn: true, cached: nil, fresh: snapshot([]))
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))
        model.startBookmark()

        await model.refreshSpaces()
        XCTAssertTrue(model.isPickingBookmark)
        XCTAssertNil(model.error, "the bookmark picker keeps its own state")

        model.cancelBookmark()

        XCTAssertEqual(model.phase, .failed)
        XCTAssertEqual(model.error, "no spaces")
    }

    /// Back from the pin picker in the same share: the folder chosen a moment
    /// ago is still there.
    func testReturningToTheBookmarkPickerKeepsTheChosenFolder() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.sources = [.local, .zen]
        session.trees[.zen] = [zenFolder("f-work", title: "Work")]
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        model.startBookmark()
        model.selectBookmarkDestination(ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"))
        model.cancelBookmark()
        model.startBookmark()

        XCTAssertEqual(
            model.bookmarkDestination,
            ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work")
        )
    }

    /// A place that is gone (no source, no folder) starts over at the
    /// remembered default.
    func testAPlaceThatIsGoneFallsBackToTheDefault() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.sources = [.local, .zen]
        session.trees[.zen] = [zenFolder("f-work", title: "Work")]
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        model.startBookmark()
        model.selectBookmarkDestination(ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"))
        model.cancelBookmark()
        session.trees[.zen] = []
        model.startBookmark()

        XCTAssertEqual(model.bookmarkDestination, ZenCompanion.BookmarkDestination(source: .local))
    }

    /// The Zen refresh removed the selected folder: Save needs a new choice
    /// instead of writing into a folder the account no longer has.
    func testARefreshThatLosesTheSelectedZenFolderRequiresANewChoice() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.sources = [.local, .zen]
        session.trees[.zen] = [zenFolder("f-work", title: "Work")]
        session.zenRefreshResults = [[]]
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        model.startBookmark()
        model.selectBookmarkDestination(ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"))
        try? await Task.sleep(for: .milliseconds(30))

        XCTAssertNil(model.bookmarkDestination)
        XCTAssertFalse(model.canSaveBookmark)
    }

    /// F33: a remembered Zen folder that only the read knows comes back after it.
    func testTheRememberedZenFolderIsRestoredAfterTheFetch() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.sources = [.local, .zen]
        // Before the read nothing is cached, so the remembered `Work` reads as
        // the Zen root; the read is what makes it visible.
        session.defaultDestinations = [
            ZenCompanion.BookmarkDestination(source: .zen),
            ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"),
        ]
        session.zenRefreshResults = [[zenFolder("f-work", title: "Work")]]
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        model.startBookmark()
        XCTAssertEqual(model.bookmarkDestination, ZenCompanion.BookmarkDestination(source: .zen))

        let work = ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work")
        await awaitUntil("the remembered folder came back") { model.bookmarkDestination == work }
        await model.saveBookmark()

        XCTAssertEqual(session.bookmarked.first?.destination, work)
    }

    /// Bounded polling for a task's effect, so a test never asserts after a
    /// fixed sleep.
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

    /// A folder the refresh still has stays selected.
    func testARefreshKeepsAStillValidZenFolder() async {        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.sources = [.local, .zen]
        session.trees[.zen] = [zenFolder("f-work", title: "Work")]
        session.zenRefreshResults = [[zenFolder("f-work", title: "Work")]]
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        model.startBookmark()
        model.selectBookmarkDestination(ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"))
        try? await Task.sleep(for: .milliseconds(30))

        XCTAssertEqual(
            model.bookmarkDestination,
            ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work")
        )
        XCTAssertTrue(model.canSaveBookmark)
    }

    /// Two openings of the picker: the older, slower refresh must not replace
    /// the newer folder list (a deleted folder would come back).
    func testAnOlderZenRefreshCannotReplaceANewerFolderList() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.sources = [.zen]
        session.trees[.zen] = [zenFolder("f-old", title: "Old")]
        session.blocksNextZenRefresh = true
        session.zenRefreshResults = [[zenFolder("f-old", title: "Old")]]
        let model = makeModel(session: session, url: URL(string: "https://example.com/page"))

        model.startBookmark()
        // The first opening's refresh is in flight (and blocked).
        try? await Task.sleep(for: .milliseconds(30))
        XCTAssertEqual(session.zenRefreshStarts, 1)

        model.cancelBookmark()
        session.zenRefreshResults = [[zenFolder("f-new", title: "New")]]
        model.startBookmark()
        try? await Task.sleep(for: .milliseconds(30))
        XCTAssertEqual(model.bookmarkTrees[.zen], [zenFolder("f-new", title: "New")])

        session.releaseZenRefresh()
        try? await Task.sleep(for: .milliseconds(30))

        XCTAssertEqual(
            model.bookmarkTrees[.zen],
            [zenFolder("f-new", title: "New")],
            "the older refresh's list is ignored"
        )
    }

    private func zenFolder(_ id: String, title: String) -> ZenCompanion.BookmarkNode {
        ZenCompanion.BookmarkNode(id: id, kind: .folder, title: title, children: [])
    }

    // MARK: - Already saved

    private let link = "https://example.com/a"

    private func pinned(_ id: String, _ url: String? = nil) -> ZenCompanion.ZenSpace {
        ZenCompanion.ZenSpace(
            id: id,
            name: id,
            pinned: url.map { [.tab(ZenCompanion.ZenTab(id: "t-\(id)", url: $0, title: "T"))] } ?? []
        )
    }

    private func bookmark(_ url: String) -> ZenCompanion.BookmarkNode {
        ZenCompanion.BookmarkNode(id: "b", kind: .bookmark, title: "B", url: url)
    }

    func testOnlyTheChosenSpacesPinIsMentioned() async {
        let all = snapshot([pinned("s1"), pinned("s2", link + "/?utm_source=x")])
        let session = FakeShareSession(signedIn: true, cached: all, fresh: all)
        let model = makeModel(session: session, url: URL(string: link))
        await model.bootstrap()

        XCTAssertNil(model.alreadySaved)
        model.selectDestination(ZenCompanion.PinDestination(spaceId: "s2"))
        XCTAssertEqual(model.alreadySaved, .pinned)
        model.selectDestination(ZenCompanion.PinDestination(spaceId: "s1"))
        XCTAssertNil(model.alreadySaved)
    }

    /// The extension reads the link while the spaces are loading already.
    func testALinkThatComesInLateIsLookedUp() async {
        let all = snapshot([pinned("s1", link)])
        let model = makeModel(session: FakeShareSession(signedIn: true, cached: all, fresh: all), url: nil)
        await model.bootstrap()
        XCTAssertNil(model.alreadySaved)
        model.url = URL(string: link)
        XCTAssertEqual(model.alreadySaved, .pinned)
    }

    func testTheFreshSpacesCorrectTheCachedHint() async {
        let session = FakeShareSession(
            signedIn: true, cached: snapshot([pinned("s1")]), fresh: snapshot([pinned("s1", link)])
        )
        let model = makeModel(session: session, url: URL(string: link))
        await model.bootstrap()
        XCTAssertEqual(model.alreadySaved, .pinned)

        session.fresh = snapshot([pinned("s1")])
        await model.refreshSpaces()
        XCTAssertNil(model.alreadySaved)
    }

    /// The refreshed spaces may hold the very tab being saved.
    func testARefreshMidSaveDoesNotCallTheNewTabADuplicate() async {
        let before = snapshot([pinned("s1")])
        let session = FakeShareSession(signedIn: true, cached: before, fresh: before)
        let model = makeModel(session: session, url: URL(string: link))
        await model.bootstrap()
        session.duringAddTab = {
            session.fresh = self.snapshot([self.pinned("s1", self.link)])
            await model.refreshSpaces()
            XCTAssertNil(model.alreadySaved)
        }
        await model.save()
        XCTAssertEqual(session.added.count, 1)
        XCTAssertNil(model.alreadySaved)
    }

    func testTheChosenSourcesBookmarkIsMentioned() async {
        let session = FakeShareSession(signedIn: false, cached: nil, fresh: snapshot([]))
        session.sources = [.local, .zen]
        session.trees = [.zen: [
            ZenCompanion.BookmarkNode(id: "f", kind: .folder, title: "F", url: nil, children: [bookmark(link)]),
        ]]
        let model = makeModel(session: session, url: URL(string: link))
        model.startBookmark()
        await model.waitForBookmarkedSources()

        XCTAssertNil(model.alreadySaved)
        model.selectBookmarkDestination(ZenCompanion.BookmarkDestination(source: .zen))
        XCTAssertEqual(model.alreadySaved, .bookmarked)
    }
}

@MainActor
private final class FakeShareSession: ZenCompanion.ShareSessioning {
    struct Added {
        let url: URL
        let title: String
        let spaceId: String
        let folderId: String?
        let kind: ZenCompanion.SaveKind
    }

    var signedIn: Bool
    var cached: ZenCompanion.ZenSnapshot?
    var fresh: ZenCompanion.ZenSnapshot
    var saveKindValue: ZenCompanion.SaveKind
    var fallBackToPinned: Bool
    var lastSpace: String?
    private(set) var added: [Added] = []
    private(set) var refreshCount = 0
    /// Runs inside `addTab`, before it returns, to simulate work landing mid-save.
    var duringAddTab: (() async -> Void)?
    /// When true, `addTab` fails instead of saving.
    var failAddTab = false

    init(
        signedIn: Bool,
        cached: ZenCompanion.ZenSnapshot?,
        fresh: ZenCompanion.ZenSnapshot,
        saveKind: ZenCompanion.SaveKind = .pinned,
        fallBackToPinned: Bool = false
    ) {
        self.signedIn = signedIn
        self.cached = cached
        self.fresh = fresh
        self.saveKindValue = saveKind
        self.fallBackToPinned = fallBackToPinned
        self.lastSpace = nil
    }

    func isSignedIn() -> Bool { signedIn }
    func cachedSnapshot() -> ZenCompanion.ZenSnapshot? { cached }
    func lastSpaceId() -> String? { lastSpace }
    func setLastSpaceId(_ id: String?) { lastSpace = id }
    func refresh() async throws -> ZenCompanion.ZenSnapshot {
        refreshCount += 1
        return fresh
    }
    func addTab(
        url: URL,
        title: String,
        to spaceId: String,
        folderId: String?,
        kind: ZenCompanion.SaveKind
    ) async throws -> ZenCompanion.AddTabOutcome {
        if failAddTab { throw ZenCompanion.SyncError.conflict }
        added.append(Added(url: url, title: title, spaceId: spaceId, folderId: folderId, kind: kind))
        if let hook = duringAddTab {
            duringAddTab = nil
            await hook()
        }
        return fallBackToPinned
            ? ZenCompanion.AddTabOutcome.fallback(recordId: "tab-\(added.count)")
            : ZenCompanion.AddTabOutcome(recordId: "tab-\(added.count)", kind: kind, fellBackToPinned: false)
    }
    func errorText(_ error: Error) -> String { error.localizedDescription }
    func noSpacesErrorText() -> String { "no spaces" }
    func saveKind() -> ZenCompanion.SaveKind { saveKindValue }

    struct Bookmarked: Equatable {
        let url: String
        let title: String
        let destination: ZenCompanion.BookmarkDestination
    }
    var sources: [ZenCompanion.BookmarksSource] = [.local]
    /// One answer per `defaultBookmarkDestination()` call; the last one sticks.
    var defaultDestinations: [ZenCompanion.BookmarkDestination?] = []
    var bookmarkResult: ZenCompanion.BookmarkSaveResult = .saved
    var failBookmark = false
    private(set) var bookmarked: [Bookmarked] = []

    func bookmarkSources() -> [ZenCompanion.BookmarksSource] { sources }
    func bookmarkTree(for source: ZenCompanion.BookmarksSource) -> [ZenCompanion.BookmarkNode] {
        trees[source] ?? []
    }
    var trees: [ZenCompanion.BookmarksSource: [ZenCompanion.BookmarkNode]] = [:]
    /// One result per `refreshZenBookmarks()` call; nil when the list runs out.
    var zenRefreshResults: [[ZenCompanion.BookmarkNode]?] = []
    /// The next refresh waits for `releaseZenRefresh()` before answering.
    var blocksNextZenRefresh = false
    private(set) var zenRefreshStarts = 0
    private var zenRefreshWaiters: [CheckedContinuation<Void, Never>] = []
    func refreshZenBookmarks() async -> [ZenCompanion.BookmarkNode]? {
        zenRefreshStarts += 1
        let result = zenRefreshResults.isEmpty ? nil : zenRefreshResults.removeFirst()
        if blocksNextZenRefresh {
            blocksNextZenRefresh = false
            await withCheckedContinuation { zenRefreshWaiters.append($0) }
        }
        return result
    }
    func releaseZenRefresh() {
        let waiters = zenRefreshWaiters
        zenRefreshWaiters.removeAll()
        waiters.forEach { $0.resume() }
    }
    func defaultBookmarkDestination() -> ZenCompanion.BookmarkDestination? {
        if defaultDestinations.count > 1 { return defaultDestinations.removeFirst() }
        if let last = defaultDestinations.first { return last }
        return sources.first.map { ZenCompanion.BookmarkDestination(source: $0) }
    }

    func saveBookmark(
        url: URL,
        title: String,
        to destination: ZenCompanion.BookmarkDestination
    ) async throws -> ZenCompanion.BookmarkSaveResult {
        if failBookmark { throw ZenCompanion.BookmarksSyncError.readOnly }
        bookmarked.append(Bookmarked(url: url.absoluteString, title: title, destination: destination))
        return bookmarkResult
    }

    func bookmarkErrorText(_ error: Error) -> String { "no bookmark" }
    var lastWasBookmark = false
    func lastShareWasBookmark() -> Bool { lastWasBookmark }
    func setLastShareWasBookmark(_ value: Bool) { lastWasBookmark = value }
}
