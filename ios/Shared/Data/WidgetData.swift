import AppIntents
import Foundation

/// What the home-screen and lock-screen widgets show, written by the app into
/// the app group and read by the widget extension. The spaces themselves are
/// not copied: the widgets read the spaces cache the app already keeps there.
struct WidgetData: Codable, Equatable {
    /// One tile of the search essentials, in the order the search shows them.
    struct Essential: Codable, Equatable, Identifiable {
        let id: String
        let url: String
        let title: String
        /// File name of the rendered icon in `WidgetData.iconsDirectory`, nil
        /// when the page has none: the tile then shows `letter`.
        var iconFile: String?
        /// The icon is one of Zen's line icons, drawn in black: the widget
        /// tints it to its own ink instead of showing it as it is.
        var tintsIcon: Bool
        var letter: String
    }

    var essentials: [Essential]
    var signedIn: Bool

    static let empty = WidgetData(essentials: [], signedIn: false)

    static var directory: URL {
        AppGroup.container.appendingPathComponent("widgets", isDirectory: true)
    }

    static var iconsDirectory: URL {
        directory.appendingPathComponent("icons", isDirectory: true)
    }

    private static var fileURL: URL {
        directory.appendingPathComponent("widget-data.json")
    }

    static func load() -> WidgetData {
        guard let data = try? Data(contentsOf: fileURL),
              let decoded = try? JSONDecoder().decode(WidgetData.self, from: data)
        else { return .empty }
        return decoded
    }

    func save() throws {
        try FileManager.default.createDirectory(at: Self.directory, withIntermediateDirectories: true)
        let data = try JSONEncoder().encode(self)
        try data.write(to: Self.fileURL, options: .atomic)
    }
}

/// The links the widgets open the app with: `tara://widget/<action>`.
/// Parsed by the app, built by the widgets, so both sides agree on one form.
enum WidgetLink: Equatable {
    case search
    case tabs
    case spaces
    case bookmarks
    /// The search essentials in Settings, from an empty essentials widget.
    case essentials
    case space(id: String)
    case open(URL)

    private static let scheme = "tara"
    private static let host = "widget"

    var url: URL {
        var components = URLComponents()
        components.scheme = Self.scheme
        components.host = Self.host
        switch self {
        case .search: components.path = "/search"
        case .tabs: components.path = "/tabs"
        case .spaces: components.path = "/spaces"
        case .bookmarks: components.path = "/bookmarks"
        case .essentials: components.path = "/essentials"
        case .space(let id):
            components.path = "/space"
            components.queryItems = [URLQueryItem(name: "id", value: id)]
        case .open(let url):
            components.path = "/open"
            components.queryItems = [URLQueryItem(name: "url", value: url.absoluteString)]
        }
        return components.url ?? URL(string: "tara://widget/search")!
    }

    /// The widget link in `url`, nil for any other link. `zsync://` is the
    /// app's older scheme and is accepted the same way.
    init?(url: URL) {
        guard let scheme = url.scheme?.lowercased(), scheme == "tara" || scheme == "zsync",
              url.host?.lowercased() == Self.host,
              let components = URLComponents(url: url, resolvingAgainstBaseURL: false)
        else { return nil }
        let value: (String) -> String? = { name in
            components.queryItems?.first(where: { $0.name == name })?.value
        }
        switch components.path.lowercased() {
        case "/search": self = .search
        case "/tabs": self = .tabs
        case "/spaces": self = .spaces
        case "/bookmarks": self = .bookmarks
        case "/essentials": self = .essentials
        case "/space":
            guard let id = value("id"), !id.isEmpty else { return nil }
            self = .space(id: id)
        case "/open":
            guard let raw = value("url"), let target = URL(string: raw),
                  let scheme = target.scheme?.lowercased(), scheme == "http" || scheme == "https"
            else { return nil }
            self = .open(target)
        default:
            return nil
        }
    }
}

// MARK: - Control Center

/// Hands a widget link from an App Intent to the app's UI: the intent runs in
/// the app process, possibly before the view that acts on it is up.
@MainActor
enum WidgetLinkInbox {
    static let arrived = Notification.Name("TaraWidgetLinkInboxArrived")
    private static var pending: WidgetLink?

    static func post(_ link: WidgetLink) {
        pending = link
        NotificationCenter.default.post(name: arrived, object: nil)
    }

    /// The link waiting, once.
    static func take() -> WidgetLink? {
        defer { pending = nil }
        return pending
    }
}

/// Opens Tara's search: the action behind the Search control in Control
/// Center (Android: the Quick Settings tile). It belongs to the app and the
/// widget extension both, so iOS runs it in the app it opens; an
/// `OpenURLIntent` from the extension alone does not open a custom scheme.
@available(iOS 18.0, *)
struct OpenTaraSearchIntent: AppIntent {
    static let title: LocalizedStringResource = "Search in Tara"
    static let description = IntentDescription("Opens Tara Browser's search.")
    static let isDiscoverable = false
    static let openAppWhenRun = true

    @MainActor
    func perform() async throws -> some IntentResult {
        WidgetLinkInbox.post(.search)
        return .result()
    }
}
