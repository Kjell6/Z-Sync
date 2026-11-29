package de.kjell.zencompanion.ui.browser.translation

import android.content.Context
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
 * The script is installed on the first call and again on every `start`: it
 * returns at once when it is already there, so a page translated twice after
 * "Show original" keeps its own ids. Page text is written in as JSON that the
 * script parses, never as code.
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

    override suspend fun start(): PageTextSnapshot {
        val view = webView() ?: throw IllegalStateException("No page to translate.")
        val script = source() ?: throw IllegalStateException("The page translation script is missing.")
        view.evaluate(script)
        val raw = view.evaluate("JSON.stringify(window.__zTranslate.start())")
            ?: throw IllegalStateException("The page did not answer.")
        // The callback holds a JSON string of the string the script returned.
        val json = JSONTokener(raw).nextValue() as? String
            ?: throw IllegalStateException("The page answered a shape it never promised.")
        return parsePageTextSnapshot(json)
            ?: throw IllegalStateException("The page answered a shape it never promised.")
    }

    override suspend fun apply(results: List<PageTextResult>): Int {
        if (results.isEmpty()) return 0
        val view = webView() ?: return 0
        val payload = JSONArray().apply {
            results.forEach { result ->
                put(
                    JSONObject()
                        .put("id", result.id)
                        .put("text", result.text)
                        .put("source", result.source),
                )
            }
        }.toString()
        val raw = view.evaluate("window.__zTranslate.apply(JSON.parse(${JSONObject.quote(payload)}))")
        reportTitle(view)
        // The script answers how many results it wrote. A call the timeout cut
        // off may still have landed, so it is not a write the worker can count;
        // `mayHaveWritten` keeps the undo on offer for it.
        return raw?.trim()?.toIntOrNull()
            ?: throw IllegalStateException("The page did not answer.")
    }

    /**
     * Puts the page's own text back and says whether that happened. The script
     * answers with a boolean, so an undo the page never ran — a posted call
     * whose answer the timeout cut off — is a failure the coordinator can keep
     * on offer rather than a page that looks undone.
     */
    override suspend fun restore() {
        val view = webView() ?: throw IllegalStateException("No page to undo.")
        val raw = view.evaluate(
            "if (!window.__zTranslate) false; else { window.__zTranslate.restore(); true }",
        ) ?: throw IllegalStateException("The page did not answer.")
        if (raw.trim() != "true") throw IllegalStateException("The page did not undo the translation.")
        reportTitle(view)
    }

    /**
     * Asks the page for the rest of itself, at the lowest priority. The answer
     * is how many units it posted; those arrive as messages of their own, so
     * only the call itself matters here.
     */
    override suspend fun fill() {
        val view = webView() ?: return
        view.evaluate("window.__zTranslate.fill()")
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

    /** Runs [script] in the page and returns its answer, or null when it never came. */
    private suspend fun WebView.evaluate(script: String): String? =
        withTimeoutOrNull(ScriptTimeoutMs) {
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
}

/** Builds one translator per page, all of them on the phone. */
class PageTranslationFactory(private val context: Context) {
    private val mlKit = MlKitPageTranslation()

    /** One for every page, so a pair of packs is asked about once per run. */
    private val automaticDownloads = TranslationDownloadPrompts()

    fun translator(
        scope: CoroutineScope,
        webView: () -> WebView?,
        onPageTitle: (String) -> Unit = {},
        isActive: () -> Boolean = { true },
        isVisible: () -> Boolean = { true },
        currentSiteRule: () -> SiteTranslationRule = { SiteTranslationRule.DEFAULT },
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
            automaticDownloads = automaticDownloads,
        )
}
