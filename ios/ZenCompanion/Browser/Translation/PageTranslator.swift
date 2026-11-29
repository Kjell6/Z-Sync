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
    /// Whether Apple can do this pair, asked before a session is requested.
    @ObservationIgnored private let availability: PageTranslationAvailability
    /// How long Apple may take to open a session before the job gives up.
    @ObservationIgnored private let sessionTimeout: Duration
    @ObservationIgnored private var job: Job?
    /// Wakes the job's one worker when its queue gets work.
    @ObservationIgnored private var wake: AsyncStream<Void>.Continuation?
    @ObservationIgnored private var wakeStream: AsyncStream<Void>?
    /// Ends the job when no session arrives in time.
    @ObservationIgnored private var timeout: Task<Void, Never>?
    /// What was already translated for this pair of languages: the same source
    /// text gets the same target text without asking again.
    @ObservationIgnored private var memo: [String: String] = [:]
    @ObservationIgnored private var memoLanguage: String?
    @ObservationIgnored private var memoTarget: String?
    /// The reader showed the original on this document: automatic translation
    /// stays off until the next one.
    @ObservationIgnored private var autoOptedOut = false
    /// Counts documents, so an answer that arrives after a new one committed
    /// leaves the new document's state alone.
    @ObservationIgnored private var documentGeneration = 0
    /// Ids the page withdrew while the job was still preparing. The drop can
    /// arrive before the snapshot that holds the same unit is merged, so the
    /// set keeps it out then; a later post of the id takes it out again.
    @ObservationIgnored private var droppedWhilePreparing: Set<Int> = []

    /// Past this many texts the memo starts over, so a page that never stops
    /// adding text cannot grow it forever.
    static let memoLimit = 5000
    /// Visible text goes in small chunks, so the top of the page changes while
    /// the rest of the viewport is still being translated.
    static let visibleChunk = 8
    /// Text outside the viewport is less urgent, so bigger chunks waste less.
    static let nearChunk = 24

    private struct Job {
        let id: UUID
        /// BCP-47 of the page's language.
        var language: String
        let target: String
        /// Automatic translation: a page that stays as it is says nothing.
        let quiet: Bool
        /// What is left to translate for this page, visible first.
        var queue = PageTranslationQueue()
    }

    init(
        script: PageTranslationScripting,
        target: PageTranslationTarget? = nil,
        engine: PageTextTranslating? = nil,
        preferences: PreferencesStoring = AppServices.preferences,
        availability: @escaping PageTranslationAvailability = { source, target in
            await PageTranslationAvailabilityCheck.status(from: source, to: target)
        },
        sessionTimeout: Duration = .seconds(15)
    ) {
        self.script = script
        self.target = target
        self.engine = engine
        self.preferences = preferences
        self.availability = availability
        self.sessionTimeout = sessionTimeout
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
            // Preparing included: a job that has not written anything yet must
            // not go on to translate a page the reader said no to.
            case .preparing, .translating, .translated: return .showOriginal
            case .idle, .failed: return .none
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
        let (stream, wake) = AsyncStream.makeStream(of: Void.self, bufferingPolicy: .bufferingNewest(1))
        self.wake = wake
        self.wakeStream = stream
        job = Job(id: id, language: "", target: target.languageCode, quiet: quiet)

        let snapshot: PageTextSnapshot
        do {
            snapshot = try await script.start()
        } catch {
            await fail(.engine, job: id, quiet: quiet)
            return
        }
        guard isCurrent(id) else {
            // Show original ran while the script was still being injected: the
            // late start may have left the script active on the page. A newer
            // job owns the page now and keeps it as it is.
            if job == nil { try? await script.restore() }
            return
        }

        guard let language = PageLanguage.detect(sample: snapshot.sample, declared: snapshot.language) else {
            await fail(.unknownLanguage, job: id, quiet: quiet)
            return
        }
        pageLanguage = PageLanguage.displayName(for: language.identifier)
        // Same language: the page stays exactly as it is.
        guard !PageLanguage.isSame(language, as: target) else {
            await fail(.sameLanguage, job: id, quiet: quiet)
            return
        }
        guard var started = job, started.id == id else { return }
        started.language = language.identifier
        // Into the queue before the session exists: what the page reports
        // while it opens lands behind these and goes through the same worker.
        // A unit already queued came from a live message after the snapshot
        // was taken, so it holds the newer text; a unit the page dropped
        // meanwhile is not translated at all.
        let fresh = snapshot.units.filter {
            !started.queue.contains($0.id) && !droppedWhilePreparing.contains($0.id)
        }
        started.queue.enqueue(fresh)
        droppedWhilePreparing.removeAll()
        job = started

        if let engine {
            // A test engine is there already: no session to wait for.
            Task { @MainActor [weak self] in
                await self?.runInjected(engine: engine, job: id)
            }
            return
        }

        // Apple answers first: a pair it will never do fails here instead of
        // leaving the spinner up until the reader gives up.
        let status = await availability(
            Locale.Language(identifier: language.identifier),
            Locale.Language(identifier: target.languageCode)
        )
        guard isCurrent(id) else { return }
        guard status != .unsupported else {
            await fail(.unsupportedPair, job: id, quiet: quiet)
            return
        }
        request = PageTranslationRequest(id: id, source: language.identifier, target: target.languageCode)
        startTimeout(job: id, quiet: quiet)
    }

    /// The session host hands Apple's session over. The session is only valid
    /// while the closure that called this runs, so the worker stays here for
    /// the whole job and the session with it.
    @available(iOS 18.0, *)
    func resume(with engine: PageTextTranslating) async {
        guard state == .preparing, let job, let request, request.id == job.id else { return }
        timeout?.cancel()
        timeout = nil
        self.request = nil
        await run(engine: engine, job: job.id)
    }

    /// Back to the page as it was written. On this document automatic
    /// translation stays off: the reader said no once. A job still preparing
    /// ends here too: nothing it started may reach the page afterwards.
    func showOriginal() async {
        endJob()
        autoOptedOut = true
        let document = documentGeneration
        do {
            try await script.restore()
            // A new document while the page was restored has its own state.
            guard document == documentGeneration else { return }
            state = .idle
        } catch {
            guard document == documentGeneration else { return }
            // The translated text is still on the page: say so, so the row
            // keeps offering Show original for another try.
            state = .translated
        }
    }

    /// A new document: nothing on it is translated. No call into the page: the
    /// world holding the translation went with the old document.
    func reset() {
        documentGeneration &+= 1
        endJob()
        state = .idle
        pageLanguage = nil
        autoOptedOut = false
        // The next document may use the same words differently: what this one
        // held has no place in memory once it is gone.
        memo.removeAll(keepingCapacity: false)
        memoLanguage = nil
        memoTarget = nil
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

    /// Text the page added or changed, from the page script. Lands in the job's
    /// queue as the message arrives, so the worker sees page order, not task
    /// order. The script starts observing inside `start()`, before a session
    /// exists: holding that text would leave it in its own language.
    func receive(units: [PageTextUnit]) {
        let valid = units.filter {
            !$0.text.isEmpty && $0.text.count <= PageTranslationMessage.maxTextLength
        }
        guard !valid.isEmpty, var job else { return }
        switch state {
        case .preparing, .translating, .translated:
            // Posted again after a drop: the page wants it after all.
            droppedWhilePreparing.subtract(valid.map(\.id))
            job.queue.enqueue(valid)
            self.job = job
            wake?.yield()
        case .idle, .failed:
            return
        }
    }

    /// Queued units that left the near zone: until the engine had them they go
    /// away, and the script posts them again when they come near.
    func drop(ids: [Int]) {
        guard !ids.isEmpty, var job else { return }
        // Before the snapshot is merged there is nothing in the queue to drop:
        // the id is remembered so the snapshot does not put it back.
        if state == .preparing {
            droppedWhilePreparing.formUnion(ids)
        }
        job.queue.drop(ids: ids)
        self.job = job
    }

    // MARK: - The job

    /// The test engine is already in hand: the worker runs beside the caller.
    private func runInjected(engine: PageTextTranslating, job id: UUID) async {
        await run(engine: engine, job: id)
    }

    /// The job's one worker. Visible text goes in small chunks so the top of
    /// the page changes first, near text in bigger ones, and when both lanes
    /// are empty it waits for the page to report more. Returns when the job
    /// ends, which is what lets Apple's session be handed back.
    private func run(engine: PageTextTranslating, job id: UUID) async {
        guard let stream = wakeStream, isCurrent(id) else { return }
        var reader = stream.makeAsyncIterator()
        var visibleDone = false
        var attempts = 0
        while isCurrent(id) {
            guard var current = job, current.id == id else { return }
            let limit = current.queue.hasVisible ? Self.visibleChunk : Self.nearChunk
            let chunk = current.queue.next(limit: limit)
            self.job = current
            if chunk.isEmpty {
                if !visibleDone {
                    // Nothing visible is left: the reader sees a translated
                    // page. Near work that follows must not bring the spinner
                    // back.
                    visibleDone = true
                    state = .translated
                }
                guard await reader.next() != nil else { return }
                continue
            }
            if !visibleDone { state = .translating }
            let first = attempts == 0
            attempts += 1
            do {
                try await translate(chunk, engine: engine, job: current)
            } catch {
                // The reader dismissed Apple's download: whichever chunk asked
                // Apple first, the job ends quietly.
                guard let failure = failure(for: error) else {
                    await cancel(job: id)
                    return
                }
                // The first chunk says whether the engine works at all. Later
                // on, one chunk failing only leaves that text as it is.
                if first {
                    await fail(failure, job: id, quiet: current.quiet)
                    return
                }
            }
            guard isCurrent(id) else { return }
            if !visibleDone, !(job?.queue.hasVisible ?? false) {
                visibleDone = true
                state = .translated
            }
        }
    }

    /// One chunk: the same text twice is asked for once, the memo answers what
    /// it can at once, and the engine's groups go to the page as they arrive.
    private func translate(
        _ units: [PageTextUnit],
        engine: PageTextTranslating,
        job: Job
    ) async throws {
        if memoLanguage != job.language || memoTarget != job.target {
            memo.removeAll(keepingCapacity: true)
            memoLanguage = job.language
            memoTarget = job.target
        }
        let id = job.id
        // Keyed by text so the engine is asked once per distinct string, but
        // each id keeps the spelling its own unit holds: Swift compares
        // canonically equivalent strings as equal, the page script does not.
        var waiting: [String: [PageTextUnit]] = [:]
        var order: [String] = []
        var known: [PageTextResult] = []
        for unit in units {
            if let done = memo[unit.text] {
                known.append(PageTextResult(id: unit.id, text: done, source: unit.text))
            } else {
                if waiting[unit.text] == nil { order.append(unit.text) }
                waiting[unit.text, default: []].append(unit)
            }
        }
        if !known.isEmpty {
            try await script.apply(known)
        }
        // The reader may have shown the original while the memo hits went in.
        guard isCurrent(id) else { return }
        guard !order.isEmpty else { return }
        if memo.count > Self.memoLimit { memo.removeAll(keepingCapacity: true) }

        try await engine.translate(order) { [weak self] answers in
            // A restore, a reset or a new page while the engine worked: the
            // late answer belongs to a page that is gone.
            guard let self, self.isCurrent(id) else { return }
            var results: [PageTextResult] = []
            for answer in answers {
                guard order.indices.contains(answer.index) else { continue }
                let original = order[answer.index]
                // No answer for this text: leave it as the page has it.
                guard !answer.text.isEmpty else { continue }
                self.memo[original] = answer.text
                for unit in waiting[original] ?? [] {
                    results.append(PageTextResult(id: unit.id, text: answer.text, source: unit.text))
                }
            }
            if !results.isEmpty {
                // A write that fails is the chunk failing: the page never got
                // this text, so on the first chunk the job gives up and puts
                // the original back rather than looking translated.
                try await self.script.apply(results)
            }
        }
    }

    /// Apple shows its download sheet only after the session host ran its
    /// closure. No session by now means none is coming, so the page stops
    /// waiting instead of spinning until the reader gives up.
    private func startTimeout(job id: UUID, quiet: Bool) {
        timeout?.cancel()
        timeout = Task { @MainActor [weak self] in
            guard let self else { return }
            try? await Task.sleep(for: self.sessionTimeout)
            guard !Task.isCancelled, self.isCurrent(id), self.request != nil else { return }
            await self.fail(.engine, job: id, quiet: quiet)
        }
    }

    /// Why the engine gave up, or nil when the reader dismissed Apple's own
    /// download view: that is not a failure and is not reported.
    private func failure(for error: Error) -> PageTranslationFailure? {
        if error is PageTranslationCancelled || error is CancellationError { return nil }
        if error is PageTranslationUnsupportedPair { return .unsupportedPair }
        return .engine
    }

    /// The reader dismissed a download, so nothing went wrong: the job ends,
    /// the page goes back to its own text, and no toast is shown. Apple may
    /// still finish the download in the background.
    private func cancel(job id: UUID) async {
        guard isCurrent(id) else { return }
        endJob()
        state = .idle
        try? await script.restore()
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

    /// Stops whatever is running. Later answers from it find its id gone.
    private func endJob() {
        timeout?.cancel()
        timeout = nil
        wake?.finish()
        wake = nil
        wakeStream = nil
        job = nil
        request = nil
        droppedWhilePreparing.removeAll()
    }

    private func isCurrent(_ id: UUID) -> Bool {
        job?.id == id
    }
}
