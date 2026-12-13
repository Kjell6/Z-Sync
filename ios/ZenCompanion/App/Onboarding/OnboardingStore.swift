import SwiftUI

/// The page the onboarding starts on. Everything after it is the same.
enum OnboardingOpening {
    /// A fresh install: "Welcome to Tara Browser".
    case welcome
    /// A reader who had the app before: its new name, and what changed.
    case update
}

/// Whether the onboarding still has to run, and how it opens. Everyone sees it
/// once: a fresh install as a welcome, a reader of an earlier version with the
/// news that the app is now a browser first.
@MainActor
struct OnboardingStore {
    private let preferences: PreferencesStoring

    init(preferences: PreferencesStoring = AppServices.preferences) {
        self.preferences = preferences
    }

    /// The opening page while the onboarding is due, nil once it was finished.
    /// Without a recorded first launch nothing is known, so it stays quiet.
    var pending: OnboardingOpening? {
        #if DEBUG
        // Shows it again on an installed app.
        let arguments = ProcessInfo.processInfo.arguments
        if arguments.contains("-showOnboarding") { return .welcome }
        if arguments.contains("-showOnboardingUpdate") { return .update }
        #endif
        guard !preferences.bool(PreferenceKeys.didCompleteBrowserOnboarding, scope: .standard),
              let firstLaunch = preferences.string(PreferenceKeys.firstLaunchVersion, scope: .standard)
        else { return nil }
        // 1.7 had a short onboarding of its own: who finished it has used the
        // app, although they started on a version that recorded itself.
        let knowsTheApp = firstLaunch == PreferenceKeys.updatedFromEarlierVersion
            || preferences.bool(PreferenceKeys.didCompleteOnboarding, scope: .standard)
        return knowsTheApp ? .update : .welcome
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
        preferences.setBool(true, PreferenceKeys.didCompleteBrowserOnboarding, scope: .standard)
    }
}
