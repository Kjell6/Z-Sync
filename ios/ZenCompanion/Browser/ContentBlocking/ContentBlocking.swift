import Foundation
import Observation
import UIKit
import WebKit

/// What the quick browser can block. Each has its own switch.
enum BlockCategory: String, CaseIterable, Sendable {
    case ads
    case trackers
    case cookieBanners = "cookie_banners"
}

/// The key a site's own switches are stored under: the host without `www.`.
func blockingSiteKey(_ host: String) -> String {
    var key = host.lowercased()
    while key.hasSuffix(".") { key.removeLast() }
    if key.hasPrefix("www.") { key.removeFirst(4) }
    return key
}

/// The three switches in Settings, and the sites where one of them is turned
/// off from the browser menu. A site can only turn off what Settings has on.
struct ContentBlockingSettings: Equatable, Sendable {
    var ads = true
    var trackers = true
    var cookieBanners = true
    /// Hides the page elements EasyList names, not just the requests: the
    /// empty boxes ads leave behind. Follows the ads switch.
    var cosmetic = true
    var offForSites: [BlockCategory: Set<String>] = [:]

    func isOn(_ category: BlockCategory) -> Bool {
        switch category {
        case .ads: return ads
        case .trackers: return trackers
        case .cookieBanners: return cookieBanners
        }
    }

    /// On in Settings and not turned off for the site of `host`.
    func isOn(_ category: BlockCategory, host: String?) -> Bool {
        guard isOn(category) else { return false }
        guard let host else { return true }
        return !(offForSites[category] ?? []).contains(blockingSiteKey(host))
    }

    func with(_ category: BlockCategory, on: Bool) -> ContentBlockingSettings {
        var copy = self
        switch category {
        case .ads: copy.ads = on
        case .trackers: copy.trackers = on
        case .cookieBanners: copy.cookieBanners = on
        }
        return copy
    }

    func withCosmetic(on: Bool) -> ContentBlockingSettings {
        var copy = self
        copy.cosmetic = on
        return copy
    }

    func withSite(_ category: BlockCategory, host: String, on: Bool) -> ContentBlockingSettings {
        var copy = self
        let site = blockingSiteKey(host)
        var sites = copy.offForSites[category] ?? []
        if on { sites.remove(site) } else { sites.insert(site) }
        copy.offForSites[category] = sites
        return copy
    }

    /// Every switch that is on in Settings is off for this site.
    func allOff(for host: String) -> Bool {
        let active = BlockCategory.allCases.filter { isOn($0) }
        return !active.isEmpty && !active.contains { isOn($0, host: host) }
    }

    var cookieBannerSitesOff: Set<String> { offForSites[.cookieBanners] ?? [] }
}

/// What the card at the top of the browser menu says.
enum BlockingCard: Equatable {
    /// Something was blocked on this page.
    case blocked(Int)
    /// The page was reloaded once with blocking off.
    case showingOriginal
    /// Every switch that is on in Settings is off for this site.
    case offForSite(String)
    case hidden

    static func of(settings: ContentBlockingSettings, host: String?, blockedCount: Int, showingOriginal: Bool) -> BlockingCard {
        guard let host, !host.isEmpty else { return .hidden }
        if showingOriginal { return .showingOriginal }
        if settings.allOff(for: host) { return .offForSite(blockingSiteKey(host)) }
        if blockedCount > 0 { return .blocked(blockedCount) }
        return .hidden
    }
}

/// One filter list, as shipped in the app and as downloaded. The table is a
/// plain array, so adding a list is one line.
struct FilterList: Hashable, Sendable {
    /// Stable key for the downloaded file and the saved validators.
    let id: String
    let url: URL
    /// The copy in the app bundle, without `.txt`; nil for a list that only
    /// ever comes from the network, and is used once it arrived.
    let assetName: String?
    let category: BlockCategory

    /// The download in Application Support, next to the bundled one.
    var fileName: String { "\(id).txt" }

    /// True for a list that has no copy in the app.
    var isRuntimeOnly: Bool { assetName == nil }

    static let easylist = FilterList(
        id: "easylist",
        url: URL(string: "https://easylist.to/easylist/easylist.txt")!,
        assetName: "easylist",
        category: .ads
    )

    static let easyprivacy = FilterList(
        id: "easyprivacy",
        url: URL(string: "https://easylist.to/easylist/easyprivacy.txt")!,
        assetName: "easyprivacy",
        category: .trackers
    )

    /// Peter Lowe's list and HaGeZi's light list are fetched only, never
    /// shipped: their licenses don't allow a bundled copy here (see
    /// `docs/content-blocking-lists.md`). Both are ad lists.
    static let peterLowe = FilterList(
        id: "peterlowe",
        url: URL(string: "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&mimetype=plaintext")!,
        assetName: nil,
        category: .ads
    )

    static let hageziLight = FilterList(
        id: "hagezi-light",
        url: URL(string: "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/light.txt")!,
        assetName: nil,
        category: .ads
    )

    static let all: [FilterList] = [.easylist, .easyprivacy, .peterLowe, .hageziLight]
}

/// When to download fresh lists, and which downloads to trust.
enum FilterListUpdates {
    /// Checked once a day. A list that hasn't changed costs one small request
    /// ("only if changed"), answered with 304 and no body.
    static let interval: TimeInterval = 24 * 60 * 60
    /// Well above the real lists, so a broken server can't fill the phone.
    static let maxBytes = 16 * 1024 * 1024
    /// The smallest real list (Peter Lowe's) has about 3,500 rules, the biggest
    /// tens of thousands; far fewer means a bad download.
    static let minRules = 1_000

    /// A clock set back (or a date in the future) counts as due.
    static func isDue(lastCheck: Date?, now: Date) -> Bool {
        guard let lastCheck else { return true }
        return now.timeIntervalSince(lastCheck) >= interval || lastCheck > now
    }

    /// What one answer means for the list: a 304 keeps the file, a 200 brings
    /// a new text, and anything else (or a 200 without a body) is retried next
    /// time. Each list is decided alone.
    static func outcome(status: Int, text: String?, etag: String?, lastModified: String?) -> FilterListDownload {
        if status == 304 { return .notModified }
        guard status == 200, let text else { return .failed }
        return .downloaded(text: text, validators: FilterListValidators(etag: etag, lastModified: lastModified))
    }

    /// The parsed list, or nil when the download isn't a usable filter list.
    static func accept(_ text: String) -> BlockList? {
        guard text.hasPrefix("[Adblock") else { return nil }
        let list = BlockList.parse(text)
        return list.ruleCount >= minRules ? list : nil
    }

    /// The copy to use when both parse: the downloaded one only when it is at
    /// least as new as the bundled one, so a newer list that came with an app
    /// update isn't held back by an older download. Versions are fixed-width
    /// timestamps (`202610242150`), so plain string order is newness; a version
    /// missing on either side keeps the download, as before.
    static func chooseList(bundled: BlockList?, downloaded: BlockList?) -> BlockList? {
        usesDownload(bundled: bundled, downloaded: downloaded) ? downloaded : bundled
    }

    /// Whether `chooseList` picks the downloaded copy: it parsed, and the
    /// bundled copy is missing or no newer than it.
    static func usesDownload(bundled: BlockList?, downloaded: BlockList?) -> Bool {
        guard let downloaded else { return false }
        guard let bundled else { return true }
        guard let bundledVersion = bundled.version, let downloadedVersion = downloaded.version else { return true }
        return downloadedVersion >= bundledVersion
    }

    /// The day in a list's "Last modified" line, as the caption shows it:
    /// `24 Oct 2026` from `24 Oct 2026 21:50 UTC` (EasyList) and from
    /// `Thu, 26 Nov 2026 22:00:47 GMT` (Peter Lowe's) alike.
    static func displayDate(_ lastModified: String) -> String? {
        listDay(lastModified)?.text
    }

    /// The newest day among the lists' "Last modified" lines. A line without a
    /// date is ignored, so a caption never shows an old list's day because a
    /// newer, undated list happened to be first.
    static func newestLastModified(_ values: [String]) -> String? {
        values.compactMap { value in listDay(value).map { ($0.key, value) } }
            .max { $0.0 < $1.0 }?.1
    }

    /// One list date, parsed from either header shape.
    private struct ListDay {
        let year: Int
        let month: Int
        let day: Int
        let name: String

        /// Orders day by day: `20261024`.
        var key: Int { year * 10_000 + month * 100 + day }
        var text: String { "\(day) \(name) \(year)" }
    }

    private static let monthNames = [
        "jan", "feb", "mar", "apr", "may", "jun",
        "jul", "aug", "sep", "oct", "nov", "dec",
    ]

    /// The first `day month year` in a header line. The weekday and time
    /// around it are ignored.
    private static func listDay(_ lastModified: String) -> ListDay? {
        let parts = lastModified.split(whereSeparator: { $0 == " " || $0 == "," }).map(String.init)
        guard parts.count >= 3 else { return nil }
        for index in 0..<(parts.count - 2) {
            guard let day = Int(parts[index]), (1...31).contains(day),
                  let month = monthNames.firstIndex(of: parts[index + 1].lowercased()),
                  let year = Int(parts[index + 2]), (1000...9999).contains(year)
            else { continue }
            let name = parts[index + 1].lowercased().capitalized
            return ListDay(year: year, month: month + 1, day: day, name: name)
        }
        return nil
    }
}

/// Wraps the autoconsent bundle so it does nothing on the sites in `skip`.
/// The check uses the top page's host, which frames read from `ancestorOrigins`.
func consentScriptSource(bundle: String, skip: Set<String>) -> String {
    let sites = skip.sorted()
        .map { "\"" + $0.replacingOccurrences(of: "\\", with: "").replacingOccurrences(of: "\"", with: "") + "\"" }
        .joined(separator: ",")
    return """
    (function () {
      var skip = [\(sites)];
      var host = location.hostname;
      try {
        var a = location.ancestorOrigins;
        if (a && a.length) host = new URL(a[a.length - 1]).hostname;
      } catch (e) {}
      host = host.toLowerCase().replace(/^www\\./, '');
      if (skip.indexOf(host) !== -1) return;
    \(bundle)
    })();
    """
}

/// A short, stable name for a list without a version line: twelve hex digits
/// of an FNV-1a hash of its rules. Unlike `hashValue` it is the same on every
/// launch, so the identifier saved in the preferences still names the list, and
/// a list whose rules changed gets a new one.
func filterListHash(_ text: String) -> String {
    var hash: UInt64 = 0xcbf2_9ce4_8422_2325
    for byte in text.utf8 {
        hash ^= UInt64(byte)
        hash = hash &* 0x0000_0100_0000_01b3
    }
    return String(String(hash, radix: 16).suffix(12))
}

/// What one web view should have: which compiled rule lists (by identifier,
/// so a daily refresh counts as a change), and which sites the cookie banner
/// script skips (nil: no script at all).
struct BlockingConfiguration: Equatable {
    var ruleLists: [String]
    var consentSkip: Set<String>?
}

/// The app's content blocker: the switches, the parsed lists and their
/// compiled WebKit rule lists. Lists load and compile in the background at
/// app start; the rule lists compiled last time are used at once, so a page
/// opened in the first moments is still protected.
@MainActor
@Observable
final class ContentBlocker {
    static let shared = ContentBlocker()

    private(set) var settings = ContentBlockingSettings()
    /// False until the setup question was answered.
    private(set) var asked = true
    /// The ad list's own date, for the caption in Settings.
    private(set) var lastModified: String?

    @ObservationIgnored private var lists: [String: BlockList] = [:]
    /// One compiled rule list per filter list, by list id: a category can have
    /// several lists, and each is applied on its own.
    @ObservationIgnored private var ruleLists: [String: WKContentRuleList] = [:]
    /// The element-hiding rules compiled from the ad list, separate from the
    /// request rules so a failure in it never costs network blocking.
    @ObservationIgnored private var cosmeticRuleList: WKContentRuleList?
    @ObservationIgnored private var consentBundle: String?
    @ObservationIgnored private let preferences: PreferencesStoring
    @ObservationIgnored private var started = false
    @ObservationIgnored private var updating = false
    /// A list's text is on disk but its rules could not compile: the next
    /// daily check tries again even when the server sends no new copy (a 304).
    @ObservationIgnored private var needsCompile = false
    /// Counts started loads. Only the newest one publishes, so an older load
    /// that finishes late cannot replace newer rules or clean them up.
    @ObservationIgnored private var loadGeneration = 0
    @ObservationIgnored private var foregroundObserver: NSObjectProtocol?

    init(preferences: PreferencesStoring = AppServices.preferences) {
        self.preferences = preferences
    }

    func start() {
        guard !started else { return }
        started = true
        settings = loadSettings()
        asked = preferences.bool(Keys.asked, scope: .standard)
        consentBundle = Bundle.main.url(forResource: "autoconsent", withExtension: "js")
            .flatMap { try? String(contentsOf: $0, encoding: .utf8) }
        Task {
            // The lists compiled last time, at once: pages are protected from
            // the first moment, while the current texts are read and checked.
            await restoreCompiledLists()
            await loadLists()
            await updateIfDue()
        }
        // An app left open for days still updates: checked each time it comes
        // back, throttled by the same daily interval.
        foregroundObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self else { return }
                Task { await self.updateIfDue() }
            }
        }
    }

    /// Downloads what changed, at most once a day per list, and swaps in the
    /// new rules. The rules in use stay in place while the new ones compile.
    private func updateIfDue() async {
        guard !updating else { return }
        // Nothing to keep current while both list switches are off.
        guard settings.ads || settings.trackers else { return }
        let now = Date()
        var states = Self.stateStore().load()
        // Each list is decided alone: the one that failed is retried, the one
        // checked a minute ago waits for tomorrow.
        let due = FilterList.all.filter { FilterListUpdates.isDue(lastCheck: states[$0.id]?.checkedAt, now: now) }
        guard !due.isEmpty else { return }
        updating = true
        defer { updating = false }
        let result = await Self.download(due, states: states, now: now)
        states = result.states
        Self.stateStore().save(states)
        // An unchanged list still needs a load when an earlier compile of it
        // failed: the text is on disk, so only compiling was left.
        if result.changed || needsCompile { await loadLists() }
    }

    /// The compiled lists last used, looked up by the identifier saved after
    /// they compiled. Looking up is quick; compiling is what takes a while.
    private func restoreCompiledLists() async {
        guard ruleLists.isEmpty, let store = WKContentRuleListStore.default() else { return }
        var restored: [String: WKContentRuleList] = [:]
        for list in FilterList.all {
            var identifier = preferences.string(Keys.compiled(list.id), scope: .standard)
            if identifier == nil, Self.firstList(in: list.category)?.id == list.id {
                // Saved by a version that kept one identifier per category.
                identifier = preferences.string(Keys.legacyCompiled(list.category), scope: .standard)
            }
            guard let identifier, let ruleList = await store.lookUp(identifier) else { continue }
            restored[list.id] = ruleList
            preferences.setString(identifier, Keys.compiled(list.id), scope: .standard)
        }
        // `loadLists` may have finished first; its lists are newer.
        if ruleLists.isEmpty { ruleLists = restored }
        if cosmeticRuleList == nil,
           let identifier = preferences.string(Keys.compiledCosmetic, scope: .standard),
           let ruleList = await store.lookUp(identifier) {
            cosmeticRuleList = ruleList
        }
    }

    func update(_ settings: ContentBlockingSettings) {
        self.settings = settings
        saveSettings(settings)
    }

    /// The answer to the setup question: the three switches, saved at once.
    func answerSetup(_ settings: ContentBlockingSettings) {
        update(settings)
        preferences.setBool(true, Keys.asked, scope: .standard)
        asked = true
    }

    /// True when a resource the page loaded is on an active list. Used for the
    /// count on iOS, where WebKit doesn't report what it blocked.
    func blocks(_ url: URL, pageHost: String?) -> Bool {
        guard let host = url.host, ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { return false }
        return FilterList.all.contains { list in
            guard settings.isOn(list.category, host: pageHost) else { return false }
            return lists[list.id]?.blocks(requestHost: host, pageHost: pageHost) ?? false
        }
    }

    /// What a web view needs for a page on `host`; `original` turns blocking off.
    func configuration(host: String?, original: Bool) -> BlockingConfiguration {
        if original { return BlockingConfiguration(ruleLists: [], consentSkip: nil) }
        var wanted = Self.wantedLists(
            host: host,
            settings: settings,
            compiled: ruleLists.mapValues(\.identifier)
        )
        // WebKit applies these in every frame and builds the stylesheet itself.
        // The element rules follow the ads switch and the site's own off switch.
        if settings.cosmetic, settings.isOn(.ads, host: host), let cosmetic = cosmeticRuleList {
            wanted.append(cosmetic.identifier)
        }
        let skip = settings.isOn(.cookieBanners) && consentBundle != nil ? settings.cookieBannerSitesOff : nil
        return BlockingConfiguration(ruleLists: wanted, consentSkip: skip)
    }

    /// The compiled lists a page needs: every list whose category is on for
    /// the site, which can be more than one per category.
    static func wantedLists(
        host: String?,
        settings: ContentBlockingSettings,
        compiled: [String: String]
    ) -> [String] {
        FilterList.all
            .filter { settings.isOn($0.category, host: host) }
            .compactMap { compiled[$0.id] }
    }

    /// Puts a configuration on a web view's content controller. The caller
    /// adds its own scripts afterwards, because this clears them.
    func apply(_ configuration: BlockingConfiguration, to controller: WKUserContentController) {
        controller.removeAllContentRuleLists()
        for identifier in configuration.ruleLists {
            if let list = ruleList(identifier: identifier) { controller.add(list) }
        }
        controller.removeAllUserScripts()
        if let skip = configuration.consentSkip, let consentBundle {
            controller.addUserScript(WKUserScript(
                source: consentScriptSource(bundle: consentBundle, skip: skip),
                injectionTime: .atDocumentStart,
                forMainFrameOnly: false,
                in: .page
            ))
        }
    }

    /// A compiled list by its identifier: one of the filter lists, or the
    /// element-hiding list.
    private func ruleList(identifier: String) -> WKContentRuleList? {
        if let match = ruleLists.values.first(where: { $0.identifier == identifier }) { return match }
        return cosmeticRuleList?.identifier == identifier ? cosmeticRuleList : nil
    }

    // MARK: - Lists

    private func loadLists() async {
        loadGeneration += 1
        let generation = loadGeneration
        // Read and compile everything first and publish afterwards in one
        // step: a load that started earlier must not overwrite what a later
        // one already published, nor remove the newer compiled lists.
        var loaded = lists
        var compiled: [String: WKContentRuleList] = [:]
        var cosmeticFilters: CosmeticFilters?
        var compiledCosmetic: WKContentRuleList?
        var compileFailed = false
        for list in FilterList.all {
            let read = await Task.detached(priority: .utility, operation: { Self.readList(list) }).value
            guard let parsed = read.list else { continue }
            loaded[list.id] = parsed
            // The element rules come from the ad list only.
            if list.id == FilterList.easylist.id, let text = read.text {
                cosmeticFilters = await Task.detached(priority: .utility) {
                    CosmeticFilters.parse([text])
                }.value
            }
            // A list whose compile failed keeps the rules it had; the next
            // daily check compiles it again.
            guard let ruleList = await Self.ruleList(for: list, parsed) else {
                compileFailed = true
                continue
            }
            compiled[list.id] = ruleList
        }
        // Compiled after the request rules, so a rejected selector here can
        // only leave element hiding off. A failure keeps the previous rules.
        if let cosmeticFilters {
            if let ruleList = await Self.cosmeticRuleList(for: cosmeticFilters) {
                compiledCosmetic = ruleList
            } else if !cosmeticFilters.generic.isEmpty || !cosmeticFilters.byDomain.isEmpty {
                // There was something to compile, so the next check retries.
                compileFailed = true
            }
        }
        // A newer load started meanwhile: its results are the ones to publish.
        guard generation == loadGeneration else { return }
        lists = loaded
        for (id, ruleList) in compiled {
            ruleLists[id] = ruleList
            preferences.setString(ruleList.identifier, Keys.compiled(id), scope: .standard)
        }
        if let compiledCosmetic {
            cosmeticRuleList = compiledCosmetic
            preferences.setString(compiledCosmetic.identifier, Keys.compiledCosmetic, scope: .standard)
        }
        needsCompile = compileFailed
        lastModified = FilterListUpdates.newestLastModified(loaded.values.compactMap(\.lastModified))
        // Old versions go only once the new ones are in use, so a failed
        // compile leaves the previous rules active and on disk.
        var keeping = Set(ruleLists.values.compactMap(\.identifier))
        if let identifier = cosmeticRuleList?.identifier { keeping.insert(identifier) }
        guard generation == loadGeneration else { return }
        await Self.removeStaleRuleLists(keeping: keeping)
    }

    /// The list to use: the downloaded copy when it is accepted and at least as
    /// new as the bundled one, otherwise the copy in the app. A list with no
    /// bundled copy is simply absent until its first download arrives. The text
    /// comes back too, so the element rules of that same copy can be read.
    private nonisolated static func readList(_ list: FilterList) -> (list: BlockList?, text: String?) {
        let bundledText = list.assetName
            .flatMap { Bundle.main.url(forResource: $0, withExtension: "txt") }
            .flatMap { try? String(contentsOf: $0, encoding: .utf8) }
        let downloadedText = try? String(contentsOf: downloadedFile(list), encoding: .utf8)
        guard let text = chosenText(bundled: bundledText, downloaded: downloadedText) else { return (nil, nil) }
        return (BlockList.parse(text), text)
    }

    /// The text of the copy `FilterListUpdates.chooseList` picks, by the same
    /// rule: the download only when it parsed and both copies have a version
    /// and it is at least as new. A rejected download never supplies the text,
    /// so the element rules always come from the copy whose request rules are
    /// in use.
    nonisolated static func chosenText(bundled: String?, downloaded: String?) -> String? {
        let bundledList = bundled.map { BlockList.parse($0) }
        let downloadedList = downloaded.flatMap { FilterListUpdates.accept($0) }
        return FilterListUpdates.usesDownload(bundled: bundledList, downloaded: downloadedList) ? downloaded : bundled
    }

    /// Looks up the compiled list for this version, compiling it when needed.
    /// A list without a version line is named by a hash of its rules instead,
    /// so a changed list compiles again.
    private static func ruleList(for list: FilterList, _ parsed: BlockList) async -> WKContentRuleList? {
        guard let store = WKContentRuleListStore.default() else { return nil }
        let identifier = "zsync-\(list.id)-" + (parsed.version ?? filterListHash(parsed.contentRuleListJSON()))
        if let existing = await store.lookUp(identifier) {
            return existing
        }
        let json = await Task.detached(priority: .utility) { parsed.contentRuleListJSON() }.value
        return await store.compile(identifier, json)
    }

    /// Compiles the element rules as their own list, named by a hash of their
    /// JSON so a changed list compiles again. If WebKit rejects a selector, the
    /// chunk the error names is dropped and one more compile is tried; if that
    /// fails too, element hiding stays off and request blocking is untouched.
    private static func cosmeticRuleList(for filters: CosmeticFilters) async -> WKContentRuleList? {
        guard let store = WKContentRuleListStore.default() else { return nil }
        let json = await Task.detached(priority: .utility) { filters.contentRuleListJSON() }.value
        guard json != "[]" else { return nil }
        return await compiledCosmetic(json, store: store)
    }

    private static func compiledCosmetic(
        _ json: String,
        store: WKContentRuleListStore,
        retries: Int = 5
    ) async -> WKContentRuleList? {
        let identifier = "zsync-cosmetic-" + filterListHash(json)
        if let existing = await store.lookUp(identifier) { return existing }
        let (list, error) = await store.compileResult(identifier, json)
        if let list { return list }
        // Each retry drops only the selector the error names, so a list with a
        // handful of bad selectors still compiles; the budget keeps a list the
        // error reports badly from costing unlimited compiles.
        guard retries > 0,
              let error,
              let reduced = droppingNamedSelectors(from: json, error: error),
              reduced != json else { return nil }
        return await compiledCosmetic(reduced, store: store, retries: retries - 1)
    }

    /// `json` without the selectors the compile error names. A rule carries up
    /// to 250 selectors in one string, so one bad selector used to cost its
    /// whole chunk; the rule is split and only the named selectors are dropped.
    private nonisolated static func droppingNamedSelectors(from json: String, error: Error) -> String? {
        let message = error.localizedDescription
        guard let data = json.data(using: .utf8),
              let rules = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else { return nil }
        var changed = false
        let reduced: [[String: Any]] = rules.compactMap { rule in
            guard let action = rule["action"] as? [String: Any],
                  let selectorText = action["selector"] as? String else { return rule }
            // Selectors are joined with ",\n", which no one-line selector can
            // contain, so splitting cannot break a selector apart.
            let selectors = selectorText.components(separatedBy: ",\n")
            let kept = selectors.filter { !message.contains($0) }
            guard kept.count < selectors.count else { return rule }
            changed = true
            guard !kept.isEmpty else { return nil }
            var updatedAction = action
            updatedAction["selector"] = kept.joined(separator: ",\n")
            var updatedRule = rule
            updatedRule["action"] = updatedAction
            return updatedRule
        }
        guard changed, !reduced.isEmpty,
              let data = try? JSONSerialization.data(withJSONObject: reduced),
              let text = String(data: data, encoding: .utf8) else { return nil }
        return text
    }

    private static func firstList(in category: BlockCategory) -> FilterList? {
        FilterList.all.first { $0.category == category }
    }

    /// Removes compiled versions of our lists that are no longer in use, so
    /// the store doesn't grow. Identifiers of a list still in use stay.
    private nonisolated static func removeStaleRuleLists(keeping active: Set<String>) async {
        guard let store = WKContentRuleListStore.default() else { return }
        let prefixes = FilterList.all.map { "zsync-\($0.id)-" } + ["zsync-cosmetic-"]
        for identifier in await store.availableIdentifiers()
        where prefixes.contains(where: identifier.hasPrefix) && !active.contains(identifier) {
            await store.remove(identifier)
        }
    }

    /// One conditional request per due list. A good download replaces that
    /// list's own file only, so one list that fails doesn't touch the others.
    /// `checkedAt` moves only when a server answered, so a failure is retried.
    private nonisolated static func download(
        _ lists: [FilterList], states: [String: FilterListState], now: Date
    ) async -> (states: [String: FilterListState], changed: Bool) {
        var states = states
        var changed = false
        for list in lists {
            let file = downloadedFile(list)
            // Validators only count while the file they describe is there.
            let state = states[list.id] ?? FilterListState()
            let validators = FileManager.default.fileExists(atPath: file.path) ? state.validators : .none
            switch await fetch(list.url, validators: validators) {
            case .notModified:
                states[list.id] = FilterListState(etag: state.etag, lastModified: state.lastModified, checkedAt: now)
            case let .downloaded(text, validators):
                guard FilterListUpdates.accept(text) != nil, replaceFile(file, with: text) else { continue }
                states[list.id] = FilterListState(
                    etag: validators.etag, lastModified: validators.lastModified, checkedAt: now
                )
                changed = true
            case .failed:
                continue
            }
        }
        return (states, changed)
    }

    /// One list's answer, decided by `outcome`: a 304 costs no body.
    private nonisolated static func fetch(_ url: URL, validators: FilterListValidators) async -> FilterListDownload {
        var request = URLRequest(url: url, timeoutInterval: 30)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        for (field, value) in validators.requestHeaders {
            request.setValue(value, forHTTPHeaderField: field)
        }
        guard let (bytes, response) = try? await URLSession.shared.bytes(for: request),
              let http = response as? HTTPURLResponse else { return .failed }
        let text = http.statusCode == 200 && response.expectedContentLength <= Int64(FilterListUpdates.maxBytes)
            ? await read(bytes, expected: response.expectedContentLength)
            : nil
        return FilterListUpdates.outcome(
            status: http.statusCode,
            text: text,
            etag: http.value(forHTTPHeaderField: "ETag"),
            lastModified: http.value(forHTTPHeaderField: "Last-Modified")
        )
    }

    /// The body as text, or nil on any failure. Reading stops at the size
    /// limit, so a broken server can't fill memory.
    private nonisolated static func read(_ bytes: URLSession.AsyncBytes, expected: Int64) async -> String? {
        var data = Data()
        data.reserveCapacity(max(0, Int(min(expected, Int64(FilterListUpdates.maxBytes)))))
        do {
            for try await byte in bytes {
                data.append(byte)
                if data.count > FilterListUpdates.maxBytes {
                    bytes.task.cancel()
                    return nil
                }
            }
        } catch {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    /// Writes the new text next to the list and renames it over the old copy,
    /// so a failed or partial write leaves the list that is in use untouched.
    nonisolated static func replaceFile(_ file: URL, with text: String) -> Bool {
        let folder = file.deletingLastPathComponent()
        let partial = folder.appendingPathComponent(file.lastPathComponent + ".part")
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try text.write(to: partial, atomically: true, encoding: .utf8)
        } catch {
            try? FileManager.default.removeItem(at: partial)
            return false
        }
        // `rename(2)` replaces the old file in one step: the list in use is
        // never deleted first, so a failure leaves the last good copy and the
        // next check retries the update.
        guard rename(partial.path, file.path) == 0 else {
            try? FileManager.default.removeItem(at: partial)
            return false
        }
        return true
    }

    private nonisolated static func downloadedFolder() -> URL {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return support.appendingPathComponent("content-blocking", isDirectory: true)
    }

    private nonisolated static func downloadedFile(_ list: FilterList) -> URL {
        downloadedFolder().appendingPathComponent(list.fileName)
    }

    private nonisolated static func stateStore() -> FilterListStateStore {
        FilterListStateStore(file: downloadedFolder().appendingPathComponent("updates.json"))
    }

    // MARK: - Settings storage

    private enum Keys {
        static let asked = "content_blocking_setup_asked"
        /// The compiled list in use, one identifier per list, so the next
        /// launch can protect the first page without compiling again.
        static func compiled(_ id: String) -> String { "content_blocking_compiled_list_\(id)" }
        /// Where a version before per-list keys saved it: one per category.
        static func legacyCompiled(_ category: BlockCategory) -> String { "content_blocking_compiled_\(category.rawValue)" }
        static func on(_ category: BlockCategory) -> String { "content_blocking_\(category.rawValue)" }
        static func sites(_ category: BlockCategory) -> String { "content_blocking_off_for_sites_\(category.rawValue)" }
        static let cosmetic = "content_blocking_cosmetic"
        static let compiledCosmetic = "content_blocking_compiled_cosmetic"
    }

    private func loadSettings() -> ContentBlockingSettings {
        var loaded = ContentBlockingSettings()
        loaded.cosmetic = preferences.hasObject(Keys.cosmetic, scope: .standard)
            ? preferences.bool(Keys.cosmetic, scope: .standard)
            : true
        for category in BlockCategory.allCases {
            let key = Keys.on(category)
            let on = preferences.hasObject(key, scope: .standard) ? preferences.bool(key, scope: .standard) : true
            loaded = loaded.with(category, on: on)
            let sites = preferences.string(Keys.sites(category), scope: .standard)?
                .split(separator: "\n").map(String.init) ?? []
            loaded.offForSites[category] = Set(sites)
        }
        return loaded
    }

    private func saveSettings(_ settings: ContentBlockingSettings) {
        preferences.setBool(settings.cosmetic, Keys.cosmetic, scope: .standard)
        for category in BlockCategory.allCases {
            preferences.setBool(settings.isOn(category), Keys.on(category), scope: .standard)
            let sites = (settings.offForSites[category] ?? []).sorted().joined(separator: "\n")
            preferences.setString(sites, Keys.sites(category), scope: .standard)
        }
    }
}

/// Completion-handler calls wrapped for async use; errors only mean "no list".
private extension WKContentRuleListStore {
    func lookUp(_ identifier: String) async -> WKContentRuleList? {
        await withCheckedContinuation { continuation in
            lookUpContentRuleList(forIdentifier: identifier) { list, _ in continuation.resume(returning: list) }
        }
    }

    func compile(_ identifier: String, _ json: String) async -> WKContentRuleList? {
        await compileResult(identifier, json).0
    }

    func compileResult(_ identifier: String, _ json: String) async -> (WKContentRuleList?, Error?) {
        await withCheckedContinuation { (continuation: CheckedContinuation<(WKContentRuleList?, Error?), Never>) in
            compileContentRuleList(forIdentifier: identifier, encodedContentRuleList: json) { list, error in
                if let error { NSLog("Content rule list %@ failed to compile: %@", identifier, error.localizedDescription) }
                continuation.resume(returning: (list, error))
            }
        }
    }

    func remove(_ identifier: String) async {
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            removeContentRuleList(forIdentifier: identifier) { _ in continuation.resume() }
        }
    }

    func availableIdentifiers() async -> [String] {
        await withCheckedContinuation { continuation in
            getAvailableContentRuleListIdentifiers { continuation.resume(returning: $0 ?? []) }
        }
    }
}
