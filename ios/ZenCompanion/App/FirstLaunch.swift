import Foundation

/// Remembers how this reader came to the app: on a fresh install, or on an
/// update of a version they had used before. The onboarding opens on a
/// different first page for the two (see `OnboardingStore`).
@MainActor
enum FirstLaunch {
    nonisolated static var bundleVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0"
    }

    /// Remembers the version the reader started on, once. Call at app start,
    /// before anything else writes preferences: on the first launch with this
    /// code, an earlier version's footprints (its preferences, a stored
    /// account) mark an update rather than a fresh install.
    static func record(
        preferences: PreferencesStoring = AppServices.preferences,
        currentVersion: String = FirstLaunch.bundleVersion,
        hasAccount: () -> Bool = { AccountStore.load() != nil }
    ) {
        guard !preferences.hasObject(PreferenceKeys.firstLaunchVersion, scope: .standard) else { return }
        let usedBefore = earlierVersionFootprints.contains { key, scope in
            preferences.hasObject(key, scope: scope)
        } || hasAccount()
        preferences.setString(
            usedBefore ? PreferenceKeys.updatedFromEarlierVersion : currentVersion,
            PreferenceKeys.firstLaunchVersion,
            scope: .standard
        )
    }

    /// Preferences an earlier version leaves behind once it has been used.
    static let earlierVersionFootprints: [(String, PreferenceScope)] = [
        // Written by the What's New sheet of the versions up to 1.7.
        ("whatsNewShownVersion", .standard),
        (PreferenceKeys.didDismissSyncSetupHint, .standard),
        (PreferenceKeys.didShowShareExtensionTip, .standard),
        (PreferenceKeys.didArmReviewPrompt, .standard),
        (PreferenceKeys.didRequestReview, .standard),
        (PreferenceKeys.selectedSearchEngine, .standard),
        // The global "Open tabs in default browser" key, replaced by
        // `openSpaceLinksExternally`; kept as a footprint of an older store.
        ("always_open_links_externally", .standard),
        (PreferenceKeys.saveKind, .standard),
        (PreferenceKeys.toolbarPlacement, .standard),
        (PreferenceKeys.openIntoSearch, .standard),
        (PreferenceKeys.launchDestination, .standard),
        // "Keep only chosen pages" was removed; the key stays a sign an
        // older store was in use before that choice went.
        ("keep_only_chosen_pages", .standard),
        (PreferenceKeys.essentialsColumns, .standard),
        (PreferenceKeys.lastSpaceId, .appGroup),
        ("spacesCacheTime", .appGroup)
    ]
}
