package de.kjell.zencompanion

import de.kjell.zencompanion.ui.browser.translation.LanguageDetecting
import de.kjell.zencompanion.ui.browser.translation.LanguagePacks
import de.kjell.zencompanion.ui.browser.translation.PageTextSnapshot
import de.kjell.zencompanion.ui.browser.translation.PageTextTranslating
import de.kjell.zencompanion.ui.browser.translation.PageTextUnit
import de.kjell.zencompanion.ui.browser.translation.PageTranslationFailure
import de.kjell.zencompanion.ui.browser.translation.PageTranslationScripting
import de.kjell.zencompanion.ui.browser.translation.PageTranslationState
import de.kjell.zencompanion.ui.browser.translation.PageTranslator
import de.kjell.zencompanion.ui.browser.translation.parsePageTranslationMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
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
        assertEquals(PageTextUnit(2, "T:More text"), scripting.applied.last())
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
    fun parsesUnitsFromThePageScript() {
        val units = parsePageTranslationMessage(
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
        val applied = mutableListOf<PageTextUnit>()
        var restores = 0

        override suspend fun start(): PageTextSnapshot = snapshot

        override suspend fun apply(results: List<PageTextUnit>) {
            applied += results
        }

        override suspend fun restore() {
            restores++
        }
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
