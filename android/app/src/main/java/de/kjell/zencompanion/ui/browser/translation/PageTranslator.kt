// Adapted from Leo9481's Tara Browser fork (MIT).
package de.kjell.zencompanion.ui.browser.translation

import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.data.shouldAutoTranslate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.util.Locale

/**
 * The on-device engine, one text at a time. A blank answer means the engine had
 * nothing for that text.
 *
 * The page asks for several texts at once; the number of calls in flight is the
 * translator's business, so the engine itself only ever sees one string.
 */
interface PageTextTranslating {
    suspend fun translate(text: String): String

    /** Gives the engine's resources back. Fakes need nothing here. */
    fun close() {}
}

/**
 * The page's own script. The script owns what to translate and in which order;
 * native reads the page once, starts a run, answers its requests and undoes it.
 */
interface PageTranslationScripting {
    /** Reads the page: its declared language, a sample and how much text it holds. */
    suspend fun prepare(): PageTranslationPrepared

    /**
     * Starts a run named [run]. [maxInFlight] is how many requests the script
     * may have outstanding at once. Answers how many units are visible now.
     */
    suspend fun begin(run: Int, maxInFlight: Int): Int

    /**
     * Writes translated [items] for the request [request] of [run]: each item is
     * an index into the request's texts and its translation, or null when that
     * text could not be translated. Answers how many the page wrote.
     */
    suspend fun deliver(run: Int, request: Int, items: List<Pair<Int, String?>>): Int

    /**
     * Makes the run in progress translate the whole page, instead of only the
     * text on screen and near it. Answers 1 when a run was there to make eager,
     * 0 when there was none.
     */
    suspend fun eager(): Int = 0

    /** Ends the run, stops the page's observers and puts its own text back. */
    suspend fun restore(): Int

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
 * What translates a page without the reader's tap: the reader's rules, or the
 * site this tab translated already.
 * iOS port: `PageTranslationTrigger` in `Browser/Translation/PageTranslator.swift`.
 */
enum class PageTranslationTrigger {
    /** The site's "Always translate" rule or the switch in Settings. */
    RULES,

    /**
     * The reader translated a page of this site in this tab, so the site's next
     * document is translated too, the way Safari keeps translating within a
     * site. Only that page's language is translated again.
     */
    REMEMBERED_SITE,
}

/**
 * How long a language id call may fail before the model is asked again. Play
 * services cannot answer while the unbundled model is still being installed.
 */
private const val LanguageIdRetryDelayMs = 2_000L

/**
 * How long the language packs may take before the run gives up. This is only
 * the safety net for a network that drops mid-download: an offline phone is
 * answered at once by the packs themselves, and two ~30 MB models may honestly
 * take minutes on a slow connection, so the cap is generous.
 */
const val PageTranslationDownloadTimeoutMs = 120_000L

/**
 * One page's translation, from the tap on "Translate page" to "Show original".
 *
 * The page script owns the schedule: it reads the page, starts a run and asks
 * for texts as it needs them. This class reads the page once, recognises its
 * language, hands each request to the engine at most
 * [PageTranslationMaxInFlight] calls at a time and writes the answers back as
 * they come. A run token numbers every translation of the tab: a message or an
 * answer that belongs to an older one is dropped instead of written into
 * another page or another run.
 *
 * [autoTranslate] runs the same flow without the reader asking: a page that is
 * already in the right language, or cannot be translated, is left alone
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
     * The site's rule for the page as it stands now. An automatic run that
     * reaches the download question reads it: another tab may have marked the
     * site "Never translate" while this page was still being read.
     */
    private val currentSiteRule: () -> SiteTranslationRule = { SiteTranslationRule.DEFAULT },
    /** The address the page shows now, for the cache's site key and its rules. */
    private val site: () -> String? = { null },
    /**
     * The page's host, private or not: the tab remembers the site it translated,
     * and a private tab keeps that in memory like anything else of its own.
     */
    private val siteHost: () -> String? = { site() },
    /**
     * Where this page's translations are kept. The app passes one cache shared
     * by every tab, so Back, a reload and the site's next page cost nothing;
     * a test gets its own unless it asks otherwise.
     */
    private val cache: PageTranslationCache = PageTranslationCache(),
    /**
     * Whether the reader has find open on this page. Its matches can be
     * anywhere, so a run started while it is open translates the whole page.
     */
    private val isFinding: () -> Boolean = { false },
    /** Shared by a page's translators, so a pair is asked about once per run. */
    private val automaticDownloads: TranslationDownloadPrompts = TranslationDownloadPrompts(),
    /**
     * How long both packs may take before the download is taken for failed.
     * A test shrinks it; the reader waits at most this long offline.
     */
    private val downloadTimeoutMs: Long = PageTranslationDownloadTimeoutMs,
) {
    private val _state = MutableStateFlow<PageTranslationState>(PageTranslationState.Idle)
    val state: StateFlow<PageTranslationState> = _state.asStateFlow()

    /** Numbers the run the state belongs to and the script's run is named after. */
    private var run = 0

    /** The page being translated: its language pair and the requests still live. */
    private var job: TranslationRun? = null

    /** The engine for the current pair, kept between runs of this page. */
    private var engine: PageTextTranslating? = null
    private var enginePair: Pair<String, String>? = null

    /** How many engine calls may be in flight on this tab at once. */
    private val engineCalls = Semaphore(PageTranslationMaxEngineCalls)

    /**
     * The page's requests still to be delivered, by request id, with the run
     * each belongs to. The page script is not trusted to keep its own budget:
     * a page of its own could repeat an id, and every answer is a write of its
     * own. A request over the budget is made to wait for a slot, never dropped:
     * the page has already counted it as open, so an answer that never comes
     * would leave its units in flight for ever.
     */
    private val requestsInFlight = HashMap<Int, Int>()

    /** How many page requests this side works on at once; see [requestsInFlight]. */
    private val requestSlots = Semaphore(PageTranslationMaxInFlight)

    /** The reader asked for the original: automatic translation stays off this document. */
    private var optedOut = false

    /**
     * Whether anything of this document may hold translated text. Set before a
     * write starts and cleared only once the page said it put its own text
     * back, or when a new document replaces this one: an undo that fails keeps
     * the offer on the page, even after the run that wrote is gone.
     */
    private var pageMayHaveWritten = false

    /**
     * Counts writes that may have put translated text into the page. An undo
     * captures it when it starts, so its completion cannot clear the flag for a
     * write of a newer run that began while the undo was in flight.
     */
    private var writeGeneration = 0

    /**
     * Automatic translation reached work the reader cannot see while the page
     * was not on screen. Nothing is translated in a background tab, and the
     * download question can only be shown on screen, so the run waits for
     * [pageBecameActive] instead of going on.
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
     * What asked for the page the last time it came on screen, or null when
     * nothing did. A run whose preparation was still under way at that moment
     * reads it before it goes on: the reader may have set a site back to
     * Default while the page was in the background, and then there is nothing
     * left to translate.
     */
    private var screenTrigger: PageTranslationTrigger? = null

    /**
     * The site this tab translated, and the language its page was in. A new
     * document of the same site is translated again without a tap, the way
     * Safari keeps translating within a site. Nothing is written down, so a
     * private tab keeps it as any other does, and it goes with the tab.
     */
    var rememberedSite: String? = null
        private set
    private var rememberedSource: String? = null

    /**
     * The site of the document the page shows, as [reset] last reported it. A
     * load that fails leaves the document before it on screen, while the site
     * settings may already name the failed address: only a rule for this site
     * may act on the page.
     */
    var documentSite: String? = null
        private set

    /** One page's run: what it translates into, and the requests it may still answer. */
    private class TranslationRun(
        val quiet: Boolean,
        val trigger: PageTranslationTrigger,
        val target: String,
        val scope: CoroutineScope,
        /** Whether a write of this run makes the tab remember the site. */
        val remembers: Boolean,
    ) {
        var source: String = ""

        /** Whether a write of this run has been confirmed by the page yet. */
        var wrote: Boolean = false
    }

    /** The reader asked for the page in their language. */
    fun translate() {
        if (_state.value.isBusy) return
        start(auto = false)
    }

    /**
     * The reader set the site to "Always translate" from its settings: the
     * open page is translated at once, like a tap, but the tab does not
     * remember the site for that. The rule itself carries the site from now
     * on, and once the reader sets it back the next page stays as it is.
     */
    fun translateFromRule() {
        if (_state.value.isBusy) return
        start(auto = false, remembers = false)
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
     * nothing is translated there until the tab comes on screen, and the
     * download question can only be shown there either. Such a page waits for
     * [pageBecameActive] instead of going on. [trigger] says what asked for the
     * run: a site this tab translated is only translated in the language the
     * reader translated it in.
     */
    fun autoTranslate(
        allowDownloadPrompt: Boolean = true,
        trigger: PageTranslationTrigger = PageTranslationTrigger.RULES,
    ) {
        if (_state.value != PageTranslationState.Idle) return
        if (optedOut) return
        start(auto = true, allowDownloadPrompt, trigger)
    }

    /**
     * What translates the page at [url] without the reader asking, if anything
     * does: the reader's rules, or the site this tab translated already. A site
     * marked "Never translate" is never translated by itself, and a page that
     * is not a web page is never one of these.
     */
    fun autoTrigger(rule: SiteTranslationRule, autoEnabled: Boolean, url: String): PageTranslationTrigger? {
        if (shouldAutoTranslate(rule, autoEnabled, url)) return PageTranslationTrigger.RULES
        if (rule == SiteTranslationRule.NEVER) return null
        val host = runCatching { URI(url.trim()).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return null
        return if (host == rememberedSite) PageTranslationTrigger.REMEMBERED_SITE else null
    }

    /**
     * The page came on screen. Automatic translation that waited for its tab
     * starts now, if [trigger] still asks for it: the caller reads the rules
     * and the tab's memory again, since either may have changed while the page
     * was in the background, and null blocks the run. A run still being
     * prepared remembers the screen and hands its work on as soon as
     * preparation reaches the point that needs it, and it reads [trigger]
     * there before it translates or asks for a download.
     */
    fun pageBecameActive(trigger: PageTranslationTrigger?) {
        activeSinceStart = true
        screenTrigger = trigger
        if (!waitingForScreen) return
        waitingForScreen = false
        if (trigger == null) return
        autoTranslate(trigger = trigger)
    }

    private fun start(
        auto: Boolean,
        allowDownloadPrompt: Boolean = true,
        trigger: PageTranslationTrigger = PageTranslationTrigger.RULES,
        remembers: Boolean = !auto || trigger == PageTranslationTrigger.REMEMBERED_SITE,
    ) {
        waitingForScreen = false
        activeSinceStart = false
        screenTrigger = null
        val target = translationLanguageCode(targetLanguage())
        if (target.isEmpty()) {
            _state.value = if (auto) {
                PageTranslationState.Idle
            } else {
                PageTranslationState.Failed(PageTranslationFailure.UNKNOWN_LANGUAGE)
            }
            return
        }
        endRun()
        val current = ++run
        _state.value = PageTranslationState.Preparing
        val job = TranslationRun(
            quiet = auto,
            trigger = trigger,
            target = target,
            scope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job])),
            remembers = remembers,
        )
        this.job = job
        scope.launch { prepare(current, job, allowDownloadPrompt) }
    }

    /**
     * Reads the page, recognises its language and either starts the run or asks
     * about the language pack. Nothing of the page's text is held here: the
     * script sends what it wants translated once the run is started.
     */
    private suspend fun prepare(current: Int, job: TranslationRun, allowDownloadPrompt: Boolean) {
        val prepared = try {
            scripting.prepare()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (current != run) return
        if (prepared == null) {
            fail(current, PageTranslationFailure.ENGINE, job.quiet)
            return
        }
        val detected = detectLanguage(prepared.sample, retry = prepared.lang?.let(::usableLanguage) == null)
        if (current != run) return
        val source = languageOf(detected, prepared.lang)
        if (source == null) {
            fail(current, PageTranslationFailure.UNKNOWN_LANGUAGE, job.quiet)
            return
        }
        // One language on both sides is not a translation: leave the page alone.
        if (source == job.target) {
            fail(current, PageTranslationFailure.SAME_LANGUAGE, job.quiet)
            return
        }
        // Within a site: only a page in the language the reader translated is
        // translated again. A page of the same site in another language is left
        // alone, as Safari leaves it.
        if (triggerNow(job) == PageTranslationTrigger.REMEMBERED_SITE && source != rememberedSource) {
            fail(current, PageTranslationFailure.SAME_LANGUAGE, quiet = true)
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
        // The script has not started a run yet, so there is nothing to undo.
        if (job.quiet && currentSiteRule() == SiteTranslationRule.NEVER) {
            _state.value = PageTranslationState.Idle
            endRun()
            return
        }
        // The page came on screen while this run was still being read, and
        // nothing asked for it then: the reader set the site back to Default
        // (or stopped the page being translated by itself) while the tab was
        // in the background. The run was only waiting for its screen, so it
        // ends quietly instead of translating or asking for a download.
        if (job.quiet && activeSinceStart && screenTrigger == null) {
            _state.value = PageTranslationState.Idle
            endRun()
            return
        }
        // What asks for the page now may have changed from a rule to the
        // site this tab remembers while the packs were checked: that only
        // carries a page in the language the reader translated.
        if (triggerNow(job) == PageTranslationTrigger.REMEMBERED_SITE && source != rememberedSource) {
            _state.value = PageTranslationState.Idle
            endRun()
            return
        }
        // The page the reader is not looking at is not translated on its own,
        // models on the device or not: automatic work waits until its tab is
        // the active one and its view is on screen, the same as the download
        // question it may have to ask. The reader's own tap is never held back.
        if (job.quiet && !canAskForDownload(allowDownloadPrompt)) {
            _state.value = PageTranslationState.Idle
            waitingForScreen = true
            endRun()
            return
        }
        job.source = source
        if (!downloaded) {
            // Automatic translation asks once per pair per run; after that
            // the page waits for the reader's own tap.
            if (job.quiet && !automaticDownloads.shouldAsk(source, job.target)) {
                fail(current, PageTranslationFailure.ENGINE, quiet = true)
                return
            }
            _state.value = PageTranslationState.NeedsDownload(source, job.target)
            return
        }
        begin(current, job)
    }

    /**
     * Whether this run may work on the page as it is now: the page's tab has to
     * be the active one at this moment, not when the run started, nothing may
     * cover its view (the tab overview and the reader keep the page composed
     * behind them), and it must either be allowed from the start or have come
     * on screen while preparation was still going.
     */
    private fun canAskForDownload(allowDownloadPrompt: Boolean): Boolean =
        isActive() && isVisible() && (allowDownloadPrompt || activeSinceStart)

    /**
     * The page's language from its text. The model behind it is a Play services
     * module: while it is still being installed, identification fails instead
     * of answering "no idea", so one failed call is asked again after a moment
     * rather than ending the run as an unknown language.
     *
     * [retry] is false when the page already named a language the run can use:
     * the wait only pays for a page whose text is the only way to know.
     */
    private suspend fun detectLanguage(sample: String, retry: Boolean): String? {
        try {
            return detecting.detect(sample)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A page that named its own language needs no wait: the retry is
            // only for a page whose text is the one thing that says what it is.
            if (!retry) return null
            delay(LanguageIdRetryDelayMs)
            try {
                return detecting.detect(sample)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return null
            }
        }
    }

    /**
     * The reader said yes to the download: models first, then the script starts
     * its run. Text the page grew meanwhile is read by the script itself.
     */
    fun confirmDownload() {
        val needs = _state.value as? PageTranslationState.NeedsDownload ?: return
        val job = job ?: return
        // The site may have been marked "Never translate" in another page while
        // this question waited: the automatic run gives way instead of
        // downloading. The reader's own tap is theirs to finish.
        if (job.quiet && currentSiteRule() == SiteTranslationRule.NEVER) {
            withdrawDownload()
            return
        }
        val current = ++run
        _state.value = PageTranslationState.Downloading
        scope.launch {
            val ok = try {
                // ML Kit has no answer to "offline" for a model download: the
                // task it hands back can stay pending for ever. A timeout is
                // the failure path the menu needs, so the run ends and the
                // page stays as it was, as it does on iOS.
                withTimeoutOrNull(downloadTimeoutMs) {
                    packs.download(needs.sourceLang)
                    // A run the reader ended while the first pack downloaded must
                    // not start the second: the new state has no use for it.
                    if (current != run) return@withTimeoutOrNull false
                    packs.download(needs.targetLang)
                    true
                } ?: false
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
            job.source = needs.sourceLang
            begin(current, job)
        }
    }

    /** The dialog was dismissed: nothing downloaded, the page as it was. */
    fun cancelDownload() {
        if (_state.value !is PageTranslationState.NeedsDownload) return
        waitingForScreen = false
        ++run
        endRun()
        _state.value = PageTranslationState.Idle
        restore()
    }

    /**
     * The download question is about to be shown: an automatic run reads the
     * site's rule again first. The reader may have marked the site "Never
     * translate" in another page while this question waited, and then there is
     * nothing left to ask. Withdrawing takes the question away and downloads
     * nothing. The reader's own tap is theirs to finish, and a download they
     * already confirmed is not stopped either.
     */
    fun revalidateDownloadPrompt() {
        if (_state.value !is PageTranslationState.NeedsDownload) return
        val job = job ?: return
        if (!job.quiet || currentSiteRule() != SiteTranslationRule.NEVER) return
        withdrawDownload()
    }

    /** An automatic question no longer wanted: back to the plain page. */
    private fun withdrawDownload() {
        waitingForScreen = false
        ++run
        endRun()
        _state.value = PageTranslationState.Idle
        restore()
    }

    /**
     * Back to the page as it was written, even in the middle of a run. The menu
     * only goes back to its plain label once the page said it undid the
     * translation: a page that did not run the undo still shows translated
     * text, so the undo stays on offer for another try.
     */
    fun showOriginal() {
        // Automatic translation does not put it back under the reader, and the
        // tab stops translating the site by itself, as Safari does.
        optedOut = true
        forgetRememberedSite()
        waitingForScreen = false
        val current = ++run
        endRun()
        restore { restored ->
            if (current != run) return@restore
            // Whether the page holds translated text is asked now, once the
            // undo is over, not when it started: an earlier undo may have put
            // the page's own text back while this one was in flight, and a run
            // cancelled before it wrote leaves nothing to offer either.
            val stillTranslated = !restored && pageMayHaveWritten
            _state.value = if (stillTranslated) {
                PageTranslationState.Translated
            } else {
                PageTranslationState.Idle
            }
        }
    }

    /**
     * The address changed inside the same document, as a single-page app does.
     * An idle page that is meant to translate gets another run: the new view
     * may be in another language. A translated page needs nothing, since the
     * page's own script reports the new text as it appears. [trigger] is what
     * asked for the page, or null when nothing did.
     */
    fun routeChanged(
        trigger: PageTranslationTrigger?,
        allowDownloadPrompt: Boolean = true,
    ) {
        if (trigger == null) return
        if (optedOut) return
        if (_state.value != PageTranslationState.Idle) return
        autoTranslate(allowDownloadPrompt, trigger)
    }

    /**
     * A `translate` message of the page's current run: each text is translated
     * on its own, at most [PageTranslationMaxInFlight] calls at once on this
     * tab, and the answers go back as they finish. Every index is answered
     * exactly once, with null for a text the engine had nothing for. A message
     * of a run that is over is ignored, so late work cannot write into the page
     * the reader is looking at now.
     */
    fun translateRequest(run: Int, request: Int, texts: List<String>) {
        if (run != this.run || texts.isEmpty()) return
        val job = this.job ?: return
        val current = run
        // The same request id twice is not the page's to ask: every index of a
        // request is answered once, and a second send would answer them again.
        if (requestsInFlight.put(request, current) != null) return
        job.scope.launch {
            try {
                // The page frees a request slot inside its own `deliver`, this
                // side only once that call has returned, so a request can look
                // over budget here while the page already counts it as open.
                // Waiting for a slot answers it a moment later; dropping it
                // would leave its units in flight for ever — the page's
                // `ready` would never come and the menu would sit on "Cancel
                // translation" while the page looks translated.
                requestSlots.withPermit { translateRequest(current, job, request, texts) }
            } finally {
                // Only this run's slot: a newer run may have taken the same id.
                if (requestsInFlight[request] == current) requestsInFlight.remove(request)
            }
        }
    }

    /**
     * One request, translated item by item. Answers that finish together are
     * delivered together, so a handful of quick texts costs the page one call.
     */
    private suspend fun translateRequest(
        current: Int,
        job: TranslationRun,
        request: Int,
        texts: List<String>,
    ) = coroutineScope {
        // Read once for the whole request: the cache is keyed by it, and the
        // page may move on while the answers are still coming.
        val pageSite = site()
        val finished = Channel<Pair<Int, String?>>(Channel.UNLIMITED)
        val deliverer = launch {
            while (true) {
                val first = finished.receiveCatching().getOrNull() ?: break
                val batch = ArrayList<Pair<Int, String?>>(texts.size)
                batch += first
                // Everything already answered in this turn of the main thread
                // goes to the page in one write.
                while (true) batch += finished.tryReceive().getOrNull() ?: break
                if (!deliver(current, request, batch)) break
            }
        }
        try {
            coroutineScope {
                for ((index, text) in texts.withIndex()) {
                    launch { finished.send(index to answerFor(job, text, current, pageSite)) }
                }
            }
        } finally {
            finished.close()
        }
        deliverer.join()
    }

    /**
     * One text's translation for the run [current]: the site's cache first,
     * then the engine with at most [PageTranslationMaxEngineCalls] calls at
     * once on this tab. Null when the engine could not answer.
     */
    private suspend fun answerFor(
        job: TranslationRun,
        text: String,
        current: Int,
        site: String?,
    ): String? {
        if (current != run || text.isEmpty()) return null
        cache.translation(site, job.source, job.target, text)?.let { return it }
        val engine = engineFor(job.source, job.target)
        val answer = try {
            engineCalls.withPermit { engine.translate(text) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        if (current != run) return null
        val usable = answer.takeIf { it.isNotBlank() } ?: return null
        cache.store(site, job.source, job.target, text, usable)
        return usable
    }

    /**
     * Writes answers into the page. A page that cannot take them is no longer
     * this run's, and the run ends: the script keeps the unanswered units in
     * flight and would wait for them for ever, so the page goes back to its own
     * text instead. Answers are never sent again.
     */
    private suspend fun deliver(current: Int, request: Int, items: List<Pair<Int, String?>>): Boolean {
        if (current != run || items.isEmpty()) return true
        val job = this.job ?: return true
        // Results are on their way: one that fails can still have landed in
        // part, and the page has to be able to offer the undo afterwards.
        if (items.any { it.second != null }) {
            pageMayHaveWritten = true
            writeGeneration++
        }
        try {
            val written = scripting.deliver(current, request, items)
            // The tab remembers the site only once the page really took text
            // from this run: a run that never wrote (the models were not here,
            // the page went away) leaves the next document alone.
            if (written > 0 && !job.wrote) {
                job.wrote = true
                rememberPage(job)
            }
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            fail(current, PageTranslationFailure.ENGINE, job.quiet)
            return false
        }
    }

    /**
     * The page answered `ready` for a run: every unit it showed when the run
     * began has an answer, so the spinner goes. A page whose visible text all
     * failed is not a translated page: it says so and goes back to its own
     * text. An answer of another run is ignored.
     */
    fun translationReady(run: Int, translated: Int, failed: Int) {
        if (run != this.run) return
        val job = this.job ?: return
        // Only the spinner of a live run is waiting for this.
        if (_state.value != PageTranslationState.Translating) return
        if (translated == 0 && failed > 0) {
            fail(run, PageTranslationFailure.ENGINE, job.quiet)
            return
        }
        _state.value = PageTranslationState.Translated
    }

    /**
     * Starts the page's run. The spinner is on before the call, since the
     * script may answer `ready` for a page with nothing visible before this
     * call comes back.
     */
    private suspend fun begin(current: Int, job: TranslationRun) {
        if (current != run) return
        _state.value = PageTranslationState.Translating
        val visible = try {
            scripting.begin(current, PageTranslationMaxInFlight)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (current != run) return
        if (visible == null) {
            fail(current, PageTranslationFailure.ENGINE, job.quiet)
            return
        }
        // The find bar may already be up: the run then has to cover the whole
        // page from its first request, since a match can be anywhere on it.
        if (isFinding()) eager(current)
    }

    /**
     * The tab remembers the site it translated, so its next document is
     * translated without a tap, as Safari does. Nothing is written down: the
     * memory goes with the tab, and a private tab keeps it like any other. Only
     * a write the page confirmed calls this: a run that never wrote leaves the
     * tab's next document alone.
     */
    /**
     * What asks for [job]'s page now: an automatic run that came on screen
     * while it was being read answers to what the tab asked for then, which
     * may no longer be the rule that started it.
     */
    private fun triggerNow(job: TranslationRun): PageTranslationTrigger =
        if (job.quiet && activeSinceStart) screenTrigger ?: job.trigger else job.trigger

    private fun rememberPage(job: TranslationRun) {
        // Only a translation the reader asked for, or one continuing a site
        // this tab already translated, makes the tab remember the site. A run
        // the settings switch or the site's own "Always translate" rule started
        // leaves the next document alone, so turning automatic translation off
        // stops it too.
        if (!job.remembers) return
        // An automatic run the site's rule took over while it was being read
        // translates under that rule, not under the tab's memory: its page
        // must not replace the language the reader translated the site in.
        if (job.quiet && triggerNow(job) != PageTranslationTrigger.REMEMBERED_SITE) return
        val pageHost = siteHost()?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return
        rememberedSite = pageHost
        rememberedSource = job.source
    }

    /**
     * The reader opened find on this page. Its matches can be anywhere, so the
     * run in progress goes on to translate the whole page instead of the part
     * on screen. A page that cannot be made eager is left as it was: this is a
     * convenience and never a reason to end a run.
     */
    fun findInPageOpened() {
        if (_state.value != PageTranslationState.Translating && _state.value != PageTranslationState.Translated) return
        val current = run
        val job = this.job ?: return
        job.scope.launch { eager(current) }
    }

    private suspend fun eager(current: Int) {
        if (current != run) return
        try {
            scripting.eager()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Best effort: the run carries on as it was.
        }
    }

    /**
     * A new document went into the page: what was translated is gone with it.
     * What the site already had translated stays in the cache: Back, a reload
     * and the site's next page are answered at once.
     *
     * [host] is the site the new document is on. A document of another site
     * ends the tab's memory of translating the last one, the way Safari stops
     * translating when the reader leaves the site. Null means the site is not
     * known (a page whose view went away): what the tab remembers stays.
     */
    fun reset(host: String? = null) {
        run++
        waitingForScreen = false
        activeSinceStart = false
        screenTrigger = null
        endRun()
        scripting.documentChanged()
        // A new document holds none of the old one's translated text.
        pageMayHaveWritten = false
        optedOut = false
        val pageHost = host?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (pageHost != null) {
            documentSite = pageHost
            if (pageHost != rememberedSite) forgetRememberedSite()
        }
        _state.value = PageTranslationState.Idle
    }

    /** The reader showed the original, or left the site: no site is translated by itself. */
    private fun forgetRememberedSite() {
        rememberedSite = null
        rememberedSource = null
    }

    /**
     * The reader picked a rule for the site of the page on screen. A site
     * marked "Never translate" is not this tab's to translate by itself any
     * more: its memory goes, so a reload or the site's next page stays as it
     * is, the same as when the reader shows the original.
     */
    fun siteRuleChanged(rule: SiteTranslationRule) {
        if (rule != SiteTranslationRule.NEVER) return
        val pageHost = siteHost()?.trim()?.lowercase(Locale.ROOT) ?: return
        if (pageHost == rememberedSite) forgetRememberedSite()
    }

    /** The failure was shown; the menu goes back to its plain label. */
    fun clearFailure() {
        if (_state.value is PageTranslationState.Failed) _state.value = PageTranslationState.Idle
    }

    // MARK: - Undo

    /**
     * Puts the page's own text back. The WebView runs its script calls in the
     * order they were issued, and the script ends the old run in its undo, so
     * a read or a run asked for afterwards always happens after it: nothing is
     * queued here, and an undo cannot overtake a newer translation.
     */
    private fun restore(onDone: (restored: Boolean) -> Unit = {}) {
        // The run and the write this undo belongs to. A newer run of the same
        // document owns the state by the time this undo lands: it must not be
        // ended by another run's undo. Its write, if any, keeps the offer too.
        val startedRun = run
        val startedAt = writeGeneration
        scope.launch {
            // A newer run may write while this undo is in flight. Its write is
            // not undone by this completion, so only an undo that saw no write
            // since it started may clear the flag.
            val restored = try {
                scripting.restore()
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            // The page put its own text back: it holds no translation now, so
            // a later undo that fails cannot claim it does. An undo still on
            // offer from a failed one has nothing left to put back either.
            if (restored && writeGeneration == startedAt) {
                pageMayHaveWritten = false
                // Another run or document has its own state by now: only the
                // one this undo was started for goes back to the plain page.
                if (startedRun == run && _state.value == PageTranslationState.Translated) {
                    _state.value = PageTranslationState.Idle
                }
            }
            onDone(restored)
        }
    }

    // MARK: - Failing

    /**
     * [quiet] is automatic translation: the reader did not ask, so a page that
     * cannot be translated simply goes back to the original with no notice.
     */
    private fun fail(current: Int, reason: PageTranslationFailure, quiet: Boolean = false) {
        if (current != run) return
        // An answer can land and a later one fail: the page may hold translated
        // text that the undo has to be able to take back.
        _state.value = if (quiet) PageTranslationState.Idle else PageTranslationState.Failed(reason)
        endRun()
        restore { restored ->
            if (current != run) return@restore
            // The page still holds translated text: the undo stays on offer
            // instead of a plain page that cannot get its text back. Read after
            // the undo, like `showOriginal`: one that ran while this was in
            // flight may already have put the page's own text back.
            if (!restored && pageMayHaveWritten) {
                _state.value = PageTranslationState.Translated
            }
        }
    }

    /** Stops the run's requests and lets the engine go. Later answers find its token gone. */
    private fun endRun() {
        job?.scope?.cancel()
        job = null
        requestsInFlight.clear()
        closeEngine()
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
        val built = engine ?: return
        engine = null
        enginePair = null
        runCatching { built.close() }
    }
}
