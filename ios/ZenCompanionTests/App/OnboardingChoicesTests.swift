import XCTest

@testable import ZenCompanion

@MainActor
final class OnboardingChoicesTests: XCTestCase {
    private var preferences: FakePreferences!
    private var searchEngine: FakeOnboardingSearchEngine!
    private var blocker: FakeBlocker!

    override func setUp() {
        super.setUp()
        preferences = FakePreferences()
        searchEngine = FakeOnboardingSearchEngine()
        blocker = FakeBlocker()
    }

    private func current() -> OnboardingChoices {
        OnboardingChoices.current(searchEngine: searchEngine, preferences: preferences, blocker: blocker)
    }

    private func save(_ choices: OnboardingChoices, over initial: OnboardingChoices) {
        choices.save(over: initial, searchEngine: searchEngine, preferences: preferences, blocker: blocker)
    }

    func testFreshInstallStartsFromTheAppDefaults() {
        let choices = current()
        XCTAssertEqual(choices.searchEngineID, SearchEngine.duckDuckGo.id)
        XCTAssertTrue(choices.blocksAdsAndTrackers)
        XCTAssertEqual(choices.cookieBannerMode, .decline)
        XCTAssertEqual(choices.keptPageLifetime, .month)
        XCTAssertEqual(choices.launchDestination, .tabs)
    }

    func testStartsFromWhatIsSaved() {
        searchEngine.current = .ecosia
        blocker.settings = ContentBlockingSettings(ads: true, trackers: false, cookieBannerMode: .accept)
        KeptPageLifetime.threeDays.store(in: preferences)
        LaunchDestination.lastTab.store(in: preferences)

        let choices = current()
        XCTAssertEqual(choices.searchEngineID, SearchEngine.ecosia.id)
        // Ads and trackers share a switch: on only when both are.
        XCTAssertFalse(choices.blocksAdsAndTrackers)
        XCTAssertEqual(choices.cookieBannerMode, .accept)
        XCTAssertEqual(choices.keptPageLifetime, .threeDays)
        XCTAssertEqual(choices.launchDestination, .lastTab)
    }

    func testSavedSpacesStartStaysWhileSignedOut() {
        LaunchDestination.spaces.store(in: preferences)
        let choices = current()
        XCTAssertEqual(choices.shownLaunchDestination(signedIn: false), .tabs)
        XCTAssertEqual(choices.shownLaunchDestination(signedIn: true), .spaces)

        save(choices, over: current())
        XCTAssertEqual(LaunchDestination.stored(in: preferences), .spaces)
    }

    func testSavesEveryChangedChoice() {
        let initial = current()
        var choices = initial
        choices.searchEngineID = SearchEngine.brave.id
        choices.blocksAdsAndTrackers = false
        choices.cookieBannerMode = .off
        choices.keptPageLifetime = .twelveHours
        choices.launchDestination = .search

        save(choices, over: initial)

        XCTAssertEqual(searchEngine.current, .brave)
        XCTAssertEqual(blocker.updates.count, 1)
        XCTAssertFalse(blocker.settings.ads)
        XCTAssertFalse(blocker.settings.trackers)
        XCTAssertEqual(blocker.settings.cookieBannerMode, .off)
        XCTAssertEqual(KeptPageLifetime.stored(in: preferences), .twelveHours)
        XCTAssertEqual(LaunchDestination.stored(in: preferences), .search)
    }

    func testUnchangedChoicesLeaveTheSavedSettingsAlone() {
        // A replay from Settings: trackers off, ads on, a custom engine.
        let custom = ZenCompanion.SearchEngine(id: "custom-1", displayName: "Mine", template: "https://example.com/?q={query}", isBuiltIn: false)
        searchEngine.custom = [custom]
        searchEngine.current = custom
        blocker.settings = ContentBlockingSettings(ads: true, trackers: false, cookieBannerMode: .accept)
        let initial = current()

        save(initial, over: initial)

        XCTAssertEqual(searchEngine.current, custom)
        XCTAssertTrue(blocker.updates.isEmpty)
        XCTAssertTrue(blocker.settings.ads)
        XCTAssertFalse(blocker.settings.trackers)
        XCTAssertEqual(blocker.settings.cookieBannerMode, .accept)
        XCTAssertNil(preferences.string(PreferenceKeys.keptPageLifetime, scope: .standard))
        XCTAssertNil(preferences.string(PreferenceKeys.launchDestination, scope: .standard))
    }

    func testTurningTheSwitchBackOnEnablesAdsAndTrackers() {
        blocker.settings = ContentBlockingSettings(ads: false, trackers: false)
        let initial = current()
        var choices = initial
        choices.blocksAdsAndTrackers = true

        save(choices, over: initial)

        XCTAssertTrue(blocker.settings.ads)
        XCTAssertTrue(blocker.settings.trackers)
    }

    func testTheRealBlockerSavesBothSwitchesOff() {
        let blocker = ContentBlocker(preferences: preferences)
        let initial = OnboardingChoices.current(searchEngine: searchEngine, preferences: preferences, blocker: blocker)
        var choices = initial
        choices.blocksAdsAndTrackers = false

        choices.save(over: initial, searchEngine: searchEngine, preferences: preferences, blocker: blocker)

        XCTAssertTrue(preferences.hasObject("content_blocking_ads", scope: .standard))
        XCTAssertTrue(preferences.hasObject("content_blocking_trackers", scope: .standard))
        XCTAssertFalse(preferences.bool("content_blocking_ads", scope: .standard))
        XCTAssertFalse(preferences.bool("content_blocking_trackers", scope: .standard))
    }

    func testLaunchDestinationClearsTheOldOpenIntoSearchSwitch() {
        preferences.setBool(true, PreferenceKeys.openIntoSearch, scope: .standard)
        let initial = current()
        XCTAssertEqual(initial.launchDestination, .search)
        var choices = initial
        choices.launchDestination = .tabs

        save(choices, over: initial)

        XCTAssertEqual(LaunchDestination.stored(in: preferences), .tabs)
        XCTAssertFalse(preferences.bool(PreferenceKeys.openIntoSearch, scope: .standard))
    }
}

@MainActor
private final class FakeOnboardingSearchEngine: SearchEngineProviding {
    nonisolated init() {}

    var current: ZenCompanion.SearchEngine = .duckDuckGo
    var custom: [ZenCompanion.SearchEngine] = []
}

@MainActor
private final class FakeBlocker: ContentBlockingStoring {
    var settings = ContentBlockingSettings()
    private(set) var updates: [ContentBlockingSettings] = []

    nonisolated init() {}

    func update(_ settings: ContentBlockingSettings) {
        self.settings = settings
        updates.append(settings)
    }
}
