// Adapted from Leo9481's Z-Sync fork (MIT).
import Foundation
import NaturalLanguage

/// One piece of page text and the id the page script knows it by.
struct PageTextUnit: Equatable, Sendable {
    let id: Int
    let text: String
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

/// What the page script answers when translation starts: everything it wants
/// translated, in document order, and a sample to recognise the language from.
struct PageTextSnapshot: Equatable, Sendable {
    let language: String?
    let sample: String
    let units: [PageTextUnit]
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
    /// Same order as `texts`; an empty string where the engine had no answer.
    func translate(_ texts: [String]) async throws -> [String]
}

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
    let languageCode: String

    init(languageCode: String) {
        self.languageCode = languageCode.lowercased()
    }

    static var device: PageTranslationTarget {
        let raw = Locale.preferredLanguages.first
            ?? Locale.current.language.languageCode?.identifier
            ?? "en"
        return PageTranslationTarget(languageCode: PageLanguage.baseCode(of: raw) ?? "en")
    }

    /// The setting's language, the phone's own when it was left on "Phone
    /// language" (the empty string).
    @MainActor
    static func current(_ preferences: PreferencesStoring) -> PageTranslationTarget {
        let stored = preferences.string(PreferenceKeys.translationTargetLanguage, scope: .standard) ?? ""
        if let code = PageLanguage.baseCode(of: stored) {
            return PageTranslationTarget(languageCode: code)
        }
        return .device
    }
}

/// The language recognised for a page, kept both as the bare code that is
/// compared and as the identifier a translation session is opened with.
struct PageLanguage: Equatable, Sendable {
    let code: String
    let identifier: String

    /// "de-AT" and "de" are the same language to a reader.
    static func baseCode(of identifier: String) -> String? {
        let trimmed = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        return Locale.Language(identifier: trimmed).languageCode?.identifier.lowercased()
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
                return PageLanguage(code: code, identifier: language.rawValue)
            }
        }
        if let declared, let code = baseCode(of: declared) {
            return PageLanguage(code: code, identifier: declared)
        }
        return nil
    }

    /// "German", for the reader.
    static func displayName(for code: String) -> String {
        Locale.current.localizedString(forLanguageCode: code) ?? code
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
        return PageTextUnit(id: id, text: text)
    }

    /// What `__zTranslate.start()` answers. A single unit that does not fit is
    /// left out instead of failing the whole page.
    static func snapshot(from value: Any?) -> PageTextSnapshot? {
        guard let answer = value as? [String: Any],
              let raw = answer["units"] as? [Any] else { return nil }
        return PageTextSnapshot(
            language: answer["lang"] as? String,
            sample: answer["sample"] as? String ?? "",
            units: raw.prefix(maxSnapshotUnits).compactMap(unit(from:))
        )
    }
}
