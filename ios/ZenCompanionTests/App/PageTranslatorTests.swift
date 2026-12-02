import XCTest
import Translation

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

/// A clock the cache tests move forward, so a ten-minute expiry costs no wait.
private final class CacheClock {
    var now = Date(timeIntervalSince1970: 0)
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
        private var released = false
        private var gate: CheckedContinuation<Void, Never>?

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

        func release() {
            released = true
            gate?.resume()
            gate = nil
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
        await session.value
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
            await stale.value
            return
        }

        // The stale session left the newer request in place, and started nothing.
        XCTAssertEqual(translator.request?.id, second.id)
        XCTAssertTrue(script.begins.isEmpty)
        translator.reset()
        await stale.value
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

    func testAnAutomaticRunWithoutASessionStaysQuiet() async {
        let script = FakeScript()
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
        await session.value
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
        await session.value
        await settle()

        XCTAssertEqual(translator.state, .translated)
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

    func testReadyWithOnlyFailuresShowsTheErrorAndRestores() async {
        let (translator, script, _, run) = await started(texts: ["One", "Two"])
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

    // MARK: - The tab in front

    func testAnAutomaticRunWaitsForTheTabToComeToTheFront() async {
        let script = FakeScript()
        let engine = FakeEngine()
        let translator = makeTranslator(script: script, engine: engine)

        translator.pageDidLeaveScreen()
        await translator.autoTranslate()
        await settle()

        XCTAssertEqual(script.prepareCount, 0)
        XCTAssertEqual(translator.state, .idle)

        translator.pageDidBecomeActive { true }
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
        translator.pageDidBecomeActive { false }
        await settle()

        XCTAssertEqual(script.prepareCount, 0)
        XCTAssertEqual(translator.state, .idle)
    }

    func testATapRunsEvenWhenTheTabIsNotInFront() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine())

        translator.pageDidLeaveScreen()
        await translator.translate()

        XCTAssertEqual(script.prepareCount, 1)
        XCTAssertEqual(translator.state, .translating)
    }

    func testAPendingRunDoesNotFollowTheNextDocument() async {
        let script = FakeScript()
        let translator = makeTranslator(script: script, engine: FakeEngine())

        translator.pageDidLeaveScreen()
        await translator.autoTranslate()
        translator.reset()
        translator.pageDidBecomeActive { true }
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
        translator.reset(host: host)

        script.language = "fr"
        script.sample = "Cette page est écrite en français et parle de beaucoup de choses différentes."
        await translator.autoTranslate(trigger: .rememberedSite)

        // Read and judged, then left alone without a word.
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
        translator.reset(host: host)

        translator.pageDidLeaveScreen()
        script.language = "fr"
        script.sample = "Cette page est écrite en français et parle de beaucoup de choses différentes."
        await translator.autoTranslate(trigger: .rememberedSite)
        XCTAssertEqual(script.prepareCount, 1)

        translator.pageDidBecomeActive { true }
        guard await waitUntil("the run to resume", until: { script.prepareCount == 2 }) else { return }
        await settle()

        XCTAssertEqual(script.begins.count, 1)
        XCTAssertEqual(translator.state, .idle)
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

    /// Every answer reaches the page as Apple gives it: the paragraph the
    /// reader looks at does not wait for the five after it.
    func testEachAppleAnswerIsHandedOverAtOnce() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's batch answers need iOS 18.") }
        XCTAssertEqual(ApplePageTextTranslator.flushSize, 1)
        let answers = AsyncThrowingStream<AppleBatchAnswers.Answer, Error> { continuation in
            continuation.yield(AppleBatchAnswers.Answer(clientIdentifier: "0", targetText: "T:One"))
            continuation.yield(AppleBatchAnswers.Answer(clientIdentifier: "1", targetText: "T:Two"))
            continuation.finish()
        }
        let delivered = DeliveredGroups()

        try await AppleBatchAnswers.read(
            answers,
            texts: ["One", "Two"],
            flushSize: ApplePageTextTranslator.flushSize
        ) { group in
            delivered.record(group)
        }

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
