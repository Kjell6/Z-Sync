import Foundation
import Observation

/// Where the essentials in the search layer come from: a set picked in this
/// app, or the essentials synced from Zen.
enum SearchEssentialsSource: String, CaseIterable, Identifiable, Equatable {
    case custom
    case zen

    var id: String { rawValue }
}

/// One essential picked in this app. Kept on the phone only; Zen never sees it.
struct CustomEssential: Codable, Identifiable, Equatable {
    let id: String
    var url: String
    var title: String

    init(id: String = UUID().uuidString, url: String, title: String) {
        self.id = id
        self.url = url
        self.title = title
    }

    /// The page's name, or its host when the page had none.
    var displayTitle: String {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty { return trimmed }
        return URL(string: url)?.host ?? url
    }
}

/// One tile of the essentials row, whatever its source. A Zen essential keeps
/// its tab so the tile can draw Zen's own icon.
struct SearchEssential: Identifiable, Equatable {
    let id: String
    let url: String
    let title: String
    /// The synced tab behind the tile; nil for a custom essential.
    let tab: ZenTab?

    var isCustom: Bool { tab == nil }

    init(custom: CustomEssential) {
        id = "custom:\(custom.id)"
        url = custom.url
        title = custom.displayTitle
        tab = nil
    }

    init(tab: ZenTab) {
        id = "zen:\(tab.id)"
        url = tab.url
        title = tab.displayTitle
        self.tab = tab
    }

    /// The first letter of the name (or the host), for a tile whose page has
    /// no icon to show.
    var initial: String {
        let host = URL(string: url)?.host()?.replacingOccurrences(of: "www.", with: "") ?? ""
        // A name that is only the address starts at the site, not at "www.".
        var name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        if name.hasPrefix("www.") { name.removeFirst(4) }
        let source = name.isEmpty ? host : name
        return source.first.map { String($0).uppercased() } ?? "?"
    }

    /// The custom essential's own id, for removing it.
    var customID: String? {
        guard isCustom else { return nil }
        return String(id.dropFirst("custom:".count))
    }
}

/// A container Zen keeps its own essentials for. Zen does not sync container
/// names, so a container is named after the spaces that use it.
struct ZenEssentialsContainer: Identifiable, Equatable {
    /// The bucket key: "default", or the container's guid.
    let key: String
    let title: String

    var id: String { key }
    static let defaultKey = "default"
}

/// The essentials row in the search layer: whether it shows, where its tiles
/// come from, and the set picked in this app. One instance for the app, so the
/// settings page and the browser always agree.
@MainActor
@Observable
final class SearchEssentialsStore {
    static let shared = SearchEssentialsStore()

    /// The most custom essentials the row holds: four full rows.
    static let customLimit = 20

    /// The row shows in the search layer. On by default.
    var isEnabled: Bool {
        didSet {
            guard isEnabled != oldValue else { return }
            preferences.setBool(isEnabled, PreferenceKeys.searchEssentialsEnabled, scope: .standard)
        }
    }

    /// The source the user picked; nil until they pick one. Read it through
    /// `source(signedIn:)`, which also covers being signed out.
    private(set) var storedSource: SearchEssentialsSource?

    /// The Zen container whose essentials show when Zen keeps them per
    /// container. "default" until another is picked.
    var zenContainer: String {
        didSet {
            guard zenContainer != oldValue else { return }
            preferences.setString(zenContainer, PreferenceKeys.searchEssentialsContainer, scope: .standard)
        }
    }

    /// The essentials picked in this app, in row order.
    private(set) var custom: [CustomEssential]

    private let preferences: PreferencesStoring

    init(preferences: PreferencesStoring = AppServices.preferences) {
        self.preferences = preferences
        isEnabled = preferences.hasObject(PreferenceKeys.searchEssentialsEnabled, scope: .standard)
            ? preferences.bool(PreferenceKeys.searchEssentialsEnabled, scope: .standard)
            : true
        storedSource = preferences.string(PreferenceKeys.searchEssentialsSource, scope: .standard)
            .flatMap(SearchEssentialsSource.init(rawValue:))
        zenContainer = preferences.string(PreferenceKeys.searchEssentialsContainer, scope: .standard)
            ?? ZenEssentialsContainer.defaultKey
        custom = Self.decode(preferences.string(PreferenceKeys.searchEssentialsCustom, scope: .standard))
    }

    // MARK: Source

    /// The source in effect. Signed out, Zen has nothing to sync, so the
    /// custom set shows; a stored Zen choice comes back with the account.
    /// Without a choice, a signed-in phone starts from Zen's essentials.
    func source(signedIn: Bool) -> SearchEssentialsSource {
        guard signedIn else { return .custom }
        return storedSource ?? .zen
    }

    func setSource(_ source: SearchEssentialsSource) {
        guard storedSource != source else { return }
        storedSource = source
        preferences.setString(source.rawValue, PreferenceKeys.searchEssentialsSource, scope: .standard)
    }

    /// Whether a page can be added from the page menu: the row is on and
    /// shows the custom set. Zen's essentials are read-only here.
    func acceptsAdditions(signedIn: Bool) -> Bool {
        isEnabled && source(signedIn: signedIn) == .custom
    }

    // MARK: Tiles

    /// The tiles the search layer shows. Empty when the row is off.
    func tiles(snapshot: ZenSnapshot, signedIn: Bool) -> [SearchEssential] {
        guard isEnabled else { return [] }
        return previewTiles(source: source(signedIn: signedIn), snapshot: snapshot)
    }

    /// The tiles one source would show, whether or not the row is on.
    func previewTiles(source: SearchEssentialsSource, snapshot: ZenSnapshot) -> [SearchEssential] {
        switch source {
        case .custom:
            return custom.map(SearchEssential.init(custom:))
        case .zen:
            return zenTabs(in: snapshot)
                .filter { !$0.url.isEmpty }
                .map(SearchEssential.init(tab:))
        }
    }

    /// Zen's essentials for the chosen container, or the one shared set when
    /// Zen does not keep them per container.
    func zenTabs(in snapshot: ZenSnapshot) -> [ZenTab] {
        guard snapshot.isContainerSpecific else {
            return snapshot.essentials(for: snapshot.spaces.first ?? .fallback)
        }
        return snapshot.essentials(for: Self.space(forContainer: resolvedContainer(in: snapshot), in: snapshot))
    }

    /// The stored container, or the default one once it is gone from Zen.
    func resolvedContainer(in snapshot: ZenSnapshot) -> String {
        let keys = Self.containers(in: snapshot).map(\.key)
        return keys.contains(zenContainer) ? zenContainer : ZenEssentialsContainer.defaultKey
    }

    /// The containers to pick from: the default one first, then each
    /// container a space uses, in space order. Empty when Zen shares one set.
    static func containers(in snapshot: ZenSnapshot) -> [ZenEssentialsContainer] {
        guard snapshot.isContainerSpecific else { return [] }
        var result = [ZenEssentialsContainer(
            key: ZenEssentialsContainer.defaultKey,
            title: String(localized: "essentials.container.default")
        )]
        var order: [String] = []
        var names: [String: [String]] = [:]
        for space in snapshot.spaces {
            guard let guid = space.containerGuid, !guid.isEmpty else { continue }
            if names[guid] == nil { order.append(guid) }
            names[guid, default: []].append(space.name)
        }
        for guid in order {
            result.append(ZenEssentialsContainer(key: guid, title: names[guid, default: []].joined(separator: ", ")))
        }
        return result
    }

    /// A space that reads the container's bucket: one that uses the
    /// container, or a space without one for the default bucket.
    private static func space(forContainer key: String, in snapshot: ZenSnapshot) -> ZenSpace {
        if key == ZenEssentialsContainer.defaultKey {
            return snapshot.spaces.first { ($0.containerGuid ?? "").isEmpty } ?? .fallback
        }
        return snapshot.spaces.first { $0.containerGuid == key } ?? .fallback
    }

    // MARK: Custom set

    /// Whether the page at `url` is already one of the custom essentials.
    func containsCustom(url: URL?) -> Bool {
        guard let key = url.map(Self.matchKey) else { return false }
        return custom.contains { Self.matchKey($0.url) == key }
    }

    /// Adds the page at the end of the row. A page already in it, a full row
    /// or something that is not a web address is refused.
    @discardableResult
    func addCustom(url: URL, title: String) -> Bool {
        guard let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https",
              custom.count < Self.customLimit,
              !containsCustom(url: url) else { return false }
        custom.append(CustomEssential(url: url.absoluteString, title: title))
        persistCustom()
        return true
    }

    /// Whether what was typed on the settings page is an address that is
    /// already one of the custom essentials: it is refused for that reason,
    /// not because it is no address.
    func containsCustom(typed text: String) -> Bool {
        containsCustom(url: BrowserInput.typedURL(text.trimmingCharacters(in: .whitespacesAndNewlines)))
    }

    /// Adds what was typed on the settings page: an address, with or without
    /// its scheme. Returns false when it reads as no address at all.
    @discardableResult
    func addCustom(typed text: String, title: String) -> Bool {
        guard let url = BrowserInput.typedURL(text.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            return false
        }
        return addCustom(url: url, title: title)
    }

    func removeCustom(id: String) {
        custom.removeAll { $0.id == id }
        persistCustom()
    }

    func removeCustom(url: URL?) {
        guard let key = url.map(Self.matchKey) else { return }
        custom.removeAll { Self.matchKey($0.url) == key }
        persistCustom()
    }

    func renameCustom(id: String, title: String) {
        guard let index = custom.firstIndex(where: { $0.id == id }) else { return }
        custom[index].title = title.trimmingCharacters(in: .whitespacesAndNewlines)
        persistCustom()
    }

    /// Moves an essential one place towards the start (-1) or the end (+1).
    func moveCustom(id: String, by offset: Int) {
        guard let index = custom.firstIndex(where: { $0.id == id }) else { return }
        let target = index + offset
        guard custom.indices.contains(target) else { return }
        custom.swapAt(index, target)
        persistCustom()
    }

    private func persistCustom() {
        guard let data = try? JSONEncoder().encode(custom) else { return }
        preferences.setString(String(data: data, encoding: .utf8), PreferenceKeys.searchEssentialsCustom, scope: .standard)
    }

    private static func decode(_ raw: String?) -> [CustomEssential] {
        guard let data = raw?.data(using: .utf8),
              let list = try? JSONDecoder().decode([CustomEssential].self, from: data) else { return [] }
        return list
    }

    /// Two addresses are the same essential when they differ only in the
    /// scheme, a leading "www.", a trailing slash or the fragment.
    static func matchKey(_ url: URL) -> String {
        matchKey(url.absoluteString)
    }

    static func matchKey(_ raw: String) -> String {
        guard var components = URLComponents(string: raw) else { return raw.lowercased() }
        components.fragment = nil
        components.scheme = nil
        var host = components.host?.lowercased() ?? ""
        if host.hasPrefix("www.") { host.removeFirst(4) }
        components.host = host
        var text = components.string ?? raw
        if text.hasPrefix("//") { text.removeFirst(2) }
        while text.hasSuffix("/") { text.removeLast() }
        return text.lowercased()
    }

    // MARK: Layout

    /// How many tiles share a row: at most five, and rows as even as they can
    /// be. Five fit on one row, six are 3+3, seven 4+3, eight 4+4, nine 5+4,
    /// ten 5+5, eleven 4+4+3.
    static func columnCount(forItemCount count: Int) -> Int {
        guard count > 0 else { return 1 }
        let rows = (count + 4) / 5
        return (count + rows - 1) / rows
    }
}
