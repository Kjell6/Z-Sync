import XCTest

@testable import ZenCompanion

@MainActor
final class SessionModelTests: XCTestCase {
    private func snapshot(isDemo: Bool = false) -> ZenCompanion.AccountSnapshot {
        ZenCompanion.AccountSnapshot(
            email: "a@b.c",
            uid: isDemo ? "demo" : "u1",
            sessionTokenHex: "aa",
            kBHex: "bb",
            isDemo: isDemo
        )
    }

    func testLoadReadsAccountAndRepublishesForShareExtension() {
        let accounts = FakeAccountSession()
        accounts.stored = snapshot()
        let model = SessionModel(
            accounts: accounts,
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )

        model.load()

        XCTAssertEqual(model.account?.uid, "u1")
        XCTAssertEqual(accounts.republishCount, 1)
    }

    func testStoredAccountIsSignedInBeforeLoad() {
        let accounts = FakeAccountSession()
        accounts.stored = snapshot()

        let model = SessionModel(
            accounts: accounts,
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )

        // The first view is built from this model before any `.onAppear` runs:
        // a signed-in reader must never start on the signed-out home.
        XCTAssertEqual(model.account?.uid, "u1")
        XCTAssertEqual(accounts.republishCount, 0, "creating the model only reads the session")
    }

    func testCompleteSignInPersistsAndEntersSession() {
        let accounts = FakeAccountSession()
        let model = SessionModel(
            accounts: accounts,
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )

        let failure = model.completeSignIn(snapshot())

        XCTAssertEqual(model.account?.uid, "u1")
        XCTAssertEqual(accounts.stored?.uid, "u1")
        XCTAssertNil(failure)
    }

    func testCompleteSignInSaveFailureKeepsSessionNil() {
        let accounts = FakeAccountSession()
        accounts.saveError = NSError(domain: "test", code: 1)
        let model = SessionModel(
            accounts: accounts,
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )

        let failure = model.completeSignIn(snapshot())

        XCTAssertNil(model.account)
        XCTAssertNotNil(failure, "the sign-in sheet shows this and stays open")
        XCTAssertNil(accounts.stored)
    }

    func testReloadIfSignedOutShowsAStoredSessionTheScreenMissed() {
        let accounts = FakeAccountSession()
        let model = SessionModel(
            accounts: accounts,
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )
        XCTAssertNil(model.account)

        // The keychain answers now; at launch it did not.
        accounts.stored = snapshot()
        model.reloadIfSignedOut()

        XCTAssertEqual(model.account?.uid, "u1")
    }

    func testSignedOutClearsAccountAndSyncSetupHint() {
        let prefs = FakePreferences()
        prefs.setBool(true, PreferenceKeys.didDismissSyncSetupHint, scope: .standard)
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: prefs,
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )
        model.account = snapshot()

        model.signedOut()

        XCTAssertNil(model.account)
        XCTAssertFalse(prefs.bool(PreferenceKeys.didDismissSyncSetupHint, scope: .standard))
    }

    func testSessionExpiredSignsOutAndExplainsWhy() {
        let signer = FakeSessionSignerOut()
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            signerOut: signer
        )
        model.account = snapshot()

        model.sessionExpired()

        XCTAssertNil(model.account)
        XCTAssertEqual(signer.signOutCount, 1)
        XCTAssertNotNil(model.sessionNotice)
    }

    func testCompleteSignInClearsAnExpiryNotice() {
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            signerOut: FakeSessionSignerOut()
        )
        model.account = snapshot()
        model.sessionExpired()
        XCTAssertNotNil(model.sessionNotice)

        model.completeSignIn(snapshot())

        XCTAssertNil(model.sessionNotice)
        XCTAssertEqual(model.account?.uid, "u1")
    }

    func testSessionExpiredIsIgnoredWhenAlreadySignedOut() {
        let signer = FakeSessionSignerOut()
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            signerOut: signer
        )

        model.sessionExpired()

        XCTAssertEqual(signer.signOutCount, 0)
        XCTAssertNil(model.sessionNotice)
    }

    func testSessionExpiredIsIgnoredInDemo() {
        let signer = FakeSessionSignerOut()
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            signerOut: signer
        )
        model.account = snapshot(isDemo: true)

        model.sessionExpired()

        XCTAssertEqual(signer.signOutCount, 0)
        XCTAssertNil(model.sessionNotice)
        XCTAssertEqual(model.account?.isDemo, true)
    }

    /// The mini-browser belongs to the phone, not to the account: signing out
    /// keeps its open pages (kept ones included) and its history.
    func testSigningOutKeepsTheBrowsersPagesAndHistory() {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: folder) }
        let preferences = FakePreferences()
        let pages = OpenPagesStore(
            directory: folder.appendingPathComponent("OpenPages", isDirectory: true),
            preferences: preferences,
            makeModel: { MiniBrowserModel(initialURL: $0, preferences: preferences) }
        )
        let history = BrowserHistoryStore(fileURL: folder.appendingPathComponent("history.json"))
        let address = URL(string: "https://sign-out-keeps.example/kept")!
        let page = pages.open(url: address, title: "Kept")
        pages.saveStayingPages()
        history.record(address, title: "Kept")

        // The account side is left out: the simulator's own account stays, and
        // the app hosting the tests never hears of a sign-out.
        LiveSessionSigningOut(
            pages: { pages },
            history: { history },
            endAccount: {},
            notifications: NotificationCenter(),
            account: { nil },
            resetSendTab: { _ in }
        ).signOut()

        XCTAssertEqual(pages.page(page.id)?.url, address)
        XCTAssertEqual(pages.page(page.id)?.isKept, true)
        XCTAssertTrue(history.visits.contains { $0.url == address.absoluteString })
        // Written down by the sign-out itself, so an app ended right after it
        // still finds both.
        XCTAssertTrue(FileManager.default.fileExists(
            atPath: folder.appendingPathComponent("history.json").path
        ))
    }

    /// Browser stores in a folder of their own, so a sign-out test never
    /// writes the shared ones the app uses.
    private func temporaryBrowserStores() -> (OpenPagesStore, BrowserHistoryStore) {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: folder) }
        let preferences = FakePreferences()
        let pages = OpenPagesStore(
            directory: folder.appendingPathComponent("OpenPages", isDirectory: true),
            preferences: preferences,
            makeModel: { MiniBrowserModel(initialURL: $0, preferences: preferences) }
        )
        let history = BrowserHistoryStore(fileURL: folder.appendingPathComponent("history.json"))
        return (pages, history)
    }

    /// A demo account never wrote Send Tab state, and an unscoped reset queued
    /// by its sign-out could wipe a real account that registers right after.
    func testDemoSignOutDoesNotResetSendTab() async {
        let resets = ResetRecorder()
        let (pages, history) = temporaryBrowserStores()
        LiveSessionSigningOut(
            pages: { pages },
            history: { history },
            endAccount: {},
            notifications: NotificationCenter(),
            account: { [self] in snapshot(isDemo: true) },
            resetSendTab: { session in await resets.record(session) }
        ).signOut()
        try? await Task.sleep(nanoseconds: 200_000_000)
        let recorded = await resets.sessions
        XCTAssertTrue(recorded.isEmpty, "a demo sign-out must not reset Send Tab")
    }

    /// A real account's sign-out resets exactly its own session.
    func testSignOutResetsTheDepartingSession() async {
        let resets = ResetRecorder()
        let account = snapshot()
        let (pages, history) = temporaryBrowserStores()
        LiveSessionSigningOut(
            pages: { pages },
            history: { history },
            endAccount: {},
            notifications: NotificationCenter(),
            account: { account },
            resetSendTab: { session in await resets.record(session) }
        ).signOut()
        for _ in 0..<50 where await resets.sessions.isEmpty {
            try? await Task.sleep(nanoseconds: 20_000_000)
        }
        let recorded = await resets.sessions
        XCTAssertEqual(recorded, [SendTabProtocol.sessionHash(account.sessionTokenHex)])
    }

    func testFiveDemoTapsWithinWindowEnterDemo() {
        let accounts = FakeAccountSession()
        let spaces = FakeSessionSpaces()
        let haptics = FakeSessionHaptics()
        var current = Date(timeIntervalSince1970: 1_000)
        let model = SessionModel(
            accounts: accounts,
            spaces: spaces,
            preferences: FakePreferences(),
            haptics: haptics,
            now: { current }
        )

        for _ in 0..<4 {
            model.registerDemoTap()
            current.addTimeInterval(0.2)
        }
        XCTAssertNil(model.account)

        model.registerDemoTap()

        XCTAssertEqual(model.account?.uid, DemoCatalog.account.uid)
        XCTAssertTrue(model.account?.isDemo == true)
        XCTAssertEqual(haptics.mediumImpacts, 1)
        XCTAssertEqual(spaces.cached?.spaces.count, DemoCatalog.snapshot.spaces.count)
        XCTAssertEqual(accounts.stored?.uid, DemoCatalog.account.uid)
    }

    func testDemoTapWindowResetsAfterGap() {
        let accounts = FakeAccountSession()
        var current = Date(timeIntervalSince1970: 1_000)
        let model = SessionModel(
            accounts: accounts,
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            now: { current }
        )

        for _ in 0..<4 {
            model.registerDemoTap()
            current.addTimeInterval(0.1)
        }
        current.addTimeInterval(2.1)
        for _ in 0..<4 {
            model.registerDemoTap()
            current.addTimeInterval(0.1)
        }

        XCTAssertNil(model.account, "a gap over 2s must restart the five-tap count")
    }

    func testEnterDemoClearsPreviousCache() {
        let spaces = FakeSessionSpaces()
        spaces.cached = ZenCompanion.ZenSnapshot(
            spaces: [ZenCompanion.ZenSpace(id: "old", name: "Old")],
            fetchedAt: Date(timeIntervalSince1970: 0)
        )
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: spaces,
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )

        model.enterDemo()

        XCTAssertNotEqual(spaces.cached?.spaces.first?.id, "old")
        XCTAssertEqual(model.account?.uid, DemoCatalog.account.uid)
    }

    // MARK: - Links from other apps

    func testIncomingWebLinkIsReadyToOpenWhileSignedOut() {
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )
        let url = URL(string: "https://example.com/from-another-app")!

        model.openLinkFromAnotherApp(url)

        // Signed out the home screen takes the link at once: no account or
        // cached spaces are involved in opening it.
        XCTAssertNil(model.account)
        XCTAssertEqual(model.pendingOpenURL, url)

        model.consumePendingOpenURL(url)
        XCTAssertNil(model.pendingOpenURL)
    }

    func testLinksWaitingTogetherAreAllKeptInOrder() {
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )
        let first = URL(string: "https://example.com/1")!
        let second = URL(string: "https://example.com/2")!
        for url in [first, second, first] { model.openLinkFromAnotherApp(url) }

        XCTAssertEqual(model.pendingOpenURL, first)
        model.consumePendingOpenURL(first)
        XCTAssertEqual(model.pendingOpenURL, second)
        model.consumePendingOpenURL(second)
        XCTAssertNil(model.pendingOpenURL)
    }

    func testIncomingWebLinkStaysReadyThroughSignIn() {
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )
        let url = URL(string: "https://example.com/from-another-app")!
        model.openLinkFromAnotherApp(url)

        model.completeSignIn(snapshot())

        // Sign-in does not take it: the spaces screen opens it, once.
        XCTAssertEqual(model.pendingOpenURL, url)

        model.consumePendingOpenURL(url)
        XCTAssertNil(model.pendingOpenURL)
    }

    func testIncomingLinkIsHandedOverAtOnce() {
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )
        var received: [LinkArrival] = []
        let listening = LinkArrival.arrived.sink { received.append($0) }
        defer { listening.cancel() }
        let page = URL(string: "https://example.com/a?b=c&d=e")!

        model.openLinkFromAnotherApp(page)
        model.openLinkFromAnotherApp(WidgetLink.open(page).url)
        model.openLinkFromAnotherApp(WidgetLink.space(id: "{a, b}").url)

        XCTAssertEqual(received, [.page(page), .page(page), .widget(.space(id: "{a, b}"))])
        // Still there for a screen that was not up to take it.
        XCTAssertEqual(model.pendingWidgetLink, .space(id: "{a, b}"))
    }

    func testIncomingLinkIgnoresNonWebSchemes() {
        let model = SessionModel(
            accounts: FakeAccountSession(),
            spaces: FakeSessionSpaces(),
            preferences: FakePreferences(),
            haptics: FakeSessionHaptics(),
            defaultBrowser: .forTests
        )

        for raw in [
            "javascript:alert(1)",
            "file:///etc/hosts",
            "data:text/html,hi",
            "mailto:nobody@example.com",
            "about:blank",
        ] {
            model.openLinkFromAnotherApp(URL(string: raw)!)
            XCTAssertNil(model.pendingOpenURL, raw)
        }
    }

    func testRoundTripHandOffIsRecognisedForTheSameAddressOnly() {
        let url = URL(string: "https://example.com/a")!
        let start = Date(timeIntervalSince1970: 1_000)

        ExternalBrowser.recordHandOff(url, at: start)
        XCTAssertTrue(ExternalBrowser.consumeOwnHandOff(url, now: start.addingTimeInterval(1)))

        // Taken already: a later arrival is a link from somewhere else.
        XCTAssertFalse(ExternalBrowser.consumeOwnHandOff(url, now: start.addingTimeInterval(1)))

        ExternalBrowser.recordHandOff(url, at: start)
        XCTAssertFalse(
            ExternalBrowser.consumeOwnHandOff(
                URL(string: "https://example.com/other")!,
                now: start.addingTimeInterval(1)
            )
        )

        ExternalBrowser.recordHandOff(url, at: start)
        XCTAssertFalse(
            ExternalBrowser.consumeOwnHandOff(url, now: start.addingTimeInterval(11)),
            "too late to be the system handing this app's own link back"
        )
    }

    func testDefaultBrowserAsksTheSystemOnlyWhenTheAnswerCanHaveChanged() {
        let suite = "DefaultBrowserTests"
        let defaults = UserDefaults(suiteName: suite)!
        defaults.removePersistentDomain(forName: suite)
        defer { defaults.removePersistentDomain(forName: suite) }
        var answer: Bool? = false
        var asked = 0
        let browser = DefaultBrowser(defaults: defaults, ask: { asked += 1; return answer })
        let start = Date(timeIntervalSince1970: 1_000_000)

        // First look asks, a "no" is then kept.
        XCTAssertFalse(browser.current(now: start))
        XCTAssertFalse(browser.current(now: start))
        XCTAssertEqual(asked, 1)

        // Leaving for the system's page drops the "no", so a relaunch asks too.
        browser.willChoose()
        XCTAssertFalse(browser.current(now: start))
        XCTAssertEqual(asked, 2)

        // Back from the system's page with the choice made.
        answer = true
        XCTAssertTrue(browser.refresh(now: start))
        XCTAssertTrue(browser.current(now: start))
        XCTAssertEqual(asked, 3)

        // Asked too often: the last answer stands.
        answer = nil
        XCTAssertTrue(browser.refresh(now: start))

        // An old "yes" is checked again, and without an answer the row returns.
        let later = start.addingTimeInterval(DefaultBrowser.answerLifetime + 1)
        XCTAssertFalse(browser.current(now: later))

        // Only a web link proves the role; anyone can open the app's own links.
        browser.linkArrived(URL(string: "tara://open?url=https%3A%2F%2Fexample.com")!, now: later)
        XCTAssertFalse(browser.isKnownDefault(now: later))
        browser.linkArrived(URL(string: "https://example.com")!, now: later)
        XCTAssertTrue(browser.isKnownDefault(now: later))
    }
}

extension DefaultBrowser {
    /// Its own empty store and no system to ask.
    fileprivate static var forTests: DefaultBrowser {
        DefaultBrowser(defaults: UserDefaults(suiteName: "DefaultBrowserTests.\(UUID().uuidString)")!, ask: { nil })
    }
}

@MainActor
private final class FakeAccountSession: AccountSessioning {
    var stored: ZenCompanion.AccountSnapshot?
    var saveError: Error?
    private(set) var republishCount = 0

    func load() -> ZenCompanion.AccountSnapshot? { stored }

    func save(_ snapshot: ZenCompanion.AccountSnapshot) throws {
        if let saveError { throw saveError }
        stored = snapshot
    }

    func republishForShareExtension() { republishCount += 1 }
}

@MainActor
private final class FakeSessionSpaces: SpacesRepository {
    var cached: ZenCompanion.ZenSnapshot?

    func cachedSnapshot() -> ZenCompanion.ZenSnapshot? { cached }
    func cache(_ snapshot: ZenCompanion.ZenSnapshot) { cached = snapshot }
    func refresh() async throws -> ZenCompanion.ZenSnapshot {
        cached ?? ZenCompanion.ZenSnapshot(spaces: [], fetchedAt: Date())
    }
    func deleteCachedSnapshot() { cached = nil }
    func deleteTab(id: String) async throws {}
    func renameTab(id: String, label: String) async throws {}
    func moveTab(id: String, toFolder folderId: String?, in spaceId: String) async throws {}
    func pinTab(id: String, in spaceId: String) async throws {}
}

@MainActor
private final class FakeSessionHaptics: HapticsPlaying {
    private(set) var mediumImpacts = 0
    func pinSucceeded() {}
    func selectionChanged() {}
    func mediumImpact() { mediumImpacts += 1 }
}

@MainActor
private final class FakeSessionSignerOut: SessionSigningOut {
    private(set) var signOutCount = 0
    func signOut() { signOutCount += 1 }
}

private actor ResetRecorder {
    private(set) var sessions: [String] = []
    func record(_ session: String) { sessions.append(session) }
}
