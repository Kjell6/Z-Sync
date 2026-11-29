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
        private(set) var fillCount = 0
        private(set) var applied: [[PageTextResult]] = []
        /// How many times a write reached the page, taken or rejected.
        private(set) var applyCalls = 0

        /// What the page does when it is asked for the rest of itself: posts
        /// far units, or nothing at all.
        var onFill: (() -> Void)?

        /// When set, `start()` waits for the test, so page text reported
        /// meanwhile can be sent in before the snapshot arrives.
        var holdsStart = false
        /// When set, every write to the page fails, the way a page that went
        /// away does.
        var failsApply = false
        /// When set, the page takes none of the results: it had already changed
        /// that text, so the script skipped every one of them.
        var rejectsWrites = false
        /// When set, the restore fails: the page keeps the translated text.
        var failsRestore = false
        /// When set, a restore answers as if the page had no active script: it
        /// returns without putting anything back, the way a probe that ran
        /// before a late start activated the script does.
        var restoreSeesInactive = false
        /// When set, `restore()` waits for the test, so a new document can
        /// commit while the old one is still being put back.
        var holdsRestore = false
        /// Teardown sets it: a restore that reaches the page afterwards must
        /// not suspend, or the suite could never end.
        var gatesDisabled = false
        /// Called at the end of `restore()`, before it answers. Work queued here
        /// runs before the undo that waited behind it takes the page.
        var afterRestore: (() -> Void)?
        private var entered = false
        private var gate: CheckedContinuation<Void, Never>?
        /// Set once the test lets the start go: a start that reaches the page
        /// after that (or after teardown) must not suspend again.
        private var startReleased = false
        private var restoreEntered = false
        /// Each restore waiting for the test, in the order they reached the page.
        private var restoreGates: [CheckedContinuation<Void, Never>] = []

        var appliedUnits: [PageTextResult] { applied.flatMap { $0 } }

        /// `start()` is inside the page, waiting for the test.
        var started: Bool { entered }
        /// `restore()` is inside the page, waiting for the test.
        var restoring: Bool { restoreEntered }
        /// How many restores came back, whether they worked or not.
        private(set) var restoreFinished = 0

        init(
            units: [PageTextUnit],
            language: String? = "en",
            sample: String = englishSample,
            seq: Int = 0
        ) {
            snapshot = PageTextSnapshot(language: language, sample: sample, units: units, seq: seq)
        }

        func start() async throws -> PageTextSnapshot {
            startCount += 1
            entered = true
            if holdsStart && !startReleased {
                await withCheckedContinuation { gate = $0 }
            }
            return snapshot
        }

        func release() {
            startReleased = true
            gate?.resume()
            gate = nil
        }

        /// Lets a held restore finish.
        func releaseRestore() {
            guard !restoreGates.isEmpty else { return }
            restoreGates.removeFirst().resume()
        }

        /// Lets every restore still waiting finish, so teardown cannot leave
        /// one of them suspended.
        func releaseAllRestores() {
            for gate in restoreGates { gate.resume() }
            restoreGates.removeAll()
        }

        func apply(_ results: [PageTextResult]) async throws -> Int {
            applyCalls += 1
            if failsApply { throw PageTranslationScriptError.noPage }
            if rejectsWrites { return 0 }
            applied.append(results)
            return results.count
        }

        func fill() async throws {
            fillCount += 1
            onFill?()
        }

        func restore() async throws {
            restoreCount += 1
            restoreEntered = true
            defer { restoreFinished += 1 }
            // Asked before the page moves: a start still on its way has not
            // activated the script yet, so this answers "nothing to undo".
            let found = !restoreSeesInactive
            if holdsRestore && !gatesDisabled {
                await withCheckedContinuation { restoreGates.append($0) }
            }
            afterRestore?()
            guard found else { return }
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
        private(set) var calls: [[String]] = []
        private(set) var didFinish = false
        private var gate: CheckedContinuation<Void, Never>?
        private var released = false

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if !released {
                await withCheckedContinuation { gate = $0 }
            }
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
            didFinish = true
        }

        func release() {
            released = true
            gate?.resume()
            gate = nil
        }
    }

    /// Holds its first chunk before answering it, so text reported meanwhile
    /// lands behind a chunk that is already in the engine.
    @MainActor
    private final class HoldingEngine: PageTextTranslating, ReleasableFixture {
        private(set) var calls: [[String]] = []
        private(set) var blocked = false
        private var gate: CheckedContinuation<Void, Never>?
        private var released = false
        private var heldOnce = false

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if !heldOnce, !released {
                heldOnce = true
                blocked = true
                await withCheckedContinuation { gate = $0 }
            }
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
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
        private(set) var blocked = false
        private var gate: CheckedContinuation<Void, Never>?
        private var released = false

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if calls.count > 1, !released {
                blocked = true
                await withCheckedContinuation { gate = $0 }
            }
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
        }

        func release() {
            released = true
            gate?.resume()
            gate = nil
        }
    }

    /// Holds the chunk it is told to before answering it, so the test can read
    /// the page and the state while that chunk is in the engine.
    @MainActor
    private final class ChunkGateEngine: PageTextTranslating, ReleasableFixture {
        private(set) var calls: [[String]] = []
        private(set) var blocked = false
        private let holds: Int
        private var gate: CheckedContinuation<Void, Never>?
        private var released = false

        init(holds: Int) {
            self.holds = holds
        }

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if calls.count == holds, !released {
                blocked = true
                await withCheckedContinuation { gate = $0 }
            }
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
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
            if !released {
                await withCheckedContinuation { gate = $0 }
            }
            try await each((split..<texts.count).map { (index: $0, text: "T:" + texts[$0]) })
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

    /// Writes its first group, then dies, as an engine can mid-chunk.
    @MainActor
    private final class PartialThenFailingEngine: PageTextTranslating {
        private let group: Int

        init(group: Int) {
            self.group = group
        }

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            let split = min(group, texts.count)
            try await each((0..<split).map { (index: $0, text: "T:" + texts[$0]) })
            throw PageTranslationScriptError.badAnswer
        }
    }

    /// Has no answer for any text, the way a model that gives up does.
    @MainActor
    private final class EmptyEngine: PageTextTranslating {
        private(set) var calls: [[String]] = []

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            try await each(texts.indices.map { (index: $0, text: "") })
        }
    }

    /// Has nothing for the text on screen, and answers the rest, the way a
    /// model that is out of its depth on a short paragraph does.
    @MainActor
    private final class EmptyForVisibleEngine: PageTextTranslating {
        private(set) var calls: [[String]] = []

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            try await each(
                texts.indices.map {
                    (index: $0, text: texts[$0].hasPrefix("Visible") ? "" : "T:" + texts[$0])
                }
            )
        }
    }

    /// Has nothing for its first chunk and answers the rest, the way a model
    /// that is out of its depth on the top of a page does.
    @MainActor
    private final class EmptyFirstChunkEngine: PageTextTranslating {
        private(set) var calls: [[String]] = []

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            let first = calls.count == 1
            try await each(texts.indices.map { (index: $0, text: first ? "" : "T:" + texts[$0]) })
        }
    }

    /// Answers its first chunk, then writes part of the next one and dies, as
    /// an engine can mid-chunk.
    @MainActor
    private final class SecondChunkPartialThenFailingEngine: PageTextTranslating {
        private(set) var calls: [[String]] = []

        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            calls.append(texts)
            if calls.count == 1 {
                try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
                return
            }
            try await each([(index: 0, text: "T:" + texts[0])])
            throw PageTranslationScriptError.badAnswer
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

    /// Every translator a test built, and every fixture that may still hold a
    /// worker. Teardown ends the jobs first, so a released engine's late
    /// answer belongs to a page that is gone, then lets the engine go. A script
    /// gate is released too, so a worker that timed out can still finish.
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
            fixturesToRelease.append { releasable.release() }
        }
        if let fake = script as? FakeScript {
            fixturesToRelease.append {
                // No restore that reaches the page after this may suspend.
                fake.gatesDisabled = true
                fake.release()
                fake.releaseAllRestores()
            }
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
        // The promoted unit is on screen, so it is a chunk of its own.
        XCTAssertEqual(queue.next(limit: 8).map(\.id), [6])
        XCTAssertEqual(queue.next(limit: 8).map(\.id), [5])
    }

    /// A page that keeps replacing one queued unit while the lane does not
    /// drain appends a slot every time: the replaced ones must not pile up in
    /// front of the live ones, and the newest text still goes out first.
    func testQueueCompactsReplacedSlotsWhileTheLaneDoesNotDrain() {
        var queue = PageTranslationQueue()
        queue.enqueue((0..<200).map { PageTextUnit(id: $0, text: "Unit \($0)") })
        // The engine is busy with another chunk: every update only queues again.
        for round in 0..<500 {
            queue.enqueue([PageTextUnit(id: 0, text: "Unit 0 again \(round)")])
        }

        XCTAssertEqual(queue.count, 200)
        // The newest text of the replaced unit goes out where its replacement
        // put it: at the end of the lane, after the units queued before it.
        let taken = queue.next(limit: 300)
        XCTAssertEqual(taken.count, 200)
        XCTAssertEqual(taken.first?.id, 1)
        XCTAssertEqual(taken.last?.id, 0)
        XCTAssertEqual(taken.last?.text, "Unit 0 again 499")
    }

    /// The same with nothing ever taken: the dequeue's head stays at the front,
    /// so only a count of the replaced slots can keep the log bounded.
    func testQueueKeepsTheLogBoundedWithoutADrain() {
        var queue = PageTranslationQueue()
        queue.enqueue((0..<200).map { PageTextUnit(id: $0, text: "Unit \($0)") })
        for round in 0..<5000 {
            queue.enqueue([PageTextUnit(id: 0, text: "Unit 0 again \(round)")])
        }

        XCTAssertEqual(queue.count, 200)
        // Every replacement left a slot behind: only the live ones may remain.
        XCTAssertLessThanOrEqual(queue.slotCount, 500)
        // The order the log keeps is still the live one: the newest text of the
        // replaced unit goes out after the units queued before it.
        let taken = queue.next(limit: 300)
        XCTAssertEqual(taken.count, 200)
        XCTAssertEqual(taken.first?.id, 1)
        XCTAssertEqual(taken.last?.id, 0)
        XCTAssertEqual(taken.last?.text, "Unit 0 again 4999")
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

    /// A drop built before the snapshot read the page must not take the newer
    /// text out of the queue; a later drop still does.
    func testQueueIgnoresADropBuiltBeforeTheUnitWasPosted() {
        var queue = PageTranslationQueue()
        queue.enqueue([PageTextUnit(id: 1, text: "newer", lane: .visible, seq: 10)])

        queue.drop(ids: [1], seq: 5)
        XCTAssertTrue(queue.contains(1))

        queue.drop(ids: [1], seq: 11)
        XCTAssertFalse(queue.contains(1))

        // A drop without a seq keeps the older rule.
        queue.enqueue([PageTextUnit(id: 2, text: "old", lane: .near)])
        queue.drop(ids: [2])
        XCTAssertFalse(queue.contains(2))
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
            let batch = queue.next(limit: PageTranslator.nearChunk)
            // A queue that says it has units but hands out none would leave
            // this loop spinning and the ID assertion unreached.
            guard !batch.isEmpty else {
                XCTFail("A dequeue made no progress with \(queue.count) units left")
                return
            }
            drained += batch.map(\.id)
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

    /// A unit posted again is taken out of the lane the index says it is in, so
    /// a replacement never disturbs the other lanes and the queue keeps the
    /// order the units were queued in.
    func testQueueReplacementFollowsTheUnitAcrossLanes() {
        var queue = PageTranslationQueue()
        queue.enqueue((0..<6).map { PageTextUnit(id: $0, text: "Text \($0)", lane: .near) })

        queue.enqueue([PageTextUnit(id: 2, text: "Two far", lane: .far)])
        queue.enqueue([PageTextUnit(id: 5, text: "Five visible", lane: .visible)])
        queue.drop(ids: [5])

        XCTAssertEqual(queue.count, 5)
        XCTAssertFalse(queue.contains(5))
        // The replaced unit is at the end of its new lane; the near lane keeps
        // its own order around the hole the move left.
        XCTAssertEqual(queue.next(limit: 8).map(\.id), [0, 1, 3, 4])
        XCTAssertEqual(queue.next(limit: 8), [PageTextUnit(id: 2, text: "Two far", lane: .far)])
        XCTAssertTrue(queue.isEmpty)
    }

    func testQueueTakesFarUnitsAfterNearOnes() {
        var queue = PageTranslationQueue()
        queue.enqueue([
            PageTextUnit(id: 1, text: "Far one", lane: .far),
            PageTextUnit(id: 2, text: "Visible two", lane: .visible),
            PageTextUnit(id: 3, text: "Near three", lane: .near),
            PageTextUnit(id: 4, text: "Far four", lane: .far),
        ])

        // A chunk comes from one lane only: the visible unit, then the near
        // one, then the rest of the page.
        XCTAssertEqual(queue.next(limit: 2).map(\.id), [2])
        XCTAssertTrue(queue.hasNear)
        XCTAssertTrue(queue.hasFar)
        XCTAssertEqual(queue.next(limit: 8).map(\.id), [3])
        XCTAssertEqual(queue.next(limit: 8).map(\.id), [1, 4])
        XCTAssertTrue(queue.isEmpty)
    }

    /// The script re-posts a unit when it moves, instead of dropping it: the
    /// id keeps its newest text and changes lane.
    func testQueueMovesAUnitBetweenLanes() {
        var queue = PageTranslationQueue()
        queue.enqueue([
            PageTextUnit(id: 1, text: "Far one", lane: .far),
            PageTextUnit(id: 2, text: "Far two", lane: .far),
            PageTextUnit(id: 3, text: "Near three", lane: .near),
        ])
        // One comes near, another leaves the near zone.
        queue.enqueue([PageTextUnit(id: 2, text: "Far two", lane: .near)])
        queue.enqueue([PageTextUnit(id: 3, text: "Near three", lane: .far)])

        XCTAssertEqual(queue.count, 3)
        // Lane priority per chunk: the near unit alone, then the far ones.
        XCTAssertEqual(queue.next(limit: 8), [
            PageTextUnit(id: 2, text: "Far two", lane: .near),
        ])
        XCTAssertEqual(queue.next(limit: 8), [
            PageTextUnit(id: 1, text: "Far one", lane: .far),
            PageTextUnit(id: 3, text: "Near three", lane: .far),
        ])
    }

    /// The cap is the whole queue's: the last place goes to the near unit, and
    /// a far unit is the first to be left out.
    func testQueueCapsAtThePageLimitDroppingFarUnitsFirst() {
        let limit = PageTranslationMessage.maxSnapshotUnits
        var queue = PageTranslationQueue()
        queue.enqueue((0..<(limit - 1)).map { PageTextUnit(id: $0, text: "Text \($0)", lane: .near) })

        queue.enqueue([
            PageTextUnit(id: limit, text: "Far", lane: .far),
            PageTextUnit(id: limit + 1, text: "Near", lane: .near),
        ])

        XCTAssertEqual(queue.count, limit)
        XCTAssertFalse(queue.contains(limit))
        XCTAssertTrue(queue.contains(limit + 1))
    }

    // MARK: - Batching

    /// The page's own order decides, not when a message reached the app: text
    /// posted before the snapshot's read (a lower seq) is replaced by it, text
    /// posted after the read (a higher seq) survives.
    func testSnapshotMergeUsesThePageSeqNotTheOrderMessagesArrivedIn() {
        var queue = PageTranslationQueue()
        queue.enqueue([
            PageTextUnit(id: 1, text: "Old", seq: 1),
            PageTextUnit(id: 2, text: "Newer", seq: 3),
        ])

        // The read began at seq 2: the answer is newer than the seq 1 post and
        // older than the seq 3 one.
        queue.mergeSnapshot(
            [
                PageTextUnit(id: 1, text: "New", seq: 2),
                PageTextUnit(id: 2, text: "New two", seq: 2),
            ],
            seq: 2
        )

        let taken = queue.next(limit: 8)
        XCTAssertEqual(taken.count, 2)
        XCTAssertEqual(taken.first { $0.id == 1 }?.text, "New")
        XCTAssertEqual(taken.first { $0.id == 2 }?.text, "Newer")
    }

    /// A fresh read that no longer reports a queued unit moved it out of range
    /// (or the page dropped it): it must not run as visible ahead of the text
    /// the read still sees. Text posted after the read keeps its place.
    func testSnapshotDropsQueuedTextTheFreshReadMovedOutOfRange() {
        var queue = PageTranslationQueue()
        queue.enqueue([
            PageTextUnit(id: 1, text: "Visible", lane: .visible, seq: 1),
            PageTextUnit(id: 2, text: "Near", lane: .near, seq: 1),
            PageTextUnit(id: 3, text: "Posted later", lane: .near, seq: 6),
        ])

        // The read began at seq 5 and saw only unit 2 near.
        queue.mergeSnapshot([
            PageTextUnit(id: 2, text: "Near", lane: .near, seq: 5),
        ], seq: 5)

        XCTAssertFalse(queue.contains(1))
        XCTAssertTrue(queue.contains(3))
        XCTAssertEqual(queue.next(limit: 8).map(\.id).sorted(), [2, 3])
    }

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
        await waitUntil("the second chunk to start") { engine.blocked }

        // The visible text is written while the second, near chunk is still in
        // the engine: the spinner stops, the work does not.
        XCTAssertEqual(translator.state, .translated)
        XCTAssertEqual(script.appliedUnits.count, 3)
        XCTAssertEqual(engine.calls.count, 2)

        engine.release()
        await waitUntil("the near text too") { script.appliedUnits.count == 43 }
    }

    // MARK: - The rest of the page

    /// Once the page around the viewport is done, the worker asks for the rest
    /// of it: once, and after everything near.
    func testTheRestOfThePageIsAskedForOnceAndComesLast() async {
        let visible = (0..<2).map { PageTextUnit(id: $0, text: "Visible \($0)", lane: .visible) }
        let near = (100..<102).map { PageTextUnit(id: $0, text: "Near \($0)", lane: .near) }
        let far = (200..<202).map { PageTextUnit(id: $0, text: "Far \($0)", lane: .far) }
        let engine = FakeEngine()
        let script = FakeScript(units: visible + near)
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )
        script.onFill = { [weak translator] in translator?.receive(units: far) }

        await translator.translate()
        await waitUntil("the rest of the page") {
            script.appliedUnits.count == 6 && translator.state == .translated
        }

        XCTAssertEqual(script.fillCount, 1)
        XCTAssertEqual(engine.calls.flatMap { $0 }, (visible + near + far).map(\.text))
        XCTAssertEqual(translator.state, .translated)
    }

    /// A far unit that comes near while far text waits behind it goes first:
    /// the reader is looking at it now.
    func testAFarUnitPostedAgainAsNearGoesBeforeFarTextBehindIt() async {
        let visible = (0..<8).map { PageTextUnit(id: $0, text: "Visible \($0)") }
        let engine = ChunkGateEngine(holds: 1)
        let (translator, script) = makeTranslator(units: visible, engine: engine)

        await translator.translate()
        await waitUntil("the first chunk to start") { engine.blocked }
        translator.receive(units: [
            PageTextUnit(id: 200, text: "Far 200", lane: .far),
            PageTextUnit(id: 201, text: "Far 201", lane: .far),
            PageTextUnit(id: 202, text: "Far 202", lane: .far),
        ])
        // The page scrolls to the last of them.
        translator.receive(units: [PageTextUnit(id: 202, text: "Far 202", lane: .near)])
        engine.release()
        await waitUntil("the rest of the page") { script.appliedUnits.count == 11 }

        // The promoted unit gets a chunk of its own, ahead of the far text.
        XCTAssertEqual(engine.calls, [visible.map(\.text), ["Far 202"], ["Far 200", "Far 201"]])
    }

    /// The spinner follows the visible work alone: the rest of the page is
    /// translated while the reader reads, and a page already translated stays
    /// translated through it.
    func testFarWorkKeepsThePageTranslated() async {
        let visible = [PageTextUnit(id: 1, text: "Hello")]
        let far = (200..<202).map { PageTextUnit(id: $0, text: "Far \($0)", lane: .far) }
        let engine = ChunkGateEngine(holds: 2)
        let script = FakeScript(units: visible)
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )
        script.onFill = { [weak translator] in translator?.receive(units: far) }

        await translator.translate()
        await waitUntil("the far chunk to start") { engine.blocked }

        // The visible text is on the page and the far chunk is in the engine.
        XCTAssertEqual(translator.state, .translated)
        XCTAssertEqual(script.appliedUnits.count, 1)
        XCTAssertEqual(script.fillCount, 1)

        engine.release()
        await waitUntil("the rest of the page") { script.appliedUnits.count == 3 }

        XCTAssertEqual(translator.state, .translated)
        // Asked for once, not again when the far lane ran out.
        XCTAssertEqual(script.fillCount, 1)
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
        await waitUntil("the first group to be written") { engine.streamedFirstGroup }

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
            translator.state == .translated && engine.calls.count == 4
        }

        XCTAssertEqual(engine.calls.map(\.count), [8, 8, 2, 3])
        XCTAssertEqual(script.appliedUnits.count, 13)
        XCTAssertEqual(script.appliedUnits.map(\.id), Array(0..<8) + [16, 17, 100, 101, 102])
        // The failed chunk's own text never reached the page.
        XCTAssertTrue(script.appliedUnits.allSatisfy { $0.id < 8 || $0.id > 15 })
        XCTAssertEqual(script.restoreCount, 0)
    }

    /// A chunk can write a group and then fail: the undo has to be able to
    /// take that text back, even when the restore itself does not answer.
    func testAFailedRollbackAfterAPartialWriteKeepsShowOriginal() async {
        let units = (0..<6).map { PageTextUnit(id: $0, text: "Phrase \($0)") }
        let engine = PartialThenFailingEngine(group: 3)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.failsRestore = true

        await translator.translate()
        await waitUntil("the job to fail") {
            translator.state == .translated && script.restoreCount == 1
        }

        // Three units are on the page and the undo did not reach them: the row
        // keeps offering it instead of saying the page failed.
        XCTAssertEqual(script.appliedUnits.count, 3)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: translator.state), .showOriginal)

        // The reader tries again, and this time the page gives its text back.
        script.failsRestore = false
        await translator.showOriginal()
        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.restoreCount, 2)
    }

    /// The same failure with a working undo: the page is its own text again, so
    /// the failure stands as it always did.
    func testAFailedRollbackAfterAPartialWriteStillFailsWhenTheOriginalComesBack() async {
        let units = (0..<6).map { PageTextUnit(id: $0, text: "Phrase \($0)") }
        let engine = PartialThenFailingEngine(group: 3)
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await waitUntil("the job to fail") {
            if case .failed = translator.state { return true }
            return false
        }

        XCTAssertEqual(script.appliedUnits.count, 3)
        XCTAssertEqual(script.restoreCount, 1)
        XCTAssertEqual(translator.state, .failed(.engine))
    }

    /// An engine that answers nothing wrote nothing: the page is still its own
    /// text, so the job does not call itself translated.
    func testAnEmptyEngineAnswerDoesNotReportATranslation() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = EmptyEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        await translator.translate()
        await waitUntil("the job to fail") {
            if case .failed = translator.state { return true }
            return false
        }

        XCTAssertEqual(engine.calls, [["Hello"]])
        XCTAssertTrue(script.appliedUnits.isEmpty)
        XCTAssertEqual(translator.state, .failed(.engine))
        XCTAssertEqual(failures, [.engine])
        XCTAssertEqual(script.restoreCount, 1)
    }

    /// The page changed its only visible text while the answer was on the way,
    /// so the script skipped the write. That is a page the engine answered, not
    /// an engine that answered nothing: the visible phase still ends, and the
    /// text the page re-emits is translated when it comes, without the spinner
    /// coming back.
    func testARejectedVisibleWriteStillEndsTheVisiblePhase() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.rejectsWrites = true
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        await translator.translate()
        await waitUntil("the page to reject the write") { script.applyCalls == 1 }
        await waitUntil("the visible phase to end") { translator.state == .translated }

        XCTAssertTrue(failures.isEmpty)
        XCTAssertEqual(script.restoreCount, 0)
        XCTAssertTrue(script.appliedUnits.isEmpty)

        // The page reports the text it changed to: it goes through the visible
        // lane and is written, and the page stays translated throughout.
        script.rejectsWrites = false
        translator.receive(units: [PageTextUnit(id: 1, text: "Hello there")])
        await waitUntil("the new text to be written") { script.appliedUnits.count == 1 }

        XCTAssertEqual(script.appliedUnits.last?.text, "T:Hello there")
        XCTAssertEqual(translator.state, .translated)
        XCTAssertTrue(failures.isEmpty)
    }

    /// The engine answered the text on screen and a later chunk wrote a group
    /// before it threw: the group stays, the job does not roll the page back,
    /// and Show original is still on offer.
    func testALaterChunkThatThrowsKeepsTheUndoOnOffer() async {
        let visible = (0..<2).map { PageTextUnit(id: $0, text: "Visible \($0)") }
        let near = (100..<102).map { PageTextUnit(id: $0, text: "Near \($0)", visible: false) }
        let engine = SecondChunkPartialThenFailingEngine()
        let (translator, script) = makeTranslator(units: visible + near, engine: engine)
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        await translator.translate()
        await waitUntil("the failing chunk to write what it could") {
            script.appliedUnits.count == 3 && script.fillCount == 1
        }

        // What the failing chunk wrote stays on the page, and the job never
        // called the page untranslated because of it.
        XCTAssertTrue(failures.isEmpty)
        XCTAssertEqual(script.restoreCount, 0)
        XCTAssertEqual(script.appliedUnits.map(\.id), visible.map(\.id) + [100])
        XCTAssertEqual(translator.state, .translated)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: translator.state), .showOriginal)
    }

    /// The engine answered nothing for the first visible chunk and the second
    /// one's write threw: no visible text reached the page, so the answer that
    /// never landed must not end the visible phase as translated.
    func testAVisibleWriteThatThrowsDoesNotAnswerThePage() async {
        let units = (0..<10).map { PageTextUnit(id: $0, text: "Phrase \($0)") }
        let engine = EmptyFirstChunkEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.failsApply = true
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        await translator.translate()
        await waitUntil("the job to fail") { translator.state == .failed(.engine) }

        // The engine really answered the visible text; the page never took it.
        XCTAssertEqual(engine.calls.map(\.count), [8, 2])
        XCTAssertTrue(script.appliedUnits.isEmpty)
        XCTAssertEqual(failures, [.engine])
        XCTAssertEqual(script.restoreCount, 1)
    }

    /// The engine had nothing for the text on screen while the text near it
    /// would have answered: a near answer must not stand in for the page the
    /// reader is looking at.
    func testTheEngineHavingNothingForTheVisibleTextFailsTheJob() async {
        let visible = (0..<2).map { PageTextUnit(id: $0, text: "Visible \($0)") }
        let near = (100..<103).map { PageTextUnit(id: $0, text: "Near \($0)", visible: false) }
        let engine = EmptyForVisibleEngine()
        let (translator, script) = makeTranslator(units: visible + near, engine: engine)
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        await translator.translate()
        await waitUntil("the job to fail") { translator.state == .failed(.engine) }

        XCTAssertTrue(failures == [.engine])
        XCTAssertTrue(script.appliedUnits.isEmpty)
        XCTAssertEqual(script.restoreCount, 1)
    }

    /// A page whose only text is below the viewport has nothing on screen to
    /// report translated: an empty answer for that text is still no
    /// translation, so the row offers a retry instead of Show original.
    func testAnEmptyAnswerForTheOnlyNearTextFailsTheJob() async {
        let near = [PageTextUnit(id: 1, text: "Near", visible: false)]
        let engine = EmptyEngine()
        let (translator, script) = makeTranslator(units: near, engine: engine)
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        await translator.translate()
        await waitUntil("the job to fail") { translator.state == .failed(.engine) }

        // The engine really had the page's only text, and had nothing for it.
        XCTAssertEqual(engine.calls, [["Near"]])
        XCTAssertTrue(failures == [.engine])
        XCTAssertTrue(script.appliedUnits.isEmpty)
        XCTAssertEqual(script.restoreCount, 1)
    }

    func testAnEmptyEngineAnswerStaysQuietForAutomaticTranslation() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = EmptyEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        var failures = 0
        translator.onFailure = { _, _ in failures += 1 }

        await translator.autoTranslate()
        await waitUntil("the job to end") { translator.state == .idle && script.restoreCount == 1 }

        XCTAssertTrue(script.appliedUnits.isEmpty)
        XCTAssertEqual(failures, 0)
    }

    /// Nothing to translate at first is not a failure: the worker stays for the
    /// text the page may still report.
    func testAPageWithNoTextAtAllTranslatesWhatArrivesLater() async {
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: [], engine: engine)

        await translator.translate()
        await waitUntil("the empty page") { translator.state == .translated }
        XCTAssertTrue(engine.calls.isEmpty)

        translator.receive(units: [PageTextUnit(id: 2, text: "Added later")])
        await waitUntil("the text added later") { script.appliedUnits.count == 1 }

        XCTAssertEqual(engine.calls, [["Added later"]])
        XCTAssertEqual(translator.state, .translated)
    }

    // MARK: - Jobs

    func testShowOriginalMidJobDropsLateResults() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = GatedEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        await waitUntil("the engine to start") { engine.calls.count == 1 }
        await translator.showOriginal()
        engine.release()
        await waitUntil("the engine to finish") { engine.didFinish }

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

        var jobReturned = false
        Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }
        await translator.showOriginal()
        XCTAssertEqual(script.restoreCount, 1)

        script.release()
        guard await waitUntil("the job to return", until: { jobReturned }) else { return }

        // The stale start did not leave the script active: a second restore.
        XCTAssertEqual(script.restoreCount, 2)
        XCTAssertEqual(translator.state, .idle)
        XCTAssertTrue(engine.calls.isEmpty)
        XCTAssertTrue(script.applied.isEmpty)
    }

    /// Show original while the script is still being injected and the undo is
    /// still on the page: the late start must not queue a second restore over
    /// it. It waits for that undo to answer, then undoes itself.
    func testShowOriginalWhileTheScriptStartsKeepsTheUndoDeciding() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        script.holdsStart = true
        script.holdsRestore = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        var jobReturned = false
        var undoReturned = false
        let job = Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }

        let undo = Task {
            await translator.showOriginal()
            undoReturned = true
        }
        await waitUntil("the undo to reach the page") { script.restoring }

        // The start lands while the explicit undo still owns the page.
        var staleStartWaiting = false
        translator.staleStartWaiting = { staleStartWaiting = true }
        script.release()
        guard await waitUntil("the stale start to reach its cleanup", until: {
            staleStartWaiting
        }) else { return }
        XCTAssertEqual(script.restoreCount, 1)

        // The undo answers and hands the page over, and the late start undoes
        // what it activated. Nothing asked for another undo of its own.
        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("both calls to return", until: {
            jobReturned && undoReturned
        }) else { return }

        XCTAssertEqual(script.restoreCount, 2)
        XCTAssertEqual(script.restoreFinished, 2)
        XCTAssertEqual(translator.state, .idle)
        XCTAssertTrue(engine.calls.isEmpty)
        XCTAssertTrue(script.applied.isEmpty)
    }

    /// The undo that ran while the start was on its way asked the page before
    /// the start activated the script, so it found nothing to put back. The
    /// late start has to undo itself once that undo has answered, instead of
    /// trusting the answer it gave.
    func testALateStartUndoesItselfAfterAnUndoThatSawNoScript() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        script.holdsStart = true
        script.holdsRestore = true
        script.restoreSeesInactive = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        var jobReturned = false
        var undoReturned = false
        let job = Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }

        let undo = Task {
            await translator.showOriginal()
            undoReturned = true
        }
        await waitUntil("the undo to reach the page") { script.restoring }

        // The start activates the script while that undo is still on its way.
        // The undo's answer was already decided: it saw no script.
        script.restoreSeesInactive = true
        var staleStartWaiting = false
        translator.staleStartWaiting = { staleStartWaiting = true }
        script.release()
        guard await waitUntil("the stale start to reach its cleanup", until: {
            staleStartWaiting
        }) else { return }
        // Nothing else restored over the undo that is still on the page.
        XCTAssertEqual(script.restoreCount, 1)

        script.holdsRestore = false
        script.restoreSeesInactive = false
        script.releaseRestore()
        guard await waitUntil("the late start to undo itself", until: {
            script.restoreCount == 2
        }) else { return }
        guard await waitUntil("both calls to return", until: {
            jobReturned && undoReturned
        }) else { return }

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

    /// A restore still on the page owns the document: a tap on Translate while
    /// the failed job's undo runs waits for it instead of being lost, and runs
    /// once the page is free.
    func testTranslateWhileTheFailedUndoIsOnThePageWaitsForIt() async {
        let units = (0..<6).map { PageTextUnit(id: $0, text: "Phrase \($0)") }
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        await translator.translate()
        await waitUntil("the job to fail") {
            if case .failed = translator.state { return true }
            return false
        }
        await waitUntil("the restore to reach the page") { script.restoring }
        XCTAssertEqual(failures, [.engine])

        // The undo of the failed job is still moving the page: a job started
        // now would share the document with it, so the tap waits for it.
        await translator.translate()
        XCTAssertEqual(script.startCount, 1)
        if case .failed = translator.state {} else {
            XCTFail("A tap started a job while the undo was on the page")
        }

        script.releaseRestore()
        script.holdsRestore = false
        guard await waitUntil("the tap's job to start", until: {
            script.startCount == 2
        }) else { return }

        // The request was not dropped: the page is translated after the undo.
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 6 && translator.state == .translated
        }
        XCTAssertEqual(failures, [.engine])
    }

    /// Two undo calls run one after the other: the newer restore finishing
    /// first must not free the page while the older one still moves it.
    func testASecondUndoWaitsForTheFirstOneOnThePage() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }

        script.holdsRestore = true
        var firstReturned = false
        var secondReturned = false
        let first = Task {
            await translator.showOriginal()
            firstReturned = true
        }
        await waitUntil("the first restore to reach the page") { script.restoring }

        var secondQueued = false
        translator.restoreQueued = { secondQueued = true }
        let second = Task {
            await translator.showOriginal()
            secondReturned = true
        }
        // The second undo reaches the coordinator's wait point while the first
        // restore is still held: no sleep is needed to know it got there.
        guard await waitUntil("the second undo to queue", until: { secondQueued }) else { return }
        XCTAssertEqual(script.restoreCount, 1)

        // The undo on the page owns the document: the tap waits for it.
        await translator.translate()
        XCTAssertEqual(script.startCount, 1)

        // The first answers and the second takes the page, still holding it.
        script.releaseRestore()
        guard await waitUntil("the second restore to reach the page", until: {
            script.restoreCount == 2
        }) else { return }
        await translator.translate()
        XCTAssertEqual(script.startCount, 1)

        script.releaseRestore()
        guard await waitUntil("both undos to return", until: {
            firstReturned && secondReturned
        }) else { return }

        XCTAssertEqual(script.restoreCount, 2)
        // The tap was not dropped: it runs once the last undo has answered,
        // and the text is written again after the undo took it back.
        guard await waitUntil("the tap's job to start", until: {
            script.startCount == 2
        }) else { return }
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }
    }

    /// The undo on the page hands the document over to the one that waited
    /// behind it: a tap that lands between the two waits for the page instead
    /// of starting a job, even though the failure it finds on show is a state
    /// that allows one, and runs once both undos have answered.
    func testTranslateBetweenTwoQueuedUndosWaitsForThePage() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true
        var failures: [PageTranslationFailure] = []
        translator.onFailure = { failure, _ in failures.append(failure) }

        var jobReturned = false
        let job = Task {
            await translator.translate()
            jobReturned = true
        }
        await waitUntil("the job to fail") {
            if case .failed = translator.state { return true }
            return false
        }
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        XCTAssertEqual(failures, [.engine])

        // A site rule shows the original while that undo is on the page: the
        // undo it asks for queues behind the one there.
        var showOriginalReturned = false
        let showOriginal = Task {
            await translator.showOriginal()
            showOriginalReturned = true
        }
        try? await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(script.restoreCount, 1)

        // Hold the handoff: the first undo has answered and the queued one has
        // not taken the page yet, which is the only moment the queued undo owns
        // the document without being on it.
        var gapReached = false
        var gapGate: CheckedContinuation<Void, Never>?
        translator.restoreGap = {
            gapReached = true
            await withCheckedContinuation { gapGate = $0 }
        }
        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the handoff gap", until: { gapReached }) else { return }

        // The tap lands in the gap. The queued undo owns the document even
        // though it is not on the page, so the job waits for it.
        await translator.translate()
        XCTAssertEqual(script.startCount, 1)
        XCTAssertEqual(script.restoreCount, 1)
        if case .failed = translator.state {} else {
            XCTFail("A tap started a job while an undo was still queued for the page")
        }

        gapGate?.resume()
        guard await waitUntil("the queued undo to return", until: {
            showOriginalReturned
        }) else { return }
        guard await waitUntil("the failed job to return", until: { jobReturned }) else { return }

        XCTAssertEqual(script.restoreCount, 2)
        // The tap was not dropped: it runs once the page is free.
        guard await waitUntil("the tap's job to start", until: {
            script.startCount == 2
        }) else { return }
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
    }

    /// An automatic translation that arrives while an undo still owns the page
    /// is not lost: the browser will not ask again for this document, so it runs
    /// once the last undo has answered.
    func testAnAutomaticTranslationWaitsForTheUndoOfTheLastJob() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }

        // A new document arrives while the undo is still on the old one, and
        // the browser asks for it at once.
        translator.reset()
        await translator.autoTranslate()
        XCTAssertEqual(script.startCount, 1)

        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the automatic translation to start", until: {
            script.startCount == 2
        }) else { return }
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
    }

    /// An automatic translation asked for by one document must not run on the
    /// next: the reader may have landed on a site whose rule is to leave it
    /// alone, and the browser will not ask again for the document it replaced.
    func testADeferredTranslationDoesNotRunOnTheNextDocument() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        XCTAssertEqual(script.startCount, 1)

        // Document B asks for a translation while the undo still owns the page.
        await translator.autoTranslate()
        XCTAssertEqual(script.startCount, 1)

        // Document C loads before that undo answers. The replay still runs and
        // looks at the request: its signal says the decision is in.
        var replayDone = false
        translator.deferredReplayDone = { replayDone = true }
        translator.reset()
        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the deferred request to be decided", until: {
            replayDone
        }) else { return }

        XCTAssertEqual(script.startCount, 1)
        XCTAssertEqual(translator.state, .idle)
    }

    /// The same window one step later: the undo has answered and the retry is
    /// scheduled, and the next document loads before the retry looks at the
    /// page. It must not translate the document it was not asked for.
    func testADeferredTranslationDoesNotStartOnceTheRetryIsScheduled() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        await translator.autoTranslate()
        XCTAssertEqual(script.startCount, 1)

        // The undo answers and schedules the retry. Before the retry looks at
        // the page, the next document loads.
        var replayReached = false
        var replayDone = false
        translator.deferredReplay = { [weak translator] in
            replayReached = true
            translator?.reset()
        }
        translator.deferredReplayDone = { replayDone = true }
        script.holdsRestore = false
        script.releaseRestore()
        // The signal fires before the replay decides: wait for its decision.
        guard await waitUntil("the deferred retry to be decided", until: {
            replayReached && replayDone
        }) else { return }

        XCTAssertEqual(script.startCount, 1)
        XCTAssertEqual(translator.state, .idle)
    }

    /// A tap that comes while an undo owns the page is not lost either: it
    /// waits like an automatic request and translates once the page is free.
    func testATapWhileTheUndoOwnsThePageRunsAfterIt() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        XCTAssertEqual(script.startCount, 1)

        await translator.translate()
        XCTAssertEqual(script.startCount, 1)

        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the tap's job to start", until: {
            script.startCount == 2
        }) else { return }
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
    }

    /// A deferred automatic request must not translate a site the reader just
    /// marked "Never translate": the rule is cleared with the request.
    func testANeverRuleDropsADeferredAutomaticTranslation() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        await translator.autoTranslate()
        XCTAssertEqual(script.startCount, 1)

        // The reader picks "Never translate" while the undo is still pending.
        translator.forgetDeferredAutoTranslation()
        var replayDone = false
        translator.deferredReplayDone = { replayDone = true }
        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the deferred request to be decided", until: {
            replayDone
        }) else { return }

        // The request is gone: the site the reader said no to stays as it is.
        XCTAssertEqual(script.startCount, 1)
        XCTAssertEqual(translator.state, .failed(.engine))
    }

    /// "Always translate" can queue a request behind an undo, and the reader's
    /// newer "Never translate" takes that request with it.
    func testANeverRuleDropsADeferredRuleTranslation() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        XCTAssertEqual(script.startCount, 1)

        // The site's rule asks for the page while the undo still owns it.
        await translator.translateFromRule()
        XCTAssertEqual(script.startCount, 1)

        // The reader picks "Never translate" before that undo answers.
        translator.forgetDeferredAutoTranslation()
        var replayDone = false
        translator.deferredReplayDone = { replayDone = true }
        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the deferred request to be decided", until: {
            replayDone
        }) else { return }

        // The rule's own request is gone: the site the reader said no to stays
        // as it is.
        XCTAssertEqual(script.startCount, 1)
        XCTAssertEqual(translator.state, .failed(.engine))
    }

    /// A tap of the reader's own is not cancelled by the site rule they pick
    /// afterwards: it waits for the undo and then runs.
    func testANeverRuleKeepsTheReadersOwnDeferredTap() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        XCTAssertEqual(script.startCount, 1)

        await translator.translate()
        XCTAssertEqual(script.startCount, 1)
        translator.forgetDeferredAutoTranslation()

        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the tap's job to start", until: {
            script.startCount == 2
        }) else { return }
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
    }

    /// A tap that came before the site's own "Always translate" is still the
    /// reader's: a later "Never translate" takes the rule's request, not the
    /// tap that was already waiting.
    func testANeverRuleKeepsATapThatCameBeforeAlways() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        XCTAssertEqual(script.startCount, 1)

        // The reader taps while the rollback still owns the page, then picks
        // "Always translate", then "Never translate" before the undo answers.
        await translator.translate()
        await translator.translateFromRule()
        XCTAssertEqual(script.startCount, 1)
        translator.forgetDeferredAutoTranslation()

        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the tap's job to start", until: {
            script.startCount == 2
        }) else { return }
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
    }

    /// A deferred automatic request is re-read against the reader's rules when
    /// it replays: a site the rules stopped allowing is not translated.
    func testADeferredAutomaticTranslationIsRecheckedAgainstTheRules() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true
        var allowed = true
        translator.deferredAutoStillApplies = { allowed }

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        await translator.autoTranslate()
        XCTAssertEqual(script.startCount, 1)

        // Another tab changes the site's rule while the undo is pending.
        allowed = false
        var replayDone = false
        translator.deferredReplayDone = { replayDone = true }
        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the deferred request to be decided", until: {
            replayDone
        }) else { return }

        // The replay re-read the rules: the request did not start a job.
        XCTAssertEqual(script.startCount, 1)
        XCTAssertEqual(translator.state, .failed(.engine))
    }

    /// The control for the test above: while the rules still allow the page,
    /// the deferred automatic request runs.
    func testADeferredAutomaticTranslationRunsWhileTheRulesAllowIt() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FlakyEngine(failsAt: 1)
        let (translator, script) = makeTranslator(units: units, engine: engine)
        script.holdsRestore = true
        translator.deferredAutoStillApplies = { true }

        await translator.translate()
        await waitUntil("the failure's undo to reach the page") {
            script.restoreCount == 1 && script.restoring
        }
        await translator.autoTranslate()
        XCTAssertEqual(script.startCount, 1)

        script.holdsRestore = false
        script.releaseRestore()
        guard await waitUntil("the deferred request to start", until: {
            script.startCount == 2
        }) else { return }
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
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
        var undoReturned = false
        let restoring = Task {
            await translator.showOriginal()
            undoReturned = true
        }
        guard await waitUntil("the restore to reach the page", until: {
            script.restoring
        }) else { return }

        translator.reset()
        XCTAssertEqual(translator.state, .idle)

        script.releaseRestore()
        guard await waitUntil("the undo to finish", until: { undoReturned }) else { return }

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
        var undoReturned = false
        let restoring = Task {
            await translator.showOriginal()
            undoReturned = true
        }
        guard await waitUntil("the restore to reach the page", until: {
            script.restoring
        }) else { return }

        translator.reset()
        XCTAssertEqual(translator.state, .idle)

        script.releaseRestore()
        guard await waitUntil("the undo to finish", until: { undoReturned }) else { return }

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
        // Nor is the rest of a page that is not translated asked for.
        XCTAssertEqual(script.fillCount, 0)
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

    /// The region decides the script before it is dropped: "zh-TW" is read as
    /// Traditional Chinese, the way CLDR maps it, not as a bare "zh".
    func testAChineseRegionResolvesItsScript() {
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh-TW").languageCode, "zh-Hant")
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh-HK").languageCode, "zh-Hant")
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh-MO").languageCode, "zh-Hant")
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh-CN").languageCode, "zh-Hans")
        XCTAssertEqual(PageTranslationTarget(languageCode: "zh-SG").languageCode, "zh-Hans")

        // A declared Traditional page is not taken for the Simplified target.
        let declared = PageLanguage.detect(sample: "", declared: "zh-TW")
        XCTAssertEqual(declared?.script, "Hant")
        XCTAssertFalse(PageLanguage.isSame(declared!, as: PageTranslationTarget(languageCode: "zh-Hans")))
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
        XCTAssertEqual(PageLanguage.scriptCode(of: "zh-Hans-TW"), "Hans")
        // "latn" here belongs to the u-nu extension, not to the page.
        XCTAssertNil(PageLanguage.scriptCode(of: "zh-TW-u-nu-latn"))
        XCTAssertNil(PageLanguage.scriptCode(of: "zh"))
        XCTAssertNil(PageLanguage.scriptCode(of: "de"))
        XCTAssertNil(PageLanguage.scriptCode(of: ""))
    }

    /// The extension's numbering system is not the script: Traditional
    /// Chinese keeps its region fallback.
    func testANumberingExtensionDoesNotChangeTheScript() {
        XCTAssertEqual(PageLanguage.translationTarget(of: "zh-TW-u-nu-latn"), "zh-Hant")
        XCTAssertEqual(PageLanguage.translationTarget(of: "zh-Hans-TW"), "zh-Hans")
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

        var jobReturned = false
        Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }
        XCTAssertEqual(translator.state, .preparing)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: translator.state), .showOriginal)

        await translator.showOriginal()
        script.release()
        guard await waitUntil("the job to return", until: { jobReturned }) else { return }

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

    /// A page that was still loading when the reader showed the original must
    /// not translate again when its load finishes and asks for it.
    func testShowOriginalBeforeTheLoadFinishesKeepsAutomaticTranslationOff() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }
        await translator.showOriginal()
        XCTAssertEqual(translator.state, .idle)

        // The load finishes now and asks for the same document.
        await translator.autoTranslate()

        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.startCount, 1)
        XCTAssertEqual(script.appliedUnits.count, 1)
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
    /// Its seq is higher than the read's, so the live unit holds the newer
    /// text and the snapshot must not replace it.
    func testASnapshotDoesNotReplaceNewerQueuedText() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")], seq: 1)
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        var jobReturned = false
        Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }
        translator.receive(units: [PageTextUnit(id: 1, text: "Hello again", seq: 2)])
        script.release()
        guard await waitUntil("the job to return", until: { jobReturned }) else { return }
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

        var jobReturned = false
        Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }
        // The reader scrolled away from unit 2 before the snapshot arrived.
        translator.drop(ids: [2])
        script.release()
        guard await waitUntil("the job to return", until: { jobReturned }) else { return }
        await waitUntil("the rest of the page") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls.flatMap { $0 }, ["Hello"])
        XCTAssertEqual(script.appliedUnits.map(\.id), [1])
    }

    /// The page dropped the unit before it read itself, then saw it near again:
    /// the read is newer than the drop, so the snapshot's unit is translated
    /// although the drop reached the app first.
    func testADropFromBeforeTheSnapshotDoesNotHideTheUnit() async {
        let script = FakeScript(units: [
            PageTextUnit(id: 1, text: "Hello"),
            PageTextUnit(id: 2, text: "Near two", visible: false),
        ], seq: 7)
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        var jobReturned = false
        Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }
        // Built before the read began: the page saw the unit near again after.
        translator.drop(ids: [2], seq: 5)
        script.release()
        guard await waitUntil("the job to return", until: { jobReturned }) else { return }
        await waitUntil("both units") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls.flatMap { $0 }, ["Hello", "Near two"])
        XCTAssertEqual(script.appliedUnits.map(\.id), [1, 2])
    }

    /// The page dropped the unit after it read itself: the drop is newer than
    /// the snapshot, so the unit stays out of the page.
    func testADropFromAfterTheSnapshotKeepsTheUnitOut() async {
        let script = FakeScript(units: [
            PageTextUnit(id: 1, text: "Hello"),
            PageTextUnit(id: 2, text: "Near two", visible: false),
        ], seq: 7)
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        var jobReturned = false
        Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }
        // Built after the read: the unit left the near zone since.
        translator.drop(ids: [2], seq: 9)
        script.release()
        guard await waitUntil("the job to return", until: { jobReturned }) else { return }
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
        ], seq: 1)
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        var jobReturned = false
        Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }
        translator.drop(ids: [2])
        translator.receive(units: [
            PageTextUnit(id: 2, text: "Near two again", visible: false, seq: 2),
        ])
        script.release()
        guard await waitUntil("the job to return", until: { jobReturned }) else { return }
        await waitUntil("both units") {
            script.appliedUnits.count == 2 && translator.state == .translated
        }

        XCTAssertEqual(engine.calls.flatMap { $0 }, ["Hello", "Near two again"])
        XCTAssertEqual(script.appliedUnits.map(\.id), [1, 2])
    }

    func testTextSaidWhilePreparingIsTranslatedAfterTheSnapshot() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")], seq: 1)
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        var jobReturned = false
        Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }
        // The page script is already observing: this paragraph would never be
        // sent again, so dropping it would leave it in its own language.
        translator.receive(units: [PageTextUnit(id: 2, text: "Added while preparing", seq: 2)])
        XCTAssertEqual(translator.state, .preparing)
        script.release()
        guard await waitUntil("the job to return", until: { jobReturned }) else { return }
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
        guard let requestID = translator.request?.id else {
            XCTFail("The job did not ask for a session")
            return
        }

        // The session host opens Apple's session: the snapshot goes now, and
        // what the page said while it opened follows through the same session.
        let job = Task { await translator.resume(with: engine, requestID: requestID) }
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

    /// The tab left the screen while the job waited for more text: Apple's
    /// session task was cancelled and its worker went with it. The session that
    /// comes back with the page starts one again for the text said meanwhile,
    /// instead of leaving the job `.translated` with nothing to translate it.
    func testACancelledSessionLeavesThePageAbleToContinue() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            availability: { _, _ in .installed }
        )

        await translator.translate()
        guard let requestID = translator.request?.id else {
            XCTFail("The job did not ask for a session")
            return
        }
        let session = Task { await translator.resume(with: engine, requestID: requestID) }
        await waitUntil("the page to be translated") {
            script.appliedUnits.count == 1 && translator.state == .translated
        }

        // The page left the screen: the session's task is cancelled, and the
        // worker returns without ending the job.
        session.cancel()
        await session.value
        XCTAssertEqual(translator.state, .translated)

        // The page said more while no session was open: the job keeps it.
        translator.receive(units: [PageTextUnit(id: 2, text: "More")])

        // The page is back: the same request's session runs a new worker.
        let again = Task { await translator.resume(with: engine, requestID: requestID) }
        await waitUntil("the new text to be translated") {
            script.appliedUnits.count == 2
        }
        XCTAssertEqual(engine.calls, [["Hello"], ["More"]])

        await translator.showOriginal()
        await again.value
    }

    /// A session Apple created for an older request must not consume the newer
    /// job's request when it reaches the handoff late.
    func testASessionForAnOlderRequestDoesNotConsumeTheNewerOne() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        let engine = FakeEngine()
        let translator = makeTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            availability: { _, _ in .installed }
        )

        await translator.translate()
        guard let first = translator.request else {
            XCTFail("The first job did not ask for a session")
            return
        }

        // The first job's document goes before its session arrives, and the
        // next document asks for a session of its own.
        translator.reset()
        await translator.translate()
        guard let second = translator.request else {
            XCTFail("The second job did not ask for a session")
            return
        }
        XCTAssertNotEqual(first.id, second.id)

        // Apple hands over the session the first request opened.
        await translator.resume(with: engine, requestID: first.id)

        // The stale session left the newer request in place.
        XCTAssertEqual(translator.request?.id, second.id)
        XCTAssertTrue(engine.calls.isEmpty)

        // The newer request's own session still runs the job.
        let job = Task { await translator.resume(with: engine, requestID: second.id) }
        await waitUntil("the session to write the page") {
            script.appliedUnits.count == 1
        }
        XCTAssertEqual(engine.calls, [["Hello"]])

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

        var jobReturned = false
        Task {
            await translator.translate()
            jobReturned = true
        }
        guard await waitUntil("the script to start", until: { script.started }) else { return }
        translator.receive(units: [
            PageTextUnit(id: 2, text: "Near two", visible: false),
            PageTextUnit(id: 3, text: "Near three", visible: false),
        ])
        // Unit 2 left the near zone before the page was translated.
        translator.drop(ids: [2])
        script.release()
        guard await waitUntil("the job to return", until: { jobReturned }) else { return }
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
        await waitUntil("the chunk to reach the engine") { engine.blocked }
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
            ["Hello"],
            ["Near thirty"],
            ["Near two", "Near forty"],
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

    /// The page's own order travels with the text: a message's seq, and the
    /// seq the snapshot's read began at. An older script sends none, which
    /// counts as the lowest order.
    func testReadsThePageSeqOfAMessageAndOfASnapshot() {
        let message: [String: Any] = [
            "type": "units",
            "seq": 7,
            "units": [["id": 1, "text": "Hallo"]] as [[String: Any]],
        ]
        XCTAssertEqual(PageTranslationMessage.units(from: message)?.map(\.seq), [7])

        let older: [String: Any] = [
            "type": "units",
            "units": [["id": 1, "text": "Hallo"]] as [[String: Any]],
        ]
        XCTAssertEqual(PageTranslationMessage.units(from: older)?.map(\.seq), [0])

        let answer: [String: Any] = [
            "seq": 12,
            "units": [["id": 1, "text": "Hallo"]] as [[String: Any]],
        ]
        XCTAssertEqual(PageTranslationMessage.snapshot(from: answer)?.seq, 12)
        XCTAssertEqual(PageTranslationMessage.snapshot(from: answer)?.units.map(\.seq), [12])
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

    func testReadsTheLane() {
        let answer: [String: Any] = [
            "units": [
                ["id": 1, "text": "Hallo", "visible": true, "lane": "visible"],
                ["id": 2, "text": "Welt", "visible": false, "lane": "far"],
                ["id": 3, "text": "Ohne Angabe"],
                ["id": 4, "text": "Nicht sichtbar", "visible": false],
            ] as [[String: Any]],
        ]

        let units = PageTranslationMessage.snapshot(from: answer)?.units

        XCTAssertEqual(units?.map(\.lane), [.visible, .far, .visible, .near])
        // The old flag still says what it always said: on screen or not.
        XCTAssertEqual(units?.map(\.visible), [true, false, true, false])
    }

    func testRejectsAnUnknownLane() {
        let unknown: [String: Any] = [
            "type": "units",
            "units": [["id": 1, "text": "Hallo", "lane": "middle"]] as [[String: Any]],
        ]
        // A unit the app cannot place is malformed, like any other wrong field.
        XCTAssertNil(PageTranslationMessage.units(from: unknown))
        let snapshot: [String: Any] = [
            "units": [
                ["id": 1, "text": "Hallo", "lane": "middle"],
                ["id": 2, "text": "Welt", "lane": "far"],
            ] as [[String: Any]],
        ]
        // Only the unit it cannot place is left out: the valid sibling stays.
        XCTAssertEqual(
            PageTranslationMessage.snapshot(from: snapshot)?.units,
            [PageTextUnit(id: 2, text: "Welt", lane: .far)]
        )

        let notAString: [String: Any] = [
            "type": "units",
            "units": [["id": 1, "text": "Hallo", "lane": 2]] as [[String: Any]],
        ]
        XCTAssertNil(PageTranslationMessage.units(from: notAString))

        // A far unit of a message is read as one.
        let far: [String: Any] = [
            "type": "units",
            "units": [["id": 1, "text": "Hallo", "visible": false, "lane": "far"]] as [[String: Any]],
        ]
        XCTAssertEqual(PageTranslationMessage.units(from: far), [PageTextUnit(id: 1, text: "Hallo", lane: .far)])
    }

    func testReadsDropMessages() {
        let valid: [String: Any] = ["type": "drop", "ids": [4, 7]]
        XCTAssertEqual(PageTranslationMessage.drops(from: valid), [4, 7])
        // The script's seq orders the drop against a snapshot's read; an older
        // script did not say, which counts as 0.
        XCTAssertEqual(PageTranslationMessage.drop(from: valid), PageTextDrop(ids: [4, 7], seq: 0))
        let ordered: [String: Any] = ["type": "drop", "ids": [4, 7], "seq": 12]
        XCTAssertEqual(PageTranslationMessage.drop(from: ordered), PageTextDrop(ids: [4, 7], seq: 12))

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
