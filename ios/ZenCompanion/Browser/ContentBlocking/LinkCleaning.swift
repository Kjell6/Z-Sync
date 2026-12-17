import Foundation

/// Link cleaning: before a page loads, tracking parameters (`utm_*`, `fbclid`,
/// `gclid`, …) come off its address, and Facebook, Instagram and Google
/// redirect links and AMP viewers give way to the page they point to. Returns
/// nil when the address stays as it is, and whenever it is unsure: a link must
/// always open. Pure text, so it runs the same in unit tests; the cases are
/// `shared/contract/protection/link-cleaning.json`.
///
/// Based on FarPrince's web tracking protection (issue #197).
/// Mirrored on Android in `LinkCleaning.kt`.
enum LinkCleaning {
    /// Parameters that only say where a click came from. Names compare in lower case.
    private static let trackingParameters: Set<String> = [
        "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "twclid", "ttclid",
        "yclid", "ysclid", "li_fat_id", "igshid", "mc_eid", "mc_cid", "_hsenc", "_hsmi", "mkt_tok",
        "vero_id", "vero_conv", "oly_enc_id", "oly_anon_id", "_openstat", "wickedid",
    ]
    private static let trackingPrefix = "utm_"

    /// Parameters the AMP viewers add to the page's own address.
    private static let ampParameters: Set<String> = ["amp_js_v", "amp_gsa", "usqp", "amp_lite"]

    /// A signed address: the server checks the query against a signature, so
    /// taking a parameter off would break it. Its query stays as written.
    private static let signatureParameters: Set<String> = [
        "signature", "sig", "x-amz-signature", "x-goog-signature", "hmac", "hash", "token", "expires",
    ]

    private static let facebookRedirectHosts: Set<String> = [
        "l.facebook.com", "lm.facebook.com", "l.messenger.com", "www.facebook.com", "facebook.com",
    ]

    static func clean(_ url: String) -> String? {
        var current = url
        // An unwrapped address can itself be a wrapper (a redirect to an AMP viewer).
        for _ in 0..<2 {
            guard let next = step(current) else { break }
            current = next
        }
        return current == url ? nil : current
    }

    /// The host the rules read from `url`, or nil for an address they leave alone.
    static func host(_ url: String) -> String? { split(url)?.host }

    /// True when `url` is a redirect link or AMP viewer, not just a page with parameters.
    static func unwraps(_ url: String) -> Bool {
        guard let parts = split(url) else { return false }
        return ampTarget(parts) != nil || redirectTarget(parts) != nil
    }

    private static func step(_ url: String) -> String? {
        guard let parts = split(url) else { return nil }
        if let target = ampTarget(parts) {
            return strippedURL(target, extra: ampParameters) ?? target
        }
        if let target = redirectTarget(parts) {
            return strippedURL(target) ?? target
        }
        return stripped(parts)
    }

    /// An address cut into the pieces the rules read; the query stays as written.
    private struct Parts {
        let host: String
        let path: String
        let query: String?
        let fragment: String?
        /// Everything before the path: scheme, user, host and port as written.
        let origin: String
    }

    private static func split(_ url: String) -> Parts? {
        guard let schemeEnd = url.range(of: "://") else { return nil }
        let scheme = url[..<schemeEnd.lowerBound].lowercased()
        guard scheme == "http" || scheme == "https" else { return nil }
        var rest = String(url[schemeEnd.upperBound...])
        var fragment: String?
        if let hash = rest.firstIndex(of: "#") {
            fragment = String(rest[rest.index(after: hash)...])
            rest = String(rest[..<hash])
        }
        var query: String?
        if let mark = rest.firstIndex(of: "?") {
            query = String(rest[rest.index(after: mark)...])
            rest = String(rest[..<mark])
        }
        var authority = rest
        var path = ""
        if let slash = rest.firstIndex(of: "/") {
            authority = String(rest[..<slash])
            path = String(rest[slash...])
        }
        let afterUser = authority.components(separatedBy: "@").last ?? authority
        // An IPv6 host's colons are not a port. Without its brackets, as
        // `URL.host` gives it and the site switches store it.
        let host: String
        if afterUser.hasPrefix("[") {
            host = afterUser.firstIndex(of: "]").map { String(afterUser[afterUser.index(after: afterUser.startIndex)..<$0]).lowercased() } ?? ""
        } else {
            host = (afterUser.components(separatedBy: ":").first ?? "").lowercased()
        }
        // Only a host written as browsers send it (ASCII, or an IPv6 address):
        // anything else is left alone, and the address loads as it is.
        guard host.range(of: #"^(?:[a-z0-9._-]+|[0-9a-f:.]+)$"#, options: .regularExpression) != nil else { return nil }
        return Parts(
            host: host,
            path: path,
            query: query,
            fragment: fragment,
            origin: String(url[..<schemeEnd.upperBound]) + authority
        )
    }

    private static func rebuild(_ parts: Parts, query: String?) -> String {
        var result = parts.origin + parts.path
        if let query, !query.isEmpty { result += "?" + query }
        if let fragment = parts.fragment { result += "#" + fragment }
        return result
    }

    private static func pieces(_ query: String) -> [Substring] {
        query.split(separator: "&", omittingEmptySubsequences: false)
    }

    /// A query piece's name as written, before any `=`.
    private static func rawName(_ piece: Substring) -> String {
        String(piece.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)[0])
    }

    private static func isTracking(_ name: String) -> Bool {
        trackingParameters.contains(name) || name.hasPrefix(trackingPrefix)
    }

    /// `url` without its tracking parameters, or nil when it had none.
    private static func strippedURL(_ url: String, extra: Set<String> = []) -> String? {
        split(url).flatMap { stripped($0, extra: extra) }
    }

    private static func stripped(_ parts: Parts, extra: Set<String> = []) -> String? {
        guard let query = parts.query else { return nil }
        let all = pieces(query)
        let names = all.map { decode(rawName($0)).lowercased() }
        guard !names.contains(where: signatureParameters.contains) else { return nil }
        let kept = zip(all, names).filter { !isTracking($0.1) && !extra.contains($0.1) }.map(\.0)
        guard kept.count < all.count else { return nil }
        return rebuild(parts, query: kept.joined(separator: "&"))
    }

    /// The page behind a social or search redirect, when the address names one.
    private static func redirectTarget(_ parts: Parts) -> String? {
        if facebookRedirectHosts.contains(parts.host), parts.path == "/l.php" {
            return queryValue(parts, "u")
        }
        if parts.host == "l.instagram.com", parts.path == "/" {
            return queryValue(parts, "u")
        }
        if isGoogleHost(parts.host), parts.path == "/url" {
            return queryValue(parts, "url") ?? queryValue(parts, "q")
        }
        return nil
    }

    private static func isGoogleHost(_ host: String) -> Bool {
        let name = host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
        // `google.com`, a country domain (`google.de`) or a second-level one (`google.com.au`, `google.co.uk`).
        return name.range(of: #"^google\.(?:[a-z]{2,3}|com?\.[a-z]{2})$"#, options: .regularExpression) != nil
    }

    /// The decoded value of one parameter when it is an http(s) address with a host.
    private static func queryValue(_ parts: Parts, _ name: String) -> String? {
        guard let query = parts.query,
              let piece = pieces(query).first(where: { rawName($0) == name }) else { return nil }
        let halves = piece.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
        let value = decode(halves.count > 1 ? String(halves[1]) : "")
        return split(value) != nil ? value : nil
    }

    /// Percent-decoded; a `+` stays a plus, as an address's own does.
    private static func decode(_ text: String) -> String {
        text.replacingOccurrences(of: "+", with: "%2B").removingPercentEncoding ?? text
    }

    /// The address an AMP viewer or cache wraps, as an https address.
    private static func ampTarget(_ parts: Parts) -> String? {
        let inner: String
        if parts.host == "www.google.com" || parts.host == "google.com", parts.path.hasPrefix("/amp/s/") {
            inner = String(parts.path.dropFirst("/amp/s/".count))
        } else if parts.host == "cdn.ampproject.org" || parts.host.hasSuffix(".cdn.ampproject.org"),
                  parts.path.range(of: "^/[cvi]/s/", options: .regularExpression) != nil {
            inner = String(parts.path.dropFirst(5))
        } else {
            return nil
        }
        // The first piece must look like a host: "localhost-only" is not one.
        let host = inner.split(separator: "/", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
        guard host.contains("."), !host.hasPrefix("."), !host.hasSuffix(".") else { return nil }
        let target = "https://" + inner + (parts.query.map { "?" + $0 } ?? "") + (parts.fragment.map { "#" + $0 } ?? "")
        return split(target) != nil ? target : nil
    }
}

/// Link cleaning for one browser view: when it applies, and the ways back to
/// the link as it was. A site that sends the reader straight back to the
/// tracked address gets it: the second time it loads as it is. And when the
/// reader turns blocking off for the page, or reloads it without blocking, the
/// page that loads is the one the link named.
///
/// Mirrored on Android in `LinkCleaner` (`LinkCleaning.kt`).
struct LinkCleaner {
    /// How soon a site's way back to the tracked address counts as one.
    static let returnWindow: TimeInterval = 10

    private struct Cleaned {
        let original: String
        let cleaned: String
        let at: Date
        let unwrapped: Bool
    }

    private var last: Cleaned?
    /// The original address the next load lets through as it is.
    private var passThrough: String?

    /// The address to load instead of `url`, or nil to load it as it is.
    /// `allowed` says whether a host has tracker blocking on; the page the
    /// reader is on and both ends of the link must.
    mutating func cleaned(_ url: String, now: Date = Date(), allowed: (String?) -> Bool) -> String? {
        if let pass = passThrough, Self.sameAddress(pass, url) {
            passThrough = nil
            return nil
        }
        if let last, Self.sameAddress(last.original, url) {
            let elapsed = now.timeIntervalSince(last.at)
            if elapsed >= 0, elapsed <= Self.returnWindow { return nil }
        }
        // Cleaned already: this is the cleaned load itself, as it was decided.
        if let last, Self.sameAddress(last.cleaned, url) { return nil }
        guard let cleaned = LinkCleaning.clean(url),
              allowed(LinkCleaning.host(url)), allowed(LinkCleaning.host(cleaned)) else { return nil }
        last = Cleaned(original: url, cleaned: cleaned, at: now, unwrapped: LinkCleaning.unwraps(url))
        return cleaned
    }

    /// The link as it was, when `current` is the page it was cleaned into and
    /// cleaning no longer applies to it (`allowed` as above). Loading it then
    /// lets it through once. `samePageOnly`: only a link that named this
    /// same page (its tracking parameters taken off), not a redirect link or
    /// AMP viewer, whose own load would leave the page.
    mutating func original(of current: String?, samePageOnly: Bool = false, allowed: (String?) -> Bool) -> String? {
        guard let last, let current, Self.sameAddress(current, last.cleaned) else { return nil }
        if samePageOnly, last.unwrapped { return nil }
        guard !(allowed(LinkCleaning.host(last.original)) && allowed(LinkCleaning.host(last.cleaned))) else { return nil }
        passThrough = last.original
        self.last = nil
        return last.original
    }

    /// The cleaning just decided was not loaded: forget it, so a repeat is judged anew.
    mutating func forget() { last = nil }

    /// The same page: HTTPS-only may load an http:// address over https://,
    /// and the fragment never leaves the browser.
    static func sameAddress(_ a: String, _ b: String) -> Bool { key(a) == key(b) }

    /// `page` is `shown`, or the https:// address HTTPS-only loaded for an http:// one.
    static func sameOrUpgraded(_ shown: String, _ page: String) -> Bool {
        let a = withoutFragment(shown), b = withoutFragment(page)
        if a == b { return true }
        guard a.lowercased().hasPrefix("http://") else { return false }
        return b == "https://" + a.dropFirst(7)
    }

    private static func withoutFragment(_ url: String) -> String {
        url.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? url
    }

    private static func key(_ url: String) -> String {
        let page = url.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? url
        guard let range = page.range(of: "^https?://", options: [.regularExpression, .caseInsensitive]) else { return page }
        return String(page[range.upperBound...])
    }
}
