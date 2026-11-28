package de.kjell.zencompanion.ui.browser.translation

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Translating a page on the phone, the way iOS does it with Apple's `Translation`
 * framework: the page's text goes to an on-device engine and comes back for the
 * page's own script to write in. Nothing is sent to a server and there is no key.
 *
 * The parts that touch a WebView or ML Kit live in their own files; this one is
 * plain Kotlin, so the state machine can be tested on the JVM.
 */

/** One piece of page text: the page script's id for it, and what it says. */
data class PageTextUnit(val id: Int, val text: String)

/** What the page holds when translation starts. [lang] is its declared language. */
data class PageTextSnapshot(val lang: String?, val sample: String, val units: List<PageTextUnit>)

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
 * The language a page is translated into: the phone's own, for now. A setting
 * follows, and swaps the answer here rather than in [PageTranslator].
 */
fun pageTranslationTarget(): String = Locale.getDefault().language

/** "de-AT" and "DE_at" are the same language for everything translation asks. */
internal fun translationLanguageCode(tag: String): String =
    tag.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')

/** The most units one message from the page may carry. */
const val PageTranslationMaxUnits = 200

/** The most characters one unit may hold. */
const val PageTranslationMaxText = 5000

/** Units per engine call: ML Kit has no batch API, these are looped. */
const val PageTranslationChunk = 50

/** Translations kept per page, so a second run costs nothing. Cleared when full. */
const val PageTranslationMemoLimit = 5000

/**
 * The units a message from the page carries, or null for anything the browser
 * did not ask for: another message type, a malformed payload, a unit that is
 * not what the script promises. The page is untrusted input, so every field is
 * checked here and nothing is passed on half read.
 */
fun parsePageTranslationMessage(raw: String): List<PageTextUnit>? = runCatching {
    val message = JSONObject(raw)
    when (message.optString("type")) {
        "units" -> parsePageTranslationUnits(message.optJSONArray("units"))
        // A route change is the next slice's; nothing to do with it yet.
        else -> null
    }
}.getOrNull()

/** Reads the page script's `start()` answer. Null when it is not what it promises. */
internal fun parsePageTextSnapshot(json: String): PageTextSnapshot? = runCatching {
    val snapshot = JSONObject(json)
    PageTextSnapshot(
        lang = if (snapshot.isNull("lang")) null else snapshot.opt("lang") as? String,
        sample = snapshot.opt("sample") as? String ?: "",
        units = parsePageTranslationUnits(snapshot.optJSONArray("units")) ?: emptyList(),
    )
}.getOrNull()

/**
 * Checks one `units` array. Null when any unit is not an `id` int and a short
 * enough string: a message is taken whole or not at all.
 */
internal fun parsePageTranslationUnits(units: JSONArray?): List<PageTextUnit>? {
    units ?: return null
    if (units.length() > PageTranslationMaxUnits) return null
    val parsed = ArrayList<PageTextUnit>(units.length())
    for (index in 0 until units.length()) {
        val unit = units.optJSONObject(index) ?: return null
        // `optInt` turns "12" and 1.5 into a number too; only a real int passes.
        val id = unit.opt("id") as? Int ?: return null
        val text = unit.opt("text") as? String ?: return null
        if (text.length > PageTranslationMaxText) return null
        if (text.isBlank()) continue
        parsed += PageTextUnit(id, text)
    }
    return parsed
}
