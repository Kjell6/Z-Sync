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
 * The parts that touch a WebView or ML Kit live in their own files; this one is
 * plain Kotlin, so the state machine can be tested on the JVM.
 */

/** One piece of page text: the page script's id for it, and what it says. */
data class PageTextUnit(val id: Int, val text: String)

/**
 * One translation on its way back to the page: [text] is the translation, and
 * [source] the text it was made from. The page script skips a result whose
 * source is no longer what the unit says, so a reply that arrives after the
 * paragraph changed is not written over it.
 */
data class PageTextResult(val id: Int, val text: String, val source: String)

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

/** The most units one message from the page may carry. */
const val PageTranslationMaxUnits = 200

/**
 * The most units the page's own `start()` answer may carry. A snapshot is the
 * whole page in one answer, not a message, so it gets a far larger bound.
 */
const val PageTranslationMaxSnapshotUnits = 20000

/** The most characters one unit may hold. */
const val PageTranslationMaxText = 5000

/** Units per engine call: ML Kit has no batch API, these are looped. */
const val PageTranslationChunk = 50

/**
 * The most units kept from before a run knew its languages: a page that keeps
 * growing while the first snapshot is read must not grow this without end.
 */
const val PageTranslationMaxQueued = 2000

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
        units = parsePageSnapshotUnits(snapshot.optJSONArray("units")) ?: emptyList(),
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

/**
 * Checks the `units` array of a snapshot. A page holds far more text than one
 * message may carry, and one odd unit at the end of it says nothing about the
 * rest, so a unit that is malformed or too long is left out instead of the
 * whole page. Null only when the array itself is not an array.
 */
internal fun parsePageSnapshotUnits(units: JSONArray?): List<PageTextUnit>? {
    units ?: return null
    val count = minOf(units.length(), PageTranslationMaxSnapshotUnits)
    val parsed = ArrayList<PageTextUnit>(minOf(count, 1024))
    for (index in 0 until count) {
        val unit = units.optJSONObject(index) ?: continue
        val id = unit.opt("id") as? Int ?: continue
        val text = unit.opt("text") as? String ?: continue
        if (text.length > PageTranslationMaxText) continue
        if (text.isBlank()) continue
        parsed += PageTextUnit(id, text)
    }
    return parsed
}
