import Foundation

enum BrowserNavigationPolicy {
    private static let webSchemes: Set<String> = ["http", "https", "about", "data", "blob", "file", "javascript"]

    static func loadsInWebView(_ url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased() else { return true }
        return webSchemes.contains(scheme)
    }

    /// The web address of a link or window, or nil for anything else. Decides
    /// what "Open in New Tab" is offered on, and what a window can load when
    /// no open pages are around to give it a page of its own.
    static func sameTabURL(_ url: URL?) -> URL? {
        guard let url, loadsInWebView(url) else { return nil }
        switch url.scheme?.lowercased() {
        case "http", "https":
            return url
        default:
            return nil
        }
    }

    /// The app name WebKit appends to the user agent: Safari's own ending.
    /// Without `Version/… Safari/…` sites read the page as an in-app web view,
    /// and some send it away instead of answering - X redirects to
    /// `x-safari-https://`, which only Safari opens, so the page stayed blank.
    static func safariApplicationName(systemVersion: String) -> String {
        "Version/\(safariVersion(systemVersion)) Mobile/15E148 Safari/604.1"
    }

    /// The whole user agent for "Request Desktop Site": Safari on a Mac, as
    /// Safari on iPhone sends it. WebKit adds the app name in desktop mode
    /// too, and its `Mobile` token would bring the mobile site back.
    static func desktopUserAgent(systemVersion: String) -> String {
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/\(safariVersion(systemVersion)) Safari/605.1.15"
    }

    /// `26.1` from `26.1.2`; `26.0` from `26`.
    private static func safariVersion(_ systemVersion: String) -> String {
        let parts = systemVersion.split(separator: ".")
        let major = parts.first.map(String.init) ?? "26"
        let minor = parts.count > 1 ? String(parts[1]) : "0"
        return "\(major).\(minor)"
    }

    /// Another app opens only from a link the user tapped in the main page.
    /// Script, redirect and iframe navigations to app schemes are dropped,
    /// matching the Android policy.
    static func opensExternally(userTapped: Bool, isMainFrame: Bool) -> Bool {
        userTapped && isMainFrame
    }

    /// What a link to another app does.
    enum ExternalSchemeAction: Equatable {
        /// The app opens at once: a message the reader certainly meant.
        case openNow
        /// The reader is asked first, named after the app when it is known.
        /// Nil names an app this browser does not recognise.
        case ask(appName: String?)
        /// Nothing happens, silently.
        case block
    }

    /// Schemes whose whole purpose is a message: tapping one is unambiguous,
    /// so no question comes between the tap and the app.
    private static let directSchemes: Set<String> = ["mailto", "tel", "sms", "facetime", "facetime-audio"]

    /// The apps a tapped link most often points at. A scheme not listed here
    /// still gets the question, just without the app's name.
    private static let appNames: [String: String] = [
        "instagram": "Instagram",
        "whatsapp": "WhatsApp",
        "spotify": "Spotify",
        "youtube": "YouTube",
        "twitter": "X",
        "x": "X",
        "fb": "Facebook",
        "facebook": "Facebook",
        "maps": "Maps",
        "googlemaps": "Maps",
        "comgooglemaps": "Maps",
    ]

    /// The app a scheme belongs to, when it is one this browser knows.
    static func appName(forScheme scheme: String?) -> String? {
        guard let scheme = scheme?.lowercased() else { return nil }
        return appNames[scheme]
    }

    /// A non-web link, as Safari treats it: `mailto:`, `tel:` and their kind
    /// open at once; every other app is asked about first. Only a tap in the
    /// main frame counts; script, redirect and iframe navigations are dropped,
    /// as on Android.
    ///
    /// Android deliberately differs in having an "Ask before opening apps"
    /// switch: it can see which installed app claims a link. iOS can't, so
    /// there is no switch here and links behave as in Safari.
    ///
    /// http(s) is never handed off here: `loadsInWebView` keeps it in the web
    /// view. A tapped web link to another site whose app is installed (a
    /// universal link) goes to that app all the same: WebKit and iOS do that
    /// themselves when the tap is allowed.
    static func externalSchemeAction(
        _ url: URL,
        tapped: Bool,
        mainFrame: Bool
    ) -> ExternalSchemeAction {
        guard !loadsInWebView(url) else { return .block }
        guard opensExternally(userTapped: tapped, isMainFrame: mainFrame),
              let scheme = url.scheme?.lowercased() else { return .block }
        if directSchemes.contains(scheme) { return .openNow }
        return .ask(appName: appNames[scheme])
    }
}

/// "HTTPS-only mode": a page on `http://` is loaded over `https://` instead.
/// Where the site has no HTTPS the reader is asked before it is opened as it
/// was typed (see `BrowserPageError.httpsUnavailable`).
enum HTTPSOnly {
    /// Names that can only be reached on the reader's own network, where no
    /// certificate can exist.
    private static let localSuffixes = [".local", ".localhost", ".internal", ".lan", ".home.arpa"]

    /// The `https://` address that stands in for `url`, or nil when `url`
    /// loads as it is: it is not `http://`, its host is local or a bare IP
    /// address, it names a port of its own (a development server), or the
    /// reader chose to continue over HTTP for its host.
    static func upgrade(_ url: URL, except exceptions: Set<String>) -> URL? {
        guard url.scheme?.lowercased() == "http",
              let host = url.host?.lowercased(), !host.isEmpty,
              !isLocal(host), !exceptions.contains(exceptionKey(host)),
              var parts = URLComponents(url: url, resolvingAgainstBaseURL: false),
              parts.port == nil || parts.port == 80
        else { return nil }
        parts.scheme = "https"
        parts.port = nil
        return parts.url
    }

    /// The same address over HTTP: where "Continue over HTTP" goes.
    static func downgrade(_ url: URL) -> URL? {
        guard url.scheme?.lowercased() == "https",
              var parts = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return nil }
        parts.scheme = "http"
        return parts.url
    }

    /// What an exception for a site is stored under.
    static func exceptionKey(_ host: String) -> String {
        var key = host.lowercased()
        while key.hasSuffix(".") { key.removeLast() }
        return key
    }

    /// A single-label name, a local suffix, or an IP address.
    private static func isLocal(_ host: String) -> Bool {
        let name = exceptionKey(host)
        if !name.contains(".") || name.contains(":") { return true }
        if localSuffixes.contains(where: { name.hasSuffix($0) }) { return true }
        return name.split(separator: ".").allSatisfy { Int($0) != nil }
    }
}
