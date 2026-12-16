import Combine
import Foundation
import Observation

/// Session owner for `HomeView`: signed-in account, Mozilla sign-in result
/// handling, the hidden demo unlock and the sign-out reset.
@MainActor
@Observable
final class SessionModel {
    var account: AccountSnapshot?
    var showMozilla = false
    var showSignInHelp = false
    /// Explains an automatic sign-out in the signed-out home's sign-in card
    /// (e.g. the Mozilla account password changed on another device).
    var sessionNotice: String?
    /// Web links another app handed over, oldest first: more than one can
    /// arrive while the onboarding covers the home screen. It takes each one
    /// once, signed in or out, so a link opens even without an account. If that
    /// never happens in this launch, the app being left ends it with the model.
    private(set) var pendingOpenURLs: [URL] = []
    var pendingOpenURL: URL? { pendingOpenURLs.first }
    /// What a widget was tapped for (search, tab switcher, a space, ...).
    /// Taken once by the home screen, like `pendingOpenURL`.
    var pendingWidgetLink: WidgetLink?

    private var demoTapCount = 0
    private var lastDemoTap = Date.distantPast

    private let accounts: AccountSessioning
    private let spaces: SpacesRepository
    private let preferences: PreferencesStoring
    private let haptics: HapticsPlaying
    private let signerOut: SessionSigningOut
    private let defaultBrowser: DefaultBrowser
    private let now: () -> Date

    init(
        accounts: AccountSessioning = AppServices.accountSession,
        spaces: SpacesRepository = AppServices.spaces,
        preferences: PreferencesStoring = AppServices.preferences,
        haptics: HapticsPlaying = AppServices.haptics,
        signerOut: SessionSigningOut = AppServices.sessionSignerOut,
        defaultBrowser: DefaultBrowser? = nil,
        now: @escaping () -> Date = Date.init
    ) {
        self.accounts = accounts
        self.spaces = spaces
        self.preferences = preferences
        self.haptics = haptics
        self.signerOut = signerOut
        self.defaultBrowser = defaultBrowser ?? DefaultBrowser()
        self.now = now
        // Read the stored session now, not only in `load()`: `HomeView` builds
        // its first view from this model before any `.onAppear` runs, so a
        // signed-in reader would otherwise start on the signed-out home (and
        // its sign-in card) and switch once the account arrived.
        self.account = accounts.load()
    }

    func load() {
        account = accounts.load()
        accounts.republishForShareExtension()
    }

    /// Shows a stored session the screen has not picked up yet. Called when
    /// the app comes to the front and when the sign-in sheet closes: a
    /// session that sits in the keychain must never wait for the next launch
    /// while the sign-in card stays up (a keychain read can fail for a moment,
    /// a launch before the first unlock for one).
    func reloadIfSignedOut() {
        guard account == nil else { return }
        load()
    }

    func signedOut() {
        account = nil
        preferences.remove(PreferenceKeys.didDismissSyncSetupHint, scope: .standard)
    }

    /// The stored session was rejected by the server: sign out and explain
    /// why in the signed-out card. Temporary sync failures never come here.
    /// This is the same sign-out as the Settings button: the mini-browser's
    /// pages and history stay, because they are not the account's.
    func sessionExpired() {
        guard let account, !account.isDemo else { return }
        signerOut.signOut()
        signedOut()
        sessionNotice = String(localized: "session.expired")
    }

    /// Called after `MozillaSignInView` finished. Never enters the signed-in
    /// state when the secret could not be persisted securely: the message
    /// comes back instead, so the sign-in sheet can show it and stay open.
    /// Nil means the session is saved and the app is signed in.
    @discardableResult
    func completeSignIn(_ snapshot: AccountSnapshot) -> String? {
        do {
            try accounts.save(snapshot)
            account = snapshot
            sessionNotice = nil
            // Best effort: registering now makes this phone show up in Zen and
            // Firefox as a send target without waiting for the next launch.
            Task { try? await SendTabService.shared.registerIfNeeded() }
            return nil
        } catch {
            return error.zenUserMessage
        }
    }

    /// Routes a link that arrived through `.onOpenURL`. Any app can hand one
    /// over, so only an accepted address gets through: a plain `http`/`https`
    /// link, or the app's own `tara://open?url=` form
    /// (`zsync://` too). Nothing else about the
    /// event is read.
    func openLinkFromAnotherApp(_ url: URL) {
        if let link = WidgetLink(url: url) {
            if case .open(let address) = link {
                arrived(address)
            } else {
                arrived(link)
            }
            return
        }
        guard let address = BrowserInput.incomingWebAddress(url) else { return }
        defaultBrowser.linkArrived(url)
        // iOS hands back what this app just sent out once Tara Browser holds the
        // browser role. Consuming the record here keeps that arrival from
        // matching a later link; the URL goes to the in-app browser and is
        // never handed out again from this path.
        _ = ExternalBrowser.consumeOwnHandOff(address)
        arrived(address)
    }

    /// Kept for a screen that is not up yet or still covered, and handed at
    /// once to one that is.
    private func arrived(_ address: URL) {
        if !pendingOpenURLs.contains(address) { pendingOpenURLs.append(address) }
        LinkArrival.arrived.send(.page(address))
    }

    func arrived(_ link: WidgetLink) {
        pendingWidgetLink = link
        LinkArrival.arrived.send(.widget(link))
    }

    /// The spaces screen opened this pending link: it happens exactly once.
    func consumePendingOpenURL(_ url: URL) {
        pendingOpenURLs.removeAll { $0 == url }
    }

    /// The home screen acted on the widget's tap: it happens exactly once.
    func consumePendingWidgetLink() {
        pendingWidgetLink = nil
    }

    func presentSignIn() {
        showMozilla = true
    }

    func presentSignInHelp() {
        showSignInHelp = true
    }

    /// Hidden demo unlock: five taps within a rolling 2s window.
    func registerDemoTap() {
        let instant = now()
        if instant.timeIntervalSince(lastDemoTap) > 2 {
            demoTapCount = 0
        }
        lastDemoTap = instant
        demoTapCount += 1
        guard demoTapCount >= 5 else { return }
        demoTapCount = 0
        haptics.mediumImpact()
        enterDemo()
    }

    func enterDemo() {
        let snap = DemoCatalog.account
        spaces.deleteCachedSnapshot()
        spaces.cache(DemoCatalog.snapshot)
        try? accounts.save(snap)
        account = snap
        sessionNotice = nil
    }
}

/// A link or a widget's tap that just came in, for the screen that is up.
enum LinkArrival: Equatable {
    case page(URL)
    case widget(WidgetLink)

    @MainActor static let arrived = PassthroughSubject<LinkArrival, Never>()
}
