package de.kjell.zencompanion

import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.ui.browser.translation.LanguageDetecting
import de.kjell.zencompanion.ui.browser.translation.LanguagePacks
import de.kjell.zencompanion.ui.browser.translation.PageTextTranslating
import de.kjell.zencompanion.ui.browser.translation.PageTitleReports
import de.kjell.zencompanion.ui.browser.translation.PageTranslationCache
import de.kjell.zencompanion.ui.browser.translation.PageTranslationFailure
import de.kjell.zencompanion.ui.browser.translation.PageTranslationDownloadTimeoutMs
import de.kjell.zencompanion.ui.browser.translation.PageTranslationMaxEngineCalls
import de.kjell.zencompanion.ui.browser.translation.PageTranslationMaxInFlight
import de.kjell.zencompanion.ui.browser.translation.PageTranslationMaxRequestTexts
import de.kjell.zencompanion.ui.browser.translation.PageTranslationMaxText
import de.kjell.zencompanion.ui.browser.translation.PageTranslationMessage
import de.kjell.zencompanion.ui.browser.translation.PageTranslationPrepared
import de.kjell.zencompanion.ui.browser.translation.PageTranslationScripting
import de.kjell.zencompanion.ui.browser.translation.PageTranslationState
import de.kjell.zencompanion.ui.browser.translation.PageTranslationTrigger
import de.kjell.zencompanion.ui.browser.translation.PageTranslator
import de.kjell.zencompanion.ui.browser.translation.SiteRuleAction
import de.kjell.zencompanion.ui.browser.translation.TranslationDownloadPrompts
import de.kjell.zencompanion.ui.browser.translation.parsePageTranslationMessage
import de.kjell.zencompanion.ui.browser.translation.parsePageTranslationPrepared
import de.kjell.zencompanion.ui.browser.translation.siteRuleAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The translation state machine on its own: a fake page script, a fake engine,
 * fake language packs and a fake detector. The WebView and ML Kit sit behind
 * the interfaces, so nothing of either is needed here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PageTranslatorTests {

    // MARK: - Starting a run

    @Test
    fun aTapReadsThePageAndStartsARun() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())

        translator.translate()
        advanceUntilIdle()

        assertEquals(1, bridge.prepares)
        assertEquals(listOf(1), bridge.begins)
        // Two requests at most, as iOS and Firefox do: ML Kit works one text
        // after another, so a bigger queue only delays what is on screen.
        assertEquals(2, PageTranslationMaxInFlight)
        assertEquals(PageTranslationMaxInFlight, bridge.maxInFlight)
        assertEquals(PageTranslationState.Translating, translator.state.value)
    }

    @Test
    fun aPageThatCannotBeReadFails() = runTest {
        val bridge = FakeBridge().apply { prepareFails = true }
        val translator = pageTranslator(bridge, FakeEngine())

        translator.translate()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertTrue(bridge.begins.isEmpty())
        assertEquals(1, bridge.restores)
    }

    @Test
    fun aRunThatCannotBeginFails() = runTest {
        val bridge = FakeBridge().apply { beginFails = true }
        val translator = pageTranslator(bridge, FakeEngine())

        translator.translate()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertEquals(1, bridge.restores)
    }

    // MARK: - Requests

    @Test
    fun aRequestIsDeliveredAsTranslatedItems() = runTest {
        val bridge = FakeBridge()
        val engine = FakeEngine()
        val translator = pageTranslator(bridge, engine)
        translator.translate()
        advanceUntilIdle()

        translator.translateRequest(1, 1, listOf("Hello", "World"))
        advanceUntilIdle()

        val delivery = bridge.delivers.single()
        assertEquals(1, delivery.run)
        assertEquals(1, delivery.request)
        assertEquals(listOf(0 to "T:Hello", 1 to "T:World"), delivery.items)
    }

    @Test
    fun answersThatFinishTogetherAreDeliveredInOneWrite() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.translateRequest(1, 1, (1..5).map { "text $it" })
        advanceUntilIdle()

        // All five were already answered when the main thread got to the page.
        assertEquals(1, bridge.delivers.size)
        assertEquals(5, bridge.delivers.single().items.size)
    }

    @Test
    fun anItemTheEngineCannotTranslateIsAnsweredWithNull() = runTest {
        val bridge = FakeBridge()
        val engine = FakeEngine(failFor = { it == "bad" })
        val translator = pageTranslator(bridge, engine)
        translator.translate()
        advanceUntilIdle()

        translator.translateRequest(1, 1, listOf("good", "bad"))
        advanceUntilIdle()

        assertEquals(listOf(0 to "T:good", 1 to null), bridge.delivers.single().items)
    }

    @Test
    fun aWriteThePageDoesNotTakeFailsTheRunAndRestoresThePage() = runTest {
        // The answers are the only copy: without ending the run the script
        // would keep those units in flight and wait for them for ever.
        val bridge = FakeBridge().apply { deliverFails = true }
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertEquals(1, bridge.restores)
    }

    @Test
    fun aWriteThePageDoesNotTakeLeavesAnAutomaticRunQuiet() = runTest {
        val bridge = FakeBridge().apply { deliverFails = true }
        val translator = pageTranslator(bridge, FakeEngine())
        translator.autoTranslate()
        advanceUntilIdle()

        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, bridge.restores)
    }

    @Test
    fun aRepeatedRequestIdIsIgnoredButOneOverTheBudgetWaits() = runTest {
        val bridge = FakeBridge()
        val engine = FakeEngine()
        val translator = pageTranslator(bridge, engine)
        translator.translate()
        advanceUntilIdle()

        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        bridge.deliverGates[1] = first
        bridge.deliverGates[2] = second

        // A repeated id is the page asking for the same work twice: only the
        // original text reaches the engine.
        translator.translateRequest(1, 1, listOf("one"))
        translator.translateRequest(1, 1, listOf("again"))
        advanceUntilIdle()
        assertEquals(listOf("one"), engine.calls)

        // Both slots are taken now. The page counts a third request as open as
        // soon as it frees one of its own, a moment before this side does, so
        // it has to wait for a slot instead of being dropped: a request that
        // is never answered leaves its units in flight for ever and the menu
        // on "Cancel translation" for the rest of the page's life.
        translator.translateRequest(1, 2, listOf("two"))
        translator.translateRequest(1, 3, listOf("three"))
        advanceUntilIdle()

        assertTrue(bridge.delivers.isEmpty())
        assertEquals(listOf("one", "two"), engine.calls)

        // The first request finishes: its slot lets the waiting one in, while
        // the second is still outstanding.
        first.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(1, 3), bridge.delivers.map { it.request })

        translator.translateRequest(1, 4, listOf("four"))
        advanceUntilIdle()
        assertEquals(listOf(1, 3, 4), bridge.delivers.map { it.request })

        second.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(1, 3, 4, 2), bridge.delivers.map { it.request })
        // The repeated id never reached the engine.
        assertEquals(listOf("one", "two", "three", "four"), engine.calls)
    }

    @Test
    fun aMessageOfAnotherRunIsIgnored() = runTest {
        val bridge = FakeBridge()
        val engine = FakeEngine()
        val translator = pageTranslator(bridge, engine)
        translator.translate()
        advanceUntilIdle()

        translator.translateRequest(99, 1, listOf("Hello"))
        advanceUntilIdle()

        assertTrue(bridge.delivers.isEmpty())
        assertTrue(engine.calls.isEmpty())
    }

    @Test
    fun fourEngineCallsRunAtOnceAtMost() = runTest {
        val engine = FakeEngine(suspendEachCall = true)
        val translator = pageTranslator(FakeBridge(), engine)
        translator.translate()
        advanceUntilIdle()

        translator.translateRequest(1, 1, (1..10).map { "text $it" })
        advanceUntilIdle()

        // The translator keeps its own queue of four in front of ML Kit; the
        // page only ever has two requests outstanding.
        assertEquals(PageTranslationMaxEngineCalls, engine.mostInFlight)
        assertEquals(10, engine.calls.size)
    }

    // MARK: - Ready

    @Test
    fun readyStopsTheSpinner() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.translationReady(1, 3, 0)

        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(0, bridge.restores)
    }

    @Test
    fun readyOfAnOlderRunIsIgnored() = runTest {
        val translator = pageTranslator(FakeBridge(), FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.translationReady(2, 3, 0)

        assertEquals(PageTranslationState.Translating, translator.state.value)
    }

    @Test
    fun aReadyWithNoTranslatedTextAndFailuresShowsTheFailureAndRestores() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.translationReady(1, 0, 2)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertEquals(1, bridge.restores)
        // The run is over: its requests are not answered any more.
        translator.translateRequest(1, 2, listOf("late"))
        advanceUntilIdle()
        assertTrue(bridge.delivers.isEmpty())
    }

    @Test
    fun anAutomaticPageThatFailsStaysQuiet() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.autoTranslate()
        advanceUntilIdle()

        translator.translationReady(1, 0, 2)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, bridge.restores)
    }

    @Test
    fun textAfterTheFirstPaintIsStillTranslated() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()
        translator.translationReady(1, 1, 0)

        translator.translateRequest(1, 2, listOf("Scrolled in"))
        advanceUntilIdle()

        assertEquals(listOf(0 to "T:Scrolled in"), bridge.delivers.single().items)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun showOriginalRestoresWhatWasTranslatedWhileScrolling() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()
        // The first paint is done and the menu offers "Show original".
        translator.translateRequest(1, 1, listOf("On screen"))
        advanceUntilIdle()
        translator.translationReady(1, 1, 0)
        assertEquals(PageTranslationState.Translated, translator.state.value)

        // A lazy batch while scrolling writes more text into the page.
        translator.translateRequest(1, 2, listOf("Scrolled in"))
        advanceUntilIdle()
        assertEquals(2, bridge.delivers.size)

        // Show original is the page's own undo: it takes back every write of
        // the run, including the one from the lazy batch.
        translator.showOriginal()
        advanceUntilIdle()

        assertEquals(1, bridge.restores)
        assertEquals(PageTranslationState.Idle, translator.state.value)
        translator.translateRequest(1, 3, listOf("late"))
        advanceUntilIdle()
        assertEquals(2, bridge.delivers.size)
    }

    // MARK: - Show original

    @Test
    fun showOriginalRestoresThePageAndEndsTheRun() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.showOriginal()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, bridge.restores)
        translator.translateRequest(1, 1, listOf("late"))
        advanceUntilIdle()
        assertTrue(bridge.delivers.isEmpty())
    }

    @Test
    fun showOriginalKeepsTheOfferWhenTheUndoFails() = runTest {
        val bridge = FakeBridge().apply { restoreFails = true }
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        translator.showOriginal()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(1, bridge.restores)
    }

    @Test
    fun aRunThatNeverWroteGoesIdleEvenWhenTheUndoFails() = runTest {
        val bridge = FakeBridge().apply { restoreFails = true }
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.showOriginal()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    @Test
    fun aFailedUndoAfterOneThatWorkedDoesNotClaimTextThatIsGone() = runTest {
        val gate = CompletableDeferred<Unit>()
        val bridge = FakeBridge().apply {
            restoreGate = gate
            // The first undo puts the page's own text back, the second fails.
            failingRestores += 2
        }
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        // Two taps of "Show original" before the first undo comes back: both
        // record that the page may hold translated text.
        translator.showOriginal()
        advanceUntilIdle()
        translator.showOriginal()
        advanceUntilIdle()

        gate.complete(Unit)
        advanceUntilIdle()

        // The undo that worked left nothing translated, so the one that failed
        // finds no text to keep "Show original" for.
        assertEquals(2, bridge.restores)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    // MARK: - A new document

    @Test
    fun aStaleUndoDoesNotClearTheUndoOfANewerWrite() = runTest {
        val gate = CompletableDeferred<Unit>()
        val bridge = FakeBridge().apply { restoreGate = gate }
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.translationReady(1, 1, 0)

        // Show original starts an undo that is still in flight...
        translator.showOriginal()
        advanceUntilIdle()
        // ...while a new run writes into the same page.
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(bridge.begins.last(), 1, listOf("World"))
        advanceUntilIdle()

        // The old undo lands after that write: the page holds the new text, so
        // the offer has to stay.
        gate.complete(Unit)
        advanceUntilIdle()

        bridge.restoreGate = null
        bridge.restoreFails = true
        translator.showOriginal()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    /** An undo of the document before must not end the state a newer document's run owns. */
    @Test
    fun anUndoOfTheOldDocumentDoesNotEndTheNewDocumentsRun() = runTest {
        val gate = CompletableDeferred<Unit>()
        val bridge = FakeBridge().apply { restoreGate = gate }
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        // The first document's undo is still in flight...
        translator.showOriginal()
        advanceUntilIdle()
        // ...while the next document takes the page and starts a run of its
        // own, which reports that it wrote nothing and settles as translated.
        translator.reset(host = "example.com")
        translator.translate()
        advanceUntilIdle()
        translator.translationReady(bridge.begins.last(), 0, 0)
        assertEquals(PageTranslationState.Translated, translator.state.value)

        // The old undo lands: the new document's state is not its to change.
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aNewDocumentResetsEverything() = runTest {
        val bridge = FakeBridge()
        val engine = FakeEngine()
        val translator = pageTranslator(bridge, engine)
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        translator.reset()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, bridge.documentChanges)
        // The old run's messages and answers go nowhere.
        translator.translateRequest(1, 2, listOf("late"))
        advanceUntilIdle()
        assertEquals(1, bridge.delivers.size)
        assertTrue(bridge.restores == 0)

        // The next document gets a run of its own.
        translator.translate()
        advanceUntilIdle()
        assertEquals(2, bridge.begins.size)
        assertTrue(bridge.begins.last() > bridge.begins.first())
    }

    @Test
    fun aResetWhileThePageIsStillBeingReadDropsTheRun() = runTest {
        val gate = CompletableDeferred<Unit>()
        val bridge = FakeBridge().apply { prepareGate = gate }
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.reset()
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(bridge.begins.isEmpty())
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    // MARK: - Language

    @Test
    fun aPageAlreadyInTheTargetLanguageIsLeftAlone() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), detecting = FakeDetecting("de"), target = "de")

        translator.translate()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.SAME_LANGUAGE), translator.state.value)
        assertTrue(bridge.begins.isEmpty())
    }

    @Test
    fun automaticTranslationOfASameLanguagePageStaysQuiet() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), detecting = FakeDetecting("de"), target = "de")

        translator.autoTranslate()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        // The page was read and judged, not skipped: the run really compared
        // the languages and stopped before the script started.
        assertEquals(1, bridge.prepares)
        assertTrue(bridge.begins.isEmpty())
    }

    @Test
    fun anUnknownLanguageFails() = runTest {
        val bridge = FakeBridge().apply { prepared = PageTranslationPrepared(lang = null, sample = "") }
        val translator = pageTranslator(bridge, FakeEngine(), detecting = FakeDetecting(null))

        translator.translate()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.UNKNOWN_LANGUAGE), translator.state.value)
    }

    @Test
    fun aLanguageTheEngineDoesNotHaveFails() = runTest {
        val bridge = FakeBridge().apply { prepared = PageTranslationPrepared("xx", "Some text") }
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            detecting = FakeDetecting("xx"),
            supportsLanguage = { it != "xx" },
        )

        translator.translate()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.UNSUPPORTED_PAIR), translator.state.value)
    }

    @Test
    fun aLanguageIdThatIsNotReadyYetIsAskedAgain() = runTest {
        // The page names no language of its own, so only the detector can say
        // what it is: without the retry the run would end as unknown.
        val bridge = FakeBridge().apply { prepared = PageTranslationPrepared(null, "Some text") }
        val detecting = FlakyDetecting(failures = 1, result = "en")
        val translator = pageTranslator(bridge, FakeEngine(), detecting = detecting)

        translator.translate()
        advanceUntilIdle()

        assertEquals(listOf(1), bridge.begins)
        assertEquals(2, detecting.calls)
    }

    @Test
    fun aLanguageIdThatKeepsFailingEndsUnknown() = runTest {
        val bridge = FakeBridge().apply { prepared = PageTranslationPrepared(null, "Some text") }
        val translator = pageTranslator(bridge, FakeEngine(), detecting = FlakyDetecting(failures = 2, result = "en"))

        translator.translate()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.UNKNOWN_LANGUAGE), translator.state.value)
    }

    @Test
    fun aPageThatNamesItsLanguageIsReadWithoutWaitingForTheDetector() = runTest {
        val bridge = FakeBridge().apply { prepared = PageTranslationPrepared("nl", "Some text") }
        val detecting = FlakyDetecting(failures = 2, result = "nl")
        val translator = pageTranslator(bridge, FakeEngine(), detecting = detecting)

        translator.translate()
        advanceUntilIdle()

        // The page's own `lang` is enough: the run starts on the first read of
        // the text instead of waiting out a model that is not here yet.
        assertEquals(listOf(1), bridge.begins)
        assertEquals(1, detecting.calls)
    }

    // MARK: - Downloading the models

    @Test
    fun anAutomaticPageInTheBackgroundWaitsForItsTurn() = runTest {
        var active = false
        val bridge = FakeBridge()
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            packs = FakePacks(downloaded = false),
            isActive = { active },
        )

        translator.autoTranslate()
        advanceUntilIdle()
        assertTrue(bridge.begins.isEmpty())
        assertTrue(translator.state.value !is PageTranslationState.NeedsDownload)

        // The tab comes on screen: now the question may be asked.
        active = true
        translator.pageBecameActive(PageTranslationTrigger.RULES)
        advanceUntilIdle()

        assertEquals(
            PageTranslationState.NeedsDownload("en", "de"),
            translator.state.value,
        )
    }

    @Test
    fun anAutomaticPageCoveredByTheOverviewWaits() = runTest {
        var visible = false
        val translator = pageTranslator(
            FakeBridge(),
            FakeEngine(),
            packs = FakePacks(downloaded = false),
            isVisible = { visible },
        )

        translator.autoTranslate()
        advanceUntilIdle()
        assertTrue(translator.state.value !is PageTranslationState.NeedsDownload)

        visible = true
        translator.pageBecameActive(PageTranslationTrigger.RULES)
        advanceUntilIdle()
        assertTrue(translator.state.value is PageTranslationState.NeedsDownload)
    }

    @Test
    fun anAutomaticPageWithCachedModelsWaitsForItsTab() = runTest {
        // Both packs are here, so nothing would ask a question: the page still
        // must not translate while the reader is looking at another tab.
        var active = false
        var visible = false
        val bridge = FakeBridge()
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            packs = FakePacks(downloaded = true),
            isActive = { active },
            isVisible = { visible },
        )

        translator.autoTranslate(allowDownloadPrompt = false)
        advanceUntilIdle()
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(bridge.begins.isEmpty())

        // The tab comes on screen: the run starts now.
        active = true
        visible = true
        translator.pageBecameActive(PageTranslationTrigger.RULES)
        advanceUntilIdle()

        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Translating, translator.state.value)
    }

    @Test
    fun anAutomaticRouteInABackgroundTabWaitsForItsTab() = runTest {
        var active = false
        var visible = false
        val bridge = FakeBridge()
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            packs = FakePacks(downloaded = true),
            isActive = { active },
            isVisible = { visible },
        )

        translator.routeChanged(trigger = PageTranslationTrigger.RULES, allowDownloadPrompt = false)
        advanceUntilIdle()
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(bridge.begins.isEmpty())

        active = true
        visible = true
        translator.pageBecameActive(PageTranslationTrigger.RULES)
        advanceUntilIdle()

        assertEquals(1, bridge.begins.size)
    }

    @Test
    fun aTapAsksForTheDownloadEvenInTheBackground() = runTest {
        val translator = pageTranslator(
            FakeBridge(),
            FakeEngine(),
            packs = FakePacks(downloaded = false),
            isActive = { false },
            isVisible = { false },
        )

        translator.translate()
        advanceUntilIdle()

        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)
    }

    @Test
    fun aDeclinedDownloadIsNotAskedAgainAutomaticallyButAskedOnATap() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), packs = FakePacks(downloaded = false))

        translator.autoTranslate()
        advanceUntilIdle()
        assertTrue(translator.state.value is PageTranslationState.NeedsDownload)
        translator.cancelDownload()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Idle, translator.state.value)

        // The automatic run was already told no for this pair: it stays quiet.
        translator.autoTranslate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(translator.state.value !is PageTranslationState.NeedsDownload)

        // A tap of the reader's own always asks.
        translator.translate()
        advanceUntilIdle()
        assertTrue(translator.state.value is PageTranslationState.NeedsDownload)
    }

    @Test
    fun aDownloadWithNoNetworkEndsAsAFailedRun() = runTest {
        // The packs refuse at once when the phone has no usable network, so the
        // run ends without the long safety timeout ever coming into play.
        val bridge = FakeBridge()
        val packs = FakePacks(downloaded = false, downloadFails = true)
        val translator = pageTranslator(bridge, FakeEngine(), packs = packs)
        translator.translate()
        advanceUntilIdle()

        translator.confirmDownload()
        advanceUntilIdle()

        assertTrue(bridge.begins.isEmpty())
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertEquals(1, bridge.restores)
    }

    @Test
    fun aDownloadThatNeverCompletesEndsAsAFailedRun() = runTest {
        // Offline, ML Kit's download task can stay pending for ever: the run
        // must end anyway, and the page must be left alone.
        val packs = FakePacks(downloaded = false, downloadGate = CompletableDeferred())
        val bridge = FakeBridge()
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            packs = packs,
            downloadTimeoutMs = 15_000L,
        )
        translator.translate()
        advanceUntilIdle()

        translator.confirmDownload()
        advanceUntilIdle()

        assertEquals(listOf("en"), packs.downloads)
        assertTrue(bridge.begins.isEmpty())
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertEquals(1, bridge.restores)
    }

    @Test
    fun confirmingTheDownloadStartsTheRun() = runTest {
        val bridge = FakeBridge()
        val packs = FakePacks(downloaded = false)
        val translator = pageTranslator(bridge, FakeEngine(), packs = packs)
        translator.translate()
        advanceUntilIdle()

        translator.confirmDownload()
        advanceUntilIdle()

        assertEquals(listOf("en", "de"), packs.downloads)
        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Translating, translator.state.value)
    }

    @Test
    fun aDownloadTheRunEndedDoesNotStartTheSecondPack() = runTest {
        val gate = CompletableDeferred<Unit>()
        val bridge = FakeBridge()
        val packs = FakePacks(downloaded = false, downloadGate = gate)
        val translator = pageTranslator(bridge, FakeEngine(), packs = packs)
        translator.translate()
        advanceUntilIdle()

        translator.confirmDownload()
        advanceUntilIdle()
        assertEquals(listOf("en"), packs.downloads)

        // Show original ends the run while its first pack is still coming in.
        translator.showOriginal()
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("en"), packs.downloads)
        assertTrue(bridge.begins.isEmpty())
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    @Test
    fun cancellingTheDownloadLeavesThePageAlone() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), packs = FakePacks(downloaded = false))
        translator.translate()
        advanceUntilIdle()

        translator.cancelDownload()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, bridge.restores)
        assertTrue(bridge.begins.isEmpty())
    }

    /** An automatic question the site no longer allows is taken back, not asked. */
    @Test
    fun aNeverSiteWithdrawsItsAutomaticDownloadQuestion() = runTest {
        var rule = SiteTranslationRule.DEFAULT
        val bridge = FakeBridge()
        val packs = FakePacks(downloaded = false)
        val translator = pageTranslator(bridge, FakeEngine(), packs = packs, currentSiteRule = { rule })

        translator.autoTranslate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        // Another page marks the site "Never" while this page's question waits.
        rule = SiteTranslationRule.NEVER
        translator.revalidateDownloadPrompt()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        // A tap on the withdrawn question downloads nothing.
        translator.confirmDownload()
        advanceUntilIdle()
        assertTrue(packs.downloads.isEmpty())
        assertTrue(bridge.begins.isEmpty())
    }

    /** The reader's own question is theirs to finish, whatever the site says. */
    @Test
    fun theReadersOwnDownloadQuestionStaysWhenTheSiteSaysNever() = runTest {
        var rule = SiteTranslationRule.DEFAULT
        val bridge = FakeBridge()
        val packs = FakePacks(downloaded = false)
        val translator = pageTranslator(bridge, FakeEngine(), packs = packs, currentSiteRule = { rule })

        translator.translate()
        advanceUntilIdle()
        rule = SiteTranslationRule.NEVER
        translator.revalidateDownloadPrompt()
        advanceUntilIdle()

        assertTrue(translator.state.value is PageTranslationState.NeedsDownload)
        translator.confirmDownload()
        advanceUntilIdle()

        assertEquals(listOf("en", "de"), packs.downloads)
    }

    // MARK: - Site rules

    @Test
    fun aPickedSiteRuleActsOnTheOpenPage() {
        assertEquals(SiteRuleAction.TRANSLATE, siteRuleAction(SiteTranslationRule.ALWAYS, PageTranslationState.Idle))
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.ALWAYS, PageTranslationState.Translating))
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.ALWAYS, PageTranslationState.Translated))
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, PageTranslationState.Translating),
        )
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.NEVER, PageTranslationState.Idle))
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.DEFAULT, PageTranslationState.Idle))
    }

    @Test
    fun anAutomaticRunStopsWhenTheSiteSaysNeverWhileItReads() = runTest {
        val gate = CompletableDeferred<Unit>()
        val bridge = FakeBridge().apply { prepareGate = gate }
        var rule = SiteTranslationRule.DEFAULT
        val translator = pageTranslator(bridge, FakeEngine(), currentSiteRule = { rule })

        translator.autoTranslate()
        advanceUntilIdle()
        rule = SiteTranslationRule.NEVER
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(bridge.begins.isEmpty())
    }

    @Test
    fun aTapStillTranslatesWhileTheSiteSaysNever() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), currentSiteRule = { SiteTranslationRule.NEVER })

        translator.translate()
        advanceUntilIdle()

        assertEquals(listOf(1), bridge.begins)
    }

    // MARK: - Automatic translation

    @Test
    fun automaticTranslationStaysOffAfterTheOriginalWasShown() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()
        translator.showOriginal()
        advanceUntilIdle()

        translator.autoTranslate()
        advanceUntilIdle()

        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    @Test
    fun automaticTranslationRunsOnlyFromIdle() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.autoTranslate()
        advanceUntilIdle()
        translator.translationReady(1, 1, 0)

        translator.autoTranslate()
        advanceUntilIdle()

        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aRouteInsideAnIdlePageStartsAFreshRun() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())

        translator.routeChanged(trigger = null)
        advanceUntilIdle()
        assertTrue(bridge.begins.isEmpty())

        translator.routeChanged(trigger = PageTranslationTrigger.RULES)
        advanceUntilIdle()
        assertEquals(1, bridge.begins.size)
    }

    // MARK: - Within a site

    /** Only text the page really took makes the tab remember the site. */
    @Test
    fun aRunThatOnlyBeganDoesNotRememberTheSite() = runTest {
        val host = "example.com"
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), site = { host }, siteHost = { host })
        translator.translate()
        advanceUntilIdle()

        // The script started its run, but the page took nothing yet.
        assertEquals(PageTranslationState.Translating, translator.state.value)
        assertNull(translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/next"))

        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        assertEquals(
            PageTranslationTrigger.REMEMBERED_SITE,
            translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/next"),
        )
    }

    /**
     * "Always translate" picked in the site's settings translates the open page,
     * but the rule carries the site, not the tab: set back to Default, the next
     * page stays as it is.
     */
    @Test
    fun aRuleFromTheSiteSettingsDoesNotRememberTheSite() = runTest {
        val host = "example.com"
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), site = { host }, siteHost = { host })
        translator.translateFromRule()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        assertEquals(1, bridge.delivers.size)
        assertNull(translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/next"))
    }

    /** A run the page wrote nothing for leaves the next document alone. */
    @Test
    fun aRunThatNeverWroteDoesNotRememberTheSite() = runTest {
        val host = "example.com"
        val bridge = FakeBridge()
        val engine = FakeEngine(answer = { "" })
        val translator = pageTranslator(bridge, engine, site = { host }, siteHost = { host })
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.translationReady(1, 0, 1)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        translator.reset(host = host)
        assertNull(translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/next"))
    }

    /**
     * A run the settings switch or the site's "Always translate" rule started
     * translates the page but does not make the tab continue by itself: with
     * automatic translation off, the site's next document stays as it is.
     */
    @Test
    fun anAutomaticRunDoesNotRememberTheSite() = runTest {
        val host = "example.com"
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), site = { host }, siteHost = { host })

        translator.autoTranslate()
        advanceUntilIdle()
        translator.translateRequest(bridge.begins.last(), 1, listOf("Hello"))
        advanceUntilIdle()

        translator.reset(host = host)
        assertNull(translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/next"))
    }

    /** A reload, Back or a link after a translation translates itself, as Safari does. */
    @Test
    fun aNewDocumentOfTheTranslatedSiteStartsOnItsOwn() = runTest {
        val host = "nl.wikipedia.org"
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), site = { host }, siteHost = { host })

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translating, translator.state.value)
        // The tab remembers a site only once the page took a translation.
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        translator.reset(host = host)
        assertEquals(PageTranslationState.Idle, translator.state.value)
        // The site's rule is Default and the switch in Settings is off: only the
        // page the reader translated makes this run one of its own.
        assertEquals(
            PageTranslationTrigger.REMEMBERED_SITE,
            translator.autoTrigger(
                SiteTranslationRule.DEFAULT,
                autoEnabled = false,
                url = "https://nl.wikipedia.org/wiki/Amsterdam",
            ),
        )

        translator.autoTranslate(trigger = PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()

        assertEquals(2, bridge.begins.size)
        assertEquals(PageTranslationState.Translating, translator.state.value)
        // A translation that continues the site keeps doing so for the page
        // after it.
        translator.translateRequest(bridge.begins.last(), 1, listOf("Hello"))
        advanceUntilIdle()
        translator.reset(host = host)
        assertEquals(
            PageTranslationTrigger.REMEMBERED_SITE,
            translator.autoTrigger(
                SiteTranslationRule.DEFAULT,
                autoEnabled = false,
                url = "https://nl.wikipedia.org/wiki/Utrecht",
            ),
        )
    }

    /** A site rule of its own still wins over the tab's memory of a site. */
    @Test
    fun theSitesOwnRulesBeatTheTabsMemory() = runTest {
        val host = "example.com"
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), site = { host }, siteHost = { host })
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.reset(host = host)

        assertEquals(
            PageTranslationTrigger.RULES,
            translator.autoTrigger(SiteTranslationRule.ALWAYS, autoEnabled = false, url = "https://example.com/next"),
        )
        assertNull(translator.autoTrigger(SiteTranslationRule.NEVER, autoEnabled = true, url = "https://example.com/next"))
    }

    /** The site's other languages are not the tab's to translate on its own. */
    @Test
    fun aPageOfTheSameSiteInAnotherLanguageStaysAlone() = runTest {
        val host = "example.com"
        val bridge = FakeBridge()
        val detecting = MutableDetecting("en")
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            detecting = detecting,
            site = { host },
            siteHost = { host },
        )
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.reset(host = host)

        detecting.result = "fr"
        translator.autoTranslate(trigger = PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()

        // Read and judged, then left alone without a word.
        assertEquals(2, bridge.prepares)
        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    /** A subdomain is another site: nl. and de.wikipedia.org are not one site. */
    @Test
    fun anotherSubdomainIsAnotherSite() = runTest {
        val bridge = FakeBridge()
        var host = "nl.wikipedia.org"
        val translator = pageTranslator(bridge, FakeEngine(), site = { host }, siteHost = { host })
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        host = "de.wikipedia.org"
        translator.reset(host = host)
        assertNull(translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/wiki/Berlin"))
        translator.autoTranslate(trigger = PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()
        assertEquals(1, bridge.begins.size)

        // Leaving the site ended its memory: coming back is a new visit.
        host = "nl.wikipedia.org"
        translator.reset(host = host)
        assertNull(translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/wiki/Utrecht"))
        translator.autoTranslate(trigger = PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()
        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    /** Show original is the reader saying no to this site's pages, not just this one. */
    @Test
    fun showingTheOriginalEndsTheSitesMemory() = runTest {
        val host = "example.com"
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), site = { host }, siteHost = { host })
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.showOriginal()
        advanceUntilIdle()

        translator.reset(host = host)
        assertNull(translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/next"))
        translator.autoTranslate(trigger = PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()

        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    /** A site marked "Never" is no longer the tab's to translate by itself. */
    @Test
    fun aSiteMarkedNeverIsNoLongerTheTabsToTranslate() = runTest {
        val host = "example.com"
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), site = { host }, siteHost = { host })
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        assertEquals(
            PageTranslationTrigger.REMEMBERED_SITE,
            translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/next"),
        )

        // Another rule leaves the memory alone.
        translator.siteRuleChanged(SiteTranslationRule.ALWAYS)
        assertEquals(
            PageTranslationTrigger.REMEMBERED_SITE,
            translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/next"),
        )

        translator.siteRuleChanged(SiteTranslationRule.NEVER)
        assertNull(translator.autoTrigger(SiteTranslationRule.DEFAULT, autoEnabled = false, url = "https://$host/next"))
    }

    /** The same run has to keep its reason when it waits for its tab. */
    @Test
    fun aRememberedSiteStillChecksTheLanguageAfterWaitingForTheTab() = runTest {
        val host = "example.com"
        val bridge = FakeBridge()
        var active = false
        // The page is English while it waits, and French once it comes on screen:
        // the run that resumes still has to be the site's own, not the rules'.
        val detecting = ScriptedDetecting("en", "en", "fr")
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            detecting = detecting,
            isActive = { active },
            site = { host },
            siteHost = { host },
        )
        translator.translate()
        advanceUntilIdle()
        assertEquals(1, bridge.begins.size)
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.reset(host = host)

        translator.autoTranslate(allowDownloadPrompt = false, trigger = PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()
        // Read, then put on hold: only the active tab may translate itself.
        assertEquals(2, bridge.prepares)
        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Idle, translator.state.value)

        active = true
        translator.pageBecameActive(PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()

        assertEquals(3, bridge.prepares)
        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    /** The rules are read again when the tab comes back, not replayed. */
    @Test
    fun aWaitingRunTakesTheRulesAsTheyAreWhenTheTabComesBack() = runTest {
        val host = "example.com"
        var rule = SiteTranslationRule.ALWAYS
        var active = false
        val bridge = FakeBridge()
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            isActive = { active },
            currentSiteRule = { rule },
            site = { host },
            siteHost = { host },
        )
        // The reader translated a page of this site in this tab before.
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.reset(host = host)

        // "Always" asks for the next document, but its tab is in the background.
        translator.autoTranslate(allowDownloadPrompt = false, trigger = PageTranslationTrigger.RULES)
        advanceUntilIdle()
        assertEquals(1, bridge.begins.size)

        // The reader sets the site back to Default while the page waits. The
        // rules are read again, so the site's own memory is what applies now.
        rule = SiteTranslationRule.DEFAULT
        active = true
        translator.pageBecameActive(PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()

        assertEquals(2, bridge.begins.size)
        assertEquals(PageTranslationState.Translating, translator.state.value)
    }

    /** A rule that no longer applies leaves the waiting page alone. */
    @Test
    fun aWaitingRunStopsWhenNoRuleAppliesAnyMore() = runTest {
        var active = false
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), isActive = { active })
        translator.autoTranslate(allowDownloadPrompt = false, trigger = PageTranslationTrigger.RULES)
        advanceUntilIdle()
        assertTrue(bridge.begins.isEmpty())

        active = true
        translator.pageBecameActive(null)
        advanceUntilIdle()

        assertTrue(bridge.begins.isEmpty())
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    /**
     * A run still being read is the same waiting page: the reader may set the
     * site back to Default before preparation needs the screen, and then the
     * run that was only waiting for its tab must not translate or ask for a
     * download after all.
     */
    @Test
    fun aRunStillBeingReadEndsWhenTheRulesStopAskingForIt() = runTest {
        var active = false
        var rule = SiteTranslationRule.ALWAYS
        val gate = CompletableDeferred<Unit>()
        val bridge = FakeBridge().apply { prepareGate = gate }
        val packs = FakePacks(downloaded = false)
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            packs = packs,
            isActive = { active },
            currentSiteRule = { rule },
        )

        // The site says "Always", but its tab is in the background, so the run
        // may not ask for a download yet and is still being read.
        translator.autoTranslate(allowDownloadPrompt = false, trigger = PageTranslationTrigger.RULES)
        advanceUntilIdle()
        assertEquals(PageTranslationState.Preparing, translator.state.value)

        // The reader sets the site back to Default while the page waits, and
        // the tab comes on screen with nothing asking for it any more.
        rule = SiteTranslationRule.DEFAULT
        active = true
        translator.pageBecameActive(null)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(bridge.begins.isEmpty())
        assertTrue(packs.downloads.isEmpty())
    }

    /** The site's own memory still checks the page's language after waiting. */
    @Test
    fun aWaitingRunOfAnotherLanguageStaysAlone() = runTest {
        val host = "example.com"
        var active = false
        val detecting = MutableDetecting("en")
        val bridge = FakeBridge()
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            detecting = detecting,
            isActive = { active },
            site = { host },
            siteHost = { host },
        )
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.reset(host = host)

        translator.autoTranslate(allowDownloadPrompt = false, trigger = PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()
        assertEquals(1, bridge.begins.size)

        detecting.result = "fr"
        active = true
        translator.pageBecameActive(PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()

        assertEquals(1, bridge.begins.size)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    /**
     * A rule started a French page of a site the tab remembers in English; the
     * reader set the site back to Default while the packs were checked, so on
     * return only the tab's memory asks for the page, and it only carries
     * English.
     */
    @Test
    fun aRuleRunThatTheMemoryTakesOverKeepsTheLanguageCheck() = runTest {
        val host = "example.com"
        var active = false
        val detecting = MutableDetecting("en")
        val gate = CompletableDeferred<Unit>()
        val bridge = FakeBridge()
        val packs = FakePacks(downloaded = true)
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            packs = packs,
            detecting = detecting,
            isActive = { active },
            site = { host },
            siteHost = { host },
        )
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.reset(host = host)

        detecting.result = "fr"
        bridge.prepareGate = gate
        translator.autoTranslate(allowDownloadPrompt = false, trigger = PageTranslationTrigger.RULES)
        advanceUntilIdle()
        assertEquals(PageTranslationState.Preparing, translator.state.value)

        active = true
        translator.pageBecameActive(PageTranslationTrigger.REMEMBERED_SITE)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, bridge.begins.size)
        assertTrue(packs.downloads.isEmpty())
    }

    /** The same takeover, while the packs are checked: the later check catches it. */
    @Test
    fun aTakeoverDuringThePackCheckKeepsTheLanguageCheck() = runTest {
        val host = "example.com"
        var active = false
        val detecting = MutableDetecting("en")
        val bridge = FakeBridge()
        val packs = FakePacks(downloaded = true)
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            packs = packs,
            detecting = detecting,
            isActive = { active },
            site = { host },
            siteHost = { host },
        )
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.reset(host = host)

        detecting.result = "fr"
        val gate = CompletableDeferred<Unit>()
        packs.checkGate = gate
        translator.autoTranslate(allowDownloadPrompt = false, trigger = PageTranslationTrigger.RULES)
        advanceUntilIdle()
        assertTrue(packs.checking)

        active = true
        translator.pageBecameActive(PageTranslationTrigger.REMEMBERED_SITE)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, bridge.begins.size)
        assertTrue(packs.downloads.isEmpty())
    }

    /**
     * The reverse: the tab's memory started a run and the site's rule asks
     * for the page when its tab comes on screen. The rule translates it, but
     * the tab keeps the language the reader translated the site in.
     */
    @Test
    fun aRuleTakeoverDoesNotReplaceTheRememberedLanguage() = runTest {
        val host = "example.com"
        var active = false
        val detecting = MutableDetecting("en")
        val gate = CompletableDeferred<Unit>()
        val bridge = FakeBridge()
        val translator = pageTranslator(
            bridge,
            FakeEngine(),
            detecting = detecting,
            isActive = { active },
            site = { host },
            siteHost = { host },
        )
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.reset(host = host)

        detecting.result = "fr"
        bridge.prepareGate = gate
        translator.autoTranslate(allowDownloadPrompt = false, trigger = PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()
        active = true
        translator.pageBecameActive(PageTranslationTrigger.RULES)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, bridge.begins.size)
        translator.translateRequest(bridge.begins.last(), 1, listOf("Bonjour"))
        advanceUntilIdle()
        // The rule's run really wrote: its page was a candidate to be remembered.
        assertEquals(2, bridge.delivers.size)
        assertEquals(
            FakeBridge.Delivery(run = bridge.begins.last(), request = 1, items = listOf(0 to "T:Bonjour")),
            bridge.delivers.last(),
        )

        // Back to an English page of the site with no rule asking: the tab's
        // memory still carries English.
        translator.reset(host = host)
        detecting.result = "en"
        translator.autoTranslate(trigger = PageTranslationTrigger.REMEMBERED_SITE)
        advanceUntilIdle()
        assertEquals(3, bridge.begins.size)
    }

    // MARK: - The site cache

    @Test
    fun aTranslationIsKeptAcrossRunsOfTheSamePage() = runTest {
        val bridge = FakeBridge()
        val engine = FakeEngine()
        val translator = pageTranslator(bridge, engine)
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        translator.showOriginal()
        advanceUntilIdle()

        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(bridge.begins.last(), 1, listOf("Hello"))
        advanceUntilIdle()

        // The second request was answered from the cache: the engine saw the
        // text once, but the page still got an answer of its own, in the run it
        // asked from.
        assertEquals(listOf("Hello"), engine.calls)
        assertEquals(2, bridge.delivers.size)
        assertEquals(
            FakeBridge.Delivery(run = bridge.begins.last(), request = 1, items = listOf(0 to "T:Hello")),
            bridge.delivers.last(),
        )
    }

    /** Back, a reload and the site's next page read what the last document learned. */
    @Test
    fun aNewDocumentKeepsTheSitesTranslations() = runTest {
        val bridge = FakeBridge()
        val engine = FakeEngine()
        val translator = pageTranslator(bridge, engine)
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        translator.reset()
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(bridge.begins.last(), 1, listOf("Hello"))
        advanceUntilIdle()

        // A new document no longer clears it: the site paid once for the word.
        assertEquals(listOf("Hello"), engine.calls)
        assertEquals(2, bridge.delivers.size)
        assertEquals(bridge.begins.last(), bridge.delivers.last().run)
        assertEquals(listOf(0 to "T:Hello"), bridge.delivers.last().items)
    }

    /** Every tab reads and writes the same cache, so another tab of the site is free too. */
    @Test
    fun anotherTabsTranslatorReadsTheSameCache() = runTest {
        val cache = PageTranslationCache()
        val engine = FakeEngine()
        val first = pageTranslator(FakeBridge(), engine, cache = cache)
        first.translate()
        advanceUntilIdle()
        first.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        val other = FakeBridge()
        val second = pageTranslator(other, engine, cache = cache)
        second.translate()
        advanceUntilIdle()
        second.translateRequest(other.begins.last(), 1, listOf("Hello"))
        advanceUntilIdle()

        assertEquals(listOf("Hello"), engine.calls)
        assertEquals(listOf(0 to "T:Hello"), other.delivers.single().items)
    }

    @Test
    fun anotherSiteIsNotAnsweredFromTheCache() = runTest {
        var host = "example.com"
        val bridge = FakeBridge()
        val engine = FakeEngine()
        val translator = pageTranslator(bridge, engine, site = { host })
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        translator.reset()
        host = "other.example"
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(bridge.begins.last(), 1, listOf("Hello"))
        advanceUntilIdle()

        assertEquals(listOf("Hello", "Hello"), engine.calls)
    }

    @Test
    fun anotherLanguagePairIsNotAnsweredFromTheCache() = runTest {
        val cache = PageTranslationCache()
        val engine = FakeEngine()
        val first = pageTranslator(FakeBridge(), engine, cache = cache)
        first.translate()
        advanceUntilIdle()
        first.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()

        val other = FakeBridge()
        val second = pageTranslator(other, engine, target = "fr", cache = cache)
        second.translate()
        advanceUntilIdle()
        second.translateRequest(other.begins.last(), 1, listOf("Hello"))
        advanceUntilIdle()

        assertEquals(listOf("Hello", "Hello"), engine.calls)
    }

    @Test
    fun aBlankAnswerIsNotCached() = runTest {
        val bridge = FakeBridge()
        val engine = FakeEngine(answer = { "" })
        val translator = pageTranslator(bridge, engine)
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(1, 1, listOf("Hello"))
        advanceUntilIdle()
        assertEquals(listOf(0 to null), bridge.delivers.single().items)

        translator.showOriginal()
        advanceUntilIdle()
        translator.translate()
        advanceUntilIdle()
        translator.translateRequest(bridge.begins.last(), 1, listOf("Hello"))
        advanceUntilIdle()

        // No answer was kept, so the second run asks the engine again.
        assertEquals(listOf("Hello", "Hello"), engine.calls)
    }

    @Test
    fun theCacheKeepsTheSitesAndThePairApart() {
        val cache = PageTranslationCache()
        cache.store("example.com", "en", "de", "Hello", "T:Hello")

        assertEquals("T:Hello", cache.translation("Example.com", "en", "de", "Hello"))
        assertNull(cache.translation("other.example", "en", "de", "Hello"))
        assertNull(cache.translation("example.com", "en", "fr", "Hello"))
        // Nothing is kept for a page that names no site.
        cache.store(null, "en", "de", "Hello", "T:Hello")
        assertNull(cache.translation(null, "en", "de", "Hello"))
        assertEquals(1, cache.size)
    }

    @Test
    fun theCacheDropsTheLeastRecentlyUsedEntry() {
        val cache = PageTranslationCache(limit = 2)
        cache.store("example.com", "en", "de", "a", "T:a")
        cache.store("example.com", "en", "de", "b", "T:b")
        // Reading "a" makes "b" the answer that goes next.
        assertEquals("T:a", cache.translation("example.com", "en", "de", "a"))
        cache.store("example.com", "en", "de", "c", "T:c")

        assertEquals(2, cache.size)
        assertNull(cache.translation("example.com", "en", "de", "b"))
        assertEquals("T:a", cache.translation("example.com", "en", "de", "a"))
        assertEquals("T:c", cache.translation("example.com", "en", "de", "c"))
    }

    /** A site whose last answer was evicted is not tracked any more. */
    @Test
    fun aSiteLeavesTheCacheWithItsLastAnswer() {
        val cache = PageTranslationCache(limit = 2)
        cache.store("example.com", "en", "de", "a", "T:a")
        cache.store("example.com", "en", "de", "b", "T:b")
        // The site still has an answer, so it is still a site.
        cache.store("other.example", "en", "de", "c", "T:c")
        assertEquals(2, cache.size)
        assertEquals(2, cache.siteCount)

        // This evicts the site's last answer: the site goes with it.
        cache.store("third.example", "en", "de", "d", "T:d")
        assertEquals(2, cache.siteCount)
        assertNull(cache.translation("example.com", "en", "de", "b"))
        assertEquals(2, cache.siteCount)
    }

    @Test
    fun aSitesAnswersExpireTenMinutesAfterItsLastUse() {
        var clock = 0L
        val cache = PageTranslationCache(now = { clock })
        cache.store("example.com", "en", "de", "Hello", "T:Hello")

        // A site in use keeps its answers: each read starts the ten minutes
        // again, so a reader moving through the site never pays twice.
        clock += 9 * 60 * 1000
        assertEquals("T:Hello", cache.translation("example.com", "en", "de", "Hello"))
        clock += 9 * 60 * 1000
        assertEquals("T:Hello", cache.translation("example.com", "en", "de", "Hello"))

        clock += 11 * 60 * 1000
        assertNull(cache.translation("example.com", "en", "de", "Hello"))
        assertEquals(0, cache.size)
    }

    @Test
    fun anExpiredSiteLeavesAnotherSitesAnswers() {
        var clock = 0L
        val cache = PageTranslationCache(now = { clock })
        cache.store("example.com", "en", "de", "Hello", "T:Hello")
        clock += 11 * 60 * 1000
        cache.store("other.example", "en", "de", "World", "T:World")

        assertNull(cache.translation("example.com", "en", "de", "Hello"))
        assertEquals("T:World", cache.translation("other.example", "en", "de", "World"))
        assertEquals(1, cache.size)
    }

    // MARK: - Find on page

    @Test
    fun findOpenedDuringARunMakesTheWholePageEager() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.findInPageOpened()
        advanceUntilIdle()

        assertEquals(1, bridge.eagers)
        assertEquals(PageTranslationState.Translating, translator.state.value)
    }

    /** The find bar may be open before the reader starts translating. */
    @Test
    fun aFindBarAlreadyOpenMakesTheNewRunEager() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine(), isFinding = { true })

        translator.translate()
        advanceUntilIdle()

        assertEquals(1, bridge.begins.size)
        assertEquals(1, bridge.eagers)
    }

    @Test
    fun findOpenedOnAnIdlePageAsksForNothing() = runTest {
        val bridge = FakeBridge()
        val translator = pageTranslator(bridge, FakeEngine())

        translator.findInPageOpened()
        advanceUntilIdle()

        assertEquals(0, bridge.eagers)
    }

    /** Eager work is a convenience: a page that will not go eager is no reason to end a run. */
    @Test
    fun anEagerPageThatFailsLeavesTheRunGoing() = runTest {
        val bridge = FakeBridge().apply { eagerFails = true }
        val translator = pageTranslator(bridge, FakeEngine())
        translator.translate()
        advanceUntilIdle()

        translator.findInPageOpened()
        advanceUntilIdle()

        assertEquals(1, bridge.eagers)
        assertEquals(PageTranslationState.Translating, translator.state.value)
    }

    // MARK: - Messages

    @Test
    fun parsesATranslateMessage() {
        val parsed = parsePageTranslationMessage(
            """{"type":"translate","run":2,"request":7,"texts":["Hello","World"]}""",
        )

        assertEquals(PageTranslationMessage.Translate(2, 7, listOf("Hello", "World")), parsed)
    }

    @Test
    fun parsesAReadyMessage() {
        val parsed = parsePageTranslationMessage("""{"type":"ready","run":2,"translated":4,"failed":1}""")

        assertEquals(PageTranslationMessage.Ready(2, 4, 1), parsed)
        assertEquals(PageTranslationMessage.Ready(3, 0, 0), parsePageTranslationMessage("""{"type":"ready","run":3,"translated":0,"failed":0}"""))
    }

    @Test
    fun parsesARouteMessage() {
        assertEquals(
            PageTranslationMessage.Route("https://example.com/next"),
            parsePageTranslationMessage("""{"type":"route","url":"https://example.com/next"}"""),
        )
    }

    @Test
    fun ignoresOtherMessagesAndBadPayloads() {
        val tooMany = (1..PageTranslationMaxRequestTexts + 1).joinToString(",") { "\"text $it\"" }
        val tooLong = "x".repeat(5001)
        val bad = listOf(
            """{"type":"units","units":[]}""",
            """{"type":"translate","run":0,"request":1,"texts":["Hello"]}""",
            """{"type":"translate","run":1,"request":0,"texts":["Hello"]}""",
            """{"type":"translate","run":1,"request":1,"texts":[]}""",
            """{"type":"translate","run":1,"request":1,"texts":[$tooMany]}""",
            """{"type":"ready","run":1,"translated":-1,"failed":0}""",
            """{"type":"ready","run":1}""",
            """{"type":"route"}""",
            """not json""",
            """[]""",
        )

        bad.forEach { assertNull(it, parsePageTranslationMessage(it)) }
    }

    @Test
    fun unusableTextsAreKeptAsEmptySoEveryIndexIsAnswered() {
        val tooLong = "x".repeat(PageTranslationMaxText + 1)
        assertEquals(
            PageTranslationMessage.Translate(1, 1, listOf("Hallo", "", "")),
            parsePageTranslationMessage(
                """{"type":"translate","run":1,"request":1,"texts":["Hallo",1,"$tooLong"]}""",
            ),
        )
    }

    @Test
    fun readsThePrepareAnswer() {
        val prepared = parsePageTranslationPrepared(
            """{"lang":"en","sample":"Some page text","count":12}""",
        )

        assertEquals(PageTranslationPrepared("en", "Some page text", 12), prepared)
        // A page that does not declare its language is still readable.
        assertEquals(
            PageTranslationPrepared(null, "", 0),
            parsePageTranslationPrepared("""{"lang":null,"sample":null}"""),
        )
        assertNull(parsePageTranslationPrepared("""{"lang":7,"sample":"text"}"""))
        assertNull(parsePageTranslationPrepared("not json"))
    }

    // MARK: - Titles

    @Test
    fun aTitleIsReportedAgainOnANewDocument() {
        val reported = mutableListOf<String>()
        val titles = PageTitleReports { reported += it }

        titles.report("Page")
        titles.report("Page")
        titles.documentChanged()
        titles.report("Page")

        assertEquals(listOf("Page", "Page"), reported)
    }

    @Test
    fun aTitleReadThatFinishesAfterTheDocumentChangedIsDropped() {
        val reported = mutableListOf<String>()
        val titles = PageTitleReports { reported += it }
        val since = titles.generation

        titles.documentChanged()
        titles.report("Old page", since)

        assertTrue(reported.isEmpty())
    }

    // MARK: - Fakes

    private fun TestScope.translationScope() = CoroutineScope(StandardTestDispatcher(testScheduler))

    private fun TestScope.pageTranslator(
        scripting: PageTranslationScripting,
        engine: PageTextTranslating,
        packs: LanguagePacks = FakePacks(),
        detecting: LanguageDetecting = FakeDetecting("en"),
        target: String = "de",
        supportsLanguage: (String) -> Boolean = { true },
        automaticDownloads: TranslationDownloadPrompts = TranslationDownloadPrompts(),
        isActive: () -> Boolean = { true },
        isVisible: () -> Boolean = { true },
        currentSiteRule: () -> SiteTranslationRule = { SiteTranslationRule.DEFAULT },
        site: () -> String? = { "example.com" },
        siteHost: () -> String? = site,
        cache: PageTranslationCache = PageTranslationCache(),
        isFinding: () -> Boolean = { false },
        downloadTimeoutMs: Long = PageTranslationDownloadTimeoutMs,
    ): PageTranslator = PageTranslator(
        scope = translationScope(),
        scripting = scripting,
        translatorFor = { _, _ -> engine },
        packs = packs,
        detecting = detecting,
        supportsLanguage = supportsLanguage,
        targetLanguage = { target },
        automaticDownloads = automaticDownloads,
        isActive = isActive,
        isVisible = isVisible,
        currentSiteRule = currentSiteRule,
        site = site,
        siteHost = siteHost,
        cache = cache,
        isFinding = isFinding,
        downloadTimeoutMs = downloadTimeoutMs,
    )

    /**
     * The page script's side of the protocol. It answers `prepare` and `begin`
     * from what the test configured and records every `deliver`; the test posts
     * the script's own messages by calling the translator.
     */
    private class FakeBridge(
        var prepared: PageTranslationPrepared = PageTranslationPrepared("en", "Some page text"),
    ) : PageTranslationScripting {
        data class Delivery(
            val run: Int,
            val request: Int,
            val items: List<Pair<Int, String?>>,
        )

        var prepares = 0
        var begins = mutableListOf<Int>()
        var maxInFlight = 0
        val delivers = mutableListOf<Delivery>()
        var restores = 0
        var documentChanges = 0
        /** How often the app asked for the whole page instead of the on-screen part. */
        var eagers = 0

        var prepareFails = false
        var beginFails = false
        var restoreFails = false
        var deliverFails = false
        var eagerFails = false

        /** Undo attempts that fail, by 1-based call, on top of [restoreFails]. */
        var failingRestores = mutableSetOf<Int>()

        /** Holds the page read open, so a test can act while it runs. */
        var prepareGate: CompletableDeferred<Unit>? = null

        /** Holds the undo open, so a newer write can land while it is in flight. */
        var restoreGate: CompletableDeferred<Unit>? = null

        /** Holds one request's delivery open, by request id, so a slot stays taken. */
        val deliverGates = mutableMapOf<Int, CompletableDeferred<Unit>>()

        override suspend fun prepare(): PageTranslationPrepared {
            prepares++
            prepareGate?.await()
            if (prepareFails) error("the page is gone")
            return prepared
        }

        override suspend fun begin(run: Int, maxInFlight: Int): Int {
            begins += run
            this.maxInFlight = maxInFlight
            if (beginFails) error("the page is gone")
            return 1
        }

        override suspend fun deliver(
            run: Int,
            request: Int,
            items: List<Pair<Int, String?>>,
        ): Int {
            deliverGates[request]?.await()
            delivers += Delivery(run, request, items)
            if (deliverFails) error("the page never took the answers")
            return items.count { it.second != null }
        }

        override suspend fun restore(): Int {
            val attempt = ++restores
            restoreGate?.await()
            if (restoreFails || attempt in failingRestores) error("the page never ran the undo")
            return 1
        }

        override suspend fun eager(): Int {
            eagers++
            if (eagerFails) error("the page cannot go eager")
            return 1
        }

        override fun documentChanged() {
            documentChanges++
        }
    }

    /**
     * Answers every text with "T:text" unless [answer] says otherwise;
     * [failFor] makes one call throw, the way a model that gives up does.
     * [suspendEachCall] lets calls pile up, so a test can see how many the
     * translator keeps in flight.
     */
    private class FakeEngine(
        private val failFor: (String) -> Boolean = { false },
        private val suspendEachCall: Boolean = false,
        private val answer: (String) -> String = { "T:$it" },
    ) : PageTextTranslating {
        val calls = mutableListOf<String>()
        var closes = 0
        var mostInFlight = 0
        private var inFlight = 0

        override suspend fun translate(text: String): String {
            calls += text
            inFlight++
            mostInFlight = maxOf(mostInFlight, inFlight)
            try {
                if (suspendEachCall) yield()
                if (failFor(text)) error("engine down")
                return answer(text)
            } finally {
                inFlight--
            }
        }

        override fun close() {
            closes++
        }
    }

    private class FakePacks(
        private val downloaded: Boolean = true,
        /** Holds the first pack's download open, so a test can end the run. */
        private val downloadGate: CompletableDeferred<Unit>? = null,
        /** Refuses at once, as the packs do on a phone with no usable network. */
        private val downloadFails: Boolean = false,
    ) : LanguagePacks {
        val downloads = mutableListOf<String>()

        /** Holds the next check open, so a test can change things meanwhile. */
        var checkGate: CompletableDeferred<Unit>? = null
        var checking = false

        override suspend fun isDownloaded(lang: String): Boolean {
            checkGate?.let { gate ->
                checkGate = null
                checking = true
                gate.await()
                checking = false
            }
            return downloaded
        }

        override suspend fun download(lang: String) {
            downloads += lang
            if (downloadFails) error("no usable network")
            if (downloads.size == 1) downloadGate?.await()
        }
    }

    private class FakeDetecting(private val result: String?) : LanguageDetecting {
        override suspend fun detect(sample: String): String? = result
    }

    /** Says what the test last put in it, so one translator can meet two pages. */
    private class MutableDetecting(var result: String?) : LanguageDetecting {
        override suspend fun detect(sample: String): String? = result
    }

    /** Says its results in turn, then keeps the last one. */
    private class ScriptedDetecting(vararg results: String?) : LanguageDetecting {
        private val queue = results.toMutableList()

        override suspend fun detect(sample: String): String? =
            if (queue.size > 1) queue.removeAt(0) else queue.firstOrNull()
    }

    /** A detector that is not ready for its first [failures] calls. */
    private class FlakyDetecting(
        private val failures: Int,
        private val result: String?,
    ) : LanguageDetecting {
        var calls = 0

        override suspend fun detect(sample: String): String? {
            calls++
            if (calls <= failures) error("the model is not here yet")
            return result
        }
    }
}
