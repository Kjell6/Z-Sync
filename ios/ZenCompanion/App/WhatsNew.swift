import Foundation

/// One change in the What's New sheet: a symbol, its name and one line.
struct WhatsNewItem: Identifiable, Equatable {
    let symbol: String
    let title: String
    let detail: String
    /// About the tips, which only iOS 18 and later offers (see `SupporterStore`).
    var needsTips = false

    var id: String { title }
}

/// The notes on the What's New sheet, replaced as a whole for a release that
/// has something to show. The copy lives here and not in the String Catalog:
/// it is content, not chrome.
struct WhatsNewRelease: Equatable {
    /// The store release these notes belong to, not the running build.
    let version: String
    let title: String
    let subtitle: String
    let items: [WhatsNewItem]

    static let latest = WhatsNewRelease(
        version: "2.1",
        title: "What’s new in Tara",
        subtitle: "Tara can now be your default browser, with your passwords and passkeys.",
        items: [
            WhatsNewItem(
                symbol: "square.grid.2x2",
                title: "Widgets",
                detail: "Search, essentials and spaces on your Home Screen."
            ),
            WhatsNewItem(
                symbol: "safari",
                title: "Default browser",
                detail: "Links from other apps now open in Tara."
            ),
            WhatsNewItem(
                symbol: "key",
                title: "Passwords and passkeys",
                detail: "Your saved logins fill in, and passkeys sign you in."
            ),
            WhatsNewItem(
                symbol: "heart",
                title: "App icons for supporters",
                detail: "Leave a tip for Tara, and get eight new icons as a thank-you.",
                needsTips: true
            ),
        ]
    )

    /// The items this device can use.
    @MainActor var shownItems: [WhatsNewItem] {
        items.filter { !$0.needsTips || SupporterStore.isAvailable }
    }

    /// This release's notes on GitHub, every change and fix.
    var changelogURL: URL {
        URL(string: "https://github.com/Kjell6/Tara-Browser/releases/tag/v\(version)")!
    }
}

/// Whether the notes still have to be shown. They come up once, at the first
/// plain start of an app that has reached their release.
@MainActor
struct WhatsNewStore {
    private let preferences: PreferencesStoring
    private let currentVersion: String
    private let release: WhatsNewRelease

    init(
        preferences: PreferencesStoring = AppServices.preferences,
        currentVersion: String = FirstLaunch.bundleVersion,
        release: WhatsNewRelease = .latest
    ) {
        self.preferences = preferences
        self.currentVersion = currentVersion
        self.release = release
    }

    /// Only for readers of an earlier version: to a fresh install nothing is
    /// new. While the onboarding is due it comes first, and counts as the
    /// notes (see `HomeView`).
    var shouldPresent: Bool {
        #if DEBUG
        // Shows them again on an installed app.
        if ProcessInfo.processInfo.arguments.contains("-showWhatsNew") { return true }
        #endif
        guard !Self.isVersion(currentVersion, before: release.version),
              preferences.bool(PreferenceKeys.didCompleteBrowserOnboarding, scope: .standard),
              let firstLaunch = preferences.string(PreferenceKeys.firstLaunchVersion, scope: .standard)
        else { return false }
        guard firstLaunch == PreferenceKeys.updatedFromEarlierVersion
            || Self.isVersion(firstLaunch, before: release.version)
        else { return false }
        guard let shown = preferences.string(PreferenceKeys.whatsNewShownVersion, scope: .standard) else { return true }
        return Self.isVersion(shown, before: release.version)
    }

    /// Call when the sheet comes up, not when it goes: an app killed under it
    /// must not show it at every launch.
    /// A build older than the notes has not shown them, whatever its onboarding
    /// told.
    func markPresented() {
        guard !Self.isVersion(currentVersion, before: release.version) else { return }
        preferences.setString(release.version, PreferenceKeys.whatsNewShownVersion, scope: .standard)
    }

    /// The notes were seen, their default-browser page not yet.
    var defaultPagePending: Bool {
        preferences.bool(PreferenceKeys.whatsNewDefaultPagePending, scope: .standard)
    }

    func setDefaultPagePending(_ pending: Bool) {
        preferences.setBool(pending, PreferenceKeys.whatsNewDefaultPagePending, scope: .standard)
    }

    private static func isVersion(_ version: String, before other: String) -> Bool {
        version.compare(other, options: .numeric) == .orderedAscending
    }

    // MARK: This launch

    /// A link or a widget opened the app: the notes wait for a plain start.
    private(set) static var launchHasLink = false
    /// The sheet came up at this launch. The review prompt waits for a later one.
    private(set) static var shownThisLaunch = false

    static func noteLink() { launchHasLink = true }
    static func noteShownAtLaunch() { shownThisLaunch = true }
}
