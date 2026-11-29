// Adapted from Leo9481's Z-Sync fork (MIT).
import Foundation
import NaturalLanguage

/// One piece of page text and the id the page script knows it by.
struct PageTextUnit: Equatable, Sendable {
    let id: Int
    let text: String
    /// In the reader's viewport, so it is translated first. The script leaves
    /// the flag out of older answers; those units count as visible.
    let visible: Bool

    init(id: Int, text: String, visible: Bool = true) {
        self.id = id
        self.text = text
        self.visible = visible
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

/// What the page script answers when translation starts: the text near the
/// viewport, visible units first, and a sample to recognise the language from.
struct PageTextSnapshot: Equatable, Sendable {
    let language: String?
    let sample: String
    let units: [PageTextUnit]
    /// Units the script held back for the near zone.
    let deferred: Int

    init(language: String?, sample: String, units: [PageTextUnit], deferred: Int = 0) {
        self.language = language
        self.sample = sample
        self.units = units
        self.deferred = deferred
    }
}

/// The page text still to translate for one job, in the order it should go:
/// what the reader sees first, then what lies near the viewport.
///
/// Units are known by id. A unit the page posted again (new text, or a
/// promotion from near to visible) is taken out and added at the end of its
/// lane, so the newest text is what the engine gets.
struct PageTranslationQueue: Equatable {
    private(set) var visible: [PageTextUnit] = []
    private(set) var near: [PageTextUnit] = []
    /// Where each lane starts. Dequeuing moves these forward instead of
    /// shifting every remaining unit one place, which a long near lane would
    /// otherwise do thousands of times.
    private var visibleHead = 0
    private var nearHead = 0
    /// The ids in either lane, so a bulk enqueue does not scan the lanes.
    private var ids: Set<Int> = []

    init() {}

    /// Something the reader can see is waiting: it is the next thing to go.
    var hasVisible: Bool { visibleHead < visible.count }
    var isEmpty: Bool { ids.isEmpty }
    var count: Int { ids.count }

    /// Adds units at the end of their lane. A new near unit past the page
    /// limit is dropped; a unit that was already queued stays, with new text.
    mutating func enqueue(_ units: [PageTextUnit]) {
        for unit in units {
            let queued = ids.contains(unit.id)
            if queued { takeOut(unit.id) }
            if unit.visible {
                visible.append(unit)
                ids.insert(unit.id)
            } else if queued || ids.count < PageTranslationMessage.maxSnapshotUnits {
                near.append(unit)
                ids.insert(unit.id)
            }
        }
    }

    /// Units the script says left the near zone before the engine got to them.
    mutating func drop(ids dropping: [Int]) {
        guard !dropping.isEmpty else { return }
        let dropped = Set(dropping)
        compact()
        visible.removeAll { dropped.contains($0.id) }
        near.removeAll { dropped.contains($0.id) }
        ids.subtract(dropped)
    }

    /// Up to `limit` units, the visible lane first.
    mutating func next(limit: Int) -> [PageTextUnit] {
        guard limit > 0 else { return [] }
        var taken: [PageTextUnit] = []
        while taken.count < limit, visibleHead < visible.count {
            let unit = visible[visibleHead]
            visibleHead += 1
            ids.remove(unit.id)
            taken.append(unit)
        }
        while taken.count < limit, nearHead < near.count {
            let unit = near[nearHead]
            nearHead += 1
            ids.remove(unit.id)
            taken.append(unit)
        }
        compactIfNeeded()
        return taken
    }

    func contains(_ id: Int) -> Bool {
        ids.contains(id)
    }

    private mutating func takeOut(_ id: Int) {
        compact()
        visible.removeAll { $0.id == id }
        near.removeAll { $0.id == id }
        ids.remove(id)
    }

    /// Drops the parts of the lanes already taken out, so every lane starts at
    /// its first live unit again.
    private mutating func compact() {
        if visibleHead > 0 {
            visible.removeFirst(visibleHead)
            visibleHead = 0
        }
        if nearHead > 0 {
            near.removeFirst(nearHead)
            nearHead = 0
        }
    }

    /// Once the taken part is worth the move, so a drain pays for a copy only
    /// every so often.
    private mutating func compactIfNeeded() {
        if visibleHead > 64, visibleHead > visible.count / 2 {
            visible.removeFirst(visibleHead)
            visibleHead = 0
        }
        if nearHead > 64, nearHead > near.count / 2 {
            near.removeFirst(nearHead)
            nearHead = 0
        }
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
    func apply(_ results: [PageTextResult]) async throws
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
    /// no script. Read from the subtags: `Locale.Language.script` also names
    /// the only script a language has ("Latn" for German).
    static func scriptCode(of identifier: String) -> String? {
        let subtags = identifier.split(whereSeparator: { $0 == "-" || $0 == "_" })
        for subtag in subtags.dropFirst() {
            // A script is four letters; a region is two, a variant is not
            // letters at all.
            guard subtag.count == 4, subtag.allSatisfy(\.isLetter) else { continue }
            let lowercased = subtag.lowercased()
            return lowercased.prefix(1).uppercased() + lowercased.dropFirst()
        }
        return nil
    }

    /// Language plus script, the identifier a translation target keeps:
    /// "de-AT" → "de", "zh-Hant" → "zh-Hant". A bare "zh" is what Apple
    /// translates as Simplified, so that is said here.
    static func translationTarget(of identifier: String) -> String? {
        guard let code = baseCode(of: identifier) else { return nil }
        if let script = scriptCode(of: identifier) { return "\(code)-\(script)" }
        return code == "zh" ? "zh-Hans" : code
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
                    script: scriptCode(of: language.rawValue),
                    identifier: language.rawValue
                )
            }
        }
        if let declared, let code = baseCode(of: declared) {
            return PageLanguage(code: code, script: scriptCode(of: declared), identifier: declared)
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
        var units: [PageTextUnit] = []
        units.reserveCapacity(raw.count)
        for value in raw {
            guard let unit = unit(from: value) else { return nil }
            units.append(unit)
        }
        return units
    }

    /// One unit, or nil when any part of it is not what the script sends.
    static func unit(from value: Any) -> PageTextUnit? {
        guard let entry = value as? [String: Any],
              let id = entry["id"] as? Int,
              id >= 0,
              let text = entry["text"] as? String,
              !text.isEmpty,
              text.count <= maxTextLength else { return nil }
        // Older scripts did not say: then the unit was on screen.
        return PageTextUnit(id: id, text: text, visible: entry["visible"] as? Bool ?? true)
    }

    /// The ids of a `drop` message, or nil for anything malformed. The script
    /// sends these for queued units that left the near zone.
    static func drops(from body: Any) -> [Int]? {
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
        return ids
    }

    /// What `__zTranslate.start()` answers. A single unit that does not fit is
    /// left out instead of failing the whole page.
    static func snapshot(from value: Any?) -> PageTextSnapshot? {
        guard let answer = value as? [String: Any],
              let raw = answer["units"] as? [Any] else { return nil }
        return PageTextSnapshot(
            language: answer["lang"] as? String,
            sample: answer["sample"] as? String ?? "",
            units: raw.prefix(maxSnapshotUnits).compactMap(unit(from:)),
            deferred: answer["deferred"] as? Int ?? 0
        )
    }
}
