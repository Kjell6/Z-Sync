package de.kjell.zencompanion.ui.browser.translation

import de.kjell.zencompanion.data.AppContextHolder
import de.kjell.zencompanion.data.TranslationSettings
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Translating a page on the phone, the way iOS does it with Apple's `Translation`
 * framework: the page's text goes to an on-device engine and comes back for the
 * page's own script to write in. Nothing is sent to a server and there is no key.
 *
 * The page script owns the schedule: it decides which text is due, in which
 * order and how much is outstanding. Native only reads the page once, hands
 * back translated strings and runs the menu's state.
 *
 * The parts that touch a WebView or ML Kit live in their own files; this one is
 * plain Kotlin, so the protocol and the state machine can be tested on the JVM.
 */

/** What the page script's `prepare()` answers: the page as it is right now. */
data class PageTranslationPrepared(
    /** The page's declared `<html lang>`, or null when it does not say. */
    val lang: String?,
    /** Up to a few thousand characters of untranslated text, for language id. */
    val sample: String,
    /** How many units on the page have no translation yet. */
    val count: Int = 0,
)

/** What one page's translation looks like to the menu. */
sealed interface PageTranslationState {
    data object Idle : PageTranslationState

    /** Asking the page for its text and reading the language. */
    data object Preparing : PageTranslationState

    /** The on-device models for [sourceLang] or [targetLang] are not here yet. */
    data class NeedsDownload(val sourceLang: String, val targetLang: String) : PageTranslationState

    data object Downloading : PageTranslationState

    data object Translating : PageTranslationState

    data object Translated : PageTranslationState

    data class Failed(val reason: PageTranslationFailure) : PageTranslationState

    /** Work is under way, so the menu shows progress and a tap goes back to the original. */
    val isBusy: Boolean
        get() = this is Preparing || this is Downloading || this is Translating
}

/** Why a page could not be translated. */
enum class PageTranslationFailure {
    /** The page already reads in the language asked for. */
    SAME_LANGUAGE,

    /** Neither the page nor its `lang` attribute named a language. */
    UNKNOWN_LANGUAGE,

    /** ML Kit has no model for one side of the pair. */
    UNSUPPORTED_PAIR,

    /** The engine, the page script or a language pack failed. */
    ENGINE,
}

/**
 * The language a page is translated into: the one chosen in Settings, or the
 * phone's own when none was. Read on every run, so a new choice applies to the
 * next page without rebuilding a page's translator.
 */
fun pageTranslationTarget(): String {
    val chosen = if (AppContextHolder.isInitialized) {
        TranslationSettings.targetLanguage(AppContextHolder.appContext)
    } else {
        // A JVM test without an Android Context keeps the phone's language.
        ""
    }
    val code = translationLanguageCode(chosen)
    return if (code.isEmpty()) Locale.getDefault().language else code
}

/** "de-AT" and "DE_at" are the same language for everything translation asks. */
internal fun translationLanguageCode(tag: String): String =
    tag.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')

/** The most texts one `translate` message from the page may carry. */
const val PageTranslationMaxRequestTexts = 16

/** The most characters one text may hold. */
const val PageTranslationMaxText = 5000

/**
 * The requests the page may keep outstanding at once, and the `maxInFlight`
 * the page script is started with. ML Kit works one text after another, so a
 * bigger queue only makes text the reader scrolls to wait behind it. iOS and
 * Firefox both use two.
 */
const val PageTranslationMaxInFlight = 2

/**
 * Engine calls in flight on one tab at once. The translator queues here, in
 * front of ML Kit; the page's own budget stays smaller, so work it has not
 * asked for yet cannot push what is on screen behind it.
 */
const val PageTranslationMaxEngineCalls = 4

/**
 * One message from the page script: work for the engine, the end of the first
 * paint, or a new address inside the same document.
 */
sealed interface PageTranslationMessage {
    /**
     * Texts to translate. [run] and [request] name the page's run and the
     * request inside it; every index of [texts] must be answered exactly once
     * through `deliver`.
     */
    data class Translate(
        val run: Int,
        val request: Int,
        val texts: List<String>,
    ) : PageTranslationMessage

    /**
     * Every unit that was visible when the run began has been answered, or has
     * left the question (the page changed or removed it, or the reader
     * scrolled it away before it was sent). [translated] and [failed] count
     * those units; a page whose visible text all failed to translate is not a
     * translated page.
     */
    data class Ready(
        val run: Int,
        val translated: Int,
        val failed: Int,
    ) : PageTranslationMessage

    /** The page changed address inside the same document. */
    data class Route(val url: String) : PageTranslationMessage
}

/**
 * The message from the page, or null for anything the browser did not ask for:
 * another message type, a malformed payload, a text that is not what the script
 * promises. The page is untrusted input, so every field is checked here and
 * nothing is passed on half read.
 */
fun parsePageTranslationMessage(raw: String): PageTranslationMessage? = runCatching {
    val message = JSONObject(raw)
    when (message.optString("type")) {
        "translate" -> {
            val run = message.positiveInt("run") ?: return@runCatching null
            val request = message.indexInt("request") ?: return@runCatching null
            val texts = parsePageTranslationTexts(message.optJSONArray("texts"))
                ?: return@runCatching null
            PageTranslationMessage.Translate(run, request, texts)
        }
        "ready" -> {
            val run = message.positiveInt("run") ?: return@runCatching null
            val translated = message.countInt("translated") ?: return@runCatching null
            val failed = message.countInt("failed") ?: return@runCatching null
            PageTranslationMessage.Ready(run, translated, failed)
        }
        "route" -> {
            val url = message.opt("url") as? String ?: return@runCatching null
            if (url.isEmpty()) return@runCatching null
            PageTranslationMessage.Route(url)
        }
        else -> null
    }
}.getOrNull()

/**
 * The texts of one `translate` message, or null for an array of a size the
 * script never sends. An entry the app cannot use (not a string, or longer
 * than a page unit) becomes "", which is answered as "no translation": every
 * index of an accepted message is answered, so the page's pump keeps going,
 * the same as on iOS.
 */
internal fun parsePageTranslationTexts(texts: JSONArray?): List<String>? {
    texts ?: return null
    if (texts.length() !in 1..PageTranslationMaxRequestTexts) return null
    val parsed = ArrayList<String>(texts.length())
    for (index in 0 until texts.length()) {
        // `optString` turns a JSON null into "null"; only real strings pass.
        val text = texts.opt(index) as? String
        parsed += if (text == null || text.length > PageTranslationMaxText) "" else text
    }
    return parsed
}

/** Reads the page script's `prepare()` answer. Null when it is not what it promises. */
internal fun parsePageTranslationPrepared(json: String): PageTranslationPrepared? = runCatching {
    val answer = JSONObject(json)
    val lang = if (answer.isNull("lang")) null else answer.opt("lang") as? String
    if (!answer.isNull("lang") && lang == null) return@runCatching null
    PageTranslationPrepared(
        lang = lang,
        sample = answer.opt("sample") as? String ?: "",
        count = answer.countInt("count") ?: 0,
    )
}.getOrNull()

/** Reads the page script's `begin()` answer: how many units are on screen. Null when odd. */
internal fun parsePageTranslationVisible(json: String): Int? = runCatching {
    JSONObject(json).countInt("visible")
}.getOrNull()

/** A field that counts pages' runs or requests: a positive whole number, no strings. */
private fun JSONObject.positiveInt(name: String): Int? =
    (opt(name) as? Int)?.takeIf { it > 0 }

/** The page's request id: whole and positive, unique inside its run. */
private fun JSONObject.indexInt(name: String): Int? =
    (opt(name) as? Int)?.takeIf { it > 0 }

/** A count the page reports: zero is a real answer, a negative one is not. */
private fun JSONObject.countInt(name: String): Int? =
    (opt(name) as? Int)?.takeIf { it >= 0 }
