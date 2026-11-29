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

    /**
     * Writes [results] into the page and answers how many of them the page
     * acknowledged writing. The script skips a result whose source the page
     * changed meanwhile, so a page that took none of them answers 0.
     */
    suspend fun apply(results: List<PageTextResult>): Int

    /**
     * Asks the page for the rest of it, at the lowest priority, once the text
     * around the viewport is done. Answers how many units it posted.
     */
    suspend fun fill()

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
 * text near the viewport. Once that is done the page is asked for the rest of
 * itself, translated at the lowest priority while the reader reads. The
 * engine's answers go into the page as they come, and when the queue runs dry
 * the worker waits for the page to report more.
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
    /**
     * Whether this page's tab is the active one. Only that page may show the
     * download question, so it is asked at the moment the run would claim the
     * pair, not from what was true when the run started.
     */
    private val isActive: () -> Boolean = { true },
    /**
     * Whether this page's view is on screen, as opposed to only its tab being
     * the active one: the tab overview keeps the active page composed behind
     * it, and a question asked there would be hidden. Read at the claim point,
     * like [isActive].
     */
    private val isVisible: () -> Boolean = { true },
    /**
     * The site's rule for the page as it stands now. A request that waited
     * behind an undo is replayed only while its host still allows it: another
     * tab may have marked the site "Never translate" meanwhile.
     */
    private val currentSiteRule: () -> SiteTranslationRule = { SiteTranslationRule.DEFAULT },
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
     * Whether anything of this document may hold translated text. Set before a
     * write starts and cleared only once the page said it put its own text
     * back, or when a new document replaces this one: an undo that fails keeps
     * the offer on the page, even after the job that wrote is gone.
     */
    private var pageMayHaveWritten = false

    /**
     * A restore is still on the page. No new run may start until it is done:
     * the undo would put the old page back under the new run's writes. Only the
     * restore that set it clears it, so an older one finishing late cannot free
     * the page while a newer one still moves it. Its place in [pendingRestores]
     * is what keeps the page owned while it waits.
     */
    private var restoring = false

    /**
     * Undos queued or on the page. Counted when one is queued, not when it
     * reaches the page: the undo on the page hands over before it lets go, and
     * a run starting in that gap would write under an undo that still moves the
     * document. No run may start while this is more than zero.
     */
    private var pendingRestores = 0

    /**
     * Undo calls waiting for the one on the page: restores run one at a time,
     * so two of them never move the document's nodes under each other. Each
     * keeps the token it asked with, so one a newer undo or a new document
     * overtook has nothing left to put back.
     */
    private val waitingRestores = ArrayDeque<Pair<Int, (restored: Boolean) -> Unit>>()

    /** Numbers restores, so one that finishes after a newer one leaves the state alone. */
    private var restoreToken = 0

    /**
     * Automatic translation found that the language pack is missing while the
     * page was not on screen. The download question can only be shown there, so
     * the run waits for [pageBecameActive] instead of claiming the pair.
     */
    private var waitingForScreen = false

    /**
     * The page came on screen at some point since this run started, even if
     * that was while it was still being read. [pageBecameActive] is then too
     * early to know whether the run will ever want the question, so the claim
     * point reads this instead of waiting for another switch.
     */
    private var activeSinceStart = false

    /**
     * Ids the page withdrew while one of the job's snapshots was still on its
     * way, each with the page script's seq of the message that dropped it: the
     * first read, or the fresh one after the language pack downloaded. The drop
     * can arrive before the snapshot that holds the same unit is merged, so the
     * map keeps it out then, unless the drop was built before the read and the
     * snapshot saw the unit near again; a later post of the id takes it out
     * again.
     */
    private val droppedWhileSnapshotPending = HashMap<Int, Int>()

    /**
     * The reader's own tap on "Translate page" that came while an undo still
     * owned the page, with the run it was asked for. The menu is its own self
     * again as soon as the undo answers, so nothing asks again: the request
     * waits for the last undo and then runs. It is kept apart from a rule
     * request, so a newer rule never overwrites it and "Never translate"
     * cannot take it with the rule's own request.
     */
    private var deferredTapRun: Int? = null

    /**
     * An automatic translation or the site's "Always translate" rule that came
     * while an undo still owned the page, with the run it was asked for. The
     * browser marks the document as checked before it asks, so nothing asks
     * again: it runs once the last undo has answered. A request that outlived
     * its document must not translate the next one, which may be a site to
     * leave alone.
     */
    private var deferredRuleRun: Int? = null

    /**
     * Whether [deferredRuleRun] came from the site's own "Always translate"
     * rule rather than an automatic request. A rule that changes to Never
     * meanwhile takes its own request with it; a tap of their own is not
     * cancelled that way.
     */
    private var deferredRuleFromSite = false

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

        /**
         * Whether anything of the job may have reached the page. Set before a
         * write starts: one that fails can still have landed in part, and a
         * job that ends afterwards has to leave the undo on offer.
         */
        var mayHaveWritten = false

        /** Wakes the worker when the queue gets work. */
        val wake = Channel<Unit>(Channel.CONFLATED)
    }

    /** The reader asked for the page in their language. */
    fun translate() = requestTranslation(fromRule = false)

    /**
     * The site's "Always translate" rule asked for the page, not the reader.
     * It waits behind an undo like a tap, but a rule that changes to Never
     * meanwhile takes its own request with it.
     */
    fun translateFromRule() = requestTranslation(fromRule = true)

    private fun requestTranslation(fromRule: Boolean) {
        // An undo still owns the page, queued or on it: a run that started now
        // would share the document with it. Remember the tap and run it once
        // the last undo has answered, so the reader's request is not lost.
        if (pendingRestores > 0) {
            if (fromRule) {
                deferredRuleRun = run
                deferredRuleFromSite = true
            } else {
                // The reader's own tap, kept apart from any rule request.
                deferredTapRun = run
            }
            return
        }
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
     *
     * [allowDownloadPrompt] is false for a page the reader is not looking at:
     * the download question can only be shown on screen, so such a page waits
     * for [pageBecameActive] instead of claiming the pair.
     */
    fun autoTranslate(allowDownloadPrompt: Boolean = true) {
        if (pendingRestores > 0) {
            // An undo still owns the page. The browser marks the document as
            // checked before it asks, so nothing asks again: remember the
            // request and run it once the last undo has answered. An automatic
            // request never takes over the site rule's own.
            if (!deferredRuleFromSite) deferredRuleRun = run
            return
        }
        if (_state.value != PageTranslationState.Idle) return
        if (optedOut) return
        start(auto = true, allowDownloadPrompt)
    }

    /**
     * The page came on screen. Automatic translation that waited for the
     * download question can ask it now; one still being prepared remembers it
     * and asks as soon as preparation reaches the question.
     */
    fun pageBecameActive() {
        activeSinceStart = true
        if (!waitingForScreen) return
        waitingForScreen = false
        autoTranslate()
    }

    private fun start(auto: Boolean, allowDownloadPrompt: Boolean = true) {
        waitingForScreen = false
        activeSinceStart = false
        deferredTapRun = null
        deferredRuleRun = null
        deferredRuleFromSite = false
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
        worker = scope.launch { prepare(current, job, allowDownloadPrompt) }
    }

    /**
     * Reads the page, recognises its language and either opens a job or asks
     * about the language pack. The page's text goes into the queue as soon as
     * the answer is in, so the worker sees page order, not task order.
     */
    private suspend fun prepare(current: Int, job: PageJob, allowDownloadPrompt: Boolean) {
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
        // The site may have been marked "Never translate" from another tab
        // while this page was still being read. An automatic run does not
        // translate a page the reader said no to; a tap of their own does.
        // Nothing has been written yet, so the page only loses the observer
        // this run started.
        if (job.quiet && currentSiteRule() == SiteTranslationRule.NEVER) {
            _state.value = PageTranslationState.Idle
            endJob()
            launchRestore()
            return
        }
        job.source = source
        // Queued before the dialog: what the page reports while the model
        // downloads lands behind this and goes through the same worker.
        // The page's own seq decides which text is newer: a unit posted after
        // the read outranks the snapshot, one posted before it does not. A unit
        // the page dropped after the read is not translated at all; one it
        // dropped before it, then saw again when it read the page, is.
        val fresh = unitsNotWithdrawn(snapshot.units, readAt = snapshot.seq)
        job.queue.mergeSnapshot(fresh, seq = snapshot.seq)
        if (!downloaded) {
            if (job.quiet && !canAskForDownload(allowDownloadPrompt)) {
                // The question can only be shown on the page the reader is
                // looking at. This page waits for its turn instead of claiming
                // the pair, so the page on screen can still ask for it.
                _state.value = PageTranslationState.Idle
                waitingForScreen = true
                endJob()
                return
            }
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
     * Whether this run may claim the pair and show the download question now:
     * the page's tab has to be the active one at this moment, not when the run
     * started, nothing may cover its view (the tab overview keeps the active
     * page composed behind it), and it must either be allowed from the start or
     * have come on screen while preparation was still going.
     */
    private fun canAskForDownload(allowDownloadPrompt: Boolean): Boolean =
        isActive() && isVisible() && (allowDownloadPrompt || activeSinceStart)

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
            // Text the page posts from here on arrived after this read.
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
            // A fresh answer is the page's current text and its new order: it
            // also takes over anything queued before it was asked, by its own
            // seq. What the page dropped after this read stays out, even though
            // this answer still holds it; a drop built before it lost to the
            // page it read. A unit queued from a message built after the read
            // holds the newer text and is left alone.
            val merged = unitsNotWithdrawn(fresh.units, readAt = fresh.seq)
            job.queue.mergeSnapshot(merged, seq = fresh.seq)
            snapshotMerged()
            work(current, job)
        }
    }

    /** The dialog was dismissed: nothing downloaded, the page as it was. */
    fun cancelDownload() {
        if (_state.value !is PageTranslationState.NeedsDownload) return
        waitingForScreen = false
        run++
        endJob()
        _state.value = PageTranslationState.Idle
        launchRestore()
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
        // The reader's newer word: a tap that still waited behind an undo is
        // not what they want any more.
        deferredTapRun = null
        deferredRuleRun = null
        deferredRuleFromSite = false
        waitingForScreen = false
        // Whether the page can hold translated text at all. A run cancelled
        // while it was still being read never wrote, so a failed undo (no
        // script to run) must not leave "Show original" on an unchanged page.
        // A write that landed stays on offer until an undo says the page is its
        // own again, however often that undo has already failed.
        val couldHoldTranslation = pageMayHaveWritten
        val current = ++run
        endJob()
        launchRestore { restored ->
            if (current != run) return@launchRestore
            val stillTranslated = !restored && couldHoldTranslation
            if (stillTranslated) {
                // The page still holds translated text, so a request that
                // waited behind this undo would start on top of it: the undo
                // stays on offer instead.
                deferredTapRun = null
                deferredRuleRun = null
                deferredRuleFromSite = false
            }
            _state.value = if (stillTranslated) PageTranslationState.Translated else PageTranslationState.Idle
        }
    }

    /**
     * The reader marked this site "Never translate". A page that is not being
     * translated has nothing to undo, but an automatic request still waiting
     * behind an undo is not one this document wants any more.
     */
    fun forgetDeferredAutoTranslation() {
        // "Always translate" may also have queued a request while an undo owned
        // the page: the reader's newer "Never" takes it with the automatic one.
        // A tap of their own is not cancelled this way.
        deferredRuleRun = null
        deferredRuleFromSite = false
    }

    /**
     * The address changed inside the same document, as a single-page app does.
     * An idle page that is meant to translate gets another run: the new view
     * may be in another language. A translated page needs nothing, since the
     * page's own script reports the new text as it appears.
     */
    fun routeChanged(autoApplies: Boolean, allowDownloadPrompt: Boolean = true) {
        if (!autoApplies) return
        if (optedOut) return
        if (_state.value != PageTranslationState.Idle) return
        autoTranslate(allowDownloadPrompt)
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
        valid.forEach {
            droppedWhileSnapshotPending.remove(it.id)
        }
        job.queue.enqueue(valid)
        job.wake.trySend(Unit)
    }

    /**
     * Queued units that left the near zone: until the engine had them they go
     * away, and the script posts them again when they come near or, once the
     * rest of the page is being filled, as far text.
     */
    fun drop(ids: List<Int>, seq: Int = 0) {
        if (ids.isEmpty()) return
        // While a snapshot is still on its way there is nothing in the queue to
        // drop: the id is remembered with the drop's seq, so that answer only
        // leaves it out when the page withdrew it after that read. Downloading
        // counts, since a fresh snapshot follows the pack.
        if (awaitingSnapshot) {
            for (id in ids) {
                droppedWhileSnapshotPending[id] = maxOf(seq, droppedWhileSnapshotPending[id] ?: seq)
            }
        }
        val queue = job?.queue
        queue?.drop(ids, seq)
    }

    /**
     * The snapshot's units the page has not withdrawn for good: one dropped
     * while the snapshot was on its way stays out only when the page's own seq
     * says the drop was built after the read. A drop built before it happened
     * before the page was read, and the snapshot, which saw the unit again,
     * holds the newer word. A drop or a read without a seq keeps the older
     * answer: the unit stays out.
     */
    private fun unitsNotWithdrawn(units: List<PageTextUnit>, readAt: Int): List<PageTextUnit> {
        if (droppedWhileSnapshotPending.isEmpty()) return units
        return units.filter { unit ->
            val dropped = droppedWhileSnapshotPending[unit.id] ?: return@filter true
            if (dropped > 0 && readAt > 0) dropped <= readAt else false
        }
    }

    /** A new document went into the page: what was translated is gone with it. */
    fun reset() {
        run++
        // A restore of the old document cannot decide anything on this one,
        // and the undo calls that waited for it have nothing left to put back.
        // A restore still on the page keeps it until it answers: it is moving
        // the document's nodes, and a new run must not write under it.
        restoreToken++
        // The undo calls that waited will never run, so their places in the
        // count go with them; the one on the page keeps its own.
        pendingRestores -= waitingRestores.size
        waitingRestores.clear()
        waitingForScreen = false
        activeSinceStart = false
        // A translation the old document asked for, automatic or the reader's
        // own tap, is not one this document wants: its rule may be to leave the
        // page alone.
        deferredTapRun = null
        deferredRuleRun = null
        deferredRuleFromSite = false
        endJob()
        closeEngine()
        scripting.documentChanged()
        // A new document holds none of the old one's translated text.
        pageMayHaveWritten = false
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
        // Units for the viewport went to the engine, and at least one of them
        // got a usable answer: a page whose visible answers were all empty is
        // not a translated page. What the page then took is its own business: a
        // write it rejects as stale is sent again by the script, and that text
        // is translated like any other when it comes back.
        var visibleSeen = false
        var visibleAnswered = false
        // Text outside the viewport went to the engine while nothing was on
        // screen to translate, and at least one of it got a usable answer: a
        // page whose only text came back empty is not a translated page either.
        var nearSeen = false
        var nearAnswered = false
        // The rest of the page is asked for once per job, when the reader's
        // own text and the text near it are done.
        var filled = false
        var attempts = 0
        while (current == run) {
            val limit = when {
                job.queue.hasVisible -> PageTranslationVisibleChunk
                job.queue.hasNear -> PageTranslationNearChunk
                else -> PageTranslationFarChunk
            }
            val chunk = job.queue.next(limit)
            if (chunk.isEmpty()) {
                if (!visibleDone) {
                    // Nothing visible is left and the chunk that was in flight
                    // has answered: the reader sees a translated page. Near and
                    // far work that follows must not bring the spinner back.
                    // A page that had no text at all stays as it is and waits.
                    val unanswered = if (visibleSeen) !visibleAnswered else nearSeen && !nearAnswered
                    if (unanswered) {
                        // The engine had nothing for the page's work: the page
                        // is still its own, so this is not a translation.
                        fail(current, PageTranslationFailure.ENGINE, job.quiet)
                        return
                    }
                    visibleDone = true
                    _state.value = PageTranslationState.Translated
                }
                if (!filled) {
                    filled = true
                    // The rest of the page, at the lowest priority: a scroll
                    // finds it already translated. A page that cannot answer
                    // keeps its own text there.
                    try {
                        scripting.fill()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Nothing to report: the page is translated as far as
                        // the reader can see it.
                    }
                    if (current != run) return
                    // What fill() posted is already in the queue, with a wake
                    // behind it; a page with nothing left waits as usual.
                    continue
                }
                // Nothing to do until the page reports more. A closed channel
                // is the job ending, which cancels this coroutine anyway.
                if (job.wake.receiveCatching().isClosed) return
                continue
            }
            if (!visibleDone) _state.value = PageTranslationState.Translating
            val first = attempts == 0
            attempts++
            // Filled as the answers arrive, so a chunk that answers and then
            // throws still counts as the engine having had an answer.
            val answers = ChunkAnswers()
            try {
                translateChunk(current, job, chunk, answers)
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
            // Only the visible lane's answers decide whether the page on screen
            // was translated: a near chunk that landed says nothing about the
            // text the reader is looking at. With nothing visible at all, the
            // near text is the page's only work, so it decides instead.
            if (!visibleDone) {
                if (chunk.firstOrNull()?.lane == PageTextLane.VISIBLE) {
                    visibleSeen = true
                    if (answers.usable > 0) visibleAnswered = true
                } else {
                    nearSeen = true
                    if (answers.usable > 0) nearAnswered = true
                }
            }
            if (current != run) return
            if (!visibleDone && !job.queue.hasVisible) {
                // The text the page had got no usable answer at all: the page
                // is still its own, so the run did not translate it.
                val unanswered = if (visibleSeen) !visibleAnswered else nearSeen && !nearAnswered
                if (unanswered) {
                    fail(current, PageTranslationFailure.ENGINE, job.quiet)
                    return
                }
                visibleDone = true
                _state.value = PageTranslationState.Translated
            }
        }
    }

    /**
     * What one chunk got onto the page: how many of its units came back with a
     * non-empty translation, from the engine or the memo, and had their write
     * return normally. A page that had already changed that text rejects a good
     * answer and still counts, since the script re-emits that text as new text;
     * a write that throws does not count, because the page never took it.
     */
    private class ChunkAnswers {
        var usable = 0
    }

    /**
     * One chunk: the same text twice is asked for once, the memo answers what it
     * can at once, and the engine's groups go to the page as they arrive.
     * A group counts as answered once its write returns, so a chunk that writes
     * a group and then throws still leaves that group counted, while one whose
     * write throws counts nothing.
     */
    private suspend fun translateChunk(
        current: Int,
        job: PageJob,
        units: List<PageTextUnit>,
        answers: ChunkAnswers,
    ) {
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
        if (fromMemo.isNotEmpty() && applyNow(current, fromMemo)) {
            // Counted only once the write returned: a throw leaves the answer
            // out, so the visible phase does not call a page it never wrote
            // translated. A normal 0 still counts, since the page rejected a
            // stale write and re-emits that text as new text.
            answers.usable += fromMemo.size
        }
        // The reader may have shown the original while the memo hits went in.
        if (current != run) return
        if (pendingTexts.isEmpty()) return
        if (memo.size >= PageTranslationMemoLimit) memo.clear()

        val engine = engineFor(job.source, job.target)
        engineLock.withLock {
            engine.translate(pendingTexts) { batchAnswers ->
                if (current != run) return@translate
                val batch = ArrayList<PageTextResult>(batchAnswers.size)
                for ((index, answer) in batchAnswers) {
                    if (index !in pendingTexts.indices) continue
                    // No answer for this text: leave it as the page has it.
                    if (answer.isEmpty()) continue
                    val text = pendingTexts[index]
                    remember(text, answer)
                    byText[text]?.forEach { batch += PageTextResult(it.id, answer, text) }
                }
                if (batch.isNotEmpty() && applyNow(current, batch)) {
                    // Only a write that returned counts as answered: a throw
                    // leaves the answer out, so a page that never took the
                    // visible text is not called translated.
                    answers.usable += batch.size
                }
            }
        }
    }

    /**
     * Writes results into the page. A page that cannot take them ends the
     * chunk: its text stays as it is, and the worker decides what that means.
     * Answers true when the write returned, which is what makes the results
     * count as answered.
     */
    private suspend fun applyNow(current: Int, results: List<PageTextResult>): Boolean {
        if (results.isEmpty() || current != run) return false
        // Results are on their way: one that fails can still have landed in
        // part, and the job has to be able to offer the undo afterwards.
        job?.mayHaveWritten = true
        pageMayHaveWritten = true
        try {
            scripting.apply(results)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw PageScriptWriteFailed(error)
        }
        return true
    }

    private class PageScriptWriteFailed(cause: Exception) : Exception(cause)

    // MARK: - Failing

    /**
     * Puts the page's own text back and answers whether the page said it did.
     * Only the newest restore's answer counts: one that a later restore, a new
     * run or a new document overtook leaves the state alone. No run may start
     * while it runs: the undo would move the page under the new run's writes.
     * Restores run one at a time, each waiting for the one on the page, so the
     * page stays owned until every undo has answered.
     */
    private fun launchRestore(onDone: (restored: Boolean) -> Unit = {}) {
        val token = ++restoreToken
        // Counted here, where it is queued: the undo on the page lets go of it
        // before this one takes the page, and a run started in that gap would
        // write under an undo that still moves the document.
        pendingRestores++
        if (restoring) {
            // A restore still on the page owns the document: wait for it
            // instead of moving the page beside it.
            waitingRestores.addLast(token to onDone)
            return
        }
        restoring = true
        scope.launch { runRestore(token, onDone) }
    }

    /** One restore, then the next undo that waited for the page. */
    private suspend fun runRestore(token: Int, onDone: (restored: Boolean) -> Unit) {
        val restored = try {
            scripting.restore()
            true
        } catch (cancelled: CancellationException) {
            finishRestore()
            throw cancelled
        } catch (_: Exception) {
            false
        }
        // The completed restore's own state first: freeing the page below
        // replays a deferred request, and that request has to see the page as
        // this undo left it, not as the run that asked for the undo left it.
        if (token == restoreToken) {
            // The page put its own text back: it holds no translation now, so
            // a later undo that fails cannot claim it does.
            if (restored) pageMayHaveWritten = false
            onDone(restored)
        }
        finishRestore()
    }

    /** This undo is off the page; the next one that waited takes it. */
    private fun finishRestore() {
        pendingRestores--
        // The page is free: a translation that waited behind this undo,
        // automatic or the reader's tap, can run.
        if (pendingRestores == 0) resumeDeferredTranslation()
        nextRestore()
    }

    /**
     * Runs a translation that came while an undo owned the page, automatic or
     * the reader's own tap. A new coroutine, so the undo that let go of the
     * page can finish its own state change first. A request from a document
     * that is gone is dropped: the next document's rule may be to leave it
     * alone.
     */
    private fun resumeDeferredTranslation() {
        val tap = deferredTapRun
        val rule = deferredRuleRun
        val fromSite = deferredRuleFromSite
        deferredTapRun = null
        deferredRuleRun = null
        deferredRuleFromSite = false
        if (tap == null && rule == null) return
        // The reader's own tap wins over a rule request that came after it. A
        // request from a document that is gone is dropped: the next document's
        // rule may be to leave it alone.
        if (tap != null) {
            scope.launch {
                if (tap != run) return@launch
                translate()
            }
            return
        }
        val askedFor = rule ?: return
        scope.launch {
            if (askedFor != run) return@launch
            // The site's rule may have changed while the undo owned the page:
            // a site marked "Never translate" from another tab is not
            // translated by a request that was queued before that.
            if (currentSiteRule() == SiteTranslationRule.NEVER) return@launch
            if (fromSite) translateFromRule() else autoTranslate()
        }
    }

    /** Hands the page to the next undo that waited for it, if any. */
    private fun nextRestore() {
        while (true) {
            val next = waitingRestores.removeFirstOrNull()
            if (next == null) {
                restoring = false
                return
            }
            val (token, onDone) = next
            // A newer undo or a new document took the decision over: this one
            // has nothing to put back, and its place in the count goes with it.
            if (token != restoreToken) {
                pendingRestores--
                continue
            }
            // Its own place in the count is already held, so the page stays
            // owned from the one that just answered to the one starting here.
            scope.launch { runRestore(token, onDone) }
            return
        }
    }

    /**
     * [quiet] is automatic translation: the reader did not ask, so a page that
     * cannot be translated simply goes back to the original with no notice.
     */
    private fun fail(current: Int, reason: PageTranslationFailure, quiet: Boolean = false) {
        if (current != run) return
        // A chunk can write a group and then fail: the page may hold
        // translated text that the undo has to be able to take back.
        val wrote = job?.mayHaveWritten == true
        _state.value = if (quiet) PageTranslationState.Idle else PageTranslationState.Failed(reason)
        // Nothing waits for this page any more, and text reported later says
        // nothing about a run that is over.
        endJob()
        if (!wrote) {
            // Nothing of the job reached the page: the undo only disconnects
            // the observer a started script put in place.
            launchRestore()
            return
        }
        // The page may hold translated text: the undo stays on offer until the
        // page says it put its own text back. A restore that cannot answer
        // must not leave a partly translated page with no way back.
        launchRestore { restored ->
            if (current != run) return@launchRestore
            if (!restored) {
                // The page still holds translated text. A fresh job would read
                // that text as the page's own and could lose the undo, so a
                // request that waited behind this undo is not taken.
                deferredTapRun = null
                deferredRuleRun = null
                deferredRuleFromSite = false
                _state.value = PageTranslationState.Translated
            }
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
