import Foundation
import Observation

/// What the reader decided for one site. The names and the keys are shared
/// with the Android app.
enum SiteTranslationRule: String, CaseIterable, Identifiable, Sendable {
    case `default`
    case always
    case never

    var id: String { rawValue }
}

/// The site rules the browser asks. A private page gets a store of its own,
/// which reads nothing saved and writes nothing down.
@MainActor
protocol SiteTranslationRules: AnyObject {
    func rule(for host: String) -> SiteTranslationRule
    func set(_ rule: SiteTranslationRule, for host: String)
}

/// The reader's site rules, kept on this phone only. A host is in at most one
/// list: setting a rule takes the host out of the other one.
///
/// Android port: `TranslationSettings` in `data/TranslationSettings.kt`.
@MainActor
@Observable
final class SiteTranslationRuleStore: SiteTranslationRules {
    static let shared = SiteTranslationRuleStore()

    enum Keys {
        static let alwaysSites = "page_translation_always_sites"
        static let neverSites = "page_translation_never_sites"
    }

    private(set) var alwaysSites: Set<String>
    private(set) var neverSites: Set<String>
    /// Nil for private pages: their rules end with the page.
    @ObservationIgnored private let defaults: UserDefaults?

    /// Rules that end with the private page: nothing read, nothing written.
    static func inMemory() -> SiteTranslationRuleStore {
        SiteTranslationRuleStore(memoryOnly: ())
    }

    private init(memoryOnly: Void) {
        defaults = nil
        alwaysSites = []
        neverSites = []
    }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        alwaysSites = Set(defaults.stringArray(forKey: Keys.alwaysSites) ?? [])
        neverSites = Set(defaults.stringArray(forKey: Keys.neverSites) ?? [])
    }

    func rule(for host: String) -> SiteTranslationRule {
        let site = blockingSiteKey(host)
        if alwaysSites.contains(site) { return .always }
        if neverSites.contains(site) { return .never }
        return .default
    }

    func set(_ rule: SiteTranslationRule, for host: String) {
        let site = blockingSiteKey(host)
        guard !site.isEmpty else { return }
        alwaysSites.remove(site)
        neverSites.remove(site)
        switch rule {
        case .always: alwaysSites.insert(site)
        case .never: neverSites.insert(site)
        case .default: break
        }
        save()
    }

    private func save() {
        guard let defaults else { return }
        defaults.set(alwaysSites.sorted(), forKey: Keys.alwaysSites)
        defaults.set(neverSites.sorted(), forKey: Keys.neverSites)
    }
}
