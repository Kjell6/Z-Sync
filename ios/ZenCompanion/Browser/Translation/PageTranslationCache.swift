import Foundation

/// The cache's clock: a monotonic time that keeps counting while the phone
/// sleeps. `ProcessInfo.systemUptime` stops at the screen locking, which would
/// let a site's answers outlive their ten minutes, and it is a required-reason
/// API this app has no reason to call.
private enum TranslationCacheClock {
    /// The instant the cache counts from, taken once.
    static let origin = ContinuousClock.now

    /// Seconds since [origin], the unit the cache's lifetime is given in.
    static func now() -> TimeInterval {
        let elapsed = ContinuousClock.now - origin
        return TimeInterval(elapsed.components.seconds)
            + TimeInterval(elapsed.components.attoseconds) / 1e18
    }
}

/// The translations a site already has, shared by every tab of the browser.
///
/// Firefox keeps one of these per site instead of a page's own memo, and so
/// does this browser: Back, a reload and the next page of the same site get
/// their navigation, menus and footers without asking the engine again, since
/// the same words keep their translation while the site is in use. A site that
/// has not been used for ten minutes starts over, and the cache as a whole
/// never holds more than 5000 entries: the least recently used go first.
@MainActor
final class PageTranslationCache {
    /// The cache every tab reads and writes.
    static let shared = PageTranslationCache()

    /// The most entries kept altogether.
    static let limit = 5000
    /// How long a site's entries stay after the site was last used.
    static let lifetime: TimeInterval = 10 * 60

    /// One answer, named the way the page asks for it. The site is the page's
    /// host, lowercased; the languages are the pair of the run that made it.
    private struct Key: Hashable {
        let site: String
        let source: String
        let target: String
        let text: String

        /// A key, or nil for anything that cannot be cached: no site to keep
        /// it for, no text, or a pair of languages that is not named.
        init?(text: String, site: String?, source: String, target: String) {
            let host = site?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
            let source = source.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let target = target.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            guard !host.isEmpty, !text.isEmpty, !source.isEmpty, !target.isEmpty else { return nil }
            self.site = host
            self.source = source
            self.target = target
            self.text = text
        }
    }

    /// One entry in the order of use: the newest at one end, the oldest at the
    /// other, so the entry that goes next is always in hand.
    private final class Entry {
        let key: Key
        var text: String
        /// The entry used after this one, and the one used before it. `newer`
        /// is weak: the dictionary already keeps every entry, and two strong
        /// links between neighbours would make each pair keep itself alive
        /// after both left the cache.
        weak var newer: Entry?
        var older: Entry?

        init(key: Key, text: String) {
            self.key = key
            self.text = text
        }
    }

    private let limit: Int
    private let lifetime: TimeInterval
    /// The clock the expiry reads, in seconds that only move forward and keep
    /// counting while the phone is asleep, so a phone whose date changes does
    /// not make every answer expire at once or live forever. A test hands its
    /// own in.
    private let now: () -> TimeInterval

    private var entries: [Key: Entry] = [:]
    private var newest: Entry?
    private var oldest: Entry?
    /// When each site was last used: its entries go ten minutes after that.
    private var siteUsed: [String: TimeInterval] = [:]
    /// How many entries each site has, so the last one going can drop the
    /// site's time with it instead of keeping every host ever used.
    private var entriesPerSite: [String: Int] = [:]

    init(
        limit: Int = PageTranslationCache.limit,
        lifetime: TimeInterval = PageTranslationCache.lifetime,
        now: @escaping () -> TimeInterval = TranslationCacheClock.now
    ) {
        self.limit = limit
        self.lifetime = lifetime
        self.now = now
    }

    /// How many answers the cache holds, across every site.
    var count: Int { entries.count }

    /// How many sites the cache still keeps a last-use time for. A site whose
    /// entries all went is not one of them.
    var siteCount: Int { siteUsed.count }

    /// The translation of [text] on [site] for this pair, when one is still
    /// good. Reading it counts as using the site and the entry.
    func translation(for text: String, site: String?, source: String, target: String) -> String? {
        guard let key = Key(text: text, site: site, source: source, target: target) else { return nil }
        expireIfStale(site: key.site)
        guard let entry = entries[key] else { return nil }
        touch(entry)
        siteUsed[key.site] = now()
        return entry.text
    }

    /// Keeps one answer. An empty one is no answer at all and is not stored:
    /// the page keeps its own words for it, and a later run may do better.
    func store(_ translation: String, for text: String, site: String?, source: String, target: String) {
        guard !translation.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let key = Key(text: text, site: site, source: source, target: target) else { return }
        expireIfStale(site: key.site)
        if let entry = entries[key] {
            entry.text = translation
            touch(entry)
        } else {
            let entry = Entry(key: key, text: translation)
            entries[key] = entry
            entriesPerSite[key.site, default: 0] += 1
            pushNewest(entry)
        }
        siteUsed[key.site] = now()
        // The least recently used go first, so one long page cannot push every
        // other site out of the way for good.
        while entries.count > limit, let stale = oldest {
            remove(stale)
        }
    }

    /// Forgets everything, for a test that asks for a clean cache.
    func removeAll() {
        entries.removeAll()
        siteUsed.removeAll()
        entriesPerSite.removeAll()
        newest = nil
        oldest = nil
    }

    /// A site nobody has used for ten minutes starts over: a page reopened the
    /// next day is worth translating again, and its words may read differently.
    private func expireIfStale(site: String) {
        guard let used = siteUsed[site], now() - used > lifetime else { return }
        for key in entries.keys.filter({ $0.site == site }) {
            guard let entry = entries[key] else { continue }
            remove(entry)
        }
    }

    private func touch(_ entry: Entry) {
        guard newest !== entry else { return }
        unlink(entry)
        pushNewest(entry)
    }

    private func pushNewest(_ entry: Entry) {
        entry.older = newest
        newest?.newer = entry
        newest = entry
        if oldest == nil { oldest = entry }
    }

    private func remove(_ entry: Entry) {
        unlink(entry)
        entries[entry.key] = nil
        // The host's last entry takes its last-use time with it: the cache
        // must not keep a name for every site it ever saw.
        let site = entry.key.site
        let left = (entriesPerSite[site] ?? 1) - 1
        if left <= 0 {
            entriesPerSite[site] = nil
            siteUsed[site] = nil
        } else {
            entriesPerSite[site] = left
        }
    }

    private func unlink(_ entry: Entry) {
        entry.older?.newer = entry.newer
        entry.newer?.older = entry.older
        if newest === entry { newest = entry.older }
        if oldest === entry { oldest = entry.newer }
        entry.older = nil
        entry.newer = nil
    }
}
