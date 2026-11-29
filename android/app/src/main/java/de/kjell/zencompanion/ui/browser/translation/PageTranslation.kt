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

/**
 * One piece of page text: the page script's id for it, and what it says.
 * [visible] means it is in the reader's viewport, so it is translated first;
 * an older script leaves the flag out of its answers, and then it counts as
 * visible.
 */
data class PageTextUnit(val id: Int, val text: String, val visible: Boolean = true)

/**
 * One translation on its way back to the page: [text] is the translation, and
 * [source] the text it was made from. The page script skips a result whose
 * source is no longer what the unit says, so a reply that arrives after the
 * paragraph changed is not written over it.
 */
data class PageTextResult(val id: Int, val text: String, val source: String)

/**
 * What the page holds when translation starts. [lang] is its declared
 * language; [deferred] how many units the script held back for the near zone,
 * so only what is around the viewport comes at once.
 */
data class PageTextSnapshot(
    val lang: String?,
    val sample: String,
    val units: List<PageTextUnit>,
    val deferred: Int = 0,
)

/**
 * The page's text still to translate for one job, in the order it should go:
 * what the reader sees first, then what lies near the viewport.
 *
 * Units are known by id. A unit the page posted again (new text, or a
 * promotion from near to visible) is taken out and added at the end of its
 * lane, so the newest text is what the engine gets. Plain Kotlin, no
 * coroutines, so the ordering rules can be tested on their own.
 */
class PageTranslationQueue {
    private val visible = ArrayDeque<PageTextUnit>()
    private val near = ArrayDeque<PageTextUnit>()

    /** The ids in either lane, so a bulk enqueue does not scan the lanes. */
    private val ids = HashSet<Int>()

    /** Something the reader can see is waiting: it is the next thing to go. */
    val hasVisible: Boolean get() = visible.isNotEmpty()
    val isEmpty: Boolean get() = ids.isEmpty()
    val size: Int get() = ids.size

    /**
     * Adds units at the end of their lane. A new near unit past the page limit
     * is dropped; a unit that was already queued stays, with new text.
     */
    fun enqueue(units: List<PageTextUnit>) {
        for (unit in units) {
            if (unit.text.isBlank()) continue
            val queued = ids.contains(unit.id)
            if (queued) takeOut(unit.id)
            if (unit.visible) {
                visible.addLast(unit)
                ids.add(unit.id)
            } else if (queued || ids.size < PageTranslationMaxSnapshotUnits) {
                near.addLast(unit)
                ids.add(unit.id)
            }
        }
    }

    /** Units the script says left the near zone before the engine got to them. */
    fun drop(dropping: List<Int>) {
        if (dropping.isEmpty()) return
        val dropped = dropping.toHashSet()
        visible.removeAll { dropped.contains(it.id) }
        near.removeAll { dropped.contains(it.id) }
        ids.removeAll(dropped)
    }

    /** Up to [limit] units, the visible lane first. */
    fun next(limit: Int): List<PageTextUnit> {
        if (limit <= 0) return emptyList()
        val taken = ArrayList<PageTextUnit>(limit)
        while (taken.size < limit && visible.isNotEmpty()) {
            val unit = visible.removeFirst()
            ids.remove(unit.id)
            taken += unit
        }
        while (taken.size < limit && near.isNotEmpty()) {
            val unit = near.removeFirst()
            ids.remove(unit.id)
            taken += unit
        }
        return taken
    }

    fun contains(id: Int): Boolean = ids.contains(id)

    private fun takeOut(id: Int) {
        visible.removeAll { it.id == id }
        near.removeAll { it.id == id }
        ids.remove(id)
    }
}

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

/** Units per engine call while visible text is left: small chunks change the top first. */
const val PageTranslationVisibleChunk = 8

/** Text outside the viewport is less urgent, so bigger chunks waste less. */
const val PageTranslationNearChunk = 24

/** Translations kept per page, so a second run costs nothing. Cleared when full. */
const val PageTranslationMemoLimit = 5000

/**
 * One message from the page script: text it added or changed, or ids of
 * queued units that left the near zone.
 */
sealed interface PageTranslationMessage {
    /** New or changed text, or a near unit scrolled into view. */
    data class Units(val units: List<PageTextUnit>) : PageTranslationMessage

    /** Queued units that left the near zone before the engine had them. */
    data class Drop(val ids: List<Int>) : PageTranslationMessage
}

/**
 * The message from the page, or null for anything the browser did not ask for:
 * another message type, a malformed payload, a unit that is not what the
 * script promises. The page is untrusted input, so every field is checked here
 * and nothing is passed on half read.
 */
fun parsePageTranslationMessage(raw: String): PageTranslationMessage? = runCatching {
    val message = JSONObject(raw)
    when (message.optString("type")) {
        "units" -> {
            val units = parsePageTranslationUnits(message.optJSONArray("units"))
                ?: return@runCatching null
            PageTranslationMessage.Units(units)
        }
        "drop" -> {
            val ids = parsePageDropIds(message.optJSONArray("ids")) ?: return@runCatching null
            PageTranslationMessage.Drop(ids)
        }
        // A route change is the next slice's; nothing to do with it yet.
        else -> null
    }
}.getOrNull()

/**
 * The ids of a `drop` message, or null when any of them is not what the script
 * sends. A message is taken whole or not at all.
 */
internal fun parsePageDropIds(ids: JSONArray?): List<Int>? {
    ids ?: return null
    if (ids.length() < 1 || ids.length() > PageTranslationMaxUnits) return null
    val parsed = ArrayList<Int>(ids.length())
    for (index in 0 until ids.length()) {
        // `optInt` would turn "12" into a number too; only a real int passes.
        val id = ids.opt(index) as? Int ?: return null
        if (id < 0) return null
        parsed += id
    }
    return parsed
}

/** Reads the page script's `start()` answer. Null when it is not what it promises. */
internal fun parsePageTextSnapshot(json: String): PageTextSnapshot? = runCatching {
    val snapshot = JSONObject(json)
    PageTextSnapshot(
        lang = if (snapshot.isNull("lang")) null else snapshot.opt("lang") as? String,
        sample = snapshot.opt("sample") as? String ?: "",
        units = parsePageSnapshotUnits(snapshot.optJSONArray("units")) ?: emptyList(),
        deferred = snapshot.opt("deferred") as? Int ?: 0,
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
        parsed += PageTextUnit(id, text, visible = visibleOf(unit))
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
        parsed += PageTextUnit(id, text, visible = visibleOf(unit))
    }
    return parsed
}

/**
 * Whether a unit sits in the viewport. An older script did not say, and then
 * the unit was on screen: it is translated first, as every unit used to be.
 */
private fun visibleOf(unit: JSONObject): Boolean =
    unit.opt("visible") as? Boolean ?: true
