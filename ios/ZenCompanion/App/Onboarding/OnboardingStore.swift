import SwiftUI

/// Whether the short onboarding still has to run. It is for people who just
/// installed the app: a reader who updated from an earlier version already
/// knows it, and the What's New sheet covers what changed for them.
@MainActor
struct OnboardingStore {
    private let preferences: PreferencesStoring

    init(preferences: PreferencesStoring = AppServices.preferences) {
        self.preferences = preferences
    }

    /// True on a fresh install until the onboarding was finished or skipped.
    /// Without a recorded first launch nothing is known, so it stays quiet.
    var shouldPresent: Bool {
        #if DEBUG
        // `-showOnboarding` at launch shows it again on an installed app.
        if ProcessInfo.processInfo.arguments.contains("-showOnboarding") { return true }
        #endif
        guard !preferences.bool(PreferenceKeys.didCompleteOnboarding, scope: .standard),
              let firstLaunch = preferences.string(PreferenceKeys.firstLaunchVersion, scope: .standard)
        else { return false }
        return firstLaunch != PreferenceKeys.updatedFromEarlierVersion
    }

    /// The onboarding came up at this launch (not a replay). The review
    /// prompt waits for a later launch.
    private(set) static var shownThisLaunch = false

    static func noteShownAtLaunch() {
        shownThisLaunch = true
    }

    /// Call when the reader finishes the onboarding. An app killed halfway
    /// shows it again on the next launch.
    func markCompleted() {
        preferences.setBool(true, PreferenceKeys.didCompleteOnboarding, scope: .standard)
    }
}
