// Adapted from Leo9481's Z-Sync fork (MIT).
package de.kjell.zencompanion.ui.browser.translation

import de.kjell.zencompanion.data.SiteTranslationRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sends page text to the on-device engine: no batch call, so callers loop.
 *
 * Answers come back while the rest is still going, in the order of [texts]:
 * each group holds pairs of an index into [texts] and its translation. An empty
 * answer means the engine had nothing for that text.
 */
interface PageTextTranslating {
    suspend fun translate(
        texts: List<String>,
        each: suspend (List<Pair<Int, String>>) -> Unit,
    )

    /** Gives the engine's resources back. Fakes need nothing here. */
    fun close() {}
}

/** The page's own script: what it holds, how to write translations in, undo. */
interface PageTranslationScripting {
    suspend fun start(): PageTextSnapshot
    suspend fun apply(results: List<PageTextResult>)
    suspend fun restore()

    /**
     * A new document went into the page. Anything remembered about the old
     * one, such as the title last reported to the bar, no longer holds.
     */
    fun documentChanged() {}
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
            // Preparing and downloading included: a job that has not written
            // anything yet must not go on to translate a page the reader said
            // no to. Showing the original advances the token those runs check.
            PageTranslationState.Preparing,
            is PageTranslationState.NeedsDownload,
            PageTranslationState.Downloading,
            PageTranslationState.Translating,
            PageTranslationState.Translated -> SiteRuleAction.SHOW_ORIGINAL
            else -> SiteRuleAction.NONE
        }
        SiteTranslationRule.DEFAULT -> SiteRuleAction.NONE
    }

/**
 * How long a language id call may fail before the model is asked again. Play
 * services cannot answer while the unbundled model is still being installed.
 */
private const val LanguageIdRetryDelayMs = 2_000L

/**
 * One page's translation, from the tap on "Translate page" to "Show original".
 *
 * The work runs on the injected scope; every later tap, download answer,
 * navigation (`reset`) or "show original" bumps a token, so results of a run
 * nobody waits for any more are dropped instead of written into another page.
 *
 * A job keeps one queue, visible text first, and one worker coroutine takes
 * chunks from it: small ones while anything on screen is left, bigger ones for
 * text near the viewport. The engine's answers go into the page as they come,
 * and when the queue runs dry the worker waits for the page to report more.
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

    /**
     * One engine call at a time, and never a close during one. A job has a
     * single worker, so this only holds [closeEngine] back while ML Kit winds
     * a call down.
     */
    private val engineLock = Mutex()

    /** Original text to its translation, this page only: private pages keep nothing. */
    private val memo = LinkedHashMap<String, String>()

    /** The pair [memo] holds answers for: another target needs its own. */
    private var memoPair: Pair<String, String>? = null

    /** Numbers the run the state belongs to. Any newer intent drops older results. */
    private var run = 0

    /** The page being translated, with the text it still owes the engine. */
    private var job: PageJob? = null

    /** The job's one worker. Cancelling it ends the job; a new one starts the next. */
    private var worker: Job? = null

    private var engine: PageTextTranslating? = null
    private var enginePair: Pair<String, String>? = null

    /** The reader asked for the original: automatic translation stays off this document. */
    private var optedOut = false

    /**
     * Ids the page withdrew while one of the job's snapshots was still on its
     * way: the first read, or the fresh one after the language pack downloaded.
     * The drop can arrive before the snapshot that holds the same unit is
     * merged, so the set keeps it out then; a later post of the id takes it out
     * again.
     */
    private val droppedWhileSnapshotPending = HashSet<Int>()

    /**
     * True from the `start()` a job asked the page for until that answer is in
     * the queue. Downloads keep it true: a fresh snapshot follows the pack.
     */
    private var awaitingSnapshot = false

    /**
     * One page's run: what it translates into, and the text still waiting.
     * The queue outlives the download dialog, so text that arrives while the
     * reader decides is translated too.
     */
    private class PageJob(val quiet: Boolean, val target: String) {
        var source: String = ""
        val queue = PageTranslationQueue()

        /** Wakes the worker when the queue gets work. */
        val wake = Channel<Unit>(Channel.CONFLATED)
    }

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
        endJob()
        _state.value = PageTranslationState.Preparing
        // The page is about to be read: until its answer is merged, a drop can
        // only be remembered, not taken out of a queue.
        awaitingSnapshot = true
        val job = PageJob(quiet = auto, target = target)
        this.job = job
        worker = scope.launch { prepare(current, job) }
    }

    /**
     * Reads the page, recognises its language and either opens a job or asks
     * about the language pack. The page's text goes into the queue as soon as
     * the answer is in, so the worker sees page order, not task order.
     */
    private suspend fun prepare(current: Int, job: PageJob) {
        val snapshot = try {
            scripting.start()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (current != run) return
        if (snapshot == null) {
            fail(current, PageTranslationFailure.ENGINE, job.quiet)
            return
        }
        val detected = detectLanguage(snapshot.sample)
        if (current != run) return
        val source = languageOf(detected, snapshot.lang)
        if (source == null) {
            fail(current, PageTranslationFailure.UNKNOWN_LANGUAGE, job.quiet)
            return
        }
        // One language on both sides is not a translation: leave the page alone.
        if (source == job.target) {
            fail(current, PageTranslationFailure.SAME_LANGUAGE, job.quiet)
            return
        }
        if (!supportsLanguage(source) || !supportsLanguage(job.target)) {
            fail(current, PageTranslationFailure.UNSUPPORTED_PAIR, job.quiet)
            return
        }
        val downloaded = try {
            packs.isDownloaded(source) && packs.isDownloaded(job.target)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (current != run) return
        job.source = source
        // Queued before the dialog: what the page reports while the model
        // downloads lands behind this and goes through the same worker.
        // A unit already queued came from a live message after the snapshot
        // was taken, so it holds the newer text; a unit the page dropped
        // meanwhile is not translated at all.
        val fresh = snapshot.units.filter {
            !job.queue.contains(it.id) && it.id !in droppedWhileSnapshotPending
        }
        job.queue.enqueue(fresh)
        if (!downloaded) {
            // Automatic translation asks once per pair per run; after that
            // the page waits for the reader's own tap.
            if (job.quiet && !automaticDownloads.shouldAsk(source, job.target)) {
                fail(current, PageTranslationFailure.ENGINE, quiet = true)
                return
            }
            // The drops stay remembered: the job reads the page once more
            // after the download, and that answer must not bring them back.
            _state.value = PageTranslationState.NeedsDownload(source, job.target)
            return
        }
        snapshotMerged()
        work(current, job)
    }

    /**
     * The page's language from its text. The model behind it is a Play services
     * module: while it is still being installed, identification fails instead
     * of answering "no idea", so one failed call is asked again after a moment
     * rather than ending the run as an unknown language.
     */
    private suspend fun detectLanguage(sample: String): String? =
        try {
            detecting.detect(sample)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            delay(LanguageIdRetryDelayMs)
            try {
                detecting.detect(sample)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

    /**
     * The reader said yes to the download: models first, then a fresh look at
     * the page, so text that arrived while the dialog was open is translated
     * too. The queue from before the dialog is kept.
     */
    fun confirmDownload() {
        val needs = _state.value as? PageTranslationState.NeedsDownload ?: return
        val job = job ?: return
        val current = ++run
        _state.value = PageTranslationState.Downloading
        worker = scope.launch {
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
                fail(current, PageTranslationFailure.ENGINE, job.quiet)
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
                fail(current, PageTranslationFailure.ENGINE, job.quiet)
                return@launch
            }
            job.source = needs.sourceLang
            // A fresh answer is the page's current text and its new order; it
            // also takes over anything queued since it was asked. What the page
            // dropped while the model downloaded stays out, even though this
            // answer still holds it. A unit queued after the snapshot was taken
            // holds the newer text, so it is left alone.
            job.queue.enqueue(
                fresh.units.filter {
                    !job.queue.contains(it.id) && it.id !in droppedWhileSnapshotPending
                },
            )
            snapshotMerged()
            work(current, job)
        }
    }

    /** The dialog was dismissed: nothing downloaded, the page as it was. */
    fun cancelDownload() {
        if (_state.value !is PageTranslationState.NeedsDownload) return
        run++
        endJob()
        _state.value = PageTranslationState.Idle
        restoreQuietly()
    }

    /**
     * Back to the page as it was written, even in the middle of a run. The menu
     * only goes back to its plain label once the page said it undid the
     * translation: a page that did not run the undo still shows translated
     * text, so the undo stays on offer for another try.
     */
    fun showOriginal() {
        // Automatic translation does not put it back under the reader.
        optedOut = true
        val current = ++run
        endJob()
        scope.launch {
            val restored = try {
                scripting.restore()
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (current != run) return@launch
            _state.value = if (restored) PageTranslationState.Idle else PageTranslationState.Translated
        }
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
     * Text the page added or changed. Lands in the job's queue as the message
     * arrives, on the same thread the message listener runs on, so the worker
     * sees page order rather than the order tasks happen to run in. Text that
     * arrives while the page is still being prepared, or while its models
     * download, waits in the same queue.
     */
    fun receive(units: List<PageTextUnit>) {
        val valid = units.filter { it.text.isNotBlank() && it.text.length <= PageTranslationMaxText }
        if (valid.isEmpty()) return
        val job = job ?: return
        // A page that is not being translated has nothing to take the text.
        val state = _state.value
        if (state is PageTranslationState.Idle || state is PageTranslationState.Failed) return
        // Posted again after a drop: the page wants it after all.
        droppedWhileSnapshotPending.removeAll(valid.map { it.id }.toSet())
        job.queue.enqueue(valid)
        job.wake.trySend(Unit)
    }

    /**
     * Queued units that left the near zone: until the engine had them they go
     * away, and the script posts them again when they come near.
     */
    fun drop(ids: List<Int>) {
        if (ids.isEmpty()) return
        // While a snapshot is still on its way there is nothing in the queue to
        // drop: the id is remembered so that answer does not put it back.
        // Downloading counts, since a fresh snapshot follows the pack.
        if (awaitingSnapshot) droppedWhileSnapshotPending.addAll(ids)
        job?.queue?.drop(ids)
    }

    /** A new document went into the page: what was translated is gone with it. */
    fun reset() {
        run++
        endJob()
        closeEngine()
        scripting.documentChanged()
        // The next document may use the same words differently: what this one
        // held has no place in memory once it is gone.
        memo.clear()
        memoPair = null
        optedOut = false
        _state.value = PageTranslationState.Idle
    }

    /** The failure was shown; the menu goes back to its plain label. */
    fun clearFailure() {
        if (_state.value is PageTranslationState.Failed) _state.value = PageTranslationState.Idle
    }

    // MARK: - The job

    /** The job's answer is in the queue: from here on the queue holds its own drops. */
    private fun snapshotMerged() {
        awaitingSnapshot = false
        droppedWhileSnapshotPending.clear()
    }

    /** Starts the job's worker, which runs until the job ends. */
    private suspend fun work(current: Int, job: PageJob) {
        var visibleDone = false
        var attempts = 0
        while (current == run) {
            val limit = if (job.queue.hasVisible) {
                PageTranslationVisibleChunk
            } else {
                PageTranslationNearChunk
            }
            val chunk = job.queue.next(limit)
            if (chunk.isEmpty()) {
                if (!visibleDone) {
                    // Nothing visible is left: the reader sees a translated
                    // page. Near work that follows must not bring the spinner
                    // back.
                    visibleDone = true
                    _state.value = PageTranslationState.Translated
                }
                // Nothing to do until the page reports more. A closed channel
                // is the job ending, which cancels this coroutine anyway.
                if (job.wake.receiveCatching().isClosed) return
                continue
            }
            if (!visibleDone) _state.value = PageTranslationState.Translating
            val first = attempts == 0
            attempts++
            try {
                translateChunk(current, job, chunk)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The first chunk says whether the engine works at all. Later
                // on, one chunk failing only leaves that text as it is.
                if (first) {
                    fail(current, PageTranslationFailure.ENGINE, job.quiet)
                    return
                }
            }
            if (current != run) return
            if (!visibleDone && !job.queue.hasVisible) {
                visibleDone = true
                _state.value = PageTranslationState.Translated
            }
        }
    }

    /**
     * One chunk: the same text twice is asked for once, the memo answers what
     * it can at once, and the engine's groups go to the page as they arrive.
     */
    private suspend fun translateChunk(current: Int, job: PageJob, units: List<PageTextUnit>) {
        if (current != run) return
        // Answers for one language pair say nothing about another: a new target
        // (or a new source) starts the memo over.
        val pair = job.source to job.target
        if (memoPair != pair) {
            memo.clear()
            memoPair = pair
        }
        // The same sentence can appear twice on a page: translate it once and
        // write the one answer into every unit that says it.
        val byText = LinkedHashMap<String, MutableList<PageTextUnit>>()
        for (unit in units) {
            if (unit.text.isBlank()) continue
            byText.getOrPut(unit.text) { mutableListOf() } += unit
        }
        val fromMemo = ArrayList<PageTextResult>()
        val pendingTexts = ArrayList<String>(byText.size)
        for ((text, holders) in byText) {
            val known = memo[text]
            if (known != null) {
                holders.forEach { fromMemo += PageTextResult(it.id, known, text) }
            } else {
                pendingTexts += text
            }
        }
        applyNow(current, fromMemo)
        // The reader may have shown the original while the memo hits went in.
        if (current != run) return
        if (pendingTexts.isEmpty()) return
        if (memo.size >= PageTranslationMemoLimit) memo.clear()

        val engine = engineFor(job.source, job.target)
        engineLock.withLock {
            engine.translate(pendingTexts) { answers ->
                if (current != run) return@translate
                val batch = ArrayList<PageTextResult>(answers.size)
                for ((index, answer) in answers) {
                    if (index !in pendingTexts.indices) continue
                    // No answer for this text: leave it as the page has it.
                    if (answer.isEmpty()) continue
                    val text = pendingTexts[index]
                    remember(text, answer)
                    byText[text]?.forEach { batch += PageTextResult(it.id, answer, text) }
                }
                applyNow(current, batch)
            }
        }
    }

    /**
     * Writes results into the page. A page that cannot take them ends the
     * chunk: its text stays as it is, and the worker decides what that means.
     */
    private suspend fun applyNow(current: Int, results: List<PageTextResult>) {
        if (results.isEmpty() || current != run) return
        try {
            scripting.apply(results)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw PageScriptWriteFailed(error)
        }
    }

    private class PageScriptWriteFailed(cause: Exception) : Exception(cause)

    // MARK: - Failing

    /**
     * [quiet] is automatic translation: the reader did not ask, so a page that
     * cannot be translated simply goes back to the original with no notice.
     */
    private fun fail(current: Int, reason: PageTranslationFailure, quiet: Boolean = false) {
        if (current != run) return
        _state.value = if (quiet) PageTranslationState.Idle else PageTranslationState.Failed(reason)
        // Nothing waits for this page any more, and text reported later says
        // nothing about a run that is over.
        endJob()
        // The page script may have started collecting; nothing of it is written
        // yet unless the engine died mid-run, and then the original comes back.
        restoreQuietly()
    }

    private fun restoreQuietly() {
        scope.launch {
            runCatching { scripting.restore() }
        }
    }

    /** Stops the job and its worker. Later answers find its token gone. */
    private fun endJob() {
        worker?.cancel()
        worker = null
        job?.wake?.close()
        job = null
        awaitingSnapshot = false
        droppedWhileSnapshotPending.clear()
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

    /**
     * Closes the engine once its current call is done, so ML Kit is never shut
     * down under a translation that is still running.
     */
    private fun closeEngine() {
        val built = engine ?: return
        engine = null
        enginePair = null
        scope.launch {
            engineLock.withLock { runCatching { built.close() } }
        }
    }
}
