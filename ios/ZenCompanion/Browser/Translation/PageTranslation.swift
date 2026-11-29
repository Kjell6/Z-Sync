// Adapted from Leo9481's Z-Sync fork (MIT).
import Foundation
import NaturalLanguage

/// Where a unit sits relative to the reader's viewport: the order the page is
/// translated in. A second post of one id moves it to the lane it names.
enum PageTextLane: String, Sendable {
    /// On screen: the reader is looking at it.
    case visible
    /// Close to the viewport, so a scroll finds it translated.
    case near
    /// The rest of the page, translated while the reader reads.
    case far
}

/// One piece of page text and the id the page script knows it by.
struct PageTextUnit: Equatable, Sendable {
    let id: Int
    let text: String
    /// The lane the script put it in: the order native works in.
    let lane: PageTextLane
    /// The page script's own seq for the message that carried this text, 0 when
    /// it did not say. It orders text against a snapshot's read, not against
    /// when the message reached the app.
    let seq: Int

    /// In the reader's viewport, so it is translated first. True only for the
    /// visible lane.
    var visible: Bool { lane == .visible }

    init(id: Int, text: String, lane: PageTextLane, seq: Int = 0) {
        self.id = id
        self.text = text
        self.lane = lane
        self.seq = seq
    }

    /// Older callers and answers say only whether the unit was on screen; the
    /// rest of the page counts as near then.
    init(id: Int, text: String, visible: Bool = true, seq: Int = 0) {
        self.init(id: id, text: text, lane: visible ? .visible : .near, seq: seq)
    }
}

/// A translation for one unit and the text it was made from. The page script
/// skips a result whose `source` no longer matches the text it holds, so a
/// translation of words the page has since changed never lands there.
struct PageTextResult: Equatable, Sendable {
    let id: Int
    /// The target text to write into the page.
    let text: String
    /// The unit's text the translation was made from.
    let source: String
}

/// A `drop` message: the ids the page withdrew, and the script's seq for the
/// message that carried them (0 when an older script did not say). The seq
/// orders the drop against a snapshot's read, not against when it reached the
/// app.
struct PageTextDrop: Equatable, Sendable {
    let ids: [Int]
    let seq: Int

    init(ids: [Int], seq: Int = 0) {
        self.ids = ids
        self.seq = seq
    }
}

/// What the page script answers when translation starts: the text near the
/// viewport, visible units first, and a sample to recognise the language from.
struct PageTextSnapshot: Equatable, Sendable {
    let language: String?
    let sample: String
    let units: [PageTextUnit]
    /// Units the script held back for the near zone.
    let deferred: Int
    /// The script's seq when it began the read: a message built after that has
    /// a higher one, so the page's own order decides which text is newer.
    let seq: Int

    init(
        language: String?,
        sample: String,
        units: [PageTextUnit],
        deferred: Int = 0,
        seq: Int = 0
    ) {
        self.language = language
        self.sample = sample
        self.units = units
        self.deferred = deferred
        self.seq = seq
    }
}

/// The page text still to translate for one job, in the order it should go:
/// what the reader sees first, then what lies near the viewport, then the rest
/// of the page.
///
/// Units are known by id. A unit the page posted again (new text, or a move
/// between lanes) is taken out and added at the end of its new lane, so the
/// newest text is what the engine gets and the lane is where it goes next.
/// Each lane is a map keyed by id plus a log of the order ids were queued in,
/// and a second map says which lane an id sits in, so a replacement or a drop
/// never scans the other lanes: merging a fresh snapshot stays linear however
/// many units the page replaced.
struct PageTranslationQueue: Equatable {
    /// One lane: its units by id, and the order they were queued in. A slot
    /// whose token no longer matches the id's current entry was replaced, so
    /// the dequeue skips it instead of handing the unit out twice.
    private struct Lane: Equatable {
        private(set) var units: [Int: PageTextUnit] = [:]
        private var tokens: [Int: Int] = [:]
        private var order: [Slot] = []
        /// Where the part of `order` the dequeue already walked starts.
        private var head = 0
        /// Slots whose unit was replaced or dropped before the dequeue reached
        /// them: they are dead weight until `compact` drops them.
        private var stale = 0
        private var nextToken = 0

        private struct Slot: Equatable {
            let id: Int
            let token: Int
        }

        var isEmpty: Bool { units.isEmpty }
        var count: Int { units.count }
        /// How long the order log still is, taken slots included: the tests use
        /// it to see that a lane that never drains stays bounded.
        var slotCount: Int { order.count - head }

        mutating func append(_ unit: PageTextUnit) {
            nextToken += 1
            units[unit.id] = unit
            tokens[unit.id] = nextToken
            order.append(Slot(id: unit.id, token: nextToken))
            // A page that keeps replacing one queued unit appends a slot each
            // time the lane does not drain: keep the replaced ones from piling
            // up behind the live ones.
            compact()
        }

        mutating func remove(_ id: Int) {
            // Replaced or dropped before the dequeue reached its slot: the
            // slot stays in the log, but it is stale from now on.
            if units.removeValue(forKey: id) != nil { stale += 1 }
            tokens.removeValue(forKey: id)
        }

        /// Drops the dead slots from the log once there are enough of them to be
        /// worth the copy: more than 64, and more than half of it. A lane that
        /// drains compacts on its taken part; one that never drains, because the
        /// page keeps replacing the same queued unit, has no taken part at all,
        /// so its replaced slots are what is counted.
        private mutating func compact() {
            if stale > 64, stale > order.count / 2 {
                // The live slots stay in their own order; everything else is a
                // replaced slot or one already handed out.
                order = order.filter { $0.token == tokens[$0.id] }
                stale = 0
                // Everything left is live and still waiting.
                head = 0
                return
            }
            guard head > 64, head > order.count / 2 else { return }
            order.removeFirst(head)
            head = 0
        }

        /// Takes up to `limit` units in the order they were queued.
        mutating func take(_ limit: Int, into taken: inout [PageTextUnit]) {
            while taken.count < limit, head < order.count {
                let slot = order[head]
                head += 1
                // A replaced unit left its old place behind: the token says so.
                guard tokens[slot.id] == slot.token, let unit = units[slot.id] else {
                    // That slot was counted as stale when its unit was replaced
                    // or dropped; the dequeue just walked past it.
                    if stale > 0 { stale -= 1 }
                    continue
                }
                units.removeValue(forKey: slot.id)
                tokens.removeValue(forKey: slot.id)
                taken.append(unit)
            }
            // Once the taken part is worth the move, so a drain pays for a copy
            // only every so often.
            compact()
        }
    }

    private var visible = Lane()
    private var near = Lane()
    private var far = Lane()
    /// The ids in any lane, so a bulk enqueue does not scan the lanes.
    private var ids: Set<Int> = []
    /// Which lane each queued id is in, so a replacement or a drop touches one.
    private var lanes: [Int: PageTextLane] = [:]
    /// The page script's seq of the message that queued each id, so a snapshot
    /// can tell text posted before its read from text posted after it.
    private var seqs: [Int: Int] = [:]

    init() {}

    /// Something the reader can see is waiting: it is the next thing to go.
    var hasVisible: Bool { !visible.isEmpty }
    /// Something close to the viewport is waiting, after the visible lane.
    var hasNear: Bool { !near.isEmpty }
    /// The rest of the page is waiting, after the near lane.
    var hasFar: Bool { !far.isEmpty }
    var isEmpty: Bool { ids.isEmpty }
    var count: Int { ids.count }
    /// The slots the lanes' order logs still hold, handed-out and replaced ones
    /// included. The tests watch it to see that a lane that never drains stays
    /// bounded.
    var slotCount: Int { visible.slotCount + near.slotCount + far.slotCount }

    /// Adds units at the end of their lane. Past the page limit the newest far
    /// units are left out first, then the newest near ones; a unit that was
    /// already queued stays, with new text and its new lane. `seq` is the page
    /// script's seq of the message that carried them; nil keeps each unit's own.
    mutating func enqueue(_ units: [PageTextUnit], seq: Int? = nil) {
        // Lane by lane, so at the limit the visible lane keeps its place and
        // the near lane is filled before the far one.
        for lane in [PageTextLane.visible, .near, .far] {
            for unit in units where unit.lane == lane {
                let queued = ids.contains(unit.id)
                if queued { takeOut(unit.id) }
                guard queued || lane == .visible || ids.count < PageTranslationMessage.maxSnapshotUnits else {
                    continue
                }
                append(unit)
                ids.insert(unit.id)
                lanes[unit.id] = lane
                seqs[unit.id] = seq ?? unit.seq
            }
        }
    }

    /// Adds a snapshot's units. One already queued from a message the script
    /// built before it read the page is replaced by the snapshot's text: the
    /// snapshot's seq is higher. One queued from a message built after the read
    /// holds newer text and stays, whatever order the two arrived in.
    ///
    /// The read saw the whole page, so a queued unit it left out is no longer
    /// near: the script held it back (or the page dropped it), and it must not
    /// run as visible ahead of the text the read did report. Entries posted
    /// after the read keep their place.
    mutating func mergeSnapshot(_ units: [PageTextUnit], seq: Int) {
        if seq > 0 {
            let read = Set(units.map(\.id))
            let movedOut = ids.filter { id in
                !read.contains(id) && (seqs[id] ?? 0) < seq
            }
            for id in movedOut { takeOut(id) }
        }
        enqueue(units.filter { unit in
            guard let queued = seqs[unit.id] else { return true }
            return queued < seq
        }, seq: seq)
    }

    /// Whether a drop with `seq` applies to `id`: true while the id is not
    /// queued at all, or when the message was built after the text that queued
    /// it. A stale drop leaves the newer text alone.
    func dropApplies(id: Int, seq: Int) -> Bool {
        guard let queued = seqs[id] else { return true }
        return seq == 0 || seq > queued
    }

    /// Units the script says left the near zone before the engine got to them.
    /// `seq` is the page's own order of that message: a drop built before a
    /// later post of the same id must not take that newer text out of the
    /// queue. A drop without a seq keeps the older rule and removes the id.
    mutating func drop(ids dropping: [Int], seq: Int = 0) {
        guard !dropping.isEmpty else { return }
        for id in dropping where dropApplies(id: id, seq: seq) {
            takeOut(id)
        }
    }

    /// Up to `limit` units, all from the most urgent lane that has any left:
    /// what the reader sees is never sent to the engine with text further
    /// down the page, so a failure on that text cannot hold back the text on
    /// screen. A page with nothing visible left moves on to the near lane,
    /// then to the rest of the page.
    mutating func next(limit: Int) -> [PageTextUnit] {
        guard limit > 0 else { return [] }
        var taken: [PageTextUnit] = []
        taken.reserveCapacity(limit)
        if hasVisible {
            visible.take(limit, into: &taken)
        } else if hasNear {
            near.take(limit, into: &taken)
        } else {
            far.take(limit, into: &taken)
        }
        for unit in taken { forget(unit.id) }
        return taken
    }

    func contains(_ id: Int) -> Bool {
        ids.contains(id)
    }

    private mutating func append(_ unit: PageTextUnit) {
        switch unit.lane {
        case .visible: visible.append(unit)
        case .near: near.append(unit)
        case .far: far.append(unit)
        }
    }

    private mutating func takeOut(_ id: Int) {
        guard let lane = lanes[id] else { return }
        switch lane {
        case .visible: visible.remove(id)
        case .near: near.remove(id)
        case .far: far.remove(id)
        }
        forget(id)
    }

    /// The id is no longer queued, wherever it was taken from.
    private mutating func forget(_ id: Int) {
        ids.remove(id)
        lanes.removeValue(forKey: id)
        seqs.removeValue(forKey: id)
    }
}

/// Where the page on screen stands with translation.
enum PageTranslationState: Equatable {
    case idle
    case preparing
    case translating
    case translated
    case failed(PageTranslationFailure)
}

/// Why a page stayed in its own language.
enum PageTranslationFailure: Equatable {
    case sameLanguage
    case unknownLanguage
    case unsupportedPair
    case engine
}

/// The texts of a page, translated by something. Apple's on-device session in
/// the app, a fake in the tests.
protocol PageTextTranslating: AnyObject {
    /// Translates `texts` and hands each finished group back while the rest is
    /// still going, with the index of the text it belongs to. An empty string
    /// means the engine had no answer for that text. A group that cannot be
    /// written to the page throws, so the job knows the page never got it.
    func translate(
        _ texts: [String],
        each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
    ) async throws
}

/// Whether Apple can translate a pair of languages at all, and whether the
/// languages are already on the phone. Asked before a session is opened.
enum PageTranslationAvailabilityStatus: Equatable, Sendable {
    case installed
    /// Apple can do it, but the languages still have to be downloaded.
    case supported
    case unsupported
}

/// Apple's answer, behind a closure so the tests can say theirs.
typealias PageTranslationAvailability = (Locale.Language, Locale.Language) async -> PageTranslationAvailabilityStatus

/// The page side: the shared script, in a world of its own. A real web view in
/// the app, a fake in the tests.
@MainActor
protocol PageTranslationScripting: AnyObject {
    func start() async throws -> PageTextSnapshot
    /// Writes the results into the page and answers how many of them the page
    /// acknowledged writing. The script skips a result whose source the page
    /// changed meanwhile, so a page that took none of them answers 0.
    func apply(_ results: [PageTextResult]) async throws -> Int
    /// Asks the page for the rest of it, at the lowest priority, once the text
    /// around the viewport is done. Answers how many units it posted.
    func fill() async throws
    func restore() async throws
}

/// The engine refused this language or this pair of languages.
struct PageTranslationUnsupportedPair: Error {}

/// The reader dismissed Apple's language download: not a failure, the download
/// may even go on in the background.
struct PageTranslationCancelled: Error {}

/// A script or a page that cannot answer.
enum PageTranslationScriptError: Error {
    case noPage
    case missingScript
    case badAnswer
}

/// Asks the session host for Apple's translation session, for one job.
struct PageTranslationRequest: Equatable {
    let id: UUID
    /// BCP-47 of the page's language.
    let source: String
    /// Language code of the reader's language.
    let target: String
}

/// The language a page is translated into: the one chosen in Settings, or the
/// phone's own language while the setting is empty.
struct PageTranslationTarget: Equatable, Sendable {
    /// Language and script, as a session is opened with it: "de" or "zh-Hant".
    /// Apple reads a bare "zh" as Simplified Chinese, so the script is kept
    /// rather than reduced to the language alone.
    let languageCode: String

    /// The bare language, "zh".
    var code: String { PageLanguage.baseCode(of: languageCode) ?? languageCode }

    /// "Hant", for a language that writes in more than one script.
    var script: String? { PageLanguage.scriptCode(of: languageCode) }

    init(languageCode: String) {
        self.languageCode = PageLanguage.translationTarget(of: languageCode) ?? languageCode.lowercased()
    }

    static var device: PageTranslationTarget {
        let raw = Locale.preferredLanguages.first
            ?? Locale.current.language.languageCode?.identifier
            ?? "en"
        return PageTranslationTarget(languageCode: raw)
    }

    /// The setting's language, the phone's own when it was left on "Phone
    /// language" (the empty string).
    @MainActor
    static func current(_ preferences: PreferencesStoring) -> PageTranslationTarget {
        let stored = preferences.string(PreferenceKeys.translationTargetLanguage, scope: .standard) ?? ""
        if PageLanguage.baseCode(of: stored) != nil {
            return PageTranslationTarget(languageCode: stored)
        }
        return .device
    }
}

/// The language recognised for a page, kept both as the bare code that is
/// compared and as the identifier a translation session is opened with.
struct PageLanguage: Equatable, Sendable {
    let code: String
    /// "Hant", when the language writes in more than one script.
    let script: String?
    let identifier: String

    /// "de-AT" and "de" are the same language to a reader.
    static func baseCode(of identifier: String) -> String? {
        let trimmed = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        return Locale.Language(identifier: trimmed).languageCode?.identifier.lowercased()
    }

    /// "zh-Hant" and "zh-hant" both give "Hant"; nil when the identifier names
    /// no script. Only the script subtag, the one right after the language,
    /// counts: in "zh-TW-u-nu-latn", "latn" is the extension's numbering
    /// system, not the page's script. (Reading it there would also bypass the
    /// Chinese region fallback.)
    static func scriptCode(of identifier: String) -> String? {
        let subtags = identifier.split(whereSeparator: { $0 == "-" || $0 == "_" })
        guard subtags.count > 1 else { return nil }
        let subtag = subtags[1]
        // A script is four letters; a region is two, a singleton extension is
        // one, and a variant is not letters at all.
        guard subtag.count == 4, subtag.allSatisfy(\.isLetter) else { return nil }
        let lowercased = subtag.lowercased()
        return lowercased.prefix(1).uppercased() + lowercased.dropFirst()
    }

    /// The script an identifier names, resolving a Chinese region: "zh-TW",
    /// "zh-HK" and "zh-MO" write Traditional, the other regions Simplified.
    /// Only Chinese is resolved from the region; every other language writes
    /// in one script, which says nothing about what to translate into.
    static func resolvedScript(of identifier: String) -> String? {
        if let script = scriptCode(of: identifier) { return script }
        guard baseCode(of: identifier) == "zh" else { return nil }
        return Locale.Language(identifier: identifier).script?.identifier ?? "Hans"
    }

    /// Language plus script, the identifier a translation target keeps:
    /// "de-AT" → "de", "zh-Hant" → "zh-Hant". A bare "zh" is what Apple
    /// translates as Simplified, so that is said here; a region resolves to
    /// the script it is written in, "zh-TW" → "zh-Hant".
    static func translationTarget(of identifier: String) -> String? {
        guard let code = baseCode(of: identifier) else { return nil }
        if let script = resolvedScript(of: identifier) { return "\(code)-\(script)" }
        return code
    }

    /// The page and the target in the same language: same language, and same
    /// script when both name one. A page in Traditional Chinese is translated
    /// into Simplified rather than taken for its own language already.
    static func isSame(_ language: PageLanguage, as target: PageTranslationTarget) -> Bool {
        guard language.code == target.code else { return false }
        guard let pageScript = language.script, let targetScript = target.script else { return true }
        return pageScript.caseInsensitiveCompare(targetScript) == .orderedSame
    }

    /// The page's own text decides; the document's `lang` attribute only when
    /// the text says nothing.
    static func detect(sample: String, declared: String?) -> PageLanguage? {
        let text = String(sample.prefix(6000))
        if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let recognizer = NLLanguageRecognizer()
            recognizer.processString(text)
            if let language = recognizer.dominantLanguage,
               let code = baseCode(of: language.rawValue) {
                return PageLanguage(
                    code: code,
                    script: resolvedScript(of: language.rawValue),
                    identifier: language.rawValue
                )
            }
        }
        if let declared, let code = baseCode(of: declared) {
            return PageLanguage(
                code: code,
                script: resolvedScript(of: declared),
                identifier: declared
            )
        }
        return nil
    }

    /// "German", or "Chinese, Traditional" for a language whose script the
    /// reader chose.
    static func displayName(for identifier: String) -> String {
        let trimmed = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        if scriptCode(of: trimmed) != nil,
           let name = Locale.current.localizedString(forIdentifier: trimmed) {
            return name
        }
        guard let code = baseCode(of: trimmed) else { return identifier }
        return Locale.current.localizedString(forLanguageCode: code) ?? code
    }
}

/// The messages the page script posts, checked before any of them reach the
/// page or a translation session.
enum PageTranslationMessage {
    /// The handler and the world the script runs in, shared with the script.
    static let handlerName = "zTranslate"
    static let worldName = "zTranslate"
    /// The script never posts more than this in one message.
    static let maxMessageUnits = 200
    static let maxTextLength = 5000
    /// A long page may hold more; the rest is left as it is.
    static let maxSnapshotUnits = 20000

    /// The units of a `units` message, or nil for anything malformed. A
    /// `route` message (the page moved) is not a translation message.
    static func units(from body: Any) -> [PageTextUnit]? {
        guard let message = body as? [String: Any],
              message["type"] as? String == "units",
              let raw = message["units"] as? [Any],
              (1...maxMessageUnits).contains(raw.count) else { return nil }
        let seq = sequence(from: message)
        var units: [PageTextUnit] = []
        units.reserveCapacity(raw.count)
        for value in raw {
            guard let unit = unit(from: value, seq: seq) else { return nil }
            units.append(unit)
        }
        return units
    }

    /// One unit, or nil when any part of it is not what the script sends.
    static func unit(from value: Any, seq: Int = 0) -> PageTextUnit? {
        guard let entry = value as? [String: Any],
              let id = entry["id"] as? Int,
              id >= 0,
              let text = entry["text"] as? String,
              !text.isEmpty,
              text.count <= maxTextLength,
              let lane = lane(from: entry) else { return nil }
        return PageTextUnit(id: id, text: text, lane: lane, seq: seq)
    }

    /// The page script's own ordering of what it reported: the seq of the
    /// message, 0 when an older script did not say or said no count.
    private static func sequence(from message: [String: Any]) -> Int {
        guard let raw = message["seq"] as? Int, raw > 0 else { return 0 }
        return raw
    }

    /// The lane a unit sits in. An older script says only whether it was on
    /// screen, and then the rest of the page counts as near; a lane this app
    /// does not know makes the unit malformed, like any other wrong field.
    private static func lane(from entry: [String: Any]) -> PageTextLane? {
        guard let raw = entry["lane"] else {
            // Older scripts did not say: then the unit was on screen.
            return (entry["visible"] as? Bool ?? true) ? .visible : .near
        }
        guard let name = raw as? String else { return nil }
        return PageTextLane(rawValue: name)
    }

    /// The ids of a `drop` message, or nil for anything malformed. The script
    /// sends these for queued units that left the near zone.
    static func drops(from body: Any) -> [Int]? {
        drop(from: body)?.ids
    }

    /// A `drop` message with the script's own seq, or nil for anything
    /// malformed. The seq is what lets the snapshot merge tell a unit the page
    /// dropped before the read from one it dropped after it.
    static func drop(from body: Any) -> PageTextDrop? {
        guard let message = body as? [String: Any],
              message["type"] as? String == "drop",
              let raw = message["ids"] as? [Any],
              (1...maxMessageUnits).contains(raw.count) else { return nil }
        var ids: [Int] = []
        ids.reserveCapacity(raw.count)
        for value in raw {
            guard let id = value as? Int, id >= 0 else { return nil }
            ids.append(id)
        }
        return PageTextDrop(ids: ids, seq: sequence(from: message))
    }

    /// What `__zTranslate.start()` answers. A single unit that does not fit is
    /// left out instead of failing the whole page.
    static func snapshot(from value: Any?) -> PageTextSnapshot? {
        guard let answer = value as? [String: Any],
              let raw = answer["units"] as? [Any] else { return nil }
        let seq = sequence(from: answer)
        return PageTextSnapshot(
            language: answer["lang"] as? String,
            sample: answer["sample"] as? String ?? "",
            units: raw.prefix(maxSnapshotUnits).compactMap { unit(from: $0, seq: seq) },
            deferred: answer["deferred"] as? Int ?? 0,
            seq: seq
        )
    }
}
