import XCTest
import Translation
import UIKit
import WebKit

@testable import ZenCompanion

/// Long enough that the recogniser is sure, and in the test's own language.
private let englishSample = "This page is written in English and talks about a great many different things."

/// A test fixture that waits for the test. Teardown lets it go, so a call held
/// in it can reach its own end instead of staying suspended.
@MainActor
private protocol ReleasableFixture {
    func release()
}

/// A one-way flag, so a test can wait a bounded time for work it started in a
/// task of its own instead of awaiting a call that may never return.
@MainActor
private final class CompletionFlag {
    var isSet = false
}

/// An availability check that holds its answer until the test lets it go, so
/// the reader can leave the tab while Apple is still being asked about the
/// pair.
@MainActor
private final class HeldAvailability {
    private(set) var entered = false
    private var released = false
    private var gate: CheckedContinuation<Void, Never>?

    func status() async -> PageTranslationAvailabilityStatus {
        entered = true
        if !released {
            await withCheckedContinuation { gate = $0 }
        }
        return .installed
    }

    func release() {
        released = true
        gate?.resume()
        gate = nil
    }
}

/// A gate a test opens when it wants the work held on it to go on. A release
/// that arrives before the work registered itself still counts: the work finds
/// the gate already open and goes on at once.
@MainActor
private final class HeldGate {
    private(set) var entered = false
    private var released = false
    private var gate: CheckedContinuation<Void, Never>?

    func wait() async {
        entered = true
        if !released {
            await withCheckedContinuation { gate = $0 }
        }
    }

    func release() {
        released = true
        gate?.resume()
        gate = nil
    }
}

/// An answer stream that counts the steps taken in it and, like an iterator
/// that does not look at cancellation, keeps answering when the read that
/// steps it was cancelled.
@available(iOS 18.0, *)
private final class CountingAnswers: AsyncSequence, @unchecked Sendable {
    typealias Element = AppleBatchAnswers.Answer

    private var answers: [AppleBatchAnswers.Answer]
    private(set) var steps = 0

    init(_ answers: [AppleBatchAnswers.Answer]) {
        self.answers = answers
    }

    struct Iterator: AsyncIteratorProtocol {
        let sequence: CountingAnswers

        mutating func next() async throws -> AppleBatchAnswers.Answer? {
            sequence.steps += 1
            guard !sequence.answers.isEmpty else { return nil }
            return sequence.answers.removeFirst()
        }
    }

    func makeAsyncIterator() -> Iterator {
        Iterator(sequence: self)
    }
}

/// A clock the cache tests move forward, so a ten-minute expiry costs no wait.
/// Seconds that only move forward, like the monotonic clock the cache reads.
private final class CacheClock {
    var now: TimeInterval = 0
}

/// Collects what Apple's batch reader handed over, since the groups it takes
/// are tuples and cannot be compared directly.
@MainActor
private final class DeliveredGroups {
    private(set) var groups: [[Int: String]] = []

    var count: Int { groups.count }

    func record(_ group: [(index: Int, text: String)]) {
        var byIndex: [Int: String] = [:]
        for item in group { byIndex[item.index] = item.text }
        groups.append(byIndex)
    }
}

private extension PageTranslator {
    /// The real runner reads the site from the frame that posted the message;
    /// these fixtures post from the site their translator names.
    func receive(_ ask: PageTranslationTextRequest) {
        receive(ask, site: "example.com")
    }
}

@MainActor
final class PageTranslatorTests: XCTestCase {
    // MARK: - Fakes

    /// The page side: answers the three calls the app makes and remembers what
    /// it was asked, so a test can check the run tokens and the answers.
    @MainActor
    private final class FakeScript: PageTranslationScripting {
        var language: String? = "en"
        var sample = englishSample
        var count = 3

        private(set) var prepareCount = 0
        private(set) var begins: [(run: Int, maxInFlight: Int)] = []
        private(set) var restores = 0
        /// Every pair the app handed the page, in the order it arrived.
        private(set) var deliveries: [(run: Int, request: Int, index: Int, text: String?)] = []
        /// How often the app asked for the whole page instead of the part on
        /// screen.
        private(set) var eagers = 0

        var failsPrepare = false
        var failsBegin = false
        var failsRestore = false
        /// The page cannot take an answer: WebKit threw on the way in.
        var failsDeliver = false
        /// The page cannot be made eager: the reader's run must go on anyway.
        var failsEager = false
        /// Holds `prepare()` until the test lets it go, so a navigation can
        /// land while the page is still being read.
        var holdsPrepare = false
        /// Holds `restore()` until the test lets it go, so a retry can start
        /// while the undo is still on its way.
        var holdsRestore = false
        /// Teardown sets it: a call that reaches the page afterwards must not
        /// suspend, or the suite could never end.
        var gatesDisabled = false

        private(set) var prepareEntered = false
        private var prepareReleased = false
        private var prepareGate: CheckedContinuation<Void, Never>?

        private(set) var restoreEntered = false
        private var restoreReleased = false
        private var restoreGate: CheckedContinuation<Void, Never>?

        /// The one run the page is translating for, when there is one.
        var currentRun: Int? { begins.last?.run }

        func prepare() async throws -> PageTranslationPreparation {
            prepareCount += 1
            prepareEntered = true
            if holdsPrepare, !prepareReleased, !gatesDisabled {
                await withCheckedContinuation { prepareGate = $0 }
            }
            if failsPrepare { throw PageTranslationScriptError.noPage }
            return PageTranslationPreparation(language: language, sample: sample, count: count)
        }

        func begin(run: Int, maxInFlight: Int) async throws -> Int {
            begins.append((run, maxInFlight))
            if failsBegin { throw PageTranslationScriptError.badAnswer }
            return count
        }

        func deliver(run: Int, request: Int, items: [(index: Int, text: String?)]) async throws -> Int {
            for item in items {
                deliveries.append((run, request, item.index, item.text))
            }
            if failsDeliver { throw PageTranslationScriptError.badAnswer }
            return items.count
        }

        func eager() async throws -> Int {
            eagers += 1
            if failsEager { throw PageTranslationScriptError.badAnswer }
            return currentRun == nil ? 0 : 1
        }

        func restore() async throws {
            restores += 1
            restoreEntered = true
            if holdsRestore, !restoreReleased, !gatesDisabled {
                await withCheckedContinuation { restoreGate = $0 }
            }
            if failsRestore { throw PageTranslationScriptError.badAnswer }
        }

        /// What one request was answered with, by index.
        func answers(request: Int) -> [Int: String?] {
            var answers: [Int: String?] = [:]
            for delivery in deliveries where delivery.request == request {
                answers[delivery.index] = delivery.text
            }
            return answers
        }

        /// Lets the undo answer, for a test that started something while it
        /// was still in the page.
        func releaseRestore() {
            restoreReleased = true
            restoreGate?.resume()
            restoreGate = nil
        }

        func release() {
            prepareReleased = true
            prepareGate?.resume()
            prepareGate = nil
            releaseRestore()
        }
    }

    /// Answers at once, in one group, unless a test says otherwise.
    @MainActor
    private final class FakeEngine: PageTextTranslating, ReleasableFixture {
        private(set) var calls: [[String]] = []
        /// Chunks that throw, counting from 1.
        var throwsAt: Set<Int> = []
        var error: Error = PageTranslationScriptError.badAnswer
        /// What the engine says for one text. An empty string is "no answer".
        var answer: (String) -> String = { "T:" + $0 }
        /// Streams in two groups and holds between them until the test lets go,
        /// the way Apple's session answers as each text comes.
        var streamsTwoGroups = false
        /// Streams its first group, then dies, as an engine can mid-request.
        var failsAfterFirstGroup = false
        private(set) var streamedFirstGroup = false
        /// Holds the end of the session's reads until the test lets it go, the
        /// way a batch read still inside Apple's stream does.
        var holdsSessionEnd = false
        private(set) var sessionEndEntered = false
        private var released = false
        private var gate: CheckedContinuation<Void, Never>?
        private var sessionEndReleased = false
        private var sessionEndGate: CheckedContinuation<Void, Never>?

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if throwsAt.contains(calls.count) { throw error }
            guard streamsTwoGroups || failsAfterFirstGroup, texts.count > 1 else {
                try await each(texts.indices.map { (index: $0, text: answer(texts[$0])) })
                return
            }
            let split = max(1, texts.count / 2)
            try await each((0..<split).map { (index: $0, text: answer(texts[$0])) })
            streamedFirstGroup = true
            if failsAfterFirstGroup { throw error }
            if !released {
                await withCheckedContinuation { gate = $0 }
            }
            try await each((split..<texts.count).map { (index: $0, text: answer(texts[$0])) })
        }

        /// Ends the reads a session still has in hand. A test can hold this,
        /// the way a read still inside Apple's stream holds the run.
        func endSessionReads() async {
            sessionEndEntered = true
            if holdsSessionEnd, !sessionEndReleased {
                await withCheckedContinuation { sessionEndGate = $0 }
            }
        }

        func releaseSessionEnd() {
            sessionEndReleased = true
            sessionEndGate?.resume()
            sessionEndGate = nil
        }

        func release() {
            released = true
            gate?.resume()
            gate = nil
            releaseSessionEnd()
        }
    }

    // MARK: - Helpers

    private var translators: [PageTranslator] = []
    private var fixturesToRelease: [() -> Void] = []

    override func tearDown() async throws {
        for translator in translators {
            translator.reset()
        }
        translators.removeAll()
        for release in fixturesToRelease {
            release()
        }
        fixturesToRelease.removeAll()
        try await super.tearDown()
    }

    private func makeTranslator(
        script: PageTranslationScripting,
        target: String = "de",
        engine: PageTextTranslating? = nil,
        site: @escaping () -> String? = { "example.com" },
        host: @escaping () -> String? = { "example.com" },
        cache: PageTranslationCache? = nil,
        preferences: PreferencesStoring? = nil,
        availability: PageTranslationAvailability? = nil,
        sessionTimeout: Duration? = nil
    ) -> PageTranslator {
        let translator = PageTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: target),
            engine: engine,
            site: site,
            host: host,
            cache: cache ?? PageTranslationCache(),
            preferences: preferences ?? AppServices.preferences,
            availability: availability ?? { source, target in
                await PageTranslationAvailabilityCheck.status(from: source, to: target)
            },
            sessionTimeout: sessionTimeout ?? .seconds(15)
        )
        translators.append(translator)
        if let releasable = engine as? ReleasableFixture {
            fixturesToRelease.append { releasable.release() }
        }
        if let fake = script as? FakeScript {
            fixturesToRelease.append {
                fake.gatesDisabled = true
                fake.release()
            }
        }
        return translator
    }

    /// A translator with an engine already in hand, and its run started.
    private func started(
        texts: [String] = ["One", "Two"],
        script givenScript: FakeScript? = nil,
        engine givenEngine: FakeEngine? = nil
    ) async -> (translator: PageTranslator, script: FakeScript, engine: FakeEngine, run: Int) {
        let script = givenScript ?? FakeScript()
        let engine = givenEngine ?? FakeEngine()
        script.count = texts.count
        let translator = makeTranslator(script: script, engine: engine)
        await translator.translate()
        return (translator, script, engine, script.currentRun ?? 0)
    }

    /// Waits for what the app asked for instead of for the call to return: the
    /// answers arrive in tasks of their own.
    @discardableResult
    private func waitUntil(
        _ what: String,
        timeout: Duration = .seconds(10),
        until condition: @MainActor () -> Bool
    ) async -> Bool {
        let deadline = ContinuousClock.now + timeout
        while ContinuousClock.now < deadline {
            if condition() { return true }
            try? await Task.sleep(for: .milliseconds(5))
        }
        XCTFail("Timed out waiting for \(what)")
        return false
    }

    /// Lets queued work run, for a check that something did *not* happen.
    private func settle() async {
        try? await Task.sleep(for: .milliseconds(80))
    }

    /// Translates one text under the run in progress and waits for the page to
    /// take it: that first confirmed write is what makes the tab remember the
    /// site it translated.
    @discardableResult
    private func writeOneText(
        _ translator: PageTranslator,
        script: FakeScript,
        text: String = "One"
    ) async -> Bool {
        let expected = script.deliveries.count + 1
        guard let run = script.currentRun else {
            XCTFail("No run to write under")
            return false
        }
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: [text]))
        return await waitUntil("the page to take the site's first write", until: { script.deliveries.count == expected })
    }

    /// Has the page translated and written once, then has its tab leave with the
    /// session cancelled: the document keeps the text it wrote, and its script
    /// run is left without a translator behind it.
    @available(iOS 18.0, *)
    @discardableResult
    private func orphanedRun(
        script: FakeScript,
        translator: PageTranslator,
        engine: FakeEngine
    ) async -> Bool {
        await translator.translate()
        guard let requestID = translator.request?.id else {
            XCTFail("The run did not ask for a session")
            return false
        }
        let session = Task { await translator.resume(with: engine, requestID: requestID) }
        guard await waitUntil("the pump to start", until: { script.begins.count == 1 }) else {
            translator.reset()
            return false
        }
        let run = script.currentRun ?? 0
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the first write", until: { script.deliveries.count == 1 }) else {
            translator.reset()
            return false
        }
        translator.receive(PageTranslationReady(run: run, translated: 1, failed: 0))

        translator.pageDidLeaveScreen()
        session.cancel()
        guard await waitUntil("the run to be orphaned", timeout: .seconds(5), until: {
            translator.request == nil && translator.state == .translated
        }) else {
            translator.reset()
            return false
        }
        _ = await session.value
        return true
    }

    // MARK: - Starting a run

    func testTranslateReadsThePageAndRecognisesItsLanguage() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, availability: { _, _ in .installed })

        await translator.translate()

        XCTAssertEqual(script.prepareCount, 1)
        XCTAssertEqual(translator.state, .preparing)
        XCTAssertEqual(translator.pageLanguage, PageLanguage.displayName(for: "en"))
        // Apple's session is asked for only once the pair is known to work.
        XCTAssertEqual(translator.request?.source, "en")
        XCTAssertEqual(translator.request?.target, "de")
        XCTAssertTrue(script.begins.isEmpty)
    }

    func testThePageStaysAsItIsInTheTargetsLanguage() async {
        let script = FakeScript()
        script.sample = "Diese Seite ist auf Deutsch geschrieben und erzählt von vielen verschiedenen Dingen, die heute wichtig sind."
        let translator = makeTranslator(script: script)
        var reported: [(PageTranslationFailure, String?)] = []
        translator.onFailure = { reported.append(($0, $1)) }

        await translator.translate()

        XCTAssertEqual(translator.state, .failed(.sameLanguage))
        XCTAssertEqual(reported.count, 1)
        XCTAssertEqual(reported.first?.0, .sameLanguage)
        XCTAssertNotNil(reported.first?.1)
        XCTAssertTrue(script.begins.isEmpty)
        XCTAssertNil(translator.request)
    }

    func testAPageWithoutALanguageIsReported() async {
        let script = FakeScript()
        script.language = nil
        script.sample = "   "
        let translator = makeTranslator(script: script)

        await translator.translate()

        XCTAssertEqual(translator.state, .failed(.unknownLanguage))
        XCTAssertTrue(script.begins.isEmpty)
    }

    func testAScriptThatCannotReadThePageFailsTheRun() async {
        let script = FakeScript()
        script.failsPrepare = true
        let translator = makeTranslator(script: script)

        await translator.translate()

        XCTAssertEqual(translator.state, .failed(.engine))
        XCTAssertEqual(script.restores, 1)
    }

    func testAnEngineInHandStartsTheRunsPumpAtOnce() async {
        let (translator, script, _, run) = await started()

        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(script.begins.first?.run, run)
        // The page may keep two requests with the engine at once.
        XCTAssertEqual(script.begins.first?.maxInFlight, 2)
        XCTAssertEqual(run, 1)
        XCTAssertEqual(translator.state, .translating)
        XCTAssertNil(translator.request)
    }

    func testAPumpThatCannotStartEndsTheRun() async {
        let script = FakeScript()
        script.failsBegin = true
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, engine: engine)

        await translator.translate()

        XCTAssertEqual(translator.state, .failed(.engine))
        XCTAssertEqual(script.restores, 1)
    }

    func testASecondTapWhileTheRunIsGoingDoesNothing() async {
        let (translator, script, _, _) = await started()

        await translator.translate()

        XCTAssertEqual(script.prepareCount, 1)
        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(translator.state, .translating)
    }

    // MARK: - Apple's session

    func testTheSessionStartsTheRunAndReadyStopsTheSpinner() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, availability: { _, _ in .installed })

        await translator.translate()
        XCTAssertEqual(translator.state, .preparing)
        guard let requestID = translator.request?.id else {
            XCTFail("The run did not ask for a session")
            return
        }
        XCTAssertTrue(script.begins.isEmpty)

        let session = Task { await translator.resume(with: engine, requestID: requestID) }
        guard await waitUntil("the session to start the pump", until: { script.begins.count == 1 }) else { return }
        XCTAssertEqual(translator.state, .translating)

        // The page answers a request and says the visible text is done.
        let run = script.currentRun ?? 0
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the answer to reach the page", until: { script.deliveries.count == 1 }) else { return }
        translator.receive(PageTranslationReady(run: run, translated: 1, failed: 0))

        XCTAssertEqual(translator.state, .translated)
        XCTAssertEqual(script.answers(request: 1), [0: "T:One"])

        translator.reset()
        _ = await session.value
    }

    func testASessionForAnOlderRequestIsNotTakenForTheNewOne() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, availability: { _, _ in .installed })

        await translator.translate()
        guard let first = translator.request else {
            XCTFail("The first run did not ask for a session")
            return
        }
        translator.reset()
        await translator.translate()
        guard let second = translator.request else {
            XCTFail("The second run did not ask for a session")
            return
        }
        XCTAssertNotEqual(first.id, second.id)

        // A stale session is refused at once. If it were taken instead, the
        // call would wait for that session to be released: the bounded wait
        // reports the regression instead of stalling the whole suite.
        let refused = CompletionFlag()
        let stale = Task { @MainActor in
            await translator.resume(with: engine, requestID: first.id)
            refused.isSet = true
        }
        guard await waitUntil("the stale session to be refused", timeout: .seconds(5), until: { refused.isSet }) else {
            translator.reset()
            _ = await stale.value
            return
        }

        // The stale session left the newer request in place, and started nothing.
        XCTAssertEqual(translator.request?.id, second.id)
        XCTAssertTrue(script.begins.isEmpty)
        translator.reset()
        _ = await stale.value
    }

    func testAnUnsupportedPairFailsBeforeASessionIsAskedFor() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, availability: { _, _ in .unsupported })

        await translator.translate()

        XCTAssertEqual(translator.state, .failed(.unsupportedPair))
        XCTAssertNil(translator.request)
        XCTAssertTrue(script.begins.isEmpty)
    }

    func testNoSessionInTimeFailsInsteadOfSpinning() async {
        let script = FakeScript()
        let translator = makeTranslator(
            script: script,
            availability: { _, _ in .installed },
            sessionTimeout: .milliseconds(20)
        )
        var reported: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in reported.append(failure) }

        await translator.translate()
        guard await waitUntil("the session to time out", until: { translator.state == .failed(.engine) }) else { return }

        XCTAssertEqual(reported, [.engine])
        XCTAssertEqual(script.restores, 1)
        XCTAssertNil(translator.request)
    }

    /// A tap on a page the script finds no text on (an image, a file viewer,
    /// every word excluded) cannot start a run: it says so in the browser's
    /// notice instead of closing the menu on a page that did not change.
    func testAManualPageWithNothingToTranslateSaysSo() async {
        let script = FakeScript()
        script.count = 0
        let translator = makeTranslator(script: script)
        var reported: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in reported.append(failure) }

        await translator.translate()

        XCTAssertEqual(translator.state, .failed(.engine))
        XCTAssertEqual(reported, [.engine])
        XCTAssertNil(translator.request)
        XCTAssertTrue(script.begins.isEmpty)
    }

    /// A page script that never answers leaves the run preparing with no
    /// session to wait for: the timeout ends it with the same notice instead
    /// of leaving the row on "Cancel translation" for ever.
    func testAPreparationThatNeverAnswersFailsInsteadOfSpinning() async {
        let script = FakeScript()
        script.holdsPrepare = true
        let translator = makeTranslator(script: script, sessionTimeout: .milliseconds(20))
        var reported: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in reported.append(failure) }
        let tapped = Task { await translator.translate() }
        guard await waitUntil("the page to be read", until: { script.prepareEntered }) else { return }
        guard await waitUntil("the read to time out", until: { translator.state == .failed(.engine) }) else { return }

        XCTAssertEqual(reported, [.engine])
        XCTAssertNil(translator.request)
        script.release()
        await tapped.value
    }

    func testAnAutomaticRunWithoutASessionStaysQuiet() async {        let script = FakeScript()
        let translator = makeTranslator(
            script: script,
            availability: { _, _ in .installed },
            sessionTimeout: .milliseconds(20)
        )
        var reported = 0
        translator.onFailure = { _, _ in reported += 1 }

        await translator.autoTranslate()
        guard await waitUntil("the session to time out", until: { script.restores == 1 }) else { return }
        await settle()

        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(reported, 0)
    }

    /// A session cancelled by the page leaving the screen with nothing written
    /// leaves the row as "Translate page": the next eligible route on this
    /// document may start a run of its own.
    func testACancelledSessionWithNothingWrittenGoesIdle() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, availability: { _, _ in .installed })

        await translator.translate()
        guard let requestID = translator.request?.id else {
            XCTFail("The run did not ask for a session")
            return
        }
        let session = Task { await translator.resume(with: engine, requestID: requestID) }
        guard await waitUntil("the pump to start", until: { script.begins.count == 1 }) else { return }
        // An image-only viewport: nothing on screen to translate, nothing
        // written into the page.
        translator.receive(PageTranslationReady(run: script.currentRun ?? 0, translated: 0, failed: 0))
        XCTAssertEqual(translator.state, .translated)

        session.cancel()
        guard await waitUntil("the cancelled run to go idle", until: { translator.state == .idle }) else { return }
        _ = await session.value
        XCTAssertEqual(script.restores, 0)
    }

    /// Text the cancelled run wrote is still on the page: Show original has to
    /// stay on offer for it.
    func testACancelledSessionThatWroteKeepsShowOriginal() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, availability: { _, _ in .installed })

        await translator.translate()
        guard let requestID = translator.request?.id else {
            XCTFail("The run did not ask for a session")
            return
        }
        let session = Task { await translator.resume(with: engine, requestID: requestID) }
        guard await waitUntil("the pump to start", until: { script.begins.count == 1 }) else { return }
        let run = script.currentRun ?? 0
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the answer", until: { script.answers(request: 1).count == 1 }) else { return }
        translator.receive(PageTranslationReady(run: run, translated: 1, failed: 0))
        XCTAssertEqual(translator.state, .translated)

        session.cancel()
        // The cancellation arrives in a task of its own: bound the wait so a
        // regression reports instead of stalling the whole suite.
        let finished = CompletionFlag()
        let cancelled = Task { @MainActor in
            _ = await session.value
            finished.isSet = true
        }
        guard await waitUntil("the cancelled session to end", timeout: .seconds(5), until: { finished.isSet }) else {
            translator.reset()
            await cancelled.value
            return
        }
        await settle()

        XCTAssertEqual(translator.state, .translated)
    }

    /// A session cancelled after it wrote takes the translator's job with it,
    /// but the page's script runs on: its lazy requests would go unanswered.
    /// The tab's return starts a fresh run over the same script, the cache
    /// answering what was written at once.
    func testTheReturnOfATabWhoseSessionWasCancelledResumesThePage() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let host = "example.com"
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            site: { host },
            host: { host },
            availability: { _, _ in .installed }
        )

        await translator.translate()
        guard let firstRequest = translator.request?.id else {
            XCTFail("The run did not ask for a session")
            return
        }
        let session = Task { await translator.resume(with: engine, requestID: firstRequest) }
        guard await waitUntil("the pump to start", until: { script.begins.count == 1 }) else { return }
        let firstRun = script.currentRun ?? 0
        translator.receive(PageTranslationTextRequest(run: firstRun, request: 1, texts: ["One"]))
        guard await waitUntil("the first write", until: { script.deliveries.count == 1 }) else { return }
        translator.receive(PageTranslationReady(run: firstRun, translated: 1, failed: 0))
        XCTAssertEqual(translator.state, .translated)

        // The reader leaves the tab: its session is cancelled with text on the
        // page, so the run ends but the undo stays.
        translator.pageDidLeaveScreen()
        session.cancel()
        guard await waitUntil("the run to be dropped", timeout: .seconds(5), until: { translator.request == nil }) else {
            translator.reset()
            return
        }
        XCTAssertEqual(translator.state, .translated)

        // Back on the tab: a fresh run over the same script, under a new
        // number, so the page's next requests are answered again.
        translator.pageDidBecomeActive { .rules }
        guard await waitUntil("the fresh run's session", until: { translator.request != nil }) else { return }
        guard let secondRequest = translator.request?.id, secondRequest != firstRequest else {
            XCTFail("The resumed run did not ask for a session of its own")
            return
        }
        XCTAssertEqual(translator.state, .preparing)
        let second = Task { await translator.resume(with: engine, requestID: secondRequest) }
        guard await waitUntil("the pump to start again", until: { script.begins.count == 2 }) else { return }
        let secondRun = script.currentRun ?? 0
        XCTAssertNotEqual(secondRun, firstRun)

        translator.receive(PageTranslationTextRequest(run: secondRun, request: 1, texts: ["Two"]))
        guard await waitUntil("the next request's answer", until: { script.deliveries.count == 2 }) else { return }

        XCTAssertEqual(script.deliveries.last?.run, secondRun)
        XCTAssertEqual(script.deliveries.last?.text, "T:Two")

        translator.reset()
        _ = await session.value
        _ = await second.value
    }

    /// The view that holds Apple's session may go away while a batch read is
    /// still inside Apple's stream. The run must not let go of the session
    /// before that read is over, since stepping it afterwards is fatal.
    func testTheSessionIsNotLetGoBeforeItsReadsEnd() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript()
        let engine = FakeEngine()
        engine.holdsSessionEnd = true
        let translator = makeTranslator(script: script, availability: { _, _ in .installed })

        await translator.translate()
        guard let requestID = translator.request?.id else {
            XCTFail("The run did not ask for a session")
            return
        }
        let session = Task { await translator.resume(with: engine, requestID: requestID) }
        guard await waitUntil("the pump to start", until: { script.begins.count == 1 }) else { return }

        // The page goes away: the view that owns the session is dismissed, and
        // Apple's answer is still on its way.
        translator.pageDidLeaveScreen()
        session.cancel()
        guard await waitUntil(
            "the end of the session to wait for its read",
            timeout: .seconds(5),
            until: { engine.sessionEndEntered }
        ) else {
            engine.releaseSessionEnd()
            _ = await session.value
            return
        }
        let finished = CompletionFlag()
        let waiter = Task { @MainActor in
            _ = await session.value
            finished.isSet = true
        }
        await settle()
        XCTAssertFalse(finished.isSet)

        engine.releaseSessionEnd()
        guard await waitUntil("the session to be let go", timeout: .seconds(5), until: { finished.isSet }) else {
            translator.reset()
            await waiter.value
            return
        }
        await waiter.value
        XCTAssertEqual(translator.state, .idle)
    }

    /// The cancellation can land after the tab already came back, when its
    /// return found nothing to resume yet: the page is on screen, so the fresh
    /// run starts then, and the page's next request is answered.
    func testASessionCancelledAfterTheTabCameBackResumesThePage() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let host = "example.com"
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            site: { host },
            host: { host },
            availability: { _, _ in .installed }
        )

        await translator.translate()
        guard let firstRequest = translator.request?.id else {
            XCTFail("The run did not ask for a session")
            return
        }
        let session = Task { await translator.resume(with: engine, requestID: firstRequest) }
        guard await waitUntil("the pump to start", until: { script.begins.count == 1 }) else { return }
        let firstRun = script.currentRun ?? 0
        translator.receive(PageTranslationTextRequest(run: firstRun, request: 1, texts: ["One"]))
        guard await waitUntil("the first write", until: { script.deliveries.count == 1 }) else { return }
        translator.receive(PageTranslationReady(run: firstRun, translated: 1, failed: 0))

        // The tab leaves and comes back before the session's cancellation lands.
        translator.pageDidLeaveScreen()
        translator.pageDidBecomeActive { .rules }
        session.cancel()

        guard await waitUntil("the fresh run's session", timeout: .seconds(5), until: {
            translator.request != nil && translator.request?.id != firstRequest
        }) else {
            translator.reset()
            return
        }
        guard let secondRequest = translator.request?.id else { return }
        let second = Task { await translator.resume(with: engine, requestID: secondRequest) }
        guard await waitUntil("the pump to start again", until: { script.begins.count == 2 }) else { return }
        let secondRun = script.currentRun ?? 0
        XCTAssertNotEqual(secondRun, firstRun)

        translator.receive(PageTranslationTextRequest(run: secondRun, request: 1, texts: ["Two"]))
        guard await waitUntil("the next request's answer", until: { script.deliveries.count == 2 }) else { return }
        XCTAssertEqual(script.deliveries.last?.run, secondRun)
        XCTAssertEqual(script.deliveries.last?.text, "T:Two")

        translator.reset()
        _ = await session.value
        _ = await second.value
    }

    // MARK: - The orphaned run

    /// An orphan restart that loses the tab while it reads the page keeps the
    /// translated document and its orphan: the next look picks it up again,
    /// whatever the reader's rules say.
    func testAnOrphanRestartThatLosesTheTabKeepsItsUndo() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let host = "example.com"
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            site: { host },
            host: { host },
            availability: { _, _ in .installed }
        )
        guard await orphanedRun(script: script, translator: translator, engine: engine) else { return }

        script.holdsPrepare = true
        translator.pageDidBecomeActive { nil }
        guard await waitUntil("the orphan restart to read the page", until: { script.prepareCount == 2 }) else { return }
        // The reader is on another tab while this page is still being read.
        translator.pageDidLeaveScreen()
        script.release()
        guard await waitUntil("the orphan to keep its page", timeout: .seconds(5), until: {
            translator.state == .translated
        }) else { return }

        // Not an ordinary request waiting for the tab: the rules are not what
        // brings this page back.
        XCTAssertFalse(translator.isWaitingForScreen)

        // Back on this tab, the orphan is picked up again even though nothing
        // asks for a translation here (the rules answer nil).
        translator.pageDidBecomeActive { nil }
        guard await waitUntil("the orphan to be picked up again", until: { script.prepareCount == 3 }) else { return }
        XCTAssertEqual(translator.state, .preparing)

        translator.reset()
    }

    /// An orphan restart that fails while the page may still hold the text the
    /// run before it wrote keeps Show original on offer: this run wrote nothing
    /// of its own, and the undo is the document's, not the run's.
    func testAFailedOrphanRestartKeepsTheUndo() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let host = "example.com"
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            site: { host },
            host: { host },
            availability: { _, _ in .installed }
        )
        guard await orphanedRun(script: script, translator: translator, engine: engine) else { return }

        script.failsPrepare = true
        script.failsRestore = true
        translator.pageDidBecomeActive { .rules }
        guard await waitUntil("the failed undo", timeout: .seconds(5), until: { script.restores == 1 }) else { return }

        XCTAssertEqual(script.prepareCount, 2)
        XCTAssertEqual(translator.state, .translated)

        translator.reset()
    }

    // MARK: - Answering the page

    func testEveryIndexOfARequestIsAnswered() async {
        let (translator, script, engine, run) = await started(texts: ["One", "Two"])

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One", "Two"]))
        guard await waitUntil("both answers", until: { script.answers(request: 1).count == 2 }) else { return }

        XCTAssertEqual(engine.calls, [["One", "Two"]])
        XCTAssertEqual(script.answers(request: 1), [0: "T:One", 1: "T:Two"])
        XCTAssertEqual(translator.state, .translating)
    }

    func testTheSameTextIsTranslatedOnce() async {
        let (translator, script, engine, run) = await started(texts: ["Hi", "Hi", "Ho"])

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["Hi", "Hi", "Ho"]))
        guard await waitUntil("all three answers", until: { script.answers(request: 1).count == 3 }) else { return }

        XCTAssertEqual(engine.calls, [["Hi", "Ho"]])
        XCTAssertEqual(script.answers(request: 1), [0: "T:Hi", 1: "T:Hi", 2: "T:Ho"])
    }

    func testAnswersReachThePageWhileTheEngineIsStillStreaming() async {
        let engine = FakeEngine()
        engine.streamsTwoGroups = true
        let (translator, script, _, run) = await started(texts: ["One", "Two"], engine: engine)

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One", "Two"]))
        guard await waitUntil("the first group", until: { engine.streamedFirstGroup }) else { return }

        // The page writes what the engine answered first; the rest is not in
        // the engine's hands any more.
        XCTAssertEqual(script.answers(request: 1), [0: "T:One"])
        engine.release()
        guard await waitUntil("the second group", until: { script.answers(request: 1).count == 2 }) else { return }
        XCTAssertEqual(script.answers(request: 1), [0: "T:One", 1: "T:Two"])
    }

    func testATextTheEngineCannotReadIsAnsweredAsFailed() async {
        let (translator, script, engine, run) = await started(texts: ["", "One"])

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["", "One"]))
        guard await waitUntil("both answers", until: { script.answers(request: 1).count == 2 }) else { return }

        // The empty text is not something to translate; its index is answered
        // with nil so the page can move on.
        XCTAssertEqual(engine.calls, [["One"]])
        XCTAssertEqual(script.answers(request: 1), [0: nil, 1: "T:One"])
    }

    func testAnEngineErrorAnswersTheRestOfTheRequestAsFailed() async {
        let engine = FakeEngine()
        engine.throwsAt = [1]
        let (translator, script, _, run) = await started(texts: ["One", "Two", "Three"], engine: engine)

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One", "Two", "Three"]))
        guard await waitUntil("the failed answers", until: { script.answers(request: 1).count == 3 }) else { return }

        XCTAssertEqual(script.answers(request: 1), [0: nil, 1: nil, 2: nil])
        // A request that fails is the page's business: it counts the failure
        // and says `ready` in its own time.
        XCTAssertEqual(translator.state, .translating)
    }

    func testAnEngineErrorPartwayStillAnswersTheIndicesItLeftOut() async {
        let engine = FakeEngine()
        engine.failsAfterFirstGroup = true
        let (translator, script, _, run) = await started(texts: ["One", "Two", "Three"], engine: engine)

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One", "Two", "Three"]))
        guard await waitUntil("the whole answer", until: { script.answers(request: 1).count == 3 }) else { return }

        XCTAssertEqual(script.answers(request: 1), [0: "T:One", 1: nil, 2: nil])
    }

    /// WebKit refusing an answer ends the run: the page's pump would wait for
    /// indices it never saw, so the page goes back to its own text. There is
    /// no second attempt at the same group.
    func testAPageThatCannotTakeAnAnswerEndsTheRun() async {
        let script = FakeScript()
        script.failsDeliver = true
        let (translator, _, engine, run) = await started(texts: ["One", "Two"], script: script)
        var reported: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in reported.append(failure) }

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One", "Two"]))
        guard await waitUntil("the page to be put back", until: { script.restores == 1 }) else { return }
        await settle()

        XCTAssertEqual(translator.state, .failed(.engine))
        XCTAssertEqual(reported, [.engine])
        // One call to the engine, one refused delivery, nothing after it.
        XCTAssertEqual(engine.calls, [["One", "Two"]])
        XCTAssertEqual(script.deliveries.count, 2)
        XCTAssertEqual(script.restores, 1)
    }

    func testARepeatedRequestIsAnsweredOnce() async {
        let (translator, script, engine, run) = await started(texts: ["One"])
        let ask = PageTranslationTextRequest(run: run, request: 1, texts: ["One"])

        translator.receive(ask)
        guard await waitUntil("the answer", until: { script.deliveries.count == 1 }) else { return }
        translator.receive(ask)
        await settle()

        XCTAssertEqual(engine.calls.count, 1)
        XCTAssertEqual(script.deliveries.count, 1)
    }

    /// The script numbers its requests upward: one below the last was sent
    /// before and answered already, so it is not taken for a new request.
    func testARequestBelowTheLastOneIsIgnored() async {
        let (translator, script, engine, run) = await started(texts: ["One"])

        translator.receive(PageTranslationTextRequest(run: run, request: 3, texts: ["One"]))
        guard await waitUntil("the first answer", until: { script.deliveries.count == 1 }) else { return }
        translator.receive(PageTranslationTextRequest(run: run, request: 2, texts: ["Two"]))
        await settle()

        XCTAssertEqual(engine.calls, [["One"]])
        XCTAssertEqual(script.deliveries.count, 1)
    }

    func testADismissedDownloadEndsTheRunWithoutAToast() async {
        let engine = FakeEngine()
        engine.throwsAt = [1]
        engine.error = PageTranslationCancelled()
        let (translator, script, _, run) = await started(texts: ["One", "Two"], engine: engine)
        var reported = 0
        translator.onFailure = { _, _ in reported += 1 }

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One", "Two"]))
        guard await waitUntil("both failed answers", until: { script.answers(request: 1).count == 2 }) else { return }
        translator.receive(PageTranslationReady(run: run, translated: 0, failed: 2))
        guard await waitUntil("the page to be put back", until: { script.restores == 1 }) else { return }

        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(reported, 0)
    }

    /// The page can post its one `ready` before Apple's sheet appears (an
    /// image-only viewport does): no second `ready` will end the run when the
    /// reader dismisses the download, so it ends here, quietly.
    func testADismissedDownloadAfterReadyEndsTheRun() async {
        let engine = FakeEngine()
        engine.throwsAt = [1]
        engine.error = PageTranslationCancelled()
        let (translator, script, _, run) = await started(texts: ["One", "Two"], engine: engine)
        var reported = 0
        translator.onFailure = { _, _ in reported += 1 }

        translator.receive(PageTranslationReady(run: run, translated: 0, failed: 0))
        XCTAssertEqual(translator.state, .translated)
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One", "Two"]))
        guard await waitUntil("the page to be put back", until: { script.restores == 1 }) else { return }
        await settle()

        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(reported, 0)
        XCTAssertTrue(script.deliveries.isEmpty)
    }

    /// The same, when something of the run had already reached the page and
    /// the undo fails: the translated text is still there, so Show original
    /// stays on offer.
    func testADismissedDownloadAfterReadyKeepsTheUndoWhenTheRestoreFails() async {
        let cache = PageTranslationCache()
        cache.store("T:One", for: "One", site: "example.com", source: "en", target: "de")
        let engine = FakeEngine()
        engine.throwsAt = [1]
        engine.error = PageTranslationCancelled()
        let script = FakeScript()
        script.failsRestore = true
        script.count = 2
        let translator = makeTranslator(script: script, engine: engine, cache: cache)
        var reported = 0
        translator.onFailure = { _, _ in reported += 1 }

        await translator.translate()
        let run = script.currentRun ?? 0
        translator.receive(PageTranslationReady(run: run, translated: 0, failed: 0))
        XCTAssertEqual(translator.state, .translated)
        // The cache answers "One" without the engine, which then dismisses the
        // download on "Two".
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One", "Two"]))
        guard await waitUntil("the failed undo", until: { script.restores == 1 }) else { return }
        await settle()

        XCTAssertEqual(script.deliveries.first?.text, "T:One")
        XCTAssertEqual(translator.state, .translated)
        XCTAssertEqual(reported, 0)
    }

    func testTheSitesAnswerIsKeptForTheNextRun() async {
        let (translator, script, engine, run) = await started(texts: ["One"])

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the first answer", until: { script.deliveries.count == 1 }) else { return }
        translator.receive(PageTranslationReady(run: run, translated: 1, failed: 0))
        await translator.showOriginal()

        await translator.translate()
        guard let second = script.currentRun, second != run else {
            XCTFail("The page was not translated again")
            return
        }
        translator.receive(PageTranslationTextRequest(run: second, request: 1, texts: ["One"]))
        guard await waitUntil("the cache's answer", until: { script.deliveries.count == 2 }) else { return }

        XCTAssertEqual(engine.calls, [["One"]])
        XCTAssertEqual(script.deliveries.last?.text, "T:One")
        XCTAssertEqual(script.deliveries.last?.run, second)
    }

    /// A new document on the same site reads from the cache the old one filled:
    /// Back, a reload and the site's next page cost nothing.
    func testTheSitesAnswersSurviveANewDocument() async {
        let (translator, script, engine, run) = await started(texts: ["One"])

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the first answer", until: { script.deliveries.count == 1 }) else { return }

        translator.reset()
        await translator.translate()
        guard let second = script.currentRun, second != run else {
            XCTFail("The page was not translated again")
            return
        }
        translator.receive(PageTranslationTextRequest(run: second, request: 1, texts: ["One"]))
        guard await waitUntil("the cached answer", until: { script.deliveries.count == 2 }) else { return }

        XCTAssertEqual(engine.calls, [["One"]])
        XCTAssertEqual(script.deliveries.last?.text, "T:One")
        XCTAssertEqual(script.deliveries.last?.run, second)
    }

    /// Another document of the same site is the same words for this cache, so
    /// it is not asked for again: the memo held one page, the cache a site.
    func testTheCacheAnswersAcrossTranslatorsOfTheSameSite() async {
        let cache = PageTranslationCache()
        let engine = FakeEngine()
        let script = FakeScript()
        script.count = 1
        let first = makeTranslator(script: script, engine: engine, cache: cache)
        await first.translate()
        first.receive(PageTranslationTextRequest(run: script.currentRun ?? 0, request: 1, texts: ["One"]))
        guard await waitUntil("the first translator's answer", until: { script.deliveries.count == 1 }) else { return }

        let other = FakeScript()
        other.count = 1
        let second = makeTranslator(script: other, engine: engine, cache: cache)
        await second.translate()
        second.receive(PageTranslationTextRequest(run: other.currentRun ?? 0, request: 1, texts: ["One"]))
        guard await waitUntil("the second translator's answer", until: { other.deliveries.count == 1 }) else { return }

        XCTAssertEqual(engine.calls, [["One"]])
        XCTAssertEqual(other.deliveries.last?.text, "T:One")
    }

    func testABlankAnswerIsNotKept() async {
        let engine = FakeEngine()
        engine.answer = { _ in "" }
        let (translator, script, _, run) = await started(texts: ["One"], engine: engine)

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the failed answer", until: { script.deliveries.count == 1 }) else { return }
        XCTAssertEqual(script.deliveries.last?.text, nil)
        await translator.showOriginal()

        await translator.translate()
        guard let second = script.currentRun, second != run else {
            XCTFail("The page was not translated again")
            return
        }
        translator.receive(PageTranslationTextRequest(run: second, request: 1, texts: ["One"]))
        guard await waitUntil("the second try", until: { script.deliveries.count == 2 }) else { return }

        XCTAssertEqual(engine.calls.count, 2)
    }

    // MARK: - The site cache

    func testTheCacheKeepsTheSitesAndThePairApart() {
        let cache = PageTranslationCache()
        cache.store("T:One", for: "One", site: "example.com", source: "en", target: "de")

        XCTAssertEqual(
            cache.translation(for: "One", site: "Example.com", source: "en", target: "de"),
            "T:One"
        )
        XCTAssertNil(cache.translation(for: "One", site: "other.example", source: "en", target: "de"))
        XCTAssertNil(cache.translation(for: "One", site: "example.com", source: "en", target: "fr"))
        // Nothing is kept for a page that names no site.
        cache.store("T:One", for: "One", site: nil, source: "en", target: "de")
        XCTAssertNil(cache.translation(for: "One", site: nil, source: "en", target: "de"))
    }

    func testTheCacheDropsTheLeastRecentlyUsedEntry() {
        let cache = PageTranslationCache(limit: 2)
        cache.store("T:a", for: "a", site: "example.com", source: "en", target: "de")
        cache.store("T:b", for: "b", site: "example.com", source: "en", target: "de")
        // Reading "a" makes "b" the entry that goes next.
        XCTAssertEqual(cache.translation(for: "a", site: "example.com", source: "en", target: "de"), "T:a")
        cache.store("T:c", for: "c", site: "example.com", source: "en", target: "de")

        XCTAssertEqual(cache.count, 2)
        XCTAssertNil(cache.translation(for: "b", site: "example.com", source: "en", target: "de"))
        XCTAssertEqual(cache.translation(for: "a", site: "example.com", source: "en", target: "de"), "T:a")
        XCTAssertEqual(cache.translation(for: "c", site: "example.com", source: "en", target: "de"), "T:c")
    }

    func testASitesAnswersExpireTenMinutesAfterItsLastUse() {
        let clock = CacheClock()
        let cache = PageTranslationCache(now: { clock.now })
        cache.store("T:One", for: "One", site: "example.com", source: "en", target: "de")

        // A site in use keeps its answers: each read starts the ten minutes
        // again, so a reader moving through the site never pays twice.
        clock.now += 9 * 60
        XCTAssertEqual(cache.translation(for: "One", site: "example.com", source: "en", target: "de"), "T:One")
        clock.now += 9 * 60
        XCTAssertEqual(cache.translation(for: "One", site: "example.com", source: "en", target: "de"), "T:One")

        clock.now += 11 * 60
        XCTAssertNil(cache.translation(for: "One", site: "example.com", source: "en", target: "de"))
        XCTAssertEqual(cache.count, 0)
    }

    func testAnExpiredSiteLeavesAnotherSitesAnswers() {
        let clock = CacheClock()
        let cache = PageTranslationCache(now: { clock.now })
        cache.store("T:One", for: "One", site: "example.com", source: "en", target: "de")
        clock.now += 11 * 60
        cache.store("T:Two", for: "Two", site: "other.example", source: "en", target: "de")

        XCTAssertNil(cache.translation(for: "One", site: "example.com", source: "en", target: "de"))
        XCTAssertEqual(cache.translation(for: "Two", site: "other.example", source: "en", target: "de"), "T:Two")
        XCTAssertEqual(cache.count, 1)
    }

    func testABlankTranslationIsNotKeptByTheCache() {
        let cache = PageTranslationCache()
        cache.store("   ", for: "One", site: "example.com", source: "en", target: "de")

        XCTAssertNil(cache.translation(for: "One", site: "example.com", source: "en", target: "de"))
        XCTAssertEqual(cache.count, 0)
    }

    /// A site's last-use time goes with its last entry: the cache keeps no
    /// name for a host it no longer answers for.
    func testAnEvictedSitesLastEntryDropsItsLastUse() {
        let clock = CacheClock()
        let cache = PageTranslationCache(limit: 2, now: { clock.now })
        cache.store("T:a", for: "a", site: "one.example", source: "en", target: "de")
        cache.store("T:b", for: "b", site: "one.example", source: "en", target: "de")
        cache.store("T:c", for: "c", site: "two.example", source: "en", target: "de")
        XCTAssertEqual(cache.count, 2)
        XCTAssertEqual(cache.siteCount, 2)

        // The second site's entry pushes the first site's last one out.
        cache.store("T:d", for: "d", site: "two.example", source: "en", target: "de")

        XCTAssertEqual(cache.count, 2)
        XCTAssertEqual(cache.siteCount, 1)
    }

    /// The answer is kept for the site the message posted from, not for the
    /// address the web view shows while a navigation is in flight.
    func testAnAnswerIsKeptForTheMessagesOwnSite() async {
        let cache = PageTranslationCache()
        let script = FakeScript()
        script.count = 1
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { "next.example" }, cache: cache)

        await translator.translate()
        translator.receive(
            PageTranslationTextRequest(run: script.currentRun ?? 0, request: 1, texts: ["One"]),
            site: "Example.com"
        )
        guard await waitUntil("the answer", until: { script.deliveries.count == 1 }) else { return }

        XCTAssertEqual(cache.translation(for: "One", site: "example.com", source: "en", target: "de"), "T:One")
        XCTAssertNil(cache.translation(for: "One", site: "next.example", source: "en", target: "de"))
    }

    /// A message that names no site, from a frame without an address, keeps
    /// nothing: there is no site to key it by.
    func testAnAnswerWithoutASiteIsNotKept() async {
        let cache = PageTranslationCache()
        let engine = FakeEngine()
        let script = FakeScript()
        script.count = 1
        let first = makeTranslator(script: script, engine: engine, cache: cache)
        await first.translate()
        first.receive(PageTranslationTextRequest(run: script.currentRun ?? 0, request: 1, texts: ["One"]), site: nil)
        guard await waitUntil("the first answer", until: { script.deliveries.count == 1 }) else { return }
        XCTAssertEqual(cache.count, 0)

        let other = FakeScript()
        other.count = 1
        let second = makeTranslator(script: other, engine: engine, cache: cache)
        await second.translate()
        second.receive(
            PageTranslationTextRequest(run: other.currentRun ?? 0, request: 1, texts: ["One"]),
            site: "example.com"
        )
        guard await waitUntil("the second answer", until: { other.deliveries.count == 1 }) else { return }

        XCTAssertEqual(engine.calls.count, 2)
    }

    // MARK: - Find on page

    func testFindOpenedDuringARunMakesTheWholePageEager() async {
        let (translator, script, _, _) = await started()

        translator.findInPageOpened()
        guard await waitUntil("the page to go eager", until: { script.eagers == 1 }) else { return }

        XCTAssertEqual(translator.state, .translating)
    }

    /// The find bar may be open before the reader starts translating: the run
    /// then covers the whole page from its first request.
    func testAFindBarAlreadyOpenMakesTheNewRunEager() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine())

        translator.findInPageOpened()
        await translator.translate()

        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(script.eagers, 1)
        XCTAssertEqual(translator.state, .translating)
    }

    func testAFindBarThatClosedLeavesANewRunLazy() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine())

        translator.findInPageOpened()
        translator.findInPageClosed()
        await translator.translate()

        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(script.eagers, 0)
    }

    /// Eager work is a convenience: a page that will not go eager is no reason
    /// to end the reader's run.
    func testAnEagerPageThatFailsLeavesTheRunGoing() async {
        let script = FakeScript()
        script.failsEager = true
        let (translator, _, _, _) = await started(script: script)

        translator.findInPageOpened()
        await settle()

        XCTAssertEqual(script.eagers, 1)
        XCTAssertEqual(translator.state, .translating)
    }

    // MARK: - Run tokens

    func testAnOlderRunsRequestIsIgnored() async {
        let (translator, script, engine, first) = await started(texts: ["One"])
        await translator.showOriginal()
        await translator.translate()
        guard let second = script.currentRun, second != first else {
            XCTFail("The second run did not start")
            return
        }

        translator.receive(PageTranslationTextRequest(run: first, request: 1, texts: ["One"]))
        await settle()

        XCTAssertTrue(engine.calls.isEmpty)
        XCTAssertTrue(script.deliveries.isEmpty)
    }

    func testAnOlderRunsReadyLeavesTheNewRunAlone() async {
        let (translator, script, _, first) = await started(texts: ["One"])
        await translator.showOriginal()
        await translator.translate()
        guard let second = script.currentRun else {
            XCTFail("The second run did not start")
            return
        }

        translator.receive(PageTranslationReady(run: first, translated: 1, failed: 0))

        XCTAssertNotEqual(first, second)
        XCTAssertEqual(translator.state, .translating)
    }

    func testShowingTheOriginalWhileThePageIsReadLeavesNothingBehind() async {
        let script = FakeScript()
        script.holdsPrepare = true
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, engine: engine)

        let start = Task { await translator.translate() }
        guard await waitUntil("the page to be read", until: { script.prepareEntered }) else { return }
        await translator.showOriginal()
        script.release()
        await start.value

        XCTAssertEqual(translator.state, .idle)
        XCTAssertTrue(script.begins.isEmpty)
        XCTAssertNil(translator.request)
    }

    func testResetDropsTheRunAndTheDocument() async {
        let (translator, script, engine, run) = await started(texts: ["One"])
        XCTAssertEqual(translator.state, .translating)

        translator.reset()
        XCTAssertEqual(translator.state, .idle)
        XCTAssertNil(translator.pageLanguage)
        // Nothing calls into the page: the world holding the translation went
        // with the document.
        XCTAssertEqual(script.restores, 0)

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        await settle()
        XCTAssertTrue(engine.calls.isEmpty)
    }

    // MARK: - Ready

    func testReadyWithNothingVisibleKeepsTheRunGoing() async {
        let (translator, script, engine, run) = await started(texts: ["One"])
        var reported = 0
        translator.onFailure = { _, _ in reported += 1 }

        // Nothing on screen needed translating: the spinner stops, but the run,
        // its engine and its session stay for the rest of the page.
        translator.receive(PageTranslationReady(run: run, translated: 0, failed: 0))
        XCTAssertEqual(translator.state, .translated)
        XCTAssertEqual(reported, 0)
        XCTAssertEqual(script.restores, 0)

        // The script pumps on under the same run, and it is still answered.
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the later answer", until: { script.answers(request: 1).count == 1 }) else { return }

        XCTAssertEqual(engine.calls, [["One"]])
        XCTAssertEqual(script.answers(request: 1), [0: "T:One"])
        XCTAssertEqual(script.restores, 0)
    }

    /// A lazy batch that arrives while the reader scrolls is answered under the
    /// run already going, and Show original takes back everything it wrote —
    /// the first paint and the scrolled-in text alike.
    func testShowOriginalPutsBackWhatTheLazyBatchWrote() async {
        let (translator, script, _, run) = await started(texts: ["One"])
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the first answer", until: { script.deliveries.count == 1 }) else { return }
        translator.receive(PageTranslationReady(run: run, translated: 1, failed: 0))
        XCTAssertEqual(translator.state, .translated)

        translator.receive(PageTranslationTextRequest(run: run, request: 2, texts: ["Scrolled in"]))
        guard await waitUntil("the lazy answer", until: { script.deliveries.count == 2 }) else { return }
        XCTAssertEqual(script.answers(request: 2), [0: "T:Scrolled in"])
        // The menu keeps offering Show original, not the busy row.
        XCTAssertEqual(translator.state, .translated)

        await translator.showOriginal()

        XCTAssertEqual(script.restores, 1)
        XCTAssertEqual(translator.state, .idle)
        XCTAssertNil(translator.request)
    }

    func testReadyWithOnlyFailuresShowsTheErrorAndRestores() async {        let (translator, script, _, run) = await started(texts: ["One", "Two"])
        var reported: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in reported.append(failure) }

        translator.receive(PageTranslationReady(run: run, translated: 0, failed: 2))
        guard await waitUntil("the page to be put back", until: { translator.state == .failed(.engine) }) else { return }

        XCTAssertEqual(reported, [.engine])
        XCTAssertEqual(script.restores, 1)
    }

    /// The engine's own reason survives until `ready`: an unsupported pair
    /// keeps its message instead of the generic retry one.
    func testTheEnginesUnsupportedPairIsSaidAtReady() async {
        let engine = FakeEngine()
        engine.throwsAt = [1]
        engine.error = PageTranslationUnsupportedPair()
        let (translator, script, _, run) = await started(texts: ["One"], engine: engine)
        var reported: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in reported.append(failure) }

        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the failed answer", until: { script.answers(request: 1).count == 1 }) else { return }
        translator.receive(PageTranslationReady(run: run, translated: 0, failed: 1))
        guard await waitUntil("the page to be put back", until: { script.restores == 1 }) else { return }

        XCTAssertEqual(reported, [.unsupportedPair])
        XCTAssertEqual(translator.state, .failed(.unsupportedPair))
    }

    func testAFailedRestoreKeepsShowOriginalOnOffer() async {
        let script = FakeScript()
        script.failsRestore = true
        let (translator, _, _, run) = await started(texts: ["One"], script: script)

        // Something the page took: a failed undo must not look like a page
        // that is its own again.
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the answer", until: { script.deliveries.count == 1 }) else { return }
        translator.receive(PageTranslationReady(run: run, translated: 0, failed: 1))
        guard await waitUntil("the failed undo", until: { script.restores == 1 }) else { return }
        await settle()

        XCTAssertEqual(translator.state, .translated)
    }

    /// A retry on the same document starts a run numbered after the failed
    /// one: the old undo's late answer is not that run's state to change.
    func testAStaleRestoreLeavesANewRunAlone() async {
        let script = FakeScript()
        script.failsRestore = true
        script.holdsRestore = true
        let (translator, _, _, run) = await started(texts: ["One"], script: script)
        let handled = CompletionFlag()
        translator.onRestoreHandled = { handled.isSet = true }

        // Something the page took: the failed undo alone would say
        // "translated", which is the wrong answer for a new run.
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the answer", until: { script.answers(request: 1).count == 1 }) else { return }
        translator.receive(PageTranslationReady(run: run, translated: 0, failed: 1))
        guard await waitUntil("the undo to start", until: { script.restoreEntered }) else { return }
        XCTAssertEqual(translator.state, .failed(.engine))

        // The reader tries again before the old undo answers.
        await translator.translate()
        XCTAssertEqual(translator.state, .translating)

        script.releaseRestore()
        // The old undo's answer arrives in a task of its own: wait for it to be
        // handled before reading the state it must leave alone.
        guard await waitUntil("the stale undo to be handled", timeout: .seconds(5), until: { handled.isSet }) else { return }
        await settle()

        XCTAssertEqual(translator.state, .translating)
        XCTAssertEqual(script.restores, 1)
    }

    func testAnAutomaticRunFailureStaysQuietButPutsThePageBack() async {
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, engine: engine)
        var reported = 0
        translator.onFailure = { _, _ in reported += 1 }

        await translator.autoTranslate()
        guard let run = script.currentRun else {
            XCTFail("The automatic run did not start")
            return
        }
        translator.receive(PageTranslationReady(run: run, translated: 0, failed: 1))
        guard await waitUntil("the page to be put back", until: { script.restores == 1 }) else { return }

        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(reported, 0)
    }

    // MARK: - Show original

    func testShowOriginalRestoresThePageAndGoesIdle() async {
        let (translator, script, _, run) = await started(texts: ["One"])
        translator.receive(PageTranslationReady(run: run, translated: 1, failed: 0))
        XCTAssertEqual(translator.state, .translated)

        await translator.showOriginal()

        XCTAssertEqual(script.restores, 1)
        XCTAssertEqual(translator.state, .idle)
        XCTAssertNil(translator.request)
    }

    func testShowOriginalStopsAutomaticTranslationForThisDocument() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script)

        await translator.showOriginal()
        await translator.autoTranslate()

        XCTAssertEqual(script.prepareCount, 0)
        XCTAssertEqual(translator.state, .idle)
    }

    /// WebKit put a document back from its back/forward cache: it may still
    /// hold the translated text it went away with. When its own text cannot be
    /// put back, Show original stays on offer instead of the tab pretending the
    /// page is its own again.
    func testACachedDocumentWhoseUndoFailsKeepsShowOriginal() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script)

        script.failsRestore = true
        await translator.resetForRestoredDocument(host: "example.com")

        XCTAssertEqual(script.restores, 1)
        XCTAssertEqual(translator.state, .translated)

        // The next restore works: the page is its own again, and the row goes
        // back to "Translate page".
        script.failsRestore = false
        await translator.resetForRestoredDocument(host: "example.com")

        XCTAssertEqual(script.restores, 2)
        XCTAssertEqual(translator.state, .idle)
    }

    /// A run the reader starts while a cached document's undo is still on its
    /// way keeps its own state: the undo's answer does not write over it.
    func testARunStartedDuringACachedDocumentsUndoKeepsItsState() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, availability: { _, _ in .installed })

        script.holdsRestore = true
        let restore = Task { await translator.resetForRestoredDocument(host: "example.com") }
        guard await waitUntil("the undo to be asked for", until: { script.restores == 1 }) else { return }

        await translator.translate()
        XCTAssertEqual(translator.state, .preparing)

        script.releaseRestore()
        await restore.value

        XCTAssertEqual(translator.state, .preparing)
        translator.reset()
    }

    /// A run that writes while a cached document's undo is still on its way
    /// keeps its need for an undo: the old undo's answer does not clear it, so
    /// a later cancelled session still leaves Show original on offer.
    func testAWriteDuringACachedDocumentsUndoKeepsItsUndo() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, availability: { _, _ in .installed })

        script.holdsRestore = true
        let restore = Task { await translator.resetForRestoredDocument(host: "example.com") }
        guard await waitUntil("the undo to be asked for", until: { script.restores == 1 }) else { return }

        await translator.translate()
        guard let request = translator.request?.id else {
            XCTFail("The run did not ask for a session")
            return
        }
        let session = Task { await translator.resume(with: engine, requestID: request) }
        guard await waitUntil("the pump to start", until: { script.begins.count == 1 }) else { return }
        let run = script.currentRun ?? 0
        translator.receive(PageTranslationTextRequest(run: run, request: 1, texts: ["One"]))
        guard await waitUntil("the write", until: { script.deliveries.count == 1 }) else { return }

        script.holdsRestore = false
        script.releaseRestore()
        await restore.value

        // The session goes while the page holds the new run's text.
        session.cancel()
        guard await waitUntil("the run to be dropped", timeout: .seconds(5), until: { translator.request == nil }) else {
            translator.reset()
            return
        }
        XCTAssertEqual(translator.state, .translated)
        translator.reset()
        await session.value
    }

    // MARK: - The tab in front

    /// A tab woken beside the one in front starts out of sight: its automatic
    /// run waits for the reader to look at it, instead of asking for the
    /// session the page in front owns.
    func testATabWokenOutOfSightWaitsForItsFirstLook() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, availability: { _, _ in .installed })

        translator.pageWillLoad(onScreen: false)
        await translator.autoTranslate()
        await settle()

        XCTAssertEqual(script.prepareCount, 0)
        XCTAssertNil(translator.request)
        XCTAssertEqual(translator.state, .idle)

        translator.pageDidBecomeActive { .rules }
        guard await waitUntil("the run to start once the tab is in front", until: { translator.request != nil }) else { return }

        XCTAssertEqual(translator.state, .preparing)
        XCTAssertEqual(script.prepareCount, 1)
    }

    func testAnAutomaticRunWaitsForTheTabToComeToTheFront() async {
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, engine: engine)

        translator.pageDidLeaveScreen()
        await translator.autoTranslate()
        await settle()

        XCTAssertEqual(script.prepareCount, 0)
        XCTAssertEqual(translator.state, .idle)

        translator.pageDidBecomeActive { .rules }
        guard await waitUntil("the run to start on the front tab", until: { script.begins.count == 1 }) else { return }
        XCTAssertEqual(translator.state, .translating)
    }

    /// The rules are asked again when the tab comes back: the reader may have
    /// turned automatic translation off while the page was in the background.
    func testAPendingRunIsDroppedWhenTheRulesNoLongerApply() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine())

        translator.pageDidLeaveScreen()
        await translator.autoTranslate()
        translator.pageDidBecomeActive { nil }
        await settle()

        XCTAssertEqual(script.prepareCount, 0)
        XCTAssertEqual(translator.state, .idle)
    }

    /// What asked for the run is asked again too: the site's memory may have
    /// ended while the page was away, or the rules may translate it now.
    func testAPendingRunsTriggerIsAskedAgainWhenTheTabReturns() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }
        translator.reset(host: host)

        // A page of the same site in another language: the tab's memory would
        // leave it alone, the rules translate it.
        script.language = "fr"
        script.sample = "Cette page est écrite en français et parle de beaucoup de choses différentes."
        translator.pageDidLeaveScreen()
        await translator.autoTranslate(trigger: .rememberedSite)
        XCTAssertEqual(script.prepareCount, 1)

        translator.pageDidBecomeActive { .rules }
        guard await waitUntil("the rules' run to start", until: { script.begins.count == 2 }) else { return }

        XCTAssertEqual(translator.state, .translating)
    }

    func testATapRunsEvenWhenTheTabIsNotInFront() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine())

        translator.pageDidLeaveScreen()
        await translator.translate()

        XCTAssertEqual(script.prepareCount, 1)
        XCTAssertEqual(translator.state, .translating)
    }

    /// Apple's session belongs to the page in front. A tap whose pair is still
    /// being checked when the reader switches tabs waits for the tab instead of
    /// asking for a session nothing could restart after a timeout.
    func testATapThatLosesTheTabWhileThePairIsCheckedWaitsForItsReturn() async {
        let script = FakeScript()
        let held = HeldAvailability()
        defer { held.release() }
        let translator = makeTranslator(script: script, availability: { _, _ in await held.status() })

        let tap = Task { await translator.translate() }
        guard await waitUntil("the pair to be checked", until: { held.entered }) else {
            held.release()
            await tap.value
            return
        }
        translator.pageDidLeaveScreen()
        held.release()
        await tap.value

        // No request was published off screen, and no timer runs for one.
        XCTAssertNil(translator.request)
        XCTAssertEqual(translator.state, .idle)
        XCTAssertTrue(translator.isWaitingForScreen)

        // Back on the tab, the reader's run goes on as the tap asked.
        translator.pageDidBecomeActive { nil }
        guard await waitUntil("the reader's run on the front tab", until: { translator.request != nil }) else { return }

        XCTAssertEqual(translator.state, .preparing)
        XCTAssertFalse(translator.isWaitingForScreen)
    }

    /// The same for an automatic run: it waits for the tab and asks the rules
    /// again when it comes back, instead of starting a session off screen.
    func testAnAutomaticRunThatLosesTheTabWhileThePairIsCheckedWaitsForItsReturn() async {
        let script = FakeScript()
        let held = HeldAvailability()
        defer { held.release() }
        let translator = makeTranslator(script: script, availability: { _, _ in await held.status() })

        let run = Task { await translator.autoTranslate() }
        guard await waitUntil("the pair to be checked", until: { held.entered }) else {
            held.release()
            await run.value
            return
        }
        translator.pageDidLeaveScreen()
        held.release()
        await run.value

        XCTAssertNil(translator.request)
        XCTAssertTrue(translator.isWaitingForScreen)

        translator.pageDidBecomeActive { .rules }
        guard await waitUntil("the automatic run on the front tab", until: { translator.request != nil }) else { return }

        XCTAssertEqual(translator.state, .preparing)
    }

    /// A site's rule run that loses the tab while the pair is checked waits for
    /// the tab and goes on as a rule run. It must not come back as the reader's
    /// tap, which is what makes the tab remember the site.
    func testASiteRuleRunThatLosesTheTabStaysARuleRun() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let host = "example.com"
        let script = FakeScript()
        script.count = 1
        let held = HeldAvailability()
        defer { held.release() }
        let translator = makeTranslator(
            script: script,
            site: { host },
            host: { host },
            availability: { _, _ in await held.status() }
        )

        let run = Task { await translator.translateFromRule() }
        guard await waitUntil("the pair to be checked", until: { held.entered }) else {
            held.release()
            await run.value
            return
        }
        translator.pageDidLeaveScreen()
        held.release()
        await run.value

        XCTAssertNil(translator.request)
        XCTAssertEqual(translator.state, .idle)
        XCTAssertTrue(translator.isWaitingForScreen)

        translator.pageDidBecomeActive { .rules }
        guard await waitUntil("the rule's run on the front tab", until: { translator.request != nil }) else { return }
        guard let requestID = translator.request?.id else { return }
        let engine = FakeEngine()
        let session = Task { await translator.resume(with: engine, requestID: requestID) }
        guard await waitUntil("the rule's pump to start", until: { script.begins.count == 1 }) else { return }

        // The rule's own write says nothing about the reader keeping the site
        // translated from then on.
        guard await writeOneText(translator, script: script) else { return }
        XCTAssertNil(translator.rememberedSite)

        translator.reset()
        _ = await session.value
    }

    func testAPendingRunDoesNotFollowTheNextDocument() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine())

        translator.pageDidLeaveScreen()
        await translator.autoTranslate()
        translator.reset()
        translator.pageDidBecomeActive { .rules }
        await settle()

        XCTAssertEqual(script.prepareCount, 0)
        XCTAssertEqual(translator.state, .idle)
    }

    // MARK: - SPA routes

    func testARouteChangeDuringATranslationStartsNothing() async {
        let (translator, script, _, _) = await started()

        await translator.routeChanged(trigger: .rules)

        XCTAssertEqual(script.prepareCount, 1)
    }

    func testARouteChangeWithoutTheRulesStartsNothing() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine())

        await translator.routeChanged(trigger: nil)

        XCTAssertEqual(script.prepareCount, 0)
    }

    func testARouteChangeOnAQuietPageStartsTheTranslation() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine())

        await translator.routeChanged(trigger: .rules)

        XCTAssertEqual(script.prepareCount, 1)
        XCTAssertEqual(translator.state, .translating)
    }

    // MARK: - Within a site

    /// A reload, Back or a link after a translation translates itself, the way
    /// Safari keeps translating within a site.
    func testANewDocumentOfTheTranslatedSiteStartsOnItsOwn() async {
        let host = "nl.wikipedia.org"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })

        await translator.translate()
        XCTAssertEqual(translator.state, .translating)
        // A run only says the tab translates this site once the page took a
        // translation of it.
        XCTAssertNil(translator.rememberedSite)
        guard await writeOneText(translator, script: script) else { return }
        XCTAssertEqual(translator.rememberedSite, host)

        translator.reset(host: host)
        XCTAssertEqual(translator.state, .idle)
        // The site's rule is Default and the switch in Settings is off: only the
        // page the reader translated makes this run one of its own.
        XCTAssertEqual(
            translator.autoTranslation(
                rule: .default,
                autoEnabled: false,
                url: URL(string: "https://nl.wikipedia.org/wiki/Amsterdam")
            ),
            .rememberedSite
        )

        await translator.autoTranslate(trigger: .rememberedSite)

        XCTAssertEqual(script.begins.count, 2)
        XCTAssertEqual(translator.state, .translating)
    }

    /// The site's own rules still say more than the tab's memory of it.
    func testTheSitesOwnRulesBeatTheTabsMemory() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }
        translator.reset(host: host)
        let next = URL(string: "https://example.com/next")

        XCTAssertEqual(translator.autoTranslation(rule: .always, autoEnabled: false, url: next), .rules)
        XCTAssertNil(translator.autoTranslation(rule: .never, autoEnabled: true, url: next))
        XCTAssertNil(translator.autoTranslation(rule: .default, autoEnabled: true, url: URL(fileURLWithPath: "/tmp/page.html")))
    }

    /// A page of the same site in another language is not the tab's to
    /// translate on its own.
    func testAPageOfTheSameSiteInAnotherLanguageStaysAlone() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }
        translator.reset(host: host)

        script.language = "fr"
        script.sample = "Cette page est écrite en français et parle de beaucoup de choses différentes."
        await translator.autoTranslate(trigger: .rememberedSite)

        // Read and judged, then left alone without a word.
        XCTAssertEqual(script.prepareCount, 2)
        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(translator.state, .idle)
    }

    /// The tab remembers the site only once the page really took a
    /// translation: a run that began but failed, or wrote nothing, leaves the
    /// site alone.
    func testTheSiteIsRememberedOnlyOnceThePageTookATranslation() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })

        // The pump started, but the page asked for nothing yet.
        await translator.translate()
        XCTAssertEqual(script.begins.count, 1)
        XCTAssertNil(translator.rememberedSite)

        translator.reset(host: host)
        script.failsBegin = true
        await translator.translate()
        XCTAssertNil(translator.rememberedSite)

        script.failsBegin = false
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }

        XCTAssertEqual(translator.rememberedSite, host)
        XCTAssertEqual(translator.rememberedLanguage, "en")
    }

    /// "en" and "en-US" are the same language to a reader, so a page that
    /// declares another region of the language the reader translated is
    /// translated again.
    func testAPageDeclaringAnotherRegionOfTheSameLanguageIsTranslated() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }
        translator.reset(host: host)

        // The text says nothing to recognise it by, so the document's own
        // declaration decides.
        script.sample = "   "
        script.language = "en-US"
        await translator.autoTranslate(trigger: .rememberedSite)

        XCTAssertEqual(script.begins.count, 2)
        XCTAssertEqual(translator.state, .translating)
    }

    /// Traditional and Simplified Chinese are two languages to the tab's
    /// memory: a page that switched script stays alone.
    func testAPageInAnotherScriptOfTheSameLanguageStaysAlone() async {
        let host = "example.com"
        let script = FakeScript()
        script.sample = "   "
        script.language = "zh-Hant"
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }
        XCTAssertEqual(translator.rememberedLanguage, "zh-Hant")
        translator.reset(host: host)

        script.language = "zh-Hans"
        await translator.autoTranslate(trigger: .rememberedSite)

        XCTAssertEqual(script.prepareCount, 2)
        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(translator.state, .idle)
    }

    /// nl. and de.wikipedia.org are two sites, not one.
    func testAnotherSubdomainIsAnotherSite() async {
        var host = "nl.wikipedia.org"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }

        host = "de.wikipedia.org"
        translator.reset(host: host)
        XCTAssertNil(
            translator.autoTranslation(
                rule: .default,
                autoEnabled: false,
                url: URL(string: "https://de.wikipedia.org/wiki/Berlin")
            )
        )
        await translator.autoTranslate(trigger: .rememberedSite)
        XCTAssertEqual(script.begins.count, 1)

        // Leaving the site ended its memory: coming back is a new visit.
        host = "nl.wikipedia.org"
        translator.reset(host: host)
        XCTAssertNil(
            translator.autoTranslation(
                rule: .default,
                autoEnabled: false,
                url: URL(string: "https://nl.wikipedia.org/wiki/Utrecht")
            )
        )
        await translator.autoTranslate(trigger: .rememberedSite)
        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(translator.state, .idle)
    }

    /// Show original is the reader saying no to the site's pages, not just to
    /// the one in front of them.
    func testShowingTheOriginalEndsTheSitesMemory() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }
        XCTAssertEqual(translator.rememberedSite, host)
        await translator.showOriginal()

        translator.reset(host: host)
        XCTAssertNil(
            translator.autoTranslation(
                rule: .default,
                autoEnabled: false,
                url: URL(string: "https://example.com/next")
            )
        )
        await translator.autoTranslate(trigger: .rememberedSite)

        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(translator.state, .idle)
    }

    /// The run keeps its reason while it waits for its tab to come to the front.
    func testARememberedSiteStillChecksTheLanguageAfterWaitingForTheTab() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }
        translator.reset(host: host)

        translator.pageDidLeaveScreen()
        script.language = "fr"
        script.sample = "Cette page est écrite en français et parle de beaucoup de choses différentes."
        await translator.autoTranslate(trigger: .rememberedSite)
        XCTAssertEqual(script.prepareCount, 1)

        translator.pageDidBecomeActive { .rememberedSite }
        guard await waitUntil("the run to resume", until: { script.prepareCount == 2 }) else { return }
        await settle()

        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(translator.state, .idle)
    }

    /// The switch in Settings translates the pages of the site, but it is not
    /// the reader saying they want this site translated from now on: the tab
    /// remembers nothing, so turning the switch off leaves the next page alone.
    func testTheGlobalSwitchDoesNotRememberTheSite() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })

        await translator.autoTranslate()
        guard await writeOneText(translator, script: script) else { return }

        XCTAssertNil(translator.rememberedSite)
        translator.reset(host: host)
        XCTAssertNil(
            translator.autoTranslation(
                rule: .default,
                autoEnabled: false,
                url: URL(string: "https://example.com/next")
            )
        )
    }

    /// A run the site's own rule started says as little: "Always translate"
    /// without a tap is the rule's doing, not the reader's memory.
    func testASiteRuleRunDoesNotRememberTheSite() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })

        await translator.translateFromRule()
        guard await writeOneText(translator, script: script) else { return }

        XCTAssertNil(translator.rememberedSite)
    }

    /// A run the site's memory started keeps the memory: that is what carries
    /// the translation on through the site's pages.
    func testARememberedRunKeepsTheSiteRemembered() async {
        let host = "example.com"
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine(), site: { host }, host: { host })
        await translator.translate()
        guard await writeOneText(translator, script: script) else { return }
        translator.reset(host: host)

        await translator.autoTranslate(trigger: .rememberedSite)
        guard await writeOneText(translator, script: script) else { return }

        XCTAssertEqual(translator.rememberedSite, host)
        XCTAssertEqual(translator.rememberedLanguage, "en")
    }

    // MARK: - The reader's rules

    func testShouldAutoTranslateFollowsTheRules() {
        let page = URL(string: "https://example.com/article")!
        let file = URL(fileURLWithPath: "/tmp/page.html")

        XCTAssertTrue(PageTranslator.shouldAutoTranslate(rule: .default, autoEnabled: true, url: page))
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .default, autoEnabled: false, url: page))
        XCTAssertTrue(PageTranslator.shouldAutoTranslate(rule: .always, autoEnabled: false, url: page))
        XCTAssertTrue(PageTranslator.shouldAutoTranslate(rule: .always, autoEnabled: true, url: page))
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .never, autoEnabled: true, url: page))
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .never, autoEnabled: false, url: page))
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .always, autoEnabled: true, url: file))
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .always, autoEnabled: true, url: nil))
    }

    func testAPickedSiteRuleActsOnTheOpenPage() {
        XCTAssertEqual(PageTranslator.pageAction(for: .always, state: .idle), .translate)
        XCTAssertEqual(PageTranslator.pageAction(for: .always, state: .failed(.engine)), .translate)
        XCTAssertEqual(PageTranslator.pageAction(for: .always, state: .preparing), .none)
        XCTAssertEqual(PageTranslator.pageAction(for: .always, state: .translating), .none)
        XCTAssertEqual(PageTranslator.pageAction(for: .always, state: .translated), .none)

        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: .preparing), .showOriginal)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: .translating), .showOriginal)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: .translated), .showOriginal)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: .idle), .none)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: .failed(.sameLanguage)), .none)

        XCTAssertEqual(PageTranslator.pageAction(for: .default, state: .idle), .none)
        XCTAssertEqual(PageTranslator.pageAction(for: .default, state: .translated), .none)
    }

    // MARK: - Apple's batch

    /// Apple treats using a session after its configuration changed as fatal.
    /// The host ends the reads still running on the old session and waits for
    /// them before it changes the configuration, so none can step it after.
    func testAConfigurationChangeWaitsForTheReadToFinish() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let reads = PageSessionReads()
        let entered = CompletionFlag()
        let finished = CompletionFlag()
        let gate = HeldGate()
        defer { gate.release() }
        let read = Task { @MainActor in
            try? await reads.run {
                entered.isSet = true
                await gate.wait()
                // The read itself is over here, not only the task that wrapped
                // it: the configuration may not change before this point.
                finished.isSet = true
            }
        }
        guard await waitUntil("the read to start", timeout: .seconds(5), until: { entered.isSet }) else {
            gate.release()
            await read.value
            return
        }

        let changed = CompletionFlag()
        let change = Task { @MainActor in
            await reads.cancelAllAndWait()
            changed.isSet = true
        }
        await settle()
        // A read held inside Apple's stream keeps the configuration as it is.
        XCTAssertFalse(changed.isSet)
        XCTAssertFalse(finished.isSet)

        gate.release()
        guard await waitUntil("the change to go on", timeout: .seconds(5), until: { changed.isSet }) else {
            await read.value
            return
        }
        XCTAssertTrue(finished.isSet)
        await read.value
        await change.value
    }

    /// A cancelled read stops asking Apple for answers: the session is about to
    /// be replaced.
    func testACancelledReadStopsAskingTheSession() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let reads = PageSessionReads()
        let delivered = DeliveredGroups()
        var continuation: AsyncThrowingStream<AppleBatchAnswers.Answer, Error>.Continuation?
        let answers = AsyncThrowingStream<AppleBatchAnswers.Answer, Error> { continuation = $0 }
        let entered = CompletionFlag()
        let read = Task { @MainActor in
            try? await reads.run {
                entered.isSet = true
                try await AppleBatchAnswers.read(
                    answers,
                    texts: ["One"],
                    flushSize: ApplePageTextTranslator.flushSize
                ) { group in
                    delivered.record(group)
                }
            }
        }
        guard await waitUntil("the read to start", timeout: .seconds(5), until: { entered.isSet }) else {
            continuation?.finish()
            await read.value
            return
        }

        let cancelled = CompletionFlag()
        let cancel = Task { @MainActor in
            await reads.cancelAllAndWait()
            cancelled.isSet = true
        }
        guard await waitUntil("the read to end", timeout: .seconds(5), until: { cancelled.isSet }) else {
            continuation?.finish()
            await read.value
            return
        }
        // An answer arriving after the read ended reaches nothing.
        continuation?.yield(AppleBatchAnswers.Answer(clientIdentifier: "0", targetText: "T:One"))
        continuation?.finish()
        await read.value
        await cancel.value

        XCTAssertEqual(delivered.count, 0)
    }

    /// A read cancelled while an answer is being written into the page must not
    /// step the session again afterwards, even when the iterator itself does
    /// not look at cancellation: the session is about to be replaced.
    func testACancelledReadIsNotSteppedAgain() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let reads = PageSessionReads()
        let answers = CountingAnswers([
            AppleBatchAnswers.Answer(clientIdentifier: "0", targetText: "T:One"),
            AppleBatchAnswers.Answer(clientIdentifier: "1", targetText: "T:Two"),
        ])
        let delivered = DeliveredGroups()
        let delivery = HeldGate()
        defer { delivery.release() }
        let entered = CompletionFlag()
        let read = Task { @MainActor in
            try? await reads.run {
                entered.isSet = true
                try await AppleBatchAnswers.read(
                    answers,
                    texts: ["One", "Two"],
                    flushSize: ApplePageTextTranslator.flushSize
                ) { group in
                    delivered.record(group)
                    await delivery.wait()
                }
            }
        }
        guard await waitUntil("the first answer to reach the page", timeout: .seconds(5), until: { delivery.entered }) else {
            delivery.release()
            await read.value
            return
        }
        XCTAssertEqual(answers.steps, 1)

        let cancelled = CompletionFlag()
        let cancel = Task { @MainActor in
            await reads.cancelAllAndWait()
            cancelled.isSet = true
        }
        // The read is inside the page's write: the cancellation is only seen
        // once that answer is taken.
        await settle()
        XCTAssertFalse(cancelled.isSet)
        delivery.release()
        guard await waitUntil("the read to end", timeout: .seconds(5), until: { cancelled.isSet }) else {
            await read.value
            return
        }
        await read.value
        await cancel.value

        // The second answer was never asked of the session, and never reached
        // the page.
        XCTAssertEqual(answers.steps, 1)
        XCTAssertEqual(delivered.groups, [[0: "T:One"]])
    }

    /// Every answer reaches the page as Apple gives it: the paragraph the
    /// reader looks at does not wait for the five after it.
    func testEachAppleAnswerIsHandedOverAtOnce() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's batch answers need iOS 18.") }
        XCTAssertEqual(ApplePageTextTranslator.flushSize, 1)
        var continuation: AsyncThrowingStream<AppleBatchAnswers.Answer, Error>.Continuation?
        let answers = AsyncThrowingStream<AppleBatchAnswers.Answer, Error> { continuation = $0 }
        let delivered = DeliveredGroups()
        let read = Task { @MainActor in
            try await AppleBatchAnswers.read(
                answers,
                texts: ["One", "Two"],
                flushSize: ApplePageTextTranslator.flushSize
            ) { group in
                delivered.record(group)
            }
        }
        guard let continuation else {
            XCTFail("The stream did not start")
            return
        }

        // The first answer reaches the page while Apple is still working on
        // the second.
        continuation.yield(AppleBatchAnswers.Answer(clientIdentifier: "0", targetText: "T:One"))
        guard await waitUntil("the first answer to reach the page", timeout: .seconds(5), until: { delivered.count == 1 }) else {
            // A stream nobody finished would leave the read suspended.
            continuation.finish()
            _ = try? await read.value
            return
        }
        XCTAssertEqual(delivered.groups, [[0: "T:One"]])

        continuation.yield(AppleBatchAnswers.Answer(clientIdentifier: "1", targetText: "T:Two"))
        continuation.finish()
        try await read.value

        XCTAssertEqual(delivered.groups, [[0: "T:One"], [1: "T:Two"]])
    }

    /// Apple's sequence can answer some texts and then fail. Those answers
    /// reached the page before the error: the page's pump is waiting for them
    /// and no retry would bring them back.
    func testAFailedBatchStillDeliversWhatAppleAnsweredFirst() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's batch answers need iOS 18.") }
        let answers = AsyncThrowingStream<AppleBatchAnswers.Answer, Error> { continuation in
            continuation.yield(AppleBatchAnswers.Answer(clientIdentifier: "0", targetText: "T:One"))
            continuation.finish(throwing: PageTranslationScriptError.badAnswer)
        }
        let delivered = DeliveredGroups()

        do {
            try await AppleBatchAnswers.read(
                answers,
                texts: ["One", "Two"],
                flushSize: ApplePageTextTranslator.flushSize
            ) { group in
                delivered.record(group)
            }
            XCTFail("The failed batch did not throw")
        } catch {
            XCTAssertTrue(error is PageTranslationScriptError)
        }

        // The answer Apple gave first is the page's, the rest stays its own.
        XCTAssertEqual(delivered.groups, [[0: "T:One"]])
    }

    /// A delivery that throws is the caller's own failure: the batch is not
    /// handed over a second time.
    func testAFailedDeliveryIsNotRetried() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's batch answers need iOS 18.") }
        let answers = AsyncThrowingStream<AppleBatchAnswers.Answer, Error> { continuation in
            continuation.yield(AppleBatchAnswers.Answer(clientIdentifier: "0", targetText: "T:One"))
            continuation.finish()
        }
        let delivered = DeliveredGroups()

        do {
            try await AppleBatchAnswers.read(
                answers,
                texts: ["One"],
                flushSize: ApplePageTextTranslator.flushSize
            ) { group in
                delivered.record(group)
                throw PageTranslationScriptError.badAnswer
            }
            XCTFail("The failed delivery did not throw")
        } catch {
            XCTAssertTrue(error is PageTranslationScriptError)
        }

        XCTAssertEqual(delivered.count, 1)
    }

    // MARK: - Languages

    func testTheTargetKeepsItsScript() {
        XCTAssertEqual(PageTranslationTarget(languageCode: "de-AT").languageCode, "de")
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh-Hant").languageCode, "zh-Hant")
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh-TW").languageCode, "zh-Hant")
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh").languageCode, "zh-Hans")
    }

    func testSameLanguageComparesTheScript() {
        let traditional = PageLanguage(code: "zh", script: "Hant", identifier: "zh-Hant")
        let simplified = PageTranslationTarget(languageCode: "zh-Hans")
        let traditionalTarget = PageTranslationTarget(languageCode: "zh-Hant")

        XCTAssertFalse(PageLanguage.isSame(traditional, as: simplified))
        XCTAssertTrue(PageLanguage.isSame(traditional, as: traditionalTarget))
    }

    func testAChineseRegionResolvesItsScript() {
        XCTAssertEqual(PageLanguage.resolvedScript(of: "zh-TW"), "Hant")
        XCTAssertEqual(PageLanguage.resolvedScript(of: "zh-CN"), "Hans")
        XCTAssertEqual(PageLanguage.resolvedScript(of: "de"), nil)
    }

    func testANumberingExtensionDoesNotChangeTheScript() {
        // "latn" here is the numbering system, not the page's script.
        XCTAssertNil(PageLanguage.scriptCode(of: "zh-TW-u-nu-latn"))
        XCTAssertNil(PageLanguage.scriptCode(of: "de"))
        XCTAssertEqual(PageLanguage.scriptCode(of: "zh-hant"), "Hant")
    }

    func testLanguagesAreComparedByBaseCodeAndScript() {
        XCTAssertTrue(PageLanguage.isSameLanguage("en-US", "en"))
        XCTAssertTrue(PageLanguage.isSameLanguage("de", "de-AT"))
        XCTAssertFalse(PageLanguage.isSameLanguage("fr", "en"))
        XCTAssertFalse(PageLanguage.isSameLanguage("zh-Hans", "zh-Hant"))
        // The script a region resolves to counts like a written one: the
        // remembered language and the page's declared one agree only then.
        XCTAssertTrue(PageLanguage.isSameLanguage("zh-Hant", "zh-TW"))
        XCTAssertFalse(PageLanguage.isSameLanguage("zh-Hans", "zh-TW"))
        XCTAssertTrue(PageLanguage.isSameLanguage("zh-TW", "zh-Hant"))
        XCTAssertTrue(PageLanguage.isSameLanguage("zh", "zh-Hans"))
        XCTAssertFalse(PageLanguage.isSameLanguage("", "en"))
    }

    func testTheRememberedLanguageIsNormalized() {
        XCTAssertEqual(PageLanguage.normalized("en-US"), "en")
        XCTAssertEqual(PageLanguage.normalized("de"), "de")
        XCTAssertEqual(PageLanguage.normalized("zh-Hant"), "zh-Hant")
        // A region resolves to the script Chinese is written in there.
        XCTAssertEqual(PageLanguage.normalized("zh-TW"), "zh-Hant")
        XCTAssertNil(PageLanguage.normalized(""))
    }

    func testTheDeclaredLanguageAnswersWhenTheTextSaysNothing() {
        let language = PageLanguage.detect(sample: "", declared: "zh-TW")

        XCTAssertEqual(language?.code, "zh")
        XCTAssertEqual(language?.script, "Hant")
    }

    // MARK: - Messages

    func testATranslateMessageIsReadOnlyWhenItIsWellFormed() {
        let good: [String: Any] = ["type": "translate", "run": 3, "request": 1, "texts": ["One", "Two"]]
        let ask = PageTranslationMessage.textRequest(from: good)
        XCTAssertEqual(ask, PageTranslationTextRequest(run: 3, request: 1, texts: ["One", "Two"]))

        XCTAssertNil(PageTranslationMessage.textRequest(from: [
            "type": "translate", "run": 0, "request": 1, "texts": ["One"],
        ]))
        XCTAssertNil(PageTranslationMessage.textRequest(from: [
            "type": "translate", "run": 3, "request": 1, "texts": [String](),
        ]))
        XCTAssertNil(PageTranslationMessage.textRequest(from: [
            "type": "ready", "run": 3, "translated": 1, "failed": 0,
        ]))

        // A value that is not a text is answered as "no translation" rather
        // than shifting the indices after it.
        let odd = PageTranslationMessage.textRequest(from: [
            "type": "translate", "run": 3, "request": 2, "texts": ["One", 7] as [Any],
        ])
        XCTAssertEqual(odd?.texts, ["One", ""])

        // A text longer than the script ever sends is not shortened: the page
        // would write it over the whole text.
        let long = PageTranslationMessage.textRequest(from: [
            "type": "translate", "run": 3, "request": 3,
            "texts": [String(repeating: "a", count: PageTranslationMessage.maxTextLength + 1)],
        ])
        XCTAssertEqual(long?.texts, [""])
    }

    func testAReadyMessageIsReadOnlyWhenItIsWellFormed() {
        let good: [String: Any] = ["type": "ready", "run": 4, "translated": 2, "failed": 1]
        XCTAssertEqual(PageTranslationMessage.ready(from: good), PageTranslationReady(run: 4, translated: 2, failed: 1))

        XCTAssertNil(PageTranslationMessage.ready(from: ["type": "ready", "run": 0, "translated": 1, "failed": 0]))
        XCTAssertNil(PageTranslationMessage.ready(from: ["type": "ready", "run": 4, "translated": -1, "failed": 0]))
        XCTAssertNil(PageTranslationMessage.ready(from: ["type": "translate", "run": 4, "translated": 1, "failed": 0]))
    }
}

// MARK: - Apple's own page translation, in an iOS app running on a Mac

/// Drives the app's real translator with Apple's real `TranslationSession` over
/// a real `WKWebView`. Apple documents that the iOS Simulator cannot translate,
/// so this runs only in an iOS app on a Mac (a device also runs it; the skip is
/// what the simulator run checks).
///
/// The languages must already be installed: the test never shows a download
/// sheet. German → English is the pair the page fixtures use.
@available(iOS 26.0, *)
@MainActor
final class PageTranslationOnMacTests: XCTestCase {
    /// The page the fixtures live on: the app's cache needs a site, as the
    /// browser's own tab names one.
    private static let site = "translation-test.example"

    private struct HarnessError: Error, CustomStringConvertible {
        let description: String
        init(_ description: String) { self.description = description }
    }

    private var webView: WKWebView?
    private var translators: [PageTranslator] = []
    private var sessionTasks: [Task<Void, Never>] = []

    override func tearDown() async throws {
        for translator in translators { translator.reset() }
        translators.removeAll()
        for task in sessionTasks { task.cancel() }
        for task in sessionTasks { _ = await task.value }
        sessionTasks.removeAll()
        webView?.stopLoading()
        webView = nil
        try await super.tearDown()
    }

    // MARK: - The pair

    private func requireGermanToEnglishInstalled() async throws {
        guard ProcessInfo.processInfo.isiOSAppOnMac else {
            throw XCTSkip("Apple's page translation needs a device or an iOS app on a Mac; the iOS Simulator cannot translate.")
        }
        let status = await LanguageAvailability().status(
            from: Locale.Language(identifier: "de"),
            to: Locale.Language(identifier: "en")
        )
        guard status == .installed else {
            throw XCTSkip("German → English is \(Self.name(of: status)) on this Mac. Install both in System Settings → General → Language & Region → Translation Languages, then run this test again.")
        }
    }

    private static func name(of status: LanguageAvailability.Status) -> String {
        switch status {
        case .installed: return "installed"
        case .supported: return "supported but not installed"
        case .unsupported: return "unsupported"
        @unknown default: return "a status this build does not know"
        }
    }

    // MARK: - A real page, wired as the browser wires it

    private func makePage(_ html: String) async throws -> (webView: WKWebView, script: PageTranslationScriptRunner, translator: PageTranslator) {
        let configuration = WKWebViewConfiguration()
        configuration.userContentController = WKUserContentController()
        let webView = WKWebView(
            frame: CGRect(x: 0, y: 0, width: 390, height: 844),
            configuration: configuration
        )
        // The real script, injected on demand into the browser's own world, and
        // the real handler posting its requests back to the translator.
        let script = PageTranslationScriptRunner()
        script.webView = webView
        let translator = PageTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "en"),
            site: { [weak webView] in webView?.url?.host?.lowercased() ?? PageTranslationOnMacTests.site },
            host: { PageTranslationOnMacTests.site },
            cache: PageTranslationCache(),
            preferences: AppServices.preferences,
            sessionTimeout: .seconds(180)
        )
        configuration.userContentController.add(
            PageTranslationHandler(translator: translator),
            contentWorld: PageTranslationScriptRunner.world,
            name: PageTranslationMessage.handlerName
        )
        self.webView = webView
        translators.append(translator)
        let address = "https://\(Self.site)/page"
        webView.loadHTMLString(html, baseURL: URL(string: address))
        guard await waitForDocument(webView, address: address) else {
            XCTFail("The test page did not finish loading")
            throw HarnessError("The test page did not finish loading")
        }
        return (webView, script, translator)
    }

    /// Starts the run with the app's own path and hands Apple's session over,
    /// as `PageTranslationSessionHost` does from `translationTask`.
    private func startRun(
        on translator: PageTranslator,
        automatic: Bool = false
    ) async throws -> Task<Void, Never> {
        if automatic {
            await translator.autoTranslate(trigger: .rules)
        } else {
            await translator.translate()
        }
        guard let request = translator.request else {
            XCTFail("The run did not ask for a session; state is \(translator.state)")
            throw HarnessError("The run did not ask for a session")
        }
        let session = TranslationSession(
            installedSource: Locale.Language(identifier: request.source),
            target: Locale.Language(identifier: request.target)
        )
        let engine = ApplePageTextTranslator(session: session)
        let task = Task { @MainActor in
            _ = await translator.resume(with: engine, requestID: request.id)
        }
        sessionTasks.append(task)
        let started = await waitUntil("the run to start", timeout: .seconds(60)) {
            translator.state == .translating || translator.state == .translated
        }
        guard started else {
            XCTFail("The run never started translating; state is \(translator.state)")
            throw HarnessError("The run never started translating")
        }
        return task
    }

    private func waitUntil(
        _ what: String,
        timeout: Duration = .seconds(30),
        _ condition: @MainActor () async -> Bool
    ) async -> Bool {
        let deadline = ContinuousClock.now + timeout
        while ContinuousClock.now < deadline {
            if await condition() { return true }
            try? await Task.sleep(for: .milliseconds(10))
        }
        return false
    }

    /// A fresh web view's empty document already answers `complete`, so the
    /// wait also demands the page's own address and some text: the load has
    /// really happened.
    private func waitForDocument(
        _ webView: WKWebView,
        address: String,
        timeout: Duration = .seconds(20)
    ) async -> Bool {
        let source = "({ ready: document.readyState, href: location.href, "
            + "text: document.body ? document.body.innerText.length : 0 })"
        let deadline = ContinuousClock.now + timeout
        while ContinuousClock.now < deadline {
            if let value = try? await webView.evaluateJavaScript(source),
               let info = value as? [String: Any],
               (info["ready"] as? String) == "complete",
               let href = info["href"] as? String, href.hasPrefix(address),
               let text = (info["text"] as? NSNumber)?.intValue, text > 0 {
                return true
            }
            try? await Task.sleep(for: .milliseconds(20))
        }
        return false
    }

    // MARK: - Reading the page

    private func bodyText(of webView: WKWebView) async -> String? {
        ((try? await webView.evaluateJavaScript("document.body.innerText")) as? String)
    }

    private func javaScriptString(_ source: String, in webView: WKWebView) async -> String? {
        ((try? await webView.evaluateJavaScript(source)) as? String)
    }

    private func javaScriptInt(_ source: String, in webView: WKWebView) async throws -> Int {
        let value = try await webView.evaluateJavaScript(source)
        guard let number = value as? NSNumber else {
            throw HarnessError("The page answered \(String(describing: value)) instead of a number")
        }
        return number.intValue
    }

    /// Keeps each paragraph's own text in the page world, where the translation
    /// script (in its own world) cannot see it.
    private func captureParagraphOriginals(in webView: WKWebView) async {
        _ = try? await webView.evaluateJavaScript(
            "window.__pageTranslatorOriginalParagraphs = Array.from(document.querySelectorAll('p'), function (p) { return p.textContent; });"
        )
    }

    private func changedParagraphs(in webView: WKWebView) async -> Int {
        let source = "(window.__pageTranslatorOriginalParagraphs || []).filter("
            + "function (text, i) { var p = document.querySelectorAll('p')[i]; return p && p.textContent !== text; }"
            + ").length"
        return ((try? await webView.evaluateJavaScript(source)) as? NSNumber)?.intValue ?? 0
    }

    // MARK: - The pages

    private static let germanPage = """
    <!DOCTYPE html>
    <html lang="de">
    <head><meta charset="utf-8"><title>Mein Zuhause</title></head>
    <body>
    <h1>Willkommen zu Hause</h1>
    <p id="intro">Das Haus ist groß und der Garten ist schön. Die Familie wohnt seit vielen Jahren dort und freut sich über die ruhige Straße.</p>
    <p id="nested">Das <strong>Haus</strong> ist <em>sehr</em> alt und hat viele kleine Fenster.</p>
    <p id="link">Bitte <a id="more" href="https://example.com/mehr">klicken Sie hier</a>, um mehr über das Haus und den Garten zu erfahren.</p>
    </body>
    </html>
    """

    private static func longGermanPage(paragraphs: Int) -> String {
        var body = ""
        for index in 0..<paragraphs {
            body += "<p id=\"p\(index)\">Absatz Nummer \(index + 1): Das große Haus steht in einem schönen Garten, und viele Bäume wachsen ringsum. Die Familie wohnt seit vielen Jahren dort und freut sich über die ruhige Straße vor der Tür.</p>\n"
        }
        return """
        <!DOCTYPE html>
        <html lang="de">
        <head><meta charset="utf-8"><title>Ein langer Text</title></head>
        <body><h1>Ein langer Text</h1>
        \(body)</body>
        </html>
        """
    }

    // MARK: - The tests

    func testAPageTranslatesRestoresExactlyAndTranslatesAgainOnAMac() async throws {
        try await requireGermanToEnglishInstalled()
        let page = try await makePage(Self.germanPage)
        let webView = page.webView
        let translator = page.translator

        let originalBody = await bodyText(of: webView) ?? ""
        let originalTitle = await javaScriptString("document.title", in: webView) ?? ""
        XCTAssertFalse(originalBody.isEmpty)
        XCTAssertEqual(originalTitle, "Mein Zuhause")
        XCTAssertTrue(originalBody.contains("Haus"))

        // The reader's tap on the translation row.
        _ = try await startRun(on: translator)
        // The test's web view is never scrolled by a reader: make the run cover
        // the whole page, the path the find bar uses in the app.
        translator.findInPageOpened()

        let translated = await waitUntil("the page to be in English", timeout: .seconds(180)) {
            let text = await self.bodyText(of: webView) ?? ""
            return text.contains("house") && text.contains("garden") && !text.contains("Haus")
        }
        let body = await bodyText(of: webView) ?? ""
        XCTAssertTrue(translated, "The page did not translate; body starts: \(body.prefix(400))")
        XCTAssertFalse(body.contains("Haus"), "German text stayed on the page: \(body.prefix(400))")
        XCTAssertTrue(body.lowercased().contains("house"))
        XCTAssertTrue(body.lowercased().contains("garden"))
        XCTAssertTrue(body.lowercased().contains("click"), "The link text did not translate")
        XCTAssertTrue(body.lowercased().contains("welcome"), "The heading did not translate")

        let title = await javaScriptString("document.title", in: webView) ?? ""
        XCTAssertNotEqual(title, "Mein Zuhause", "The document title did not translate")
        XCTAssertFalse(title.contains("Zuhause"))

        let linkHref = await javaScriptString("document.querySelector('#more')?.getAttribute('href')", in: webView)
        XCTAssertEqual(linkHref, "https://example.com/mehr", "The link's address changed")
        let paragraphs = try await javaScriptInt("document.querySelectorAll('p').length", in: webView)
        XCTAssertEqual(paragraphs, 3, "The page structure changed")
        let strongCount = try await javaScriptInt("document.querySelectorAll('#nested strong').length", in: webView)
        let emphasisCount = try await javaScriptInt("document.querySelectorAll('#nested em').length", in: webView)
        XCTAssertEqual(strongCount, 1, "The nested inline element was lost")
        XCTAssertEqual(emphasisCount, 1, "The nested inline element was lost")
        let strong = await javaScriptString("document.querySelector('#nested strong')?.innerText", in: webView) ?? ""
        XCTAssertTrue(strong.lowercased().contains("house"), "The nested inline element kept its German text: \(strong)")

        // Show original puts the exact German back.
        await translator.showOriginal()
        XCTAssertEqual(translator.state, .idle)
        let restoredBody = await bodyText(of: webView) ?? ""
        let restoredTitle = await javaScriptString("document.title", in: webView) ?? ""
        XCTAssertEqual(restoredBody, originalBody, "Show original did not restore the page's own text")
        XCTAssertEqual(restoredTitle, originalTitle)

        // A second run translates the page again without an error.
        _ = try await startRun(on: translator)
        translator.findInPageOpened()
        let translatedAgain = await waitUntil("the page to be in English again", timeout: .seconds(180)) {
            let text = await self.bodyText(of: webView) ?? ""
            return text.contains("house") && !text.contains("Haus")
        }
        let secondBody = await bodyText(of: webView) ?? ""
        XCTAssertTrue(translatedAgain, "The second run did not translate the page; body starts: \(secondBody.prefix(400))")
        XCTAssertEqual(translator.state, .translated)
    }

    func testTheAutomaticRulePathTranslatesWithoutATapOnAMac() async throws {
        try await requireGermanToEnglishInstalled()
        let page = try await makePage(Self.germanPage)
        let webView = page.webView
        let translator = page.translator

        // No tap: the site's "Always translate" rule (or the Settings switch)
        // asks for this run, and its failure would stay quiet.
        _ = try await startRun(on: translator, automatic: true)
        translator.findInPageOpened()

        let translated = await waitUntil("the automatic run to translate the page", timeout: .seconds(180)) {
            let text = await self.bodyText(of: webView) ?? ""
            return text.contains("house") && !text.contains("Haus")
        }
        let body = await bodyText(of: webView) ?? ""
        XCTAssertTrue(translated, "The automatic run did not translate the page; body starts: \(body.prefix(400))")
        XCTAssertEqual(translator.state, .translated)
        XCTAssertNil(translator.rememberedSite, "A rule run must not remember the site as the reader's wish")

        await translator.showOriginal()
        XCTAssertEqual(translator.state, .idle)
    }

    func testCancellingAMidRunLongPageLeavesNoHalfTranslatedTextOnAMac() async throws {
        try await requireGermanToEnglishInstalled()
        let paragraphs = 300
        let page = try await makePage(Self.longGermanPage(paragraphs: paragraphs))
        let webView = page.webView
        let translator = page.translator

        let paragraphCount = try await javaScriptInt("document.querySelectorAll('p').length", in: webView)
        XCTAssertEqual(paragraphCount, paragraphs)
        await captureParagraphOriginals(in: webView)

        _ = try await startRun(on: translator)
        translator.findInPageOpened()

        let wrote = await waitUntil("the first paragraph to be translated", timeout: .seconds(180)) {
            (await self.changedParagraphs(in: webView)) > 0
        }
        let changedBeforeCancel = await changedParagraphs(in: webView)
        XCTAssertTrue(wrote, "No paragraph was translated before the cancel")
        XCTAssertLessThan(changedBeforeCancel, paragraphs, "The whole page was translated before the cancel")
        XCTAssertEqual(
            translator.state,
            .translating,
            "The run had already ended before the cancel; state is \(translator.state)"
        )

        await translator.showOriginal()
        XCTAssertEqual(translator.state, .idle, "Cancel did not end in the idle state")
        XCTAssertNil(translator.request)

        let changedAfterRestore = await changedParagraphs(in: webView)
        XCTAssertEqual(changedAfterRestore, 0, "\(changedAfterRestore) paragraphs kept translated text after Show original")
        let first = await javaScriptString("document.querySelector('#p0')?.innerText", in: webView) ?? ""
        XCTAssertTrue(first.hasPrefix("Absatz Nummer 1:"), "The first paragraph was not restored: \(first.prefix(200))")
        XCTAssertFalse(first.lowercased().contains("house"))
        let restoredTitle = await javaScriptString("document.title", in: webView) ?? ""
        XCTAssertEqual(restoredTitle, "Ein langer Text")
    }
}
