package de.kjell.zencompanion.ui.browser.translation

import android.content.Context
import android.os.SystemClock
import android.webkit.WebView
import de.kjell.zencompanion.data.SiteTranslationRule
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** How long one script call may take before the page is taken for gone. */
private const val ScriptTimeoutMs = 5_000L

/**
 * How long an undo may take. A page busy with find, a long write or a slow
 * device can take longer than [ScriptTimeoutMs]; an undo cut off too early
 * lands anyway and leaves the menu offering an undo for a page already back.
 */
private const val RestoreTimeoutMs = 30_000L

/** The bundled page script, read once per process. */
object PageTranslationScript {
    private var cached: String? = null

    /** The script's source, or null when the asset is missing. */
    fun load(context: Context): String? {
        cached?.let { return it }
        return runCatching {
            context.assets.open("$AssetDir/page-translation.js").bufferedReader().use { it.readText() }
        }.getOrNull()?.also { cached = it }
    }

    private const val AssetDir = "page-translation"
}

/**
 * The title handed to the bar, at most once per value: a write that did not
 * change it reports nothing. A new document starts over, so the same title on
 * another page still reaches the bar.
 */
internal class PageTitleReports(private val onPageTitle: (String) -> Unit) {
    private var reported: String? = null

    /** Counts documents. A read that started under an earlier one is dropped. */
    var generation = 0
        private set

    fun report(title: String, since: Int = generation) {
        // A read that started before a new document went into the page answers
        // with that page's title, which is not this document's.
        if (since != generation || title == reported) return
        reported = title
        onPageTitle(title)
    }

    /** A new document: the same title there is not a repeat of this one's. */
    fun documentChanged() {
        reported = null
        generation++
    }
}

/**
 * The page script, driven from Kotlin through `evaluateJavascript`.
 *
 * The script is installed on every `prepare`, and returns at once when it is
 * already there, so a page translated twice after "Show original" keeps its own
 * ids. Page text is written in as JSON that the script parses, never as code.
 */
class WebViewPageTranslationScripting(
    private val webView: () -> WebView?,
    private val source: () -> String?,
    /**
     * The page's title as it stands after a write or an undo. The page script
     * sets `document.title`, and `WebChromeClient` only reports a title while
     * the document loads, so the bar would otherwise keep the title the page
     * had before it was translated. Nil when nothing changed.
     */
    onPageTitle: (String) -> Unit = {},
) : PageTranslationScripting {

    /** The title last handed to the bar, so no read repeats it. */
    private val titles = PageTitleReports(onPageTitle)

    override suspend fun prepare(): PageTranslationPrepared {
        val view = view("No page to translate.")
        val script = source() ?: throw IllegalStateException("The page translation script is missing.")
        view.evaluate(script)
        val json = view.evaluateJson("window.__zTranslate.prepare()")
            ?: throw IllegalStateException("The page did not answer.")
        return parsePageTranslationPrepared(json)
            ?: throw IllegalStateException("The page answered a shape it never promised.")
    }

    override suspend fun begin(run: Int, maxInFlight: Int): Int {
        val view = view("No page to translate.")
        val options = JSONObject().put("run", run).put("maxInFlight", maxInFlight).toString()
        val json = view.evaluateJson(
            "window.__zTranslate.begin(JSON.parse(${JSONObject.quote(options)}))",
        ) ?: throw IllegalStateException("The page did not answer.")
        return parsePageTranslationVisible(json)
            ?: throw IllegalStateException("The page answered a shape it never promised.")
    }

    override suspend fun deliver(
        run: Int,
        request: Int,
        items: List<Pair<Int, String?>>,
    ): Int {
        if (items.isEmpty()) return 0
        val view = webView() ?: return 0
        val payload = JSONArray().apply {
            items.forEach { (index, text) ->
                put(JSONArray().put(index).put(text ?: JSONObject.NULL))
            }
        }.toString()
        val raw = view.evaluate(
            // A load that has started but not committed may already have swapped
            // the script out: the answer has nowhere to go, which is not a
            // failure of the run (the commit resets it). iOS guards the same way.
            "if (!window.__zTranslate) 0; " +
                "else window.__zTranslate.deliver($run, $request, JSON.parse(${JSONObject.quote(payload)}))",
            // No time limit, as on iOS: a busy page (find re-highlighting, a
            // slow device) can take seconds to run a write, and a write cut off
            // in the queue would never land while the script waits for it for
            // ever. A page that goes away answers, and the commit resets the run.
            timeoutMs = null,
        ) ?: throw IllegalStateException("The page did not answer.")
        // The script answers how many items it wrote.
        val written = raw.trim().toIntOrNull()
            ?: throw IllegalStateException("The page answered a shape it never promised.")
        // The translated title is written like any other unit; read it once
        // the write that may have changed it returned.
        if (written > 0) reportTitle(view)
        return written
    }

    /**
     * Makes the run in progress translate the whole page. A page written before
     * `eager` existed has none to call, and one that never translated has no
     * script: both answer 0 and leave their run lazy.
     */
    override suspend fun eager(): Int {
        val view = webView() ?: return 0
        val raw = view.evaluate(
            "window.__zTranslate && window.__zTranslate.eager ? window.__zTranslate.eager() : 0",
        ) ?: return 0
        return raw.trim().toIntOrNull() ?: 0
    }

    /**
     * Puts the page's own text back and answers how many units it restored. The
     * script answers with a number, so an undo the page never ran — a posted
     * call whose answer the timeout cut off — is a failure the translator can
     * keep on offer rather than a page that looks undone.
     */
    override suspend fun restore(): Int {
        val view = view("No page to undo.")
        val raw = view.evaluate(
            "if (!window.__zTranslate) 0; else window.__zTranslate.restore()",
            timeoutMs = RestoreTimeoutMs,
        ) ?: throw IllegalStateException("The page did not answer.")
        val restored = raw.trim().toIntOrNull()
            ?: throw IllegalStateException("The page answered a shape it never promised.")
        if (restored > 0) reportTitle(view)
        return restored
    }

    /**
     * Reads the title the script just wrote. `document.title` answers in the
     * same round trip that wrote it, where the WebView's own title callback
     * never comes once the document has finished loading.
     */
    private suspend fun reportTitle(view: WebView) {
        val since = titles.generation
        val raw = view.evaluate("document.title") ?: return
        val title = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: return
        titles.report(title, since)
    }

    override fun documentChanged() = titles.documentChanged()

    private fun view(missing: String): WebView =
        webView() ?: throw IllegalStateException(missing)

    /**
     * Runs [script] in the page and returns its answer, or null when it did not
     * come within [timeoutMs]. Null [timeoutMs] waits for as long as the page
     * takes; the call is then only cut off with its run.
     */
    private suspend fun WebView.evaluate(script: String, timeoutMs: Long? = ScriptTimeoutMs): String? {
        val call: suspend () -> String? = {
            withContext(Dispatchers.Main.immediate) {
                suspendCancellableCoroutine { continuation ->
                    post {
                        if (!continuation.isActive) return@post
                        evaluateJavascript(script) { value ->
                            if (continuation.isActive) continuation.resume(value)
                        }
                    }
                }
            }
        }
        return if (timeoutMs == null) call() else withTimeoutOrNull(timeoutMs) { call() }
    }

    /**
     * Runs [call] in the page and reads the JSON string its object answer
     * became. The script's own `JSON.stringify` keeps the answer one string, so
     * a page that answers something else is not taken for a page that did not
     * answer at all.
     */
    private suspend fun WebView.evaluateJson(call: String): String? {
        val raw = evaluate("JSON.stringify($call)") ?: return null
        return JSONTokener(raw).nextValue() as? String
    }
}

/** Builds one translator per page, all of them on the phone. */
class PageTranslationFactory(private val context: Context) {
    private val mlKit = MlKitPageTranslation(context)

    /** One for every page, so a pair of packs is asked about once per run. */
    private val automaticDownloads = TranslationDownloadPrompts()

    /** The only cache: every tab reads and writes it, so a site is paid for once. */
    private val cache = PageTranslationCache(now = SystemClock::elapsedRealtime)

    fun translator(
        scope: CoroutineScope,
        webView: () -> WebView?,
        onPageTitle: (String) -> Unit = {},
        isActive: () -> Boolean = { true },
        isVisible: () -> Boolean = { true },
        currentSiteRule: () -> SiteTranslationRule = { SiteTranslationRule.DEFAULT },
        site: () -> String? = { null },
        siteHost: () -> String? = site,
        isFinding: () -> Boolean = { false },
    ): PageTranslator =
        PageTranslator(
            scope = scope,
            scripting = WebViewPageTranslationScripting(webView, { PageTranslationScript.load(context) }, onPageTitle),
            translatorFor = mlKit::translator,
            packs = mlKit.packs,
            detecting = mlKit.detecting,
            supportsLanguage = mlKit::supports,
            isActive = isActive,
            isVisible = isVisible,
            currentSiteRule = currentSiteRule,
            site = site,
            siteHost = siteHost,
            cache = cache,
            isFinding = isFinding,
            automaticDownloads = automaticDownloads,
        )
}
