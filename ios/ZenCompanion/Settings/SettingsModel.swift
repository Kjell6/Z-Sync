import Foundation
import Observation

/// Which settings belong to a signed-in account. Signed out, the rows that
/// only describe synced spaces and tabs stay hidden; browsing and layout
/// choices that work without an account stay where they are.
struct SettingsAccess: Equatable {
    let isSignedIn: Bool

    /// The account row shows the email; signed out it shows a sign-in row.
    var showsAccountEmail: Bool { isSignedIn }
    var showsSignOut: Bool { isSignedIn }
    /// "Save shared tabs as" writes into a synced space.
    var showsSaveKind: Bool { isSignedIn }
    /// Essentials per row shapes the synced start page.
    var showsEssentialsColumns: Bool { isSignedIn }
    /// Without an account there are no spaces to open into.
    var showsLaunchDestinationSpaces: Bool { isSignedIn }
}

/// When "Force dark mode" darkens pages: always, or only while the device
/// itself is dark. `.always` by default.
enum ForceDarkSchedule: String, CaseIterable, Identifiable, Equatable {
    case always
    case whenDeviceDark = "device_dark"

    var id: String { rawValue }

    var title: String {
        switch self {
        case .always: return "Always"
        case .whenDeviceDark: return "When device is dark"
        }
    }

    /// Standard defaults; a missing or unknown value means `.always`.
    @MainActor
    static func stored(in preferences: PreferencesStoring) -> ForceDarkSchedule {
        preferences.string(PreferenceKeys.forceDarkSchedule, scope: .standard)
            .flatMap(ForceDarkSchedule.init(rawValue:)) ?? .always
    }
}

/// What a cold start shows: a new search tab, the open pages' overview
/// (default), the page used last, or the spaces. Read once per process by
/// `BrowserModel`.
enum LaunchDestination: String, CaseIterable, Identifiable, Equatable {
    case search
    case tabs
    case lastTab = "last_tab"
    case spaces

    var id: String { rawValue }

    var title: String {
        switch self {
        case .search: return String(localized: "settings.launch_destination.search")
        case .tabs: return String(localized: "settings.launch_destination.tab_switcher")
        case .lastTab: return String(localized: "settings.launch_destination.last_tab")
        case .spaces: return String(localized: "settings.launch_destination.spaces")
        }
    }

    /// Standard defaults; an older "Open into search" choice reads as
    /// `.search`, and a missing or unknown value as `.tabs`.
    @MainActor
    static func stored(in preferences: PreferencesStoring) -> LaunchDestination {
        if let raw = preferences.string(PreferenceKeys.launchDestination, scope: .standard),
           let value = LaunchDestination(rawValue: raw) {
            return value
        }
        if preferences.bool(PreferenceKeys.openIntoSearch, scope: .standard) {
            return .search
        }
        return .tabs
    }
}

/// Preferences state owner for `SettingsSheet`: search engine and
/// "always open externally" persistence plus the sign-out intent. The view
/// keeps only presentation state (confirmation dialog visibility).
@MainActor
@Observable
final class SettingsModel {
    var selectedSearchEngine: SearchEngine {
        didSet { searchEngine.current = selectedSearchEngine }
    }

    /// User-defined engines, kept in sync with the injected provider.
    private(set) var customSearchEngines: [SearchEngine]

    /// Everything the picker and management UI shows: built-ins, then customs.
    var availableSearchEngines: [SearchEngine] { SearchEngines.builtIn + customSearchEngines }

    var alwaysOpenExternally: Bool {
        didSet {
            preferences.setBool(alwaysOpenExternally, PreferenceKeys.alwaysOpenExternally, scope: .appGroup)
            preferences.setBool(alwaysOpenExternally, PreferenceKeys.alwaysOpenExternally, scope: .standard)
        }
    }

    /// A tab tapped inside a space floats as a preview card over the spaces
    /// instead of opening in the browser. Off by default; read by the spaces
    /// screen.
    var peekSpaceTabs: Bool {
        didSet { preferences.setBool(peekSpaceTabs, PreferenceKeys.peekSpaceTabs, scope: .standard) }
    }

    /// How shared/in-app tabs are saved: pinned (default) or normal. Written
    /// to both stores so the Share Extension reads the same choice.
    var saveKind: SaveKind {
        didSet {
            guard saveKind != oldValue else { return }
            preferences.setString(saveKind.rawValue, PreferenceKeys.saveKind, scope: .appGroup)
            preferences.setString(saveKind.rawValue, PreferenceKeys.saveKind, scope: .standard)
        }
    }

    /// What a cold start shows. `.tabs` by default; read by `BrowserModel`
    /// once per process launch. The old "Open into search" toggle is folded
    /// into this on first read.
    var launchDestination: LaunchDestination {
        didSet {
            guard launchDestination != oldValue else { return }
            preferences.setString(launchDestination.rawValue, PreferenceKeys.launchDestination, scope: .standard)
            preferences.remove(PreferenceKeys.openIntoSearch, scope: .standard)
        }
    }

    /// Pages stay open like in any browser, unless this is on: then only the
    /// ones the user keeps do. Off by default; read by `OpenPagesStore`.
    var keepOnlyChosenPages: Bool {
        didSet { preferences.setBool(keepOnlyChosenPages, PreferenceKeys.keepOnlyChosenPages, scope: .standard) }
    }

    /// A tapped link to an app's site opens that app at once (iOS's own
    /// universal links), unless this is on: then the link stays in the
    /// browser and a known app is offered. Off by default; read by
    /// `MiniBrowserModel`.
    var askBeforeOpeningApps: Bool {
        didSet { preferences.setBool(askBeforeOpeningApps, PreferenceKeys.askBeforeOpeningApps, scope: .standard) }
    }

    /// How long an open page stays once it was last used. A month by default;
    /// read by `OpenPagesStore`.
    var keptPageLifetime: KeptPageLifetime {
        didSet { preferences.setString(keptPageLifetime.rawValue, PreferenceKeys.keptPageLifetime, scope: .standard) }
    }

    /// Show every page in the mini-browser dark, unless it has a dark look of
    /// its own. Off by default; read by `MiniBrowserModel`.
    var forceDark: Bool {
        didSet { preferences.setBool(forceDark, PreferenceKeys.forceDark, scope: .standard) }
    }

    /// Whether "Force dark mode" darkens always or only while the device is
    /// dark. `.always` by default; read by `MiniBrowserModel`.
    var forceDarkSchedule: ForceDarkSchedule {
        didSet {
            guard forceDarkSchedule != oldValue else { return }
            preferences.setString(forceDarkSchedule.rawValue, PreferenceKeys.forceDarkSchedule, scope: .standard)
        }
    }

    /// How many essentials sit on one grid row: adaptive (default) or a fixed
    /// 1–5. Read by `BrowserModel` for the start-page grid.
    var essentialsColumns: EssentialsColumns {
        didSet {
            guard essentialsColumns != oldValue else { return }
            preferences.setString(essentialsColumns.rawValue, PreferenceKeys.essentialsColumns, scope: .appGroup)
            preferences.setString(essentialsColumns.rawValue, PreferenceKeys.essentialsColumns, scope: .standard)
        }
    }

    /// The spaces open the whole width, with a handle on their left edge back
    /// to the browser. Off by default; read by the browser screen.
    var spacesFullScreen: Bool {
        didSet { preferences.setBool(spacesFullScreen, PreferenceKeys.spacesFullScreen, scope: .standard) }
    }

    /// The browser shows only its lower bar, with back, forward, reload and
    /// the address in the page menu. Off by default; read by the browser screen.
    var browserMinimalMode: Bool {
        didSet { preferences.setBool(browserMinimalMode, PreferenceKeys.browserMinimalMode, scope: .standard) }
    }

    /// The language pages are translated into. The empty string is the phone's
    /// own language, which is what a new install starts with.
    var translationTargetLanguage: String {
        didSet {
            guard translationTargetLanguage != oldValue else { return }
            preferences.setString(
                translationTargetLanguage,
                PreferenceKeys.translationTargetLanguage,
                scope: .standard
            )
        }
    }

    /// Pages are translated as they load, without a tap unless a site says
    /// "Always translate". Off by default; read by `MiniBrowserModel`.
    var translatePagesAutomatically: Bool {
        didSet {
            guard translatePagesAutomatically != oldValue else { return }
            preferences.setBool(
                translatePagesAutomatically,
                PreferenceKeys.translationAuto,
                scope: .standard
            )
        }
    }

    private let searchEngine: SearchEngineProviding
    private let preferences: PreferencesStoring
    private let signerOut: SessionSigningOut

    init(
        searchEngine: SearchEngineProviding = AppServices.searchEngine,
        preferences: PreferencesStoring = AppServices.preferences,
        signerOut: SessionSigningOut = AppServices.sessionSignerOut
    ) {
        self.searchEngine = searchEngine
        self.preferences = preferences
        self.signerOut = signerOut
        self.selectedSearchEngine = searchEngine.current
        self.customSearchEngines = searchEngine.custom
        let key = PreferenceKeys.alwaysOpenExternally
        self.alwaysOpenExternally = preferences.hasObject(key, scope: .appGroup)
            ? preferences.bool(key, scope: .appGroup)
            : preferences.bool(key, scope: .standard)
        self.saveKind = Self.loadSaveKind(preferences)
        self.peekSpaceTabs = preferences.bool(PreferenceKeys.peekSpaceTabs, scope: .standard)
        self.launchDestination = LaunchDestination.stored(in: preferences)
        self.keepOnlyChosenPages = preferences.bool(PreferenceKeys.keepOnlyChosenPages, scope: .standard)
        self.askBeforeOpeningApps = preferences.bool(PreferenceKeys.askBeforeOpeningApps, scope: .standard)
        self.keptPageLifetime = KeptPageLifetime.stored(in: preferences)
        self.forceDark = preferences.bool(PreferenceKeys.forceDark, scope: .standard)
        self.forceDarkSchedule = ForceDarkSchedule.stored(in: preferences)
        self.essentialsColumns = Self.loadEssentialsColumns(preferences)
        self.spacesFullScreen = preferences.bool(PreferenceKeys.spacesFullScreen, scope: .standard)
        self.browserMinimalMode = preferences.bool(PreferenceKeys.browserMinimalMode, scope: .standard)
        self.translationTargetLanguage =
            preferences.string(PreferenceKeys.translationTargetLanguage, scope: .standard) ?? ""
        self.translatePagesAutomatically =
            preferences.bool(PreferenceKeys.translationAuto, scope: .standard)
    }

    /// AppGroup first, standard defaults fallback, `.automatic` default.
    private static func loadEssentialsColumns(_ preferences: PreferencesStoring) -> EssentialsColumns {
        let key = PreferenceKeys.essentialsColumns
        if let raw = preferences.string(key, scope: .appGroup), let value = EssentialsColumns(rawValue: raw) {
            return value
        }
        if let raw = preferences.string(key, scope: .standard), let value = EssentialsColumns(rawValue: raw) {
            return value
        }
        return .automatic
    }

    /// AppGroup first, standard defaults fallback, `.pinned` default.
    private static func loadSaveKind(_ preferences: PreferencesStoring) -> SaveKind {
        let key = PreferenceKeys.saveKind
        if let raw = preferences.string(key, scope: .appGroup), let value = SaveKind(rawValue: raw) {
            return value
        }
        if let raw = preferences.string(key, scope: .standard), let value = SaveKind(rawValue: raw) {
            return value
        }
        return .pinned
    }

    /// Validates and appends a custom engine, selecting it on success.
    /// Returns nil on success, otherwise the reason the draft was rejected.
    @discardableResult
    func addCustomSearchEngine(name: String, template: String) -> SearchEngineValidation? {
        if let error = SearchEngineTemplate.validate(name: name, template: template) {
            return error
        }
        let engine = SearchEngine(
            id: UUID().uuidString,
            displayName: name.trimmingCharacters(in: .whitespacesAndNewlines),
            template: template.trimmingCharacters(in: .whitespacesAndNewlines),
            isBuiltIn: false
        )
        customSearchEngines.append(engine)
        searchEngine.custom = customSearchEngines
        selectedSearchEngine = engine
        return nil
    }

    /// Removes a custom engine. If it was selected, the choice falls back to
    /// DuckDuckGo. Built-ins are ignored.
    func deleteCustomSearchEngine(_ engine: SearchEngine) {
        guard !engine.isBuiltIn else { return }
        customSearchEngines.removeAll { $0.id == engine.id }
        searchEngine.custom = customSearchEngines
        if selectedSearchEngine.id == engine.id {
            selectedSearchEngine = .duckDuckGo
        }
    }

    func signOut() {
        signerOut.signOut()
    }
}
