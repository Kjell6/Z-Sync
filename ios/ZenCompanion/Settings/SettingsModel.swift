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

    /// Where the spaces screen's action bar sits: bottom (default) or top.
    var toolbarPlacement: ToolbarPlacement {
        didSet {
            guard toolbarPlacement != oldValue else { return }
            preferences.setString(toolbarPlacement.rawValue, PreferenceKeys.toolbarPlacement, scope: .appGroup)
            preferences.setString(toolbarPlacement.rawValue, PreferenceKeys.toolbarPlacement, scope: .standard)
        }
    }

    /// Open the mini-browser with the search field focused whenever the app
    /// comes to the foreground. Off by default; read by `BrowserModel`.
    var openIntoSearch: Bool {
        didSet { preferences.setBool(openIntoSearch, PreferenceKeys.openIntoSearch, scope: .standard) }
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

    /// How many essentials sit on one grid row: adaptive (default) or a fixed
    /// 1–5. Read by `BrowserModel` for the start-page grid.
    var essentialsColumns: EssentialsColumns {
        didSet {
            guard essentialsColumns != oldValue else { return }
            preferences.setString(essentialsColumns.rawValue, PreferenceKeys.essentialsColumns, scope: .appGroup)
            preferences.setString(essentialsColumns.rawValue, PreferenceKeys.essentialsColumns, scope: .standard)
        }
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
        self.toolbarPlacement = Self.loadToolbarPlacement(preferences)
        self.openIntoSearch = preferences.bool(PreferenceKeys.openIntoSearch, scope: .standard)
        self.keepOnlyChosenPages = preferences.bool(PreferenceKeys.keepOnlyChosenPages, scope: .standard)
        self.askBeforeOpeningApps = preferences.bool(PreferenceKeys.askBeforeOpeningApps, scope: .standard)
        self.keptPageLifetime = KeptPageLifetime.stored(in: preferences)
        self.essentialsColumns = Self.loadEssentialsColumns(preferences)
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

    /// AppGroup first, standard defaults fallback, `.bottom` default.
    private static func loadToolbarPlacement(_ preferences: PreferencesStoring) -> ToolbarPlacement {
        let key = PreferenceKeys.toolbarPlacement
        if let raw = preferences.string(key, scope: .appGroup), let value = ToolbarPlacement(rawValue: raw) {
            return value
        }
        if let raw = preferences.string(key, scope: .standard), let value = ToolbarPlacement(rawValue: raw) {
            return value
        }
        return .bottom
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
