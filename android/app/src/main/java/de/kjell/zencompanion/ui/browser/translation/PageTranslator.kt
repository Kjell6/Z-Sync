package de.kjell.zencompanion.ui.browser.translation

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
    suspend fun apply(results: List<PageTextUnit>)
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
 * One page's translation, from the tap on "Translate page" to "Show original".
 *
 * The work runs on the injected scope; every later tap, download answer,
 * navigation (`reset`) or "show original" bumps a token, so results of a run
 * nobody waits for any more are dropped instead of written into another page.
 * Translator calls are serialized, one chunk of at most
 * [PageTranslationChunk] unique texts at a time, and each chunk is written
 * into the page as it returns, top of the page first.
 */
class PageTranslator(
    private val scope: CoroutineScope,
    private val scripting: PageTranslationScripting,
    private val translatorFor: (source: String, target: String) -> PageTextTranslating,
    private val packs: LanguagePacks,
    private val detecting: LanguageDetecting,
    private val supportsLanguage: (String) -> Boolean = { true },
    private val targetLanguage: () -> String = ::pageTranslationTarget,
) {
    private val _state = MutableStateFlow<PageTranslationState>(PageTranslationState.Idle)
    val state: StateFlow<PageTranslationState> = _state.asStateFlow()

    /** One engine call at a time, whatever started it. */
    private val engineLock = Mutex()

    /** Original text to its translation, this page only: private pages keep nothing. */
    private val memo = LinkedHashMap<String, String>()

    /** Numbers the run the state belongs to. Any newer intent drops older results. */
    private var run = 0
    private var job: Job? = null
    private var pending: PageTextSnapshot? = null
    private var sourceLang: String? = null
    private var targetLang: String? = null
    private var engine: PageTextTranslating? = null
    private var enginePair: Pair<String, String>? = null

    /** Units the page added while its first run was still going. */
    private val extra = ArrayList<PageTextUnit>()

    /** The reader asked for the page in their language. */
    fun translate() {
        if (_state.value.isBusy) return
        val target = translationLanguageCode(targetLanguage())
        if (target.isEmpty()) {
            _state.value = PageTranslationState.Failed(PageTranslationFailure.UNKNOWN_LANGUAGE)
            return
        }
        val current = ++run
        pending = null
        extra.clear()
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
                fail(current, PageTranslationFailure.ENGINE)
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
                fail(current, PageTranslationFailure.UNKNOWN_LANGUAGE)
                return@launch
            }
            // One language on both sides is not a translation: leave the page alone.
            if (source == target) {
                fail(current, PageTranslationFailure.SAME_LANGUAGE)
                return@launch
            }
            if (!supportsLanguage(source) || !supportsLanguage(target)) {
                fail(current, PageTranslationFailure.UNSUPPORTED_PAIR)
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
            pending = snapshot
            if (!downloaded) {
                _state.value = PageTranslationState.NeedsDownload(source, target)
                return@launch
            }
            _state.value = PageTranslationState.Translating
            runUnits(current, snapshot.units, source, target)
        }
    }

    /** The reader said yes to the download: models first, then the same text. */
    fun confirmDownload() {
        val needs = _state.value as? PageTranslationState.NeedsDownload ?: return
        val snapshot = pending ?: return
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
            _state.value = PageTranslationState.Translating
            runUnits(current, snapshot.units, needs.sourceLang, needs.targetLang)
        }
    }

    /** The dialog was dismissed: nothing downloaded, the page as it was. */
    fun cancelDownload() {
        if (_state.value !is PageTranslationState.NeedsDownload) return
        run++
        job?.cancel()
        job = null
        pending = null
        _state.value = PageTranslationState.Idle
        restoreQuietly()
    }

    /** Back to the page as it was written, even in the middle of a run. */
    fun showOriginal() {
        run++
        job?.cancel()
        job = null
        pending = null
        extra.clear()
        _state.value = PageTranslationState.Idle
        restoreQuietly()
    }

    /**
     * The page's text changed while it was translated: new paragraphs, a feed
     * that grew. Nothing to do before the first translation started.
     */
    fun receive(units: List<PageTextUnit>) {
        if (units.isEmpty()) return
        val source = sourceLang ?: return
        val target = targetLang ?: return
        when (_state.value) {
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
        pending = null
        extra.clear()
        sourceLang = null
        targetLang = null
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
        // The same sentence can appear twice on a page: translate it once and
        // write the one answer into every unit that says it.
        val byText = LinkedHashMap<String, MutableList<PageTextUnit>>()
        for (unit in units) {
            if (unit.text.isBlank()) continue
            byText.getOrPut(unit.text) { mutableListOf() }.add(unit)
        }
        val fromMemo = ArrayList<PageTextUnit>()
        val work = ArrayList<String>()
        for (text in byText.keys) {
            val known = memo[text]
            if (known != null) {
                byText.getValue(text).forEach { fromMemo += PageTextUnit(it.id, known) }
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
            val batch = ArrayList<PageTextUnit>(chunk.size)
            for (at in chunk.indices) {
                val text = chunk[at]
                val answer = translated[at]
                remember(text, answer)
                byText.getValue(text).forEach { batch += PageTextUnit(it.id, answer) }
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
    private suspend fun write(current: Int, units: List<PageTextUnit>): Boolean {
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

    private fun fail(current: Int, reason: PageTranslationFailure) {
        if (current != run) return
        _state.value = PageTranslationState.Failed(reason)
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
