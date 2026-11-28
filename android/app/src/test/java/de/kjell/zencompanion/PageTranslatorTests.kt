package de.kjell.zencompanion

import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.ui.browser.translation.LanguageDetecting
import de.kjell.zencompanion.ui.browser.translation.LanguagePacks
import de.kjell.zencompanion.ui.browser.translation.PageTextResult
import de.kjell.zencompanion.ui.browser.translation.PageTextSnapshot
import de.kjell.zencompanion.ui.browser.translation.PageTextTranslating
import de.kjell.zencompanion.ui.browser.translation.PageTextUnit
import de.kjell.zencompanion.ui.browser.translation.PageTranslationFailure
import de.kjell.zencompanion.ui.browser.translation.PageTranslationScripting
import de.kjell.zencompanion.ui.browser.translation.PageTranslationState
import de.kjell.zencompanion.ui.browser.translation.PageTranslator
import de.kjell.zencompanion.ui.browser.translation.SiteRuleAction
import de.kjell.zencompanion.ui.browser.translation.parsePageTextSnapshot
import de.kjell.zencompanion.ui.browser.translation.parsePageTranslationMessage
import de.kjell.zencompanion.ui.browser.translation.siteRuleAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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

    @Test
    fun translatesInChunksOfFifty() = runTest {
        val units = (1..120).map { PageTextUnit(it, "text $it") }
        val scripting = FakeScripting(snapshot = snapshot(units))
        val engine = FakeEngine()
        val translator = pageTranslator(scripting, engine)

        translator.translate()
        advanceUntilIdle()

        assertEquals(listOf(50, 50, 20), engine.calls.map { it.size })
        assertEquals(120, scripting.applied.size)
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
            scope = this,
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
        assertEquals(listOf(1, 2), scripting.applied.map { it.id })
        assertEquals(listOf("Hello", "Late"), engine.calls.flatten())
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
    fun parsesUnitsFromThePageScript() {        val units = parsePageTranslationMessage(
            """{"type":"units","units":[{"id":7,"text":"Hallo"},{"id":8,"text":"Welt"}]}""",
        )
        assertEquals(listOf(PageTextUnit(7, "Hallo"), PageTextUnit(8, "Welt")), units)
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

    private fun TestScope.pageTranslator(
        scripting: PageTranslationScripting,
        engine: PageTextTranslating,
        packs: LanguagePacks = FakePacks(),
        detecting: LanguageDetecting = FakeDetecting("en"),
        target: String = "de",
    ): PageTranslator = PageTranslator(
        scope = this,
        scripting = scripting,
        translatorFor = { _, _ -> engine },
        packs = packs,
        detecting = detecting,
        supportsLanguage = { true },
        targetLanguage = { target },
    )

    private class FakeScripting(private val snapshot: PageTextSnapshot) : PageTranslationScripting {
        val applied = mutableListOf<PageTextResult>()
        var restores = 0
        var starts = 0

        override suspend fun start(): PageTextSnapshot {
            starts++
            return snapshot
        }

        override suspend fun apply(results: List<PageTextResult>) {
            applied += results
        }

        override suspend fun restore() {
            restores++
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

    private class FakeEngine(private val gate: CompletableDeferred<Unit>? = null) : PageTextTranslating {
        val calls = mutableListOf<List<String>>()

        override suspend fun translate(texts: List<String>): List<String> {
            calls += texts
            gate?.await()
            return texts.map { "T:$it" }
        }
    }

    private class FakePacks(private val downloaded: Boolean = true) : LanguagePacks {
        val downloads = mutableListOf<String>()

        override suspend fun isDownloaded(lang: String): Boolean = downloaded

        override suspend fun download(lang: String) {
            downloads += lang
        }
    }

    private class FakeDetecting(private val result: String?) : LanguageDetecting {
        override suspend fun detect(sample: String): String? = result
    }
}
