import Foundation

/// The page element rules of one EasyList-format filter list: plain CSS
/// selectors from `##selector` / `domains##selector` rules, plus the
/// exceptions `#@#selector` that undo them. Only selectors a content blocker
/// can apply as-is are kept: procedural and extended rules (`#?#`, `#$#`,
/// `#%#`, `##+js(`, HTML filters, `:has-text`, `:xpath`, `:-abp-`, …) are
/// skipped, as is anything a browser would not parse as CSS.
///
/// Mirrored on Android in `CosmeticFilters.kt`; both read the same files.
struct CosmeticFilters: Sendable {
    /// Selectors that apply on every site, in list order.
    let generic: [String]
    /// Selectors listed for certain domains only.
    let byDomain: [String: [String]]
    /// `#@#` exceptions by the domain that names them. An exception covers
    /// that domain and its subdomains: it cancels a generic selector and a
    /// rule inherited from a parent domain alike.
    let exceptions: [String: Set<String>]

    /// The selectors that apply to `host`: the domain-scoped ones for the host
    /// and every parent domain (`sub.a.com` → `sub.a.com`, `a.com`), first
    /// seen first, deduplicated, minus the ones an exception cancels on the
    /// host or one of its parent domains.
    func selectors(forHost host: String) -> [String] {
        let normalized = Self.normalized(host)
        let excepted = exceptedSelectors(for: normalized)
        var seen = Set<String>()
        var result: [String] = []
        for domain in BlockList.suffixes(of: normalized) {
            guard let selectors = byDomain[domain] else { continue }
            for selector in selectors where !excepted.contains(selector) && seen.insert(selector).inserted {
                result.append(selector)
            }
        }
        return result
    }

    /// Generic selectors that must be left out on `host` and its subdomains.
    func excludedGeneric(forHost host: String) -> Set<String> {
        let genericSet = Set(generic)
        return exceptedSelectors(for: Self.normalized(host)).intersection(genericSet)
    }

    /// Every exception that covers `host`: from its own domain and its parents.
    private func exceptedSelectors(for host: String) -> Set<String> {
        var result = Set<String>()
        for domain in BlockList.suffixes(of: host) {
            if let selectors = exceptions[domain] { result.formUnion(selectors) }
        }
        return result
    }

    // MARK: - CSS

    /// The rules as one style sheet: at most 500 selectors per rule. A browser
    /// silently drops a rule that is too long, so the selectors are split.
    static func css(_ selectors: [String]) -> String {
        cssChunks(selectors).joined(separator: "\n")
    }

    /// The style sheet as single rules, each at most 500 selectors: what the
    /// Android script inserts one by one, so a bad selector costs one rule only.
    static func cssChunks(_ selectors: [String]) -> [String] {
        guard !selectors.isEmpty else { return [] }
        var rules: [String] = []
        var start = 0
        while start < selectors.count {
            let end = min(start + 500, selectors.count)
            rules.append(selectors[start..<end].joined(separator: ",\n") + "{display:none!important}")
            start = end
        }
        return rules
    }

    // MARK: - Parsing

    /// Selector text that only a scriptlet or an extended selector engine
    /// understands. A browser would ignore such a rule or, worse, misread it.
    private static let unsupportedTokens = [
        ":has-text", ":-abp-", ":xpath", ":upward", ":remove", ":style",
        ":matches-css", ":matches-path", ":min-text-length", ":watch-attr",
        ":others", ":if", ":has(",
    ]

    /// The ASCII padding a list may wrap a rule in. A no-break space (U+00A0)
    /// is part of the selector, not padding, so it is kept.
    private static let padding = CharacterSet(charactersIn: " \t\n\u{0C}\r")

    static func parse(_ texts: [String]) -> CosmeticFilters {
        var generic: [String] = []
        var genericSeen = Set<String>()
        var byDomain: [String: [String]] = [:]
        var domainSeen: [String: Set<String>] = [:]
        var exceptions: [String: Set<String>] = [:]
        var globalExceptions = Set<String>()

        for text in texts {
            text.enumerateLines { raw, _ in
                let line = raw.trimmingCharacters(in: padding)
                guard !line.isEmpty, !line.hasPrefix("!"), !line.hasPrefix("[") else { return }
                guard let hash = line.firstIndex(of: "#") else { return }
                let rest = line[hash...]
                let selectorStart: String.Index
                let exception: Bool
                if rest.hasPrefix("##") {
                    exception = false
                    selectorStart = rest.index(rest.startIndex, offsetBy: 2)
                } else if rest.hasPrefix("#@#") {
                    exception = true
                    selectorStart = rest.index(rest.startIndex, offsetBy: 3)
                } else {
                    // `#?#`, `#$#`, `#%#`, `#@?#`: procedural or scriptlet.
                    return
                }
                let selector = rest[selectorStart...].trimmingCharacters(in: padding)
                guard isSupported(selector) else { return }
                guard let domains = domains(in: line[..<hash]) else { return }

                if domains.isEmpty {
                    if exception {
                        globalExceptions.insert(selector)
                    } else if genericSeen.insert(selector).inserted {
                        generic.append(selector)
                    }
                    return
                }

                if exception {
                    for domain in domains { exceptions[domain, default: []].insert(selector) }
                } else {
                    for domain in domains {
                        if domainSeen[domain, default: []].insert(selector).inserted {
                            byDomain[domain, default: []].append(selector)
                        }
                    }
                }
            }
        }

        // An exception without a domain turns the selector off everywhere: in
        // the generic list and in every domain rule alike. The domain
        // exceptions stay keyed by their domain, so a lookup can cancel a rule
        // inherited from a parent domain too.
        var keptByDomain: [String: [String]] = [:]
        for (domain, selectors) in byDomain {
            let own = exceptions[domain] ?? []
            let kept = selectors.filter { !globalExceptions.contains($0) && !own.contains($0) }
            if !kept.isEmpty { keptByDomain[domain] = kept }
        }

        return CosmeticFilters(
            generic: generic.filter { !globalExceptions.contains($0) },
            byDomain: keptByDomain,
            exceptions: exceptions
        )
    }

    /// The domains before `##`, lowercased. Empty means the rule is generic.
    /// A rule that negates a domain (`~shop.example`) is skipped whole: the
    /// model has no way to say "everywhere but this site".
    private static func domains(in prefix: Substring) -> [String]? {
        guard !prefix.isEmpty else { return [] }
        var result: [String] = []
        for rawDomain in prefix.split(separator: ",", omittingEmptySubsequences: false) {
            let domain = rawDomain.trimmingCharacters(in: padding).lowercased()
            guard !domain.isEmpty, domain.allSatisfy(isDomainCharacter) else { return nil }
            result.append(domain)
        }
        return result
    }

    private static func isDomainCharacter(_ character: Character) -> Bool {
        character.isASCII
            && (character.isLetter || character.isNumber || character == "." || character == "-" || character == "_")
    }

    /// The selector without the text inside quoted attribute values: the
    /// value names its own content, not a token the browser must understand.
    private static func withoutQuotedValues(_ selector: String) -> String {
        var result = ""
        var quote: Character?
        for character in selector {
            if let open = quote {
                if character == open { quote = nil }
                continue
            }
            if character == "\"" || character == "'" {
                quote = character
                continue
            }
            result.append(character)
        }
        return result
    }

    /// Whether the selector is plain CSS a content blocker can inject.
    private static func isSupported(_ selector: String) -> Bool {
        guard !selector.isEmpty else { return false }
        // `##+js(...)` is a scriptlet and `##^script` an HTML filter; the
        // marker after `##` is all that is left once the prefix is out of the
        // way.
        if selector.hasPrefix("+") || selector.hasPrefix("^") { return false }
        // Text inside a quoted attribute value names its value, not a token:
        // `[data-placement="rail:style"]` is plain CSS.
        let plain = withoutQuotedValues(selector)
        for token in unsupportedTokens where plain.contains(token) { return false }
        // A combinator or a comma at either end addresses no element, and two
        // in a row (`.a > > .b`) is malformed too: a browser drops the whole
        // rule such a selector sits in.
        // CSS whitespace only: a no-break space belongs to the selector.
        let trimmed = plain.trimmingCharacters(in: padding)
        guard let first = trimmed.first, let last = trimmed.last,
              !isSeparator(first), !isSeparator(last) else { return false }
        var previous: Character?
        for character in plain {
            if isPadding(character) { continue }
            if isSeparator(character), let previous, isSeparator(previous) { return false }
            previous = character
        }

        var brackets = 0
        var parentheses = 0
        var quote: Character?
        for character in selector {
            if let open = quote {
                if character == open { quote = nil }
                continue
            }
            switch character {
            case "\"", "'":
                quote = character
            case "[": brackets += 1
            case "]":
                brackets -= 1
                if brackets < 0 { return false }
            case "(": parentheses += 1
            case ")":
                parentheses -= 1
                if parentheses < 0 { return false }
            case "{", "}", "\\":
                return false
            default:
                break
            }
        }
        return quote == nil && brackets == 0 && parentheses == 0
    }

    /// One of the five characters CSS counts as whitespace.
    private static func isPadding(_ character: Character) -> Bool {
        character == " " || character == "\t" || character == "\n" || character == "\u{0C}" || character == "\r"
    }

    /// A combinator or a comma: it belongs between two selectors.
    private static func isSeparator(_ character: Character) -> Bool {
        character == ">" || character == "+" || character == "~" || character == ","
    }

    private static func normalized(_ host: String) -> String {
        var value = host.lowercased()
        while value.hasSuffix(".") { value.removeLast() }
        return value
    }

    // MARK: - WebKit rules

    /// The selectors as a WebKit content rule list.
    ///
    /// A generic selector some site excepts gets a rule of its own with
    /// `unless-domain`, and plain ones are chunked. A domain gets its own
    /// `if-domain` rules. A selector a site below that domain excepts cannot
    /// be taken out of the `if-domain` rule, and WebKit forbids putting
    /// `if-domain` and `unless-domain` in one trigger: it is left out of the
    /// parent rule and re-emitted with a `url-filter` for the parent domain
    /// and `unless-domain` for the excepting sites, which is the same set of
    /// pages without the excepted ones.
    func contentRuleListJSON() -> String {
        // Selector → the domains that except it.
        var exceptedBy: [String: Set<String>] = [:]
        for (domain, selectors) in exceptions {
            for selector in selectors { exceptedBy[selector, default: []].insert(domain) }
        }

        var rules: [[String: Any]] = []

        var plainGeneric: [String] = []
        for selector in generic {
            guard let domains = exceptedBy[selector], !domains.isEmpty else {
                plainGeneric.append(selector)
                continue
            }
            rules.append(Self.rule(selectors: [selector], unlessDomains: domains.sorted().map { Self.prefix($0) }))
        }
        rules.insert(contentsOf: Self.chunks(of: plainGeneric).map { Self.rule(selectors: $0) }, at: 0)

        for domain in byDomain.keys.sorted() {
            var plainDomain: [String] = []
            // Selectors excepted below this domain, grouped by the excepting
            // sites: one rule stays off several subdomains at once.
            var exceptedHere: [String: [String]] = [:]
            for selector in byDomain[domain] ?? [] {
                let domains = exceptedBy[selector] ?? []
                // An exception at this domain or a parent cancels it for good.
                if domains.contains(where: { domain == $0 || domain.hasSuffix("." + $0) }) { continue }
                let below = domains.filter { $0.hasSuffix("." + domain) }
                guard !below.isEmpty else {
                    plainDomain.append(selector)
                    continue
                }
                exceptedHere[below.sorted().joined(separator: ","), default: []].append(selector)
            }
            rules.append(contentsOf: Self.chunks(of: plainDomain).map {
                Self.rule(selectors: $0, ifDomains: [Self.prefix(domain)])
            })
            for key in exceptedHere.keys.sorted() {
                let domains = key.split(separator: ",").map { "*\($0)" }
                rules.append(contentsOf: Self.chunks(of: exceptedHere[key] ?? []).map {
                    Self.rule(
                        selectors: $0,
                        unlessDomains: domains,
                        // Only the page itself: an image from the domain on an
                        // unrelated page must not bring the rule along.
                        resourceTypes: ["document"],
                        urlFilter: Self.documentFilter(domain)
                    )
                })
            }
        }

        guard let data = try? JSONSerialization.data(withJSONObject: rules),
              let json = String(data: data, encoding: .utf8) else { return "[]" }
        return json
    }

    /// A WebKit domain list entry: the domain and its subdomains.
    private static func prefix(_ domain: String) -> String { "*\(domain)" }

    /// A regex for a document on `domain` or one of its subdomains. JSON
    /// escaping is done by the encoder, so the string carries one backslash
    /// per escape. The optional dot before the port or path delimiter allows
    /// a root-qualified host (`example.com.`), which is the same site.
    private static func documentFilter(_ domain: String) -> String {
        "^[^:]+://+([^:/]+\\.)?" + domain.replacingOccurrences(of: ".", with: "\\.") + "\\.?[:/]"
    }

    /// At most 250 selectors per rule: WebKit stops reading longer ones.
    private static func chunks(of selectors: [String]) -> [[String]] {
        var result: [[String]] = []
        var start = 0
        while start < selectors.count {
            let end = min(start + 250, selectors.count)
            result.append(Array(selectors[start..<end]))
            start = end
        }
        return result
    }

    private static func rule(
        selectors: [String],
        ifDomains: [String]? = nil,
        unlessDomains: [String]? = nil,
        resourceTypes: [String]? = nil,
        urlFilter: String = ".*"
    ) -> [String: Any] {
        var trigger: [String: Any] = ["url-filter": urlFilter]
        if let ifDomains { trigger["if-domain"] = ifDomains }
        if let unlessDomains { trigger["unless-domain"] = unlessDomains }
        if let resourceTypes { trigger["resource-type"] = resourceTypes }
        return [
            "trigger": trigger,
            "action": ["type": "css-display-none", "selector": selectors.joined(separator: ",\n")],
        ]
    }
}
