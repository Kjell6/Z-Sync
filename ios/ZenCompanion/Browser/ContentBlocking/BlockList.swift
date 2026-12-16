import Foundation

/// Resource types a domain rule may be limited to, shared between parsing,
/// runtime matching and WebKit rule generation.
///
/// Mirrored on Android in `BlockList.kt`.
struct BlockResourceType: OptionSet, Hashable, Sendable {
    let rawValue: UInt16

    static let script = BlockResourceType(rawValue: 1 << 0)
    static let image = BlockResourceType(rawValue: 1 << 1)
    static let stylesheet = BlockResourceType(rawValue: 1 << 2)
    static let xmlhttprequest = BlockResourceType(rawValue: 1 << 3)
    static let subdocument = BlockResourceType(rawValue: 1 << 4)
    static let media = BlockResourceType(rawValue: 1 << 5)
    static let font = BlockResourceType(rawValue: 1 << 6)
    static let ping = BlockResourceType(rawValue: 1 << 7)
    static let other = BlockResourceType(rawValue: 1 << 8)

    static let all: BlockResourceType = [
        .script, .image, .stylesheet, .xmlhttprequest, .subdocument, .media, .font, .ping, .other,
    ]

    static func fromOption(_ option: Substring) -> BlockResourceType? {
        switch option {
        case "script": .script
        case "image": .image
        case "stylesheet", "css": .stylesheet
        case "xmlhttprequest", "xhr", "fetch": .xmlhttprequest
        case "subdocument", "frame": .subdocument
        case "media": .media
        case "font": .font
        case "ping", "beacon": .ping
        case "object", "websocket", "other": .other
        default: nil
        }
    }

    /// WebKit `resource-type` names for every non-document type in this set.
    /// `subdocument` is emitted separately with `load-context: ["child-frame"]`
    /// so top-level page navigations are never blocked.
    var webKitNonDocumentTypes: [String] {
        var result: [String] = []
        if contains(.image) { result.append("image") }
        if contains(.stylesheet) { result.append("style-sheet") }
        if contains(.script) { result.append("script") }
        if contains(.font) { result.append("font") }
        if contains(.xmlhttprequest) || contains(.other) { result.append("raw") }
        if contains(.media) { result.append("media") }
        if contains(.ping) { result.append("ping") }
        return result
    }
}

/// The domain and URL-path rules of one EasyList-format filter list (EasyList
/// for ads, EasyPrivacy for trackers). Keeps whole-domain rules (`||ads.example^`)
/// and URL/path rules (`||site.example/ads/*`, `/pagead/`) with optional
/// third/first-party, resource-type and `$domain=` scopes, plus exceptions.
/// Raw regex rules, popups and page blocks are skipped.
///
/// Mirrored on Android in `BlockList.kt`; both read the same files.
struct BlockList: Sendable {
    /// A whole-domain blocking rule with extra conditions (resource types,
    /// first-party only, or `$domain=` site scope).
    struct ScopedRule: Hashable, Sendable {
        enum LoadType: Hashable, Sendable {
            case any
            case thirdParty
            case firstParty
        }

        let loadType: LoadType
        /// `nil` means all default subresource types.
        let resourceTypes: BlockResourceType?
        /// Positive `$domain=a.com|b.com` (mutually exclusive with `excludeDomains`).
        let includeDomains: Set<String>
        /// Negated `$domain=~a.com|~b.com` (mutually exclusive with `includeDomains`).
        let excludeDomains: Set<String>
    }

    /// A URL/path blocking or exception rule (`||site.example/ads/*`, `/pagead/`).
    struct UrlRule: Hashable, Sendable {
        let pattern: String
        let anchorDomain: String?
        let token: String
        let scope: ScopedRule
    }

    /// Blocked wherever they load.
    let anywhere: Set<String>
    /// Blocked only when loaded by a page on another site.
    let thirdParty: Set<String>
    /// Domain rules limited by resource type, first-party load, or `$domain=`.
    let scoped: [String: [ScopedRule]]
    /// URL/path blocking rules indexed by their rarest/longest token.
    let urlIndex: [String: [UrlRule]]
    /// All URL/path blocking rules (for rule count and WebKit JSON export).
    let urlRules: [UrlRule]
    /// URL/path exception rules (`@@...`) that undo blocks.
    let urlExceptions: [UrlRule]
    /// Exceptions: never blocked.
    let allowedEverywhere: Set<String>
    /// Exceptions: never blocked when the page is on the same site.
    let allowedFirstParty: Set<String>
    /// Exceptions: blocked domain to the sites where it is allowed.
    let allowedOn: [String: Set<String>]
    /// Sites the list leaves alone entirely (`$document` exceptions).
    let allowedPages: Set<String>
    /// The list's own version line, e.g. `202610242150`.
    let version: String?

    var ruleCount: Int {
        anywhere.count + thirdParty.count + scoped.values.reduce(0) { $0 + $1.count } + urlRules.count
    }

    /// True when a request to `requestHost` (optionally with full `requestURL`)
    /// from a page on `pageHost` is blocked.
    func blocks(
        requestHost: String,
        pageHost: String?,
        resourceType: BlockResourceType? = nil,
        requestURL: String? = nil
    ) -> Bool {
        let request = Self.normalized(requestHost)
        let page = pageHost.map(Self.normalized)
        if let page, Self.matchesSuffix(page, allowedPages) { return false }
        let thirdPartyRequest = page.map { !Self.isSameSite(request, $0) } ?? false
        let loweredURL = requestURL?.lowercased()
        let listed = Self.matchesSuffix(request, anywhere)
            || (thirdPartyRequest && Self.matchesSuffix(request, thirdParty))
            || matchesScoped(request: request, page: page, thirdParty: thirdPartyRequest, resourceType: resourceType)
            || (loweredURL.map { matchesUrlRules(url: $0, requestHost: request, page: page, thirdParty: thirdPartyRequest, resourceType: resourceType) } ?? false)
        guard listed else { return false }
        if Self.matchesSuffix(request, allowedEverywhere) { return false }
        if !thirdPartyRequest, Self.matchesSuffix(request, allowedFirstParty) { return false }
        if let page {
            for domain in Self.suffixes(of: request) {
                if let sites = allowedOn[domain], Self.matchesSuffix(page, sites) { return false }
            }
        }
        if let loweredURL, matchesUrlExceptions(url: loweredURL, requestHost: request, page: page, thirdParty: thirdPartyRequest, resourceType: resourceType) {
            return false
        }
        return true
    }

    private func matchesScope(
        _ rule: ScopedRule,
        page: String?,
        thirdParty: Bool,
        resourceType: BlockResourceType?
    ) -> Bool {
        switch rule.loadType {
        case .any: break
        case .thirdParty:
            guard page != nil, thirdParty else { return false }
        case .firstParty:
            guard page != nil, !thirdParty else { return false }
        }
        if let types = rule.resourceTypes {
            guard let resourceType, types.contains(resourceType) else { return false }
        }
        if !rule.includeDomains.isEmpty {
            guard let page, Self.matchesSuffix(page, rule.includeDomains) else { return false }
        }
        if !rule.excludeDomains.isEmpty {
            if let page, Self.matchesSuffix(page, rule.excludeDomains) { return false }
        }
        return true
    }

    private func matchesScoped(
        request: String,
        page: String?,
        thirdParty: Bool,
        resourceType: BlockResourceType?
    ) -> Bool {
        guard !scoped.isEmpty else { return false }
        for domain in Self.suffixes(of: request) {
            guard let rules = scoped[domain] else { continue }
            for rule in rules where matchesScope(rule, page: page, thirdParty: thirdParty, resourceType: resourceType) {
                return true
            }
        }
        return false
    }

    private func matchesUrlRules(
        url: String,
        requestHost: String,
        page: String?,
        thirdParty: Bool,
        resourceType: BlockResourceType?
    ) -> Bool {
        guard !urlIndex.isEmpty else { return false }
        var checked = Set<String>()
        // The "" bucket holds the few rules with no token that is a whole
        // word of the URL; they are tried for every request.
        for token in [""] + Self.tokens(in: url) where checked.insert(token).inserted {
            guard let bucket = urlIndex[token] else { continue }
            for rule in bucket {
                if let anchor = rule.anchorDomain, !Self.matchesDomain(requestHost, anchor) { continue }
                guard matchesScope(rule.scope, page: page, thirdParty: thirdParty, resourceType: resourceType) else { continue }
                if Self.matchesPattern(rule.pattern, url: url) { return true }
            }
        }
        return false
    }

    private func matchesUrlExceptions(
        url: String,
        requestHost: String,
        page: String?,
        thirdParty: Bool,
        resourceType: BlockResourceType?
    ) -> Bool {
        guard !urlExceptions.isEmpty else { return false }
        for rule in urlExceptions {
            if let anchor = rule.anchorDomain, !Self.matchesDomain(requestHost, anchor) { continue }
            // Exception scoped to types still allows all types when resourceType is nil,
            // matching whole-domain exception semantics (never over-block).
            let effectiveScope = resourceType == nil && rule.scope.resourceTypes != nil
                ? ScopedRule(loadType: rule.scope.loadType, resourceTypes: nil, includeDomains: rule.scope.includeDomains, excludeDomains: rule.scope.excludeDomains)
                : rule.scope
            guard matchesScope(effectiveScope, page: page, thirdParty: thirdParty, resourceType: resourceType) else { continue }
            if Self.matchesPattern(rule.pattern, url: url) { return true }
        }
        return false
    }

    // MARK: - Parsing

    /// Request types a rule may be limited to. An exception limited to some
    /// types still allows all of them so the app never over-blocks.
    private static let requestTypes: Set<Substring> = [
        "script", "image", "stylesheet", "css", "xmlhttprequest", "xhr", "fetch",
        "subdocument", "frame", "ping", "beacon", "media", "font", "object", "other", "websocket",
    ]

    static func parse(_ text: String) -> BlockList {
        var anywhere = Set<String>()
        var thirdParty = Set<String>()
        var scopedSeen: [String: Set<ScopedRule>] = [:]
        var scoped: [String: [ScopedRule]] = [:]
        var urlSeen = Set<UrlRule>()
        var urlRules: [UrlRule] = []
        var urlIndex: [String: [UrlRule]] = [:]
        var urlExceptionSeen = Set<UrlRule>()
        var urlExceptions: [UrlRule] = []
        var allowedEverywhere = Set<String>()
        var allowedFirstParty = Set<String>()
        var allowedOn: [String: Set<String>] = [:]
        var allowedPages = Set<String>()
        var version: String?

        text.enumerateLines { raw, _ in
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty || line.hasPrefix("[") { return }
            if line.hasPrefix("!") {
                if version == nil { version = headerValue(line, prefix: "! Version:") }
                return
            }
            if line.contains("##") || line.contains("#@#") || line.contains("#?#") || line.contains("#$#") || line.contains("#%#") {
                return
            }
            let lower = line.lowercased()
            if let rule = DomainRule(lower) {
                if !rule.exception {
                    guard let scope = parseScope(rule.options) else { return }
                    if scope.resourceTypes == nil && scope.includeDomains.isEmpty && scope.excludeDomains.isEmpty && scope.loadType != .firstParty {
                        if scope.loadType == .thirdParty { thirdParty.insert(rule.domain) } else { anywhere.insert(rule.domain) }
                    } else if scopedSeen[rule.domain, default: []].insert(scope).inserted {
                        scoped[rule.domain, default: []].append(scope)
                    }
                    return
                }

                if rule.options.isEmpty {
                    allowedEverywhere.insert(rule.domain)
                    return
                }
                if let domains = rule.options.first(where: { $0.hasPrefix("domain=") }) {
                    let sites = domains.dropFirst("domain=".count)
                        .split(separator: "|")
                        // Only plain names: they go into the WebKit rule list as text.
                        .filter { !$0.isEmpty && $0.allSatisfy(DomainRule.isDomainCharacter) }
                        .map(String.init)
                    if !sites.isEmpty { allowedOn[rule.domain, default: []].formUnion(sites) }
                } else if rule.options.contains("document") {
                    allowedPages.insert(rule.domain)
                } else if rule.options.contains("~third-party") || rule.options.contains("1p") {
                    allowedFirstParty.insert(rule.domain)
                } else if rule.options.contains(where: { requestTypes.contains($0) || $0 == "third-party" || $0 == "3p" }) {
                    allowedEverywhere.insert(rule.domain)
                }
                // Element hiding and the like: nothing to undo here.
                return
            }

            if let parsed = parseUrlRule(lower) {
                if parsed.exception {
                    if urlExceptionSeen.insert(parsed.rule).inserted {
                        urlExceptions.append(parsed.rule)
                    }
                } else if urlSeen.insert(parsed.rule).inserted {
                    urlRules.append(parsed.rule)
                    urlIndex[parsed.rule.token, default: []].append(parsed.rule)
                }
            }
        }

        return BlockList(
            anywhere: anywhere,
            thirdParty: thirdParty,
            scoped: scoped,
            urlIndex: urlIndex,
            urlRules: urlRules,
            urlExceptions: urlExceptions,
            allowedEverywhere: allowedEverywhere,
            allowedFirstParty: allowedFirstParty,
            allowedOn: allowedOn,
            allowedPages: allowedPages,
            version: version
        )
    }

    private static func parseScope(_ options: [Substring]) -> ScopedRule? {
        var loadType: ScopedRule.LoadType = .any
        var positiveTypes: BlockResourceType = []
        var negatedTypes: BlockResourceType = []
        var includeDomains = Set<String>()
        var excludeDomains = Set<String>()

        for option in options {
            if option == "third-party" || option == "3p" {
                if loadType == .firstParty { return nil }
                loadType = .thirdParty
            } else if option == "~third-party" || option == "1p" || option == "~3p" {
                if loadType == .thirdParty { return nil }
                loadType = .firstParty
            } else if option == "all" || option == "important" {
                continue
            } else if option.hasPrefix("domain=") {
                let rawDomains = option.dropFirst("domain=".count).split(separator: "|", omittingEmptySubsequences: false)
                guard !rawDomains.isEmpty else { return nil }
                for entry in rawDomains {
                    let negated = entry.hasPrefix("~")
                    let name = negated ? entry.dropFirst() : entry
                    guard !name.isEmpty, name.allSatisfy(DomainRule.isDomainCharacter), name.contains(".") else {
                        return nil
                    }
                    if negated { excludeDomains.insert(String(name)) } else { includeDomains.insert(String(name)) }
                }
            } else if option.hasPrefix("~"), let type = BlockResourceType.fromOption(option.dropFirst()) {
                negatedTypes.insert(type)
            } else if let type = BlockResourceType.fromOption(option) {
                positiveTypes.insert(type)
            } else {
                // Popups, page blocks, redirects, CSP, etc.: not ours.
                return nil
            }
        }

        // WebKit forbids combining `if-domain` and `unless-domain` in one trigger,
        // and mixing positive/negated resource types is ill-defined: skip conservatively.
        if !includeDomains.isEmpty && !excludeDomains.isEmpty { return nil }
        if !positiveTypes.isEmpty && !negatedTypes.isEmpty { return nil }

        let resourceTypes: BlockResourceType?
        if !positiveTypes.isEmpty {
            resourceTypes = positiveTypes
        } else if !negatedTypes.isEmpty {
            let remaining = BlockResourceType.all.subtracting(negatedTypes)
            guard !remaining.isEmpty else { return nil }
            resourceTypes = remaining
        } else {
            resourceTypes = nil
        }

        return ScopedRule(
            loadType: loadType,
            resourceTypes: resourceTypes,
            includeDomains: includeDomains,
            excludeDomains: excludeDomains
        )
    }

    private static let commonTokens: Set<String> = [
        "http", "https", "www", "com", "net", "org", "html", "htm", "php", "asp", "jsp", "css", "png", "jpg", "gif",
    ]

    private static func parseUrlRule(_ line: String) -> (exception: Bool, rule: UrlRule)? {
        var rest = Substring(line)
        let exception = rest.hasPrefix("@@")
        if exception { rest = rest.dropFirst(2) }
        guard !rest.isEmpty else { return nil }

        // Split trailing `$options` when the suffix looks like ABP options (no `/`, `?`, or whitespace).
        var patternPart = rest
        var options: [Substring] = []
        if let dollar = rest.lastIndex(of: "$") {
            let after = rest[rest.index(after: dollar)...]
            if !after.isEmpty, !after.contains("/"), !after.contains("?"), !after.contains(" ") {
                patternPart = rest[..<dollar]
                options = after.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces)[...] }.filter { !$0.isEmpty }
            }
        }

        guard !patternPart.isEmpty else { return nil }
        // Raw `/regex/` rules are skipped; plain path rules like `/pagead/js/` are kept.
        if isRawRegex(patternPart) { return nil }
        // WebKit `url-filter` requires printable ASCII without quotes or spaces.
        guard patternPart.allSatisfy({ ch in
            guard let ascii = ch.asciiValue else { return false }
            return ascii >= 0x21 && ascii <= 0x7E && ch != "\""
        }) else { return nil }

        guard let scope = parseScope(options) else { return nil }

        var anchorDomain: String?
        if patternPart.hasPrefix("||") {
            let afterAnchor = patternPart.dropFirst(2)
            let domainEnd = afterAnchor.firstIndex(where: { !DomainRule.isDomainCharacter($0) }) ?? afterAnchor.endIndex
            let candidate = afterAnchor[..<domainEnd].trimmingCharacters(in: CharacterSet(charactersIn: "."))
            if candidate.contains(".") { anchorDomain = candidate }
        }

        let pattern = String(patternPart)
        guard let token = bestToken(in: pattern, hasAnchor: anchorDomain != nil) else { return nil }
        return (exception, UrlRule(pattern: pattern, anchorDomain: anchorDomain, token: token, scope: scope))
    }

    private static func isRawRegex(_ pattern: Substring) -> Bool {
        guard pattern.count > 2, pattern.hasPrefix("/"), pattern.hasSuffix("/") else { return false }
        let inner = pattern.dropFirst().dropLast()
        var escaped = false
        var hasRegexMeta = false
        for ch in inner {
            if escaped {
                escaped = false
                hasRegexMeta = true
                continue
            }
            if ch == "\\" { escaped = true; hasRegexMeta = true; continue }
            if ch == "/" { return false }
            if "[](){}+?^$|".contains(ch) { hasRegexMeta = true }
        }
        return hasRegexMeta
    }

    /// Picks the longest alphanumeric token for indexing; requires length >= 4
    /// for unanchored patterns so broad junk like `/a/` is never kept. Only a
    /// token with a separator on both sides is a whole word of every URL the
    /// rule matches (`*banner|` also matches `/mybanner`); a rule without one
    /// gets "", the bucket tried for every request.
    private static func bestToken(in pattern: String, hasAnchor: Bool) -> String? {
        let minLength = hasAnchor ? 3 : 4
        let all = boundedTokens(in: pattern).filter { $0.token.count >= minLength }
        guard !all.isEmpty else { return nil }
        var best: String?
        var fallback: String?
        for (token, bounded) in all where bounded {
            if !commonTokens.contains(token) {
                if best == nil || token.count > best!.count { best = token }
            } else if fallback == nil || token.count > fallback!.count {
                fallback = token
            }
        }
        return best ?? fallback ?? ""
    }

    /// The tokens of a pattern, each with whether a separator (not `*`, not
    /// the pattern's end) stands on both sides.
    private static func boundedTokens(in pattern: String) -> [(token: String, bounded: Bool)] {
        let bytes = Array(pattern.utf8)
        func isAlnum(_ b: UInt8) -> Bool { (b >= 97 && b <= 122) || (b >= 48 && b <= 57) }
        var result: [(String, Bool)] = []
        var i = 0
        while i < bytes.count {
            guard isAlnum(bytes[i]) else { i += 1; continue }
            let start = i
            while i < bytes.count && isAlnum(bytes[i]) { i += 1 }
            guard i - start >= 3 else { continue }
            let before = start > 0 && bytes[start - 1] != UInt8(ascii: "*")
            let after = i < bytes.count && bytes[i] != UInt8(ascii: "*")
            result.append((String(decoding: bytes[start..<i], as: UTF8.self), before && after))
        }
        return result
    }

    /// Extracts lowercase ASCII alphanumeric runs (length >= 3).
    static func tokens(in text: String) -> [String] {
        var result: [String] = []
        var start: String.Index?
        var idx = text.startIndex
        while idx < text.endIndex {
            let b = text[idx].asciiValue ?? 0
            let isAlnum = (b >= 97 && b <= 122) || (b >= 48 && b <= 57)
            if isAlnum {
                if start == nil { start = idx }
            } else if let s = start {
                if text.distance(from: s, to: idx) >= 3 { result.append(String(text[s..<idx])) }
                start = nil
            }
            idx = text.index(after: idx)
        }
        if let s = start, text.distance(from: s, to: text.endIndex) >= 3 {
            result.append(String(text[s..<text.endIndex]))
        }
        return result
    }

    private static func matchesDomain(_ host: String, _ domain: String) -> Bool {
        host == domain || host.hasSuffix("." + domain)
    }

    /// Matches an ABP pattern (`||`, `|`, `*`, `^`) against a lowercased URL.
    static func matchesPattern(_ pattern: String, url: String) -> Bool {
        let pBytes = Array(pattern.utf8)
        let uBytes = Array(url.utf8)
        var pStart = 0
        var pEnd = pBytes.count
        let anchorEnd = pEnd > 0 && pBytes[pEnd - 1] == UInt8(ascii: "|")
        if anchorEnd { pEnd -= 1 }

        if pEnd >= 2 && pBytes[0] == UInt8(ascii: "|") && pBytes[1] == UInt8(ascii: "|") {
            pStart = 2
            guard let schemeSep = findSchemeEnd(uBytes) else { return false }
            let hostStart = schemeSep + 3
            var hostEnd = hostStart
            while hostEnd < uBytes.count {
                let c = uBytes[hostEnd]
                if c == UInt8(ascii: "/") || c == UInt8(ascii: "?") || c == UInt8(ascii: "#") { break }
                hostEnd += 1
            }
            var pos = hostStart
            while pos < hostEnd {
                if matchAt(pBytes, pStart, pEnd, uBytes, pos, anchorEnd: anchorEnd) { return true }
                while pos < hostEnd && uBytes[pos] != UInt8(ascii: ".") { pos += 1 }
                if pos < hostEnd { pos += 1 }
            }
            return false
        }

        if pEnd >= 1 && pBytes[0] == UInt8(ascii: "|") {
            return matchAt(pBytes, 1, pEnd, uBytes, 0, anchorEnd: anchorEnd)
        }

        // A leading `*` already tries every start position itself, unless the
        // pattern is anchored at the end: `matchAt` gives up on the first
        // occurrence that does not end the URL.
        if !anchorEnd && pEnd > pStart && pBytes[pStart] == UInt8(ascii: "*") {
            return matchAt(pBytes, pStart, pEnd, uBytes, 0, anchorEnd: anchorEnd)
        }
        for pos in 0...uBytes.count {
            if matchAt(pBytes, pStart, pEnd, uBytes, pos, anchorEnd: anchorEnd) { return true }
        }
        return false
    }

    private static func findSchemeEnd(_ u: [UInt8]) -> Int? {
        guard u.count >= 4 else { return nil }
        for i in 0..<(u.count - 2) {
            if u[i] == UInt8(ascii: ":") && u[i + 1] == UInt8(ascii: "/") && u[i + 2] == UInt8(ascii: "/") {
                return i
            }
        }
        return nil
    }

    private static func isSeparatorByte(_ c: UInt8) -> Bool {
        !((c >= 97 && c <= 122) || (c >= 48 && c <= 57) || c == UInt8(ascii: "_") || c == UInt8(ascii: ".") || c == UInt8(ascii: "%") || c == UInt8(ascii: "-"))
    }

    private static func matchAt(_ p: [UInt8], _ pStart: Int, _ pEnd: Int, _ u: [UInt8], _ uStart: Int, anchorEnd: Bool) -> Bool {
        var pi = pStart
        var ui = uStart
        var starP = -1
        var starU = 0
        while pi < pEnd {
            let pc = p[pi]
            if pc == UInt8(ascii: "*") {
                starP = pi
                starU = ui
                pi += 1
            } else if pc == UInt8(ascii: "^") {
                if ui == u.count {
                    pi += 1
                } else if isSeparatorByte(u[ui]) {
                    pi += 1
                    ui += 1
                } else if starP != -1 {
                    starU += 1
                    ui = starU
                    pi = starP + 1
                } else {
                    return false
                }
            } else if ui < u.count && u[ui] == pc {
                pi += 1
                ui += 1
            } else if starP != -1 && starU < u.count {
                starU += 1
                ui = starU
                pi = starP + 1
            } else {
                return false
            }
        }
        return !anchorEnd || ui == u.count
    }

    /// `||domain^` or `@@||domain^`, with the options after `$`.
    private struct DomainRule {
        let exception: Bool
        let domain: String
        let options: [Substring]

        init?(_ line: String) {
            var rest = Substring(line)
            exception = rest.hasPrefix("@@")
            if exception { rest = rest.dropFirst(2) }
            guard rest.hasPrefix("||") else { return nil }
            rest = rest.dropFirst(2)
            guard let caret = rest.firstIndex(of: "^") else { return nil }
            let name = rest[..<caret]
            guard !name.isEmpty, name.allSatisfy(Self.isDomainCharacter) else { return nil }
            let trimmed = name.trimmingCharacters(in: CharacterSet(charactersIn: "."))
            guard trimmed.contains(".") else { return nil }
            domain = trimmed
            let after = rest[rest.index(after: caret)...]
            if after.isEmpty {
                options = []
            } else if after.hasPrefix("$") {
                options = after.dropFirst().split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces)[...] }
                    .filter { !$0.isEmpty }
            } else {
                // Anything after the separator is a path: not a whole-domain rule.
                return nil
            }
        }

        static func isDomainCharacter(_ character: Character) -> Bool {
            character.isASCII && (character.isLetter || character.isNumber || character == "." || character == "-" || character == "_")
        }
    }

    /// `! Version: 1` and Peter Lowe's `!Version: 1` both name a value.
    private static func headerValue(_ line: String, prefix: String) -> String? {
        let name = prefix.drop(while: { $0 == "!" }).trimmingCharacters(in: .whitespaces)
        let rest = line.drop(while: { $0 == "!" }).drop(while: { $0 == " " || $0 == "\t" })
        guard rest.lowercased().hasPrefix(name.lowercased()) else { return nil }
        let value = rest.dropFirst(name.count).trimmingCharacters(in: .whitespaces)
        return value.isEmpty ? nil : value
    }

    // MARK: - Hosts

    private static func normalized(_ host: String) -> String {
        var value = host.lowercased()
        while value.hasSuffix(".") { value.removeLast() }
        return value
    }

    /// `a.b.example.com`, `b.example.com`, `example.com`: never the bare top-level domain.
    static func suffixes(of host: String) -> [String] {
        var result: [String] = []
        var rest = Substring(host)
        while let dot = rest.firstIndex(of: ".") {
            result.append(String(rest))
            rest = rest[rest.index(after: dot)...]
        }
        return result
    }

    private static func matchesSuffix(_ host: String, _ set: Set<String>) -> Bool {
        guard !set.isEmpty else { return false }
        return suffixes(of: host).contains(where: set.contains)
    }

    /// Second-level labels that are part of the suffix under a two-letter
    /// country domain: `co` in `co.uk`, `com` in `com.au`. Only these keep
    /// three labels in a site name, so a short site name such as `zdf` in
    /// `zdf.de` stays a site of its own.
    private static let genericSecondLevelLabels: Set<String> = [
        "co", "com", "org", "net", "ac", "gov", "edu", "or", "ne", "go", "mil", "gob", "nom", "sch",
    ]

    /// Complete suffixes whose second-level label is part of the suffix only
    /// under that exact country domain: `id.au`, `asn.au`. The same label is a
    /// normal site name under every other country domain, so `cdn.id.de` stays
    /// a part of `id.de`.
    private static let countrySecondLevelSuffixes: Set<String> = ["id.au", "asn.au"]

    /// Whether two hosts belong to the same site, for third-party rules.
    ///
    /// shortcut: compares the last two labels, or three when the last label is
    /// a two-letter country domain and the one before it is a generic
    /// second-level label such as `co` in `co.uk`, or when the last two labels
    /// are one of the complete suffixes listed separately such as `id.au`,
    /// instead of reading the Public Suffix List. Both hosts of one site share
    /// their last two labels, so the rule never splits a site in two; two sites
    /// under a public suffix that isn't listed here count as one, which only
    /// makes a rule not fire. A trailing root dot is ignored, and an IP
    /// address is compared as a whole: it has no site labels to share.
    static func isSameSite(_ a: String, _ b: String) -> Bool {
        site(of: a) == site(of: b)
    }

    /// IPv4 dotted quad: a whole address, never a site name.
    private static func isIPv4(_ host: String) -> Bool {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        return parts.count == 4 && parts.allSatisfy { part in
            !part.isEmpty && part.count <= 3 && part.allSatisfy { $0.isNumber }
        }
    }

    private static func site(of host: String) -> String {
        // A trailing dot is the DNS root: `www.example.com.` is `www.example.com`.
        let name = normalized(host)
        // An address has no labels to share with another: `192.168.0.1` and
        // `10.0.0.1` stay apart, as do two IPv6 addresses (whose host keeps
        // its colons, with or without brackets).
        if name.isEmpty || name.contains(":") || isIPv4(name) { return name }
        let labels = name.split(separator: ".")
        guard labels.count > 2 else { return name }
        let countryDomain = labels[labels.count - 1].count == 2
        let genericSecondLevel = genericSecondLevelLabels.contains(String(labels[labels.count - 2]))
        let completeSuffix = countrySecondLevelSuffixes.contains(labels.suffix(2).joined(separator: "."))
        let keep = (countryDomain && genericSecondLevel) || completeSuffix ? 3 : 2
        return labels.suffix(keep).joined(separator: ".")
    }

    // MARK: - WebKit rules

    /// Resource types the rules apply to. Pages themselves ("document",
    /// "popup") are never blocked, so a tapped link always opens.
    private static let resourceTypes = ["image", "style-sheet", "script", "font", "raw", "svg-document", "media", "ping"]

    /// The WebKit `url-filter`s for an ABP URL pattern. A trailing `^` means
    /// "a separator or the end of the URL"; WebKit's regex has no `|`, so that
    /// takes two filters: one ending in a separator, one at the end.
    static func webKitURLFilters(for pattern: String) -> [String] {
        let anchorEnd = pattern.hasSuffix("|")
        let body = anchorEnd ? pattern.dropLast() : Substring(pattern)
        guard !anchorEnd, body.hasSuffix("^"), body.count > 1 else {
            return [webKitURLFilter(for: pattern)]
        }
        let stem = String(body.dropLast())
        return [webKitURLFilter(for: pattern), webKitURLFilter(for: stem + "|")]
    }

    /// Converts an ABP URL pattern (`||`, `|`, `*`, `^`) into a WebKit
    /// `url-filter` regex string (already JSON-escaped for embedding in quotes).
    static func webKitURLFilter(for pattern: String) -> String {
        var rest = Substring(pattern)
        var out = ""
        let anchorEnd = rest.hasSuffix("|")
        if anchorEnd { rest = rest.dropLast() }

        if rest.hasPrefix("||") {
            out += "^[^:]+://+([^:/]+\\\\.)?"
            rest = rest.dropFirst(2)
        } else if rest.hasPrefix("|") {
            out += "^"
            rest = rest.dropFirst()
        }

        let chars = Array(rest)
        var lastWasWildcard = false
        for (i, ch) in chars.enumerated() {
            if ch == "*" {
                if !lastWasWildcard {
                    out += ".*"
                    lastWasWildcard = true
                }
                continue
            }
            lastWasWildcard = false
            if ch == "^" {
                out += "[^a-zA-Z0-9_.%-]"
            } else if ch == "\\" {
                // JSON string encoding of regex `\\` requires four backslashes.
                out += "\\\\\\\\"
            } else if ".+?()[]{}$|".contains(ch) {
                out += "\\\\"
                out.append(ch)
            } else {
                out.append(ch)
            }
        }
        if anchorEnd { out += "$" }
        return out
    }

    /// The list as a single WebKit content rule list JSON string.
    func contentRuleListJSON() -> String {
        let (blocks, exceptions) = buildWebKitRules()
        return "[" + (blocks + exceptions).joined(separator: ",") + "]"
    }

    /// The list split into WebKit content rule list shards, each staying within
    /// `maxRulesPerList` (40k by default to avoid iOS 17/18 compilation OOM).
    /// Exceptions are appended to every shard so `ignore-previous-rules` works
    /// across shards. Nil when the exceptions alone leave no room for a block:
    /// a shard over the limit, or one without its exceptions, would be wrong.
    func contentRuleListJSONs(maxRulesPerList: Int = 40_000) -> [String]? {
        let (blocks, exceptions) = buildWebKitRules()
        guard !blocks.isEmpty else { return ["[]"] }
        if blocks.count + exceptions.count <= maxRulesPerList {
            return ["[" + (blocks + exceptions).joined(separator: ",") + "]"]
        }
        let blockBudget = maxRulesPerList - exceptions.count
        guard blockBudget > 0 else { return nil }
        var shards: [String] = []
        var start = 0
        while start < blocks.count {
            let end = min(start + blockBudget, blocks.count)
            shards.append("[" + (blocks[start..<end] + exceptions).joined(separator: ",") + "]")
            start = end
        }
        return shards
    }

    private func buildWebKitRules() -> (blocks: [String], exceptions: [String]) {
        var blocks: [String] = []
        var exceptions: [String] = []
        blocks.reserveCapacity(ruleCount + 16)
        exceptions.reserveCapacity(allowedEverywhere.count + allowedFirstParty.count + allowedOn.count + urlExceptions.count + 4)

        func filter(_ domain: String) -> String {
            "^[^:]+://+([^:/]+\\\\.)?" + domain.replacingOccurrences(of: ".", with: "\\\\.") + "[:/]"
        }
        func quoted(_ values: [String]) -> String {
            "[" + values.map { "\"*\($0)\"" }.joined(separator: ",") + "]"
        }
        func quotedStrings(_ values: [String]) -> String {
            "[" + values.map { "\"\($0)\"" }.joined(separator: ",") + "]"
        }
        let types = quotedStrings(Self.resourceTypes)

        func makeRule(
            urlFilter: String,
            scope: ScopedRule,
            resourceTypesJSON: String?,
            childFrame: Bool,
            action: String
        ) -> String {
            var trigger = #"{"url-filter":"\#(urlFilter)""#
            if let resourceTypesJSON { trigger += #","resource-type":\#(resourceTypesJSON)"# }
            if childFrame { trigger += #","load-context":["child-frame"]"# }
            switch scope.loadType {
            case .any: break
            case .thirdParty: trigger += #","load-type":["third-party"]"#
            case .firstParty: trigger += #","load-type":["first-party"]"#
            }
            if !scope.includeDomains.isEmpty {
                trigger += #","if-domain":\#(quoted(scope.includeDomains.sorted()))"#
            } else if !scope.excludeDomains.isEmpty {
                trigger += #","unless-domain":\#(quoted(scope.excludeDomains.sorted()))"#
            }
            trigger += "}"
            return #"{"trigger":\#(trigger),"action":{"type":"\#(action)"}}"#
        }

        /// The triggers of one rule: its resource types, split like WebKit
        /// needs them (frames are documents in a child frame). A block without
        /// types covers the usual types; an exception without types covers all.
        func rules(urlFilter: String, scope: ScopedRule, action: String) -> [String] {
            guard let resourceTypes = scope.resourceTypes else {
                let all = action == "block" ? types : nil
                return [makeRule(urlFilter: urlFilter, scope: scope, resourceTypesJSON: all, childFrame: false, action: action)]
            }
            var out: [String] = []
            let nonDoc = resourceTypes.webKitNonDocumentTypes
            if !nonDoc.isEmpty {
                out.append(makeRule(urlFilter: urlFilter, scope: scope, resourceTypesJSON: quotedStrings(nonDoc), childFrame: false, action: action))
            }
            if resourceTypes.contains(.subdocument) {
                out.append(makeRule(urlFilter: urlFilter, scope: scope, resourceTypesJSON: #"["document"]"#, childFrame: true, action: action))
            }
            return out
        }
        func appendBlock(urlFilter: String, scope: ScopedRule) {
            blocks += rules(urlFilter: urlFilter, scope: scope, action: "block")
        }

        for domain in anywhere.sorted() {
            blocks.append(#"{"trigger":{"url-filter":"\#(filter(domain))","resource-type":\#(types)},"action":{"type":"block"}}"#)
        }
        for domain in thirdParty.sorted() {
            blocks.append(#"{"trigger":{"url-filter":"\#(filter(domain))","resource-type":\#(types),"load-type":["third-party"]},"action":{"type":"block"}}"#)
        }
        for (domain, scopedRules) in scoped.sorted(by: { $0.key < $1.key }) {
            let urlFilter = filter(domain)
            for rule in scopedRules { appendBlock(urlFilter: urlFilter, scope: rule) }
        }
        for rule in urlRules {
            for urlFilter in Self.webKitURLFilters(for: rule.pattern) {
                appendBlock(urlFilter: urlFilter, scope: rule.scope)
            }
        }

        for domain in allowedEverywhere.sorted() {
            exceptions.append(#"{"trigger":{"url-filter":"\#(filter(domain))"},"action":{"type":"ignore-previous-rules"}}"#)
        }
        for domain in allowedFirstParty.sorted() {
            exceptions.append(#"{"trigger":{"url-filter":"\#(filter(domain))","load-type":["first-party"]},"action":{"type":"ignore-previous-rules"}}"#)
        }
        for (domain, sites) in allowedOn.sorted(by: { $0.key < $1.key }) {
            exceptions.append(#"{"trigger":{"url-filter":"\#(filter(domain))","if-domain":\#(quoted(sites.sorted()))},"action":{"type":"ignore-previous-rules"}}"#)
        }
        for rule in urlExceptions {
            for urlFilter in Self.webKitURLFilters(for: rule.pattern) {
                exceptions += rules(urlFilter: urlFilter, scope: rule.scope, action: "ignore-previous-rules")
            }
        }
        if !allowedPages.isEmpty {
            exceptions.append(#"{"trigger":{"url-filter":".*","if-domain":\#(quoted(allowedPages.sorted()))},"action":{"type":"ignore-previous-rules"}}"#)
        }
        return (blocks, exceptions)
    }
}
