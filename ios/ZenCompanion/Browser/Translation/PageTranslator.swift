// Adapted from Leo9481's Z-Sync fork (MIT).
import Foundation
import Observation

/// What the open page does when the reader picks a site rule.
enum SiteRulePageAction: Equatable {
    case none
    case translate
    case showOriginal
}

/// Translates the page on screen with the on-device engine, one page at a time.
/// The state lives here rather than on the browser model: the menu row reads
/// it, the message handler feeds it and the SwiftUI session host hands it a
/// session.
@MainActor
@Observable
final class PageTranslator {
    private(set) var state: PageTranslationState = .idle
    /// The page's language, named for the reader, once it is known.
    private(set) var pageLanguage: String?
    /// The languages the session host should open a session for. A new value
    /// asks for a new session, or re-opens the one for the same languages.
    private(set) var request: PageTranslationRequest?

    /// Every failure, so the browser can say what happened in its toast.
    @ObservationIgnored var onFailure: ((PageTranslationFailure, String?) -> Void)?

    @ObservationIgnored private let script: PageTranslationScripting
    /// Only the tests hand a target in; the app takes the one from Settings
    /// when a job starts, so a change there applies to the next page.
    @ObservationIgnored private let target: PageTranslationTarget?
    /// Only the tests hand an engine in; the app's comes from the session host.
    @ObservationIgnored private var engine: PageTextTranslating?
    @ObservationIgnored private let preferences: PreferencesStoring
    @ObservationIgnored private var job: Job?
    @ObservationIgnored private var pendingUnits: [PageTextUnit] = []
    /// Page text that arrived while the first chunks were still being
    /// translated, before the session was open for more. It goes in first.
    @ObservationIgnored private var earlyUnits: [PageTextUnit] = []
    /// What was already translated for this pair of languages: the same source
    /// text gets the same target text without asking again.
    @ObservationIgnored private var memo: [String: String] = [:]
    @ObservationIgnored private var memoLanguage: String?
    @ObservationIgnored private var memoTarget: String?
    /// The reader showed the original on this document: automatic translation
    /// stays off until the next one.
    @ObservationIgnored private var autoOptedOut = false

    /// Past this many texts the memo starts over, so a page that never stops
    /// adding text cannot grow it forever.
    static let memoLimit = 5000
    /// Apple's session takes a batch; smaller chunks reach the page sooner.
    static let chunkSize = 60
    /// The most page text held while the session opens, so a page that never
    /// stops adding text cannot grow it forever.
    static let earlyLimit = 2000

    private struct Job {
        let id: UUID
        /// BCP-47 of the page's language.
        var language: String
        let target: String
        /// Automatic translation: a page that stays as it is says nothing.
        let quiet: Bool
        /// Open while the page is translated: new page text goes through the
        /// session the job already has.
        var feed: AsyncStream<[PageTextUnit]>.Continuation?
    }

    init(
        script: PageTranslationScripting,
        target: PageTranslationTarget? = nil,
        engine: PageTextTranslating? = nil,
        preferences: PreferencesStoring = AppServices.preferences
    ) {
        self.script = script
        self.target = target
        self.engine = engine
        self.preferences = preferences
    }

    /// The language this job translates into: the one chosen in Settings.
    private var currentTarget: PageTranslationTarget {
        target ?? .current(preferences)
    }

    /// Apple's on-device translation needs iOS 18. On 17 the row is absent and
    /// none of this runs.
    static var isAvailable: Bool {
        if #available(iOS 18.0, *) { return true }
        return false
    }

    /// Whether the reader's rules translate a page of their own accord: a web
    /// page, never one a site was marked "Never translate" for, and "Always
    /// translate" even with the switch in Settings off.
    static func shouldAutoTranslate(rule: SiteTranslationRule, autoEnabled: Bool, url: URL?) -> Bool {
        guard let url, ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { return false }
        guard rule != .never else { return false }
        return rule == .always || autoEnabled
    }

    /// What the open page does when the reader picks a site rule. Only
    /// "Always" and "Never" act on the page on screen, and only from the
    /// states where that means something: an idle page can be translated, a
    /// translated one can go back to its original.
    static func pageAction(for rule: SiteTranslationRule, state: PageTranslationState) -> SiteRulePageAction {
        switch rule {
        case .always:
            switch state {
            case .idle, .failed: return .translate
            case .preparing, .translating, .translated: return .none
            }
        case .never:
            switch state {
            case .translating, .translated: return .showOriginal
            case .idle, .preparing, .failed: return .none
            }
        case .default:
            return .none
        }
    }

    /// A job is on its way: the row shows a spinner and a second tap cancels.
    var isWorking: Bool {
        state == .preparing || state == .translating
    }

    // MARK: - The row

    /// Collects the page's text, recognises its language and starts a job. The
    /// session host takes over once Apple's session arrives.
    func translate() async {
        await start(quiet: false)
    }

    /// The same on the reader's behalf rather than their tap: a page that
    /// cannot be translated just stays as it is, without a toast.
    func autoTranslate() async {
        await start(quiet: true)
    }

    private func start(quiet: Bool) async {
        switch state {
        case .idle, .failed: break
        case .preparing, .translating, .translated: return
        }
        // The reader asked again: the page may be translated once more.
        if !quiet { autoOptedOut = false }
        endJob()
        state = .preparing
        pageLanguage = nil
        let id = UUID()
        let target = currentTarget
        job = Job(id: id, language: "", target: target.languageCode, quiet: quiet)

        let snapshot: PageTextSnapshot
        do {
            snapshot = try await script.start()
        } catch {
            await fail(.engine, job: id, quiet: quiet)
            return
        }
        guard isCurrent(id) else { return }

        guard let language = PageLanguage.detect(sample: snapshot.sample, declared: snapshot.language) else {
            await fail(.unknownLanguage, job: id, quiet: quiet)
            return
        }
        pageLanguage = PageLanguage.displayName(for: language.code)
        // Same language: the page stays exactly as it is.
        guard language.code != target.languageCode else {
            await fail(.sameLanguage, job: id, quiet: quiet)
            return
        }
        guard var started = job, started.id == id else { return }
        started.language = language.identifier
        job = started

        if let engine {
            await run(engine: engine, units: snapshot.units, job: started, keepSession: false)
        } else {
            pendingUnits = snapshot.units
            request = PageTranslationRequest(id: id, source: language.identifier, target: target.languageCode)
        }
    }

    /// The session host hands Apple's session over. The first chunks go now;
    /// the session stays open for the text the page adds afterwards.
    @available(iOS 18.0, *)
    func resume(with engine: PageTextTranslating) async {
        guard state == .preparing, let job, let request, request.id == job.id else { return }
        let units = pendingUnits
        pendingUnits = []
        self.request = nil
        await run(engine: engine, units: units, job: job, keepSession: true)
    }

    /// Back to the page as it was written. On this document automatic
    /// translation stays off: the reader said no once.
    func showOriginal() async {
        endJob()
        state = .idle
        autoOptedOut = true
        try? await script.restore()
    }

    /// A new document: nothing on it is translated. No call into the page: the
    /// world holding the translation went with the old document.
    func reset() {
        endJob()
        state = .idle
        pageLanguage = nil
        autoOptedOut = false
    }

    /// The page moved to another address within its own document, without a
    /// new one loading (a SPA route). A translated page needs nothing: the
    /// page script feeds its new text to the session already open. A page that
    /// is not translated starts only when the rules say so, and only if the
    /// reader did not show the original on this document.
    func routeChanged(autoApplies: Bool) async {
        switch state {
        case .idle, .failed: break
        case .preparing, .translating, .translated: return
        }
        guard autoApplies, !autoOptedOut else { return }
        await autoTranslate()
    }

    /// Text the page added or changed while it is translated, from the page
    /// script. Goes through the session the job already has open.
    func receive(units: [PageTextUnit]) async {
        let valid = units.filter {
            !$0.text.isEmpty && $0.text.count <= PageTranslationMessage.maxTextLength
        }
        guard !valid.isEmpty, let job else { return }
        switch state {
        case .translating, .translated:
            break
        case .preparing:
            // The page script starts observing inside `start()`, and it never
            // sends the same text twice: what it reports now would be lost if
            // it were dropped. Held for this job and translated right after
            // the first snapshot, whichever session that turns out to be.
            if earlyUnits.count < Self.earlyLimit {
                earlyUnits.append(contentsOf: valid)
            }
            return
        case .idle, .failed:
            return
        }
        if let feed = job.feed {
            feed.yield(valid)
        } else if let engine {
            // One stray phrase failing must not take the rest of the page with
            // it.
            try? await translate(valid, engine: engine, job: job)
        } else if earlyUnits.count < Self.earlyLimit {
            earlyUnits.append(contentsOf: valid)
        }
    }

    // MARK: - The job

    private func run(engine: PageTextTranslating, units: [PageTextUnit], job: Job, keepSession: Bool) async {
        state = .translating
        do {
            try await translate(units, engine: engine, job: job)
        } catch {
            await fail(failure(for: error), job: job.id, quiet: job.quiet)
            return
        }
        guard isCurrent(job.id) else { return }
        state = .translated

        // What the page reported while the session was opening: the script
        // starts observing inside `start()` and never repeats itself, so this
        // was held. It goes through now, after the first snapshot.
        let early = earlyUnits
        earlyUnits = []
        guard keepSession else {
            // This run is all there is here: no session stays open.
            if !early.isEmpty { try? await translate(early, engine: engine, job: job) }
            return
        }

        // The session stays open while the page is translated: what the page
        // adds later (scrolling, a feed, a menu) is translated as it comes,
        // instead of asking for a new session each time.
        let (stream, feed) = AsyncStream.makeStream(of: [PageTextUnit].self)
        self.job?.feed = feed
        if !early.isEmpty { feed.yield(early) }
        for await batch in stream {
            guard isCurrent(job.id) else { break }
            try? await translate(batch, engine: engine, job: job)
        }
    }

    /// One batch: the same text twice is asked for once, the memo answers what
    /// it can at once, and each chunk of 60 is written back as soon as it
    /// returns, so the top of the page changes first.
    private func translate(_ units: [PageTextUnit], engine: PageTextTranslating, job: Job) async throws {
        if memoLanguage != job.language || memoTarget != job.target {
            memo.removeAll(keepingCapacity: true)
            memoLanguage = job.language
            memoTarget = job.target
        }
        var waiting: [String: [Int]] = [:]
        var order: [String] = []
        var known: [PageTextResult] = []
        for unit in units {
            if let done = memo[unit.text] {
                known.append(PageTextResult(id: unit.id, text: done, source: unit.text))
            } else {
                if waiting[unit.text] == nil { order.append(unit.text) }
                waiting[unit.text, default: []].append(unit.id)
            }
        }
        if !known.isEmpty {
            try await script.apply(known)
        }

        for start in stride(from: 0, to: order.count, by: Self.chunkSize) {
            guard isCurrent(job.id) else { return }
            let chunk = Array(order[start..<min(start + Self.chunkSize, order.count)])
            let translated = try await engine.translate(chunk)
            // A restore, a reset or a new page while the engine worked: the
            // late answer belongs to a page that is gone.
            guard isCurrent(job.id) else { return }
            guard translated.count == chunk.count else { throw PageTranslationScriptError.badAnswer }
            if memo.count > Self.memoLimit { memo.removeAll(keepingCapacity: true) }

            var results: [PageTextResult] = []
            for (offset, original) in chunk.enumerated() {
                let text = translated[offset]
                // No answer for this text: leave it as the page has it.
                guard !text.isEmpty else { continue }
                memo[original] = text
                for id in waiting[original] ?? [] {
                    results.append(PageTextResult(id: id, text: text, source: original))
                }
            }
            if !results.isEmpty {
                try await script.apply(results)
            }
        }
    }

    private func failure(for error: Error) -> PageTranslationFailure {
        if error is PageTranslationUnsupportedPair { return .unsupportedPair }
        return .engine
    }

    /// A page that stays in its own language ends here, whatever the reason:
    /// the job is over, the page script's observer stops, and the page goes
    /// back to its own text. A manual try says why in the browser's toast; an
    /// automatic one just leaves the page as the reader found it.
    private func fail(_ failure: PageTranslationFailure, job id: UUID, quiet: Bool) async {
        guard isCurrent(id) else { return }
        endJob()
        state = quiet ? .idle : .failed(failure)
        if !quiet { onFailure?(failure, pageLanguage) }
        // Nothing may have been written, and `restore` answers that at once;
        // it also disconnects the observer a started script put in place.
        try? await script.restore()
    }

    /// Stops whatever is running. Later answers from it find their id gone.
    private func endJob() {
        job?.feed?.finish()
        job = nil
        pendingUnits = []
        earlyUnits = []
        request = nil
    }

    private func isCurrent(_ id: UUID) -> Bool {
        job?.id == id
    }
}
