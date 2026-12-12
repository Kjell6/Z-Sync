import Foundation

/// What the content blocker offers the onboarding: its current switches, and
/// the answer that also settles its one-time setup question.
@MainActor
protocol ContentBlockingSetupAnswering: AnyObject {
    var settings: ContentBlockingSettings { get }
    func answerSetup(_ settings: ContentBlockingSettings)
}

extension ContentBlocker: ContentBlockingSetupAnswering {}

/// The settings the onboarding asks about. It starts from what is saved, so
/// a replay from Settings shows the reader's own choices, and only what the
/// reader changed is written back when the onboarding ends.
struct OnboardingChoices: Equatable {
    var searchEngineID: String
    /// Ads and trackers share one switch in the onboarding.
    var blocksAdsAndTrackers: Bool
    var cookieBannerMode: CookieBannerMode
    var keptPageLifetime: KeptPageLifetime
    var launchDestination: LaunchDestination

    @MainActor
    static func current(
        searchEngine: SearchEngineProviding,
        preferences: PreferencesStoring,
        blocker: ContentBlockingSetupAnswering
    ) -> OnboardingChoices {
        let blocking = blocker.settings
        return OnboardingChoices(
            searchEngineID: searchEngine.current.id,
            blocksAdsAndTrackers: blocking.ads && blocking.trackers,
            cookieBannerMode: blocking.cookieBannerMode,
            keptPageLifetime: KeptPageLifetime.stored(in: preferences),
            launchDestination: LaunchDestination.stored(in: preferences)
        )
    }

    /// The start the page marks. Signed out, the spaces are not offered: it
    /// stands on the tabs then, but a saved "Spaces" stays saved until the
    /// reader picks something else.
    func shownLaunchDestination(signedIn: Bool) -> LaunchDestination {
        !signedIn && launchDestination == .spaces ? .tabs : launchDestination
    }

    /// Writes what differs from `initial`. The blocker's setup question
    /// counts as answered either way: the onboarding asked it.
    @MainActor
    func save(
        over initial: OnboardingChoices,
        searchEngine: SearchEngineProviding,
        preferences: PreferencesStoring,
        blocker: ContentBlockingSetupAnswering
    ) {
        if searchEngineID != initial.searchEngineID,
           let engine = (SearchEngines.builtIn + searchEngine.custom).first(where: { $0.id == searchEngineID }) {
            searchEngine.current = engine
        }
        var blocking = blocker.settings
        if blocksAdsAndTrackers != initial.blocksAdsAndTrackers {
            blocking = blocking
                .with(.ads, on: blocksAdsAndTrackers)
                .with(.trackers, on: blocksAdsAndTrackers)
        }
        if cookieBannerMode != initial.cookieBannerMode {
            blocking = blocking.withCookieBannerMode(cookieBannerMode)
        }
        blocker.answerSetup(blocking)
        if keptPageLifetime != initial.keptPageLifetime {
            keptPageLifetime.store(in: preferences)
        }
        if launchDestination != initial.launchDestination {
            launchDestination.store(in: preferences)
        }
    }
}
