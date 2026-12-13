// Adapted from Leo9481's Tara Browser fork (MIT).
import Foundation
import NaturalLanguage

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
    /// means the engine had no answer for that text.
    func translate(
        _ texts: [String],
        each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
    ) async throws
    /// Ends the batch reads still running on the engine's session and waits
    /// for them. Apple's session may not be stepped again once the view that
    /// holds it goes away, so its translator ends what it started before the
    /// run lets go of the session.
    func endSessionReads() async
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
///
/// The script owns the page: what to translate, in which order, how much at a
/// time and what is stale. Native only answers its requests and keeps the
/// per-tab state machine.
@MainActor
protocol PageTranslationScripting: AnyObject {
    /// Reads the page: its language, a sample to recognise it from and how
    /// much text it has. Starts nothing.
    func prepare() async throws -> PageTranslationPreparation
    /// Starts a run for [run], which the page's answers then name. Answers the
    /// number of units visible right now.
    @discardableResult
    func begin(run: Int, maxInFlight: Int) async throws -> Int
    /// Writes the translated texts into the page: one `[index, text]` pair per
    /// index of the request's `texts`, nil for one that failed. Answers how
    /// many the page took.
    @discardableResult
    func deliver(run: Int, request: Int, items: [(index: Int, text: String?)]) async throws -> Int
    /// Makes the run in progress translate the whole page, instead of only the
    /// text on screen and near it. Answers 1 when a run was there to make
    /// eager, 0 when there was none.
    @discardableResult
    func eager() async throws -> Int
    /// Puts the page's own text back and ends the run.
    func restore() async throws
}

extension PageTranslationScripting {
    /// A page side with no run of its own has nothing to make eager. The web
    /// view implements this; the tests' fakes that do not need it leave it out.
    func eager() async throws -> Int { 0 }
}

extension PageTextTranslating {
    /// A fake that reads nothing on a session ends at once.
    func endSessionReads() async {}
}

/// What the page script answers when translation starts.
struct PageTranslationPreparation: Equatable, Sendable {
    /// The document's own `lang` attribute, when it has one.
    let language: String?
    /// Untranslated text, enough to recognise the language from.
    let sample: String
    /// How many units the page has to translate.
    let count: Int

    init(language: String?, sample: String, count: Int = 0) {
        self.language = language
        self.sample = sample
        self.count = count
    }
}

/// One `translate` message: the page asks for these texts, and native answers
/// every index of them under the same run and request.
struct PageTranslationTextRequest: Equatable, Sendable {
    let run: Int
    let request: Int
    let texts: [String]
}

/// One `ready` message: every unit the page had on screen at `begin` is
/// answered, so the spinner can stop.
struct PageTranslationReady: Equatable, Sendable {
    let run: Int
    let translated: Int
    let failed: Int
}

/// The engine refused this language or this pair of languages.
struct PageTranslationUnsupportedPair: Error {}

/// The reader dismissed Apple's language download: not a failure, the download
/// may even go on in the background.
struct PageTranslationCancelled: Error {}

/// The page could not take an answer: the run ends here, since its pump is
/// still waiting for indices it will never see.
struct PageDeliveryFailed: Error {}

/// A script or a page that cannot answer.
enum PageTranslationScriptError: Error {
    case noPage
    case missingScript
    case badAnswer
}

/// Asks the session host for Apple's translation session, for one run.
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

    /// Whether two identifiers name the same language: the base code decides,
    /// plus the script both resolve to, so "en" and "en-US" match while
    /// "zh-Hans" and "zh-Hant" stay apart. A region resolves the script it is
    /// written in: "zh-TW" matches "zh-Hant" and differs from "zh-Hans".
    static func isSameLanguage(_ first: String, _ second: String) -> Bool {
        guard let one = baseCode(of: first), let other = baseCode(of: second), one == other else { return false }
        guard let oneScript = resolvedScript(of: first), let otherScript = resolvedScript(of: second) else { return true }
        return oneScript.caseInsensitiveCompare(otherScript) == .orderedSame
    }

    /// The identifier a tab keeps for the language it translated a site in:
    /// the bare code, with the script when the language writes in more than
    /// one, so "en-US" is "en" and "zh-TW" is "zh-Hant". Nil when the
    /// identifier names no language at all.
    static func normalized(_ identifier: String) -> String? {
        guard let code = baseCode(of: identifier) else { return nil }
        if let script = resolvedScript(of: identifier) { return "\(code)-\(script)" }
        return code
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
    /// reader chose. Always in English: the app is English whatever the phone's
    /// language, as the settings page and the failure messages are.
    static func displayName(for identifier: String) -> String {
        let english = Locale(identifier: "en")
        let trimmed = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
        if scriptCode(of: trimmed) != nil,
           let name = english.localizedString(forIdentifier: trimmed) {
            return name
        }
        guard let code = baseCode(of: trimmed) else { return identifier }
        return english.localizedString(forLanguageCode: code) ?? code
    }
}

/// The messages the page script posts, checked before any of them reach the
/// page or a translation session.
enum PageTranslationMessage {
    /// The handler and the world the script runs in, shared with the script.
    static let handlerName = "zTranslate"
    static let worldName = "zTranslate"
    /// A text longer than this is not one the script sends.
    static let maxTextLength = 5000
    /// The most texts one `translate` message carries.
    static let maxRequestTexts = 16

    /// A `translate` message, or nil for anything malformed. Every index of an
    /// accepted message is answered, which is what keeps the page's pump going:
    /// a text the app cannot read is answered as "no translation" rather than
    /// shifting the indices after it.
    static func textRequest(from body: Any) -> PageTranslationTextRequest? {
        guard let message = body as? [String: Any],
              message["type"] as? String == "translate",
              let run = positive(message["run"]),
              let request = positive(message["request"]),
              let raw = message["texts"] as? [Any],
              (1...maxRequestTexts).contains(raw.count) else { return nil }
        return PageTranslationTextRequest(
            run: run,
            request: request,
            texts: raw.map { value in
                // A text the app cannot use is answered as "no translation":
                // never a shortened one, which the page would write over the
                // whole text it sent.
                guard let text = value as? String, text.count <= maxTextLength else { return "" }
                return text
            }
        )
    }

    /// A `ready` message, or nil for anything malformed. The counts are what
    /// tells a page that was translated from one the engine had no answer for.
    static func ready(from body: Any) -> PageTranslationReady? {
        guard let message = body as? [String: Any],
              message["type"] as? String == "ready",
              let run = positive(message["run"]),
              let translated = message["translated"] as? Int, translated >= 0,
              let failed = message["failed"] as? Int, failed >= 0 else { return nil }
        return PageTranslationReady(run: run, translated: translated, failed: failed)
    }

    /// A run or request number: positive, the way the script numbers them.
    private static func positive(_ value: Any?) -> Int? {
        guard let number = value as? Int, number > 0 else { return nil }
        return number
    }
}
