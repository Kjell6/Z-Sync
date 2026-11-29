package de.kjell.zencompanion

import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.ui.browser.translation.LanguageDetecting
import de.kjell.zencompanion.ui.browser.translation.LanguagePacks
import de.kjell.zencompanion.ui.browser.translation.PageTextLane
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
import de.kjell.zencompanion.ui.browser.translation.TranslationDownloadPrompts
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
        // One lane per chunk: the visible unit alone, then the near ones.
        assertEquals(listOf(2), queue.next(limit = 8).map { it.id })
        assertEquals(listOf(1, 3), queue.next(limit = 8).map { it.id })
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
        // The promoted unit is visible, so it is a chunk of its own; the near
        // ones follow in the next chunk.
        val promoted = queue.next(limit = 8)
        assertEquals(listOf(3), promoted.map { it.id })
        val taken = queue.next(limit = 8)
        assertEquals(listOf(2, 1), taken.map { it.id })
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
    fun theQueueIgnoresADropBuiltBeforeTheUnitWasPosted() {
        val queue = PageTranslationQueue()
        queue.enqueue(listOf(PageTextUnit(1, "newer", PageTextLane.VISIBLE, seq = 10)))

        // The snapshot read this text after the drop was built: the drop is
        // stale and must not take the newer text out of the queue.
        queue.drop(listOf(1), seq = 5)
        assertTrue(queue.contains(1))

        queue.drop(listOf(1), seq = 11)
        assertFalse(queue.contains(1))

        // A drop that carries no seq keeps the older rule.
        queue.enqueue(listOf(PageTextUnit(2, "old", PageTextLane.NEAR)))
        queue.drop(listOf(2))
        assertFalse(queue.contains(2))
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
        val first = queue.next(limit = queue.size)
        assertEquals(1, first.size)
        assertEquals(PageTextUnit(PageTranslationMaxSnapshotUnits + 2, "seen"), first.first())
        val rest = queue.next(limit = queue.size)
        assertEquals(PageTranslationMaxSnapshotUnits, rest.size)
        assertEquals("changed", rest.first { it.id == 1 }.text)
    }

    @Test
    fun theQueueTakesFarTextAfterTheTextNearTheViewport() {
        val queue = PageTranslationQueue()
        queue.enqueue(
            listOf(
                PageTextUnit(1, "far", PageTextLane.FAR),
                PageTextUnit(2, "visible", PageTextLane.VISIBLE),
                PageTextUnit(3, "near", PageTextLane.NEAR),
                PageTextUnit(4, "far too", PageTextLane.FAR),
            ),
        )

        assertEquals(listOf(2), queue.next(limit = 2).map { it.id })
        assertTrue(queue.hasNear)
        assertTrue(queue.hasFar)
        // The near lane, then the far one, each a chunk of its own.
        assertEquals(listOf(3), queue.next(limit = 8).map { it.id })
        assertEquals(listOf(1, 4), queue.next(limit = 8).map { it.id })
        assertTrue(queue.isEmpty)
    }

    @Test
    fun theQueueMovesAUnitBetweenLanes() {
        val queue = PageTranslationQueue()
        queue.enqueue(
            listOf(
                PageTextUnit(1, "far one", PageTextLane.FAR),
                PageTextUnit(2, "far two", PageTextLane.FAR),
                PageTextUnit(3, "near three", PageTextLane.NEAR),
            ),
        )

        // The script re-posts a unit when it moves instead of dropping it: the
        // id keeps its newest text and changes lane.
        queue.enqueue(listOf(PageTextUnit(2, "far two", PageTextLane.NEAR)))
        queue.enqueue(listOf(PageTextUnit(3, "near three", PageTextLane.FAR)))

        assertEquals(3, queue.size)
        val taken = queue.next(limit = 8)
        // Lane priority per chunk: the near unit first, then the far ones.
        assertEquals(listOf(2), taken.map { it.id })
        assertEquals(listOf(PageTextLane.NEAR), taken.map { it.lane })
        val rest = queue.next(limit = 8)
        assertEquals(listOf(1, 3), rest.map { it.id })
        assertEquals(listOf(PageTextLane.FAR, PageTextLane.FAR), rest.map { it.lane })
    }

    @Test
    fun theQueueLeavesOutFarUnitsFirstAtThePageLimit() {
        val queue = PageTranslationQueue()
        queue.enqueue(
            (1 until PageTranslationMaxSnapshotUnits).map {
                PageTextUnit(it, "text $it", PageTextLane.NEAR)
            },
        )

        // The last place goes to the near unit; the far one is the first left out.
        val farId = PageTranslationMaxSnapshotUnits
        val nearId = PageTranslationMaxSnapshotUnits + 1
        queue.enqueue(
            listOf(
                PageTextUnit(farId, "far", PageTextLane.FAR),
                PageTextUnit(nearId, "near", PageTextLane.NEAR),
            ),
        )

        assertEquals(PageTranslationMaxSnapshotUnits, queue.size)
        assertFalse(queue.contains(farId))
        assertTrue(queue.contains(nearId))
    }

    @Test
    fun aSnapshotUsesThePageSeqNotTheOrderMessagesArrivedIn() {
        val queue = PageTranslationQueue()
        // Both posts arrived before the snapshot's answer, but the page built
        // one before its read began (seq 1) and one after it (seq 3).
        queue.enqueue(
            listOf(
                PageTextUnit(1, "Old", PageTextLane.NEAR, seq = 1),
                PageTextUnit(2, "Newer", PageTextLane.NEAR, seq = 3),
            ),
        )

        queue.mergeSnapshot(
            listOf(
                PageTextUnit(1, "New", PageTextLane.NEAR, seq = 2),
                PageTextUnit(2, "New two", PageTextLane.NEAR, seq = 2),
            ),
            seq = 2,
        )

        val taken = queue.next(limit = 8)
        assertEquals(2, taken.size)
        // The snapshot read the page after "Old" was posted: it wins.
        assertEquals("New", taken.single { it.id == 1 }.text)
        // "Newer" was posted after the read: the snapshot must not replace it.
        assertEquals("Newer", taken.single { it.id == 2 }.text)
    }

    @Test
    fun aSnapshotDropsQueuedTextTheFreshReadMovedOutOfRange() {
        val queue = PageTranslationQueue()
        queue.enqueue(
            listOf(
                PageTextUnit(1, "Visible", PageTextLane.VISIBLE, seq = 1),
                PageTextUnit(2, "Near", PageTextLane.NEAR, seq = 1),
                PageTextUnit(3, "Posted later", PageTextLane.NEAR, seq = 6),
            ),
        )

        // The fresh read saw the page after seq 5: it reports only unit 2 as
        // near. Unit 1 was held back (or dropped), so it must not run as
        // visible ahead of the text the read still sees.
        queue.mergeSnapshot(
            listOf(PageTextUnit(2, "Near", PageTextLane.NEAR, seq = 5)),
            seq = 5,
        )

        assertFalse(queue.contains(1))
        // Text posted after the read keeps its place.
        assertTrue(queue.contains(3))
        assertEquals(listOf(2, 3), queue.next(limit = 8).map { it.id }.sorted())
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
        // bigger chunks. A chunk never mixes the lanes.
        assertEquals(listOf(8, 8, 4, 20), engine.calls.map { it.size })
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

    // MARK: - The rest of the page

    @Test
    fun asksForTheRestOfThePageOnceAndTranslatesItLast() = runTest {
        val visible = (1..2).map { PageTextUnit(it, "visible $it") }
        val near = (101..102).map { PageTextUnit(it, "near $it", PageTextLane.NEAR) }
        val far = (201..202).map { PageTextUnit(it, "far $it", PageTextLane.FAR) }
        val scripting = FakeScripting(snapshot = snapshot(visible + near))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)
        scripting.onFill = { translator.receive(far) }

        translator.translate()
        advanceUntilIdle()

        // Asked for once, when nothing around the viewport is left.
        assertEquals(1, scripting.fills)
        assertEquals(
            (1..2).map { "visible $it" } + (101..102).map { "near $it" } + (201..202).map { "far $it" },
            engine.calls.flatten(),
        )
        assertEquals(6, scripting.applied.size)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aFarUnitPostedAgainAsNearGoesBeforeFarTextBehindIt() = runTest {
        val gate = CompletableDeferred<Unit>()
        val visible = (1..8).map { PageTextUnit(it, "visible $it") }
        val scripting = FakeScripting(snapshot = snapshot(visible))
        val engine = FakeEngine(gate = gate)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()
        // The first chunk is in the engine while the page reports three far
        // units, then the reader scrolls to the last of them.
        translator.receive(
            listOf(
                PageTextUnit(200, "far 200", PageTextLane.FAR),
                PageTextUnit(201, "far 201", PageTextLane.FAR),
                PageTextUnit(202, "far 202", PageTextLane.FAR),
            ),
        )
        translator.receive(listOf(PageTextUnit(202, "far 202", PageTextLane.NEAR)))
        gate.complete(Unit)
        advanceUntilIdle()

        // The promoted unit comes before the far text behind it, in a chunk of
        // its own: the near lane goes before the far one.
        assertEquals(3, engine.calls.size)
        assertEquals(listOf("far 202"), engine.calls[1])
        assertEquals(listOf("far 200", "far 201"), engine.calls[2])
    }

    @Test
    fun farWorkKeepsThePageTranslated() = runTest {
        val gate = CompletableDeferred<Unit>()
        val visible = listOf(PageTextUnit(1, "Hello"))
        val far = (201..202).map { PageTextUnit(it, "far $it", PageTextLane.FAR) }
        val scripting = FakeScripting(snapshot = snapshot(visible))
        // The visible chunk answers; the far chunk after it waits.
        val engine = FakeEngine(gate = gate, holdFrom = 1)
        val translator = pageTranslator(scripting, engine)
        scripting.onFill = { translator.receive(far) }

        translator.translate()
        advanceUntilIdle()

        // The visible text is on the page and the far chunk is in the engine.
        // The call itself is what proves it started: `fills` alone would pass
        // even if the far request had not reached the engine yet.
        assertEquals(2, engine.calls.size)
        assertEquals(listOf("far 201", "far 202"), engine.calls[1])
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(1, scripting.applied.size)
        assertEquals(1, scripting.fills)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(3, scripting.applied.size)
        assertEquals(PageTranslationState.Translated, translator.state.value)
        // Asked for once, not again when the far lane ran out.
        assertEquals(1, scripting.fills)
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
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = LateAnswerEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()
        assertEquals(PageTranslationState.Translating, translator.state.value)

        translator.showOriginal()
        advanceUntilIdle()
        // The engine answers after the job is gone, as Apple's does while its
        // call winds down: the run token is what keeps that write out.
        engine.release()
        advanceUntilIdle()

        assertEquals(1, engine.deliveries)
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
    fun aSecondFailedUndoStillOffersShowOriginal() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        scripting.failsRestore = true
        val translator = pageTranslator(scripting, FakeEngine())

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)

        // The job that wrote is gone after the first undo, but the page still
        // holds its text: a second failure has to keep the undo on offer too.
        translator.showOriginal()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)

        translator.showOriginal()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(2, scripting.restores)
    }

    @Test
    fun aCancelledRunThatNeverWroteGoesIdleEvenWhenTheUndoFails() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = SlowStartScripting(snapshot(listOf(PageTextUnit(1, "Hello"))), gate)
        // The page never installed the script, so the undo has nothing to run.
        scripting.failsRestore = true
        val translator = pageTranslator(scripting, FakeEngine())

        translator.translate()
        runCurrent()
        assertEquals(PageTranslationState.Preparing, translator.state.value)
        assertEquals(1, scripting.starts)

        // The reader shows the original before the page script was installed:
        // nothing was written, so a failed undo must not offer the undo on a
        // page that never changed.
        translator.showOriginal()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, scripting.restores)
        assertTrue(scripting.applied.isEmpty())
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
        // The worker really asked the page for its script.
        assertEquals(1, scripting.starts)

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
    fun anAutomaticRunStopsWhenTheSiteSaysNeverWhileItReads() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = SlowStartScripting(snapshot(listOf(PageTextUnit(1, "Hello"))), gate)
        val engine = FakeEngine()
        var rule = SiteTranslationRule.DEFAULT
        val translator = pageTranslator(scripting, engine, currentSiteRule = { rule })

        translator.autoTranslate()
        runCurrent()
        assertEquals(PageTranslationState.Preparing, translator.state.value)
        assertEquals(1, scripting.starts)

        // Another tab marks the site "Never translate" while this page is still
        // being read. Nothing of this run may reach the page afterwards.
        rule = SiteTranslationRule.NEVER
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(engine.calls.isEmpty())
        assertTrue(scripting.applied.isEmpty())
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    @Test
    fun aTapStillTranslatesWhileTheSiteSaysNever() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = SlowStartScripting(snapshot(listOf(PageTextUnit(1, "Hello"))), gate)
        val engine = FakeEngine()
        val translator = pageTranslator(
            scripting,
            engine,
            currentSiteRule = { SiteTranslationRule.NEVER },
        )

        // The reader's own tap is a request of theirs, not the site's rule: it
        // translates the page they asked for.
        translator.translate()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(listOf("Hello")), engine.calls)
        assertEquals(PageTranslationState.Translated, translator.state.value)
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
        // The run has real work in flight: the zero-write check below is not
        // passing because nothing ever started.
        assertEquals(listOf(listOf("Hello")), engine.calls)
        assertEquals(PageTranslationState.Translating, translator.state.value)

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
    fun aDropBuiltBeforeTheSnapshotSparesTheUnitItSawAgain() = runTest {
        val gate = CompletableDeferred<Unit>()
        val units = listOf(PageTextUnit(1, "Hello"), PageTextUnit(2, "Near", visible = false))
        val scripting = SlowStartScripting(snapshot(units, seq = 7), gate)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()

        // Built before the read began (5 < 7): the page then saw the unit near
        // again, so the snapshot holds the newer word and it is translated.
        translator.drop(listOf(2), seq = 5)
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(setOf(1, 2), scripting.applied.map { it.id }.toSet())
        assertEquals(setOf("Hello", "Near"), engine.calls.flatten().toSet())
    }

    @Test
    fun aDropBuiltAfterTheSnapshotKeepsTheUnitOut() = runTest {
        val gate = CompletableDeferred<Unit>()
        val units = listOf(PageTextUnit(1, "Hello"), PageTextUnit(2, "Near", visible = false))
        val scripting = SlowStartScripting(snapshot(units, seq = 7), gate)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()

        // Built after the read (9 > 7): the unit left the near zone since.
        translator.drop(listOf(2), seq = 9)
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
        val scripting = GatedSecondStartScripting(snapshot(listOf(PageTextUnit(1, "Old")), seq = 2), freshStart)
        val packs = FakePacks(downloaded = false)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine, packs = packs)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        // The page changed after the fresh read was asked for but before its
        // answer merged: that message's seq is higher than the read's, so the
        // newer text wins even though both arrived before the merge.
        translator.confirmDownload()
        runCurrent()
        translator.receive(listOf(PageTextUnit(1, "New", seq = 3)))
        freshStart.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(listOf("New")), engine.calls)
        assertEquals("T:New", scripting.applied.single().text)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun textPostedBeforeTheFirstReadIsOrderedByThePageNotByItsArrival() = runTest {
        val gate = CompletableDeferred<Unit>()
        // The read began at seq 2. Both posts arrived before its answer, but
        // one was built before the read (seq 1) and one after it (seq 3).
        val scripting = SlowStartScripting(
            snapshot(
                listOf(PageTextUnit(1, "Snapshot one"), PageTextUnit(2, "Snapshot two")),
                seq = 2,
            ),
            gate,
        )
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        runCurrent()
        translator.receive(listOf(PageTextUnit(1, "Posted before", seq = 1)))
        translator.receive(listOf(PageTextUnit(2, "Posted after", seq = 3)))
        gate.complete(Unit)
        advanceUntilIdle()

        // The snapshot read the page after "Posted before" was built, so it
        // replaces it; "Posted after" is newer than the read and stays.
        assertEquals(
            listOf("T:Posted after", "T:Snapshot one"),
            scripting.applied.map { it.text }.sorted(),
        )
    }

    @Test
    fun aFreshSnapshotReplacesTextQueuedBeforeItWasRead() = runTest {
        val freshStart = CompletableDeferred<Unit>()
        val scripting = TwoSnapshotScripting(
            first = snapshot(listOf(PageTextUnit(1, "Old")), seq = 1),
            second = snapshot(listOf(PageTextUnit(1, "New")), seq = 2),
            gate = freshStart,
        )
        val packs = FakePacks(downloaded = false)
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine, packs = packs)

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.NeedsDownload("en", "de"), translator.state.value)

        // The title changed from "Old" to "New" before the page was read again:
        // the fresh answer is newer than the queue entry it replaces.
        translator.confirmDownload()
        runCurrent()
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
        // Two near units are posted, and only one leaves the zone: the other
        // still reaches the engine, so the drop really removed something.
        translator.receive(
            listOf(
                PageTextUnit(2, "Near", visible = false),
                PageTextUnit(3, "Stays", visible = false),
            ),
        )
        translator.drop(listOf(2))
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("Hello", "Stays"), engine.calls.flatten())
        assertEquals(listOf(1, 3), scripting.applied.map { it.id })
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
        // instead of calling itself translated. The write really reached
        // apply(); only the page's refusal kept it out.
        assertEquals(listOf(listOf(PageTextResult(1, "T:Hello", "Hello"))), scripting.applies)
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
        // written and the page counts as translated. The later chunk really
        // reached the engine with texts 9 through 28.
        assertEquals((9..28).map { "text $it" }, engine.calls[1])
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

    @Test
    fun aFailedRollbackAfterAPartialWriteKeepsShowOriginal() = runTest {
        val units = (1..6).map { PageTextUnit(it, "text $it") }
        val scripting = FakeScripting(snapshot = snapshot(units))
        // One group reaches the page, then the rest of the chunk dies.
        val engine = HalfFailingEngine(group = 3)
        val translator = pageTranslator(scripting, engine)
        // And the undo cannot reach the page either.
        scripting.failsRestore = true

        translator.translate()
        advanceUntilIdle()

        // The page holds three translated units the undo did not take back:
        // the menu keeps offering it instead of saying the page failed.
        assertEquals(3, scripting.applied.size)
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, translator.state.value),
        )
        assertEquals(1, scripting.restores)

        // The reader tries again, and this time the page gives its text back.
        scripting.failsRestore = false
        translator.showOriginal()
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(2, scripting.restores)
    }

    @Test
    fun aFailedRollbackAfterAPartialWriteStillFailsWhenTheOriginalComesBack() = runTest {
        val units = (1..6).map { PageTextUnit(it, "text $it") }
        val scripting = FakeScripting(snapshot = snapshot(units))
        val engine = HalfFailingEngine(group = 3)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // The undo worked: the page is its own again, so the failure stands.
        assertEquals(3, scripting.applied.size)
        assertEquals(1, scripting.restores)
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
    }

    @Test
    fun anEmptyEngineAnswerDoesNotReportATranslation() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = EmptyAnswerEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // Nothing reached the page: it is still its own text, so the job did
        // not translate it and says why. The request really reached the empty
        // engine.
        assertEquals(listOf(listOf("Hello")), engine.calls)
        assertTrue(scripting.applied.isEmpty())
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertEquals(1, scripting.restores)
    }

    @Test
    fun anEmptyEngineAnswerStaysQuietForAutomaticTranslation() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = EmptyAnswerEngine()
        val translator = pageTranslator(scripting, engine)

        translator.autoTranslate()
        advanceUntilIdle()

        // The automatic run really reached the engine: the empty page below is
        // not just a run that never started.
        assertEquals(listOf(listOf("Hello")), engine.calls)
        assertTrue(scripting.applied.isEmpty())
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    @Test
    fun anEmptyAnswerForTheOnlyNearTextDoesNotReportATranslation() = runTest {
        // Nothing on screen: the page's only text is one paragraph below it.
        val scripting = FakeScripting(
            snapshot = snapshot(listOf(PageTextUnit(1, "Near", visible = false))),
        )
        val engine = EmptyAnswerEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // The engine really had the only text and had nothing for it: the page
        // is still its own, so the menu offers a retry instead of Show original.
        assertEquals(listOf(listOf("Near")), engine.calls)
        assertTrue(scripting.applied.isEmpty())
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
    }

    @Test
    fun aPageWithNoTextAtAllTranslatesWhatArrivesLater() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(emptyList()))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // Nothing to translate is not a failure: the worker stays for the
        // text the page may still report.
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertTrue(engine.calls.isEmpty())

        translator.receive(listOf(PageTextUnit(2, "More text")))
        advanceUntilIdle()

        assertEquals(listOf("T:More text"), scripting.applied.map { it.text })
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
    fun aTitleReadThatFinishesAfterTheDocumentChangedIsDropped() {
        val shown = mutableListOf<String>()
        val titles = PageTitleReports { shown += it }
        val read = titles.generation

        // The read started on the old document and answers after a new one went
        // into the page: its title is not this document's.
        titles.documentChanged()
        titles.report("Old page", read)

        assertTrue(shown.isEmpty())
        // The same title, read on the new document, is reported.
        titles.report("Old page", titles.generation)
        assertEquals(listOf("Old page"), shown)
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
    fun aMessageAndASnapshotCarryThePageSeq() {
        val message = parsePageTranslationMessage(
            """{"type":"units","seq":7,"units":[{"id":7,"text":"Hallo"}]}""",
        )
        assertEquals(listOf(7), (message as PageTranslationMessage.Units).units.map { it.seq })

        // An older script said nothing: that counts as the lowest order.
        val older = parsePageTranslationMessage(
            """{"type":"units","units":[{"id":7,"text":"Hallo"}]}""",
        )
        assertEquals(listOf(0), (older as PageTranslationMessage.Units).units.map { it.seq })

        val snapshot = parsePageTextSnapshot(
            """{"seq":12,"units":[{"id":1,"text":"Hallo"}]}""",
        )
        assertEquals(12, snapshot?.seq)
        assertEquals(listOf(12), snapshot?.units?.map { it.seq })
        assertEquals(0, parsePageTextSnapshot("""{"units":[]}""")?.seq)
    }

    @Test
    fun aSnapshotWithoutAUnitsArrayIsNotAccepted() {
        // The script always says what it holds. Without the array nothing can
        // be translated, and an empty list would report the page translated.
        assertNull(parsePageTextSnapshot("""{"lang":"en","sample":"Some page text"}"""))
        assertNull(parsePageTextSnapshot("""{"lang":"en","sample":"Some page text","units":{}}"""))
        assertNull(parsePageTextSnapshot("""{"lang":"en","sample":"Some page text","units":null}"""))
        // An empty page is still a page.
        assertEquals(emptyList<PageTextUnit>(), parsePageTextSnapshot("""{"units":[]}""")?.units)
    }

    @Test
    fun parsesDropsFromThePageScript() {
        assertEquals(
            PageTranslationMessage.Drop(listOf(4, 9)),
            parsePageTranslationMessage("""{"type":"drop","ids":[4,9]}"""),
        )
        // The script's seq orders the drop against a snapshot's read.
        assertEquals(
            PageTranslationMessage.Drop(listOf(4, 9), 12),
            parsePageTranslationMessage("""{"type":"drop","ids":[4,9],"seq":12}"""),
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
    fun aSnapshotAndAMessageCarryTheLane() {
        val snapshot = parsePageTextSnapshot(
            """{"units":[
                {"id":1,"text":"Hallo","visible":true,"lane":"visible"},
                {"id":2,"text":"Welt","visible":false,"lane":"far"},
                {"id":3,"text":"Ohne Angabe"},
                {"id":4,"text":"Nicht sichtbar","visible":false}
            ]}""",
        )

        // A missing lane comes from the old flag; the rest of the page is near.
        assertEquals(
            listOf(PageTextLane.VISIBLE, PageTextLane.FAR, PageTextLane.VISIBLE, PageTextLane.NEAR),
            snapshot?.units?.map { it.lane },
        )
        assertEquals(listOf(true, false, true, false), snapshot?.units?.map { it.visible })

        assertEquals(
            PageTranslationMessage.Units(listOf(PageTextUnit(7, "Hallo", PageTextLane.FAR))),
            parsePageTranslationMessage(
                """{"type":"units","units":[{"id":7,"text":"Hallo","visible":false,"lane":"far"}]}""",
            ),
        )
    }

    @Test
    fun anUnknownLaneMakesAUnitInvalid() {
        // A unit the app cannot place is malformed, like any other wrong field.
        assertNull(parsePageTranslationMessage("""{"type":"units","units":[{"id":7,"text":"x","lane":"middle"}]}"""))
        assertNull(parsePageTranslationMessage("""{"type":"units","units":[{"id":7,"text":"x","lane":2}]}"""))
        // A snapshot leaves that one unit out instead of the whole page.
        val snapshot = parsePageTextSnapshot(
            """{"units":[{"id":1,"text":"Hallo"},{"id":2,"text":"Kaputt","lane":"middle"}]}""",
        )
        assertEquals(listOf(PageTextUnit(1, "Hallo")), snapshot?.units)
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

    @Test
    fun theQueueKeepsItsIndexThroughMovesAndDrops() {
        val queue = PageTranslationQueue()
        queue.enqueue((1..6).map { PageTextUnit(it, "text $it", PageTextLane.NEAR) })

        // Two units are posted again into other lanes, and one of them is then
        // dropped. The lane index has to follow both moves, or a stale place
        // in the old lane would hand the unit out twice or never.
        queue.enqueue(listOf(PageTextUnit(2, "two far", PageTextLane.FAR)))
        queue.enqueue(listOf(PageTextUnit(5, "five visible", PageTextLane.VISIBLE)))
        queue.drop(listOf(5))

        assertEquals(5, queue.size)
        assertFalse(queue.contains(5))
        // The moved unit is at the end of its new lane, in the order posted.
        val near = queue.next(limit = 8)
        assertEquals(listOf(1, 3, 4, 6), near.map { it.id })
        val far = queue.next(limit = 8)
        assertEquals(listOf(2), far.map { it.id })
        assertEquals("two far", far.single().text)
        assertTrue(queue.isEmpty)
    }

    @Test
    fun aRejectedVisibleWriteStillEndsTheVisiblePhase() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        // The page changed the text while the answer was on its way: the script
        // skipped the write, so nothing reached the page.
        scripting.rejectsWrites = true
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // The engine really answered the visible text; the page rejected it.
        assertEquals(listOf(listOf("Hello")), engine.calls)
        // The engine answered the text on screen, so the visible phase ends
        // there. What the page did with the answer is the script's business: it
        // re-emits the text the page changed.
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(0, scripting.restores)
        // The worker really handed the page the write it rejected.
        assertEquals(listOf(listOf(PageTextResult(1, "T:Hello", "Hello"))), scripting.applies)
        assertTrue(scripting.applied.isEmpty())

        // The page reports its new text: it goes through the visible lane and
        // is written, and the page stays translated.
        scripting.rejectsWrites = false
        translator.receive(listOf(PageTextUnit(1, "Hello there", PageTextLane.VISIBLE)))
        advanceUntilIdle()

        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals("T:Hello there", scripting.applied.last().text)
    }

    @Test
    fun aLaterChunkThatThrowsKeepsTheUndoOnOffer() = runTest {
        val visible = (1..2).map { PageTextUnit(it, "visible $it") }
        val near = (101..102).map { PageTextUnit(it, "near $it", PageTextLane.NEAR) }
        val scripting = FakeScripting(snapshot = snapshot(visible + near))
        val engine = FakeEngine(group = 1, failAfterFirstGroup = setOf(1))
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // The visible chunk answered and was written. The near chunk wrote its
        // first unit and then threw: what landed stays, and the run is not
        // called untranslated because of it.
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(0, scripting.restores)
        assertEquals(listOf(1, 2, 101), scripting.applied.map { it.id })
    }

    @Test
    fun theEngineHavingNothingForTheVisibleTextFailsTheJob() = runTest {
        val visible = (1..2).map { PageTextUnit(it, "visible $it") }
        val near = (101..103).map { PageTextUnit(it, "near $it", PageTextLane.NEAR) }
        val scripting = FakeScripting(snapshot = snapshot(visible + near))
        val translator = pageTranslator(scripting, EmptyForVisibleEngine())

        translator.translate()
        advanceUntilIdle()

        // Nothing on screen got an answer, so the near text having one does not
        // make this a translated page.
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertTrue(scripting.applied.isEmpty())
        assertEquals(1, scripting.restores)
    }

    @Test
    fun aStaleDropDoesNotRemoveNewerTextFromTheQueue() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val engine = FakeEngine(gate = gate)
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()
        assertEquals(1, engine.calls.size)

        // A post built after the snapshot is in the queue behind the held
        // chunk; a drop built before that post must not take it out.
        translator.receive(listOf(PageTextUnit(2, "Later", PageTextLane.VISIBLE, seq = 10)))
        advanceUntilIdle()
        translator.drop(listOf(2), seq = 5)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, engine.calls.size)
        assertEquals(listOf("Later"), engine.calls[1])
    }

    @Test
    fun aBackgroundPageDoesNotConsumeTheDownloadQuestion() = runTest {
        val prompts = TranslationDownloadPrompts()
        val packs = FakePacks(downloaded = false)
        val background = pageTranslator(
            FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello")))),
            FakeEngine(),
            packs = packs,
            automaticDownloads = prompts,
        )
        val foreground = pageTranslator(
            FakeScripting(snapshot = snapshot(listOf(PageTextUnit(2, "Hello")))),
            FakeEngine(),
            packs = packs,
            automaticDownloads = prompts,
        )

        // A page the reader is not looking at waits instead of asking.
        background.autoTranslate(allowDownloadPrompt = false)
        advanceUntilIdle()
        assertEquals(PageTranslationState.Idle, background.state.value)

        // The page on screen can still claim the pair for its own question.
        foreground.autoTranslate()
        advanceUntilIdle()
        assertTrue(foreground.state.value is PageTranslationState.NeedsDownload)
    }

    @Test
    fun aDeferredPageAsksOnceItIsOnScreen() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val translator = pageTranslator(
            scripting,
            FakeEngine(),
            packs = FakePacks(downloaded = false),
        )

        translator.autoTranslate(allowDownloadPrompt = false)
        advanceUntilIdle()
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertEquals(1, scripting.starts)

        // On screen the question can be shown, and the page asks for the pack.
        translator.pageBecameActive()
        advanceUntilIdle()
        assertTrue(translator.state.value is PageTranslationState.NeedsDownload)
        assertEquals(2, scripting.starts)
    }

    @Test
    fun aPageThatLeftTheScreenWhilePreparingDoesNotClaimTheDownloadQuestion() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = SlowStartScripting(snapshot(listOf(PageTextUnit(1, "Hello"))), gate)
        val packs = FakePacks(downloaded = false)
        var active = true
        val translator = pageTranslator(scripting, FakeEngine(), packs = packs, isActive = { active })

        translator.autoTranslate(allowDownloadPrompt = true)
        runCurrent()
        assertEquals(PageTranslationState.Preparing, translator.state.value)

        // The reader swiped to another page while this one was being read.
        active = false
        gate.complete(Unit)
        advanceUntilIdle()

        // The question can only be shown on screen: the pair is not claimed.
        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(packs.downloads.isEmpty())

        // Back on screen, the page asks its own question.
        active = true
        translator.pageBecameActive()
        advanceUntilIdle()
        assertTrue(translator.state.value is PageTranslationState.NeedsDownload)
    }

    @Test
    fun aPageCoveredByTheOverviewWhilePreparingDoesNotClaimTheDownloadQuestion() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = SlowStartScripting(snapshot(listOf(PageTextUnit(1, "Hello"))), gate)
        val packs = FakePacks(downloaded = false)
        // The tab stays the active one: the overview only covers the page.
        var visible = true
        val translator = pageTranslator(
            scripting,
            FakeEngine(),
            packs = packs,
            isVisible = { visible },
        )

        translator.autoTranslate(allowDownloadPrompt = true)
        runCurrent()
        assertEquals(PageTranslationState.Preparing, translator.state.value)

        // The reader opens the tab overview while the page is still being read.
        // The active tab does not change, but the question would be under the
        // overview, so it may not be claimed now.
        visible = false
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(PageTranslationState.Idle, translator.state.value)
        assertTrue(packs.downloads.isEmpty())

        // The overview closes: the page is on screen and asks its own question.
        visible = true
        translator.pageBecameActive()
        advanceUntilIdle()
        assertTrue(translator.state.value is PageTranslationState.NeedsDownload)
    }

    @Test
    fun aPageThatCameOnScreenWhilePreparingAsksWithoutAnotherSwitch() = runTest {
        val gate = CompletableDeferred<Unit>()
        val scripting = SlowStartScripting(snapshot(listOf(PageTextUnit(1, "Hello"))), gate)
        val packs = FakePacks(downloaded = false)
        var active = false
        val translator = pageTranslator(scripting, FakeEngine(), packs = packs, isActive = { active })

        // Automatic translation started while the page was in the background.
        translator.autoTranslate(allowDownloadPrompt = false)
        runCurrent()
        assertEquals(PageTranslationState.Preparing, translator.state.value)

        // The page came on screen before the page was even read.
        active = true
        translator.pageBecameActive()
        gate.complete(Unit)
        advanceUntilIdle()

        // The question is asked as preparation reaches it: no second switch.
        assertTrue(translator.state.value is PageTranslationState.NeedsDownload)
        assertEquals(1, scripting.starts)
    }

    @Test
    fun aTranslateTapWhileTheUndoIsOnThePageRunsOnceItIsFree() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val gate = CompletableDeferred<Unit>()
        scripting.restoreGate = gate
        val translator = pageTranslator(scripting, FakeEngine())

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)

        translator.showOriginal()
        runCurrent()
        assertEquals(1, scripting.restores)

        // The undo is still on the page: a run started now would share the
        // document with it, and the restore would wipe what it wrote. The tap
        // waits for it instead of being lost.
        translator.translate()
        runCurrent()
        assertEquals(1, scripting.starts)

        gate.complete(Unit)
        advanceUntilIdle()

        // The tap was not dropped: it ran once the page was free.
        assertEquals(2, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(listOf("T:Hello", "T:Hello"), scripting.applied.map { it.text })
    }

    @Test
    fun aSecondUndoWaitsForTheFirstOneOnThePage() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        scripting.restoreGates += first
        scripting.restoreGates += second
        val translator = pageTranslator(scripting, FakeEngine())

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Translated, translator.state.value)

        translator.showOriginal()
        runCurrent()
        translator.showOriginal()
        runCurrent()

        // One undo at a time: the second waits behind the one on the page.
        assertEquals(1, scripting.restores)

        // The undo on the page owns the document: the tap waits for it.
        translator.translate()
        runCurrent()
        assertEquals(1, scripting.starts)

        // The first answers, and the second takes the page and holds it too.
        first.complete(Unit)
        runCurrent()
        assertEquals(2, scripting.restores)

        translator.translate()
        runCurrent()
        assertEquals(1, scripting.starts)

        second.complete(Unit)
        advanceUntilIdle()

        // The tap was not dropped: it runs once the last undo has answered.
        assertEquals(2, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aTranslateTapWhileTheFailedUndoHandsOverRunsOnceItIsFree() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        scripting.restoreGates += first
        scripting.restoreGates += second
        // The job fails before it writes anything, so its own undo is the only
        // one on the page.
        val translator = pageTranslator(scripting, FakeEngine(failOn = setOf(0)))

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertEquals(1, scripting.restores)

        // A site rule shows the original while that undo is on the page: the
        // undo it asks for queues behind the one there.
        translator.showOriginal()
        advanceUntilIdle()
        assertEquals(1, scripting.restores)

        // The first undo answers, and the queued one takes the page and holds it.
        first.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, scripting.restores)

        // The tap lands on the failure's state, before the queued undo is
        // released. It must start nothing yet: that undo still owns the
        // document, so the tap waits for it.
        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)

        second.complete(Unit)
        advanceUntilIdle()

        // The tap was not dropped: it ran once the page was free.
        assertEquals(2, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun anAutomaticTranslationWaitsForTheUndoOfTheLastJob() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        // The job fails before it writes anything, so its own undo is the only
        // one on the page.
        val translator = pageTranslator(scripting, FakeEngine(failOn = setOf(0)))

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)

        // Document B arrives while that undo is still on the old one, and the
        // browser asks for it at once.
        translator.reset()
        translator.autoTranslate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)
        assertEquals(PageTranslationState.Idle, translator.state.value)

        undo.complete(Unit)
        advanceUntilIdle()

        // The request was not lost: it ran once the page was free.
        assertEquals(2, scripting.starts)
        assertEquals("T:Hello", scripting.applied.single().text)
    }

    @Test
    fun aDeferredTranslationDoesNotTranslateTheNextDocument() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        // The job fails before it writes anything, so its own undo is the only
        // one on the page.
        val translator = pageTranslator(scripting, FakeEngine(failOn = setOf(0)))

        translator.translate()
        advanceUntilIdle()
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertEquals(1, scripting.starts)

        // Document B arrives while the undo still owns the page, and B asks for
        // a translation: an eligible Idle document, so only the pending undo
        // holds the request back.
        translator.reset()
        translator.autoTranslate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)
        assertEquals(PageTranslationState.Idle, translator.state.value)

        // Document C loads before that undo answers.
        translator.reset()
        undo.complete(Unit)
        advanceUntilIdle()

        // The request belonged to B: C decides for itself, and its rule may be
        // "Never translate".
        assertEquals(1, scripting.starts)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    @Test
    fun aNeverRuleDropsADeferredAutomaticTranslation() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        // The job fails before it writes anything, so its own undo is the only
        // one on the page.
        val translator = pageTranslator(scripting, FakeEngine(failOn = setOf(0)))

        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        // The page asks for a translation while the undo still owns it, and the
        // reader picks "Never translate" before that undo answers.
        translator.autoTranslate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)
        // The failure is cleared while the undo is gated, so the Idle guard is
        // not what keeps the request from running: only the dropped request is.
        translator.clearFailure()
        assertEquals(PageTranslationState.Idle, translator.state.value)
        translator.forgetDeferredAutoTranslation()

        undo.complete(Unit)
        advanceUntilIdle()

        // The request is gone: the site the reader said no to stays as it is.
        assertEquals(1, scripting.starts)
        assertEquals(PageTranslationState.Idle, translator.state.value)
    }

    @Test
    fun anIdleDeferredAutomaticTranslationRunsWithoutANeverRule() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        val translator = pageTranslator(scripting, FakeEngine(failOn = setOf(0)))

        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        // Same Idle setup as the Never case, without the reader saying no: the
        // deferred request has to run, or the Never test proves nothing.
        translator.autoTranslate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)
        translator.clearFailure()
        assertEquals(PageTranslationState.Idle, translator.state.value)

        undo.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aNeverRuleDropsADeferredRuleTranslation() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        // The job fails before it writes anything, so its own undo is the only
        // one on the page.
        val translator = pageTranslator(scripting, FakeEngine(failOn = setOf(0)))

        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        // "Always translate" asks for the page while the undo still owns it,
        // and the reader picks "Never translate" before that undo answers.
        translator.translateFromRule()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)
        translator.forgetDeferredAutoTranslation()

        undo.complete(Unit)
        advanceUntilIdle()

        // The rule's own request is gone: the site the reader said no to stays
        // as it is.
        assertEquals(1, scripting.starts)
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
    }

    @Test
    fun aDeferredRuleTranslationRunsWithoutANeverRule() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        // The job fails before it writes anything, so its own undo is the only
        // one on the page.
        val translator = pageTranslator(scripting, FakeEngine(failOn = setOf(0)))

        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        // "Always translate" asks for the page while the undo still owns it.
        translator.translateFromRule()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        // Without a "Never translate" the request still runs: the control the
        // other test needs, so it proves the rule's request itself starts.
        undo.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aDeferredRuleTranslationDoesNotRunAfterTheSiteSaysNever() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        var rule = SiteTranslationRule.ALWAYS
        val translator = pageTranslator(
            scripting,
            FakeEngine(failOn = setOf(0)),
            currentSiteRule = { rule },
        )

        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        // "Always translate" queues behind the undo; another tab then marks the
        // site "Never translate" before that undo answers.
        translator.translateFromRule()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)
        rule = SiteTranslationRule.NEVER

        undo.complete(Unit)
        advanceUntilIdle()

        // The replay re-reads the rule: the site the reader said no to stays.
        assertEquals(1, scripting.starts)
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
    }

    @Test
    fun aNeverRuleDoesNotStopTheReadersDeferredTap() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        val translator = pageTranslator(
            scripting,
            FakeEngine(failOn = setOf(0)),
            currentSiteRule = { SiteTranslationRule.NEVER },
        )

        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        // The reader's own tap waits behind the undo. The site rule does not
        // apply to it, even when it says Never.
        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        undo.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aNeverRuleKeepsTheReadersOwnDeferredTap() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        val translator = pageTranslator(scripting, FakeEngine(failOn = setOf(0)))

        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        // The reader's own tap waits behind the undo; "Never translate" after
        // it is about the site's rule, not about the page they just asked for.
        translator.translate()
        advanceUntilIdle()
        translator.forgetDeferredAutoTranslation()

        undo.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aNeverRuleKeepsATapThatCameBeforeAlways() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGates += undo
        val translator = pageTranslator(scripting, FakeEngine(failOn = setOf(0)))

        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        // The reader taps while the rollback owns the page, then picks Always,
        // then Never before the undo answers.
        translator.translate()
        translator.translateFromRule()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)
        translator.forgetDeferredAutoTranslation()

        undo.complete(Unit)
        advanceUntilIdle()

        // The rule's request is gone, the reader's own tap is not.
        assertEquals(2, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
    }

    @Test
    fun aFailedRollbackKeepsTheUndoInsteadOfRunningADeferredTap() = runTest {
        val scripting = FakeScripting(snapshot = snapshot(listOf(PageTextUnit(1, "Hello"))))
        scripting.failsRestore = true
        val undo = CompletableDeferred<Unit>()
        scripting.restoreGate = undo
        val translator = pageTranslator(scripting, HalfFailingEngine(group = 1))

        translator.translate()
        advanceUntilIdle()
        // One unit reached the page before the engine failed, so the undo is
        // on offer while the rollback runs.
        assertEquals(1, scripting.applied.size)
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)

        // The reader taps Translate page while the rollback is still pending.
        translator.translate()
        advanceUntilIdle()
        assertEquals(1, scripting.starts)

        undo.complete(Unit)
        advanceUntilIdle()

        // The page could not put its own text back: it still holds the
        // translation, so no fresh job runs over it and the undo stays on offer.
        assertEquals(1, scripting.starts)
        assertEquals(PageTranslationState.Translated, translator.state.value)
        assertEquals(
            SiteRuleAction.SHOW_ORIGINAL,
            siteRuleAction(SiteTranslationRule.NEVER, translator.state.value),
        )
    }

    @Test
    fun aVisibleWriteThatThrowsDoesNotAnswerThePage() = runTest {
        val units = (1..10).map { PageTextUnit(it, "Phrase $it") }
        val scripting = FakeScripting(snapshot = snapshot(units))
        scripting.failsApply = true
        val engine = EmptyFirstCallEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        // The engine really answered the second visible chunk; the page never
        // took it, so no visible text reached the page and the run failed.
        assertEquals(listOf(8, 2), engine.calls.map { it.size })
        // The second chunk did reach apply(): the write was attempted with
        // units 9 and 10, and only the page's refusal kept them out.
        assertEquals(listOf(listOf(9, 10)), scripting.applies.map { call -> call.map { it.id } })
        assertTrue(scripting.applied.isEmpty())
        assertEquals(PageTranslationState.Failed(PageTranslationFailure.ENGINE), translator.state.value)
        assertEquals(1, scripting.restores)
    }

    // MARK: - Fakes

    private fun snapshot(units: List<PageTextUnit>, seq: Int = 0) =
        PageTextSnapshot(lang = "en", sample = "Some page text", units = units, seq = seq)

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
        automaticDownloads: TranslationDownloadPrompts = TranslationDownloadPrompts(),
        isActive: () -> Boolean = { true },
        isVisible: () -> Boolean = { true },
        currentSiteRule: () -> SiteTranslationRule = { SiteTranslationRule.DEFAULT },
    ): PageTranslator = PageTranslator(
        scope = translationScope(),
        scripting = scripting,
        translatorFor = { _, _ -> engine },
        packs = packs,
        detecting = detecting,
        supportsLanguage = { true },
        targetLanguage = { target },
        automaticDownloads = automaticDownloads,
        isActive = isActive,
        isVisible = isVisible,
        currentSiteRule = currentSiteRule,
    )

    private class FakeScripting(var snapshot: PageTextSnapshot) : PageTranslationScripting {
        val applied = mutableListOf<PageTextResult>()

        /** One entry per `apply` call: what that write held. */
        val applies = mutableListOf<List<PageTextResult>>()
        var restores = 0
        var starts = 0
        var fills = 0
        var documentChanges = 0

        /** What the page does when asked for the rest of itself. */
        var onFill: (() -> Unit)? = null

        /** Makes a write fail, as a page that cannot take it. */
        var failsApply = false

        /**
         * The page takes none of the results it is handed: it had already
         * changed that text, so the script skipped every one of them.
         */
        var rejectsWrites = false

        /** Makes the undo fail, as a page that never ran it. */
        var failsRestore = false

        /** Holds a write open, as the page does while it runs the script. */
        var applyGate: CompletableDeferred<Unit>? = null

        /** Holds the undo open, so the test can tap while it is on the page. */
        var restoreGate: CompletableDeferred<Unit>? = null

        /** Holds each undo open in turn, so a second one can be seen waiting. */
        val restoreGates = mutableListOf<CompletableDeferred<Unit>>()

        override suspend fun start(): PageTextSnapshot {
            starts++
            return snapshot
        }

        override suspend fun apply(results: List<PageTextResult>): Int {
            applies += results
            // Not cancellable: a write already handed to WebKit runs to the
            // end, so what comes after it must check the job itself.
            applyGate?.let { gate -> withContext(NonCancellable) { gate.await() } }
            if (failsApply) error("the page is gone")
            if (rejectsWrites) return 0
            applied += results
            return results.size
        }

        override suspend fun restore() {
            restores++
            val gate = restoreGate ?: restoreGates.getOrNull(restores - 1)
            gate?.let { withContext(NonCancellable) { it.await() } }
            if (failsRestore) error("the page is gone")
        }

        override suspend fun fill() {
            fills++
            onFill?.invoke()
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
        var starts = 0
        var restores = 0

        /** Makes the undo fail, as a page that never installed the script. */
        var failsRestore = false

        override suspend fun start(): PageTextSnapshot {
            starts++
            gate.await()
            return snapshot
        }

        override suspend fun apply(results: List<PageTextResult>): Int {
            applied += results
            return results.size
        }

        override suspend fun restore() {
            restores++
            if (failsRestore) error("the page never installed the script")
        }

        override suspend fun fill() = Unit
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

        override suspend fun apply(results: List<PageTextResult>): Int {
            applied += results
            return results.size
        }

        override suspend fun restore() = Unit

        override suspend fun fill() = Unit
    }

    /** A page whose second read waits, as it does after the pack downloaded. */
    private class GatedSecondStartScripting(        private val snapshot: PageTextSnapshot,
        private val gate: CompletableDeferred<Unit>,
    ) : PageTranslationScripting {
        val applied = mutableListOf<PageTextResult>()
        var starts = 0

        override suspend fun start(): PageTextSnapshot {
            starts++
            if (starts > 1) gate.await()
            return snapshot
        }

        override suspend fun apply(results: List<PageTextResult>): Int {
            applied += results
            return results.size
        }

        override suspend fun restore() = Unit

        override suspend fun fill() = Unit
    }

    /** A page read twice with different text, as happens across a download. */
    private class TwoSnapshotScripting(
        private val first: PageTextSnapshot,
        private val second: PageTextSnapshot,
        private val gate: CompletableDeferred<Unit>? = null,
    ) : PageTranslationScripting {
        val applied = mutableListOf<PageTextResult>()
        var starts = 0

        override suspend fun start(): PageTextSnapshot {
            starts++
            if (starts == 1) return first
            gate?.await()
            return second
        }

        override suspend fun apply(results: List<PageTextResult>): Int {
            applied += results
            return results.size
        }

        override suspend fun restore() = Unit

        override suspend fun fill() = Unit
    }

    /**
     * Translates in [group]-sized groups, as ML Kit answers. [gate] holds a
     * call open from call number [holdFrom] on, [failOn] makes that call fail,
     * [failAfterFirstGroup] makes it write one group and then fail,
     * [afterFirstGroup] holds the call once its first group is written.
     */
    private class FakeEngine(
        private val gate: CompletableDeferred<Unit>? = null,
        private val group: Int = 6,
        private val failOn: Set<Int> = emptySet(),
        private val failAfterFirstGroup: Set<Int> = emptySet(),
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
                if (call in failAfterFirstGroup) error("engine down")
                if (afterFirstGroup != null && end == group) afterFirstGroup.await()
                at = end
            }
        }

        override fun close() {
            closes++
        }
    }

    /** Writes its first group, then dies, as an engine can mid-chunk. */
    private class HalfFailingEngine(private val group: Int) : PageTextTranslating {
        override suspend fun translate(
            texts: List<String>,
            each: suspend (List<Pair<Int, String>>) -> Unit,
        ) {
            each((0 until minOf(group, texts.size)).map { index -> index to "T:${texts[index]}" })
            error("engine down")
        }
    }

    /** Has nothing for its first call, and answers the rest. */
    private class EmptyFirstCallEngine : PageTextTranslating {
        val calls = mutableListOf<List<String>>()

        override suspend fun translate(
            texts: List<String>,
            each: suspend (List<Pair<Int, String>>) -> Unit,
        ) {
            calls += texts
            val first = calls.size == 1
            each(texts.indices.map { index -> index to if (first) "" else "T:${texts[index]}" })
        }
    }

    /** Has no answer for the text on screen, and answers the rest. */
    private class EmptyForVisibleEngine : PageTextTranslating {
        override suspend fun translate(
            texts: List<String>,
            each: suspend (List<Pair<Int, String>>) -> Unit,
        ) {
            each(
                texts.indices.map { index ->
                    index to if (texts[index].startsWith("visible")) "" else "T:${texts[index]}"
                },
            )
        }
    }

    /** Has no answer for any text, the way a model that gives up does. */
    private class EmptyAnswerEngine : PageTextTranslating {
        /** What the engine was asked, so a quiet run is proven to have reached it. */
        val calls = mutableListOf<List<String>>()

        override suspend fun translate(
            texts: List<String>,
            each: suspend (List<Pair<Int, String>>) -> Unit,
        ) {
            calls += texts
            each(texts.indices.map { index -> index to "" })
        }
    }

    /** Answers only once the test lets it, even when its job is already gone. */
    private class LateAnswerEngine : PageTextTranslating {
        var deliveries = 0
        private val gate = CompletableDeferred<Unit>()

        fun release() {
            gate.complete(Unit)
        }

        override suspend fun translate(
            texts: List<String>,
            each: suspend (List<Pair<Int, String>>) -> Unit,
        ) {
            // The callback of a call already handed to the engine still runs,
            // cancelled job or not.
            withContext(NonCancellable) { gate.await() }
            deliveries++
            each(texts.indices.map { index -> index to "T:${texts[index]}" })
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
