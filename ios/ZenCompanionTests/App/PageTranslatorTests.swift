import XCTest
import Translation

@testable import ZenCompanion

/// A test fixture that waits for the test. Teardown lets it go, so the worker
/// held in it can reach its own end instead of staying suspended.
@MainActor
private protocol ReleasableFixture {
    func release()
}

/// Long enough that the recogniser is sure, and in the test's own language.
private let englishSample = "This page is written in English and talks about a great many different things."

@MainActor
final class PageTranslatorTests: XCTestCase {
    // MARK: - Fakes

    @MainActor
    private final class FakeScript: PageTranslationScripting {
        private let snapshot: PageTextSnapshot
        private(set) var startCount = 0
        private(set) var restoreCount = 0
        private(set) var applied: [[PageTextResult]] = []

        /// When set, `start()` waits for the test, so page text reported
        /// meanwhile can be sent in before the snapshot arrives.
        var holdsStart = false
        /// When set, every write to the page fails, the way a page that went
        /// away does.
        var failsApply = false
        /// When set, the restore fails: the page keeps the translated text.
        var failsRestore = false
        /// When set, `restore()` waits for the test, so a new document can
        /// commit while the old one is still being put back.
        var holdsRestore = false
        private var entered = false
        private var enteredWaiters: [CheckedContinuation<Void, Never>] = []
        private var gate: CheckedContinuation<Void, Never>?
        private var restoreEntered = false
        private var restoreEnteredWaiters: [CheckedContinuation<Void, Never>] = []
        private var restoreGate: CheckedContinuation<Void, Never>?

        var appliedUnits: [PageTextResult] { applied.flatMap { $0 } }

        init(units: [PageTextUnit], language: String? = "en", sample: String = englishSample) {
            snapshot = PageTextSnapshot(language: language, sample: sample, units: units)
        }

        func start() async throws -> PageTextSnapshot {
            startCount += 1
            entered = true
            let waiters = enteredWaiters
            enteredWaiters = []
            waiters.forEach { $0.resume() }
            if holdsStart {
                await withCheckedContinuation { gate = $0 }
            }
            return snapshot
        }

        func waitUntilStarted() async {
            if entered { return }
            await withCheckedContinuation { enteredWaiters.append($0) }
        }

        func release() {
            gate?.resume()
            gate = nil
        }

        /// Waits until `restore()` is inside the page, before it answers.
        func waitUntilRestoring() async {
            if restoreEntered { return }
            await withCheckedContinuation { restoreEnteredWaiters.append($0) }
        }

        /// Lets a held restore finish.
        func releaseRestore() {
            restoreGate?.resume()
            restoreGate = nil
        }

        func apply(_ results: [PageTextResult]) async throws {
            if failsApply { throw PageTranslationScriptError.noPage }
            applied.append(results)
        }

        func restore() async throws {
            restoreCount += 1
            restoreEntered = true
            let waiters = restoreEnteredWaiters
            restoreEnteredWaiters = []
            waiters.forEach { $0.resume() }
            if holdsRestore {
                await withCheckedContinuation { restoreGate = $0 }
            }
            if failsRestore { throw PageTranslationScriptError.noPage }
        }
    }

    /// Answers at once, with the whole answer in one group.
    @MainActor
    private final class FakeEngine: PageTextTranslating {
        private(set) var calls: [[String]] = []

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
        }
    }

    /// Answers only once the test lets it, so a cancel can land mid-job.
    @MainActor
    private final class GatedEngine: PageTextTranslating, ReleasableFixture {
        private var started: CheckedContinuation<Void, Never>?
        private var gate: CheckedContinuation<Void, Never>?
        private var finishedWaiters: [CheckedContinuation<Void, Never>] = []
        private var didStart = false
        private var didFinish = false
        private var released = false

        func waitUntilStarted() async {
            if didStart { return }
            await withCheckedContinuation { started = $0 }
        }

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            didStart = true
            started?.resume()
            started = nil
            if !released {
                await withCheckedContinuation { gate = $0 }
            }
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
            didFinish = true
            finishedWaiters.forEach { $0.resume() }
            finishedWaiters = []
        }

        func release() {
            released = true
            gate?.resume()
            gate = nil
        }

        func waitUntilFinished() async {
            if didFinish { return }
            await withCheckedContinuation { finishedWaiters.append($0) }
        }
    }

    /// Holds its first chunk before answering it, so text reported meanwhile
    /// lands behind a chunk that is already in the engine.
    @MainActor
    private final class HoldingEngine: PageTextTranslating, ReleasableFixture {
        private(set) var calls: [[String]] = []
        private var gate: CheckedContinuation<Void, Never>?
        private var started: CheckedContinuation<Void, Never>?
        private var didBlock = false
        private var released = false
        private var heldOnce = false

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if !heldOnce, !released {
                heldOnce = true
                didBlock = true
                started?.resume()
                started = nil
                await withCheckedContinuation { gate = $0 }
            }
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
        }

        func waitUntilBlocked() async {
            if didBlock { return }
            await withCheckedContinuation { started = $0 }
        }

        func release() {
            released = true
            gate?.resume()
            gate = nil
        }
    }

    /// Answers the first chunk at once and holds the next one, so the test can
    /// see the visible part done while near text is still in the engine.
    @MainActor
    private final class SecondChunkEngine: PageTextTranslating, ReleasableFixture {
        private(set) var calls: [[String]] = []
        private var gate: CheckedContinuation<Void, Never>?
        private var started: CheckedContinuation<Void, Never>?
        private var didBlock = false
        private var released = false

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if calls.count > 1, !released {
                didBlock = true
                started?.resume()
                started = nil
                await withCheckedContinuation { gate = $0 }
            }
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
        }

        func waitUntilBlocked() async {
            if didBlock { return }
            await withCheckedContinuation { started = $0 }
        }

        func release() {
            released = true
            gate?.resume()
            gate = nil
        }
    }

    /// Streams its answer in two groups and waits for the test in between, so
    /// the test can see the page written before the engine is done.
    @MainActor
    private final class StreamingEngine: PageTextTranslating, ReleasableFixture {
        private(set) var calls: [[String]] = []
        private var gate: CheckedContinuation<Void, Never>?
        private var waiter: CheckedContinuation<Void, Never>?
        private var released = false
        private(set) var streamedFirstGroup = false

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            let split = max(1, texts.count / 2)
            try await each((0..<split).map { (index: $0, text: "T:" + texts[$0]) })
            streamedFirstGroup = true
            waiter?.resume()
            waiter = nil
            if !released {
                await withCheckedContinuation { gate = $0 }
            }
            try await each((split..<texts.count).map { (index: $0, text: "T:" + texts[$0]) })
        }

        func waitForFirstGroup() async {
            if streamedFirstGroup { return }
            await withCheckedContinuation { waiter = $0 }
        }

        func release() {
            released = true
            gate?.resume()
            gate = nil
        }
    }

    /// Fails the chunk it is told to, counting from 1. Every other chunk
    /// answers, so a job that keeps going after the failure can be told apart
    /// from one that stopped there.
    @MainActor
    private final class FlakyEngine: PageTextTranslating {
        private(set) var calls: [[String]] = []
        private let failsAt: Int

        init(failsAt: Int) {
            self.failsAt = failsAt
        }

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if calls.count == failsAt { throw PageTranslationScriptError.badAnswer }
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
        }
    }

    /// Throws the way Apple's session does when the reader dismisses the
    /// language download.
    @MainActor
    private final class CancellingEngine: PageTextTranslating {
        private(set) var calls: [[String]] = []

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            throw PageTranslationCancelled()
        }
    }

    /// Answers its first calls, then cancels the way Apple does when the
    /// reader dismisses the download view. A job whose first chunk the memo
    /// answered reaches this only later on.
    @MainActor
    private final class CancellingLaterEngine: PageTextTranslating {
        private(set) var calls: [[String]] = []
        private let answersUntil: Int

        init(answersUntil: Int) {
            self.answersUntil = answersUntil
        }

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if calls.count > answersUntil { throw PageTranslationCancelled() }
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
        }
    }

    /// The worker runs on its own once a job starts, so a test waits for what
    /// it asked for instead of for the call to return.
    private func waitUntil(
        _ what: String,
        timeout: Duration = .seconds(10),
        until condition: @MainActor () -> Bool
    ) async {
        let deadline = ContinuousClock.now + timeout
        while ContinuousClock.now < deadline {
            if condition() { return }
            try? await Task.sleep(for: .milliseconds(5))
        }
        XCTFail("Timed out waiting for \(what)")
    }

    /// Every translator a test built, and every fixture that may still hold a
    /// worker. Teardown ends the jobs first, so a released engine's late
    /// answer belongs to a page that is gone, then lets the engine go.
    private var translators: [PageTranslator] = []
    private var enginesToRelease: [() -> Void] = []

    override func tearDown() async throws {
        for translator in translators {
            translator.reset()
        }
        translators.removeAll()
        for release in enginesToRelease {
            release()
        }
        enginesToRelease.removeAll()
        try await super.tearDown()
    }

    private func makeTranslator(
        script: PageTranslationScripting,
        target: PageTranslationTarget? = nil,
        engine: PageTextTranslating? = nil,
        preferences: PreferencesStoring? = nil,
        availability: PageTranslationAvailability? = nil,
        sessionTimeout: Duration? = nil
    ) -> PageTranslator {
        let translator = PageTranslator(
            script: script,
            target: target,
            engine: engine,
            preferences: preferences ?? AppServices.preferences,
            availability: availability ?? { source, target in
                await PageTranslationAvailabilityCheck.status(from: source, to: target)
            },
            sessionTimeout: sessionTimeout ?? .seconds(15)
        )
        translators.append(translator)
        if let engine, let releasable = engine as? ReleasableFixture {
            enginesToRelease.append { releasable.release() }
        }
        return translator
    }

    private func makeTranslator(
        units: [PageTextUnit],
        target: String = "de",
        engine: PageTextTranslating
    ) -> (PageTranslator, FakeScript) {
        let script = FakeScript(units: units)
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: target),
            engine: engine
        )
        return (translator, script)
    }

    // MARK: - The queue

    func testQueueTakesVisibleUnitsFirst() {
        var queue = PageTranslationQueue()
        queue.enqueue([
            PageTextUnit(id: 1, text: "Near one", visible: false),
            PageTextUnit(id: 2, text: "Visible two"),
            PageTextUnit(id: 3, text: "Near three", visible: false),
            PageTextUnit(id: 4, text: "Visible four"),
        ])

        XCTAssertTrue(queue.hasVisible)
        XCTAssertEqual(queue.count, 4)
        XCTAssertEqual(queue.next(limit: 2).map(\.id), [2, 4])
        XCTAssertEqual(queue.next(limit: 8).map(\.id), [1, 3])
        XCTAssertTrue(queue.isEmpty)
    }

    func testQueueReenqueueReplacesTextAndPromotes() {
        var queue = PageTranslationQueue()
        queue.enqueue([
            PageTextUnit(id: 1, text: "One", visible: false),
            PageTextUnit(id: 2, text: "Two", visible: false),
        ])
        queue.enqueue([PageTextUnit(id: 1, text: "Uno", visible: false)])

        // The same id is not translated twice: the newest text wins.
        XCTAssertEqual(queue.next(limit: 8), [
            PageTextUnit(id: 2, text: "Two", visible: false),
            PageTextUnit(id: 1, text: "Uno", visible: false),
        ])

        // A promotion takes the unit out of the near lane and puts it first.
        queue.enqueue([
            PageTextUnit(id: 5, text: "Five", visible: false),
            PageTextUnit(id: 6, text: "Six", visible: false),
        ])
        queue.enqueue([PageTextUnit(id: 6, text: "Six", visible: true)])
        XCTAssertTrue(queue.hasVisible)
        XCTAssertEqual(queue.next(limit: 8).map(\.id), [6, 5])
    }

    func testQueueDropRemovesFromBothLanes() {
        var queue = PageTranslationQueue()
        queue.enqueue([
            PageTextUnit(id: 1, text: "One"),
            PageTextUnit(id: 2, text: "Two", visible: false),
            PageTextUnit(id: 3, text: "Three", visible: false),
        ])

        queue.drop(ids: [1, 3, 42])

        XCTAssertFalse(queue.hasVisible)
        XCTAssertEqual(queue.next(limit: 8).map(\.id), [2])
        XCTAssertTrue(queue.isEmpty)
    }

    func testQueueCapsNearUnits() {
        var queue = PageTranslationQueue()
        let units = (0..<(PageTranslationMessage.maxSnapshotUnits + 5)).map {
            PageTextUnit(id: $0, text: "Text \($0)", visible: false)
        }

        queue.enqueue(units)

        XCTAssertEqual(queue.count, PageTranslationMessage.maxSnapshotUnits)
        // A unit already held still takes its new text past the cap.
        queue.enqueue([PageTextUnit(id: 0, text: "New text", visible: false)])
        XCTAssertEqual(queue.count, PageTranslationMessage.maxSnapshotUnits)
        XCTAssertEqual(queue.next(limit: 1), [PageTextUnit(id: 1, text: "Text 1", visible: false)])
    }

    /// A long lane is drained without moving what is left: the order is the
    /// same as it would be with a plain array, however many batches it takes.
    func testQueueDrainsLongLanesInOrder() {
        var queue = PageTranslationQueue()
        queue.enqueue((0..<400).map { PageTextUnit(id: $0, text: "Text \($0)", visible: false) })

        var drained: [Int] = []
        while !queue.isEmpty {
            drained += queue.next(limit: PageTranslator.nearChunk).map(\.id)
        }

        XCTAssertEqual(drained, Array(0..<400))
        XCTAssertEqual(queue.count, 0)
    }

    func testQueueReplacesTextAfterPartOfTheLaneIsDrained() {
        var queue = PageTranslationQueue()
        queue.enqueue([
            PageTextUnit(id: 1, text: "One", visible: false),
            PageTextUnit(id: 2, text: "Two", visible: false),
        ])

        XCTAssertEqual(queue.next(limit: 1).map(\.id), [1])
        queue.enqueue([PageTextUnit(id: 2, text: "Dos", visible: false)])

        XCTAssertFalse(queue.contains(1))
        XCTAssertEqual(queue.next(limit: 8), [PageTextUnit(id: 2, text: "Dos", visible: false)])
    }

    // MARK: - Batching

    func testTranslatesVisibleTextInSmallChunks() async {
        let units = (0..<130).map { PageTextUnit(id: $0, text: "Phrase number \($0)") }
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 130 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls.map(\.count), Array(repeating: 8, count: 16) + [2])
        XCTAssertEqual(translator.state, .translated)
        // Every chunk reached the page as it came back.
        XCTAssertEqual(script.applied.count, 17)
    }

    func testVisibleUnitsGoToTheEngineBeforeNearOnes() async {
        let visible = (0..<10).map { PageTextUnit(id: $0, text: "Visible \($0)") }
        let near = (100..<103).map { PageTextUnit(id: $0, text: "Near \($0)", visible: false) }
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: near + visible, engine: engine)

        await translator.translate()
        await waitUntil("the visible text first") {
            script.appliedUnits.count == 13 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls.flatMap { $0 }, visible.map(\.text) + near.map(\.text))
        XCTAssertEqual(translator.state, .translated)
    }

    func testTranslatedAsSoonAsTheVisiblePartIsDone() async {
        let visible = (0..<3).map { PageTextUnit(id: $0, text: "Visible \($0)") }
        let near = (100..<140).map { PageTextUnit(id: $0, text: "Near \($0)", visible: false) }
        let engine = SecondChunkEngine()
        let (translator, script) = makeTranslator(units: visible + near, engine: engine)

        await translator.translate()
        await engine.waitUntilBlocked()

        // The visible text is written while the second, near chunk is still in
        // the engine: the spinner stops, the work does not.
        XCTAssertEqual(translator.state, .translated)
        XCTAssertEqual(script.appliedUnits.count, 8)
        XCTAssertEqual(engine.calls.count, 2)

        engine.release()
        await waitUntil("the near text too") { script.appliedUnits.count == 43 }
    }

    func testTheSameTextInOneBatchIsTranslatedOnce() async {
        let units = [
            PageTextUnit(id: 1, text: "Hello"),
            PageTextUnit(id: 2, text: "Hello"),
            PageTextUnit(id: 3, text: "Bye"),
        ]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await waitUntil("the page to be translated") { script.appliedUnits.count == 3 }

        XCTAssertEqual(engine.calls, [["Hello", "Bye"]])
        XCTAssertEqual(script.appliedUnits.filter { $0.text == "T:Hello" }.map(\.id), [1, 2])
        XCTAssertEqual(script.appliedUnits.filter { $0.text == "T:Bye" }.map(\.id), [3])
    }

    func testSecondJobReusesTheMemo() async {
        let units = [PageTextUnit(id: 1, text: "Hello"), PageTextUnit(id: 2, text: "World")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await waitUntil("the first job") { script.appliedUnits.count == 2 }
        XCTAssertEqual(engine.calls.count, 1)

        await translator.showOriginal()
        await translator.translate()
        await waitUntil("the second job") {
            script.appliedUnits.count == 4 && translator.state == .translated
        }

        // The same words are asked for once, and written back from the memo.
        XCTAssertEqual(engine.calls.count, 1)
        XCTAssertEqual(script.applied.last, [
            PageTextResult(id: 1, text: "T:Hello", source: "Hello"),
            PageTextResult(id: 2, text: "T:World", source: "World"),
        ])
        XCTAssertEqual(translator.state, .translated)
    }

    func testResultsCarryTheTextTheyWereTranslatedFrom() async {
        let units = [PageTextUnit(id: 1, text: "Hello"), PageTextUnit(id: 2, text: "Bye")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await waitUntil("the page to be translated") { script.appliedUnits.count == 2 }

        // The page can tell a stale answer from a fresh one.
        XCTAssertEqual(script.applied.last, [
            PageTextResult(id: 1, text: "T:Hello", source: "Hello"),
            PageTextResult(id: 2, text: "T:Bye", source: "Bye"),
        ])
    }

    /// Swift reads "Café" and "Cafe\u{0301}" as the same string; the page
    /// script compares exactly. Each result names the spelling its own unit
    /// holds, so the other unit's answer is not taken for a stale one.
    func testCanonicallyEquivalentTextKeepsEachUnitsSource() async {
        let precomposed = "Caf\u{00E9}"
        let decomposed = "Cafe\u{0301}"
        XCTAssertEqual(precomposed, decomposed)

        let units = [
            PageTextUnit(id: 1, text: precomposed),
            PageTextUnit(id: 2, text: decomposed),
        ]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await waitUntil("the page to be translated") { script.appliedUnits.count == 2 }

        // The same words are asked for once, but each unit keeps its own text.
        XCTAssertEqual(engine.calls, [[precomposed]])
        XCTAssertEqual(script.appliedUnits.map(\.id), [1, 2])
        // The page script compares exactly, so the spelling is compared as it
        // comes out: the same code units, not merely an equal `String`.
        XCTAssertEqual(
            script.appliedUnits.map { Array($0.source.utf16) },
            units.map { Array($0.text.utf16) }
        )

        // The memo answers the next job, and keeps each spelling as well.
        await translator.showOriginal()
        await translator.translate()
        await waitUntil("the memo job") { script.appliedUnits.count == 4 }

        XCTAssertEqual(engine.calls.count, 1)
        XCTAssertEqual(
            script.appliedUnits.suffix(2).map { Array($0.source.utf16) },
            units.map { Array($0.text.utf16) }
        )
    }

    func testStreamingWritesGroupsBeforeTheChunkIsDone() async {
        let units = [PageTextUnit(id: 1, text: "Hello"), PageTextUnit(id: 2, text: "World")]
        let engine = StreamingEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await engine.waitForFirstGroup()

        // The first group is in the page while the engine still works.
        XCTAssertEqual(script.appliedUnits, [PageTextResult(id: 1, text: "T:Hello", source: "Hello")])
        XCTAssertEqual(translator.state, .translating)

        engine.release()
        await waitUntil("the rest of the answer") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }
        XCTAssertEqual(script.appliedUnits.last, PageTextResult(id: 2, text: "T:World", source: "World"))
        XCTAssertEqual(translator.state, .translated)
    }

    // MARK: - Failures

    func testUnsupportedPairFailsBeforeASessionIsAskedFor() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        var asked = 0
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            availability: { _, _ in
                asked += 1
                return .unsupported
            }
        )

        await translator.translate()

        XCTAssertEqual(asked, 1)
        XCTAssertEqual(translator.state, .failed(.unsupportedPair))
        XCTAssertNil(translator.request)
        XCTAssertEqual(script.restoreCount, 1)
    }

    func testNoSessionInTimeFailsInsteadOfSpinning() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            availability: { _, _ in .supported },
            sessionTimeout: .milliseconds(60)
        )

        await translator.translate()
        XCTAssertEqual(translator.state, .preparing)
        XCTAssertNotNil(translator.request)

        await waitUntil("the session timeout") {
            if case .failed = translator.state { return true }
            return false
        }
        XCTAssertEqual(translator.state, .failed(.engine))
        XCTAssertNil(translator.request)
        XCTAssertEqual(script.restoreCount, 1)
    }

    func testQuietJobStaysQuietWhenNoSessionComes() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            availability: { _, _ in .supported },
            sessionTimeout: .milliseconds(60)
        )
        var failures = 0
        translator.onFailure = { _, _ in failures += 1 }

        await translator.autoTranslate()
        await waitUntil("the session timeout") { translator.state == .idle && script.restoreCount == 1 }

        XCTAssertEqual(failures, 0)
        XCTAssertNil(translator.request)
    }

    func testFirstChunkErrorFailsTheJob() async {
        let units = [
            PageTextUnit(id: 1, text: "Hello"),
            PageTextUnit(id: 2, text: "Near", visible: false),
        ]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await waitUntil("the job to fail") {
            if case .failed = translator.state { return true }
            return false
        }

        XCTAssertEqual(translator.state, .failed(.engine))
        XCTAssertTrue(script.appliedUnits.isEmpty)
        XCTAssertEqual(script.restoreCount, 1)
    }

    /// Dismissing Apple's download view is not "this language can't be
    /// translated": the job ends quietly, with the page's own text back.
    func testADismissedDownloadEndsTheJobQuietly() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        let engine = CancellingEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        await translator.translate()
        await waitUntil("the job to end") { translator.state == .idle && script.restoreCount == 1 }

        XCTAssertEqual(engine.calls.count, 1)
        XCTAssertTrue(failures.isEmpty)
        XCTAssertTrue(script.applied.isEmpty)
    }

    /// What Apple throws when the reader dismisses the download view is a
    /// cancelled Cocoa error, not a language pair it cannot do.
    @available(iOS 18.0, *)
    func testADismissedDownloadIsNotAnUnsupportedPair() {
        let cancelled = ApplePageTextTranslator.mapped(CocoaError(.userCancelled))
        XCTAssertTrue(cancelled is PageTranslationCancelled)

        let unsupported = ApplePageTextTranslator.mapped(TranslationError.unsupportedLanguagePairing)
        XCTAssertTrue(unsupported is PageTranslationUnsupportedPair)
    }

    /// The first chunk is fully answered by the memo, so a dismiss lands on a
    /// later chunk: the job still ends quietly, with the page's own text back.
    func testADismissedDownloadInALaterChunkEndsTheJobQuietly() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        let engine = CancellingLaterEngine(answersUntil: 1)
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        await translator.translate()
        await waitUntil("the first job") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
        await translator.showOriginal()
        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.restoreCount, 1)

        // The second job's first chunk comes from the memo alone, so the
        // engine is only asked once new text arrives.
        await translator.translate()
        await waitUntil("the memo to be written") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }
        XCTAssertEqual(engine.calls.count, 1)

        translator.receive(units: [PageTextUnit(id: 2, text: "Fresh", visible: false)])
        await waitUntil("the job to end quietly") {
            translator.state == .idle && script.restoreCount == 2
        }

        XCTAssertEqual(engine.calls.count, 2)
        XCTAssertTrue(failures.isEmpty)
    }

    /// A write that fails is the chunk failing: the page never got that text,
    /// so the worker says so instead of leaving the job looking translated.
    func testAFailedPageWriteFailsTheFirstChunk() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        script.failsApply = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        await translator.translate()
        await waitUntil("the job to fail") {
            if case .failed = translator.state { return true }
            return false
        }

        XCTAssertEqual(engine.calls, [["Hello"]])
        XCTAssertTrue(script.applied.isEmpty)
        XCTAssertEqual(translator.state, .failed(.engine))
        // The original goes back: nothing the job wrote may stay.
        XCTAssertEqual(script.restoreCount, 1)
    }

    func testALaterChunkErrorKeepsTheRestGoing() async {
        // Two full visible chunks, then a mixed one: the second fails, and the
        // third proves the worker did not stop at the failure.
        let visible = (0..<18).map { PageTextUnit(id: $0, text: "Visible \($0)") }
        let near = (100..<103).map { PageTextUnit(id: $0, text: "Near \($0)", visible: false) }
        let engine = FlakyEngine(failsAt: 2)
        let (translator, script) = makeTranslator(units: visible + near, engine: engine)

        await translator.translate()
        await waitUntil("the job to finish") {
            translator.state == .translated && engine.calls.count == 3
        }

        XCTAssertEqual(engine.calls.map(\.count), [8, 8, 5])
        XCTAssertEqual(script.appliedUnits.count, 13)
        XCTAssertEqual(script.appliedUnits.map(\.id), Array(0..<8) + [16, 17, 100, 101, 102])
        // The failed chunk's own text never reached the page.
        XCTAssertTrue(script.appliedUnits.allSatisfy { $0.id < 8 || $0.id > 15 })
        XCTAssertEqual(script.restoreCount, 0)
    }

    // MARK: - Jobs

    func testShowOriginalMidJobDropsLateResults() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = GatedEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await engine.waitUntilStarted()
        await translator.showOriginal()
        engine.release()
        await engine.waitUntilFinished()

        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.restoreCount, 1)
        XCTAssertTrue(script.applied.isEmpty)
    }

    /// Show original while the script is still being injected: the restore
    /// probe saw nothing active, so the start that lands afterwards has to be
    /// undone instead of staying on the page.
    func testShowOriginalWhileTheScriptStartsLeavesNothingActive() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        let job = Task { await translator.translate() }
        await script.waitUntilStarted()
        await translator.showOriginal()
        XCTAssertEqual(script.restoreCount, 1)

        script.release()
        await job.value

        // The stale start did not leave the script active: a second restore.
        XCTAssertEqual(script.restoreCount, 2)
        XCTAssertEqual(translator.state, .idle)
        XCTAssertTrue(engine.calls.isEmpty)
        XCTAssertTrue(script.applied.isEmpty)
    }

    /// The page could not be put back: the translated text is still there, so
    /// the row keeps offering Show original for another try.
    func testAFailedRestoreKeepsShowOriginalAvailable() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }

        script.failsRestore = true
        await translator.showOriginal()

        XCTAssertEqual(translator.state, .translated)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: translator.state), .showOriginal)

        // The reader tries again, and this time the page gives its text back.
        script.failsRestore = false
        await translator.showOriginal()
        XCTAssertEqual(translator.state, .idle)
    }

    /// The restore is still on the page when the next document commits: its
    /// late answer leaves the new document's idle state alone.
    func testResetWhileTheRestoreIsPendingKeepsIdle() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }

        script.holdsRestore = true
        let restoring = Task { await translator.showOriginal() }
        await script.waitUntilRestoring()

        translator.reset()
        XCTAssertEqual(translator.state, .idle)

        script.releaseRestore()
        await restoring.value

        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.restoreCount, 1)
    }

    /// The same while the restore fails: the new document is idle, not showing
    /// the old one's translated state.
    func testResetWhileTheFailingRestoreIsPendingKeepsIdle() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }

        script.holdsRestore = true
        script.failsRestore = true
        let restoring = Task { await translator.showOriginal() }
        await script.waitUntilRestoring()

        translator.reset()
        XCTAssertEqual(translator.state, .idle)

        script.releaseRestore()
        await restoring.value

        // Without the generation check the catch would set .translated here.
        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.restoreCount, 1)
    }

    func testResetReturnsToIdleWithoutRestoringThePage() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        translator.reset()

        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.restoreCount, 0)
    }

    /// The next document starts with nothing remembered: the old page's text
    /// and its translations do not carry over to another page.
    func testANewDocumentForgetsTheMemo() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await waitUntil("the first document") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
        XCTAssertEqual(engine.calls.count, 1)

        translator.reset()
        await translator.translate()
        await waitUntil("the second document") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls, [["Hello"], ["Hello"]])
    }

    func testSameLanguageLeavesThePageAlone() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, target: "en", engine: engine)

        await translator.translate()

        XCTAssertEqual(translator.state, .failed(.sameLanguage))
        XCTAssertTrue(engine.calls.isEmpty)
        XCTAssertTrue(script.applied.isEmpty)
        // The page said why and stays as it is; the observer it started goes.
        XCTAssertEqual(script.restoreCount, 1)
    }

    // MARK: - Languages

    /// Apple reads a bare "zh" as Simplified Chinese, so a target keeps its
    /// script: Traditional Chinese is not reduced to the language alone.
    func testTheTargetKeepsItsScript() {
        let traditional = PageTranslationTarget(languageCode: "zh-Hant")
        XCTAssertEqual(traditional.languageCode, "zh-Hant")
        XCTAssertEqual(traditional.code, "zh")
        XCTAssertEqual(traditional.script, "Hant")
        // Whatever case the stored identifier has.
        XCTAssertEqual(PageTranslationTarget(languageCode: "ZH-hant").languageCode, "zh-Hant")
        // A bare "zh" is what Apple translates as Simplified.
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh").languageCode, "zh-Hans")
        // A region does not change the translation; the script still does.
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh-Hant-TW").languageCode, "zh-Hant")
        XCTAssertEqual(PageTranslationTarget(languageCode: "de-AT").languageCode, "de")
        XCTAssertNil(PageTranslationTarget(languageCode: "fr").script)
    }

    func testAPlainChinesePreferenceIsSimplified() {
        let preferences = FakePreferences()
        preferences.setString("zh", PreferenceKeys.translationTargetLanguage, scope: .standard)
        XCTAssertEqual(PageTranslationTarget.current(preferences).languageCode, "zh-Hans")

        preferences.setString("zh-Hant", PreferenceKeys.translationTargetLanguage, scope: .standard)
        XCTAssertEqual(PageTranslationTarget.current(preferences).languageCode, "zh-Hant")

        preferences.setString("", PreferenceKeys.translationTargetLanguage, scope: .standard)
        XCTAssertEqual(PageTranslationTarget.current(preferences), .device)
    }

    /// Same language means the same script when both name one: a Traditional
    /// page goes into Simplified rather than being taken as translated already.
    func testSameLanguageComparesTheScript() {
        let traditional = PageLanguage(code: "zh", script: "Hant", identifier: "zh-Hant")
        XCTAssertFalse(PageLanguage.isSame(traditional, as: PageTranslationTarget(languageCode: "zh-Hans")))
        XCTAssertTrue(PageLanguage.isSame(traditional, as: PageTranslationTarget(languageCode: "zh-Hant")))

        // A language with no script of its own is the same by its base code.
        let german = PageLanguage(code: "de", script: nil, identifier: "de-AT")
        XCTAssertTrue(PageLanguage.isSame(german, as: PageTranslationTarget(languageCode: "de")))
        XCTAssertFalse(PageLanguage.isSame(german, as: PageTranslationTarget(languageCode: "fr")))
    }

    /// The script is read from the subtags: `Locale.Language.script` also
    /// names the only script a language has ("Latn" for German).
    func testScriptSubtags() {
        XCTAssertEqual(PageLanguage.scriptCode(of: "zh-Hant"), "Hant")
        XCTAssertEqual(PageLanguage.scriptCode(of: "zh-hant"), "Hant")
        XCTAssertEqual(PageLanguage.scriptCode(of: "zh-Hant-TW"), "Hant")
        XCTAssertNil(PageLanguage.scriptCode(of: "zh"))
        XCTAssertNil(PageLanguage.scriptCode(of: "de"))
        XCTAssertNil(PageLanguage.scriptCode(of: ""))
    }

    /// A Traditional page goes into the Simplified target, and the session
    /// host gets both full identifiers.
    func testATraditionalPageGoesIntoTheSimplifiedTarget() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")], language: "zh-Hant", sample: "")
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "zh-Hans"),
            availability: { _, _ in .supported }
        )

        await translator.translate()

        XCTAssertEqual(translator.state, .preparing)
        XCTAssertEqual(translator.request?.source, "zh-Hant")
        XCTAssertEqual(translator.request?.target, "zh-Hans")
    }

    /// A Traditional reader asking for Traditional has nothing to wait for.
    func testATraditionalPageStaysAsItIsForATraditionalReader() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")], language: "zh-Hant", sample: "")
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "zh-Hant"),
            engine: engine
        )

        await translator.translate()

        XCTAssertEqual(translator.state, .failed(.sameLanguage))
        XCTAssertTrue(engine.calls.isEmpty)
        XCTAssertEqual(script.restoreCount, 1)
    }

    func testAutomaticSameLanguageStaysQuiet() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, target: "en", engine: engine)
        var failures = 0
        translator.onFailure = { _, _ in failures += 1 }

        await translator.autoTranslate()

        // Nothing to say: the reader never asked. The page is untouched and
        // the script's observer stops.
        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(failures, 0)
        XCTAssertTrue(script.applied.isEmpty)
        XCTAssertEqual(script.restoreCount, 1)
    }

    // MARK: - Automatic translation

    func testShouldAutoTranslateFollowsTheRules() {
        let page = URL(string: "https://example.com/article")!
        XCTAssertTrue(PageTranslator.shouldAutoTranslate(rule: .default, autoEnabled: true, url: page))
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .default, autoEnabled: false, url: page))
        XCTAssertTrue(PageTranslator.shouldAutoTranslate(rule: .always, autoEnabled: false, url: page))
        XCTAssertTrue(PageTranslator.shouldAutoTranslate(rule: .always, autoEnabled: true, url: page))
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .never, autoEnabled: true, url: page))
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .never, autoEnabled: false, url: page))
        // Only web pages: a local file has no address to translate.
        let file = URL(fileURLWithPath: "/tmp/page.html")
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .always, autoEnabled: true, url: file))
        XCTAssertFalse(PageTranslator.shouldAutoTranslate(rule: .always, autoEnabled: true, url: nil))
    }

    /// The rule the reader picks in the site menu acts on the page that is
    /// open: "Always translate" starts what a tap on "Translate page" starts,
    /// "Never translate" puts the original back, and "Default" does nothing.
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

    /// "Never translate" picked while the page is still preparing ends the
    /// job: nothing it had in hand reaches the page, and the spinner stops.
    func testNeverWhilePreparingEndsTheJobBeforeItWrites() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        let job = Task { await translator.translate() }
        await script.waitUntilStarted()
        XCTAssertEqual(translator.state, .preparing)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: translator.state), .showOriginal)

        await translator.showOriginal()
        script.release()
        await job.value

        XCTAssertEqual(translator.state, .idle)
        XCTAssertTrue(engine.calls.isEmpty)
        XCTAssertTrue(script.applied.isEmpty)
        // The page is asked to show its original, as a started script may
        // already have put its observer in place; the start that lands after
        // the job ended is undone as well.
        XCTAssertEqual(script.restoreCount, 2)
    }

    func testShowingTheOriginalStopsAutomaticTranslationForThisDocument() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
        await translator.showOriginal()

        await translator.routeChanged(autoApplies: true)
        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.startCount, 1)

        // The next document asks again.
        translator.reset()
        await translator.routeChanged(autoApplies: true)
        await waitUntil("the next document") {
            script.startCount == 2 && script.appliedUnits.count == 2 && translator.state == .translated
        }
        XCTAssertEqual(translator.state, .translated)
    }

    func testRouteChangeDuringATranslationStartsNothing() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }

        await translator.routeChanged(autoApplies: true)

        // The script feeds the new route's text to the session already open.
        XCTAssertEqual(script.startCount, 1)
        XCTAssertEqual(translator.state, .translated)
    }

    func testRouteChangeWithoutTheRulesStartsNothing() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.routeChanged(autoApplies: false)

        XCTAssertEqual(script.startCount, 0)
        XCTAssertEqual(translator.state, .idle)
    }

    func testMemoRestartsWhenTheTargetChanges() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let preferences = FakePreferences()
        preferences.setString("de", PreferenceKeys.translationTargetLanguage, scope: .standard)
        let script = FakeScript(units: units)
        let translator = makeTranslator(script: script, engine: engine, preferences: preferences)

        await translator.translate()
        await waitUntil("the first job") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
        XCTAssertEqual(engine.calls.count, 1)

        await translator.showOriginal()
        preferences.setString("fr", PreferenceKeys.translationTargetLanguage, scope: .standard)
        await translator.translate()
        await waitUntil("the French job") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }

        // The memo belonged to German; French asks the engine again.
        XCTAssertEqual(engine.calls.count, 2)
        XCTAssertEqual(translator.state, .translated)
    }

    func testNewPageTextIsTranslatedWhileTranslated() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await waitUntil("the page to be translated") { script.appliedUnits.count == 1 }
        let before = engine.calls.count

        translator.receive(units: [PageTextUnit(id: 9, text: "A new sentence")])
        await waitUntil("the new sentence") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls.count, before + 1)
        XCTAssertEqual(script.applied.last, [
            PageTextResult(id: 9, text: "T:A new sentence", source: "A new sentence"),
        ])
        XCTAssertEqual(translator.state, .translated)
    }

    /// A page change can reach the queue before the snapshot it is also in.
    /// The live unit holds the newer text, so the snapshot must not replace it.
    func testASnapshotDoesNotReplaceNewerQueuedText() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        let job = Task { await translator.translate() }
        await script.waitUntilStarted()
        translator.receive(units: [PageTextUnit(id: 1, text: "Hello again")])
        script.release()
        await job.value
        await waitUntil("the newer text") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls, [["Hello again"]])
        XCTAssertEqual(script.appliedUnits, [
            PageTextResult(id: 1, text: "T:Hello again", source: "Hello again"),
        ])
    }

    /// The page can withdraw a unit before the snapshot holding it is merged:
    /// the drop must reach the snapshot too, or it is translated anyway.
    func testAUnitDroppedWhilePreparingStaysOutOfTheSnapshot() async {
        let script = FakeScript(units: [
            PageTextUnit(id: 1, text: "Hello"),
            PageTextUnit(id: 2, text: "Near two", visible: false),
        ])
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        let job = Task { await translator.translate() }
        await script.waitUntilStarted()
        // The reader scrolled away from unit 2 before the snapshot arrived.
        translator.drop(ids: [2])
        script.release()
        await job.value
        await waitUntil("the rest of the page") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls.flatMap { $0 }, ["Hello"])
        XCTAssertEqual(script.appliedUnits.map(\.id), [1])
    }

    /// Posted again after being dropped: the page wants it after all, so the
    /// drop no longer keeps it out of the snapshot.
    func testAUnitDroppedThenPostedAgainWhilePreparingIsTranslated() async {
        let script = FakeScript(units: [
            PageTextUnit(id: 1, text: "Hello"),
            PageTextUnit(id: 2, text: "Near two", visible: false),
        ])
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        let job = Task { await translator.translate() }
        await script.waitUntilStarted()
        translator.drop(ids: [2])
        translator.receive(units: [PageTextUnit(id: 2, text: "Near two again", visible: false)])
        script.release()
        await job.value
        await waitUntil("both units") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls.flatMap { $0 }, ["Hello", "Near two again"])
        XCTAssertEqual(script.appliedUnits.map(\.id), [1, 2])
    }

    func testTextSaidWhilePreparingIsTranslatedAfterTheSnapshot() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        let job = Task { await translator.translate() }
        await script.waitUntilStarted()
        // The page script is already observing: this paragraph would never be
        // sent again, so dropping it would leave it in its own language.
        translator.receive(units: [PageTextUnit(id: 2, text: "Added while preparing")])
        XCTAssertEqual(translator.state, .preparing)
        script.release()
        await job.value
        await waitUntil("both texts") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }

        // The text the page reported first waits in the lane first, ahead of
        // the snapshot that arrived after it; both go out in one chunk.
        XCTAssertEqual(engine.calls, [["Added while preparing", "Hello"]])
        XCTAssertEqual(script.appliedUnits, [
            PageTextResult(id: 2, text: "T:Added while preparing", source: "Added while preparing"),
            PageTextResult(id: 1, text: "T:Hello", source: "Hello"),
        ])
        XCTAssertEqual(translator.state, .translated)
    }

    func testTextSaidWhileTheSessionOpensIsTranslatedAfterTheSnapshot() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            availability: { _, _ in .installed }
        )

        await translator.translate()
        XCTAssertEqual(translator.state, .preparing)
        translator.receive(units: [PageTextUnit(id: 2, text: "Added while preparing")])

        // The session host opens Apple's session: the snapshot goes now, and
        // what the page said while it opened follows through the same session.
        let job = Task { await translator.resume(with: engine) }
        await waitUntil("the session handoff to write both") {
            script.appliedUnits.count == 2
        }

        XCTAssertEqual(engine.calls, [["Hello", "Added while preparing"]])
        XCTAssertEqual(script.appliedUnits, [
            PageTextResult(id: 1, text: "T:Hello", source: "Hello"),
            PageTextResult(id: 2, text: "T:Added while preparing", source: "Added while preparing"),
        ])

        // The job ends before the worker is awaited, so the worker can return
        // even when the handoff wrote nothing.
        await translator.showOriginal()
        await job.value
    }

    func testDroppedUnitNeverReachesTheEngine() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        let job = Task { await translator.translate() }
        await script.waitUntilStarted()
        translator.receive(units: [
            PageTextUnit(id: 2, text: "Near two", visible: false),
            PageTextUnit(id: 3, text: "Near three", visible: false),
        ])
        // Unit 2 left the near zone before the page was translated.
        translator.drop(ids: [2])
        script.release()
        await job.value
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls.flatMap { $0 }, ["Hello", "Near three"])
        XCTAssertEqual(script.appliedUnits.map(\.id), [1, 3])
    }

    func testAPromotedUnitGoesAheadOfOtherNearUnits() async {
        let units = [
            PageTextUnit(id: 1, text: "Hello"),
            PageTextUnit(id: 2, text: "Near two", visible: false),
        ]
        let engine = HoldingEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await engine.waitUntilBlocked()
        // The page scrolls: two near units come in, then one of them is in the
        // viewport as well. It goes before the other near text.
        translator.receive(units: [
            PageTextUnit(id: 40, text: "Near forty", visible: false),
            PageTextUnit(id: 30, text: "Near thirty", visible: false),
        ])
        translator.receive(units: [PageTextUnit(id: 30, text: "Near thirty", visible: true)])
        engine.release()
        await waitUntil("the promoted unit") { script.appliedUnits.count == 4 }

        XCTAssertEqual(engine.calls, [
            ["Hello", "Near two"],
            ["Near thirty", "Near forty"],
        ])
    }

    func testTextSaidWhileIdleIsIgnored() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        translator.receive(units: [PageTextUnit(id: 9, text: "Not yet")])

        XCTAssertEqual(translator.state, .idle)
        XCTAssertTrue(engine.calls.isEmpty)

        // Nor does it leak into the next job: a page that was not translated
        // holds nothing for it.
        await translator.translate()
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
        XCTAssertEqual(engine.calls, [["Hello"]])
        XCTAssertEqual(script.appliedUnits.map(\.id), [1])
    }

    // MARK: - Messages

    func testRejectsMalformedMessages() {
        XCTAssertNil(PageTranslationMessage.units(from: "not a message"))
        XCTAssertNil(PageTranslationMessage.units(from: ["type": "route", "url": "https://example.com"] as [String: Any]))
        XCTAssertNil(PageTranslationMessage.units(from: ["type": "units", "units": [Any]()] as [String: Any]))

        let wrongID: [String: Any] = ["type": "units", "units": [["id": "1", "text": "Hello"]] as [[String: Any]]]
        XCTAssertNil(PageTranslationMessage.units(from: wrongID))

        let wrongText: [String: Any] = ["type": "units", "units": [["id": 1, "text": 2]] as [[String: Any]]]
        XCTAssertNil(PageTranslationMessage.units(from: wrongText))

        let tooMany: [String: Any] = [
            "type": "units",
            "units": (0..<201).map { ["id": $0, "text": "Text \($0)"] } as [[String: Any]],
        ]
        XCTAssertNil(PageTranslationMessage.units(from: tooMany))

        let tooLong = String(repeating: "a", count: PageTranslationMessage.maxTextLength + 1)
        let longText: [String: Any] = ["type": "units", "units": [["id": 1, "text": tooLong]] as [[String: Any]]]
        XCTAssertNil(PageTranslationMessage.units(from: longText))

        let valid: [String: Any] = [
            "type": "units",
            "units": [["id": 4, "text": "Hallo"], ["id": 7, "text": "Welt"]] as [[String: Any]],
        ]
        XCTAssertEqual(
            PageTranslationMessage.units(from: valid),
            [PageTextUnit(id: 4, text: "Hallo"), PageTextUnit(id: 7, text: "Welt")]
        )
        XCTAssertEqual(PageTranslationMessage.maxMessageUnits, 200)
    }

    func testReadsTheVisibleFlagAndTheDeferredCount() {
        let answer: [String: Any] = [
            "lang": "de",
            "sample": "Hallo Welt",
            "units": [
                ["id": 1, "text": "Hallo", "visible": true],
                ["id": 2, "text": "Welt", "visible": false],
                ["id": 3, "text": "Ohne Angabe"],
            ] as [[String: Any]],
            "deferred": 12,
        ]

        let snapshot = PageTranslationMessage.snapshot(from: answer)

        XCTAssertEqual(snapshot?.language, "de")
        XCTAssertEqual(snapshot?.deferred, 12)
        XCTAssertEqual(snapshot?.units.map(\.visible), [true, false, true])
        // An answer from an older script holds no deferred count.
        XCTAssertEqual(PageTranslationMessage.snapshot(from: ["units": [Any]()])?.deferred, 0)
    }

    func testReadsDropMessages() {
        let valid: [String: Any] = ["type": "drop", "ids": [4, 7]]
        XCTAssertEqual(PageTranslationMessage.drops(from: valid), [4, 7])

        XCTAssertNil(PageTranslationMessage.drops(from: ["type": "drop", "ids": [Any]()] as [String: Any]))
        XCTAssertNil(PageTranslationMessage.drops(from: ["type": "drop"] as [String: Any]))
        XCTAssertNil(PageTranslationMessage.drops(from: ["type": "units", "ids": [1]] as [String: Any]))
        XCTAssertNil(PageTranslationMessage.drops(from: ["type": "drop", "ids": ["1"]] as [String: Any]))
        XCTAssertNil(PageTranslationMessage.drops(from: ["type": "drop", "ids": [-1]] as [String: Any]))
        XCTAssertNil(PageTranslationMessage.drops(from: ["type": "drop", "ids": [1.5]] as [String: Any]))
        XCTAssertNil(PageTranslationMessage.drops(from: ["type": "drop", "ids": [1, nil]] as [String: Any]))

        let tooMany: [String: Any] = [
            "type": "drop",
            "ids": Array(0...PageTranslationMessage.maxMessageUnits),
        ]
        XCTAssertNil(PageTranslationMessage.drops(from: tooMany))
    }
}
