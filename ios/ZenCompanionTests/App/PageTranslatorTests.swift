import XCTest

@testable import ZenCompanion

@MainActor
final class PageTranslatorTests: XCTestCase {
    /// Long enough that the recogniser is sure, and in the test's own language.
    static let englishSample = "This page is written in English and talks about a great many different things."

    // MARK: - Fakes

    @MainActor
    private final class FakeScript: PageTranslationScripting {
        private let snapshot: PageTextSnapshot
        private(set) var startCount = 0
        private(set) var restoreCount = 0
        private(set) var applied: [[PageTextUnit]] = []

        var appliedUnits: [PageTextUnit] { applied.flatMap { $0 } }

        init(units: [PageTextUnit], language: String? = "en", sample: String = PageTranslatorTests.englishSample) {
            snapshot = PageTextSnapshot(language: language, sample: sample, units: units)
        }

        func start() async throws -> PageTextSnapshot {
            startCount += 1
            return snapshot
        }

        func apply(_ results: [PageTextUnit]) async throws {
            applied.append(results)
        }

        func restore() async throws {
            restoreCount += 1
        }
    }

    private final class FakeEngine: PageTextTranslating {
        private(set) var calls: [[String]] = []

        func translate(_ texts: [String]) async throws -> [String] {
            calls.append(texts)
            return texts.map { "T:" + $0 }
        }
    }

    /// Answers only once the test lets it, so a cancel can land mid-job.
    private final class GatedEngine: PageTextTranslating {
        private var started: CheckedContinuation<Void, Never>?
        private var gate: CheckedContinuation<Void, Never>?
        private var didStart = false

        func waitUntilStarted() async {
            if didStart { return }
            await withCheckedContinuation { started = $0 }
        }

        func translate(_ texts: [String]) async throws -> [String] {
            didStart = true
            started?.resume()
            started = nil
            await withCheckedContinuation { gate = $0 }
            return texts.map { "T:" + $0 }
        }

        func release() {
            gate?.resume()
            gate = nil
        }
    }

    private func makeTranslator(
        units: [PageTextUnit],
        target: String = "de",
        engine: PageTextTranslating
    ) -> (PageTranslator, FakeScript) {
        let script = FakeScript(units: units)
        let translator = PageTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: target),
            engine: engine
        )
        return (translator, script)
    }

    // MARK: - Batching

    func testTranslatesInChunksOfSixty() async {
        let units = (0..<130).map { PageTextUnit(id: $0, text: "Phrase number \($0)") }
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()

        XCTAssertEqual(engine.calls.map(\.count), [60, 60, 10])
        XCTAssertEqual(translator.state, .translated)
        // Every chunk reached the page as it came back.
        XCTAssertEqual(script.applied.count, 3)
        XCTAssertEqual(script.appliedUnits.count, 130)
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

        XCTAssertEqual(engine.calls, [["Hello", "Bye"]])
        XCTAssertEqual(script.appliedUnits.filter { $0.text == "T:Hello" }.map(\.id), [1, 2])
        XCTAssertEqual(script.appliedUnits.filter { $0.text == "T:Bye" }.map(\.id), [3])
    }

    func testSecondJobReusesTheMemo() async {
        let units = [PageTextUnit(id: 1, text: "Hello"), PageTextUnit(id: 2, text: "World")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.translate()
        XCTAssertEqual(engine.calls.count, 1)

        await translator.showOriginal()
        await translator.translate()

        // The same words are asked for once, and written back from the memo.
        XCTAssertEqual(engine.calls.count, 1)
        XCTAssertEqual(script.applied.last, [
            PageTextUnit(id: 1, text: "T:Hello"),
            PageTextUnit(id: 2, text: "T:World"),
        ])
        XCTAssertEqual(translator.state, .translated)
    }

    // MARK: - Jobs

    func testShowOriginalMidJobDropsLateResults() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = GatedEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        let job = Task { await translator.translate() }
        await engine.waitUntilStarted()
        await translator.showOriginal()
        engine.release()
        await job.value

        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.restoreCount, 1)
        XCTAssertTrue(script.applied.isEmpty)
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

    func testSameLanguageLeavesThePageAlone() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, target: "en", engine: engine)

        await translator.translate()

        XCTAssertEqual(translator.state, .failed(.sameLanguage))
        XCTAssertTrue(engine.calls.isEmpty)
        XCTAssertTrue(script.applied.isEmpty)
        XCTAssertEqual(script.restoreCount, 0)
    }

    func testNewPageTextIsTranslatedWhileTranslated() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        let before = engine.calls.count

        await translator.receive(units: [PageTextUnit(id: 9, text: "A new sentence")])

        XCTAssertEqual(engine.calls.count, before + 1)
        XCTAssertEqual(script.applied.last, [PageTextUnit(id: 9, text: "T:A new sentence")])
        XCTAssertEqual(translator.state, .translated)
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
}
