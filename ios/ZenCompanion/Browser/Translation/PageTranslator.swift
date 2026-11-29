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
    /// Re-reads the reader's rules for the document a deferred automatic
    /// request was asked for. Only automatic replays consult it: an explicit
    /// tap always runs.
    @ObservationIgnored var deferredAutoStillApplies: (() -> Bool)?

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
    /// The job whose worker a session is running. Apple's session is only valid
    /// while the closure that opened it runs, so a cancelled closure leaves no
    /// worker behind: the page's next session takes the job again.
    @ObservationIgnored private var workerJob: UUID?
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
    /// Ids the page withdrew while the job was still preparing, each with the
    /// page script's seq of the message that dropped it. The drop can arrive
    /// before the snapshot that holds the same unit is merged, so the map keeps
    /// it out then, unless the drop was built before the read and the snapshot
    /// saw the unit near again; a later post of the id takes it out again.
    @ObservationIgnored private var droppedWhilePreparing: [Int: Int] = [:]
    /// Whether anything of the current job may have reached the page. Set
    /// before results are sent: a write that fails can still have landed in
    /// part, so a job that ends afterwards must leave the undo on offer.
    @ObservationIgnored private var wroteToPage = false
    /// A restore is still on the page. No job may start until it is done: the
    /// undo would move the page under the new job's writes. Only the restore
    /// that set it clears it, so an older one finishing late cannot free the
    /// page while a newer one still moves it.
    @ObservationIgnored private var restoring = false
    /// Undo calls queued or on the page. Counted when one is queued, not when it
    /// reaches the page: the undo on the page clears `restoring` before the one
    /// that waited behind it takes over, and a job starting in that gap would
    /// write under an undo that still moves the document. No job may start
    /// while this is more than zero.
    @ObservationIgnored private var pendingRestores = 0
    /// Undo calls waiting for the one on the page: restores run one at a time,
    /// so two of them never move the document's nodes under each other.
    @ObservationIgnored private var waitingRestores: [CheckedContinuation<Void, Never>] = []
    /// Callers waiting for every undo to be off the page, such as a late start
    /// that has to undo itself once the reader's own undo has answered.
    @ObservationIgnored private var restoreIdleWaiters: [CheckedContinuation<Void, Never>] = []
    /// A tap on "Translate page" that came while an undo still owned the
    /// document, with the generation of the document it was asked for. The row
    /// is its own self again as soon as the undo answers, so nothing asks
    /// again: the request waits for the last undo and then runs. It is kept
    /// apart from a rule request, so a newer rule never overwrites it and
    /// "Never translate" cannot take it with the rule's own request.
    @ObservationIgnored private var deferredTapDocument: Int?
    /// An automatic translation or the site's "Always translate" rule that came
    /// while an undo still owned the document, with the generation it was asked
    /// for. A request that outlived its document must not translate the next
    /// one, which may be a site to leave alone.
    @ObservationIgnored private var deferredRuleDocument: Int?
    /// Whether `deferredRuleDocument` came from the site's own "Always
    /// translate" rule rather than an automatic request. A rule that changes to
    /// Never meanwhile takes its own request with it; a tap of the reader's own
    /// is not cancelled that way.
    @ObservationIgnored private var deferredRuleFromSite = false
    /// Runs when a deferred request is about to decide, before it looks at the
    /// page it was asked for. Only the tests set it, so a test waits for the
    /// decision and can put a navigation in the window before the job starts.
    @ObservationIgnored var deferredReplay: (() async -> Void)?
    /// Test seam: called once a deferred replay has made its decision.
    @ObservationIgnored var deferredReplayDone: (() -> Void)?
    /// Numbers restores, so one that a newer restore or a new document
    /// overtook leaves the state alone.
    @ObservationIgnored private var restoreGeneration = 0
    /// Runs between two undos' ownership of the page: the one on the page has
    /// let go and the one that waited has not taken it yet. Only the tests set
    /// it, to put a tap inside that gap.
    @ObservationIgnored var restoreGap: (() async -> Void)?
    /// Runs when a restore has queued behind the one on the page. Only the
    /// tests set it, so a test waits for the second undo to reach that point
    /// instead of sleeping and hoping it got there.
    @ObservationIgnored var restoreQueued: (() -> Void)?
    /// Runs when a late start finds its job gone and is about to wait for the
    /// undo that owns the page. Only the tests set it, so a test knows the
    /// stale start reached its cleanup while the undo was still pending.
    @ObservationIgnored var staleStartWaiting: (() -> Void)?

    /// Past this many texts the memo starts over, so a page that never stops
    /// adding text cannot grow it forever.
    static let memoLimit = 5000
    /// Visible text goes in small chunks, so the top of the page changes while
    /// the rest of the viewport is still being translated.
    static let visibleChunk = 8
    /// Text outside the viewport is less urgent, so bigger chunks waste less.
    static let nearChunk = 24
    /// The rest of the page is translated while the reader reads: nobody is
    /// waiting for it.
    static let farChunk = 24

    private struct Job {
        let id: UUID
        /// BCP-47 of the page's language.
        var language: String
        let target: String
        /// Automatic translation: a page that stays as it is says nothing.
        let quiet: Bool
        /// What is left to translate for this page, visible first, then near,
        /// then the rest of the page.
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

    /// The site's "Always translate" rule asked for the page, not the reader.
    /// It waits behind an undo like a tap, but a rule that changes to Never
    /// meanwhile takes its own request with it.
    func translateFromRule() async {
        await start(quiet: false, fromRule: true)
    }

    /// The same on the reader's behalf rather than their tap: a page that
    /// cannot be translated just stays as it is, without a toast.
    func autoTranslate() async {
        await start(quiet: true)
    }

    private func start(quiet: Bool, fromRule: Bool = false) async {
        // The reader showed the original of this document: automatic
        // translation must not put it back, even when a page that was still
        // loading asked after the undo answered. A tap, and automatic
        // translation on the next document, are not affected.
        if quiet, autoOptedOut { return }
        // An undo still owns the document, queued or on the page: a job started
        // now would share it with the undo, and the restore could put the page
        // back under the new job's writes. The request is remembered and run
        // once the last undo answers, since the browser will not ask again for
        // this document and the row is itself again just as quickly.
        guard pendingRestores == 0 else {
            if quiet {
                // An automatic request never takes over the site rule's own.
                if deferredRuleDocument == nil || !deferredRuleFromSite {
                    deferredRuleDocument = documentGeneration
                    deferredRuleFromSite = false
                }
            } else if fromRule {
                deferredRuleDocument = documentGeneration
                deferredRuleFromSite = true
            } else {
                // The reader's own tap, kept apart from any rule request.
                deferredTapDocument = documentGeneration
            }
            return
        }
        switch state {
        case .idle, .failed: break
        case .preparing, .translating, .translated: return
        }
        deferredTapDocument = nil
        deferredRuleDocument = nil
        deferredRuleFromSite = false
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
        wroteToPage = false

        let snapshot: PageTextSnapshot
        do {
            snapshot = try await script.start()
        } catch {
            await fail(.engine, job: id, quiet: quiet)
            return
        }
        guard isCurrent(id) else {
            // Show original ran while the script was still being injected: the
            // late start may have left the script active on the page. An undo
            // that already answered may have asked the page before this start
            // activated the script and found nothing to put back, so wait for
            // every queued undo to clear and undo again if no newer job owns
            // the page by then. Waiting also keeps this undo from advancing the
            // generation of one that is still moving the page.
            // A test seam: the late start is here, before it waits for the undo.
            staleStartWaiting?()
            await waitForRestores()
            if job == nil, !restoring {
                _ = await restorePage()
            }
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
        // The page's own seq decides which text is newer: a unit posted after
        // the read outranks the snapshot, one posted before it does not. A unit
        // the page dropped after the read is not translated at all; one it
        // dropped before it, then saw again when it read the page, is.
        let fresh = snapshot.units.filter { !withdrawn($0.id, byRead: snapshot.seq) }
        started.queue.mergeSnapshot(fresh, seq: snapshot.seq)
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
    /// the whole job and the session with it. [requestID] is the request the
    /// host opened the session for: a session that reaches this after a newer
    /// job published its request is not this job's, so it must not consume it.
    ///
    /// A worker whose session was cancelled (the page left the screen while it
    /// waited for more text) leaves its job and request in place, so the
    /// session that comes back with the page starts the worker again for the
    /// text the page kept saying meanwhile.
    @available(iOS 18.0, *)
    func resume(with engine: PageTextTranslating, requestID: UUID) async {
        guard let job = self.job, let request = self.request,
              workerJob != job.id,
              requestID == request.id, request.id == job.id else { return }
        timeout?.cancel()
        timeout = nil
        workerJob = job.id
        defer {
            if workerJob == job.id { workerJob = nil }
        }
        await run(engine: engine, job: job.id)
    }

    /// Back to the page as it was written. On this document automatic
    /// translation stays off: the reader said no once. A job still preparing
    /// ends here too: nothing it started may reach the page afterwards.
    func showOriginal() async {
        endJob()
        // The reader's newer word: a tap that still waited behind an undo is
        // not what they want any more.
        deferredTapDocument = nil
        deferredRuleDocument = nil
        deferredRuleFromSite = false
        autoOptedOut = true
        let document = documentGeneration
        guard let restored = await restorePage() else { return }
        // A new document while the page was restored has its own state.
        guard document == documentGeneration else { return }
        // The translated text is still on the page when the undo failed: say
        // so, so the row keeps offering Show original for another try.
        state = restored ? .idle : .translated
    }

    /// A new document: nothing on it is translated. No call into the page: the
    /// world holding the translation went with the old document.
    func reset() {
        documentGeneration &+= 1
        // A restore of the old document decides nothing on this one, and the
        // undo calls that waited for it have nothing left to put back. A
        // restore still on the page keeps it until it answers: it is moving the
        // document's nodes, and a new job must not write under it.
        restoreGeneration &+= 1
        endJob()
        // A translation the old document asked for, automatic or the reader's
        // own tap, is not one this document wants: its rule may be to leave the
        // page alone.
        deferredTapDocument = nil
        deferredRuleDocument = nil
        deferredRuleFromSite = false
        wroteToPage = false
        state = .idle
        pageLanguage = nil
        autoOptedOut = false
        // The next document may use the same words differently: what this one
        // held has no place in memory once it is gone.
        memo.removeAll(keepingCapacity: false)
        memoLanguage = nil
        memoTarget = nil
    }

    /// The reader marked this site "Never translate". A page that is not being
    /// translated has nothing to undo, but an automatic request still waiting
    /// behind an undo is not one this document wants any more.
    func forgetDeferredAutoTranslation() {
        // "Always translate" may also have queued a request while an undo owned
        // the page: the reader's newer "Never" takes it with the automatic one.
        // A tap of their own is not cancelled this way.
        deferredRuleDocument = nil
        deferredRuleFromSite = false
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
        guard !valid.isEmpty, job != nil else { return }
        switch state {
        case .preparing, .translating, .translated:
            // Posted again after a drop: the page wants it after all.
            for id in valid.map(\.id) { droppedWhilePreparing.removeValue(forKey: id) }
            // Changed in place: a copy of the job would give the queue a second
            // owner, and every message would copy its backlog on the main actor.
            job?.queue.enqueue(valid)
            wake?.yield()
        case .idle, .failed:
            return
        }
    }

    /// Queued units that left the near zone: until the engine had them they go
    /// away, and the script posts them again when they come near or, in fill
    /// mode, as far text.
    func drop(ids: [Int], seq: Int = 0) {
        guard !ids.isEmpty, job != nil else { return }
        // Before the snapshot is merged there is nothing in the queue to drop:
        // the id is remembered with the drop's seq, so the snapshot only puts
        // it back when the page withdrew it after that read.
        if state == .preparing {
            for id in ids {
                droppedWhilePreparing[id] = max(seq, droppedWhilePreparing[id] ?? seq)
            }
        }
        let hadVisible = job?.queue.hasVisible ?? false
        // A drop built before a newer post of the same id changes nothing.
        // Changed in place, so the queue's backlog is not copied first.
        job?.queue.drop(ids: ids, seq: seq)
        // The page took its last visible unit away: the visible phase can end
        // now instead of waiting for text that is not coming.
        if hadVisible, !(job?.queue.hasVisible ?? false) { wake?.yield() }
    }

    /// Whether the page withdrew this id for good: it was dropped while the
    /// snapshot was on its way, and the page's own seq says the drop was built
    /// after the read. A drop built before it happened before the page was
    /// read, and the snapshot, which saw the unit again, holds the newer word.
    /// A drop or a read without a seq keeps the older answer: the unit stays
    /// out.
    private func withdrawn(_ id: Int, byRead snapshotSeq: Int) -> Bool {
        guard let dropped = droppedWhilePreparing[id] else { return false }
        guard dropped > 0, snapshotSeq > 0 else { return true }
        return dropped > snapshotSeq
    }

    // MARK: - The job

    /// The test engine is already in hand: the worker runs beside the caller.
    private func runInjected(engine: PageTextTranslating, job id: UUID) async {
        await run(engine: engine, job: id)
    }

    /// The job's one worker. Visible text goes in small chunks so the top of
    /// the page changes first, near text in bigger ones; once nothing around
    /// the viewport is left the rest of the page is asked for and translated
    /// at the lowest priority while the reader reads. Returns when the job
    /// ends, which is what lets Apple's session be handed back.
    private func run(engine: PageTextTranslating, job id: UUID) async {
        guard let stream = wakeStream, isCurrent(id) else { return }
        var reader = stream.makeAsyncIterator()
        var visibleDone = false
        /// Units for the viewport went to the engine, and at least one of them
        /// got a usable answer whose write returned: a page whose visible
        /// answers were all empty, or never reached it, is not a translated
        /// page. What the page then took is its own business: a write it
        /// rejects as stale is sent again by the script, and that text is
        /// translated like any other when it comes back.
        var visibleSeen = false
        var visibleAnswered = false
        /// Text outside the viewport went to the engine while nothing was on
        /// screen to translate, and at least one of it got a usable answer: a
        /// page whose only text came back empty is not a translated page either.
        var nearSeen = false
        var nearAnswered = false
        /// The rest of the page is asked for once per job, when the reader's
        /// own text and the text near it are done.
        var filled = false
        var attempts = 0
        while isCurrent(id) {
            guard job?.id == id else { return }
            let limit = (job?.queue.hasVisible ?? false)
                ? Self.visibleChunk
                : ((job?.queue.hasNear ?? false) ? Self.nearChunk : Self.farChunk)
            // The job stays where it is: copying it first would give its queue
            // a second owner, and every chunk would copy its id set.
            let chunk = self.job?.queue.next(limit: limit) ?? []
            if chunk.isEmpty {
                if !visibleDone {
                    // Nothing visible is left and the chunk that was in flight
                    // has answered: the reader sees a translated page. Near and
                    // far work that follows must not bring the spinner back.
                    // A page that had no text at all stays as it is and waits.
                    let unanswered = visibleSeen ? !visibleAnswered : (nearSeen && !nearAnswered)
                    if unanswered {
                        // The engine had nothing for the page's work: the page
                        // is still its own, so this is not a translation.
                        await fail(.engine, job: id, quiet: job?.quiet ?? false)
                        return
                    }
                    visibleDone = true
                    state = .translated
                }
                if !filled {
                    filled = true
                    // The rest of the page, at the lowest priority: a scroll
                    // finds it already translated. A page that cannot answer
                    // keeps its own text there.
                    try? await script.fill()
                    guard isCurrent(id) else { return }
                    // What fill() posted is already in the queue, with a wake
                    // behind it; a page with nothing left waits as usual.
                    continue
                }
                guard await reader.next() != nil else { return }
                continue
            }
            if !visibleDone { state = .translating }
            let quiet = job?.quiet ?? false
            let first = attempts == 0
            attempts += 1
            // Filled as each group's write returns, so a chunk that writes a
            // group and then throws still counts that group as answered.
            let answers = ChunkAnswers()
            do {
                try await translate(
                    chunk,
                    engine: engine,
                    id: id,
                    language: job?.language ?? "",
                    target: job?.target ?? "",
                    answers: answers
                )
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
                    await fail(failure, job: id, quiet: quiet)
                    return
                }
            }
            // Only the visible lane's answers decide whether the page on
            // screen was translated: a near chunk that landed says nothing
            // about the text the reader is looking at. With nothing visible at
            // all, the near text is the page's only work, so it decides.
            if !visibleDone {
                if chunk.first?.lane == .visible {
                    visibleSeen = true
                    if answers.usable > 0 { visibleAnswered = true }
                } else {
                    nearSeen = true
                    if answers.usable > 0 { nearAnswered = true }
                }
            }
            guard isCurrent(id) else { return }
            if !visibleDone, !(job?.queue.hasVisible ?? false) {
                // The text the page had got no usable answer at all: the page
                // is still its own, so the job did not translate it.
                let unanswered = visibleSeen ? !visibleAnswered : (nearSeen && !nearAnswered)
                if unanswered {
                    await fail(.engine, job: id, quiet: quiet)
                    return
                }
                visibleDone = true
                state = .translated
            }
        }
    }

    /// What one chunk got onto the page: how many of its units came back with a
    /// non-empty translation, from the engine or from the memo, and had their
    /// write return normally. A page that had already changed that text
    /// rejects a good answer and still counts, since the script re-emits that
    /// text as new text; a write that throws does not count, because the page
    /// never took it.
    private final class ChunkAnswers {
        var usable = 0
    }

    /// One chunk: the same text twice is asked for once, the memo answers what
    /// it can at once, and the engine's groups go to the page as they arrive.
    /// A group counts as answered once its write returns, so a chunk that
    /// writes a group and then throws still leaves that group counted, while
    /// one whose write throws counts nothing.
    private func translate(
        _ units: [PageTextUnit],
        engine: PageTextTranslating,
        id: UUID,
        language: String,
        target: String,
        answers: ChunkAnswers
    ) async throws {
        if memoLanguage != language || memoTarget != target {
            memo.removeAll(keepingCapacity: true)
            memoLanguage = language
            memoTarget = target
        }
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
            // Sending is what makes the undo necessary: a write that fails can
            // still have landed in part.
            wroteToPage = true
            _ = try await script.apply(known)
            // Counted only once the write returned: a throw leaves the answer
            // out, so the visible phase does not call a page it never wrote
            // translated. A normal 0 still counts, since the page rejected a
            // stale write and re-emits that text as new text.
            answers.usable += known.count
        }
        // The reader may have shown the original while the memo hits went in.
        guard isCurrent(id) else { return }
        guard !order.isEmpty else { return }
        if memo.count > Self.memoLimit { memo.removeAll(keepingCapacity: true) }

        try await engine.translate(order) { [weak self] group in
            // A restore, a reset or a new page while the engine worked: the
            // late answer belongs to a page that is gone.
            guard let self, self.isCurrent(id) else { return }
            var results: [PageTextResult] = []
            for answer in group {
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
                // the original back rather than looking translated. The undo
                // has to stay on offer for whatever did land.
                self.wroteToPage = true
                _ = try await self.script.apply(results)
                // Only a write that returned counts as answered: a throw
                // leaves the answer out, so a page that never took the visible
                // text is not called translated.
                answers.usable += results.count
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
    /// still finish the download in the background. If the undo cannot reach
    /// text a later chunk wrote, the page keeps offering it.
    private func cancel(job id: UUID) async {
        guard isCurrent(id) else { return }
        let wrote = wroteToPage
        endJob()
        state = .idle
        let document = documentGeneration
        guard let restored = await restorePage() else { return }
        guard document == documentGeneration else { return }
        if !restored, wrote { state = .translated }
    }

    /// A page that stays in its own language ends here, whatever the reason:
    /// the job is over, the page script's observer stops, and the page goes
    /// back to its own text. A manual try says why in the browser's toast; an
    /// automatic one just leaves the page as the reader found it.
    private func fail(_ failure: PageTranslationFailure, job id: UUID, quiet: Bool) async {
        guard isCurrent(id) else { return }
        // A chunk can write a group and then fail: the page may hold
        // translated text that the undo has to be able to take back.
        let wrote = wroteToPage
        endJob()
        state = quiet ? .idle : .failed(failure)
        if !quiet { onFailure?(failure, pageLanguage) }
        // Nothing may have been written, and `restore` answers that at once;
        // it also disconnects the observer a started script put in place.
        let document = documentGeneration
        guard let restored = await restorePage() else { return }
        guard document == documentGeneration else { return }
        // The original did not come back: the row keeps offering it for
        // another try instead of pretending the page is its own again.
        if !restored, wrote { state = .translated }
    }

    /// Puts the page's own text back and answers whether the page said it did.
    /// No job may start while this runs: a restore still moving nodes and a job
    /// writing new ones would share the document, and the restore would put
    /// the page back under the job's writes. Restores run one at a time, each
    /// waiting for the one on the page, so the page stays owned until every
    /// undo has answered. Answers nil when a newer restore, a new job or a new
    /// document has taken the decision over.
    private func restorePage() async -> Bool? {
        restoreGeneration &+= 1
        let token = restoreGeneration
        // Counted from the moment it is queued, not when it reaches the page:
        // the undo on the page clears `restoring` before this one takes over,
        // and a job starting in that gap would write under it.
        pendingRestores += 1
        defer {
            pendingRestores -= 1
            // The page is free: a late start can undo itself, and a translation
            // that waited behind this undo, automatic or the reader's tap, can
            // run.
            if pendingRestores == 0 {
                for waiter in restoreIdleWaiters { waiter.resume() }
                restoreIdleWaiters.removeAll()
                resumeDeferredTranslation()
            }
        }
        // A restore still on the page owns the document: wait for it instead
        // of moving the page beside it.
        while restoring {
            await withCheckedContinuation { continuation in
                waitingRestores.append(continuation)
                // A test seam: the second undo is queued behind the one on the
                // page, still holding it.
                restoreQueued?()
            }
            // A newer restore or a new document took the decision over while
            // this one waited: there is nothing here for it to put back, and
            // the next undo takes the page.
            guard token == restoreGeneration else {
                resumeNextRestore()
                return nil
            }
        }
        restoring = true
        let restored: Bool
        do {
            try await script.restore()
            restored = true
        } catch {
            restored = false
        }
        restoring = false
        // A test seam: the page is nobody's between two undos right here.
        if let gap = restoreGap, !waitingRestores.isEmpty {
            await gap()
        }
        // The next undo may go now that this one is off the page.
        resumeNextRestore()
        // A newer restore owns the state now; this one must not touch it.
        guard token == restoreGeneration else { return nil }
        return restored
    }

    /// Hands the page to the next undo that waited for it, if any.
    private func resumeNextRestore() {
        guard !waitingRestores.isEmpty else { return }
        waitingRestores.removeFirst().resume()
    }

    /// Waits until no undo is queued or on the page, so the caller's own restore
    /// cannot overtake one that is still moving the document.
    private func waitForRestores() async {
        while pendingRestores > 0 {
            await withCheckedContinuation { restoreIdleWaiters.append($0) }
        }
    }

    /// Runs a translation that came while an undo owned the page, automatic or
    /// the reader's own tap. A task, so the undo that let go of the page can
    /// finish its own state change first.
    private func resumeDeferredTranslation() {
        Task { @MainActor [weak self] in
            guard let self else { return }
            defer { self.deferredReplayDone?() }
            // A test seam: the decision is made after this, so a navigation
            // here lands before any job starts.
            if let replay = self.deferredReplay { await replay() }
            let tap = self.deferredTapDocument
            let rule = self.deferredRuleDocument
            let fromSite = self.deferredRuleFromSite
            let document = self.documentGeneration
            self.deferredTapDocument = nil
            self.deferredRuleDocument = nil
            self.deferredRuleFromSite = false
            guard tap != nil || rule != nil else { return }
            // The document the reader asked for is gone: the next one decides
            // for itself, and its rule may be to leave it alone.
            // The reader's own tap wins over a rule request that came after it.
            if let tap, tap == document {
                // The reader asked: a tap translates the page whatever the
                // automatic rules say, as it always does.
                await self.translate()
                return
            }
            guard let rule, rule == document else { return }
            // The rules may have changed while the undo owned the page: a site
            // marked Never, or automatic translation switched off, is not
            // translated by a request queued before that. The reader's own tap
            // above is exempt.
            if let stillApplies = self.deferredAutoStillApplies, !stillApplies() { return }
            if fromSite {
                await self.translateFromRule()
            } else {
                // The reader showed the original of this document meanwhile:
                // the page stays as it is.
                guard !self.autoOptedOut else { return }
                await self.autoTranslate()
            }
        }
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
