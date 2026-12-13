// Adapted from Leo9481's Tara Browser fork (MIT).
import Foundation
import Observation

/// What the open page does when the reader picks a site rule.
enum SiteRulePageAction: Equatable {
    case none
    case translate
    case showOriginal
}

/// What translates a page without the reader's tap: the reader's rules, or the
/// site this tab translated already.
enum PageTranslationTrigger: Equatable {
    /// The site's "Always translate" rule or the switch in Settings.
    case rules
    /// The reader translated a page of this site in this tab, so the site's
    /// next document is translated too, the way Safari keeps translating
    /// within a site.
    case rememberedSite
}

/// Translates the page on screen with the on-device engine, one tab at a time.
///
/// The page script owns the page: what to translate, in which order, how many
/// requests at once and which answers are stale. This type is the text
/// translator it asks plus the per-tab state machine: prepare, recognise the
/// language, open Apple's session, answer every request, stop the spinner when
/// the page says it is ready.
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
    /// The tests wait on this to know a restore has been handled: the undo runs
    /// in a task of its own, so its caller cannot await its answer.
    @ObservationIgnored var onRestoreHandled: (() -> Void)?

    /// How many requests the page may keep with the engine at once. Apple's
    /// session answers one at a time, so two give the page a short queue of its
    /// own without piling work up behind a slow paragraph.
    static let maxInFlight = 2

    @ObservationIgnored private let script: PageTranslationScripting
    /// Only the tests hand a target in; the app takes the one from Settings
    /// when a run starts, so a change there applies to the next page.
    @ObservationIgnored private let target: PageTranslationTarget?
    /// Only the tests hand an engine in; the app's comes from the session host.
    @ObservationIgnored private let engine: PageTextTranslating?
    /// Where the page stands, for the cache's site key: the host of the address
    /// it shows. Nil while it shows nothing, and on a private page, which
    /// keeps nothing in the cache normal pages share.
    @ObservationIgnored var site: () -> String?
    /// The host of the page on screen, private or not: the tab remembers the
    /// site it translated, and a private tab keeps that in memory like anything
    /// else of its own.
    @ObservationIgnored var host: () -> String? = { nil }
    /// The site's own answers, shared by every tab: a reload or another page of
    /// the site costs nothing. Tests hand their own in, the app takes the one
    /// the whole browser shares.
    @ObservationIgnored private let cache: PageTranslationCache
    @ObservationIgnored private let preferences: PreferencesStoring
    /// Whether Apple can do this pair, asked before a session is requested.
    @ObservationIgnored private let availability: PageTranslationAvailability
    /// How long Apple may take to open a session before the run gives up.
    @ObservationIgnored private let sessionTimeout: Duration

    /// The run the page is translating for. Everything that arrives naming an
    /// older run belongs to a page that no longer wants it.
    @ObservationIgnored private var job: Job?
    /// Numbers the runs of this tab, so every one has a token of its own.
    @ObservationIgnored private var lastRun = 0
    /// Ends the run when no session arrives in time.
    @ObservationIgnored private var timeout: Task<Void, Never>?
    /// Keeps Apple's session open for the run: the session is only valid while
    /// the task it was handed to runs.
    @ObservationIgnored private var sessionHold: CheckedContinuation<Void, Never>?
    /// The reader has the find bar up. Its matches can be anywhere on the page,
    /// so a run started while it is open translates the whole page.
    @ObservationIgnored private var isFinding = false
    /// The reader showed the original on this document: automatic translation
    /// stays off until the next one.
    @ObservationIgnored private var autoOptedOut = false
    /// Counts documents, so an answer that arrives after a new one committed
    /// leaves the new document's state alone.
    @ObservationIgnored private var documentGeneration = 0
    /// Whether this document may hold translated text, whoever wrote it: its
    /// own run, or one whose session was cancelled after it wrote and which a
    /// later run picked up. Set before results are sent — a write that fails
    /// can still have landed in part — and kept on the document rather than
    /// the run in hand, since a run picking an already translated page up
    /// writes nothing itself. Show original stays on offer while this is true.
    /// Cleared when the page's own text comes back, and with the document.
    @ObservationIgnored private var documentMayNeedUndo = false
    /// Whether the reader is looking at this page. Apple's session is handed to
    /// the page on screen only, so an automatic request made in a background
    /// tab waits for the tab to come to the front instead of timing out.
    @ObservationIgnored private var isPageOnScreen = true
    /// A run asked for while the page was out of sight. It waits for the tab to
    /// come to the front instead of asking for a session that cannot arrive.
    @ObservationIgnored private var autoTranslationPending = false
    /// What asked for the request waiting for the page to come back: the
    /// reader's tap, the site's rule, or the reader's rules. A deferred run
    /// resumes as what asked for it, so a site rule never becomes the tap that
    /// remembers the site.
    @ObservationIgnored private var pendingRun: RunOrigin = .automatic
    /// The document that asked for it: one that committed since decides for
    /// itself, and its own rule check says what to do.
    @ObservationIgnored private var autoTranslationPendingDocument = 0
    /// The run whose session was cancelled after it wrote, while its page script
    /// still runs in this document. A tab that comes back starts a fresh run
    /// over it: the script's lazy requests would otherwise go unanswered.
    @ObservationIgnored private var orphanedRun: Int?
    /// The tab came back while its run's session was still being cancelled:
    /// that cancellation, landing late, resumes the page at once, since the
    /// return already happened and found nothing to resume.
    @ObservationIgnored private var resumesWhenCancelled = false
    /// The site this tab translated, and the language its page was in. A new
    /// document of the same site is translated again without a tap, the way
    /// Safari keeps translating within a site. Nothing is written down, so a
    /// private tab keeps it as any other does, and it goes with the tab.
    @ObservationIgnored private(set) var rememberedSite: String?
    /// Its language, kept as [PageLanguage.normalized] names it.
    @ObservationIgnored private(set) var rememberedLanguage: String?

    /// What asked for a run. A run deferred while the page was away resumes as
    /// the same kind, so what it may do to the tab's memory does not change
    /// with the wait.
    private enum RunOrigin: Equatable {
        /// The reader's own tap: the run may make the tab remember the site.
        case manual
        /// The site's "Always translate" rule, picked in the menu: it says
        /// nothing about the reader wanting the site translated from then on.
        case rule
        /// The reader's rules or this tab's memory, without a tap.
        case automatic
        /// The return of a tab whose session was cancelled after it wrote: a
        /// fresh run over a script run no translator answers any more.
        case orphan

        /// Nothing on screen asked for it: a page that stays as it is says
        /// nothing, and no toast is shown.
        var isQuiet: Bool { self == .automatic || self == .orphan }
    }

    private struct Job {
        let run: Int
        /// BCP-47 of the page's language.
        var language: String
        let target: String
        /// Automatic translation: a page that stays as it is says nothing.
        let quiet: Bool
        /// Whether this run may make the tab remember the site it translates:
        /// the reader's own tap, or a run the site's memory already asked for.
        /// A run the rules or the switch in Settings started says nothing about
        /// the reader's wish to keep this site translated.
        let remembers: Bool
        /// The engine this run translates with, once Apple's session is open.
        var engine: PageTextTranslating?
        /// The highest request number the page sent this run. The script
        /// numbers its requests upward, so anything at or below it was already
        /// answered and is ignored rather than answered twice.
        var highestRequest = 0
        /// The page took a translation of this run, so the tab's memory of the
        /// site is this run's to set: remembered once, on the first write.
        var remembered = false
        /// The reader dismissed Apple's download: the run ends without a toast.
        var cancelled = false
        /// Why the engine gave up, when it was more than a plain failure: the
        /// page's `ready` says it instead of the generic retry message.
        var failure: PageTranslationFailure?
    }

    init(
        script: PageTranslationScripting,
        target: PageTranslationTarget? = nil,
        engine: PageTextTranslating? = nil,
        site: @escaping () -> String? = { nil },
        host: @escaping () -> String? = { nil },
        cache: PageTranslationCache? = nil,
        preferences: PreferencesStoring = AppServices.preferences,
        availability: @escaping PageTranslationAvailability = { source, target in
            await PageTranslationAvailabilityCheck.status(from: source, to: target)
        },
        sessionTimeout: Duration = .seconds(15)
    ) {
        self.script = script
        self.target = target
        self.engine = engine
        self.site = site
        self.host = host
        self.cache = cache ?? .shared
        self.preferences = preferences
        self.availability = availability
        self.sessionTimeout = sessionTimeout
    }

    /// The language this run translates into: the one chosen in Settings.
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
        guard isWebPage(url) else { return false }
        guard rule != .never else { return false }
        return rule == .always || autoEnabled
    }

    /// A page the translator may act on: a web page, not a file or an error page.
    static func isWebPage(_ url: URL?) -> Bool {
        guard let url else { return false }
        return ["http", "https"].contains(url.scheme?.lowercased() ?? "")
    }

    /// What translates the document at [url] without the reader's tap, if
    /// anything does: the reader's rules, or the site this tab translated
    /// already. A site marked "Never translate" is never translated by itself.
    func autoTranslation(rule: SiteTranslationRule, autoEnabled: Bool, url: URL?) -> PageTranslationTrigger? {
        if Self.shouldAutoTranslate(rule: rule, autoEnabled: autoEnabled, url: url) {
            return .rules
        }
        guard rule != .never, Self.isWebPage(url), let pageHost = url?.host?.lowercased(),
              pageHost == rememberedSite else { return nil }
        return .rememberedSite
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
            // Preparing included: a run that has not written anything yet must
            // not go on to translate a page the reader said no to.
            case .preparing, .translating, .translated: return .showOriginal
            case .idle, .failed: return .none
            }
        case .default:
            return .none
        }
    }

    /// A run is on its way: the row shows a spinner and a second tap cancels.
    var isWorking: Bool {
        state == .preparing || state == .translating
    }

    /// A run asked for while the page was out of sight waits for the tab to
    /// come to the front. The row shows nothing for it; its document decides
    /// again when the tab is back.
    var isWaitingForScreen: Bool {
        autoTranslationPending
    }

    // MARK: - The row

    /// Collects the page's text, recognises its language and starts a run. The
    /// session host takes over once Apple's session arrives.
    func translate() async {
        await start(.manual)
    }

    /// The site's "Always translate" rule asked for the page, not the reader.
    /// It starts the same run a tap does, but says nothing about the reader
    /// wanting the site translated from then on.
    func translateFromRule() async {
        await start(.rule)
    }

    /// The same on the reader's behalf rather than their tap: a page that
    /// cannot be translated just stays as it is, without a toast. [trigger]
    /// says what asked for it: the rules translate whatever the page's
    /// language is, while a site this tab translated is only translated in
    /// the language the reader translated it in.
    func autoTranslate(trigger: PageTranslationTrigger = .rules) async {
        // A remembered site keeps being remembered by its own runs: that is
        // what carries the translation on to its next page without a tap.
        await start(.automatic, trigger: trigger)
    }

    /// The tab came to the front. A translation the rules asked for while the
    /// page was in the background starts here, the way Android does it: its
    /// session could not have been opened off screen. [autoTranslation] asks
    /// the reader's rules and the tab's memory again: they may have changed
    /// while the page was away, and this document's answer is the one that
    /// counts.
    func pageDidBecomeActive(autoTranslation: @escaping @MainActor () -> PageTranslationTrigger?) {
        guard !isPageOnScreen else { return }
        isPageOnScreen = true
        // A session cancelled after the page took its text left the script
        // running a run no translator answers any more, so its lazy requests
        // went nowhere. A fresh quiet run picks the page up here, under a
        // number the page replaces the old run with; the cache answers what was
        // already written at once, and Show original stays until it tells.
        if orphanedRun != nil, state == .translated, job == nil {
            resumeOrphanedRun()
            return
        }
        // A run still in hand on return may yet see its session's
        // cancellation from leaving; that late cancellation picks the page up.
        resumesWhenCancelled = job != nil
        guard autoTranslationPending else { return }
        autoTranslationPending = false
        let pending = pendingRun
        pendingRun = .automatic
        // The request belongs to the document that made it: one that committed
        // since was dropped by `reset`, and its own rule check decides for it.
        guard autoTranslationPendingDocument == documentGeneration else { return }
        let document = documentGeneration
        Task { @MainActor [weak self] in
            // The rules are asked when the request is taken up, not when it
            // was made: the reader may have switched automatic translation off
            // in between, the site's memory may have ended, and the page may
            // have moved on.
            guard let self, self.documentGeneration == document else { return }
            switch pending {
            case .manual:
                // The reader's tap is not the rules' to re-ask: it goes on as
                // the reader asked, on the page they are looking at now.
                await self.translate()
            case .rule:
                // The site's rule is the reader's pick for this site, and it
                // goes on as a rule run: never as the tap that remembers it.
                await self.translateFromRule()
            case .automatic, .orphan:
                guard let trigger = autoTranslation() else { return }
                await self.autoTranslate(trigger: trigger)
            }
        }
    }

    /// Whether the page this translator belongs to is the tab on screen, set
    /// before its web view can finish loading: a tab woken beside the one in
    /// front is out of sight from its first document, and its automatic run
    /// waits for the reader to look at it. Apple's session belongs to the page
    /// in front, so asking for one off screen would take it from that page.
    func pageWillLoad(onScreen: Bool) {
        isPageOnScreen = onScreen
    }

    /// The tab went to the back: a run it still has ends with its session, and
    /// an automatic request waits for the page to be looked at again.
    func pageDidLeaveScreen() {
        isPageOnScreen = false
        resumesWhenCancelled = false
    }

    /// The reader opened find on this page. A match can be anywhere on it, so
    /// the run in progress goes on to translate the whole page instead of the
    /// part on screen; a page that cannot be made eager is left as it was,
    /// since this is a convenience and never a reason to end a run.
    func findInPageOpened() {
        isFinding = true
        guard let job, job.engine != nil else { return }
        Task { @MainActor [weak self] in
            await self?.translateWholePage(run: job.run)
        }
    }

    /// The find bar is gone: a later run is lazy again, translating what the
    /// reader has in front of them and letting the rest wait.
    func findInPageClosed() {
        isFinding = false
    }

    private func translateWholePage(run: Int) async {
        guard isCurrent(run), job?.engine != nil else { return }
        _ = try? await script.eager()
    }

    private func start(_ origin: RunOrigin, trigger: PageTranslationTrigger = .rules) async {
        let quiet = origin.isQuiet
        let remembers = origin == .manual || (origin == .automatic && trigger == .rememberedSite)
        // The reader showed the original of this document: automatic
        // translation must not put it back, even when a page that was still
        // loading asked after the undo answered. A tap, a rule, and a run
        // picking up a page that was already translated are not affected.
        if origin == .automatic, autoOptedOut { return }
        switch state {
        case .idle, .failed:
            break
        case .preparing, .translating:
            // Already being translated: a second tap is the row's own "show
            // original".
            return
        case .translated:
            // A translated page is only started over by the return of a tab
            // whose session ended mid-run: the page's script still runs, and
            // the cache makes what was already written instant.
            guard origin == .orphan, job == nil else { return }
        }
        // A background tab has no session to translate with, so the run waits
        // for the reader to look at the page instead of asking for one that
        // cannot arrive.
        if quiet, !isPageOnScreen {
            // A page that was already picked up keeps its translated text and
            // its orphan marker: the next look retries it, whatever the rules
            // say.
            if origin == .orphan {
                state = .translated
                return
            }
            autoTranslationPending = true
            autoTranslationPendingDocument = documentGeneration
            pendingRun = .automatic
            return
        }
        // The reader asked again: the page may be translated once more.
        if !quiet { autoOptedOut = false }
        endRun()
        state = .preparing
        pageLanguage = nil
        let run = beginRun(quiet: quiet, remembers: remembers)
        let target = currentTarget
        // The wait starts now, not only once a session is asked for: a page
        // script that never answers, or an availability check that never comes
        // back, would otherwise leave the row on "Cancel translation" with no
        // session coming and nothing to end the run. A manual try then says
        // why in the browser's toast instead of doing nothing at all.
        startTimeout(run: run, quiet: quiet)

        let preparation: PageTranslationPreparation
        do {
            preparation = try await script.prepare()
        } catch {
            await fail(.engine, run: run, quiet: quiet)
            return
        }
        // Show original or a new document while the script was still reading
        // the page: the late answer belongs to a page nobody is waiting for.
        guard isCurrent(run) else { return }

        guard let language = PageLanguage.detect(sample: preparation.sample, declared: preparation.language) else {
            await fail(.unknownLanguage, run: run, quiet: quiet)
            return
        }
        pageLanguage = PageLanguage.displayName(for: language.identifier)
        // Within a site: only a page in the language the reader translated is
        // translated again. A page of the same site in another language is
        // left alone, as Safari leaves it; "en" covers "en-US", while
        // "zh-Hans" and "zh-Hant" stay apart.
        if trigger == .rememberedSite {
            guard let rememberedLanguage,
                  PageLanguage.isSameLanguage(language.identifier, rememberedLanguage) else {
                await fail(.sameLanguage, run: run, quiet: true)
                return
            }
        }
        // Same language: the page stays exactly as it is.
        guard !PageLanguage.isSame(language, as: target) else {
            await fail(.sameLanguage, run: run, quiet: quiet)
            return
        }
        guard var started = job, started.run == run else { return }
        started.language = language.identifier
        job = started
        // Nothing to translate: no session is worth opening, and the page
        // stays as it is. A page the cancelled run already wrote stays
        // translated: the return of its tab is not an undo.
        guard preparation.count > 0 else {
            if quiet || origin == .orphan || documentMayNeedUndo {
                endRun()
                state = (origin == .orphan || documentMayNeedUndo) ? .translated : .idle
                return
            }
            // The reader tapped on a page the script found no text on (an
            // image, a file viewer, a page whose text is all excluded): the
            // run cannot start, so it says so in the browser's notice instead
            // of closing the menu on a page that did not change.
            await fail(.engine, run: run, quiet: false)
            return
        }

        if let engine {
            // A test engine is there already: no session to wait for.
            await startRun(engine: engine, run: run)
            return
        }

        // Apple answers first: a pair it will never do fails here instead of
        // leaving the spinner up until the reader gives up.
        let status = await availability(
            Locale.Language(identifier: language.identifier),
            Locale.Language(identifier: target.languageCode)
        )
        guard isCurrent(run) else { return }
        guard status != .unsupported else {
            await fail(.unsupportedPair, run: run, quiet: quiet)
            return
        }
        // The reader may have left the tab while Apple was being asked. A
        // session belongs to the page on screen: asking for one here would
        // leave a background tab waiting for a session that cannot arrive, and
        // a timeout would have nothing left to restart. The run waits for the
        // tab to come back instead, as a background automatic run does.
        guard isPageOnScreen else {
            endRun()
            // A run over a page this document already translated keeps its
            // text and its orphan marker: the next look picks it up again,
            // whatever the rules say.
            if origin == .orphan {
                state = .translated
                orphanedRun = run
                return
            }
            state = .idle
            // The run resumes as what asked for it: a site rule stays a rule
            // run, so it never becomes the tap that remembers the site.
            pendingRun = origin
            autoTranslationPending = true
            autoTranslationPendingDocument = documentGeneration
            return
        }
        request = PageTranslationRequest(id: UUID(), source: language.identifier, target: target.languageCode)
    }

    /// The session host hands Apple's session over. The session is only valid
    /// while the closure that called this runs, so this stays until the run
    /// ends and the session with it. [requestID] is the request the host opened
    /// the session for: a session that reaches this after a newer run published
    /// its request is not this run's, so it must not consume it.
    ///
    /// Answers whether the session was taken. The host only ends the reads of
    /// a session it got, so a refused one never stops the run in progress.
    ///
    /// A session cancelled by the page leaving the screen ends its run: the
    /// text written so far stays, and the page's own row offers the undo.
    @available(iOS 18.0, *)
    @discardableResult
    func resume(with engine: PageTextTranslating, requestID: UUID) async -> Bool {
        guard let job, job.engine == nil,
              let request = self.request, requestID == request.id else { return false }
        timeout?.cancel()
        timeout = nil
        await startRun(engine: engine, run: job.run)
        guard isCurrent(job.run) else { return true }
        await holdSession(for: job.run)
        return true
    }

    /// Back to the page as it was written. On this document automatic
    /// translation stays off: the reader said no once, and the tab stops
    /// translating the site by itself, as Safari does. A run still preparing
    /// ends here too: nothing it started may reach the page afterwards.
    func showOriginal() async {
        autoOptedOut = true
        forgetRememberedSite()
        endRun()
        // A retry on the same document starts a run of its own, numbered after
        // this one: the state it is in is not this restore's to change.
        let document = documentGeneration
        let operation = lastRun
        let restored = await restorePage()
        // A new document while the page was restored has its own state.
        guard document == documentGeneration, operation == lastRun else {
            onRestoreHandled?()
            return
        }
        // The translated text is still on the page when the undo failed: say
        // so, so the row keeps offering Show original for another try.
        state = restored ? .idle : .translated
        onRestoreHandled?()
    }

    /// WebKit put this document back from its back/forward cache: it came back
    /// with the translated text and the script state that wrote it, while the
    /// tab around it has moved on. The document starts over, and its script is
    /// asked for the page's own text again, so the automatic rules can
    /// translate it from the cache almost at once.
    func resetForRestoredDocument(host: String?) async {
        reset(host: host)
        let document = documentGeneration
        let operation = lastRun
        let restored = await restorePage()
        // A document that committed while the page was restored has its own
        // state to answer for, and so does a run the reader or a route started
        // meanwhile: the undo's answer must not write over it.
        guard document == documentGeneration, operation == lastRun else { return }
        // The document may still hold the translated text it went away with:
        // Show original is offered again for another try.
        state = restored ? .idle : .translated
        documentMayNeedUndo = !restored
    }

    /// A new document: nothing on it is translated. No call into the page: the
    /// world holding the translation went with the old document. What the site
    /// already had translated stays in the cache: the next page of the site,
    /// and the same page reloaded or reached with Back, is answered at once.
    ///
    /// [host] is the site the new document is on. A document of another site
    /// ends the tab's memory of translating the last one, the way Safari stops
    /// translating when the reader leaves the site. Nil means the site is not
    /// known yet (a page going to sleep): what the tab remembers stays.
    func reset(host: String? = nil) {
        documentGeneration &+= 1
        endRun()
        state = .idle
        pageLanguage = nil
        autoOptedOut = false
        autoTranslationPending = false
        pendingRun = .automatic
        documentMayNeedUndo = false
        if let host, host.lowercased() != rememberedSite {
            forgetRememberedSite()
        }
    }

    /// The reader showed the original, or left the site: this tab translates
    /// no site by itself any more.
    private func forgetRememberedSite() {
        rememberedSite = nil
        rememberedLanguage = nil
    }

    /// The page moved to another address within its own document, without a
    /// new one loading (a SPA route). A translated page needs nothing: the page
    /// script feeds its new text to the run already going. A page that is not
    /// translated starts only for a reason the reader's rules or its own site
    /// give, and only if the reader did not show the original on this document.
    func routeChanged(trigger: PageTranslationTrigger?) async {
        switch state {
        case .idle, .failed: break
        case .preparing, .translating, .translated: return
        }
        guard let trigger, !autoOptedOut else { return }
        await autoTranslate(trigger: trigger)
    }

    // MARK: - What the page asks

    /// A `translate` message: the page wants these texts. Every index is
    /// answered exactly once — with the translation, or with nil when the
    /// engine had none — since an unanswered index holds the page's pump.
    /// [site] is the host the message's own frame posted from: the web view's
    /// address can already be the next document's while a navigation is in
    /// flight, which would key the cache by the wrong site.
    func receive(_ ask: PageTranslationTextRequest, site: String?) {
        guard var job, job.run == ask.run, let engine = job.engine else { return }
        switch state {
        case .preparing, .translating, .translated:
            break
        case .idle, .failed:
            return
        }
        // The script numbers its requests upward, so one at or below the last
        // it sent was already taken: the page sent it once.
        guard ask.request > job.highestRequest else { return }
        job.highestRequest = ask.request
        self.job = job
        let run = job.run
        // The pair is read now: the cache is keyed by it, and a run that ends
        // while the answers come names its own pair, not the next run's.
        let source = job.language
        let target = job.target
        // A private page keeps nothing in the cache the other tabs share, and
        // a frame that names no site has none to key an answer by.
        let cacheSite = self.site() == nil ? nil : site
        Task { @MainActor [weak self] in
            await self?.answer(ask, engine: engine, run: run, source: source, target: target, site: cacheSite)
        }
    }

    /// The page says every unit it had on screen is answered: the spinner stops
    /// here, and a page the engine had nothing for goes back to its own text.
    /// A page with nothing on screen to translate is not a failure: its run
    /// goes on for the rest of the page.
    func receive(_ ready: PageTranslationReady) {
        guard let job, ready.run == job.run else { return }
        switch state {
        case .preparing, .translating:
            break
        case .idle, .failed, .translated:
            return
        }
        timeout?.cancel()
        timeout = nil
        if ready.translated > 0 {
            state = .translated
            return
        }
        if ready.failed > 0 {
            let run = job.run
            let quiet = job.quiet
            // Why the engine gave up, when it said something more specific
            // than "it failed": an unsupported pair keeps its own message.
            let reason = job.failure ?? .engine
            // The reader dismissed Apple's download: nothing went wrong, so
            // the page goes back quietly with no toast.
            if job.cancelled {
                endRun()
                state = .idle
                // The undo belongs to this run on this document: a retry that
                // started before the task runs owns the page's script now, and
                // restoring would stop it.
                let document = documentGeneration
                let operation = lastRun
                Task { @MainActor [weak self] in
                    guard let self, self.documentGeneration == document, self.lastRun == operation else { return }
                    _ = await self.restorePage()
                }
                return
            }
            Task { @MainActor [weak self] in
                await self?.fail(reason, run: run, quiet: quiet)
            }
            return
        }
        // Nothing on screen needed translating (an image-only viewport, say):
        // the spinner still stops, and the run goes on for the rest of the page
        // the script is still pumping.
        state = .translated
    }

    // MARK: - One request

    /// Translates one request and hands the answers back as they come. The page
    /// gets one `deliver` per group the engine finishes with, and nil for every
    /// index the engine did not answer, so its pump never waits on one the
    /// app forgot. A text the site already had translated is answered without
    /// the engine, and the same text inside the request is translated once.
    private func answer(
        _ ask: PageTranslationTextRequest,
        engine: PageTextTranslating,
        run: Int,
        source: String,
        target: String,
        site pageSite: String?
    ) async {
        var answered = Set<Int>()
        /// The distinct texts to ask for, and every index of the request each
        /// one stands for: the same text is translated once, but each index
        /// gets its own answer.
        var order: [String] = []
        var waiting: [String: [Int]] = [:]
        var known: [(index: Int, text: String?)] = []
        for (index, text) in ask.texts.enumerated() {
            if text.isEmpty {
                known.append((index, nil))
                answered.insert(index)
            } else if let done = cache.translation(for: text, site: pageSite, source: source, target: target) {
                known.append((index, done))
                answered.insert(index)
            } else {
                if waiting[text] == nil { order.append(text) }
                waiting[text, default: []].append(index)
            }
        }
        if !known.isEmpty {
            // A run that ended while the cache was read must not claim the
            // page's text as written: the next run's undo is not this answer's
            // to offer.
            guard isCurrent(run) else { return }
            documentMayNeedUndo = true
            do {
                try await deliver(known, run: run, request: ask.request)
            } catch {
                // The page could not take an answer: it keeps waiting for it,
                // so the run ends and the page goes back to its own text.
                await fail(.engine, run: run, quiet: job?.quiet ?? false)
                return
            }
        }
        guard !order.isEmpty, isCurrent(run) else { return }
        do {
            try await engine.translate(order) { [weak self] group in
                // A restore, a reset or a new run while the engine worked: the
                // late answer belongs to a page that is gone.
                guard let self, self.isCurrent(run) else { throw PageTranslationCancelled() }
                var items: [(index: Int, text: String?)] = []
                for answer in group {
                    guard order.indices.contains(answer.index) else { continue }
                    let original = order[answer.index]
                    // No answer for this text: leave it as the page has it.
                    guard !answer.text.isEmpty else { continue }
                    self.cache.store(answer.text, for: original, site: pageSite, source: source, target: target)
                    for index in waiting[original] ?? [] where !answered.contains(index) {
                        answered.insert(index)
                        items.append((index, answer.text))
                    }
                }
                guard !items.isEmpty else { return }
                // Sending is what makes the undo necessary: a write that fails
                // can still have landed in part.
                self.documentMayNeedUndo = true
                try await self.deliver(items, run: run, request: ask.request)
            }
        } catch {
            // A page WebKit cannot hand the answers to: no retry, the run ends
            // so the page goes back instead of waiting on them forever.
            if error is PageDeliveryFailed {
                await fail(.engine, run: run, quiet: job?.quiet ?? false)
                return
            }
            switch failure(for: error) {
            case .none:
                if state == .translated {
                    // The page already said it was done — an image-only
                    // viewport posts its one `ready` before Apple's sheet
                    // appears — so no second `ready` will end the run: it ends
                    // here, quietly.
                    await endCancelled(run: run)
                } else {
                    // Apple's download was dismissed: the page's own `ready`
                    // says the run failed, and the browser stays quiet about
                    // it.
                    markCancelled(run: run)
                }
            // Kept for `ready`: an unsupported pair says so instead of the
            // generic failure.
            case .some(let reason): markFailure(reason, run: run)
            }
        }
        // Every index is answered, the ones the engine left out with nil: the
        // page can go on to its next request instead of waiting for them.
        guard isCurrent(run) else { return }
        let missing = ask.texts.indices.filter { !answered.contains($0) }
        if !missing.isEmpty {
            do {
                try await deliver(missing.map { (index: $0, text: nil) }, run: run, request: ask.request)
            } catch {
                await fail(.engine, run: run, quiet: job?.quiet ?? false)
                return
            }
        }
    }

    /// Hands one group of answers to the page. A page that went away gets
    /// nothing: the run it belonged to is over. A page WebKit cannot hand the
    /// answers to throws instead: the run must end, since the page keeps
    /// waiting for indices it will never see.
    private func deliver(_ items: [(index: Int, text: String?)], run: Int, request: Int) async throws {
        guard isCurrent(run), !items.isEmpty else { return }
        let written: Int
        do {
            written = try await script.deliver(run: run, request: request, items: items)
        } catch {
            throw PageDeliveryFailed()
        }
        // The page really took a translation: that is what makes the tab
        // translate the site by itself from then on. A run that failed before
        // the page took anything leaves the site as the reader found it.
        guard written > 0 else { return }
        rememberPage(run: run)
    }

    // MARK: - The run

    /// Starts a run under a token of its own. The token is what an answer is
    /// checked against: everything from an older run is ignored.
    private func beginRun(quiet: Bool, remembers: Bool) -> Int {
        lastRun += 1
        job = Job(
            run: lastRun,
            language: "",
            target: currentTarget.languageCode,
            quiet: quiet,
            remembers: remembers,
            engine: engine
        )
        return lastRun
    }

    /// Starts the page's pump for this run. The engine is in place first, so a
    /// request the page posts while `begin` is still on its way is answered
    /// with this run's session.
    private func startRun(engine: PageTextTranslating, run: Int) async {
        guard isCurrent(run) else { return }
        // The session is here: nothing is waiting on Apple any more.
        timeout?.cancel()
        timeout = nil
        job?.engine = engine
        state = .translating
        do {
            try await script.begin(run: run, maxInFlight: Self.maxInFlight)
            // The find bar was already up when the run began: it has to cover
            // the whole page, since a match can be anywhere on it.
            if isFinding { await translateWholePage(run: run) }
        } catch {
            await fail(.engine, run: run, quiet: job?.quiet ?? false)
        }
    }

    /// The tab remembers the site it translated, so its next document is
    /// translated without a tap, as Safari does. Only the first write the page
    /// confirmed of a run the reader asked for sets it: a run the rules or the
    /// settings started says nothing about the reader's wish to keep the site
    /// translated, and one cancelled or failed before a write leaves it alone.
    /// Nothing is written down: the memory goes with the tab, and a private tab
    /// keeps it like any other.
    private func rememberPage(run: Int) {
        guard var job, job.run == run, job.remembers, !job.remembered else { return }
        guard let pageHost = host()?.lowercased(), !pageHost.isEmpty else { return }
        job.remembered = true
        self.job = job
        rememberedSite = pageHost
        rememberedLanguage = PageLanguage.normalized(job.language)
    }

    /// The reader said this site is never translated: the tab also stops
    /// translating it by itself, in whatever state the page on screen is. Only
    /// the memory goes: a page that needs Show original keeps it.
    func forgetRememberedSite(forHost host: String?) {
        guard let host = host?.lowercased(), !host.isEmpty, host == rememberedSite else { return }
        forgetRememberedSite()
    }

    /// Apple shows its download sheet only after the session host ran its
    /// closure. No session by now means none is coming, so the page stops
    /// waiting instead of spinning until the reader gives up.
    ///
    /// It is started when the run starts, so it also covers a page script that
    /// never answers and an availability check that never comes back: until
    /// the run reaches `translating` nothing else would end it.
    private func startTimeout(run: Int, quiet: Bool) {
        timeout?.cancel()
        timeout = Task { @MainActor [weak self] in
            guard let self else { return }
            try? await Task.sleep(for: self.sessionTimeout)
            guard !Task.isCancelled, self.isCurrent(run),
                  self.request != nil || self.state == .preparing else { return }
            await self.fail(.engine, run: run, quiet: quiet)
        }
    }

    /// Keeps the session's task alive for the run: the session is only valid
    /// while the closure that opened it runs, so this ends when the run does.
    private func holdSession(for run: Int) async {
        await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                guard isCurrent(run), sessionHold == nil else {
                    continuation.resume()
                    return
                }
                sessionHold = continuation
            }
        } onCancel: {
            // The page left the screen: its session went with it, and the run
            // must not let go of the session before its reads are over.
            Task { @MainActor [weak self] in
                guard let self else { return }
                // A batch read still in Apple's stream may step the session
                // again when it comes back: it is ended and waited for first,
                // since the view that owns the session is on its way out.
                await self.job?.engine?.endSessionReads()
                self.sessionWasCancelled(run: run)
            }
        }
    }

    /// The page left the screen mid-run. The run ends without a call into the
    /// page: nothing may write to a page that is no longer there to be seen.
    /// A run that wrote nothing leaves nothing to undo, so the next eligible
    /// route on this document may start a run of its own. One that wrote keeps
    /// its script run in hand: the return of its tab starts a fresh run over
    /// it, since its lazy requests now have no translator behind them.
    private func sessionWasCancelled(run: Int) {
        guard isCurrent(run) else { return }
        // The document may hold translated text from this run, or from the one
        // it picked up: either way the undo has to be on offer.
        let mayNeedUndo = documentMayNeedUndo
        endRun()
        switch state {
        case .preparing, .translating, .translated:
            state = mayNeedUndo ? .translated : .idle
        case .idle, .failed:
            break
        }
        if mayNeedUndo, state == .translated {
            orphanedRun = run
            // The cancellation can land after the tab already came back, when
            // pageDidBecomeActive found nothing to resume: the page is in front
            // of the reader, so it is picked up now instead of at the next
            // return.
            if isPageOnScreen, resumesWhenCancelled { resumeOrphanedRun() }
        }
    }

    /// Starts a fresh quiet run over a script run whose session was cancelled
    /// after it wrote, under a number the page replaces the old run with. The
    /// cache answers what was already written at once.
    private func resumeOrphanedRun() {
        resumesWhenCancelled = false
        let document = documentGeneration
        Task { @MainActor [weak self] in
            // The page may have gone again, or a new run taken over, while
            // this waited: the orphan is then still this tab's to resume.
            guard let self, self.documentGeneration == document, self.isPageOnScreen,
                  self.orphanedRun != nil, self.state == .translated, self.job == nil else { return }
            // The orphan marker goes with the run that picks the page up, not
            // before it: a run that ends up deferred leaves it for the next
            // look.
            await self.start(.orphan)
        }
    }

    /// Ends a run the reader cancelled after the page already said it was
    /// done: no second `ready` is coming, so the page goes back here. A write
    /// the undo cannot take back keeps Show original on offer.
    private func endCancelled(run: Int) async {
        guard isCurrent(run) else { return }
        let mayNeedUndo = documentMayNeedUndo
        endRun()
        let document = documentGeneration
        let operation = lastRun
        let restored = await restorePage()
        guard document == documentGeneration, operation == lastRun else {
            onRestoreHandled?()
            return
        }
        state = (!restored && mayNeedUndo) ? .translated : .idle
        onRestoreHandled?()
    }

    /// Why the engine gave up, or nil when the reader dismissed Apple's own
    /// download view: that is not a failure and is not reported.
    private func failure(for error: Error) -> PageTranslationFailure? {
        if error is PageTranslationCancelled || error is CancellationError { return nil }
        if error is PageTranslationUnsupportedPair { return .unsupportedPair }
        return .engine
    }

    /// The reader dismissed the download: the page's own `ready` ends the run
    /// quietly instead of the browser reporting a failure.
    private func markCancelled(run: Int) {
        guard var job, job.run == run else { return }
        job.cancelled = true
        self.job = job
    }

    /// Keeps what the engine said about this run, so the page's own `ready` can
    /// say it instead of the generic failure. A plain engine error is what
    /// `ready` says anyway, so it is not kept.
    private func markFailure(_ failure: PageTranslationFailure, run: Int) {
        guard failure != .engine, var job, job.run == run else { return }
        job.failure = failure
        self.job = job
    }

    /// A page that stays in its own language ends here, whatever the reason:
    /// the run is over, the page script's observers stop, and the page goes
    /// back to its own text. A manual try says why in the browser's toast; an
    /// automatic one just leaves the page as the reader found it.
    private func fail(_ failure: PageTranslationFailure, run: Int, quiet: Bool) async {
        guard isCurrent(run) else { return }
        // A run can write a group and then fail, or pick up a document that
        // already has its text: either way the page may hold translated text
        // that the undo has to be able to take back.
        let mayNeedUndo = documentMayNeedUndo
        let language = pageLanguage
        endRun()
        state = quiet ? .idle : .failed(failure)
        if !quiet { onFailure?(failure, language) }
        // Nothing may have been written, and the page answers that at once; it
        // also disconnects the observers a started script put in place.
        //
        // A reader who retries on this document starts a run numbered after
        // this one: what this restore answers is not the retry's state to
        // change, whatever it says.
        let document = documentGeneration
        let operation = lastRun
        let restored = await restorePage()
        guard document == documentGeneration, operation == lastRun else {
            onRestoreHandled?()
            return
        }
        // The original did not come back: the row keeps offering it for another
        // try instead of pretending the page is its own again.
        if !restored, mayNeedUndo { state = .translated }
        onRestoreHandled?()
    }

    /// Puts the page's own text back and answers whether the page said it did.
    /// The document needs no undo once it has its own text again.
    private func restorePage() async -> Bool {
        let document = documentGeneration
        let operation = lastRun
        do {
            try await script.restore()
            // A run that started while the undo was on its way may have
            // written since: the page needs an undo again, and this one's
            // answer is not the last word on it.
            if document == documentGeneration, operation == lastRun {
                documentMayNeedUndo = false
            }
            return true
        } catch {
            return false
        }
    }

    /// Stops the run. Later answers from it name a token no longer in hand, and
    /// the page script ignores the ones that reach it after its own restore.
    private func endRun() {
        timeout?.cancel()
        timeout = nil
        job = nil
        request = nil
        orphanedRun = nil
        releaseSession()
    }

    private func releaseSession() {
        guard let sessionHold else { return }
        self.sessionHold = nil
        sessionHold.resume()
    }

    private func isCurrent(_ run: Int) -> Bool {
        job?.run == run
    }
}
