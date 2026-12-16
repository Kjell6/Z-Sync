import Foundation

/// Where the page being shared is saved already, as the share sheet's pill
/// says it.
///
/// Android port: `SavedPage` in `data/SavedPage.kt`.
enum SavedPage: Equatable, Sendable {
    case pinned, essential, bookmarked

    /// For each space, whether it holds `url` already: as a pinned tab (its
    /// folders and split views included) or as an essential it shows. Normal
    /// tabs come and go and a live folder fills itself, so neither counts.
    static func places(of url: String, in snapshot: ZenSnapshot) -> [String: SavedPage] {
        let key = PageAddress.key(url)
        func holds(_ tabs: [ZenTab]) -> Bool { tabs.contains { PageAddress.key($0.url) == key } }
        func holds(_ folder: ZenFolder) -> Bool {
            folder.live == nil && (holds(folder.tabs) || (folder.subfolders ?? []).contains { holds($0) })
        }
        var places: [String: SavedPage] = [:]
        for space in snapshot.spaces {
            let pinned = space.pinned.contains { item in
                switch item {
                case .tab(let tab): return holds([tab])
                case .folder(let folder): return holds(folder)
                case .split(let split): return holds(split.tabs)
                }
            }
            if pinned {
                places[space.id] = .pinned
            } else if holds(snapshot.essentials(for: space)) {
                places[space.id] = .essential
            }
        }
        return places
    }

    /// The bookmark sources whose tree holds `url`, in whatever folder.
    static func sources(
        holding url: String,
        in trees: [BookmarksSource: [BookmarkNode]]
    ) -> Set<BookmarksSource> {
        let key = PageAddress.key(url)
        func holds(_ nodes: [BookmarkNode]) -> Bool {
            nodes.contains { node in
                if node.kind == .bookmark, let address = node.url, PageAddress.key(address) == key { return true }
                return holds(node.children)
            }
        }
        return Set(trees.filter { holds($0.value) }.keys)
    }
}

/// When two links count as the same one. Only what never changes the page is
/// ignored: http or https, a leading "www.", a trailing slash, an anchor in
/// the page and known tracking parameters. Everything else, such as the video
/// in `?v=`, is part of the address. It only compares: what is saved is always
/// the link as it was shared.
///
/// Taken apart by hand, not with `URLComponents`, so iOS and Android agree on
/// every address (`java.net.URI` refuses some that `URL` accepts). The two
/// test suites share their cases.
enum PageAddress {
    static func key(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let separator = trimmed.range(of: "://") else { return trimmed }
        let scheme = trimmed[..<separator.lowerBound].lowercased()
        guard scheme == "http" || scheme == "https" else { return trimmed }

        let (address, fragment) = split(trimmed[separator.upperBound...], at: "#")
        let (location, query) = split(address, at: "?")
        let slash = location.firstIndex(of: "/") ?? location.endIndex

        var host = location[..<slash].lowercased()
        let defaultPort = scheme == "http" ? ":80" : ":443"
        if host.hasSuffix(defaultPort) { host.removeLast(defaultPort.count) }
        if host.hasPrefix("www.") { host.removeFirst(4) }

        var path = location[slash...]
        while path.hasSuffix("/") { path.removeLast() }

        let parameters = query.split(separator: "&").filter { !isTracking($0, host: host) }
        var key = host + path
        if !parameters.isEmpty { key += "?" + parameters.joined(separator: "&") }
        if isRoute(fragment) { key += "#" + fragment }
        return escaped(key)
    }

    private static func split(_ text: Substring, at mark: Character) -> (Substring, Substring) {
        guard let index = text.firstIndex(of: mark) else { return (text, "") }
        return (text[..<index], text[text.index(after: index)...])
    }

    /// A fragment that says more than where to scroll: `#/inbox` and
    /// `#gid=2` are pages of their own, `#history` and a text highlight are not.
    private static func isRoute(_ fragment: Substring) -> Bool {
        !fragment.hasPrefix(":~:") && fragment.contains { $0 == "/" || $0 == "!" || $0 == "=" }
    }

    /// Parameters that only say where a click came from.
    private static let tracking: Set<String> = [
        "fbclid", "gclid", "gbraid", "wbraid", "dclid", "gad_source", "gad_campaignid", "srsltid",
        "msclkid", "twclid", "ttclid", "yclid", "igsh", "igshid", "mc_cid", "mc_eid",
        "_hsenc", "_hsmi", "mkt_tok", "vero_id", "oly_anon_id", "oly_enc_id",
    ]

    /// Short names other sites use for real content: share marks only here.
    private static let trackingBySite: [String: Set<String>] = [
        "youtube.com": ["si", "feature", "pp"],
        "youtu.be": ["si", "feature"],
        "spotify.com": ["si"],
        "x.com": ["s", "t"],
        "twitter.com": ["s", "t"],
    ]

    private static func isTracking(_ parameter: Substring, host: String) -> Bool {
        let name = (parameter.split(separator: "=", omittingEmptySubsequences: false).first ?? "").lowercased()
        if name.hasPrefix("utm_") || tracking.contains(name) { return true }
        return trackingBySite.contains { site, names in
            names.contains(name) && (host == site || host.hasSuffix("." + site))
        }
    }

    /// What an address may spell out; everything else is escaped.
    private static let plain = Set(
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#@!$&'()*+,;=".utf8
    )

    /// One spelling for the same characters: `ü` and `%c3%bc` are `%C3%BC`,
    /// and `|` is `%7C`, as `URL` writes a shared link while a synced one
    /// keeps its own spelling.
    private static func escaped(_ text: String) -> String {
        let digits = Array("0123456789ABCDEF".utf8)
        func isHex(_ byte: UInt8) -> Bool {
            (48...57).contains(byte) || (65...70).contains(byte) || (97...102).contains(byte)
        }
        func upper(_ byte: UInt8) -> UInt8 { byte >= 97 ? byte - 32 : byte }

        let bytes = Array(text.utf8)
        var out: [UInt8] = []
        out.reserveCapacity(bytes.count)
        var index = 0
        while index < bytes.count {
            let byte = bytes[index]
            if byte == 37, index + 2 < bytes.count, isHex(bytes[index + 1]), isHex(bytes[index + 2]) {
                out += [37, upper(bytes[index + 1]), upper(bytes[index + 2])]
                index += 3
                continue
            }
            if plain.contains(byte) {
                out.append(byte)
            } else {
                out += [37, digits[Int(byte >> 4)], digits[Int(byte & 15)]]
            }
            index += 1
        }
        return String(decoding: out, as: UTF8.self)
    }
}
