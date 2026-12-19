import WebKit
import XCTest

@testable import ZenCompanion

@MainActor
final class MiniBrowserModelTests: XCTestCase {
    private func space(_ id: String) -> ZenCompanion.ZenSpace {
        ZenCompanion.ZenSpace(id: id, name: "Space \(id)")
    }

    private func makeModel(
        initialURL: URL?,
        engine: FakeSearchEngine = FakeSearchEngine(),
        writer: FakePinWriter = FakePinWriter(),
        preferences: FakePreferences? = nil,
        allowsNormalTabs: Bool = false,
        bookmarks: FakeBookmarks = FakeBookmarks(),
        suggestions: RecordingSuggestionClient = RecordingSuggestionClient(),
        suggestionDebounce: Duration = .zero,
        history: BrowserHistoryStore = .shared,
        siteTranslationRules: SiteTranslationRules = SiteTranslationRuleStore.shared,
        translation: PageTranslator? = nil
    ) -> (MiniBrowserModel, FakePinWriter) {
        let model = MiniBrowserModel(
            initialURL: initialURL,
            pinWriter: writer,
            urlOpener: FakeURLOpener(),
            searchEngine: engine,
            haptics: FakeHaptics(),
            preferences: preferences ?? FakePreferences(),
            bookmarks: bookmarks,
            allowsNormalTabs: allowsNormalTabs,
            suggestionClient: suggestions,
            suggestionDebounce: suggestionDebounce,
            siteTranslationRules: siteTranslationRules,
            history: history,
            translation: translation
        )
        return (model, writer)
    }

    /// A history of its own, so a recorded visit does not reach the app's file.
    private func makeHistoryStore() -> BrowserHistoryStore {
        let file = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString)
            .appendingPathComponent("history.json")
        addTeardownBlock { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        return BrowserHistoryStore(fileURL: file, saveDelay: .zero)
    }

    private func preferences(saveKind: SaveKind) -> FakePreferences {
        let prefs = FakePreferences()
        prefs.setString(saveKind.rawValue, PreferenceKeys.saveKind, scope: .appGroup)
        return prefs
    }

    /// Waits for what the app started in a task of its own, instead of a fixed
    /// delay that may run out before it or pass after it.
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

    // MARK: - effectiveURL precedence

    func testEffectiveURLPrefersCurrentURLThenWebViewThenInitialThenTyped() {
        let initial = URL(string: "https://initial.example")!
        let (model, _) = makeModel(initialURL: initial)

        // Typed query is the weakest source while an initial URL is present.
        model.addressText = "typed.example"
        XCTAssertEqual(model.effectiveURL, initial)

        // The web view's live URL outranks the initial URL.
        let webView = FakeWebView(frame: .zero, configuration: WKWebViewConfiguration())
        webView.stubbedURL = URL(string: "https://webview.example")
        model.webView = webView
        XCTAssertEqual(model.effectiveURL, URL(string: "https://webview.example"))

        // The reported current URL outranks everything.
        model.currentURL = URL(string: "https://current.example")
        XCTAssertEqual(model.effectiveURL, URL(string: "https://current.example"))

        // Current URL cleared: fall back to the web view, then the initial URL.
        model.currentURL = nil
        XCTAssertEqual(model.effectiveURL, URL(string: "https://webview.example"))
        model.webView = nil
        XCTAssertEqual(model.effectiveURL, initial)
    }

    func testEffectiveURLFallsBackToTypedQuery() {
        let (model, _) = makeModel(initialURL: nil)
        model.addressText = "dotted.example"
        XCTAssertEqual(model.effectiveURL, URL(string: "https://dotted.example"))

        model.addressText = "hello world"
        XCTAssertEqual(
            model.effectiveURL,
            SearchEngine.duckDuckGo.searchURL(for: "hello world")
        )

        model.addressText = "   "
        XCTAssertNil(model.effectiveURL)
    }

    /// The "can't be translated on this device" toast is only for a pair Apple
    /// says it cannot do: an engine or timeout failure invites another try.
    func testTranslationFailureNoticeReservesUnsupportedForThePair() {
        let (model, _) = makeModel(initialURL: nil)

        model.showTranslationFailure(.unsupportedPair, language: nil)
        XCTAssertEqual(model.pinNotice, String(localized: "browser.translate.unsupported"))

        model.showTranslationFailure(.engine, language: nil)
        XCTAssertEqual(model.pinNotice, String(localized: "browser.translate.failed"))
        XCTAssertNotEqual(model.pinNotice, String(localized: "browser.translate.unsupported"))
    }

    /// Counts the runs a page is asked to translate, and reads a page that has
    /// text. The rest of the script's answers are not needed here.
    @MainActor
    private final class CountingTranslationScript: PageTranslationScripting {
        private(set) var prepareCount = 0
        private(set) var begins: [Int] = []
        private(set) var deliveries = 0
        private(set) var restores = 0

        func prepare() async throws -> PageTranslationPreparation {
            prepareCount += 1
            return PageTranslationPreparation(
                language: "en",
                sample: "This page is written in English and talks about a great many different things.",
                count: 1
            )
        }

        func begin(run: Int, maxInFlight: Int) async throws -> Int {
            begins.append(run)
            return 1
        }

        func deliver(run: Int, request: Int, items: [(index: Int, text: String?)]) async throws -> Int {
            deliveries += items.count
            return items.count
        }

        func restore() async throws {
            restores += 1
        }
    }

    /// Answers every text at once, as a page's engine does.
    @MainActor
    private final class EchoTranslationEngine: PageTextTranslating {
        func translate(
            _ texts: [String],
            each: @escaping @MainActor ([(index: Int, text: String)]) async throws -> Void
        ) async throws {
            try await each(texts.indices.map { (index: $0, text: "T:" + texts[$0]) })
        }
    }

    /// A background tab has no session to translate with, so a site's "Always
    /// translate" waits for the page to come to the front instead of timing
    /// out quietly. Android does the same.
    func testAnAlwaysTranslatedBackgroundTabStartsWhenItComesToTheFront() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = CountingTranslationScript()
        let translator = PageTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            preferences: FakePreferences(),
            availability: { _, _ in .installed }
        )
        let domain = "MiniBrowserModelTests-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: domain)!
        addTeardownBlock { defaults.removePersistentDomain(forName: domain) }
        let rules = SiteTranslationRuleStore(defaults: defaults)
        rules.set(.always, for: "example.com")
        let (model, _) = makeModel(
            initialURL: URL(string: "https://example.com/article")!,
            siteTranslationRules: rules,
            translation: translator
        )
        addTeardownBlock { await MainActor.run { translator.reset() } }

        model.didLeaveScreen()
        model.translatePageIfNeeded()
        // The decision runs in a task of its own: wait for the run to park
        // itself rather than guess how long it takes.
        await waitUntil("the run to wait for the tab", until: { translator.isWaitingForScreen })
        XCTAssertEqual(script.prepareCount, 0)

        model.pageDidBecomeActive()
        await waitUntil("the run to start on the front tab", until: { script.prepareCount == 1 })

        XCTAssertEqual(script.prepareCount, 1)
        // The run waits for Apple's session, as any run on screen does.
        XCTAssertEqual(translator.state, .preparing)
        XCTAssertNotNil(translator.request)
    }

    /// The page next to the one in front is woken so it can follow the finger,
    /// but it is not the tab on screen: its automatic run waits for the reader
    /// to swipe to it instead of asking for the session the front page owns.
    func testANeighbourWokenInTheBackgroundWaitsForItsFirstLook() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = CountingTranslationScript()
        let translator = PageTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            preferences: FakePreferences(),
            availability: { _, _ in .installed }
        )
        let domain = "MiniBrowserModelTests-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: domain)!
        addTeardownBlock { defaults.removePersistentDomain(forName: domain) }
        let rules = SiteTranslationRuleStore(defaults: defaults)
        rules.set(.always, for: "example.com")
        let (model, _) = makeModel(initialURL: nil, siteTranslationRules: rules, translation: translator)
        addTeardownBlock { await MainActor.run { translator.reset() } }

        model.wake(onScreen: false)
        model.currentURL = URL(string: "https://example.com/article")
        model.translatePageIfNeeded()
        await waitUntil("the run to wait for its first look", until: { translator.isWaitingForScreen })
        XCTAssertEqual(script.prepareCount, 0)
        XCTAssertNil(translator.request)

        // The reader swipes to it: the deferred run starts here.
        model.pageDidBecomeActive()
        await waitUntil("the run to start on the front tab", until: { script.prepareCount == 1 })

        XCTAssertEqual(script.prepareCount, 1)
        XCTAssertEqual(translator.state, .preparing)
        XCTAssertNotNil(translator.request)
    }

    /// WebKit hands a document back from its back/forward cache with the
    /// translated text and the script state it went away with. The tab starts
    /// it over, puts its own text back, and translates it again from the cache.
    func testACachedDocumentStartsOverAndIsTranslatedAgain() async throws {
        guard #available(iOS 18.0, *) else { throw XCTSkip("Apple's session needs iOS 18.") }
        let script = CountingTranslationScript()
        let translator = PageTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            preferences: FakePreferences(),
            availability: { _, _ in .installed }
        )
        let domain = "MiniBrowserModelTests-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: domain)!
        addTeardownBlock { defaults.removePersistentDomain(forName: domain) }
        let rules = SiteTranslationRuleStore(defaults: defaults)
        rules.set(.always, for: "example.com")
        let (model, _) = makeModel(
            initialURL: URL(string: "https://example.com/article")!,
            siteTranslationRules: rules,
            translation: translator
        )
        addTeardownBlock { await MainActor.run { translator.reset() } }

        model.translatePageIfNeeded()
        guard await waitUntil("the document's session", until: { translator.request != nil }),
              let first = translator.request?.id else { return }
        XCTAssertEqual(translator.state, .preparing)

        // Back from the cache: the document is the one that went away, its
        // translated text and script state still in it.
        model.pageDidRestoreFromCache(loadedUnderCertificateException: false)
        guard await waitUntil("the page to go back to its own text", until: { script.restores == 1 }) else { return }

        // The rules apply to this address, so the same document starts again.
        guard await waitUntil("the cached document's run", until: {
            translator.request != nil && translator.request?.id != first
        }) else { return }

        XCTAssertEqual(script.prepareCount, 2)
        XCTAssertEqual(translator.state, .preparing)
    }

    /// "Never translate" ends the tab's memory of translating the site, even
    /// when the page on screen has nothing to put back: a later "Default" must
    /// not bring the site's pages back translated on their own.
    func testPickingNeverForgetsTheTabsMemoryOfTheSite() async {
        let script = CountingTranslationScript()
        let translator = PageTranslator(
            script: script,
            target: PageTranslationTarget(languageCode: "de"),
            engine: EchoTranslationEngine(),
            preferences: FakePreferences(),
            availability: { _, _ in .installed }
        )
        let domain = "MiniBrowserModelTests-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: domain)!
        addTeardownBlock { defaults.removePersistentDomain(forName: domain) }
        let rules = SiteTranslationRuleStore(defaults: defaults)
        let (model, _) = makeModel(
            initialURL: URL(string: "https://example.com/article")!,
            siteTranslationRules: rules,
            translation: translator
        )
        addTeardownBlock { await MainActor.run { translator.reset() } }
        // The fixtures have no web view; the tab's site is the one its page is
        // on.
        translator.host = { "example.com" }
        model.currentURL = URL(string: "https://example.com/article")

        await translator.translate()
        translator.receive(PageTranslationTextRequest(run: script.begins.last ?? 0, request: 1, texts: ["One"]), site: nil)
        let wrote = ContinuousClock.now + .seconds(10)
        while ContinuousClock.now < wrote, script.deliveries == 0 {
            try? await Task.sleep(for: .milliseconds(5))
        }
        XCTAssertEqual(translator.rememberedSite, "example.com")
        // The page is its own again, so only the memory is left to clear.
        translator.reset(host: "example.com")
        XCTAssertEqual(translator.state, .idle)
        XCTAssertEqual(translator.rememberedSite, "example.com")

        rules.set(.never, for: "example.com")
        model.siteTranslationRuleChanged(.never)
        let cleared = ContinuousClock.now + .seconds(10)
        while ContinuousClock.now < cleared, translator.rememberedSite != nil {
            try? await Task.sleep(for: .milliseconds(5))
        }

        XCTAssertNil(translator.rememberedSite)
        XCTAssertEqual(translator.state, .idle)
    }

    // MARK: - Page menu tools

    /// Previews off, the long press builds its own menu over WebKit's. A link
    /// that wraps an image keeps the image's actions (Save to Photos, Copy
    /// Subject, ...) and drops the link ones, which our own menu replaces.
    func testTheLinkMenuKeepsOnlyTheElementsImageActions() {
        let action = { (identifier: String) in
            UIAction(title: identifier, identifier: .init(identifier)) { _ in }
        }
        let suggested: [UIMenuElement] = [
            action("WKElementActionTypeOpen"),
            action("WKElementActionTypeCopy"),
            action("WKElementActionTypeShare"),
            action("WKElementActionTypeDownload"),
            action("WKElementActionTypeOpenInNewTab"),
            action("WKElementActionTypeSaveImage"),
            action("WKElementActionTypeCopySubject"),
            action("WKElementActionTypeRevealImage")
        ]

        let kept = BrowserImageMenuActions.kept(from: suggested)
        XCTAssertEqual(
            kept.compactMap { ($0 as? UIAction)?.identifier.rawValue },
            ["WKElementActionTypeSaveImage", "WKElementActionTypeCopySubject", "WKElementActionTypeRevealImage"]
        )
    }

    /// A plain link has no image actions to keep, so its menu is ours alone.
    func testTheLinkMenuAddsNothingForAPlainLink() {
        let open = UIAction(title: "Open", identifier: .init("WKElementActionTypeOpen")) { _ in }
        let copy = UIAction(title: "Copy", identifier: .init("WKElementActionTypeCopy")) { _ in }

        XCTAssertTrue(BrowserImageMenuActions.kept(from: [open, copy]).isEmpty)
    }

    func testMenuOpensOnlyWhenAPageExists() {
        let (model, _) = makeModel(initialURL: nil)
        model.toggleMenu()
        XCTAssertFalse(model.menuExpanded)

        model.currentURL = URL(string: "https://example.com")
        model.toggleMenu()
        XCTAssertTrue(model.menuExpanded)
        model.toggleMenu()
        XCTAssertFalse(model.menuExpanded)
    }

    /// Site Settings is a page inside the menu, so opening it keeps the panel
    /// up and only closing the menu leaves it.
    func testSiteSettingsOpenInsideTheMenu() {
        let (model, _) = makeModel(initialURL: URL(string: "https://example.com")!)
        model.currentURL = URL(string: "https://example.com")
        model.toggleMenu()

        model.openSiteSettings()
        XCTAssertTrue(model.menuExpanded)
        XCTAssertTrue(model.menuSiteSettings)

        model.closeSiteSettings()
        XCTAssertTrue(model.menuExpanded)
        XCTAssertFalse(model.menuSiteSettings)

        model.openSiteSettings()
        model.collapseMenu()
        XCTAssertFalse(model.menuExpanded)
        XCTAssertFalse(model.menuSiteSettings)
    }

    func testZoomClampsToHalfAndDouble() {
        let (model, _) = makeModel(initialURL: nil)
        XCTAssertEqual(model.pageZoom, 1, accuracy: 0.001)
        XCTAssertEqual(MiniBrowserTools.zoomPercentLabel(1), "100%")

        model.zoomIn()
        XCTAssertEqual(model.pageZoom, 1.1, accuracy: 0.001)

        model.applyPageZoomSetting(9)
        XCTAssertEqual(model.pageZoom, MiniBrowserTools.zoomMax, accuracy: 0.001)
        XCTAssertFalse(model.canZoomIn)
        model.zoomIn()
        XCTAssertEqual(model.pageZoom, MiniBrowserTools.zoomMax, accuracy: 0.001)

        model.applyPageZoomSetting(0.01)
        XCTAssertEqual(model.pageZoom, MiniBrowserTools.zoomMin, accuracy: 0.001)
        XCTAssertFalse(model.canZoomOut)
        XCTAssertEqual(MiniBrowserTools.zoomPercentLabel(model.pageZoom), "50%")
    }

    func testPageZoomStepsToTheNextTenPercentLevel() {
        // A settings level between two rungs steps onto the next one, in
        // either direction, so both buttons move by the same ten percent.
        XCTAssertEqual(MiniBrowserTools.steppedZoom(0.85, up: true), 0.9, accuracy: 0.001)
        XCTAssertEqual(MiniBrowserTools.steppedZoom(0.85, up: false), 0.8, accuracy: 0.001)
        XCTAssertEqual(MiniBrowserTools.steppedZoom(0.75, up: true), 0.8, accuracy: 0.001)
        XCTAssertEqual(MiniBrowserTools.steppedZoom(0.75, up: false), 0.7, accuracy: 0.001)
        XCTAssertEqual(MiniBrowserTools.steppedZoom(1.15, up: true), 1.2, accuracy: 0.001)
        XCTAssertEqual(MiniBrowserTools.steppedZoom(1.15, up: false), 1.1, accuracy: 0.001)

        // A level already on the ladder moves one whole rung.
        XCTAssertEqual(MiniBrowserTools.steppedZoom(1.0, up: true), 1.1, accuracy: 0.001)
        XCTAssertEqual(MiniBrowserTools.steppedZoom(1.0, up: false), 0.9, accuracy: 0.001)

        // The ends stay inside the browser's limits.
        XCTAssertEqual(MiniBrowserTools.steppedZoom(2.0, up: true), 2.0, accuracy: 0.001)
        XCTAssertEqual(MiniBrowserTools.steppedZoom(0.5, up: false), 0.5, accuracy: 0.001)
    }

    /// The page menu's buttons step from whatever level the settings gave the
    /// page, not only from 100 %.
    func testZoomButtonsStepFromASettingsLevel() {
        let (model, _) = makeModel(initialURL: nil)
        model.applyPageZoomSetting(0.85)

        model.zoomIn()
        XCTAssertEqual(model.pageZoom, 0.9, accuracy: 0.001)

        model.zoomOut()
        XCTAssertEqual(model.pageZoom, 0.8, accuracy: 0.001)
    }

    func testZoomReadoutResetsToOneHundredPercent() {
        let (model, _) = makeModel(initialURL: nil)
        XCTAssertFalse(model.canResetZoom)

        model.zoomIn()
        model.zoomIn()
        XCTAssertEqual(model.pageZoom, 1.2, accuracy: 0.001)
        XCTAssertTrue(model.canResetZoom)

        model.resetPageZoom()
        XCTAssertEqual(model.pageZoom, MiniBrowserTools.defaultZoom, accuracy: 0.001)
        XCTAssertFalse(model.canResetZoom)
        // Nothing to reset: a second tap leaves the page alone.
        model.resetPageZoom()
        XCTAssertEqual(model.pageZoom, 1, accuracy: 0.001)
    }

    /// A page's zoom narrows its viewport by the same factor, so the document
    /// lays out at the zoomed size and text wraps to the screen instead of
    /// running off the right edge.
    func testPageZoomNarrowsTheViewport() {
        // A 402 pt phone at 150%: the page lays out 268 pt wide and fills the
        // screen back up.
        XCTAssertEqual(
            PageZoomScript.viewport(zoom: 1.5, screenWidth: 402),
            PageZoomScript.Viewport(layoutWidth: 268, scale: 1.5)
        )
        XCTAssertEqual(
            PageZoomScript.viewport(zoom: 0.5, screenWidth: 402),
            PageZoomScript.Viewport(layoutWidth: 804, scale: 0.5)
        )
        XCTAssertEqual(
            PageZoomScript.viewport(zoom: 2, screenWidth: 402),
            PageZoomScript.Viewport(layoutWidth: 201, scale: 2)
        )

        // At 100% the page keeps its own viewport.
        XCTAssertNil(PageZoomScript.viewport(zoom: 1, screenWidth: 402))
        // A page with no size yet has nothing to divide.
        XCTAssertNil(PageZoomScript.viewport(zoom: 1.5, screenWidth: 0))
    }

    /// Most mobile sites lay out no narrower than 320 points. A page that
    /// cannot fit the zoom is laid out at its own width instead, so it fills
    /// the screen without running off it, and the zoom shows what fits.
    func testAPageTooWideForTheZoomIsLaidOutAtItsOwnWidth() {
        let asked = PageZoomScript.viewport(zoom: 1.5, screenWidth: 402)!
        XCTAssertEqual(
            PageZoomScript.fitted(requested: asked, pageWidth: 320, screenWidth: 402),
            PageZoomScript.Viewport(layoutWidth: 320, scale: 1.256)
        )
        // A page that lays out at the asked width keeps it.
        XCTAssertNil(PageZoomScript.fitted(requested: asked, pageWidth: 268, screenWidth: 402))
        // A fixed-wide table never shrinks the page below full size.
        XCTAssertEqual(
            PageZoomScript.fitted(requested: asked, pageWidth: 980, screenWidth: 402),
            PageZoomScript.Viewport(layoutWidth: 402, scale: 1)
        )
    }

    /// Fitting the page to a zoom-in never undoes a zoom-out: a wide element
    /// on a 75% page stays where the reader put it.
    func testFittingNeverUndoesAZoomOut() {
        let zoomedOut = PageZoomScript.viewport(zoom: 0.75, screenWidth: 402)!
        XCTAssertNil(PageZoomScript.fitted(requested: zoomedOut, pageWidth: 1200, screenWidth: 402))

        // A zoom-in keeps the 320 pt fallback: the narrowest most sites go.
        let zoomedIn = PageZoomScript.viewport(zoom: 1.5, screenWidth: 402)!
        XCTAssertEqual(
            PageZoomScript.fitted(requested: zoomedIn, pageWidth: 320, screenWidth: 402),
            PageZoomScript.Viewport(layoutWidth: 320, scale: 1.256)
        )
    }

    /// The script puts the viewport on the page and remembers the page's own,
    /// so back at 100% the site's viewport is restored rather than lost.
    func testTheViewportScriptRestoresThePagesOwn() {
        let zoomed = PageZoomScript.source(viewport: .init(layoutWidth: 268, scale: 1.5))
        XCTAssertTrue(zoomed.contains("data-zs-original"))
        XCTAssertTrue(zoomed.contains("width=268, initial-scale=1.5"))

        let restored = PageZoomScript.source(viewport: nil)
        XCTAssertTrue(restored.contains("var content = null"))
        XCTAssertTrue(restored.contains("removeChild"))
    }

    /// Desktop mode ignores the viewport, so it keeps WebKit's own page zoom.
    func testDesktopModeZoomsWithPageZoom() {
        let (model, _) = makeModel(initialURL: nil)
        model.toggleDesktopSite()
        let webView = WKWebView(frame: .zero)
        model.webView = webView

        model.applyPageZoomSetting(1.5)
        XCTAssertEqual(webView.pageZoom, 1.5, accuracy: 0.001)
    }

    /// A woken page gets a new web view, and gets the page's zoom again.
    func testAWokenPageGetsItsZoomAgain() {
        let (model, _) = makeModel(initialURL: nil)
        model.applyPageZoomSetting(1.2)

        let woken = WKWebView(frame: .zero)
        model.webView = woken
        model.applyPageZoom()

        XCTAssertEqual(model.pageZoom, 1.2, accuracy: 0.001)
        XCTAssertEqual(woken.pageZoom, 1, accuracy: 0.001)
    }

    /// The global Page zoom setting starts a new page only: a page brought
    /// back from the open pages keeps the zoom it was left at.
    func testRestoredPageKeepsItsOwnZoom() {
        let preferences = FakePreferences()
        preferences.setString("150", PreferenceKeys.pageZoom, scope: .standard)

        let (fresh, _) = makeModel(initialURL: URL(string: "https://example.com"), preferences: preferences)
        XCTAssertEqual(fresh.pageZoom, 1.5, accuracy: 0.001)

        fresh.restore(title: "Example", zoom: 1.1)
        XCTAssertEqual(fresh.pageZoom, 1.1, accuracy: 0.001)

        // A page restored from a file that predates the stored zoom starts at
        // the reader's setting, as a new page does.
        let (older, _) = makeModel(initialURL: URL(string: "https://example.com"), preferences: preferences)
        older.restore(title: "Example")
        XCTAssertEqual(older.pageZoom, 1.5, accuracy: 0.001)
    }

    /// A page restored with its own desktop choice keeps it, and one saved
    /// before pages kept a choice starts at the reader's setting.
    func testRestoredPageKeepsItsOwnDesktopChoice() {
        let preferences = FakePreferences()
        let (fresh, _) = makeModel(initialURL: URL(string: "https://example.com"), preferences: preferences)
        XCTAssertFalse(fresh.requestsDesktopSite)

        fresh.restore(title: "Example", desktop: true)
        XCTAssertTrue(fresh.requestsDesktopSite)

        preferences.setBool(true, PreferenceKeys.requestDesktopSite, scope: .standard)
        let (older, _) = makeModel(initialURL: URL(string: "https://example.com"), preferences: preferences)
        older.restore(title: "Example")
        XCTAssertTrue(older.requestsDesktopSite)
    }

    func testDesktopSiteTogglesWithoutAWebView() {
        let (model, _) = makeModel(initialURL: URL(string: "https://example.com"))
        XCTAssertFalse(model.requestsDesktopSite)
        model.toggleDesktopSite()
        XCTAssertTrue(model.requestsDesktopSite)
        model.toggleDesktopSite()
        XCTAssertFalse(model.requestsDesktopSite)
    }

    func testFindOnPageClosesTheMenu() {
        let (model, _) = makeModel(initialURL: URL(string: "https://example.com")!)
        model.currentURL = URL(string: "https://example.com")
        model.toggleMenu()
        model.presentFindOnPage()
        XCTAssertFalse(model.menuExpanded)
    }

    func testCopyCurrentLink() {
        let previous = UIPasteboard.general.url
        defer { UIPasteboard.general.url = previous }

        let (model, _) = makeModel(initialURL: nil)
        XCTAssertFalse(model.copyCurrentLink())

        let url = URL(string: "https://example.com/copied")!
        model.currentURL = url
        XCTAssertTrue(model.copyCurrentLink())
        XCTAssertEqual(UIPasteboard.general.url, url)
    }

    func testPrintNeedsAPageAndNamesTheJobAfterThePage() {
        let (model, _) = makeModel(initialURL: nil)
        XCTAssertFalse(model.canPrint)
        XCTAssertEqual(
            MiniBrowserModel.printJobName(title: "  ", url: URL(string: "https://example.com/x")!),
            "example.com"
        )
        XCTAssertEqual(
            MiniBrowserModel.printJobName(title: " Example ", url: URL(string: "https://example.com/x")!),
            "Example"
        )
        XCTAssertEqual(MiniBrowserModel.printJobName(title: "", url: nil), "")

        let page = URL(string: "https://example.com/x")!
        model.currentURL = page
        XCTAssertTrue(model.canPrint)
        // The error panel covers the page: nothing to print.
        model.loadDidFail(loadError(NSURLErrorCannotFindHost, failing: page))
        XCTAssertFalse(model.canPrint)
    }

    func testOnlyALoadedNormalPageGoesToTheHomeScreen() {
        let (model, _) = makeModel(initialURL: nil)
        XCTAssertFalse(model.canAddToHomeScreen)

        let page = URL(string: "https://example.com/x")!
        model.currentURL = page
        XCTAssertTrue(model.canAddToHomeScreen)
        model.loadDidFail(loadError(NSURLErrorCannotFindHost, failing: page))
        XCTAssertFalse(model.canAddToHomeScreen)

        let (privateModel, _) = makeModel(initialURL: nil)
        privateModel.makePrivate(UUID())
        privateModel.currentURL = page
        XCTAssertFalse(privateModel.canAddToHomeScreen)
    }

    func testPageHostUsesDisplayText() {
        let (model, _) = makeModel(initialURL: nil)
        XCTAssertEqual(model.pageHost, "")
        model.currentURL = URL(string: "https://www.example.com/path")
        XCTAssertEqual(model.pageHost, "www.example.com")
    }

    // MARK: - Bar visibility on scroll

    /// Only the reader's finger moves the bar. The offset a back or a forward
    /// restores arrives without one and must leave the bar alone.
    func testARestoredOffsetNeverHidesTheBar() {
        let (decision, downRun) = MiniBrowserBarScroll.decision(
            delta: 800,
            scrollY: 800,
            viewportHeight: 600,
            contentHeight: 4_000,
            downRun: 0,
            isUserDriven: false
        )
        XCTAssertEqual(decision, .keep)
        XCTAssertEqual(downRun, 0)
    }

    func testADownwardDragTucksTheBarAwayOnceItHasRun() {
        let jitter = MiniBrowserBarScroll.decision(
            delta: 8,
            scrollY: 100,
            viewportHeight: 600,
            contentHeight: 4_000,
            downRun: 0,
            isUserDriven: true
        )
        XCTAssertEqual(jitter.decision, .keep, "a first short move is jitter, not a scroll")

        let drag = MiniBrowserBarScroll.decision(
            delta: 30,
            scrollY: 138,
            viewportHeight: 600,
            contentHeight: 4_000,
            downRun: jitter.downRun,
            isUserDriven: true
        )
        XCTAssertEqual(drag.decision, .hide)
        XCTAssertEqual(drag.downRun, 38)
    }

    func testAnUpwardDragBringsTheBarBack() {
        let (decision, downRun) = MiniBrowserBarScroll.decision(
            delta: -12,
            scrollY: 200,
            viewportHeight: 600,
            contentHeight: 4_000,
            downRun: 40,
            isUserDriven: true
        )
        XCTAssertEqual(decision, .show)
        XCTAssertEqual(downRun, 0)
    }

    func testTheTopOfAPageKeepsTheBar() {
        // Even a long downward drag at the top cannot hide it.
        XCTAssertEqual(
            MiniBrowserBarScroll.decision(
                delta: 30,
                scrollY: 20,
                viewportHeight: 600,
                contentHeight: 4_000,
                downRun: 40,
                isUserDriven: true
            ).decision,
            .show
        )
        // A short page has nothing to scroll.
        XCTAssertEqual(
            MiniBrowserBarScroll.decision(
                delta: 30,
                scrollY: 120,
                viewportHeight: 600,
                contentHeight: 620,
                downRun: 0,
                isUserDriven: true
            ).decision,
            .show
        )
    }

    func testOnlyADragOrItsMomentumIsTheReadersScroll() {
        XCTAssertTrue(MiniBrowserBarScroll.isReaderScroll(isDragging: true, isDecelerating: false))
        XCTAssertTrue(MiniBrowserBarScroll.isReaderScroll(isDragging: false, isDecelerating: true))
        XCTAssertFalse(MiniBrowserBarScroll.isReaderScroll(isDragging: false, isDecelerating: false))
    }

    // MARK: - Page colour

    /// A page without a colour of its own falls back to the default surface,
    /// never to the colour of the page the reader left.
    func testAPageWithoutAColourClearsThePreviousOne() {
        let (model, _) = makeModel(initialURL: URL(string: "https://example.com"))
        model.updateThemeColor(from: "rgb(255, 0, 0)")
        XCTAssertNotNil(model.themeColor)

        model.updateThemeColor(from: nil)
        XCTAssertNil(model.themeColor)
    }

    /// The colour comes from what the page shows, never from its
    /// `theme-color` tag, the way Safari tints its bar.
    func testThePageColourScriptIgnoresTheThemeColorTag() {
        XCTAssertFalse(MiniBrowserWebDriver.pageColorScript.contains("theme-color"))
        XCTAssertTrue(MiniBrowserWebDriver.pageColorScript.contains("elementFromPoint"))
    }

    func testTheSpinnerContrastsWithThePageBehindIt() {
        XCTAssertGreaterThan(
            whiteLevel(MiniBrowserRefresh.spinnerTint(pageIsDark: true)),
            0.5,
            "a light spinner on a dark page"
        )
        XCTAssertLessThan(
            whiteLevel(MiniBrowserRefresh.spinnerTint(pageIsDark: false)),
            0.5,
            "a dark spinner on a light page"
        )
        // No known page colour: a mid grey that reads on white and on black.
        XCTAssertEqual(whiteLevel(MiniBrowserRefresh.spinnerTint(pageIsDark: nil)), 0.55, accuracy: 0.02)
    }

    private func whiteLevel(_ color: UIColor) -> CGFloat {
        var level: CGFloat = 0
        color.getWhite(&level, alpha: nil)
        return level
    }

    // MARK: - Pin save

    func testPinSaveUsesSelectedTargetAndClearsPending() async {
        let (model, writer) = makeModel(initialURL: URL(string: "https://pin.example/page")!)
        model.pageTitle = "Pinned Page"

        model.triggerPinBanner(spaces: [space("a"), space("b")], fallbackSpace: space("b"))
        XCTAssertTrue(model.showPinBanner)
        XCTAssertEqual(model.pinnedDestination.spaceId, "b")
        XCTAssertTrue(model.hasPendingPinSave)

        model.selectPinDestination(ZenCompanion.PinDestination(spaceId: "a", folderId: "folder-1"))
        XCTAssertEqual(model.pinnedDestination, ZenCompanion.PinDestination(spaceId: "a", folderId: "folder-1"))

        model.commitPendingPinSave()
        XCTAssertFalse(model.hasPendingPinSave)

        await model.waitForPinSave()
        XCTAssertEqual(writer.saved.count, 1)
        XCTAssertEqual(writer.saved.first?.url, URL(string: "https://pin.example/page"))
        XCTAssertEqual(writer.saved.first?.title, "Pinned Page")
        XCTAssertEqual(writer.saved.first?.spaceId, "a")
        XCTAssertEqual(writer.saved.first?.folderId, "folder-1")
    }

    func testPinSaveRejectsUrlShapedTitle() async {
        let (model, writer) = makeModel(initialURL: URL(string: "https://pin.example/page")!)
        model.pageTitle = "https://pin.example/page/"

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertEqual(writer.saved.first?.title, "pin.example")
    }

    func testPinSaveFallsBackToHostTitleWhenPageTitleIsEmpty() async {
        let (model, writer) = makeModel(initialURL: URL(string: "https://pin.example/page")!)

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertEqual(writer.saved.first?.title, "pin.example")
    }

    func testInvalidPinDestinationResetsToFallbackSpace() {
        let (model, _) = makeModel(initialURL: URL(string: "https://pin.example")!)
        model.pinnedDestination = ZenCompanion.PinDestination(spaceId: "missing", folderId: "folder-x")

        model.triggerPinBanner(spaces: [space("a"), space("b")], fallbackSpace: space("b"))

        XCTAssertEqual(model.pinnedDestination, ZenCompanion.PinDestination(spaceId: "b"))
    }

    func testPinDestinationResetUsesFirstSpaceWhenFallbackIsUnknown() {
        let (model, _) = makeModel(initialURL: URL(string: "https://pin.example")!)
        model.pinnedDestination = ZenCompanion.PinDestination(spaceId: "missing")

        model.triggerPinBanner(spaces: [space("a"), space("b")], fallbackSpace: space("c"))

        XCTAssertEqual(model.pinnedDestination, ZenCompanion.PinDestination(spaceId: "a"))
    }

    func testPinWithoutSpacesShowsNoBannerAndDoesNotWrite() async {
        let (model, writer) = makeModel(initialURL: URL(string: "https://pin.example/page")!)

        model.triggerPinBanner(spaces: [], fallbackSpace: space("fallback"))

        XCTAssertFalse(model.showPinBanner)
        XCTAssertFalse(model.hasPendingPinSave)
        XCTAssertNotNil(model.pinNotice)
        XCTAssertEqual(model.pinnedDestination, ZenCompanion.PinDestination(spaceId: ""))

        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertTrue(writer.saved.isEmpty)
    }

    func testPinIsOffWhenSavingNeedsAnAccount() async {
        let (model, writer) = makeModel(initialURL: URL(string: "https://pin.example/page")!)
        model.canSave = false

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))

        XCTAssertFalse(model.showPinBanner)
        XCTAssertFalse(model.hasPendingPinSave)
        XCTAssertNil(model.pinNotice, "a hidden control refuses silently")

        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertTrue(writer.saved.isEmpty)
    }

    func testPinRefusedWithoutSpacesClearsStalePendingSave() async {
        let (model, writer) = makeModel(initialURL: URL(string: "https://pin.example/page")!)

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        XCTAssertTrue(model.hasPendingPinSave)

        model.triggerPinBanner(spaces: [], fallbackSpace: space("a"))

        XCTAssertFalse(model.showPinBanner)
        XCTAssertFalse(model.hasPendingPinSave)

        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertTrue(writer.saved.isEmpty)
    }

    func testCommitWithoutPendingSaveDoesNothing() async {
        let (model, writer) = makeModel(initialURL: URL(string: "https://pin.example")!)

        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertTrue(writer.saved.isEmpty)
    }

    func testDestinationPickerKeepsTheBannerAlive() {
        let (model, _) = makeModel(initialURL: URL(string: "https://pin.example/page")!)

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        XCTAssertTrue(model.showPinBanner)

        // Opening the destination picker cancels the auto-dismiss, and closing
        // it only restarts the timer: the banner stays up either way.
        model.pinMenuWillOpen()
        XCTAssertTrue(model.showPinBanner)

        model.pinMenuDidDismiss()
        XCTAssertTrue(model.showPinBanner)
    }

    // MARK: - Save kind (normal tabs)

    func testNormalSaveKindUsesRootAndPassesNormalKind() async {
        let (model, writer) = makeModel(
            initialURL: URL(string: "https://pin.example/page")!,
            preferences: preferences(saveKind: .normal),
            allowsNormalTabs: true
        )

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        XCTAssertEqual(model.pinSaveKind, .normal)
        XCTAssertEqual(model.pinnedDestination, ZenCompanion.PinDestination(spaceId: "a"))

        model.selectPinDestination(ZenCompanion.PinDestination(spaceId: "a", folderId: "folder-1"))
        XCTAssertNil(model.pinnedDestination.folderId, "a normal save ignores folders")

        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertEqual(writer.saved.first?.kind, .normal)
        XCTAssertNil(writer.saved.first?.folderId)
    }

    func testPinnedSaveKindStillPassesFolder() async {
        let (model, writer) = makeModel(
            initialURL: URL(string: "https://pin.example/page")!,
            preferences: preferences(saveKind: .pinned)
        )

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        model.selectPinDestination(ZenCompanion.PinDestination(spaceId: "a", folderId: "folder-1"))
        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertEqual(writer.saved.first?.kind, .pinned)
        XCTAssertEqual(writer.saved.first?.folderId, "folder-1")
    }

    /// Navigating away while the banner is up saves the page that was pinned,
    /// right away, instead of whatever page shows when the timer fires.
    func testNavigatingAwayCommitsThePinnedPage() async {
        let pinned = URL(string: "https://pin.example/a")!
        let (model, writer) = makeModel(initialURL: pinned)
        model.currentURL = pinned
        model.pageTitle = "Page A"

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        let next = URL(string: "https://pin.example/b")!
        model.currentURL = next
        model.pageTitle = "Page B"
        model.currentURLDidChange(next, isAddressFocused: false)
        await model.waitForPinSave()

        XCTAssertFalse(model.hasPendingPinSave)
        XCTAssertEqual(writer.saved.map(\.url), [pinned])
        XCTAssertEqual(writer.saved.first?.title, "Page A")
    }

    /// A failed write tells the user instead of failing silently.
    func testPinFailureShowsNotice() async {
        let writer = FakePinWriter()
        writer.error = ZenCompanion.SyncError.conflict
        let (model, _) = makeModel(initialURL: URL(string: "https://pin.example/page")!, writer: writer)

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertEqual(
            model.pinNotice,
            "\(String(localized: "browser.pin_failed")) \(String(localized: "error.conflict"))"
        )
    }

    func testFallbackOutcomeShowsNotice() async {
        let writer = FakePinWriter()
        writer.result = ZenCompanion.AddTabOutcome.fallback(recordId: "fallback-id")
        let (model, _) = makeModel(
            initialURL: URL(string: "https://pin.example/page")!,
            writer: writer,
            preferences: preferences(saveKind: .normal),
            allowsNormalTabs: true
        )

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertEqual(
            model.pinNotice,
            String(localized: "share.saved.fallback_pinned"),
            "a normal-to-pinned fallback must surface a readable notice"
        )
    }

    func testNormalSaveOutcomeShowsNoFallbackNotice() async {
        let writer = FakePinWriter()
        writer.result = ZenCompanion.AddTabOutcome.normal(recordId: "normal-id")
        let (model, _) = makeModel(
            initialURL: URL(string: "https://pin.example/page")!,
            writer: writer,
            preferences: preferences(saveKind: .normal),
            allowsNormalTabs: true
        )

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        model.commitPendingPinSave()
        await model.waitForPinSave()

        XCTAssertNil(model.pinNotice)
    }

    func testPinKindStartsFromTheSettingAndCanChange() async {
        let (model, writer) = makeModel(
            initialURL: URL(string: "https://pin.example/page")!,
            preferences: preferences(saveKind: .pinned),
            allowsNormalTabs: true
        )

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        XCTAssertEqual(model.pinSaveKind, .pinned, "the saved setting is the default")

        model.selectPinSaveKind(.normal)
        XCTAssertEqual(model.pinSaveKind, .normal)

        model.commitPendingPinSave()
        await model.waitForPinSave()
        XCTAssertEqual(writer.saved.first?.kind, .normal, "the per-save choice is what gets written")
    }

    func testNormalKindNeedsTheCapability() async {
        let (model, _) = makeModel(
            initialURL: URL(string: "https://pin.example/page")!,
            preferences: preferences(saveKind: .normal)
        )

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        XCTAssertEqual(model.pinSaveKind, .pinned, "without the capability only pinned is possible")

        model.selectPinSaveKind(.normal)
        XCTAssertEqual(model.pinSaveKind, .pinned)
    }

    func testPinKindIsNotPersisted() async {
        let (model, _) = makeModel(
            initialURL: URL(string: "https://pin.example/page")!,
            preferences: preferences(saveKind: .pinned),
            allowsNormalTabs: true
        )

        model.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        model.selectPinSaveKind(.normal)
        model.commitPendingPinSave()
        await model.waitForPinSave()

        // The next save starts from the setting again.
        let (next, _) = makeModel(
            initialURL: URL(string: "https://pin.example/page")!,
            preferences: preferences(saveKind: .pinned),
            allowsNormalTabs: true
        )
        next.triggerPinBanner(spaces: [space("a")], fallbackSpace: space("a"))
        XCTAssertEqual(next.pinSaveKind, .pinned)
    }

    // MARK: - Error panel

    private func loadError(_ code: Int, failing url: URL) -> NSError {
        NSError(domain: NSURLErrorDomain, code: code, userInfo: [NSURLErrorFailingURLErrorKey: url])
    }

    func testFailedLoadShowsThePanelForTheFailedAddress() {
        let (model, _) = makeModel(initialURL: nil)
        let webView = FakeWebView(frame: .zero, configuration: WKWebViewConfiguration())
        webView.stubbedURL = URL(string: "https://previous.example")
        model.webView = webView
        model.currentURL = webView.stubbedURL
        let typo = URL(string: "https://wikipeida.org")!

        model.loadDidFail(loadError(NSURLErrorCannotFindHost, failing: typo))

        XCTAssertEqual(model.pageError, .hostNotFound)
        XCTAssertEqual(model.failedURL, typo)
        // Safari and the address bar act on the address that failed, not the old page.
        XCTAssertEqual(model.effectiveURL, typo)
        model.pageErrorDidChange(isAddressFocused: false)
        XCTAssertEqual(model.addressText, "wikipeida.org")
        // The old page's address arriving late doesn't overwrite it.
        model.currentURLDidChange(URL(string: "https://previous.example"), isAddressFocused: false)
        XCTAssertEqual(model.addressText, "wikipeida.org")
    }

    func testCancelledLoadsShowNoPanel() {
        let (model, _) = makeModel(initialURL: nil)
        model.loadDidFail(loadError(NSURLErrorCancelled, failing: URL(string: "https://example.com")!))
        model.loadDidFail(NSError(domain: "WebKitErrorDomain", code: 102))
        XCTAssertNil(model.pageError)
    }

    func testCommitClearsThePanelAndRestoresTheAddress() {
        let (model, _) = makeModel(initialURL: nil)
        model.currentURL = URL(string: "https://previous.example")
        model.loadDidFail(loadError(NSURLErrorTimedOut, failing: URL(string: "https://slow.example")!))
        XCTAssertEqual(model.pageError, .notResponding)

        model.pageDidCommit(loadedUnderCertificateException: false)
        model.pageErrorDidChange(isAddressFocused: false)

        XCTAssertNil(model.pageError)
        XCTAssertNil(model.failedURL)
        XCTAssertEqual(model.addressText, "previous.example")
    }

    func testRetryLoadsTheFailedAddress() {
        let (model, _) = makeModel(initialURL: nil)
        let webView = FakeWebView(frame: .zero, configuration: WKWebViewConfiguration())
        model.webView = webView
        let typo = URL(string: "https://wikipeida.org/wiki/Aurora")!
        model.loadDidFail(loadError(NSURLErrorCannotFindHost, failing: typo))

        model.retryFailedLoad()

        XCTAssertEqual(webView.loaded, [typo])
    }

    func testReloadRetriesTheFailedAddressNotThePageUnderneath() {
        let (model, _) = makeModel(initialURL: nil)
        let webView = FakeWebView(frame: .zero, configuration: WKWebViewConfiguration())
        webView.stubbedURL = URL(string: "https://previous.example")
        model.webView = webView
        let slow = URL(string: "https://slow.example")!

        model.loadDidFail(loadError(NSURLErrorTimedOut, failing: slow))
        model.reload()
        XCTAssertEqual(webView.loaded, [slow])
        XCTAssertEqual(webView.reloads, 0)

        model.pageDidCommit(loadedUnderCertificateException: false)
        model.reload()
        XCTAssertEqual(webView.reloads, 1)
    }

    func testAReloadKeepsTheReadersPlaceButAPullStartsAtTheTop() {
        let (model, _) = makeModel(initialURL: nil)
        let webView = FakeWebView(
            frame: CGRect(x: 0, y: 0, width: 320, height: 600),
            configuration: WKWebViewConfiguration()
        )
        webView.scrollView.contentSize = CGSize(width: 320, height: 4_000)
        model.webView = webView

        // The bar's reload puts the reader back where they were.
        webView.scrollView.contentOffset = CGPoint(x: 0, y: 800)
        model.reload()
        webView.scrollView.contentOffset = .zero
        webView.scrollView.contentSize = CGSize(width: 320, height: 4_000)
        model.restoreScrollAfterReload()
        XCTAssertEqual(webView.scrollView.contentOffset.y, 800)

        // A pull asks for the page's top, so WebKit's own landing place (an
        // anchor, the end of a long document) does not win over it.
        webView.scrollView.contentOffset = CGPoint(x: 0, y: -60)
        model.reload(fromTop: true)
        webView.scrollView.contentOffset = CGPoint(x: 0, y: 250)
        webView.scrollView.contentSize = CGSize(width: 320, height: 4_000)
        model.restoreScrollAfterReload()
        XCTAssertEqual(webView.scrollView.contentOffset.y, -webView.scrollView.adjustedContentInset.top)

        // The top edge follows the content inset: a top inset moves it below
        // zero, so a pull must not land on a literal 0.
        webView.scrollView.contentInset = UIEdgeInsets(top: 24, left: 0, bottom: 0, right: 0)
        webView.scrollView.contentOffset = CGPoint(x: 0, y: 900)
        model.reload(fromTop: true)
        webView.scrollView.contentOffset = CGPoint(x: 0, y: 1_500)
        model.restoreScrollAfterReload()
        XCTAssertEqual(webView.scrollView.contentOffset.y, -24)
    }

    func testCrashKeepsThePageAddressAndReloadsIt() {
        let (model, _) = makeModel(initialURL: nil)
        let webView = FakeWebView(frame: .zero, configuration: WKWebViewConfiguration())
        let page = URL(string: "https://maps.example/route")!
        webView.stubbedURL = page
        model.webView = webView

        model.webContentProcessDidTerminate()
        model.retryFailedLoad()

        XCTAssertEqual(model.pageError, .crashed)
        XCTAssertEqual(webView.loaded, [page])
    }


    // MARK: - History

    /// A typed address reaches the model before WebKit reports that the load
    /// began, so the model's own flag is not enough: the address would be
    /// recorded as a visit before anything loaded.
    func testAddressWhileThePageIsLoadingIsNoVisit() {
        let history = makeHistoryStore()
        let (model, _) = makeModel(initialURL: nil, history: history)
        let webView = FakeWebView(frame: .zero, configuration: WKWebViewConfiguration())
        webView.stubbedIsLoading = true
        model.webView = webView

        XCTAssertFalse(model.isLoading, "the model has not heard about the load yet")
        model.updateCurrentURL(URL(string: "https://wikipeida.org"))

        XCTAssertTrue(history.visits.isEmpty)
    }

    func testAddressChangeWithoutALoadIsAVisit() {
        let history = makeHistoryStore()
        let (model, _) = makeModel(initialURL: nil, history: history)
        let webView = FakeWebView(frame: .zero, configuration: WKWebViewConfiguration())
        model.webView = webView

        model.updateCurrentURL(URL(string: "https://example.com/a"))

        XCTAssertEqual(history.visits.map(\.url), ["https://example.com/a"])
    }

    // MARK: - Suggestions

    func testURLInputDoesNotRequestSuggestions() async {
        let client = RecordingSuggestionClient()
        let (model, _) = makeModel(initialURL: nil, suggestions: client)

        let urls = [
            "https://example.com/private",
            "http://example.com/foo bar",
            "example.com",
            "   \n",
            "mailto:support@kjell.cc",
        ]
        for text in urls {
            model.addressText = text
            model.refreshSuggestions(isEditing: true)
            await model.waitForSuggestions()
        }

        XCTAssertTrue(client.requested.isEmpty)
        XCTAssertTrue(model.suggestions.isEmpty)
    }

    func testSearchQueryRequestsSuggestionsAndParsesThem() async {
        let client = RecordingSuggestionClient()
        client.body = Data(#"["zen",["zen browser","zen browser download"]]"#.utf8)
        let (model, _) = makeModel(initialURL: nil, suggestions: client)
        model.addressText = "zen browser"
        model.refreshSuggestions(isEditing: true)
        await model.waitForSuggestions()

        XCTAssertEqual(client.requested.count, 1)
        let items = URLComponents(url: client.requested[0], resolvingAgainstBaseURL: false)?.queryItems
        XCTAssertEqual(items?.first { $0.name == "q" }?.value, "zen browser")
        XCTAssertEqual(model.suggestions, ["zen browser", "zen browser download"])
    }

    func testTheAnswerAddsToTheHistoryInsteadOfReplacingIt() async {
        let history = makeHistoryStore()
        history.record(URL(string: "https://news.ycombinator.com"), title: "Hacker News")
        let client = RecordingSuggestionClient()
        // The engine names the page the history already has: one row, not two.
        client.body = Data(#"["news",["news today","hacker news","news live"]]"#.utf8)
        let (model, _) = makeModel(initialURL: nil, suggestions: client, history: history)

        model.addressText = "news"
        model.refreshSuggestions(isEditing: true)
        XCTAssertEqual(model.suggestionRows.map(\.id), ["history:https://news.ycombinator.com"])

        await model.waitForSuggestions()
        XCTAssertEqual(
            model.suggestionRows.map(\.text),
            ["Hacker News", "news today", "news live"],
            "the page from the history stays on top, and the answer that names it is left out"
        )
        XCTAssertEqual(model.suggestionRows.first?.visit?.url, "https://news.ycombinator.com")

        // The next keystroke's answer must not push the page out either.
        model.addressText = "news y"
        model.refreshSuggestions(isEditing: true)
        await model.waitForSuggestions()
        XCTAssertEqual(model.suggestionRows.first?.visit?.url, "https://news.ycombinator.com")
    }

    func testChangingToAURLCancelsThePendingQuery() async {
        let client = RecordingSuggestionClient()
        let (model, _) = makeModel(initialURL: nil, suggestions: client, suggestionDebounce: .zero)
        model.addressText = "hello"
        model.refreshSuggestions(isEditing: true)
        // Still on the main actor, so the first request has not started.
        // Replacing it with a URL must cancel it before any request leaves.
        model.addressText = "https://secret.example/path"
        model.refreshSuggestions(isEditing: true)
        for _ in 0..<10 {
            await Task.yield()
        }

        XCTAssertTrue(client.requested.isEmpty)
        XCTAssertTrue(model.suggestions.isEmpty)
    }

    func testSuggestionFailureShowsNoList() async {
        let client = RecordingSuggestionClient()
        client.error = URLError(.notConnectedToInternet)
        let (model, _) = makeModel(initialURL: nil, suggestions: client)
        model.addressText = "hello"
        model.refreshSuggestions(isEditing: true)
        await model.waitForSuggestions()

        XCTAssertEqual(client.requested.count, 1)
        XCTAssertTrue(model.suggestions.isEmpty)
    }

    func testCustomEngineDoesNotRequestSuggestions() async {
        let client = RecordingSuggestionClient()
        let engine = FakeSearchEngine()
        engine.current = ZenCompanion.SearchEngine(
            id: "kagi",
            displayName: "Kagi",
            template: "https://kagi.com/search?q={query}",
            isBuiltIn: false
        )
        let (model, _) = makeModel(initialURL: nil, engine: engine, suggestions: client)
        model.addressText = "hello"
        model.refreshSuggestions(isEditing: true)
        await model.waitForSuggestions()

        XCTAssertTrue(client.requested.isEmpty)
    }

    func testClosedFieldDoesNotRequestSuggestions() async {
        let client = RecordingSuggestionClient()
        let (model, _) = makeModel(initialURL: nil, suggestions: client)
        model.addressText = "hello"
        model.refreshSuggestions(isEditing: false)
        await model.waitForSuggestions()

        XCTAssertTrue(client.requested.isEmpty)
    }

    // MARK: - Bookmarks

    /// The sheet starts from the page's title and the last place a bookmark
    /// went; its ✓ saves there and marks the page as saved.
    func testTheSheetSavesTheBookmarkWhereTheLastOneWent() async {
        let bookmarks = FakeBookmarks()
        let (model, _) = makeModel(
            initialURL: URL(string: "https://example.com/page")!,
            bookmarks: bookmarks
        )
        model.refreshBookmarkState()
        XCTAssertTrue(model.canBookmarkPage)
        XCTAssertTrue(model.offersBookmarks)
        XCTAssertFalse(model.isBookmarked)

        let draft = try! XCTUnwrap(model.makeBookmarkDraft())
        XCTAssertNil(draft.existing)
        XCTAssertEqual(draft.url, "https://example.com/page")
        XCTAssertEqual(draft.destination, ZenCompanion.BookmarkDestination(source: .local))

        let error = await model.commitBookmark(draft)
        XCTAssertNil(error)
        XCTAssertTrue(model.isBookmarked)
        XCTAssertEqual(bookmarks.saved, ["https://example.com/page"])
        XCTAssertTrue(bookmarks.removed.isEmpty, "Save never removes")
    }

    func testABookmarkFailureReturnsTheErrorAndLeavesThePageUnsaved() async {
        let bookmarks = FakeBookmarks()
        bookmarks.failSave = true
        let (model, _) = makeModel(
            initialURL: URL(string: "https://example.com/page")!,
            bookmarks: bookmarks
        )

        let draft = try! XCTUnwrap(model.makeBookmarkDraft())
        let error = await model.commitBookmark(draft)

        XCTAssertEqual(error, String(localized: "bookmark.zen_read_only"))
        XCTAssertFalse(model.isBookmarked)
        XCTAssertFalse(model.bookmarkBusy)
    }

    /// A saved page opens the sheet at its place; picking another one moves
    /// the bookmark there instead of saving it twice.
    func testPickingAnotherPlaceForASavedPageMovesIt() async {
        let bookmarks = FakeBookmarks()
        bookmarks.sources = [.local, .zen]
        let (model, _) = makeModel(
            initialURL: URL(string: "https://example.com/page")!,
            bookmarks: bookmarks
        )
        let first = try! XCTUnwrap(model.makeBookmarkDraft())
        _ = await model.commitBookmark(first)

        var draft = try! XCTUnwrap(model.makeBookmarkDraft())
        XCTAssertEqual(draft.existing, ZenCompanion.BookmarkDestination(source: .local))
        draft.destination = ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work")
        let error = await model.commitBookmark(draft)

        XCTAssertNil(error)
        XCTAssertEqual(bookmarks.saved.count, 1)
        XCTAssertEqual(bookmarks.moves.count, 1)
        XCTAssertEqual(bookmarks.moves.first?.to, ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"))
        XCTAssertEqual(model.bookmarkDestination, ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"))
    }

    func testAnEditedTitleIsWhatGetsSaved() async {
        let bookmarks = FakeBookmarks()
        let (model, _) = makeModel(
            initialURL: URL(string: "https://example.com/page")!,
            bookmarks: bookmarks
        )
        var draft = try! XCTUnwrap(model.makeBookmarkDraft())
        draft.title = "  My page  "
        _ = await model.commitBookmark(draft)
        XCTAssertEqual(bookmarks.savedTitles, ["My page"])
    }

    /// A saved page's draft keeps the title it was saved with: the sheet
    /// cannot edit it, and a cross-source move must not rename it.
    func testAnExistingBookmarkKeepsItsSavedTitle() async {
        let bookmarks = FakeBookmarks()
        let url = "https://example.com/page"
        bookmarks.places[url] = ZenCompanion.BookmarkDestination(source: .local)
        bookmarks.trees[.local] = [
            ZenCompanion.BookmarkNode(id: "b1", kind: .bookmark, title: "My research", url: url)
        ]
        let (model, _) = makeModel(initialURL: URL(string: url)!, bookmarks: bookmarks)
        model.pageTitle = "Welcome"

        let draft = try! XCTUnwrap(model.makeBookmarkDraft())

        XCTAssertEqual(draft.existing, ZenCompanion.BookmarkDestination(source: .local))
        XCTAssertEqual(draft.title, "My research")
    }

    /// The cache missed the page but the destination source already had it:
    /// the ✓ puts that copy in the chosen folder instead of confirming a
    /// place it never reached.
    func testAnAlreadySavedPageIsMovedToTheChosenFolder() async {
        let bookmarks = FakeBookmarks()
        let url = "https://example.com/page"
        bookmarks.sources = [.local, .zen]
        bookmarks.saveResult = .alreadySaved
        bookmarks.places[url] = ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-other")
        bookmarks.unseenBeforeSave = [url]
        let (model, _) = makeModel(initialURL: URL(string: url)!, bookmarks: bookmarks)

        var draft = try! XCTUnwrap(model.makeBookmarkDraft())
        XCTAssertNil(draft.existing, "the cache did not know the page yet")
        draft.destination = ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work")
        let error = await model.commitBookmark(draft)

        XCTAssertNil(error)
        // The placement is resolved from the source (and moved when needed),
        // never reported from the cached place.
        XCTAssertEqual(bookmarks.confirmations, [ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work")])
        XCTAssertTrue(bookmarks.moves.isEmpty)
        XCTAssertEqual(model.bookmarkDestination, ZenCompanion.BookmarkDestination(source: .zen, folderId: "f-work"))
    }

    /// A matching place is confirmed against the source, never assumed: the
    /// cached tree can show a folder the record is not stored in.
    func testAMatchingPlaceIsConfirmedNotSkipped() async {
        let bookmarks = FakeBookmarks()
        let url = "https://example.com/page"
        bookmarks.places[url] = ZenCompanion.BookmarkDestination(source: .local, folderId: "f-1")
        bookmarks.trees[.local] = [
            ZenCompanion.BookmarkNode(id: "f-1", kind: .folder, title: "Reading")
        ]
        let (model, _) = makeModel(initialURL: URL(string: url)!, bookmarks: bookmarks)

        let draft = try! XCTUnwrap(model.makeBookmarkDraft())
        XCTAssertEqual(draft.existing, draft.destination)
        let error = await model.commitBookmark(draft)

        XCTAssertNil(error)
        XCTAssertEqual(bookmarks.confirmations, [draft.destination])
        XCTAssertTrue(bookmarks.moves.isEmpty, "a matching place is not moved")
    }

    /// The confirmation fails (the copy is gone): the sheet stays open.
    func testAFailedConfirmationKeepsTheSheetOpen() async {
        let bookmarks = FakeBookmarks()
        let url = "https://example.com/page"
        bookmarks.places[url] = ZenCompanion.BookmarkDestination(source: .local)
        bookmarks.failConfirmation = true
        let (model, _) = makeModel(initialURL: URL(string: url)!, bookmarks: bookmarks)

        let draft = try! XCTUnwrap(model.makeBookmarkDraft())
        let error = await model.commitBookmark(draft)

        XCTAssertNotNil(error)
    }

    /// Save can open before the bookmarks page ever cached Zen: the draft reads
    /// the folders once instead of offering only the root.
    func testTheDraftLoadsZenFoldersWhenNothingIsCached() async {
        let bookmarks = FakeBookmarks()
        bookmarks.sources = [.zen]
        bookmarks.fetchedTrees[.zen] = [
            ZenCompanion.BookmarkNode(id: "f-work", kind: .folder, title: "Work")
        ]
        let (model, _) = makeModel(
            initialURL: URL(string: "https://example.com/page")!,
            bookmarks: bookmarks
        )

        let draft = await model.prepareBookmarkDraft()

        XCTAssertEqual(bookmarks.zenTreeRefreshes, 1)
        XCTAssertEqual(draft?.trees[.zen]?.map(\.id), ["f-work"])
    }

    func testNoSourceOnMeansNoBookmarkSheet() {
        let bookmarks = FakeBookmarks()
        bookmarks.sources = []
        let (model, _) = makeModel(
            initialURL: URL(string: "https://example.com/page")!,
            bookmarks: bookmarks
        )
        model.refreshBookmarkState()

        XCTAssertFalse(model.offersBookmarks)
        XCTAssertNil(model.makeBookmarkDraft())
        XCTAssertTrue(bookmarks.saved.isEmpty)
    }

    /// A page that is not http(s), or one that failed to load, has nothing the
    /// bookmark actions could act on.
    func testTheSaveTileIsOffForANonWebPage() {
        let (model, _) = makeModel(initialURL: URL(string: "about:blank")!)
        XCTAssertFalse(model.canBookmarkPage)
    }
}

// MARK: - Fakes

@MainActor
private final class FakeBookmarks: ZenCompanion.BrowserBookmarksProviding {
    nonisolated init() {}

    var sources: [ZenCompanion.BookmarksSource] = [.local]
    var saveResult: ZenCompanion.BookmarkSaveResult = .saved
    var failSave = false
    var failRemove = false
    /// The pages the sources hold; the fake cache the sheet reads.
    var places: [String: ZenCompanion.BookmarkDestination] = [:]
    /// Pages that exist remotely but not in the cached tree yet.
    var unseenBeforeSave: Set<String> = []
    /// Each source's tree, for the draft's title and folder list.
    var trees: [ZenCompanion.BookmarksSource: [ZenCompanion.BookmarkNode]] = [:]
    private(set) var saved: [String] = []
    private(set) var savedTitles: [String] = []
    private(set) var removed: [String] = []
    private(set) var moves: [(from: ZenCompanion.BookmarkDestination, to: ZenCompanion.BookmarkDestination)] = []

    func effectiveSources() -> [ZenCompanion.BookmarksSource] { sources }

    func destination(of url: String, in source: ZenCompanion.BookmarksSource) -> ZenCompanion.BookmarkDestination? {
        guard !unseenBeforeSave.contains(url) else { return nil }
        guard let place = places[url], place.source == source else { return nil }
        return place
    }

    func defaultDestination() -> ZenCompanion.BookmarkDestination? { sources.first.map { ZenCompanion.BookmarkDestination(source: $0) } }

    func save(url: String, title: String, to destination: ZenCompanion.BookmarkDestination) async throws -> ZenCompanion.BookmarkSaveResult {
        if failSave { throw ZenCompanion.BookmarksSyncError.readOnly }
        saved.append(url)
        savedTitles.append(title)
        if saveResult == .alreadySaved {
            // The write's refresh fills the cache; the place itself is older.
            unseenBeforeSave.remove(url)
        } else {
            places[url] = destination
        }
        return saveResult
    }

    func remove(url: String, from source: ZenCompanion.BookmarksSource) async throws -> Bool {
        if failRemove { throw ZenCompanion.BookmarksSyncError.readOnly }
        guard places[url]?.source == source else { return false }
        removed.append(url)
        places[url] = nil
        return true
    }

    func move(url: String, title: String, from: ZenCompanion.BookmarkDestination, to: ZenCompanion.BookmarkDestination) async throws {
        moves.append((from, to))
        places[url] = to
    }

    func tree(for source: ZenCompanion.BookmarksSource) -> [ZenCompanion.BookmarkNode] { trees[source] ?? [] }

    /// Trees the network read fills in when the cache had none.
    var fetchedTrees: [ZenCompanion.BookmarksSource: [ZenCompanion.BookmarkNode]] = [:]
    private(set) var zenTreeRefreshes = 0
    /// Places whose placement the sheet confirmed rather than moved to.
    private(set) var confirmations: [ZenCompanion.BookmarkDestination] = []
    var failConfirmation = false

    @discardableResult
    func refreshZenTree() async -> Bool {
        zenTreeRefreshes += 1
        for (source, tree) in fetchedTrees { trees[source] = tree }
        return !fetchedTrees.isEmpty
    }

    func confirmPlacement(url: String, to destination: ZenCompanion.BookmarkDestination) async throws {
        if failConfirmation { throw ZenCompanion.BookmarksSyncError.notFound }
        confirmations.append(destination)
        places[url] = destination
    }
}

@MainActor
private final class FakePinWriter: PinWriting {
    nonisolated init() {}

    struct Saved {
        let url: URL
        let title: String
        let spaceId: String
        let folderId: String?
        let kind: ZenCompanion.SaveKind
    }

    private(set) var saved: [Saved] = []
    /// Outcome returned to the model; defaults to a successful pinned save.
    var result: ZenCompanion.AddTabOutcome = ZenCompanion.AddTabOutcome.pinned(recordId: "pin-id")
    /// When set, the write throws this instead of returning `result`.
    var error: Error?

    @discardableResult
    func addTab(
        url: URL,
        title: String,
        to spaceId: String,
        folderId: String?,
        kind: ZenCompanion.SaveKind
    ) async throws -> ZenCompanion.AddTabOutcome {
        saved.append(Saved(url: url, title: title, spaceId: spaceId, folderId: folderId, kind: kind))
        if let error { throw error }
        return result
    }
}

@MainActor
private final class FakeURLOpener: URLOpening {
    private(set) var opened: [URL] = []

    func open(_ url: URL) { opened.append(url) }
}

@MainActor
private final class FakeSearchEngine: SearchEngineProviding {
    nonisolated init() {}

    var current: ZenCompanion.SearchEngine = .duckDuckGo
    var custom: [ZenCompanion.SearchEngine] = []
}

final class RecordingSuggestionClient: SearchSuggestionFetching, @unchecked Sendable {
    private let lock = NSLock()
    private var urls: [URL] = []
    var body = Data("[]".utf8)
    var error: Error?

    var requested: [URL] {
        lock.lock()
        defer { lock.unlock() }
        return urls
    }

    func fetch(_ url: URL) async throws -> Data {
        lock.lock()
        urls.append(url)
        let failure = error
        let payload = body
        lock.unlock()
        if let failure { throw failure }
        return payload
    }
}

@MainActor
private final class FakeHaptics: HapticsPlaying {
    private(set) var pinSuccesses = 0
    private(set) var selectionChanges = 0
    private(set) var mediumImpacts = 0

    func pinSucceeded() { pinSuccesses += 1 }
    func selectionChanged() { selectionChanges += 1 }
    func mediumImpact() { mediumImpacts += 1 }
}

private final class FakeWebView: WKWebView {
    var stubbedURL: URL?
    var stubbedCanGoBack = false
    var stubbedIsLoading = false
    private(set) var loaded: [URL] = []
    private(set) var wentBack = 0
    private(set) var reloads = 0

    override var url: URL? { stubbedURL }
    override var canGoBack: Bool { stubbedCanGoBack }
    override var isLoading: Bool { stubbedIsLoading }

    override func load(_ request: URLRequest) -> WKNavigation? {
        if let url = request.url { loaded.append(url) }
        return nil
    }

    override func goBack() -> WKNavigation? {
        wentBack += 1
        return nil
    }

    override func reload() -> WKNavigation? {
        reloads += 1
        return nil
    }
}

/// The address field wraps a long address, but keeps it one line of text.
@MainActor
final class AddressFieldWrappingTests: XCTestCase {
    func testALineMayOnlyEndAtASpace() {
        let text = "https://m.youtube.com/watch?v=x30_deipx-w " as NSString
        XCTAssertTrue(AddressTextView.allowsBreak(before: 0, in: text))
        // Not after the "?", the "-" or the "/": the address runs on.
        let question = text.range(of: "?").location
        XCTAssertFalse(AddressTextView.allowsBreak(before: question + 1, in: text))
        let dash = text.range(of: "-").location
        XCTAssertFalse(AddressTextView.allowsBreak(before: dash + 1, in: text))
        // After the trailing space it may.
        XCTAssertTrue(AddressTextView.allowsBreak(before: text.length, in: text))
    }

    func testAnEmojiIsNoSpace() {
        let text = "a😀b" as NSString
        XCTAssertFalse(AddressTextView.allowsBreak(before: text.length - 1, in: text))
    }

    func testPastedLineBreaksBecomeSpaces() {
        XCTAssertEqual(AddressTextView.singleLine("a\nb\r\nc"), "a b c")
    }

    func testTypedSearchSuggestionReadsAsText() {
        let row = AddressSuggestion.typed("tara browser", isAddress: false)
        XCTAssertEqual(row.text, "Search for \"tara browser\"")
    }
}
