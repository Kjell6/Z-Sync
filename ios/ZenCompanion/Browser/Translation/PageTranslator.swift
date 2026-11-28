// Adapted from Leo9481's Z-Sync fork (MIT).
import Foundation
import Observation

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
    @ObservationIgnored private let target: PageTranslationTarget
    /// Only the tests hand an engine in; the app's comes from the session host.
    @ObservationIgnored private var engine: PageTextTranslating?
    @ObservationIgnored private var job: Job?
    @ObservationIgnored private var pendingUnits: [PageTextUnit] = []
    /// Page text that arrived while the first chunks were still being
    /// translated, before the session was open for more. It goes in first.
    @ObservationIgnored private var earlyUnits: [PageTextUnit] = []
    /// What was already translated in this language: the same source text gets
    /// the same target text without asking again.
    @ObservationIgnored private var memo: [String: String] = [:]
    @ObservationIgnored private var memoLanguage: String?

    /// Past this many texts the memo starts over, so a page that never stops
    /// adding text cannot grow it forever.
    static let memoLimit = 5000
    /// Apple's session takes a batch; smaller chunks reach the page sooner.
    static let chunkSize = 60

    private struct Job {
        let id: UUID
        /// BCP-47 of the page's language.
        var language: String
        let target: String
        /// Open while the page is translated: new page text goes through the
        /// session the job already has.
        var feed: AsyncStream<[PageTextUnit]>.Continuation?
    }

    init(
        script: PageTranslationScripting,
        target: PageTranslationTarget = .device,
        engine: PageTextTranslating? = nil
    ) {
        self.script = script
        self.target = target
        self.engine = engine
    }

    /// Apple's on-device translation needs iOS 18. On 17 the row is absent and
    /// none of this runs.
    static var isAvailable: Bool {
        if #available(iOS 18.0, *) { return true }
        return false
    }

    /// A job is on its way: the row shows a spinner and a second tap cancels.
    var isWorking: Bool {
        state == .preparing || state == .translating
    }

    // MARK: - The row

    /// Collects the page's text, recognises its language and starts a job. The
    /// session host takes over once Apple's session arrives.
    func translate() async {
        switch state {
        case .idle, .failed: break
        case .preparing, .translating, .translated: return
        }
        endJob()
        state = .preparing
        pageLanguage = nil
        let id = UUID()
        job = Job(id: id, language: "", target: target.languageCode)

        let snapshot: PageTextSnapshot
        do {
            snapshot = try await script.start()
        } catch {
            fail(.engine, job: id)
            return
        }
        guard isCurrent(id) else { return }

        guard let language = PageLanguage.detect(sample: snapshot.sample, declared: snapshot.language) else {
            fail(.unknownLanguage, job: id)
            return
        }
        pageLanguage = PageLanguage.displayName(for: language.code)
        // Same language: the page stays exactly as it is.
        guard language.code != target.languageCode else {
            fail(.sameLanguage, job: id)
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

    /// Back to the page as it was written.
    func showOriginal() async {
        endJob()
        state = .idle
        try? await script.restore()
    }

    /// A new document: nothing on it is translated. No call into the page: the
    /// world holding the translation went with the old document.
    func reset() {
        endJob()
        state = .idle
        pageLanguage = nil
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
        case .idle, .preparing, .failed:
            return
        }
        if let feed = job.feed {
            feed.yield(valid)
        } else if let engine {
            // One stray phrase failing must not take the rest of the page with
            // it.
            try? await translate(valid, engine: engine, job: job)
        } else if earlyUnits.count < 2000 {
            earlyUnits.append(contentsOf: valid)
        }
    }

    // MARK: - The job

    private func run(engine: PageTextTranslating, units: [PageTextUnit], job: Job, keepSession: Bool) async {
        state = .translating
        do {
            try await translate(units, engine: engine, job: job)
        } catch {
            await failRestoring(failure(for: error), job: job.id)
            return
        }
        guard isCurrent(job.id) else { return }
        state = .translated
        guard keepSession else { return }

        // The session stays open while the page is translated: what the page
        // adds later (scrolling, a feed, a menu) is translated as it comes,
        // instead of asking for a new session each time.
        let (stream, feed) = AsyncStream.makeStream(of: [PageTextUnit].self)
        self.job?.feed = feed
        let early = earlyUnits
        earlyUnits = []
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
        if memoLanguage != job.language {
            memo.removeAll(keepingCapacity: true)
            memoLanguage = job.language
        }
        var waiting: [String: [Int]] = [:]
        var order: [String] = []
        var known: [PageTextUnit] = []
        for unit in units {
            if let done = memo[unit.text] {
                known.append(PageTextUnit(id: unit.id, text: done))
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

            var results: [PageTextUnit] = []
            for (offset, original) in chunk.enumerated() {
                let text = translated[offset]
                // No answer for this text: leave it as the page has it.
                guard !text.isEmpty else { continue }
                memo[original] = text
                for id in waiting[original] ?? [] {
                    results.append(PageTextUnit(id: id, text: text))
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

    private func fail(_ failure: PageTranslationFailure, job id: UUID) {
        guard isCurrent(id) else { return }
        endJob()
        state = .failed(failure)
        onFailure?(failure, pageLanguage)
    }

    /// A job that got as far as writing to the page: the page goes back to its
    /// own text, so a retry starts from the same place as the first try.
    private func failRestoring(_ failure: PageTranslationFailure, job id: UUID) async {
        guard isCurrent(id) else { return }
        endJob()
        state = .failed(failure)
        onFailure?(failure, pageLanguage)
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
