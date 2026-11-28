package de.kjell.zencompanion.ui.browser.translation

import android.content.Context
import android.webkit.WebView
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
) : PageTranslationScripting {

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

    override suspend fun apply(results: List<PageTextUnit>) {
        if (results.isEmpty()) return
        val view = webView() ?: return
        val payload = JSONArray().apply {
            results.forEach { unit ->
                put(JSONObject().put("id", unit.id).put("text", unit.text))
            }
        }.toString()
        view.evaluate("window.__zTranslate.apply(JSON.parse(${JSONObject.quote(payload)}))")
    }

    override suspend fun restore() {
        val view = webView() ?: return
        view.evaluate("if (window.__zTranslate) window.__zTranslate.restore()")
    }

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

    fun translator(scope: CoroutineScope, webView: () -> WebView?): PageTranslator =
        PageTranslator(
            scope = scope,
            scripting = WebViewPageTranslationScripting(webView) { PageTranslationScript.load(context) },
            translatorFor = mlKit::translator,
            packs = mlKit.packs,
            detecting = mlKit.detecting,
            supportsLanguage = mlKit::supports,
        )
}
