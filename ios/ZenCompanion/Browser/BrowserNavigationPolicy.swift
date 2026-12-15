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

    /// A non-web link: `mailto:`, `tel:` and their kind open at once; every
    /// other app opens at once too, or is asked about first when
    /// [askBeforeApps] is on. Only a tap in the main frame counts; script,
    /// redirect and iframe navigations are dropped, as on Android.
    ///
    /// http(s) is never handed off here: `loadsInWebView` keeps it in the web
    /// view (see `webLinkAction` for the apps that own a site).
    static func externalSchemeAction(
        _ url: URL,
        tapped: Bool,
        mainFrame: Bool,
        askBeforeApps: Bool
    ) -> ExternalSchemeAction {
        guard !loadsInWebView(url) else { return .block }
        guard opensExternally(userTapped: tapped, isMainFrame: mainFrame),
              let scheme = url.scheme?.lowercased() else { return .block }
        if directSchemes.contains(scheme) || !askBeforeApps { return .openNow }
        return .ask(appName: appNames[scheme])
    }

    /// What a tapped web link to another site does.
    enum WebLinkAction: Equatable {
        /// WebKit loads it. For a tap, iOS itself first hands it to an
        /// installed app that owns the site (a universal link), unasked.
        case allow
        /// Loaded here as the app's own load, which iOS never hands to an
        /// app: "Ask before opening apps" is on.
        case stayInBrowser
        /// As `stayInBrowser`, and the app named is offered in a notice when
        /// `scheme` shows it is installed.
        case offer(appName: String, scheme: String)
    }

    /// An app that owns a site, known by name so the reader can be asked.
    struct KnownApp: Equatable {
        let name: String
        /// A scheme the app registers, asked with `canOpenURL` to see whether
        /// it is installed. Listed in `LSApplicationQueriesSchemes`.
        let scheme: String
    }

    /// Apps whose site links iOS hands over, and that are worth asking about.
    /// iOS doesn't tell an app which other app owns a web address, so only
    /// these are offered; any other stays in the browser while asking is on.
    static let knownApps: [String: KnownApp] = {
        let apps: [(domains: [String], app: KnownApp)] = [
            (["youtube.com", "youtu.be"], KnownApp(name: "YouTube", scheme: "youtube")),
            (["instagram.com"], KnownApp(name: "Instagram", scheme: "instagram")),
            (["x.com", "twitter.com"], KnownApp(name: "X", scheme: "twitter")),
            (["facebook.com", "fb.com", "fb.me"], KnownApp(name: "Facebook", scheme: "fb")),
            (["threads.net", "threads.com"], KnownApp(name: "Threads", scheme: "barcelona")),
            (["spotify.com"], KnownApp(name: "Spotify", scheme: "spotify")),
            (["wa.me", "whatsapp.com"], KnownApp(name: "WhatsApp", scheme: "whatsapp")),
            (["t.me", "telegram.me"], KnownApp(name: "Telegram", scheme: "tg")),
            (["reddit.com"], KnownApp(name: "Reddit", scheme: "reddit")),
            (["linkedin.com"], KnownApp(name: "LinkedIn", scheme: "linkedin")),
            (["pinterest.com", "pin.it"], KnownApp(name: "Pinterest", scheme: "pinterest")),
            (["tiktok.com"], KnownApp(name: "TikTok", scheme: "tiktok")),
            (["discord.com", "discord.gg"], KnownApp(name: "Discord", scheme: "discord")),
            (["twitch.tv"], KnownApp(name: "Twitch", scheme: "twitch")),
            (["netflix.com"], KnownApp(name: "Netflix", scheme: "nflx")),
            (["soundcloud.com"], KnownApp(name: "SoundCloud", scheme: "soundcloud")),
            (["github.com"], KnownApp(name: "GitHub", scheme: "github")),
            (["zoom.us"], KnownApp(name: "Zoom", scheme: "zoomus")),
            (["music.apple.com"], KnownApp(name: "Music", scheme: "music")),
            (["apps.apple.com"], KnownApp(name: "App Store", scheme: "itms-apps")),
            (["maps.apple.com"], KnownApp(name: "Maps", scheme: "maps")),
            (["maps.app.goo.gl", "maps.google.com"], KnownApp(name: "Google Maps", scheme: "comgooglemaps")),
            (["drive.google.com"], KnownApp(name: "Google Drive", scheme: "googledrive")),
            (["mail.google.com"], KnownApp(name: "Gmail", scheme: "googlegmail")),
        ]
        var byDomain: [String: KnownApp] = [:]
        for entry in apps {
            for domain in entry.domains { byDomain[domain] = entry.app }
        }
        return byDomain
    }()

    /// The known app for a host: its own domain or any name under it.
    static func knownApp(forHost host: String?) -> KnownApp? {
        guard var name = host?.lowercased() else { return nil }
        if name.hasSuffix(".") { name.removeLast() }
        while true {
            if let app = knownApps[name] { return app }
            guard let dot = name.firstIndex(of: ".") else { return nil }
            name = String(name[name.index(after: dot)...])
        }
    }

    /// The apps behind `docs.google.com`, told apart by the first path
    /// component: one host, three apps.
    static let googleDocsApps: [String: KnownApp] = [
        "document": KnownApp(name: "Google Docs", scheme: "googledocs"),
        "spreadsheets": KnownApp(name: "Google Sheets", scheme: "googlesheets"),
        "presentation": KnownApp(name: "Google Slides", scheme: "googleslides"),
    ]

    /// The known app for an address: by its host, and for Google Docs by the
    /// kind of file as well.
    static func knownApp(for url: URL) -> KnownApp? {
        if url.host?.lowercased() == "docs.google.com" {
            guard let kind = url.pathComponents.dropFirst().first else {
                // A bare host opens the Docs home, which the Docs app takes.
                return googleDocsApps["document"]
            }
            return googleDocsApps[kind]
        }
        return knownApp(forHost: url.host)
    }

    /// A tapped web link while "Ask before opening apps" is on: iOS would
    /// hand it to the app that owns its site, unasked, so it is loaded here
    /// instead and a known app is offered. Off, or for anything but a main
    /// frame tap to another site, WebKit and iOS go on as always.
    ///
    /// Loading it anew is how this avoids the undocumented
    /// `WKNavigationActionPolicy` `+2`: iOS only hands a tap to an app, never
    /// a load the app itself starts.
    static func webLinkAction(from page: URL?, to target: URL, tapped: Bool, mainFrame: Bool, askBeforeApps: Bool) -> WebLinkAction {
        guard askBeforeApps, tapped, mainFrame else { return .allow }
        guard let scheme = target.scheme?.lowercased(), scheme == "http" || scheme == "https",
              let targetHost = target.host, !targetHost.isEmpty
        else { return .allow }
        if let pageHost = page?.host, !pageHost.isEmpty, BlockList.isSameSite(pageHost, targetHost) {
            return .allow
        }
        guard let app = knownApp(for: target) else { return .stayInBrowser }
        return .offer(appName: app.name, scheme: app.scheme)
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
