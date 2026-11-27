import Foundation

/// The page scripts behind "Force dark mode": the bundled Dark Reader build,
/// wrapped so it installs into `window.__zsDarkReader` and leaves a site's own
/// `window.DarkReader` alone, then our wrapper that keeps a site's own dark
/// look. Both ship as bundle resources and are read once.
///
/// Android port: `ForceDarkScript` in `ui/browser/ForceDark.kt`.
enum ForceDarkScript {
    /// The script for a document that is about to load. [active] says whether
    /// this page should be darkened: the setting, its schedule and whether the
    /// page is private are all decided by the caller.
    static func source(active: Bool) -> String {
        guard let bundle else { return "" }
        return "\(bundle)\nwindow.__zsForceDark && window.__zsForceDark(\(literal(active)));"
    }

    /// Switches a page that is already open. Answers `true` when the page's
    /// wrapper heard it; `false` means the script never ran there, so the
    /// whole [source] has to go in instead.
    static func toggle(active: Bool) -> String {
        "window.__zsForceDark ? (window.__zsForceDark(\(literal(active))), true) : false"
    }

    private static func literal(_ value: Bool) -> String {
        value ? "true" : "false"
    }

    /// Dark Reader, then the wrapper. The library's UMD build sees the closure's
    /// own `exports`, `module` and `define`, so it lands in
    /// `window.__zsDarkReader` whichever way it would have installed itself.
    private static let bundle: String? = {
        guard let reader = resource("darkreader", "js"),
              let wrapper = resource("force-dark", "js") else { return nil }
        return """
        (function (exports, module, define) {
        if (window.__zsDarkReader) return;
        var previous = window.DarkReader;
        \(reader)
        window.__zsDarkReader = window.DarkReader;
        if (previous === undefined) { delete window.DarkReader; } else { window.DarkReader = previous; }
        }).call(window);
        \(wrapper)
        """
    }()

    /// A bundled script's text; nil when the file is not in the app.
    private static func resource(_ name: String, _ ext: String) -> String? {
        guard let url = Bundle.main.url(forResource: name, withExtension: ext) else { return nil }
        return try? String(contentsOf: url, encoding: .utf8)
    }
}
