import Foundation
import UIKit
import WebKit

// MARK: - Preferences

/// Exact keys used before extraction.
enum PreferenceKeys {
    static let lastSpaceId = "lastSpaceId"
    static let didDismissSyncSetupHint = "didDismissSyncSetupHint"
    /// The share tip is gone; the key stays as a sign an earlier version ran.
    static let didShowShareExtensionTip = "didShowShareExtensionTip"
    static let didRequestReview = "didRequestReview"
    static let didArmReviewPrompt = "didArmReviewPrompt"
    static let selectedSearchEngine = "selected_search_engine"
    /// Links opened from the synced spaces drawer go to the default browser.
    /// Replaces the old global external-browser value, which is read once to
    /// carry an existing choice over.
    static let openSpaceLinksExternally = "open_space_links_externally"
    /// A tab tapped inside a space floats as a preview card over the spaces.
    static let peekSpaceTabs = "peek_space_tabs"
    /// Private tabs open only after Face ID (or the device passcode).
    static let lockPrivateTabs = "lock_private_tabs"
    static let unlockPrivateTabsManually = "unlock_private_tabs_manually"
    static let saveKind = "save_kind"
    /// Which bookmarks the page shows: this app's own or Zen's. Written to
    /// both stores so the Share Extension sees the same choice.
    static let bookmarksSource = "bookmarksSource"
    /// No longer a setting; kept so `FirstLaunch` still recognises an older store.
    static let toolbarPlacement = "toolbar_placement"
    /// Older launch choice; read once to migrate into `launchDestination`.
    static let openIntoSearch = "open_into_search"
    /// What a cold start opens. Replaces `openIntoSearch`; the old key is read
    /// once so an existing choice carries over.
    static let launchDestination = "launch_destination"
    static let httpsOnly = "https_only"
    static let keptPageLifetime = "kept_page_lifetime"
    static let forceDark = "force_dark"
    static let forceDarkSchedule = "force_dark_schedule"
    static let essentialsColumns = "essentials_columns"
    /// Set once the reader has left a tip; unlocks the supporter app icons.
    static let supporterUnlocked = "supporter_unlocked"
    /// The essentials row in the search layer is shown.
    static let searchEssentialsEnabled = "search_essentials_enabled"
    /// Where that row's tiles come from: `custom` or `zen`.
    static let searchEssentialsSource = "search_essentials_source"
    /// The Zen container whose essentials the row shows.
    static let searchEssentialsContainer = "search_essentials_container"
    /// The essentials picked in this app, as JSON.
    static let searchEssentialsCustom = "search_essentials_custom"
    /// The spaces take the whole width, with a handle back to the browser.
    static let spacesFullScreen = "spaces_full_screen"
    /// The browser's controls: two bottom bars (`standard`) or only the lower
    /// dock (`minimal`). Replaces the old minimal-mode switch.
    static let browserControlsMode = "browser_controls_mode"
    /// How open tabs are arranged in the switcher: app switcher or grid.
    static let tabLayout = "tab_layout"
    /// The page zoom every site loads at, as a percentage.
    static let pageZoom = "page_zoom"
    /// Every site loads its desktop version.
    static let requestDesktopSite = "request_desktop_site"
    /// A long press on a link previews the page.
    static let linkPreviews = "link_previews"
    /// The language pages are translated into; empty is the phone's own.
    static let translationTargetLanguage = "translation_target_language"
    /// Pages are translated as they load, without a tap.
    static let translationAuto = "translation_auto"
    /// Marketing version of the first launch that recorded it, or
    /// `updatedFromEarlierVersion` when the app was in use before that.
    static let firstLaunchVersion = "firstLaunchVersion"
    static let updatedFromEarlierVersion = "earlier"
    /// The short onboarding of 1.7 was finished. Only read now: it marks a
    /// reader who knew the app before the browser onboarding.
    static let didCompleteOnboarding = "didCompleteOnboarding"
    /// The browser onboarding was finished.
    static let didCompleteBrowserOnboarding = "didCompleteBrowserOnboarding"
    /// The release whose What's New notes were shown last.
    static let whatsNewShownVersion = "whatsNewShownVersion"
    /// What's New was left before its "Make Tara your default" page, by its
    /// changelog link for one: the next plain start asks that alone.
    static let whatsNewDefaultPagePending = "whatsNewDefaultPagePending"
}

enum PreferenceScope {
    case standard
    case appGroup
}

/// Injectable seam for the two stores the app reads and writes today:
/// `UserDefaults.standard` and the App Group defaults.
@MainActor
protocol PreferencesStoring {
    func string(_ key: String, scope: PreferenceScope) -> String?
    func bool(_ key: String, scope: PreferenceScope) -> Bool
    func hasObject(_ key: String, scope: PreferenceScope) -> Bool
    func setString(_ value: String?, _ key: String, scope: PreferenceScope)
    func setBool(_ value: Bool, _ key: String, scope: PreferenceScope)
    func remove(_ key: String, scope: PreferenceScope)
}

struct LivePreferencesStore: PreferencesStoring {
    nonisolated init() {}

    private func store(_ scope: PreferenceScope) -> UserDefaults {
        switch scope {
        case .standard: return UserDefaults.standard
        case .appGroup: return AppGroup.defaults
        }
    }

    func string(_ key: String, scope: PreferenceScope) -> String? { store(scope).string(forKey: key) }
    func bool(_ key: String, scope: PreferenceScope) -> Bool { store(scope).bool(forKey: key) }
    func hasObject(_ key: String, scope: PreferenceScope) -> Bool { store(scope).object(forKey: key) != nil }
    func setString(_ value: String?, _ key: String, scope: PreferenceScope) { store(scope).set(value, forKey: key) }
    func setBool(_ value: Bool, _ key: String, scope: PreferenceScope) { store(scope).set(value, forKey: key) }
    func remove(_ key: String, scope: PreferenceScope) { store(scope).removeObject(forKey: key) }
}

// MARK: - Spaces data

@MainActor
protocol SpacesRepository {
    func cachedSnapshot() -> ZenSnapshot?
    func cache(_ snapshot: ZenSnapshot)
    func refresh() async throws -> ZenSnapshot
    func deleteCachedSnapshot()
    func deleteTab(id: String) async throws
    func renameTab(id: String, label: String) async throws
    func moveTab(id: String, toFolder folderId: String?, in spaceId: String) async throws
    func pinTab(id: String, in spaceId: String) async throws
}

struct LiveSpacesRepository: SpacesRepository {
    nonisolated init() {}

    func cachedSnapshot() -> ZenSnapshot? { SpacesSyncService.cachedSnapshot() }
    func cache(_ snapshot: ZenSnapshot) { SpacesSyncService.cache(snapshot) }
    func refresh() async throws -> ZenSnapshot { try await SpacesSyncService.refresh() }
    func deleteCachedSnapshot() { SpacesSyncService.deleteCachedSnapshot() }
    func deleteTab(id: String) async throws { try await SpacesSyncService.deleteTab(id: id) }
    func renameTab(id: String, label: String) async throws {
        try await SpacesSyncService.renameTab(id: id, label: label)
    }
    func moveTab(id: String, toFolder folderId: String?, in spaceId: String) async throws {
        try await SpacesSyncService.moveTab(id: id, toFolder: folderId, in: spaceId)
    }
    func pinTab(id: String, in spaceId: String) async throws {
        try await SpacesSyncService.pinTab(id: id, in: spaceId)
    }
}

@MainActor
protocol FaviconPrefetching {
    func prefetch(from snapshot: ZenSnapshot)
}

struct LiveFaviconPrefetcher: FaviconPrefetching {
    nonisolated init() {}

    func prefetch(from snapshot: ZenSnapshot) {
        FaviconLoader.shared.prefetch(from: snapshot)
    }
}

// MARK: - Pin / browser side effects

@MainActor
protocol PinWriting {
    @discardableResult
    func addTab(
        url: URL,
        title: String,
        to spaceId: String,
        folderId: String?,
        kind: SaveKind
    ) async throws -> AddTabOutcome
}

struct LivePinWriter: PinWriting {
    nonisolated init() {}

    @discardableResult
    func addTab(
        url: URL,
        title: String,
        to spaceId: String,
        folderId: String?,
        kind: SaveKind
    ) async throws -> AddTabOutcome {
        try await SpacesSyncService.addTab(
            url: url,
            title: title,
            to: spaceId,
            folderId: folderId,
            kind: kind
        )
    }
}

@MainActor
protocol URLOpening {
    func open(_ url: URL)
}

struct LiveURLOpener: URLOpening {
    nonisolated init() {}

    func open(_ url: URL) { ExternalBrowser.open(url) }
}

@MainActor
protocol SearchEngineProviding: AnyObject {
    var current: SearchEngine { get set }
    var custom: [SearchEngine] { get set }
}

final class LiveSearchEngineProvider: SearchEngineProviding {
    nonisolated init() {}

    var current: SearchEngine {
        get { SearchEngines.current }
        set { SearchEngines.current = newValue }
    }

    var custom: [SearchEngine] {
        get { SearchEngines.custom }
        set { SearchEngines.custom = newValue }
    }
}

@MainActor
protocol HapticsPlaying {
    func pinSucceeded()
    func selectionChanged()
    func mediumImpact()
}

struct LiveHaptics: HapticsPlaying {
    nonisolated init() {}

    func pinSucceeded() {
        let generator = UINotificationFeedbackGenerator()
        generator.prepare()
        generator.notificationOccurred(.success)
    }

    func selectionChanged() {
        let generator = UISelectionFeedbackGenerator()
        generator.prepare()
        generator.selectionChanged()
    }

    func mediumImpact() {
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
    }
}

// MARK: - Session / sign-in / sign-out

@MainActor
protocol AccountSessioning {
    func load() -> AccountSnapshot?
    func save(_ snapshot: AccountSnapshot) throws
    func republishForShareExtension()
}

struct LiveAccountSession: AccountSessioning {
    nonisolated init() {}

    func load() -> AccountSnapshot? { AccountStore.load() }
    func save(_ snapshot: AccountSnapshot) throws { try AccountStore.save(snapshot) }
    func republishForShareExtension() { AccountStore.republishForShareExtension() }
}

@MainActor
protocol SessionSigningOut {
    func signOut()
}

struct LiveSessionSigningOut: SessionSigningOut {
    /// The mini-browser's own data, which signing out keeps.
    private let pages: @MainActor () -> OpenPagesStore
    private let history: @MainActor () -> BrowserHistoryStore
    /// Everything that belongs to the account; a test leaves the device's own alone.
    private let endAccount: @MainActor () -> Void
    /// Where the app hears of it; a test keeps the running app out of it.
    private let notifications: NotificationCenter
    /// The account that is signing out, read before it goes.
    private let account: @MainActor () -> AccountSnapshot?
    /// Clears Send Tab for the departing session; a test watches it instead.
    private let resetSendTab: @Sendable (String) async -> Void

    nonisolated init(
        pages: @escaping @MainActor () -> OpenPagesStore = { .shared },
        history: @escaping @MainActor () -> BrowserHistoryStore = { .shared },
        endAccount: @escaping @MainActor () -> Void = { LiveSessionSigningOut.endAccount() },
        notifications: NotificationCenter = .default,
        account: @escaping @MainActor () -> AccountSnapshot? = { AccountStore.load() },
        resetSendTab: @escaping @Sendable (String) async -> Void = { session in
            await SendTabService.shared.reset(session: session)
        }
    ) {
        self.account = account
        self.resetSendTab = resetSendTab
        self.pages = pages
        self.history = history
        self.endAccount = endAccount
        self.notifications = notifications
    }

    func signOut() {
        // The session that is leaving, captured before the account goes: its
        // reset must clear only this account's state, never a sign-in that
        // lands while the reset is queued.
        let departingSession = account().flatMap { account in
            account.isDemo ? nil : SendTabProtocol.sessionHash(account.sessionTokenHex)
        }
        endAccount()
        // Send Tab belongs to the account: its keys, index and inbox go too.
        // Reset only after the account is gone, so a registration still in
        // flight fails its account check instead of writing after the reset.
        // The device record itself goes away with the session destroy.
        // A demo account never had Send Tab state, so its sign-out resets
        // nothing: an unscoped reset could land after a real account registered.
        if let departingSession {
            let reset = resetSendTab
            Task { await reset(departingSession) }
        }
        // The browser's pages and history stay; they are written down now so
        // nothing of them waits on a save that may not come.
        pages().writeKeptPages()
        history().saveNow()
        notifications.post(name: .zenCompanionSignedOut, object: nil)
    }

    @MainActor
    private static func endAccount() {
        // Sign-in runs in its own ephemeral (nonPersistent) store, so its
        // website data is emptied here: the next sign-in starts without the
        // previous one's Mozilla login. The mini-browser's store is left alone:
        // it belongs to this phone, not to the account, so its open pages,
        // history, website data and site permissions all stay. Signing out
        // removes the account: its stored credentials, its cached spaces and
        // the icons loaded for them.
        WKWebsiteDataStore.nonPersistent().removeData(
            ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(),
            modifiedSince: Date.distantPast
        ) {}
        if let account = AccountStore.load(), !account.isDemo {
            let transport = AccountStore.transport
            Task.detached(priority: .utility) {
                try? await FxAClient(transport: transport).destroySession(sessionToken: account.sessionTokenHex)
            }
        }
        AccountStore.clear()
        FaviconLoader.shared.removeAll()
        SpacesSyncService.deleteCachedSnapshot()
        // The bookmarks tree belongs to the account (the demo tree is that
        // account's too): drop it so the next sign-in starts from its own
        // server state, and a fresh demo starts from the sample data. A
        // fetch that is still running is invalidated by the account
        // generation it captured (see `BookmarksSyncService.fetchTree`).
        BookmarksSyncService.clearCache()
        BookmarksSyncService.resetDemoTree()
        BookmarksSaving.forgetPendingZenWrites()
    }
}

struct FxALoginCompletion {
    let uid: String
    let sessionToken: String
    let kB: Data
}

@MainActor
protocol FxALoginCompleting {
    func complete(login: FxAWebLogin) async throws -> FxALoginCompletion
}

struct LiveFxALoginCompleter: FxALoginCompleting {
    private let transport: SyncHTTPTransport

    nonisolated init(transport: SyncHTTPTransport = AccountStore.transport) {
        self.transport = transport
    }

    func complete(login: FxAWebLogin) async throws -> FxALoginCompletion {
        let result = try await FxAClient(transport: transport).completeWebLogin(
            email: login.email,
            uid: login.uid,
            sessionToken: login.sessionToken,
            keyFetchToken: login.keyFetchToken,
            unwrapBKeyHex: login.unwrapBKey
        )
        return FxALoginCompletion(uid: result.uid, sessionToken: result.session, kB: result.kB)
    }
}

@MainActor
protocol ActivityLoading {
    func load() async throws -> SyncedActivityService.Activity
}

struct LiveActivityLoader: ActivityLoading {
    nonisolated init() {}

    func load() async throws -> SyncedActivityService.Activity {
        try await SyncedActivityService.load()
    }
}

// MARK: - Live service hooks (replaceable in tests, mirroring
// `AccountStore.transport` / `SpacesSyncService.safeSyncEnabledOverride`)

enum AppServices {
    static var spaces: SpacesRepository = LiveSpacesRepository()
    static var preferences: PreferencesStoring = LivePreferencesStore()
    static var favicons: FaviconPrefetching = LiveFaviconPrefetcher()
    static var pinWriter: PinWriting = LivePinWriter()
    static var urlOpener: URLOpening = LiveURLOpener()
    static var searchEngine: SearchEngineProviding = LiveSearchEngineProvider()
    static var haptics: HapticsPlaying = LiveHaptics()
    static var accountSession: AccountSessioning = LiveAccountSession()
    static var sessionSignerOut: SessionSigningOut = LiveSessionSigningOut()
    static var fxALoginCompleter: FxALoginCompleting = LiveFxALoginCompleter()
    static var activityLoader: ActivityLoading = LiveActivityLoader()
}
