package de.kjell.zencompanion

import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.ui.browser.translation.LanguageDetecting
import de.kjell.zencompanion.ui.browser.translation.LanguagePacks
import de.kjell.zencompanion.ui.browser.translation.PageTextResult
import de.kjell.zencompanion.ui.browser.translation.PageTextSnapshot
import de.kjell.zencompanion.ui.browser.translation.PageTextTranslating
import de.kjell.zencompanion.ui.browser.translation.PageTextUnit
import de.kjell.zencompanion.ui.browser.translation.PageTitleReports
import de.kjell.zencompanion.ui.browser.translation.PageTranslationFailure
import de.kjell.zencompanion.ui.browser.translation.PageTranslationMaxSnapshotUnits
import de.kjell.zencompanion.ui.browser.translation.PageTranslationMessage
import de.kjell.zencompanion.ui.browser.translation.PageTranslationQueue
import de.kjell.zencompanion.ui.browser.translation.PageTranslationScripting
import de.kjell.zencompanion.ui.browser.translation.PageTranslationState
import de.kjell.zencompanion.ui.browser.translation.PageTranslator
import de.kjell.zencompanion.ui.browser.translation.SiteRuleAction
import de.kjell.zencompanion.ui.browser.translation.parsePageTextSnapshot
import de.kjell.zencompanion.ui.browser.translation.parsePageTranslationMessage
import de.kjell.zencompanion.ui.browser.translation.siteRuleAction
import de.kjell.zencompanion.ui.browser.translation.translateTextsConcurrently
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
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

    // MARK: - The queue

    @Test
    fun theQueueTakesVisibleTextBeforeNearText() {
        val queue = PageTranslationQueue()
        queue.enqueue(
            listOf(
                PageTextUnit(1, "near", visible = false),
                PageTextUnit(2, "visible", visible = true),
                PageTextUnit(3, "near too", visible = false),
            ),
        )

        assertTrue(queue.hasVisible)
        assertEquals(3, queue.size)
        assertEquals(listOf(2, 1, 3), queue.next(limit = 8).map { it.id })
        assertTrue(queue.isEmpty)
    }

    @Test
    fun theQueueReplacesTextAndMovesAPromotedUnitToTheFront() {
        val queue = PageTranslationQueue()
        queue.enqueue(
            listOf(
                PageTextUnit(1, "near one", visible = false),
                PageTextUnit(2, "near two", visible = false),
                PageTextUnit(3, "near three", visible = false),
            ),
        )

        // New text for a queued unit, then a promotion from near to visible.
        queue.enqueue(listOf(PageTextUnit(1, "changed", visible = false)))
        queue.enqueue(listOf(PageTextUnit(3, "near three", visible = true)))

        assertEquals(3, queue.size)
        val taken = queue.next(limit = 8)
        assertEquals(listOf(3, 2, 1), taken.map { it.id })
        // The newest text is the one the engine gets.
        assertEquals("changed", taken.last().text)
    }

    @Test
    fun theQueueDropsUnitsThatLeftTheNearZone() {
        val queue = PageTranslationQueue()
        queue.enqueue(
            listOf(
                PageTextUnit(1, "a", visible = true),
                PageTextUnit(2, "b", visible = false),
                PageTextUnit(3, "c", visible = false),
            ),
        )

        queue.drop(listOf(2, 1))

        assertEquals(1, queue.size)
        assertFalse(queue.contains(1))
        assertFalse(queue.hasVisible)
        assertEquals(listOf(3), queue.next(limit = 8).map { it.id })
    }

    @Test
    fun theQueueStopsTakingNewNearUnitsAtThePageLimit() {
        // Zero would make every expectation below pass with an empty queue.
        assertTrue(PageTranslationMaxSnapshotUnits > 0)
        val queue = PageTranslationQueue()
        queue.enqueue((1..PageTranslationMaxSnapshotUnits).map { PageTextUnit(it, "text $it", visible = false) })

        // Past the page limit a new near unit is left out...
        queue.enqueue(listOf(PageTextUnit(PageTranslationMaxSnapshotUnits + 1, "late", visible = false)))
        assertEquals(PageTranslationMaxSnapshotUnits, queue.size)
        assertFalse(queue.contains(PageTranslationMaxSnapshotUnits + 1))

        // ...but visible text, and new text for a queued unit, still lands.
        queue.enqueue(listOf(PageTextUnit(PageTranslationMaxSnapshotUnits + 2, "seen", visible = true)))
        queue.enqueue(listOf(PageTextUnit(1, "changed", visible = false)))
        assertEquals(PageTranslationMaxSnapshotUnits + 1, queue.size)
        assertTrue(queue.hasVisible)

        // The visible unit goes first, and the queued one comes back updated.
        val taken = queue.next(limit = queue.size)
        assertEquals(PageTranslationMaxSnapshotUnits + 1, taken.size)
        assertEquals(PageTextUnit(PageTranslationMaxSnapshotUnits + 2, "seen"), taken.first())
        assertEquals("changed", taken.first { it.id == 1 }.text)
    }

    // MARK: - The translator

    @Test
    fun translatesTheVisiblePartFirstInSmallChunks() = runTest {
        val units = (1..40).map { PageTextUnit(it, "text $it", visible = it <= 20) }
        val scripting = FakeScripting(snapshot = snapshot(units))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // Eight at a time while text on screen is left, then the near ones in
        // bigger chunks. The last visible chunk tops up with near text.
        assertEquals(listOf(8, 8, 8, 16), engine.calls.map { it.size })
        // The reader's viewport is all the engine ever sees first.
        assertEquals(
            (1..40).toList(),
            engine.calls.flatten().map { it.removePrefix("text ").toInt() },
        )
        assertEquals(40, scripting.applied.size)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun nearTextStillWaitsInTheQueueWhenTheVisiblePartIsDone() = runTest {
        val gate = CompletableDeferred<Unit>()
        val units = (1..28).map { PageTextUnit(it, "text $it", visible = it <= 8) }
        val scripting = FakeScripting(snapshot = snapshot(units))
        // The visible text answers; the near chunk after it waits.
        val engine = FakeEngine(gate = gate, holdFrom = 1)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // The visible lane is written; the near lane is still to come.
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(8, scripting.applied.size)
        assertEquals(listOf(8, 20), engine.calls.map { it.size })

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(28, scripting.applied.size)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun translatesARepeatedSentenceOnce() = runTest {
        val units = listOf(
            PageTextUnit(1, "Hello"),
            PageTextUnit(2, "Hello"),
            PageTextUnit(3, "Bye"),
        )
        val scripting = FakeScripting(snapshot = snapshot(units))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        assertEquals(listOf(listOf("Hello", "Bye")), engine.calls)
        // Both "Hello" units get the one answer.
        assertEquals(listOf(1, 2, 3), scripting.applied.map { it.id }.sorted())
        assertEquals(listOf("T:Hello", "T:Hello", "T:Bye"), scripting.applied.map { it.text })
    }

    @Test
    fun streamsAGroupIntoThePageBeforeTheChunkEnds() = runTest {
        val gate = CompletableDeferred<Unit>()
        val units = (1..8).map { PageTextUnit(it, "text $it") }
        val scripting = FakeScripting(snapshot = snapshot(units))
        // Holds the call once its first group is written, so the page's write
        // can be seen while the engine is still going.
        val engine = FakeEngine(group = 3, afterFirstGroup = gate)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()

        // The first group already reached the page; the engine has not returned.
        assertEquals(listOf(3), scripting.applies.map { it.size })

        gate.complete(Unit)
        advanceUntilIdle()

        // Then the rest, each on its own: three groups of three, three and two.
        assertEquals(listOf(3, 3, 2), scripting.applies.map { it.size })
        assertEquals(8, scripting.applied.size)
    }

    @Test
    fun keepsTranslationsAcrossJobs() = runTest {
        val units = (1..3).map { PageTextUnit(it, "text $it") }
        val scripting = FakeScripting(snapshot = snapshot(units))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        translator.showOriginal()
        advanceUntilIdle()

        translator.translate()
        advanceUntilIdle()

        // The second run was written from the page's own cache, not the engine.
        assertEquals(1, engine.calls.size)
        assertEquals(6, scripting.applied.size)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aNewDocumentForgetsTheWordsOfTheOldOne() = runTest {
        val units = listOf(PageTextUnit(1, "Hello"))
        val scripting = FakeScripting(snapshot = snapshot(units))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        translator.showOriginal()
        advanceUntilIdle()

        // The same document keeps what it already had: no second engine call.
        translator.translate()
        advanceUntilIdle()
        assertEquals(1, engine.calls.size)

        // Another document may use the same words differently. What the first
        // one held has no place here, not even in a private tab.
        translator.reset()
        translator.translate()
        advanceUntilIdle()

        assertEquals(2, engine.calls.size)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun showingTheOriginalWhileMemoHitsAreWrittenSkipsTheEngine() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        translator.showOriginal()
        advanceUntilIdle()
        assertEquals(1, engine.calls.size)

        // The same sentence is a memo hit; the page gained one more unit.
        scripting.snapshot = snapshot(listOf(PageTextUnit(1, "Hello"), PageTextUnit(2, "New")))
        val gate = CompletableDeferred<Unit>()
        scripting.applyGate = gate
        translator.translate()
        runCurrent()
        assertEquals(PageTranslationState.Translating, translator.state.value)

        // Show original while the memo write is still running in the page.
        translator.showOriginal()
        gate.complete(Unit)
        advanceUntilIdle()

        // The write came back after the job ended: the engine is not asked.
        assertEquals(1, engine.calls.size)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    @Test
    fun showingTheOriginalDropsLateResults() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine(gate = gate)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translating, translator.state.value)

        translator.showOriginal()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(scripting.applied.isEmpty())
        assertTrue(scripting.restores >= 1)
    }

    @Test
    fun showOriginalStaysOnOfferWhenThePageDoesNotUndo() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        scripting.failsRestore = true
        val translator = pageTranslator(scripting, FakeEngine())

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)

        translator.showOriginal()
        advanceUntilIdle()

        // The translated text is still on the page: the menu says so and keeps
        // offering the undo instead of going back to its plain label.
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, translator.state.value),
        )

        // A second tap works, and only then is the page back to its own text.
        scripting.failsRestore = false
        translator.showOriginal()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(2, scripting.restores)
    }

    @Test
    fun neverWhileThePageIsBeingPreparedStopsIt() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = SlowStartScripting(snapshot(listOf(PageTextUnit(1, "Hello"))), gate)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()
        assertEquals(PageTranslationState.Preparing, translator.state.value)

        // Picking "Never translate" acts on a page that has written nothing yet.
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, translator.state.value),
        )
        translator.showOriginal()
        gate.complete(Unit)
        advanceUntilIdle()

        // The prepare run found its token gone: the page is not translated.
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(engine.calls.isEmpty())
        assertTrue(scripting.applied.isEmpty())
    }

    @Test
    fun neverWhileTheLanguagePackDownloadsStopsTheWorker() = runTest {
        val download = CompletableDeferred<Unit>()
        val packs = FakePacks(downloaded = false, gate = download)
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine, packs = packs)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        translator.confirmDownload()
        runCurrent()
        // The download really started, and is still going when the reader says
        // no: the zero-call check below must not pass because nothing ran.
        assertEquals(PageTranslationState.Downloading, translator.state.value)
        assertEquals(listOf("en"), packs.downloads)
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, translator.state.value),
        )
        translator.showOriginal()
        download.complete(Unit)
        advanceUntilIdle()

        // The late completion changes nothing: the worker was stopped while the
        // download ran, so the target pack is not even asked for, the page is
        // not read again, and no text is written.
        assertEquals(listOf("en"), packs.downloads)
        assertEquals(1, scripting.starts)
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(engine.calls.isEmpty())
        assertTrue(scripting.applied.isEmpty())
    }

    @Test
    fun aPageAlreadyInTheTargetLanguageIsLeftAlone() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hallo"))))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine, detecting = FakeDetecting("de"), target = "de")

        translator.translate()
        advanceUntilIdle()

        assertEquals(
            PageTranslationState.Failed(PageTranslationFailure.SAME_LANGUAGE),
            translator.state.value,
        )
        assertTrue(engine.calls.isEmpty())
        assertTrue(scripting.applied.isEmpty())
    }

    @Test
    fun aLanguageIdThatIsNotReadyYetIsAskedAgain() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        // The Language ID model fails once, as it does while Play services is
        // still installing it, then answers.
        val detector = FlakyDetecting(failures = 1, result = "en")
        val translator = pageTranslator(scripting, FakeEngine(), detecting = detector)

        translator.translate()
        advanceUntilIdle()

        // The retry is what keeps an untagged page from ending untranslated.
        assertEquals(2, detector.calls)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aLanguageIdThatKeepsFailingIsTriedOnceMoreAndEndsUnknown() = runTest {
        // No usable `lang` attribute: the detector is the only source.
        val untagged = PageTextSnapshot(lang = null, sample = "Some page text", units = listOf(PageTextUnit(1, "Hello")))
        val scripting = FakeScripting(snapshot = untagged)
        val detector = FlakyDetecting(failures = Int.MAX_VALUE, result = "en")
        val translator = pageTranslator(scripting, FakeEngine(), detecting = detector)

        translator.translate()
        advanceUntilIdle()

        // One retry, not a loop, and then the page is unknown as before.
        assertEquals(2, detector.calls)
        assertEquals(
            PageTranslationState.Failed(PageTranslationFailure.UNKNOWN_LANGUAGE),
            translator.state.value,
        )
    }

    @Test
    fun waitsForTheLanguagePackBeforeTranslating() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine()
        val packs = FakePacks(downloaded = false)
        val translator = pageTranslator(scripting, engine, packs = packs)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)
        assertTrue(engine.calls.isEmpty())
        assertTrue(packs.downloads.isEmpty())

        translator.confirmDownload()
        advanceUntilIdle()

        assertEquals(listOf("en", "de"), packs.downloads)
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(listOf("T:Hello"), scripting.applied.map { it.text })
    }

    @Test
    fun cancellingTheDownloadChangesNothing() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val packs = FakePacks(downloaded = false)
        val translator = pageTranslator(scripting, FakeEngine(), packs = packs)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        translator.cancelDownload()
        assertEquals(PageTranslationState.Idle, translator.state.value)

        advanceUntilIdle()
        assertTrue(packs.downloads.isEmpty())
        assertTrue(scripting.applied.isEmpty())
    }

    @Test
    fun translatesTextThatArrivesAfterThePageWasTranslated() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)

        translator.receive(listOf(PageTextUnit(2, "More text")))
        advanceUntilIdle()

        assertEquals(2, engine.calls.size)
        assertEquals(PageTextResult(2, "T:More text", "More text"), scripting.applied.last())
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun lateVisibleTextDoesNotBringTheSpinnerBack() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        // The first chunk answers at once; the late text is held in the engine,
        // so the state can be read while that call is still running.
        val engine = FakeEngine(gate = gate, holdFrom = 1)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)

        translator.receive(listOf(PageTextUnit(2, "Promoted", visible = true)))
        runCurrent()

        // The engine has it and has not answered: the reader still sees a
        // translated page, not a spinner that comes back for late text.
        assertEquals(2, engine.calls.size)
        assertEquals(PageTranslationState.Translated, translator.state.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals("T:Promoted", scripting.applied.last().text)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aNewDocumentLeavesNothingToRestore() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine(gate = gate)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        translator.reset()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        // The document that held the translation is gone: no script call.
        assertEquals(0, scripting.restores)
        assertTrue(scripting.applied.isEmpty())
        // A new document's title is a new title, even if it reads the same.
        assertEquals(1, scripting.documentChanges)
    }

    @Test
    fun resetClosesTheEngineAndEndsTheWorker() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine(gate = gate)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translating, translator.state.value)

        // The tab closes: nothing may stay waiting or hold ML Kit open.
        translator.reset()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, engine.closes)
        assertTrue(scripting.applied.isEmpty())

        // The worker is gone too: text reported later starts no new call.
        translator.receive(listOf(PageTextUnit(2, "Late")))
        advanceUntilIdle()
        assertEquals(1, engine.calls.size)
    }

    @Test
    fun automaticTranslationLeavesAPageAlreadyInTheTargetLanguageQuietly() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hallo"))))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine, detecting = FakeDetecting("de"), target = "de")

        translator.autoTranslate()
        advanceUntilIdle()

        // No Failed state: the reader never asked, so no notice comes of it.
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(engine.calls.isEmpty())
        assertTrue(scripting.applied.isEmpty())
        assertTrue(scripting.restores >= 1)
    }

    @Test
    fun aDeclinedDownloadIsNotAskedAgainAutomaticallyButAskedOnATap() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val packs = FakePacks(downloaded = false)
        val translator = pageTranslator(scripting, FakeEngine(), packs = packs)

        translator.autoTranslate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        translator.cancelDownload()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Idle, translator.state.value)

        // Same pair, same run: automatic translation waits for a tap now.
        translator.autoTranslate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(packs.downloads.isEmpty())

        // The reader's own tap always asks.
        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)
    }

    @Test
    fun showingTheOriginalKeepsAutomationOffUntilTheNextDocument() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val translator = pageTranslator(scripting, FakeEngine())

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)

        translator.showOriginal()
        advanceUntilIdle()
        val starts = scripting.starts

        translator.routeChanged(autoApplies = true)
        advanceUntilIdle()
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(starts, scripting.starts)

        // A new document starts over: automatic translation applies again.
        translator.reset()
        translator.routeChanged(autoApplies = true)
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aRouteInsideATranslatedPageChangesNothing() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val translator = pageTranslator(scripting, FakeEngine())

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)
        val starts = scripting.starts

        translator.routeChanged(autoApplies = true)
        advanceUntilIdle()

        // The page's own script reports the new text: no second run.
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(starts, scripting.starts)
    }

    @Test
    fun anotherTargetLanguageStartsTheMemoOver() = runTest {
        var target = "de"
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine()
        val translator = PageTranslator(
            scope = translationScope(),
            scripting = scripting,
            translatorFor = { _, _ -> engine },
            packs = FakePacks(),
            detecting = FakeDetecting("en"),
            targetLanguage = { target },
        )

        translator.translate()
        advanceUntilIdle()
        translator.showOriginal()
        advanceUntilIdle()

        target = "fr"
        translator.translate()
        advanceUntilIdle()

        // The answer from the first pair would be wrong here: it is asked again.
        assertEquals(2, engine.calls.size)
        assertEquals("T:Hello", scripting.applied.last().text)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun confirmingTheDownloadReadsThePageAgain() = runTest {
        val scripting = GrowingScripting()
        val pack = FakePacks(downloaded = false)
        val translator = pageTranslator(scripting, FakeEngine(), packs = pack)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        // Text added while the dialog was open is part of the translation.
        translator.confirmDownload()
        advanceUntilIdle()

        assertEquals(2, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(listOf("T:Hello", "T:Late"), scripting.applied.map { it.text }.sorted())
    }

    @Test
    fun translatesTextThatArrivesWhileThePageIsBeingRead() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = SlowStartScripting(snapshot(listOf(PageTextUnit(1, "Hello"))), gate)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()
        assertEquals(PageTranslationState.Preparing, translator.state.value)

        // The script starts watching inside `start()` and never repeats itself:
        // text from that window has to survive the snapshot.
        translator.receive(listOf(PageTextUnit(2, "Late")))
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Translated, translator.state.value)
        // It was posted before the snapshot came back, so it goes first: the
        // order is the page's own.
        assertEquals(listOf("Late", "Hello"), engine.calls.flatten())
        assertEquals(setOf(1, 2), scripting.applied.map { it.id }.toSet())
    }

    @Test
    fun aLiveMessageBeatsTheSnapshotForTheSameUnit() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = SlowStartScripting(snapshot(listOf(PageTextUnit(1, "Old"))), gate)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()

        // The page changed after the snapshot was taken but before it merged.
        translator.receive(listOf(PageTextUnit(1, "New")))
        gate.complete(Unit)
        advanceUntilIdle()

        // The newer text is the one translated, not the snapshot's older one.
        assertEquals(listOf(listOf("New")), engine.calls)
        assertEquals("T:New", scripting.applied.single().text)
    }

    @Test
    fun aDropBeforeTheSnapshotArrivesKeepsTheUnitOut() = runTest {
        val gate = CompletableDeferred<Unit>()
        val units = listOf(PageTextUnit(1, "Hello"), PageTextUnit(2, "Near", visible = false))
        val scripting = SlowStartScripting(snapshot(units), gate)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()
        assertEquals(PageTranslationState.Preparing, translator.state.value)

        // The reader scrolled away before language detection was done: there
        // was no queued copy to drop yet.
        translator.drop(listOf(2))
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(listOf("Hello")), engine.calls)
        assertEquals(listOf(1), scripting.applied.map { it.id })
    }

    @Test
    fun aUnitDroppedThenPostedAgainBeforeTheSnapshotIsTranslated() = runTest {
        val gate = CompletableDeferred<Unit>()
        val units = listOf(PageTextUnit(1, "Hello"), PageTextUnit(2, "Near", visible = false))
        val scripting = SlowStartScripting(snapshot(units), gate)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()

        translator.drop(listOf(2))
        // Posted again: the page wants it after all.
        translator.receive(listOf(PageTextUnit(2, "Near", visible = false)))
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(setOf(1, 2), scripting.applied.map { it.id }.toSet())
        assertEquals(setOf("Hello", "Near"), engine.calls.flatten().toSet())
    }

    @Test
    fun translatesTextThatArrivesWhileTheLanguagePackIsChosen() = runTest {
        val packs = FakePacks(downloaded = false)
        // A fixed page: "Late" is supplied only by the bridge message, so this
        // fails if the coordinator drops it while the dialog is open.
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine, packs = packs)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        // The page kept moving behind the dialog.
        translator.receive(listOf(PageTextUnit(2, "Late")))
        translator.confirmDownload()
        advanceUntilIdle()

        assertEquals(listOf("T:Hello", "T:Late"), scripting.applied.map { it.text }.sorted())
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aDropWhileTheFreshSnapshotIsPendingKeepsTheUnitOut() = runTest {
        val download = CompletableDeferred<Unit>()
        val freshStart = CompletableDeferred<Unit>()
        val units = listOf(
            PageTextUnit(1, "Hello"),
            PageTextUnit(2, "Near", visible = false),
            PageTextUnit(3, "Far", visible = false),
        )
        val scripting = GatedSecondStartScripting(snapshot(units), freshStart)
        val packs = FakePacks(downloaded = false, gate = download)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine, packs = packs)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        translator.confirmDownload()
        runCurrent()
        assertEquals(PageTranslationState.Downloading, translator.state.value)

        // The reader scrolled away while the model was still downloading.
        translator.drop(listOf(2))
        download.complete(Unit)
        runCurrent()
        assertEquals(2, scripting.starts)

        // And once more while the fresh answer itself is on its way.
        translator.drop(listOf(3))
        freshStart.complete(Unit)
        advanceUntilIdle()

        // Both drops are honoured although the fresh snapshot still held them.
        assertEquals(listOf(listOf("Hello")), engine.calls)
        assertEquals(listOf(1), scripting.applied.map { it.id })
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aLiveMessageBeatsTheFreshSnapshotTakenBeforeIt() = runTest {
        val freshStart = CompletableDeferred<Unit>()
        val scripting = GatedSecondStartScripting(snapshot(listOf(PageTextUnit(1, "Old"))), freshStart)
        val packs = FakePacks(downloaded = false)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine, packs = packs)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        // The page changed after the fresh read was asked for but before its
        // answer merged: that newer text has to win over the snapshot's copy.
        translator.confirmDownload()
        runCurrent()
        translator.receive(listOf(PageTextUnit(1, "New")))
        freshStart.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(listOf("New")), engine.calls)
        assertEquals("T:New", scripting.applied.single().text)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun ignoresTextThatArrivesWhileIdle() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.receive(listOf(PageTextUnit(9, "Nobody asked")))
        advanceUntilIdle()

        assertEquals(0, scripting.starts)
        assertTrue(scripting.applied.isEmpty())

        // Not held over for a later run either: it is not the page's own text.
        translator.translate()
        advanceUntilIdle()
        assertEquals(listOf(listOf("Hello")), engine.calls)
    }

    @Test
    fun aDroppedUnitNeverReachesTheEngine() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine(gate = gate)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        // The near unit was posted after the visible one and then left the zone.
        translator.receive(listOf(PageTextUnit(2, "Near", visible = false)))
        translator.drop(listOf(2))
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(listOf("Hello")), engine.calls)
        assertEquals(listOf(1), scripting.applied.map { it.id })
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aPromotionMovesANearUnitAheadOfTheOthers() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine(gate = gate)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        translator.receive(
            listOf(
                PageTextUnit(2, "Near one", visible = false),
                PageTextUnit(3, "Near two", visible = false),
            ),
        )
        // The reader scrolled to the second one.
        translator.receive(listOf(PageTextUnit(3, "Near two", visible = true)))
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("Hello", "Near two", "Near one"), engine.calls.flatten())
    }

    @Test
    fun aFirstChunkErrorFailsTheJob() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine(failOn = setOf(0))
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertTrue(scripting.applied.isEmpty())
    }

    @Test
    fun aFailedFirstWriteFailsTheJobInsteadOfLookingTranslated() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        // The engine answers, but the page never takes the group.
        scripting.failsApply = true
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // The first chunk says the page cannot be written: the job gives up
        // instead of calling itself translated.
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertTrue(scripting.applied.isEmpty())
    }

    @Test
    fun aLaterChunkErrorLeavesThatTextAndTheJobGoesOn() = runTest {
        val units = (1..28).map { PageTextUnit(it, "text $it", visible = it <= 8) }
        val scripting = FakeScripting(snapshot = snapshot(units))
        // The visible chunk answers, the near chunk after it dies.
        val engine = FakeEngine(failOn = setOf(1))
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // The text the failed chunk held stays as it is; the visible part is
        // written and the page counts as translated.
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals((1..8).toList(), scripting.applied.map { it.id }.sorted())
    }

    @Test
    fun everyResultCarriesTheTextItWasMadeFrom() = runTest {
        val revisions = listOf(PageTextUnit(1, "Hello"), PageTextUnit(2, "Hello"))
        val scripting = FakeScripting(snapshot = snapshot(revisions))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        assertEquals(
            listOf(PageTextResult(1, "T:Hello", "Hello"), PageTextResult(2, "T:Hello", "Hello")),
            scripting.applied,
        )

        // From the memo, the source is still the text the page holds.
        translator.showOriginal()
        advanceUntilIdle()
        scripting.applied.clear()
        translator.translate()
        advanceUntilIdle()

        assertEquals(1, engine.calls.size)
        assertEquals(listOf("Hello", "Hello"), scripting.applied.map { it.source })
    }

    // MARK: - ML Kit's concurrency

    @Test
    fun translatesFourTextsAtOnceAndKeepsTheirOrder() = runTest {
        var inFlight = 0
        var most = 0
        val groups = mutableListOf<List<Pair<Int, String>>>()

        translateTextsConcurrently(
            texts = (1..10).map { "text $it" },
            each = { groups += it },
        ) { text ->
            inFlight++
            most = maxOf(most, inFlight)
            // Every call takes a moment, so they overlap unless limited.
            kotlinx.coroutines.delay(10)
            inFlight--
            "T:$text"
        }

        assertEquals(4, most)
        // Six go in the first group, the rest at the end, in input order.
        assertEquals(listOf(6, 4), groups.map { it.size })
        assertEquals((0..9).toList(), groups.flatten().map { it.first })
        assertEquals((1..10).map { "T:text $it" }, groups.flatten().map { it.second })
    }

    // MARK: - Messages

    @Test
    fun aPickedSiteRuleActsOnTheOpenPage() {
        // "Always translate" starts what a tap on "Translate page" starts.
        assertEquals(
            SiteRuleAction.TRANSLATE,
            siteRuleAction(SiteTranslationRule.ALWAYS, PageTranslationState.Idle),
        )
        assertEquals(
            SiteRuleAction.TRANSLATE,
            siteRuleAction(SiteTranslationRule.ALWAYS, PageTranslationState.Failed(PageTranslationFailure.ENGINE)),
        )
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.ALWAYS, PageTranslationState.Preparing))
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.ALWAYS, PageTranslationState.Translating))
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.ALWAYS, PageTranslationState.Translated))

        // "Never translate" puts the original back under the reader.
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, PageTranslationState.Translating),
        )
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, PageTranslationState.Translated),
        )
        // A page still preparing or downloading has not written yet, and the
        // job must not go on under the new rule either.
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, PageTranslationState.Preparing),
        )
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, PageTranslationState.NeedsDownload("en", "de")),
        )
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, PageTranslationState.Downloading),
        )
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.NEVER, PageTranslationState.Idle))
        assertEquals(
            SiteRuleAction.NONE,
            siteRuleAction(SiteTranslationRule.NEVER, PageTranslationState.Failed(PageTranslationFailure.SAME_LANGUAGE)),
        )

        // "Default" changes nothing on the page that is open.
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.DEFAULT, PageTranslationState.Idle))
        assertEquals(SiteRuleAction.NONE, siteRuleAction(SiteTranslationRule.DEFAULT, PageTranslationState.Translated))
    }

    @Test
    fun aTitleIsReportedAgainOnANewDocument() {
        val shown = mutableListOf<String>()
        val titles = PageTitleReports { shown += it }

        // A write that did not change the title says nothing.
        titles.report("News")
        titles.report("News")
        assertEquals(listOf("News"), shown)

        // The same title on the next page is that page's own title.
        titles.documentChanged()
        titles.report("News")
        assertEquals(listOf("News", "News"), shown)
    }

    @Test
    fun parsesUnitsFromThePageScript() {
        val message = parsePageTranslationMessage(
            """{"type":"units","units":[{"id":7,"text":"Hallo"},{"id":8,"text":"Welt","visible":false}]}""",
        )

        assertEquals(
            PageTranslationMessage.Units(
                listOf(
                    PageTextUnit(7, "Hallo", visible = true),
                    PageTextUnit(8, "Welt", visible = false),
                ),
            ),
            message,
        )
    }

    @Test
    fun parsesDropsFromThePageScript() {
        assertEquals(
            PageTranslationMessage.Drop(listOf(4, 9)),
            parsePageTranslationMessage("""{"type":"drop","ids":[4,9]}"""),
        )
        assertNull(parsePageTranslationMessage("""{"type":"drop","ids":[]}"""))
        assertNull(parsePageTranslationMessage("""{"type":"drop","ids":[4,"9"]}"""))
        assertNull(parsePageTranslationMessage("""{"type":"drop","ids":[-1]}"""))
        assertNull(parsePageTranslationMessage("""{"type":"drop"}"""))
        val tooMany = (1..201).joinToString(",") { it.toString() }
        assertNull(parsePageTranslationMessage("""{"type":"drop","ids":[$tooMany]}"""))
    }

    @Test
    fun ignoresOtherMessagesAndBadPayloads() {
        // The route message is the next slice's: no units, nothing to do.
        assertNull(parsePageTranslationMessage("""{"type":"route","url":"https://example.com"}"""))
        assertNull(parsePageTranslationMessage("""{"type":"units"}"""))
        assertNull(parsePageTranslationMessage("not json"))
        assertNull(parsePageTranslationMessage("""{"type":"units","units":[{"id":"7","text":"x"}]}"""))
        assertNull(parsePageTranslationMessage("""{"type":"units","units":[{"id":7.5,"text":"x"}]}"""))
        assertNull(parsePageTranslationMessage("""{"type":"units","units":[{"id":7}]}"""))
        assertNull(
            parsePageTranslationMessage(
                """{"type":"units","units":[{"id":7,"text":"${"a".repeat(5001)}"}]}""",
            ),
        )
        val tooMany = (1..201).joinToString(",") { """{"id":$it,"text":"x"}""" }
        assertNull(parsePageTranslationMessage("""{"type":"units","units":[$tooMany]}"""))
    }

    @Test
    fun aSnapshotOfAWholePageParsesFully() {
        // A real page holds far more than one message may carry.
        val units = (1..250).joinToString(",") { """{"id":$it,"text":"text $it"}""" }
        val snapshot = parsePageTextSnapshot(
            """{"lang":"en","sample":"Some page text","units":[$units]}""",
        )

        assertEquals(250, snapshot?.units?.size)
        assertEquals(PageTextUnit(1, "text 1"), snapshot?.units?.first())
        assertEquals(PageTextUnit(250, "text 250"), snapshot?.units?.last())
        // An older script said nothing about held-back text.
        assertEquals(0, snapshot?.deferred)
    }

    @Test
    fun aSnapshotKeepsVisibilityAndTheDeferredCount() {
        val snapshot = parsePageTextSnapshot(
            """{"lang":"en","sample":"Some page text","deferred":31,"units":[
                {"id":1,"text":"Hallo","visible":true},
                {"id":2,"text":"Welt","visible":false},
                {"id":3,"text":"Ohne Angabe"}
            ]}""",
        )

        assertEquals(31, snapshot?.deferred)
        assertEquals(listOf(true, false, true), snapshot?.units?.map { it.visible })
    }

    @Test
    fun aSnapshotDropsOnlyTheUnitsItCannotUse() {
        val json = """{"lang":"en","sample":"Some page text","units":[
            {"id":1,"text":"Hallo"},
            {"id":2,"text":"${"a".repeat(6000)}"},
            {"id":"3","text":"Kaputt"},
            {"id":4,"text":"Welt"}
        ]}"""

        val snapshot = parsePageTextSnapshot(json)

        // One odd unit is not a reason to translate nothing at all.
        assertEquals(listOf(PageTextUnit(1, "Hallo"), PageTextUnit(4, "Welt")), snapshot?.units)
    }

    // MARK: - Fakes

    private fun snapshot(units: List<PageTextUnit>) =
        PageTextSnapshot(lang = "en", sample = "Some page text", units = units)

    /**
     * The translator's scope. It shares the test's scheduler, so `advanceUntilIdle`
     * runs its work, but it is not a child of the test: the worker waits on the
     * page for as long as the job lives.
     */
    private fun TestScope.translationScope() = CoroutineScope(StandardTestDispatcher(testScheduler))

    private fun TestScope.pageTranslator(
        scripting: PageTranslationScripting,
        engine: PageTextTranslating,
        packs: LanguagePacks = FakePacks(),
        detecting: LanguageDetecting = FakeDetecting("en"),
        target: String = "de",
    ): PageTranslator = PageTranslator(
        scope = translationScope(),
        scripting = scripting,
        translatorFor = { _, _ -> engine },
        packs = packs,
        detecting = detecting,
        supportsLanguage = { true },
        targetLanguage = { target },
    )

    private class FakeScripting(var snapshot: PageTextSnapshot) : PageTranslationScripting {
        val applied = mutableListOf<PageTextResult>()

        /** One entry per `apply` call: what that write held. */
        val applies = mutableListOf<List<PageTextResult>>()
        var restores = 0
        var starts = 0
        var documentChanges = 0

        /** Makes a write fail, as a page that cannot take it. */
        var failsApply = false

        /** Makes the undo fail, as a page that never ran it. */
        var failsRestore = false

        /** Holds a write open, as the page does while it runs the script. */
        var applyGate: CompletableDeferred<Unit>? = null

        override suspend fun start(): PageTextSnapshot {
            starts++
            return snapshot
        }

        override suspend fun apply(results: List<PageTextResult>) {
            applies += results
            // Not cancellable: a write already handed to WebKit runs to the
            // end, so what comes after it must check the job itself.
            applyGate?.let { gate -> withContext(NonCancellable) { gate.await() } }
            if (failsApply) error("the page is gone")
            applied += results
        }

        override suspend fun restore() {
            restores++
            if (failsRestore) error("the page is gone")
        }

        override fun documentChanged() {
            documentChanges++
        }
    }

    /** A scripting whose `start()` stays open until the test says so. */
    private class SlowStartScripting(
        private val snapshot: PageTextSnapshot,
        private val gate: CompletableDeferred<Unit>,
    ) : PageTranslationScripting {
        val applied = mutableListOf<PageTextResult>()

        override suspend fun start(): PageTextSnapshot {
            gate.await()
            return snapshot
        }

        override suspend fun apply(results: List<PageTextResult>) {
            applied += results
        }

        override suspend fun restore() = Unit
    }

    /** A page that grew while its language pack was being downloaded. */
    private class GrowingScripting : PageTranslationScripting {
        val applied = mutableListOf<PageTextResult>()
        var starts = 0

        override suspend fun start(): PageTextSnapshot {
            starts++
            return if (starts == 1) {
                PageTextSnapshot("en", "Some page text", listOf(PageTextUnit(1, "Hello")))
            } else {
                PageTextSnapshot(
                    "en",
                    "Some page text",
                    listOf(PageTextUnit(1, "Hello"), PageTextUnit(2, "Late")),
                )
            }
        }

        override suspend fun apply(results: List<PageTextResult>) {
            applied += results
        }

        override suspend fun restore() = Unit
    }

    /** A page whose second read waits, as it does after the pack downloaded. */
    private class GatedSecondStartScripting(
        private val snapshot: PageTextSnapshot,
        private val gate: CompletableDeferred<Unit>,
    ) : PageTranslationScripting {
        val applied = mutableListOf<PageTextResult>()
        var starts = 0

        override suspend fun start(): PageTextSnapshot {
            starts++
            if (starts > 1) gate.await()
            return snapshot
        }

        override suspend fun apply(results: List<PageTextResult>) {
            applied += results
        }

        override suspend fun restore() = Unit
    }

    /**
     * Translates in [group]-sized groups, as ML Kit answers. [gate] holds a
     * call open from call number [holdFrom] on, [failOn] makes that call fail,
     * [afterFirstGroup] holds the call once its first group is written.
     */
    private class FakeEngine(
        private val gate: CompletableDeferred<Unit>? = null,
        private val group: Int = 6,
        private val failOn: Set<Int> = emptySet(),
        private val holdFrom: Int = 0,
        private val afterFirstGroup: CompletableDeferred<Unit>? = null,
    ) : PageTextTranslating {
        val calls = mutableListOf<List<String>>()
        var closes = 0

        override suspend fun translate(
            texts: List<String>,
            each: suspend (List<Pair<Int, String>>) -> Unit,
        ) {
            val call = calls.size
            calls += texts
            if (gate != null && call >= holdFrom) gate.await()
            if (call in failOn) error("engine down")
            var at = 0
            while (at < texts.size) {
                val end = minOf(at + group, texts.size)
                each((at until end).map { index -> index to "T:${texts[index]}" })
                if (afterFirstGroup != null && end == group) afterFirstGroup.await()
                at = end
            }
        }

        override fun close() {
            closes++
        }
    }

    private class FakePacks(
        private val downloaded: Boolean = true,
        /** Holds a download open, so the test can cancel while it runs. */
        private val gate: CompletableDeferred<Unit>? = null,
    ) : LanguagePacks {
        val downloads = mutableListOf<String>()

        override suspend fun isDownloaded(lang: String): Boolean = downloaded

        override suspend fun download(lang: String) {
            downloads += lang
            gate?.await()
        }
    }

    private class FakeDetecting(private val result: String?) : LanguageDetecting {
        override suspend fun detect(sample: String): String? = result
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
