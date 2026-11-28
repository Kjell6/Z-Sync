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
        private(set) var applied: [[PageTextResult]] = []

        /// When set, `start()` waits for the test, so page text reported
        /// meanwhile can be sent in before the snapshot arrives.
        var holdsStart = false
        private var entered = false
        private var enteredWaiters: [CheckedContinuation<Void, Never>] = []
        private var gate: CheckedContinuation<Void, Never>?

        var appliedUnits: [PageTextResult] { applied.flatMap { $0 } }
        private var appliedWaiters: [(count: Int, continuation: CheckedContinuation<Void, Never>)] = []

        init(units: [PageTextUnit], language: String? = "en", sample: String = PageTranslatorTests.englishSample) {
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

        func apply(_ results: [PageTextResult]) async throws {
            applied.append(results)
            var still: [(count: Int, continuation: CheckedContinuation<Void, Never>)] = []
            for waiter in appliedWaiters {
                if appliedUnits.count >= waiter.count {
                    waiter.continuation.resume()
                } else {
                    still.append(waiter)
                }
            }
            appliedWaiters = still
        }

        /// Returns once `count` results have reached the page.
        func waitForApplied(_ count: Int) async {
            if appliedUnits.count >= count { return }
            await withCheckedContinuation { appliedWaiters.append((count, $0)) }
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

        // The page can tell a stale answer from a fresh one.
        XCTAssertEqual(script.applied.last, [
            PageTextResult(id: 1, text: "T:Hello", source: "Hello"),
            PageTextResult(id: 2, text: "T:Bye", source: "Bye"),
        ])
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
        // The page said why and stays as it is; the observer it started goes.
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

        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: .translating), .showOriginal)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: .translated), .showOriginal)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: .idle), .none)
        XCTAssertEqual(PageTranslator.pageAction(for: .never, state: .failed(.sameLanguage)), .none)

        XCTAssertEqual(PageTranslator.pageAction(for: .default, state: .idle), .none)
        XCTAssertEqual(PageTranslator.pageAction(for: .default, state: .translated), .none)
    }

    func testShowingTheOriginalStopsAutomaticTranslationForThisDocument() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        await translator.showOriginal()

        await translator.routeChanged(autoApplies: true)
        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(script.startCount, 1)

        // The next document asks again.
        translator.reset()
        await translator.routeChanged(autoApplies: true)
        XCTAssertEqual(script.startCount, 2)
        XCTAssertEqual(translator.state, .translated)
    }

    func testRouteChangeDuringATranslationStartsNothing() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()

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
        let translator = PageTranslator(script: script, engine: engine, preferences: preferences)

        await translator.translate()
        XCTAssertEqual(engine.calls.count, 1)

        await translator.showOriginal()
        preferences.setString("fr", PreferenceKeys.translationTargetLanguage, scope: .standard)
        await translator.translate()

        // The memo belonged to German; French asks the engine again.
        XCTAssertEqual(engine.calls.count, 2)
        XCTAssertEqual(translator.state, .translated)
    }

    func testNewPageTextIsTranslatedWhileTranslated() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)
        await translator.translate()
        let before = engine.calls.count

        await translator.receive(units: [PageTextUnit(id: 9, text: "A new sentence")])

        XCTAssertEqual(engine.calls.count, before + 1)
        XCTAssertEqual(script.applied.last, [
            PageTextResult(id: 9, text: "T:A new sentence", source: "A new sentence"),
        ])
        XCTAssertEqual(translator.state, .translated)
    }

    func testTextSaidWhilePreparingIsTranslatedAfterTheSnapshot() async {
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        script.holdsStart = true
        let engine = FakeEngine()
        let translator = PageTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: engine
        )

        let job = Task { await translator.translate() }
        await script.waitUntilStarted()
        // The page script is already observing: this paragraph would never be
        // sent again, so dropping it would leave it in its own language.
        await translator.receive(units: [PageTextUnit(id: 2, text: "Added while preparing")])
        XCTAssertEqual(translator.state, .preparing)
        script.release()
        await job.value

        XCTAssertEqual(engine.calls, [["Hello"], ["Added while preparing"]])
        XCTAssertEqual(script.appliedUnits, [
            PageTextResult(id: 1, text: "T:Hello", source: "Hello"),
            PageTextResult(id: 2, text: "T:Added while preparing", source: "Added while preparing"),
        ])
        XCTAssertEqual(translator.state, .translated)
    }

    func testTextSaidWhileTheSessionOpensIsTranslatedAfterTheSnapshot() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = FakeScript(units: [PageTextUnit(id: 1, text: "Hello")])
        let engine = FakeEngine()
        let translator = PageTranslator(script: script, target: PageTranslationTarget(languageCode: "de"))

        await translator.translate()
        XCTAssertEqual(translator.state, .preparing)
        await translator.receive(units: [PageTextUnit(id: 2, text: "Added while preparing")])

        // The session host opens Apple's session: the snapshot goes now, and
        // what the page said while it opened follows through the same session.
        let job = Task { await translator.resume(with: engine) }
        await script.waitForApplied(2)

        XCTAssertEqual(engine.calls, [["Hello"], ["Added while preparing"]])
        XCTAssertEqual(script.appliedUnits, [
            PageTextResult(id: 1, text: "T:Hello", source: "Hello"),
            PageTextResult(id: 2, text: "T:Added while preparing", source: "Added while preparing"),
        ])

        await translator.showOriginal()
        await job.value
    }

    func testTextSaidWhileIdleIsIgnored() async {
        let units = [PageTextUnit(id: 1, text: "Hello")]
        let engine = FakeEngine()
        let (translator, script) = makeTranslator(units: units, engine: engine)

        await translator.receive(units: [PageTextUnit(id: 9, text: "Not yet")])

        XCTAssertEqual(translator.state, .idle)
        XCTAssertTrue(engine.calls.isEmpty)

        // Nor does it leak into the next job: a page that was not translated
        // holds nothing for it.
        await translator.translate()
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
}
