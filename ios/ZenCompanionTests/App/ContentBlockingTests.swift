import WebKit
import XCTest

@testable import ZenCompanion

final class BlockListTests: XCTestCase {
    private let sample = """
    [Adblock Plus 2.0]
    ! Version: 202610242150
    ! Title: EasyList
    ! Last modified: 24 Oct 2026 21:50 UTC
    ||ads.example^
    ||tracker.example^$third-party
    ||pixel.example^$script,image
    ||popup.example^$popup
    ||scam.example^$document
    ||one-site.example^$domain=news.example
    ||path.example/ads/
    ##.ad-banner
    @@||ads.example^$domain=shop.example|~other.example
    @@||cdn.ads.example^
    @@||own.tracker.example^$~third-party
    ||own.tracker.example^
    @@||safe.example^$document
    ||widget.example^
    @@||jetzt.de^$generichide
    ||cdn2.example^
    @@||cdn2.example^$script
    @@||ads.example^$domain=bad"site.example|shop2.example
    """

    private lazy var list = BlockList.parse(sample)

    func testReadsTheHeader() {
        XCTAssertEqual(list.version, "202610242150")
    }

    func testKeepsOnlyDomainRulesItCanApply() {
        // `pixel.example` is limited to some request types, so it is skipped.
        XCTAssertEqual(list.anywhere, ["ads.example", "own.tracker.example", "widget.example", "cdn2.example"])
        XCTAssertEqual(list.thirdParty, ["tracker.example"])
        XCTAssertEqual(list.ruleCount, 5)
    }

    func testBlocksTheDomainAndItsSubdomains() {
        XCTAssertTrue(list.blocks(requestHost: "ads.example", pageHost: "news.example"))
        XCTAssertTrue(list.blocks(requestHost: "eu.ads.example", pageHost: "news.example"))
        XCTAssertFalse(list.blocks(requestHost: "badads.example", pageHost: "news.example"))
        XCTAssertFalse(list.blocks(requestHost: "popup.example", pageHost: "news.example"))
        XCTAssertFalse(list.blocks(requestHost: "path.example", pageHost: "news.example"))
    }

    func testThirdPartyRulesSpareTheSiteItself() {
        XCTAssertTrue(list.blocks(requestHost: "tracker.example", pageHost: "news.example"))
        XCTAssertFalse(list.blocks(requestHost: "tracker.example", pageHost: "www.tracker.example"))
        XCTAssertFalse(list.blocks(requestHost: "tracker.example", pageHost: nil))
    }

    func testExceptionsUndoBlocks() {
        XCTAssertFalse(list.blocks(requestHost: "ads.example", pageHost: "www.shop.example"))
        XCTAssertTrue(list.blocks(requestHost: "ads.example", pageHost: "other.example"))
        XCTAssertFalse(list.blocks(requestHost: "cdn.ads.example", pageHost: "news.example"))
        XCTAssertFalse(list.blocks(requestHost: "own.tracker.example", pageHost: "app.tracker.example"))
        XCTAssertTrue(list.blocks(requestHost: "own.tracker.example", pageHost: "news.example"))
        XCTAssertFalse(list.blocks(requestHost: "widget.example", pageHost: "safe.example"))
        // An exception for some request types allows all of them.
        XCTAssertFalse(list.blocks(requestHost: "cdn2.example", pageHost: "news.example"))
    }

    func testExceptionSitesMustBePlainNames() throws {
        XCTAssertFalse(list.blocks(requestHost: "ads.example", pageHost: "shop2.example"))
        XCTAssertFalse(list.contentRuleListJSON().contains("bad"))
        XCTAssertNoThrow(try JSONSerialization.jsonObject(with: Data(list.contentRuleListJSON().utf8)))
    }

    func testHostsAreCaseAndDotInsensitive() {
        XCTAssertTrue(list.blocks(requestHost: "ADS.Example.", pageHost: "news.example"))
    }

    func testSameSiteHandlesShortSecondLevelDomains() {
        XCTAssertTrue(BlockList.isSameSite("cdn.bbc.co.uk", "www.bbc.co.uk"))
        XCTAssertFalse(BlockList.isSameSite("bbc.co.uk", "itv.co.uk"))
        XCTAssertTrue(BlockList.isSameSite("a.example.com", "b.example.com"))
        XCTAssertFalse(BlockList.isSameSite("example.com", "example.net"))
        XCTAssertFalse(BlockList.isSameSite("example.com", "example.org"))
        XCTAssertTrue(BlockList.isSameSite("example.com", "cdn.example.com"))
        // A short site name under a two-letter country domain is one site, not two.
        XCTAssertTrue(BlockList.isSameSite("a.zdf.de", "b.zdf.de"))
        XCTAssertTrue(BlockList.isSameSite("a.example.co.uk", "b.example.co.uk"))
        XCTAssertFalse(BlockList.isSameSite("one.co.uk", "two.co.uk"))
        XCTAssertTrue(BlockList.isSameSite("a.example.com.au", "b.example.com.au"))
        XCTAssertFalse(BlockList.isSameSite("one.com.au", "two.com.au"))
        XCTAssertTrue(BlockList.isSameSite("a.example.id.au", "b.example.id.au"))
        XCTAssertFalse(BlockList.isSameSite("one.id.au", "two.id.au"))
    }

    func testShortLabelsAreOnlySuffixUnderTheirOwnCountryDomain() {
        // `id` and `asn` are site names under most country domains, so only the
        // complete suffixes `id.au` and `asn.au` keep three labels.
        XCTAssertTrue(BlockList.isSameSite("cdn.id.de", "id.de"))
        XCTAssertFalse(BlockList.isSameSite("a.id.au", "b.id.au"))
        XCTAssertFalse(BlockList.isSameSite("a.asn.au", "b.asn.au"))
        let ownSite = BlockList.parse("||cdn.id.de^$third-party")
        // The rule itself fires, so the next line proves the same-site exception.
        XCTAssertTrue(ownSite.blocks(requestHost: "cdn.id.de", pageHost: "other.example"))
        XCTAssertFalse(ownSite.blocks(requestHost: "cdn.id.de", pageHost: "id.de"))
    }

    func testRuleListJSONIsValidAndOrdered() throws {
        let json = list.contentRuleListJSON()
        let rules = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(json.utf8)) as? [[String: Any]])
        let actions = rules.compactMap { ($0["action"] as? [String: Any])?["type"] as? String }
        XCTAssertEqual(actions.filter { $0 == "block" }.count, 5)
        // Every exception comes after the last block.
        let lastBlock = try XCTUnwrap(actions.lastIndex(of: "block"))
        let firstException = try XCTUnwrap(actions.firstIndex(of: "ignore-previous-rules"))
        XCTAssertGreaterThan(firstException, lastBlock)

        let filters = rules.compactMap { ($0["trigger"] as? [String: Any])?["url-filter"] as? String }
        let adsFilter = try XCTUnwrap(filters.first { $0.contains("ads\\.example") })
        let regex = try NSRegularExpression(pattern: adsFilter)
        func matches(_ url: String) -> Bool {
            regex.firstMatch(in: url, range: NSRange(url.startIndex..., in: url)) != nil
        }
        XCTAssertTrue(matches("https://ads.example/x.js"))
        XCTAssertTrue(matches("https://eu.ads.example:8443/x.js"))
        XCTAssertFalse(matches("https://badads.example/x.js"))
        XCTAssertFalse(matches("https://news.example/ads.example/"))

        let trackerFilter = #"^[^:]+://+([^:/]+\.)?tracker\.example[:/]"#
        let thirdParty = try XCTUnwrap(rules.first { ($0["trigger"] as? [String: Any])?["url-filter"] as? String == trackerFilter })
        XCTAssertEqual((thirdParty["trigger"] as? [String: Any])?["load-type"] as? [String], ["third-party"])
    }

    func testBundledListsParseAndFitWebKit() throws {
        for name in ["easylist", "easyprivacy"] {
            let url = try XCTUnwrap(Bundle.main.url(forResource: name, withExtension: "txt"), name)
            let parsed = BlockList.parse(try String(contentsOf: url, encoding: .utf8))
            XCTAssertGreaterThan(parsed.ruleCount, 10_000, name)
            XCTAssertNotNil(parsed.version, name)
            // WebKit refuses a rule list above 150,000 rules.
            XCTAssertLessThan(parsed.ruleCount + 1_000, 150_000, name)
        }
    }

    /// The only real check of the rule syntax: WebKit compiles both lists.
    @MainActor
    func testBundledListsCompileInWebKit() async throws {
        let store = try XCTUnwrap(WKContentRuleListStore.default())
        for name in ["easylist", "easyprivacy"] {
            let url = try XCTUnwrap(Bundle.main.url(forResource: name, withExtension: "txt"), name)
            let json = BlockList.parse(try String(contentsOf: url, encoding: .utf8)).contentRuleListJSON()
            let identifier = "zsync-test-\(name)"
            let started = Date()
            let compiled: WKContentRuleList? = await withCheckedContinuation { continuation in
                store.compileContentRuleList(forIdentifier: identifier, encodedContentRuleList: json) { list, error in
                    if let error { XCTFail("\(name): \(error)") }
                    continuation.resume(returning: list)
                }
            }
            XCTAssertNotNil(compiled, name)
            print("\(name) compiled in \(String(format: "%.1f", Date().timeIntervalSince(started))) s")
            await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
                store.removeContentRuleList(forIdentifier: identifier) { _ in continuation.resume() }
            }
        }
    }
}

@MainActor
final class ContentBlockingTests: XCTestCase {
    func testEverythingStartsOn() {
        let settings = ContentBlockingSettings()
        for category in BlockCategory.allCases {
            XCTAssertTrue(settings.isOn(category, host: "news.example"))
        }
        // The banner choice starts at the old switch's action, declining.
        XCTAssertEqual(settings.cookieBannerMode, .decline)
        // The element-hiding switch is a fourth one, and starts on too.
        XCTAssertTrue(settings.cosmetic)
        XCTAssertFalse(settings.withCosmetic(on: false).cosmetic)
    }

    func testCookieModeReplacesTheBannerSwitch() {
        var settings = ContentBlockingSettings()
        XCTAssertFalse(settings.withCookieBannerMode(.off).isOn(.cookieBanners))
        XCTAssertTrue(settings.withCookieBannerMode(.accept).isOn(.cookieBanners))
        // The old on/off call sites still mean decline/off.
        settings = settings.with(.cookieBanners, on: false)
        XCTAssertEqual(settings.cookieBannerMode, .off)
        XCTAssertEqual(settings.with(.cookieBanners, on: true).cookieBannerMode, .decline)
        // The per-site off list works for both actions.
        let accepted = settings.withCookieBannerMode(.accept).withSite(.cookieBanners, host: "news.example", on: false)
        XCTAssertFalse(accepted.isOn(.cookieBanners, host: "news.example"))
        XCTAssertTrue(accepted.isOn(.cookieBanners, host: "other.example"))
    }

    func testStoredBannerSwitchMigratesToTheMode() {
        XCTAssertEqual(ContentBlocker.cookieBannerMode(stored: nil, legacyBool: true), .decline)
        XCTAssertEqual(ContentBlocker.cookieBannerMode(stored: nil, legacyBool: false), .off)
        XCTAssertEqual(ContentBlocker.cookieBannerMode(stored: nil, legacyBool: nil), .decline)
        // A stored mode wins over the old key.
        XCTAssertEqual(ContentBlocker.cookieBannerMode(stored: "accept", legacyBool: true), .accept)
        XCTAssertEqual(ContentBlocker.cookieBannerMode(stored: "off", legacyBool: true), .off)
        // An unreadable stored value falls back to the old key.
        XCTAssertEqual(ContentBlocker.cookieBannerMode(stored: "bogus", legacyBool: false), .off)
    }

    func testConfirmIsAnsweredOnlyJustAfterAnAppsClick() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        XCTAssertTrue(CookieBannerConfirm.shouldAnswer(mode: .decline, clickedAt: now.addingTimeInterval(-1), now: now))
        XCTAssertTrue(CookieBannerConfirm.shouldAnswer(mode: .accept, clickedAt: now, now: now))
        XCTAssertTrue(CookieBannerConfirm.shouldAnswer(mode: .decline, clickedAt: now.addingTimeInterval(-5), now: now))
        XCTAssertFalse(CookieBannerConfirm.shouldAnswer(mode: .decline, clickedAt: now.addingTimeInterval(-5.1), now: now))
        // Off never answers, and a dialog without a click (or from the future) stays the reader's.
        XCTAssertFalse(CookieBannerConfirm.shouldAnswer(mode: .off, clickedAt: now.addingTimeInterval(-1), now: now))
        XCTAssertFalse(CookieBannerConfirm.shouldAnswer(mode: .accept, clickedAt: nil, now: now))
        XCTAssertFalse(CookieBannerConfirm.shouldAnswer(mode: .decline, clickedAt: now.addingTimeInterval(1), now: now))
    }

    func testSiteSwitchesTurnOffOneCategoryForOneSite() {
        let settings = ContentBlockingSettings().withSite(.cookieBanners, host: "www.News.example", on: false)
        XCTAssertFalse(settings.isOn(.cookieBanners, host: "news.example"))
        XCTAssertTrue(settings.isOn(.ads, host: "news.example"))
        XCTAssertTrue(settings.isOn(.cookieBanners, host: "other.example"))
        XCTAssertEqual(settings.cookieBannerSitesOff, ["news.example"])
        XCTAssertTrue(settings.withSite(.cookieBanners, host: "news.example", on: true).isOn(.cookieBanners, host: "news.example"))
    }

    func testASiteCannotTurnOnWhatSettingsTurnedOff() {
        let settings = ContentBlockingSettings().with(.ads, on: false)
        XCTAssertFalse(settings.withSite(.ads, host: "news.example", on: true).isOn(.ads, host: "news.example"))
    }

    func testAllOffForSiteOnlyCountsSwitchesThatAreOn() {
        var settings = ContentBlockingSettings().with(.cookieBanners, on: false)
        settings = settings.withSite(.ads, host: "news.example", on: false)
        XCTAssertFalse(settings.allOff(for: "news.example"))
        settings = settings.withSite(.trackers, host: "news.example", on: false)
        XCTAssertTrue(settings.allOff(for: "news.example"))
        XCTAssertFalse(ContentBlockingSettings(ads: false, trackers: false, cookieBannerMode: .off).allOff(for: "news.example"))
    }

    func testSiteKeysDropWwwAndCase() {
        XCTAssertEqual(blockingSiteKey("WWW.News.Example."), "news.example")
        XCTAssertEqual(blockingSiteKey("en.m.wikipedia.org"), "en.m.wikipedia.org")
    }

    func testCardFollowsThePage() {
        let on = ContentBlockingSettings()
        XCTAssertEqual(BlockingCard.of(settings: on, host: "news.example", blockedCount: 15, showingOriginal: false), .blocked(15))
        XCTAssertEqual(BlockingCard.of(settings: on, host: "news.example", blockedCount: 0, showingOriginal: false), .hidden)
        XCTAssertEqual(BlockingCard.of(settings: on, host: nil, blockedCount: 4, showingOriginal: false), .hidden)
        XCTAssertEqual(BlockingCard.of(settings: on, host: "news.example", blockedCount: 0, showingOriginal: true), .showingOriginal)
        let off = BlockCategory.allCases.reduce(on) { $0.withSite($1, host: "www.news.example", on: false) }
        XCTAssertEqual(BlockingCard.of(settings: off, host: "www.news.example", blockedCount: 0, showingOriginal: false), .offForSite("news.example"))
    }

    func testListsAreDueDailyAndAfterTheClockMovesBack() {
        XCTAssertEqual(FilterListUpdates.interval, 24 * 60 * 60)
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        XCTAssertTrue(FilterListUpdates.isDue(lastCheck: nil, now: now))
        XCTAssertFalse(FilterListUpdates.isDue(lastCheck: now.addingTimeInterval(-FilterListUpdates.interval + 1), now: now))
        XCTAssertTrue(FilterListUpdates.isDue(lastCheck: now.addingTimeInterval(-FilterListUpdates.interval), now: now))
        XCTAssertTrue(FilterListUpdates.isDue(lastCheck: now.addingTimeInterval(60), now: now))
    }

    func testDownloadsMustBeRealFilterLists() {
        XCTAssertNil(FilterListUpdates.accept("<html>Service unavailable</html>"))
        XCTAssertNil(FilterListUpdates.accept("[Adblock Plus 2.0]\n||ads.example^\n"))
        var big = "[Adblock Plus 2.0]\n! Version: 1\n"
        for index in 0..<FilterListUpdates.minRules { big += "||ads\(index).example^\n" }
        XCTAssertNotNil(FilterListUpdates.accept(big))
    }

    /// The smallest real list, Peter Lowe's, has about 3,500 rules and no
    /// version line; the floor must let it through.
    func testASmallButRealListIsAccepted() {
        var peterLowe = "[Adblock Plus 1.1]\n!Last modified: Thu, 26 Nov 2026 22:00:47 GMT\n"
        for index in 0..<3_500 { peterLowe += "||ads\(index).example^\n" }
        let parsed = FilterListUpdates.accept(peterLowe)
        XCTAssertEqual(parsed?.ruleCount, 3_500)
        XCTAssertNil(parsed?.version)
    }

    func testBundledListWinsWhenTheDownloadIsOlder() {
        let bundled = parsedList("202611010000")
        let older = parsedList("202610242150")
        let sameDay = parsedList("202611010000")
        let newer = parsedList("202612010000")
        // The rule the list carries, not its version: a nil choice has no
        // version either, and a struct has no identity to check.
        XCTAssertEqual(chosenDomains(bundled: bundled, downloaded: older), bundled.anywhere)
        XCTAssertEqual(chosenDomains(bundled: bundled, downloaded: sameDay), sameDay.anywhere)
        XCTAssertEqual(chosenDomains(bundled: bundled, downloaded: newer), newer.anywhere)
    }

    func testAMissingCopyOrVersionFallsBackToTheOther() {
        let bundled = parsedList("202611010000")
        let downloaded = parsedList("202610242150")
        let withoutVersion = parsedList(nil)
        XCTAssertEqual(chosenDomains(bundled: bundled, downloaded: nil), bundled.anywhere)
        XCTAssertEqual(chosenDomains(bundled: nil, downloaded: downloaded), downloaded.anywhere)
        XCTAssertNil(FilterListUpdates.chooseList(bundled: nil, downloaded: nil))
        // Without a version on either side the download is kept, as before.
        XCTAssertEqual(chosenDomains(bundled: withoutVersion, downloaded: downloaded), downloaded.anywhere)
        XCTAssertEqual(chosenDomains(bundled: bundled, downloaded: withoutVersion), withoutVersion.anywhere)
    }

    func testConsentScriptSkipsTheSitesTurnedOff() {
        let script = consentScriptSource(bundle: "BUNDLE();", skip: ["b.example", "a.example", "x\"y"])
        XCTAssertTrue(script.contains(#"var skip = ["a.example","b.example","xy"];"#))
        XCTAssertTrue(script.contains("BUNDLE();"))
        XCTAssertTrue(script.trimmingCharacters(in: .whitespacesAndNewlines).hasSuffix("})();"))
        // Controls clicked by a script (the bundle's banner answer) are reported back.
        XCTAssertTrue(script.contains(CookieBannerClicks.handlerName))
        XCTAssertTrue(script.contains("HTMLElement.prototype.click"))
    }

    func testAcceptSwitchesTheBundleToOptIn() {
        let bundle = #"initialize({autoAction:"optOut",isMainWorld:!0,enabled:!0})"#
        let decline = consentScriptSource(bundle: bundle, skip: [], mode: .decline)
        XCTAssertTrue(decline.contains(#"autoAction:"optOut",isMainWorld"#))
        let accept = consentScriptSource(bundle: bundle, skip: [], mode: .accept)
        XCTAssertTrue(accept.contains(#"autoAction:"optIn",isMainWorld"#))
        XCTAssertFalse(accept.contains(#"autoAction:"optOut",isMainWorld"#))
    }

    /// The heuristic detector only implements opt-out; accept mode replaces
    /// its method so a banner it classifies still gets its accept button.
    func testAcceptTeachesTheHeuristicDetectorToOptIn() throws {
        let url = try XCTUnwrap(Bundle.main.url(forResource: "autoconsent", withExtension: "js"))
        let bundle = try String(contentsOf: url, encoding: .utf8)
        let accept = consentScriptSource(bundle: bundle, skip: [], mode: .accept)
        XCTAssertTrue(accept.contains(#"regexClassification==="accept""#))
        XCTAssertTrue(accept.contains(#"autoAction:"optIn",isMainWorld"#))
        XCTAssertFalse(accept.contains(
            #"optIn(){throw new Error("Not Implemented")}openCmp(){throw new Error("Not Implemented")}async test(){let e=this.getTargetButton()"#
        ))
        // Declining leaves the shipped bundle exactly as it is.
        let decline = consentScriptSource(bundle: bundle, skip: [], mode: .decline)
        XCTAssertTrue(decline.contains(
            #"optIn(){throw new Error("Not Implemented")}openCmp(){throw new Error("Not Implemented")}async test(){let e=this.getTargetButton()"#
        ))
    }

    /// Peter Lowe's file writes `!Version:` without the space EasyList has
    /// after the `!`.
    func testPeterLowesHeaderNeedsNoSpaceAfterTheBang() {
        let list = BlockList.parse("""
        [Adblock Plus 1.1]
        !Version: 202611260001
        !Last modified: Thu, 26 Nov 2026 22:00:47 GMT
        ||ads.example^

        """)
        XCTAssertEqual(list.version, "202611260001")
    }

    /// The element rules must come from the copy whose request rules are in
    /// use: a download the rule floor rejected never supplies their text.
    func testARejectedDownloadNeverSuppliesTheText() {
        let bundled = "[Adblock Plus 2.0]\n! Version: 202611010000\n||bundled.example^\n"
        XCTAssertEqual(ContentBlocker.chosenList(bundled: bundled, downloaded: "<html>oops</html>").text, bundled)
        XCTAssertNil(ContentBlocker.chosenList(bundled: nil, downloaded: "<html>oops</html>").text)
        XCTAssertNil(ContentBlocker.chosenList(bundled: nil, downloaded: "<html>oops</html>").list)
        XCTAssertEqual(
            ContentBlocker.chosenList(bundled: bundled, downloaded: "[Adblock Plus 2.0]\n||tiny.example^\n").text,
            bundled
        )
        XCTAssertNil(ContentBlocker.chosenList(bundled: nil, downloaded: "[Adblock Plus 2.0]\n||tiny.example^\n").text)
    }

    func testTheChosenTextIsTheCopyItsRulesComeFrom() {
        let bundled = "[Adblock Plus 2.0]\n! Version: 202610242150\n||bundled.example^\n"
        var newer = "[Adblock Plus 2.0]\n! Version: 202612010000\n"
        for index in 0..<FilterListUpdates.minRules { newer += "||ads\(index).example^\n" }
        let download = ContentBlocker.chosenList(bundled: bundled, downloaded: newer)
        XCTAssertEqual(download.text, newer)
        // The parsed list is the one whose text came back, not a second parse.
        XCTAssertEqual(download.list?.version, "202612010000")
        XCTAssertEqual(ContentBlocker.chosenList(bundled: nil, downloaded: newer).text, newer)
        let older = newer.replacingOccurrences(of: "202612010000", with: "202601010000")
        XCTAssertEqual(ContentBlocker.chosenList(bundled: bundled, downloaded: older).text, bundled)
        XCTAssertEqual(ContentBlocker.chosenList(bundled: bundled, downloaded: older).list?.version, "202610242150")
    }

    /// The list in use is never deleted before the new copy is in place: a
    /// failed write or rename leaves the last good file and the update retries.
    func testAFailedReplaceKeepsTheLastGoodCopy() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appendingPathComponent("easylist.txt")
        try "[old]".write(to: file, atomically: true, encoding: .utf8)

        XCTAssertTrue(ContentBlocker.replaceFile(file, with: "[new]"))
        XCTAssertEqual(try String(contentsOf: file, encoding: .utf8), "[new]")
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path + ".part"))

        // A folder where the partial file goes makes the write fail.
        try FileManager.default.removeItem(at: file)
        try "[old]".write(to: file, atomically: true, encoding: .utf8)
        try FileManager.default.createDirectory(
            at: folder.appendingPathComponent("easylist.txt.part"),
            withIntermediateDirectories: true
        )
        XCTAssertFalse(ContentBlocker.replaceFile(file, with: "[new]"))
        XCTAssertEqual(try String(contentsOf: file, encoding: .utf8), "[old]")
    }

    func testOriginalPageTurnsEverythingOff() {
        let blocker = ContentBlocker(preferences: MemoryPreferences())
        let configuration = blocker.configuration(host: "news.example", original: true)
        XCTAssertEqual(configuration.ruleLists, [])
        XCTAssertNil(configuration.consentSkip)
    }

    /// A minimal list that parses, so the choice tests need no bundled files.
    /// The version also names the rule, so a test can tell two copies apart.
    private func parsedList(_ version: String?) -> BlockList {
        let header = version.map { "! Version: \($0)\n" } ?? ""
        return BlockList.parse("[Adblock Plus 2.0]\n\(header)||ads\(version ?? "none").example^\n")
    }

    /// What the chosen list blocks, which says which copy came back.
    private func chosenDomains(bundled: BlockList?, downloaded: BlockList?) -> Set<String>? {
        FilterListUpdates.chooseList(bundled: bundled, downloaded: downloaded)?.anywhere
    }
}

final class FilterListUpdatesTests: XCTestCase {
    func testListsAreCheckedOnceADay() {
        XCTAssertEqual(FilterListUpdates.interval, 24 * 60 * 60)
    }

    func testValidatorsBecomeConditionalHeaders() {
        XCTAssertEqual(
            FilterListValidators(etag: "\"abc\"", lastModified: nil).requestHeaders,
            ["If-None-Match": "\"abc\""]
        )
        XCTAssertEqual(
            FilterListValidators(etag: nil, lastModified: "Fri, 27 Nov 2026 03:04:05 GMT").requestHeaders,
            ["If-Modified-Since": "Fri, 27 Nov 2026 03:04:05 GMT"]
        )
        XCTAssertEqual(
            FilterListValidators(etag: "\"abc\"", lastModified: "Fri, 27 Nov 2026 03:04:05 GMT").requestHeaders,
            ["If-None-Match": "\"abc\"", "If-Modified-Since": "Fri, 27 Nov 2026 03:04:05 GMT"]
        )
        XCTAssertTrue(FilterListValidators.none.isEmpty)
        XCTAssertEqual(FilterListValidators.none.requestHeaders, [:])
    }

    /// 304 keeps the file, 200 replaces it, anything else is retried.
    func testTheAnswerDecidesKeepReplaceOrRetry() {
        XCTAssertEqual(FilterListUpdates.outcome(status: 304, text: nil, etag: nil, lastModified: nil), .notModified)
        XCTAssertEqual(
            FilterListUpdates.outcome(status: 200, text: "[Adblock Plus 2.0]\n", etag: "\"new\"", lastModified: "Fri"),
            .downloaded(text: "[Adblock Plus 2.0]\n", validators: FilterListValidators(etag: "\"new\"", lastModified: "Fri"))
        )
        // A 200 without a body is as useless as a failure.
        XCTAssertEqual(FilterListUpdates.outcome(status: 200, text: nil, etag: nil, lastModified: nil), .failed)
        XCTAssertEqual(FilterListUpdates.outcome(status: 500, text: "oops", etag: nil, lastModified: nil), .failed)
        XCTAssertEqual(FilterListUpdates.outcome(status: 404, text: nil, etag: nil, lastModified: nil), .failed)
        XCTAssertEqual(FilterListUpdates.outcome(status: 429, text: nil, etag: nil, lastModified: nil), .failed)
    }

    func testEachListKeepsItsOwnState() {
        let state = FilterListState(etag: "\"abc\"", lastModified: "Fri", checkedAt: Date(timeIntervalSince1970: 1_800_000_000))
        XCTAssertEqual(state.validators, FilterListValidators(etag: "\"abc\"", lastModified: "Fri"))
        let unchecked = FilterListState(etag: "\"abc\"", lastModified: nil, checkedAt: nil)
        XCTAssertTrue(FilterListUpdates.isDue(lastCheck: unchecked.checkedAt, now: Date(timeIntervalSince1970: 1_800_000_000)))
        XCTAssertFalse(FilterListUpdates.isDue(lastCheck: state.checkedAt, now: Date(timeIntervalSince1970: 1_800_000_060)))
    }

    func testStatesSurviveTheFileRoundTrip() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: folder) }
        let store = FilterListStateStore(file: folder.appendingPathComponent("updates.json"))
        XCTAssertTrue(store.load().isEmpty)
        let state = FilterListState(
            etag: "\"abc\"",
            lastModified: "Fri, 27 Nov 2026 03:04:05 GMT",
            checkedAt: Date(timeIntervalSince1970: 1_800_000_000)
        )
        store.save(["easylist": state])
        XCTAssertEqual(store.load(), ["easylist": state])
    }

    func testTheListTableNamesEachListOnce() {
        XCTAssertEqual(FilterList.all.map(\.id), ["easylist", "easyprivacy", "peterlowe", "hagezi-light"])
        XCTAssertEqual(Set(FilterList.all.map(\.id)).count, FilterList.all.count)
        XCTAssertEqual(FilterList.all.map(\.category), [.ads, .trackers, .ads, .ads])
        for list in FilterList.all {
            XCTAssertTrue(list.url.absoluteString.hasPrefix("https://"))
            XCTAssertEqual(list.fileName, "\(list.id).txt")
        }
        // The two new lists are fetched at runtime only, never shipped.
        XCTAssertEqual(FilterList.all.filter(\.isRuntimeOnly).map(\.id), ["peterlowe", "hagezi-light"])
        XCTAssertEqual(FilterList.all.filter { !$0.isRuntimeOnly }.map(\.id), ["easylist", "easyprivacy"])
        XCTAssertEqual(FilterList.easylist.assetName, "easylist")
        XCTAssertNil(FilterList.peterLowe.assetName)
    }

    /// One category can hold several lists: both compiled rule lists are
    /// handed to a page when the ads switch is on.
    @MainActor
    func testEveryListOfAnEnabledCategoryIsApplied() {
        let compiled = ["easylist": "zsync-easylist-1", "peterlowe": "zsync-peterlowe-ab", "hagezi-light": "zsync-hagezi-light-cd"]
        let all = ContentBlocker.wantedLists(host: "news.example", settings: ContentBlockingSettings(), compiled: compiled)
        XCTAssertEqual(all.sorted(), compiled.values.sorted())
        // A list that has no compiled version yet is simply absent.
        XCTAssertEqual(
            ContentBlocker.wantedLists(
                host: "news.example",
                settings: ContentBlockingSettings(),
                compiled: ["easylist": "zsync-easylist-1"]
            ),
            ["zsync-easylist-1"]
        )
        // The ads switch covers every list in its category.
        XCTAssertEqual(
            ContentBlocker.wantedLists(
                host: "news.example",
                settings: ContentBlockingSettings(ads: false),
                compiled: compiled
            ),
            []
        )
    }

    /// A list without a version line is named by its rules, the same on every
    /// launch, so a changed list compiles again and an unchanged one is reused.
    func testAHashNamesAListWithoutAVersion() {
        let hash = filterListHash("[{\"a\":1}]")
        XCTAssertEqual(hash.count, 12)
        XCTAssertEqual(hash, filterListHash("[{\"a\":1}]"))
        XCTAssertNotEqual(hash, filterListHash("[{\"a\":2}]"))
        XCTAssertEqual(Set([filterListHash("x"), filterListHash("y")]).count, 2)
    }
}

@MainActor
private final class MemoryPreferences: PreferencesStoring {    private var strings: [String: String] = [:]
    private var bools: [String: Bool] = [:]

    func string(_ key: String, scope: PreferenceScope) -> String? { strings[key] }
    func bool(_ key: String, scope: PreferenceScope) -> Bool { bools[key] ?? false }
    func hasObject(_ key: String, scope: PreferenceScope) -> Bool { strings[key] != nil || bools[key] != nil }
    func setString(_ value: String?, _ key: String, scope: PreferenceScope) { strings[key] = value }
    func setBool(_ value: Bool, _ key: String, scope: PreferenceScope) { bools[key] = value }
    func remove(_ key: String, scope: PreferenceScope) {
        strings[key] = nil
        bools[key] = nil
    }
}
