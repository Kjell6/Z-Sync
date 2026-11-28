package de.kjell.zencompanion.ui.browser.translation

import de.kjell.zencompanion.data.SiteTranslationRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Sends page text to the on-device engine: no batch call, so callers loop. */
interface PageTextTranslating {
    suspend fun translate(texts: List<String>): List<String>

    /** Gives the engine's resources back. Fakes need nothing here. */
    fun close() {}
}

/** The page's own script: what it holds, how to write translations in, undo. */
interface PageTranslationScripting {
    suspend fun start(): PageTextSnapshot
    suspend fun apply(results: List<PageTextResult>)
    suspend fun restore()
}

/** The on-device translation models, downloaded on request only. */
interface LanguagePacks {
    suspend fun isDownloaded(lang: String): Boolean
    suspend fun download(lang: String)
}

/** SIL's language id, small and on-device. */
interface LanguageDetecting {
    suspend fun detect(sample: String): String?
}

/**
 * Language pairs automatic translation already asked to download this run.
 * The reader who said no is not asked again until the app restarts; a tap on
 * "Translate page" always asks.
 */
class TranslationDownloadPrompts {
    private val asked = mutableSetOf<Pair<String, String>>()

    /** True the first time this run asks about this pair, false after that. */
    fun shouldAsk(source: String, target: String): Boolean =
        synchronized(asked) { asked.add(source to target) }
}

/**
 * What the open page does when the reader picks a site's new rule.
 * iOS port: `SiteRulePageAction` and `PageTranslator.pageAction(for:state:)`
 * in `Browser/Translation/PageTranslator.swift`.
 */
enum class SiteRuleAction {
    NONE,
    TRANSLATE,
    SHOW_ORIGINAL,
}

/**
 * Only "Always translate" and "Never translate" act on the page on screen, and
 * only from the states where that means something: a page that is not
 * translated yet starts, a translated one goes back to its original. The
 * "Default" rule changes nothing on the open page.
 */
fun siteRuleAction(rule: SiteTranslationRule, state: PageTranslationState): SiteRuleAction =
    when (rule) {
        SiteTranslationRule.ALWAYS -> when (state) {
            PageTranslationState.Idle, is PageTranslationState.Failed -> SiteRuleAction.TRANSLATE
            else -> SiteRuleAction.NONE
        }
        SiteTranslationRule.NEVER -> when (state) {
            PageTranslationState.Translating, PageTranslationState.Translated -> SiteRuleAction.SHOW_ORIGINAL
            else -> SiteRuleAction.NONE
        }
        SiteTranslationRule.DEFAULT -> SiteRuleAction.NONE
    }

/**
 * One page's translation, from the tap on "Translate page" to "Show original".
 *
 * The work runs on the injected scope; every later tap, download answer,
 * navigation (`reset`) or "show original" bumps a token, so results of a run
 * nobody waits for any more are dropped instead of written into another page.
 * Translator calls are serialized, one chunk of at most
 * [PageTranslationChunk] unique texts at a time, and each chunk is written
 * into the page as it returns, top of the page first.
 *
 * [autoTranslate] runs the same flow without the reader asking: a page that
 * is already in the right language, or cannot be translated, is left alone
 * without a notice, and a language pack is offered at most once per run.
 */
class PageTranslator(
    private val scope: CoroutineScope,
    private val scripting: PageTranslationScripting,
    private val translatorFor: (source: String, target: String) -> PageTextTranslating,
    private val packs: LanguagePacks,
    private val detecting: LanguageDetecting,
    private val supportsLanguage: (String) -> Boolean = { true },
    private val targetLanguage: () -> String = ::pageTranslationTarget,
    /** Shared by a page's translators, so a pair is asked about once per run. */
    private val automaticDownloads: TranslationDownloadPrompts = TranslationDownloadPrompts(),
) {
    private val _state = MutableStateFlow<PageTranslationState>(PageTranslationState.Idle)
    val state: StateFlow<PageTranslationState> = _state.asStateFlow()

    /** One engine call at a time, whatever started it. */
    private val engineLock = Mutex()

    /** Original text to its translation, this page only: private pages keep nothing. */
    private val memo = LinkedHashMap<String, String>()

    /** The pair [memo] holds answers for: another target needs its own. */
    private var memoPair: Pair<String, String>? = null

    /** Numbers the run the state belongs to. Any newer intent drops older results. */
    private var run = 0
    private var job: Job? = null
    private var sourceLang: String? = null
    private var targetLang: String? = null
    private var engine: PageTextTranslating? = null
    private var enginePair: Pair<String, String>? = null

    /** The reader asked for the original: automatic translation stays off this document. */
    private var optedOut = false

    /** Units the page added while its first run was still going. */
    private val extra = ArrayList<PageTextUnit>()

    /**
     * Units the page reported before the run knew its languages. The page's
     * script starts watching inside `start()` and never sends the same text
     * twice, so text that arrives ahead of the snapshot would otherwise be
     * lost; it is translated right after the snapshot's own units.
     */
    private val pending = ArrayList<PageTextUnit>()

    /** The reader asked for the page in their language. */
    fun translate() {
        if (_state.value.isBusy) return
        start(auto = false)
    }

    /**
     * The page was going to be translated without the reader asking: the same
     * run as [translate], but a page that needs nothing (already in the target
     * language, unknown, unsupported, failed) ends back at [PageTranslationState.Idle]
     * with no notice, and a language pack is offered at most once per pair.
     * Does nothing once the reader showed the original of this document, or
     * while something other than an idle page is under way.
     */
    fun autoTranslate() {
        if (_state.value != PageTranslationState.Idle) return
        if (optedOut) return
        start(auto = true)
    }

    private fun start(auto: Boolean) {
        val target = translationLanguageCode(targetLanguage())
        if (target.isEmpty()) {
            _state.value = if (auto) {
                PageTranslationState.Idle
            } else {
                PageTranslationState.Failed(PageTranslationFailure.UNKNOWN_LANGUAGE)
            }
            return
        }
        val current = ++run
        extra.clear()
        // A fresh `start()` reads the whole page again, so anything queued
        // ahead of this run is either in that answer or gone with the document.
        pending.clear()
        _state.value = PageTranslationState.Preparing
        job = scope.launch {
            val snapshot = try {
                scripting.start()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (current != run) return@launch
            if (snapshot == null) {
                fail(current, PageTranslationFailure.ENGINE, quiet = auto)
                return@launch
            }
            val detected = try {
                detecting.detect(snapshot.sample)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (current != run) return@launch
            val source = languageOf(detected, snapshot.lang)
            if (source == null) {
                fail(current, PageTranslationFailure.UNKNOWN_LANGUAGE, quiet = auto)
                return@launch
            }
            // One language on both sides is not a translation: leave the page alone.
            if (source == target) {
                fail(current, PageTranslationFailure.SAME_LANGUAGE, quiet = auto)
                return@launch
            }
            if (!supportsLanguage(source) || !supportsLanguage(target)) {
                fail(current, PageTranslationFailure.UNSUPPORTED_PAIR, quiet = auto)
                return@launch
            }
            val downloaded = try {
                packs.isDownloaded(source) && packs.isDownloaded(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (current != run) return@launch
            sourceLang = source
            targetLang = target
            if (!downloaded) {
                // Automatic translation asks once per pair per run; after that
                // the page waits for the reader's own tap.
                if (auto && !automaticDownloads.shouldAsk(source, target)) {
                    _state.value = PageTranslationState.Idle
                    restoreQuietly()
                    return@launch
                }
                _state.value = PageTranslationState.NeedsDownload(source, target)
                return@launch
            }
            _state.value = PageTranslationState.Translating
            runUnits(current, withPending(snapshot.units), source, target)
        }
    }

    /**
     * The reader said yes to the download: models first, then a fresh look at
     * the page, so text that arrived while the dialog was open is translated
     * too.
     */
    fun confirmDownload() {
        val needs = _state.value as? PageTranslationState.NeedsDownload ?: return
        val current = ++run
        _state.value = PageTranslationState.Downloading
        job = scope.launch {
            val ok = try {
                packs.download(needs.sourceLang)
                packs.download(needs.targetLang)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (current != run) return@launch
            if (!ok) {
                fail(current, PageTranslationFailure.ENGINE)
                return@launch
            }
            val fresh = try {
                // The page kept changing behind the dialog: ask it again.
                scripting.start()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (current != run) return@launch
            if (fresh == null) {
                fail(current, PageTranslationFailure.ENGINE)
                return@launch
            }
            sourceLang = needs.sourceLang
            targetLang = needs.targetLang
            _state.value = PageTranslationState.Translating
            runUnits(current, withPending(fresh.units), needs.sourceLang, needs.targetLang)
        }
    }

    /** The dialog was dismissed: nothing downloaded, the page as it was. */
    fun cancelDownload() {
        if (_state.value !is PageTranslationState.NeedsDownload) return
        run++
        job?.cancel()
        job = null
        pending.clear()
        _state.value = PageTranslationState.Idle
        restoreQuietly()
    }

    /** Back to the page as it was written, even in the middle of a run. */
    fun showOriginal() {
        // Automatic translation does not put it back under the reader.
        optedOut = true
        run++
        job?.cancel()
        job = null
        extra.clear()
        pending.clear()
        _state.value = PageTranslationState.Idle
        restoreQuietly()
    }

    /**
     * The address changed inside the same document, as a single-page app does.
     * An idle page that is meant to translate gets another run: the new view
     * may be in another language. A translated page needs nothing, since the
     * page's own script reports the new text as it appears.
     */
    fun routeChanged(autoApplies: Boolean) {
        if (!autoApplies) return
        if (optedOut) return
        if (_state.value != PageTranslationState.Idle) return
        autoTranslate()
    }

    /**
     * The page's text changed while it was translated: new paragraphs, a feed
     * that grew. Nothing to do before the first translation started, but text
     * that arrives while the first run is still reading the page is kept for
     * it: the script never sends the same text twice.
     */
    fun receive(units: List<PageTextUnit>) {
        if (units.isEmpty()) return
        val state = _state.value
        // Before the run knows its languages there is nothing to translate
        // with, but the text is still new: keep it for the run's first pass.
        if (state is PageTranslationState.Preparing ||
            state is PageTranslationState.NeedsDownload ||
            state is PageTranslationState.Downloading
        ) {
            queue(units)
            return
        }
        val source = sourceLang ?: return
        val target = targetLang ?: return
        when (state) {
            is PageTranslationState.Translated -> {
                val current = run
                job = scope.launch { runUnits(current, units, source, target) }
            }
            // The page's own script debounces, so these arrive whole. They wait
            // for the run under way rather than starting a second one.
            is PageTranslationState.Translating -> extra += units
            else -> Unit
        }
    }

    /** A new document went into the page: what was translated is gone with it. */
    fun reset() {
        run++
        job?.cancel()
        job = null
        extra.clear()
        pending.clear()
        sourceLang = null
        targetLang = null
        optedOut = false
        closeEngine()
        _state.value = PageTranslationState.Idle
    }

    /** The failure was shown; the menu goes back to its plain label. */
    fun clearFailure() {
        if (_state.value is PageTranslationState.Failed) _state.value = PageTranslationState.Idle
    }

    // MARK: - Runs

    private suspend fun runUnits(
        current: Int,
        units: List<PageTextUnit>,
        source: String,
        target: String,
    ) {
        if (current != run) return
        // Answers for one language pair say nothing about another: a new target
        // (or a new source) starts the memo over.
        if (memoPair != (source to target)) {
            memo.clear()
            memoPair = source to target
        }
        // The same sentence can appear twice on a page: translate it once and
        // write the one answer into every unit that says it.
        val byText = LinkedHashMap<String, MutableList<PageTextUnit>>()
        for (unit in units) {
            if (unit.text.isBlank()) continue
            byText.getOrPut(unit.text) { mutableListOf() }.add(unit)
        }
        val fromMemo = ArrayList<PageTextResult>()
        val work = ArrayList<String>()
        for (text in byText.keys) {
            val known = memo[text]
            if (known != null) {
                byText.getValue(text).forEach { fromMemo += PageTextResult(it.id, known, text) }
            } else {
                work += text
            }
        }
        if (fromMemo.isNotEmpty()) {
            if (!write(current, fromMemo)) return
        }
        var index = 0
        while (index < work.size) {
            if (current != run) return
            val chunk = work.subList(index, minOf(index + PageTranslationChunk, work.size)).toList()
            val translated = try {
                val engine = engineFor(source, target)
                engineLock.withLock { engine.translate(chunk) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (current != run) return
            if (translated == null || translated.size != chunk.size) {
                fail(current, PageTranslationFailure.ENGINE)
                return
            }
            val batch = ArrayList<PageTextResult>(chunk.size)
            for (at in chunk.indices) {
                val text = chunk[at]
                val answer = translated[at]
                remember(text, answer)
                byText.getValue(text).forEach { batch += PageTextResult(it.id, answer, text) }
            }
            if (!write(current, batch)) return
            index += chunk.size
        }
        if (_state.value is PageTranslationState.Translating) {
            _state.value = PageTranslationState.Translated
            // A page that grew while it was translated gets its new text too.
            val more = extra.toList()
            extra.clear()
            if (more.isNotEmpty()) runUnits(current, more, source, target)
        }
    }

    /** Writes one chunk into the page. False when the page can no longer take it. */
    private suspend fun write(current: Int, units: List<PageTextResult>): Boolean {
        if (current != run) return false
        return try {
            scripting.apply(units)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            fail(current, PageTranslationFailure.ENGINE)
            false
        }
    }

    // MARK: - Failing

    /**
     * [quiet] is automatic translation: the reader did not ask, so a page that
     * cannot be translated simply goes back to the original with no notice.
     */
    private fun fail(current: Int, reason: PageTranslationFailure, quiet: Boolean = false) {
        if (current != run) return
        _state.value = if (quiet) PageTranslationState.Idle else PageTranslationState.Failed(reason)
        // The page script may have started collecting; nothing of it is written
        // yet unless the engine died mid-run, and then the original comes back.
        restoreQuietly()
    }

    private fun restoreQuietly() {
        scope.launch {
            runCatching { scripting.restore() }
        }
    }

    // MARK: - Bookkeeping

    /** Keeps text that arrived before the run could use it, within its bound. */
    private fun queue(units: List<PageTextUnit>) {
        for (unit in units) {
            if (unit.text.isBlank()) continue
            // The page changed this text again: the newest version wins.
            val at = pending.indexOfFirst { it.id == unit.id }
            if (at >= 0) {
                pending[at] = unit
                continue
            }
            if (pending.size >= PageTranslationMaxQueued) return
            pending += unit
        }
    }

    /**
     * The run's own units plus what arrived ahead of them, oldest first. A unit
     * the snapshot already carries is taken once, from the snapshot: it is the
     * page's current text, the queued copy may be older.
     */
    private fun withPending(units: List<PageTextUnit>): List<PageTextUnit> {
        if (pending.isEmpty()) return units
        val queued = pending.toList()
        pending.clear()
        val known = units.mapTo(HashSet(units.size)) { it.id }
        val merged = ArrayList<PageTextUnit>(units.size + queued.size)
        merged += units
        for (unit in queued) {
            if (known.add(unit.id)) merged += unit
        }
        return merged
    }

    /** The detected language, else the page's own `lang` attribute. */
    private fun languageOf(detected: String?, attribute: String?): String? {
        val heard = detected?.let(::usableLanguage)
        if (heard != null) return heard
        return attribute?.let(::usableLanguage)
    }

    private fun usableLanguage(tag: String): String? =
        translationLanguageCode(tag).takeIf { it.isNotEmpty() && it != "und" }

    private fun remember(text: String, translation: String) {
        if (memo.size >= PageTranslationMemoLimit) memo.clear()
        memo[text] = translation
    }

    private fun engineFor(source: String, target: String): PageTextTranslating {
        val pair = source to target
        engine?.takeIf { enginePair == pair }?.let { return it }
        closeEngine()
        return translatorFor(source, target).also {
            engine = it
            enginePair = pair
        }
    }

    private fun closeEngine() {
        engine?.let { built -> runCatching { built.close() } }
        engine = null
        enginePair = null
    }
}
