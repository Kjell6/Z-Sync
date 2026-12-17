import JavaScriptCore
import WebKit
import XCTest

@testable import ZenCompanion

final class CosmeticFiltersTests: XCTestCase {
    private let sample = """
    [Adblock Plus 2.0]
    ! Title: Test
    ##.ad-banner
    ##.ad-banner
    ##.ad-slot
    #@#.ad-slot
    example.com##.site-wide
    news.example##.promo
    a.example.com##.banner
    shop.example,News.Example##.promo
    ~skip.example##.negated
    example.com#@#.site-wide
    shop.example#@#.promo
    ##div[data-ad="x"]
    ##.good:not(.bad)
    ##.quote[title='x]y']
    ##[data-placement="rail:style"]
    ##.x:style(color:red)
    ##.filter:has-text(Ad)
    ##.ext:has(.inner)
    ##.xpath:-abp-contains(Ad)
    example.com#?#.procedural
    example.com#$#.styled
    example.com#%#//scriptlet()
    example.com#@?#.procedural-exception
    ##+js(set-constant, foo, 0)
    ##^script
    ##^script:has-text(ad)
    ##.braces{color:red}
    ##div[unbalanced
    ##.back\\slash
    """

    private lazy var filters = CosmeticFilters.parse([sample])

    func testKeepsPlainSelectorsInOrder() {
        XCTAssertEqual(filters.generic, [
            ".ad-banner",
            #"div[data-ad="x"]"#,
            ".good:not(.bad)",
            ".quote[title='x]y']",
            #"[data-placement="rail:style"]"#,
            ".ext:has(.inner)",
        ])
    }

    /// A quoted value is text, not a token: only the selector around it counts.
    func testAQuotedValueNeverLooksProcedural() {
        XCTAssertTrue(filters.generic.contains(#"[data-placement="rail:style"]"#))
        XCTAssertFalse(filters.generic.contains(".x:style(color:red)"))
        XCTAssertFalse(filters.byDomain.values.contains { $0.contains(".x:style(color:red)") })
    }

    func testSkipsProceduralExtendedAndUnbalancedRules() {
        for selector in [
            ".filter:has-text(Ad)", ".xpath:-abp-contains(Ad)",
            ".procedural", ".styled", "//scriptlet()", ".procedural-exception",
            "script:has-text(ad)", "^script", ".braces", "div[unbalanced", ".back\\slash",
            ".x:style(color:red)",
        ] {
            XCTAssertFalse(filters.generic.contains(selector), selector)
            XCTAssertFalse(filters.byDomain.values.contains { $0.contains(selector) }, selector)
        }
    }

    func testNegatedDomainAppliesEverywhereExceptExcludedSite() throws {
        XCTAssertEqual(filters.genericExcluded[".negated"], ["skip.example"])
        XCTAssertTrue(filters.selectors(forHost: "other.example").contains(".negated"))
        XCTAssertFalse(filters.selectors(forHost: "skip.example").contains(".negated"))
        XCTAssertFalse(filters.selectors(forHost: "sub.skip.example").contains(".negated"))

        let json = filters.contentRuleListJSON()
        let rules = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [[String: Any]])
        let negated = try XCTUnwrap(rules.first { ($0["action"] as? [String: Any])?["selector"] as? String == ".negated" })
        XCTAssertEqual((negated["trigger"] as? [String: Any])?["unless-domain"] as? [String], ["*skip.example"])

        let mixed = CosmeticFilters.parse(["example.com,~sub.example.com##.mixed\n"])
        XCTAssertEqual(mixed.selectors(forHost: "example.com"), [".mixed"])
        XCTAssertEqual(mixed.selectors(forHost: "other.example.com"), [".mixed"])
        XCTAssertEqual(mixed.selectors(forHost: "sub.example.com"), [])
    }

    func testDomainRulesAreLowercasedAndDeduplicated() {
        // The exception cancelled `example.com`'s own rule.
        XCTAssertNil(filters.byDomain["example.com"])
        XCTAssertEqual(filters.byDomain["news.example"], [".promo"])
        XCTAssertEqual(filters.byDomain["a.example.com"], [".banner"])
        // `news.example` and `News.Example` name the same rule, which is
        // cancelled on `shop.example` only.
        XCTAssertEqual(filters.byDomain["news.example"], [".promo"])
        XCTAssertNil(filters.byDomain["shop.example"])
    }

    func testLookupIncludesParentDomains() {
        XCTAssertEqual(filters.selectors(forHost: "deals.news.example"), [".promo", ".negated"])
        XCTAssertEqual(filters.selectors(forHost: "x.a.example.com"), [".banner", ".negated"])
        XCTAssertEqual(filters.selectors(forHost: "news.example"), [".promo", ".negated"])
        XCTAssertEqual(filters.selectors(forHost: "other.example"), [".negated"])
    }

    func testDomainExceptionCancelsTheDomainRule() {
        XCTAssertEqual(filters.selectors(forHost: "example.com"), [".negated"])
        XCTAssertEqual(filters.selectors(forHost: "shop.example"), [".negated"])
        XCTAssertEqual(filters.selectors(forHost: "NEWS.Example."), [".promo", ".negated"])
    }

    func testGenericExceptionHidesASelectorOnOneSiteAndItsSubdomains() {
        let filters = CosmeticFilters.parse([
            "##.ad-banner\n##.ad-slot\nx.com#@#.ad-banner\n",
        ])
        XCTAssertEqual(filters.generic, [".ad-banner", ".ad-slot"])
        XCTAssertEqual(filters.exceptions, ["x.com": [".ad-banner"]])
        XCTAssertEqual(filters.excludedGeneric(forHost: "www.x.com"), [".ad-banner"])
        XCTAssertEqual(filters.excludedGeneric(forHost: "sub.www.x.com"), [".ad-banner"])
        XCTAssertEqual(filters.excludedGeneric(forHost: "y.com"), [])
    }

    func testGenericExceptionDoesNotRemoveTheSelectorEverywhere() {
        let filters = CosmeticFilters.parse(["##.ad\nx.com#@#.ad\n"])
        XCTAssertTrue(filters.generic.contains(".ad"))
        XCTAssertTrue(filters.excludedGeneric(forHost: "x.com").contains(".ad"))
        XCTAssertFalse(filters.excludedGeneric(forHost: "y.com").contains(".ad"))
    }

    func testADomainlessExceptionAlsoRemovesTheDomainRules() {
        let filters = CosmeticFilters.parse(["news.example##.x\nother.example##.x\n#@#.x\n"])
        XCTAssertEqual(filters.selectors(forHost: "news.example"), [])
        XCTAssertEqual(filters.selectors(forHost: "other.example"), [])
        XCTAssertFalse(filters.byDomain.keys.contains("news.example"))
    }

    func testADomainExceptionCancelsAnInheritedRuleOnlyForItsOwnSite() {
        let filters = CosmeticFilters.parse([
            "example.com##.x\nexample.com##.keep\nnews.example.com#@#.x\n",
        ])
        // The parent domain and its other subdomains keep the rule.
        XCTAssertEqual(filters.selectors(forHost: "example.com"), [".x", ".keep"])
        XCTAssertEqual(filters.selectors(forHost: "shop.example.com"), [".x", ".keep"])
        // The excepting site and its subdomains lose only that selector.
        XCTAssertEqual(filters.selectors(forHost: "news.example.com"), [".keep"])
        XCTAssertEqual(filters.selectors(forHost: "a.news.example.com"), [".keep"])
    }

    func testSelectorsEndingInACombinatorOrCommaAreSkipped() {
        let filters = CosmeticFilters.parse([
            "##.a >\n##.b +\n##.c ~\n##.d,\n##.ok > .child\n",
        ])
        XCTAssertTrue(filters.generic.contains(".ok > .child"))
        for selector in [".a >", ".b +", ".c ~", ".d,"] {
            XCTAssertFalse(filters.generic.contains(selector), selector)
        }
    }

    /// One broken selector costs itself only: the selectors are joined into one
    /// list, and a browser drops the whole list a malformed one sits in.
    func testABrokenSelectorOnlyCostsItself() {
        let filters = CosmeticFilters.parse([
            "##.keep\n##div > > span\n##> .leading\n##, .comma\n",
        ])
        XCTAssertEqual(filters.generic, [".keep"])
        // A no-break space is part of an identifier, not CSS whitespace.
        let named = CosmeticFilters.parse(["##.ad > \u{00A0}\n"])
        XCTAssertEqual(named.generic, [".ad > \u{00A0}"])
    }

    func testOnlyAsciiPaddingIsTrimmed() {
        // A no-break space is part of the selector, not padding the list added.
        let filters = CosmeticFilters.parse(["##.ad\u{00A0}\n##\u{00A0}.keep\n"])
        XCTAssertTrue(filters.generic.contains(".ad\u{00A0}"))
        XCTAssertTrue(filters.generic.contains("\u{00A0}.keep"))
    }

    func testCSSChunksLongSelectorLists() {
        XCTAssertEqual(CosmeticFilters.css([]), "")
        XCTAssertEqual(CosmeticFilters.css([".a", ".b"]), ".a,\n.b{display:none!important}")

        let selectors = (0..<1200).map { ".s\($0)" }
        let css = CosmeticFilters.css(selectors)
        let rules = css.components(separatedBy: "{display:none!important}")
        XCTAssertEqual(rules.count, 4) // three rules plus the empty tail
        XCTAssertEqual(rules[0].components(separatedBy: ",\n").count, 500)
        XCTAssertEqual(rules[1].components(separatedBy: ",\n").count, 500)
        XCTAssertEqual(rules[2].components(separatedBy: ",\n").count, 200)
    }

    func testContentRuleListJSONIsValidAndCarriesUnlessDomain() throws {
        let filters = CosmeticFilters.parse([
            "##.ad-banner\n##.ad-slot\nx.com#@#.ad-banner\nexample.com##.sponsor\n",
        ])
        let json = filters.contentRuleListJSON()
        let rules = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [[String: Any]])

        let actions = rules.compactMap { $0["action"] as? [String: Any] }
        XCTAssertTrue(actions.allSatisfy { $0["type"] as? String == "css-display-none" })

        let excepted = try XCTUnwrap(rules.first { ($0["action"] as? [String: Any])?["selector"] as? String == ".ad-banner" })
        let trigger = try XCTUnwrap(excepted["trigger"] as? [String: Any])
        XCTAssertEqual(trigger["unless-domain"] as? [String], ["*x.com"])
        XCTAssertEqual(trigger["url-filter"] as? String, ".*")

        let generic = try XCTUnwrap(rules.first { ($0["action"] as? [String: Any])?["selector"] as? String == ".ad-slot" })
        XCTAssertNil((generic["trigger"] as? [String: Any])?["unless-domain"])

        let domainRule = try XCTUnwrap(rules.first { ($0["trigger"] as? [String: Any])?["if-domain"] as? [String] == ["*example.com"] })
        XCTAssertEqual((domainRule["action"] as? [String: Any])?["selector"] as? String, ".sponsor")
    }

    /// A site below a domain that excepts one of its selectors: WebKit forbids
    /// `if-domain` and `unless-domain` in one trigger, so the parent rule is
    /// split into a plain one and a `url-filter` one for the excepted selector.
    func testAnExceptionBelowADomainSplitsItsRuleInJSON() throws {
        let filters = CosmeticFilters.parse([
            "example.com##.ad\nexample.com##.sponsor\nnews.example.com#@#.ad\n",
        ])
        let json = filters.contentRuleListJSON()
        let rules = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [[String: Any]])

        let sponsor = try XCTUnwrap(rules.first {
            ($0["action"] as? [String: Any])?["selector"] as? String == ".sponsor"
        })
        XCTAssertEqual((sponsor["trigger"] as? [String: Any])?["if-domain"] as? [String], ["*example.com"])

        let ad = try XCTUnwrap(rules.first {
            ($0["action"] as? [String: Any])?["selector"] as? String == ".ad"
        })
        let trigger = try XCTUnwrap(ad["trigger"] as? [String: Any])
        XCTAssertEqual(trigger["unless-domain"] as? [String], ["*news.example.com"])
        XCTAssertNil(trigger["if-domain"])
        // Only the page's own load: a subresource from the domain can't trigger it.
        XCTAssertEqual(trigger["resource-type"] as? [String], ["document"])

        let filter = try XCTUnwrap(trigger["url-filter"] as? String)
        let regex = try NSRegularExpression(pattern: filter)
        func matches(_ url: String) -> Bool {
            regex.firstMatch(in: url, range: NSRange(url.startIndex..., in: url)) != nil
        }
        XCTAssertTrue(matches("https://example.com/"))
        XCTAssertTrue(matches("https://shop.example.com/page"))
        // A root-qualified host is the same site; a lookalike domain is not.
        XCTAssertTrue(matches("https://shop.example.com./page"))
        XCTAssertFalse(matches("https://example.com.evil.com/"))
        // news.example.com matches the filter too; `unless-domain` keeps it out.
        XCTAssertFalse(matches("https://other.com/"))
        XCTAssertFalse(matches("https://notexample.com/"))
    }

    /// An exception at a parent domain cancels the child's own rule outright.
    func testAnExceptionAtAParentDomainDropsTheChildRuleInJSON() throws {
        let filters = CosmeticFilters.parse([
            "news.example.com##.x\nnews.example.com##.y\nexample.com#@#.x\n",
        ])
        let json = filters.contentRuleListJSON()
        let rules = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [[String: Any]])
        let selectors = rules.compactMap { ($0["action"] as? [String: Any])?["selector"] as? String }
        XCTAssertFalse(selectors.contains { $0.split(separator: ",").contains(".x") })
        XCTAssertTrue(selectors.contains { $0.split(separator: ",").contains(".y") })
    }

    func testBundledEasyListHasGenericRules() throws {
        let url = try XCTUnwrap(Bundle.main.url(forResource: "easylist", withExtension: "txt"))
        let text = try String(contentsOf: url, encoding: .utf8)

        let started = Date()
        let filters = CosmeticFilters.parse([text])
        let seconds = Date().timeIntervalSince(started)

        let cssBytes = CosmeticFilters.css(filters.generic).utf8.count
        print(
            "easylist cosmetic rules: \(filters.generic.count) generic, "
                + "\(filters.byDomain.count) domains, \(cssBytes) bytes of CSS, "
                + "parsed in \(String(format: "%.3f", seconds)) s"
        )

        XCTAssertGreaterThan(filters.generic.count, 1_000)
    }

    /// The only real check of the element rules: WebKit accepts every selector
    /// of the bundled list. A temporary store keeps the test list out of the
    /// app's own set.
    @MainActor
    func testBundledCosmeticRulesCompileInWebKit() async throws {
        let url = try XCTUnwrap(Bundle.main.url(forResource: "easylist", withExtension: "txt"))
        let filters = CosmeticFilters.parse([try String(contentsOf: url, encoding: .utf8)])
        let json = filters.contentRuleListJSON()

        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let store = try XCTUnwrap(WKContentRuleListStore(url: folder))

        let started = Date()
        let compiled: WKContentRuleList? = await withCheckedContinuation { continuation in
            store.compileContentRuleList(forIdentifier: "zsync-test-cosmetic", encodedContentRuleList: json) { list, error in
                if let error { XCTFail("\(error)") }
                continuation.resume(returning: list)
            }
        }
        XCTAssertNotNil(compiled)
        print("cosmetic rules compiled in \(String(format: "%.1f", Date().timeIntervalSince(started))) s")
    }

    func testProceduralAndScriptletRulesParseAndGenerateRuntime() {
        let filters = CosmeticFilters.parse([
            """
            news.example##article.card:has-text(Sponsored):upward(2)
            news.example#?#.banner:style(opacity: 0 !important)
            news.example##+js(set, adBlocked, false)
            news.example##+js(json-prune, adPlacements playerAds)
            news.example#@#+js(set, adBlocked, false)
            news.example##+js(unknown-scriptlet, foo)
            ##+js(set-constant, globalNotAllowed, true)
            ##article:has-text(GlobalNotAllowed)
            """,
        ])
        XCTAssertEqual(filters.proceduralRules(forHost: "sub.news.example"), [
            CosmeticFilters.ProceduralRule(selector: "article.card", hasText: "Sponsored", upward: "2", style: nil),
            CosmeticFilters.ProceduralRule(selector: ".banner", hasText: nil, upward: nil, style: "opacity: 0 !important"),
        ])
        XCTAssertEqual(filters.scriptlets(forHost: "news.example"), [
            CosmeticFilters.ScriptletRule(name: "json-prune", args: ["adPlacements playerAds"]),
        ])
        XCTAssertNil(filters.runtimeScript(forHost: "other.example"))
        let script = filters.runtimeScript(forHost: "news.example")
        XCTAssertNotNil(script)
        XCTAssertTrue(script?.contains("json-prune") == true)
        XCTAssertTrue(script?.contains("Sponsored") == true)

        // Frame-aware script keys rules by domain so each frame selects only its own hostname.
        let frameAware = filters.runtimeScript()
        XCTAssertNotNil(frameAware)
        XCTAssertTrue(frameAware?.contains(#"\"news.example\""#) == true)
        XCTAssertTrue(frameAware?.contains("location.hostname") == true)
        XCTAssertNil(CosmeticFilters.parse(["##.plain-only\n"]).runtimeScript())

        // Subdomain `#@#` exceptions and negated-domain exclusions cancel inherited parent rules.
        let inherited = CosmeticFilters.parse([
            """
            news.example##+js(set, flag, true)
            login.news.example#@#+js(set, flag, true)
            news.example,~shop.news.example##article:has-text(Promo)
            """,
        ])
        XCTAssertEqual(inherited.scriptlets(forHost: "news.example").count, 1)
        XCTAssertEqual(inherited.scriptlets(forHost: "sub.news.example").count, 1)
        XCTAssertTrue(inherited.scriptlets(forHost: "login.news.example").isEmpty)
        XCTAssertTrue(inherited.scriptlets(forHost: "a.login.news.example").isEmpty)
        XCTAssertEqual(inherited.proceduralRules(forHost: "news.example").count, 1)
        XCTAssertTrue(inherited.proceduralRules(forHost: "shop.news.example").isEmpty)
        let inheritedJS = inherited.runtimeScript()
        XCTAssertTrue(inheritedJS?.contains(#"\"login.news.example\""#) == true)
        XCTAssertTrue(inheritedJS?.contains(#"\"shop.news.example\""#) == true)
    }

    /// The payload reaches the engine through `JSON.parse` unchanged, also
    /// for text a list can carry: quotes, backslashes, line separators,
    /// non-Latin script, a closing script tag.
    func testRuntimePayloadSurvivesJSONParse() throws {
        let payload: [String: Any] = [
            "s": ["news.example": [["n": "set-constant", "a": [#"a"b\c"#, "x\u{2028}y\u{2029}z", "</script>", "广告", "${x}`"]]]],
            "p": [:],
        ]
        let data = try JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys])
        let json = try XCTUnwrap(String(data: data, encoding: .utf8))
        let script = try XCTUnwrap(CosmeticFilters.wrap(engine: "globalThis.seen = JSON.stringify(cfg);", json: json))
        let context = try XCTUnwrap(JSContext())
        context.evaluateScript(script)
        XCTAssertNil(context.exception)
        let seen = try XCTUnwrap(context.objectForKeyedSubscript("seen")?.toString())
        let roundTrip = try JSONSerialization.jsonObject(with: Data(seen.utf8)) as? NSDictionary
        XCTAssertEqual(roundTrip, payload as NSDictionary)
    }

    /// The real engine still runs from the wrapped payload: a scriptlet for
    /// the frame's host takes effect.
    func testRuntimeScriptRunsSetConstantForItsHost() throws {
        let filters = CosmeticFilters.parse(["news.example##+js(set-constant, adBlockDetected, false)\n"])
        let script = try XCTUnwrap(filters.runtimeScript())
        let context = try XCTUnwrap(JSContext())
        context.evaluateScript("""
            var window = globalThis; var self = globalThis;
            var location = { hostname: "www.news.example" };
            var document = { readyState: "loading", documentElement: {}, addEventListener: function(){},
              querySelectorAll: function(){ return []; }, head: null };
            function MutationObserver(){ this.observe = function(){}; }
            """)
        context.evaluateScript(script)
        XCTAssertNil(context.exception)
        XCTAssertEqual(context.evaluateScript("String(globalThis.adBlockDetected)")?.toString(), "false")
    }
}
