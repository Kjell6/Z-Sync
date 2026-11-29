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
 * Where a unit sits relative to the reader's viewport: the order the page is
 * translated in. A second post of one id moves it to the lane it names.
 */
enum class PageTextLane(val wire: String) {
    /** On screen: the reader is looking at it. */
    VISIBLE("visible"),

    /** Close to the viewport, so a scroll finds it translated. */
    NEAR("near"),

    /** The rest of the page, translated while the reader reads. */
    FAR("far"),
    ;

    companion object {
        fun fromWire(name: String): PageTextLane? = entries.firstOrNull { it.wire == name }
    }
}

/**
 * One piece of page text: the page script's id for it, and what it says.
 * [lane] is the order native works in; an older script leaves the lane out and
 * then [visible] says whether the unit was on screen, the rest counting as near.
 * [seq] is the page script's own order for the message that carried the text, 0
 * when it did not say: it orders text against a snapshot's read, not against
 * when the message reached the app.
 */
data class PageTextUnit(
    val id: Int,
    val text: String,
    val lane: PageTextLane = PageTextLane.VISIBLE,
    val seq: Int = 0,
) {
    /** In the reader's viewport, so it is translated first. True only for [PageTextLane.VISIBLE]. */
    val visible: Boolean get() = lane == PageTextLane.VISIBLE

    /** Older callers say only whether the unit was on screen. */
    constructor(id: Int, text: String, visible: Boolean) : this(
        id,
        text,
        if (visible) PageTextLane.VISIBLE else PageTextLane.NEAR,
    )
}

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
 * so only what is around the viewport comes at once. [seq] is the script's own
 * order when it began the read: a message built after that has a higher one.
 */
data class PageTextSnapshot(
    val lang: String?,
    val sample: String,
    val units: List<PageTextUnit>,
    val deferred: Int = 0,
    val seq: Int = 0,
)

/**
 * The page's text still to translate for one job, in the order it should go:
 * what the reader sees first, then what lies near the viewport, then the rest
 * of the page.
 *
 * Units are known by id. A unit the page posted again (new text, or a move
 * between lanes) is taken out and added at the end of its new lane, so the
 * newest text is what the engine gets and the lane is where it goes next.
 * Every lane is a map keyed by id and a second map says which lane an id sits
 * in, so a replacement or a drop never scans the other lanes: merging a fresh
 * snapshot stays linear however many units the page replaced.
 * Plain Kotlin, no coroutines, so the ordering rules can be tested on their
 * own.
 */
class PageTranslationQueue {
    private val visible = LinkedHashMap<Int, PageTextUnit>()
    private val near = LinkedHashMap<Int, PageTextUnit>()
    private val far = LinkedHashMap<Int, PageTextUnit>()

    /**
     * The lane each queued id sits in, so a replacement or a drop touches one
     * lane instead of scanning all three.
     */
    private val lanes = HashMap<Int, PageTextLane>()

    /**
     * The page script's seq of the message that queued each id: a snapshot can
     * tell text posted before its read from text posted after it.
     */
    private val seqs = HashMap<Int, Int>()

    /** Something the reader can see is waiting: it is the next thing to go. */
    val hasVisible: Boolean get() = visible.isNotEmpty()

    /** Something close to the viewport is waiting, after the visible lane. */
    val hasNear: Boolean get() = near.isNotEmpty()

    /** The rest of the page is waiting, after the near lane. */
    val hasFar: Boolean get() = far.isNotEmpty()
    val isEmpty: Boolean get() = lanes.isEmpty()
    val size: Int get() = lanes.size

    /**
     * Adds units at the end of their lane. Past the page limit the newest far
     * units are left out first, then the newest near ones; a unit that was
     * already queued stays, with new text and its new lane. [seq] is the page
     * script's seq of the message that carried them; null keeps each unit's own.
     */
    fun enqueue(units: List<PageTextUnit>, seq: Int? = null) {
        // Lane by lane, so at the limit the visible lane keeps its place and
        // the near lane is filled before the far one.
        for (lane in LaneOrder) {
            for (unit in units) {
                if (unit.lane != lane) continue
                if (unit.text.isBlank()) continue
                val queued = lanes.containsKey(unit.id)
                if (queued) takeOut(unit.id)
                if (!queued && lane != PageTextLane.VISIBLE && lanes.size >= PageTranslationMaxSnapshotUnits) {
                    continue
                }
                laneQueue(lane)[unit.id] = unit
                lanes[unit.id] = lane
                seqs[unit.id] = seq ?: unit.seq
            }
        }
    }

    /**
     * Adds a snapshot's units. One already queued from a message the script
     * built before it read the page is replaced by the snapshot's text: the
     * snapshot's seq is higher. One queued from a message built after the read
     * holds newer text and stays, whatever order the two arrived in.
     *
     * The read saw the whole page, so a queued unit it left out is no longer
     * near: the script held it back (or the page dropped it), and it must not
     * run as visible ahead of the text the read did report. Entries posted
     * after the read keep their place.
     */
    fun mergeSnapshot(units: List<PageTextUnit>, seq: Int) {
        if (seq > 0) {
            val read = units.mapTo(HashSet(units.size)) { it.id }
            val movedOut = lanes.keys.filter { id ->
                id !in read && (seqs[id] ?: 0) < seq
            }
            for (id in movedOut) takeOut(id)
        }
        enqueue(units.filter { queued -> seqs[queued.id]?.let { it < seq } ?: true }, seq = seq)
    }

    /**
     * Whether a drop with [seq] applies to [id]: true while the id is not
     * queued at all, or when the message was built after the text that queued
     * it. A stale drop leaves the newer text alone.
     */
    fun dropApplies(id: Int, seq: Int): Boolean {
        val queued = seqs[id] ?: return true
        return seq == 0 || seq > queued
    }

    /**
     * Units the script says left the near zone before the engine got to them.
     * [seq] is the page's own order of that message: a drop built before a
     * later post of the same id must not take that newer text out of the queue.
     * A drop without a seq keeps the older rule and removes the id.
     */
    fun drop(dropping: List<Int>, seq: Int = 0) {
        if (dropping.isEmpty()) return
        for (id in dropping) {
            if (dropApplies(id, seq)) takeOut(id)
        }
    }

    /**
     * Up to [limit] units, all from the most urgent lane that has any left:
     * what the reader sees is never sent to the engine with text further down
     * the page, so a failure on that text cannot hold back the text on screen.
     * A page with nothing visible left moves on to the near lane, then to the
     * rest of the page.
     */
    fun next(limit: Int): List<PageTextUnit> {
        if (limit <= 0) return emptyList()
        val lane = when {
            visible.isNotEmpty() -> visible
            near.isNotEmpty() -> near
            else -> far
        }
        val taken = ArrayList<PageTextUnit>(minOf(limit, lane.size))
        val iterator = lane.values.iterator()
        while (taken.size < limit && iterator.hasNext()) {
            val unit = iterator.next()
            iterator.remove()
            forget(unit.id)
            taken += unit
        }
        return taken
    }

    fun contains(id: Int): Boolean = lanes.containsKey(id)

    private fun laneQueue(lane: PageTextLane): LinkedHashMap<Int, PageTextUnit> = when (lane) {
        PageTextLane.VISIBLE -> visible
        PageTextLane.NEAR -> near
        PageTextLane.FAR -> far
    }

    private fun takeOut(id: Int) {
        val lane = lanes[id] ?: return
        laneQueue(lane).remove(id)
        forget(id)
    }

    /** The id is no longer queued, wherever it was taken from. */
    private fun forget(id: Int) {
        lanes.remove(id)
        seqs.remove(id)
    }

    private companion object {
        /** The order native works in, and the order the cap fills. */
        val LaneOrder = listOf(PageTextLane.VISIBLE, PageTextLane.NEAR, PageTextLane.FAR)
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

/** The rest of the page is translated while the reader reads: nobody waits for it. */
const val PageTranslationFarChunk = 24

/** Translations kept per page, so a second run costs nothing. Cleared when full. */
const val PageTranslationMemoLimit = 5000

/**
 * One message from the page script: text it added or changed, or ids of
 * queued units that left the near zone.
 */
sealed interface PageTranslationMessage {
    /** New or changed text, or a near unit scrolled into view. */
    data class Units(val units: List<PageTextUnit>) : PageTranslationMessage

    /**
     * Queued units that left the near zone before the engine had them. [seq]
     * is the page script's own order for the message, 0 when an older script
     * did not say: it orders the drop against a snapshot's read, not against
     * when the message reached the app.
     */
    data class Drop(val ids: List<Int>, val seq: Int = 0) : PageTranslationMessage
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
            val units = parsePageTranslationUnits(message.optJSONArray("units"), pageSeq(message))
                ?: return@runCatching null
            PageTranslationMessage.Units(units)
        }
        "drop" -> {
            val ids = parsePageDropIds(message.optJSONArray("ids")) ?: return@runCatching null
            PageTranslationMessage.Drop(ids, pageSeq(message))
        }
        // A route change is the next slice's; nothing to do with it yet.
        else -> null
    }
}.getOrNull()

/**
 * The page script's own order for what it reported: the seq of a message, 0
 * when an older script did not say or said no count.
 */
private fun pageSeq(message: JSONObject): Int =
    (message.opt("seq") as? Int)?.takeIf { it > 0 } ?: 0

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
    val seq = pageSeq(snapshot)
    // The script always answers with a units array, empty for a page without
    // text. Without it nothing can be translated, so this is not a snapshot.
    val units = snapshot.optJSONArray("units") ?: return@runCatching null
    PageTextSnapshot(
        lang = if (snapshot.isNull("lang")) null else snapshot.opt("lang") as? String,
        sample = snapshot.opt("sample") as? String ?: "",
        units = parsePageSnapshotUnits(units, seq) ?: emptyList(),
        deferred = snapshot.opt("deferred") as? Int ?: 0,
        seq = seq,
    )
}.getOrNull()

/**
 * Checks one `units` array. Null when any unit is not an `id` int and a short
 * enough string: a message is taken whole or not at all. [seq] is the seq of
 * the message that carried it, kept on every unit for the queue's merge.
 */
internal fun parsePageTranslationUnits(units: JSONArray?, seq: Int = 0): List<PageTextUnit>? {
    units ?: return null
    if (units.length() > PageTranslationMaxUnits) return null
    val parsed = ArrayList<PageTextUnit>(units.length())
    for (index in 0 until units.length()) {
        val unit = units.optJSONObject(index) ?: return null
        // `optInt` turns "12" and 1.5 into a number too; only a real int passes.
        val id = unit.opt("id") as? Int ?: return null
        val text = unit.opt("text") as? String ?: return null
        if (text.length > PageTranslationMaxText) return null
        val lane = laneOf(unit) ?: return null
        if (text.isBlank()) continue
        parsed += PageTextUnit(id, text, lane = lane, seq = seq)
    }
    return parsed
}

/**
 * Checks the `units` array of a snapshot. A page holds far more text than one
 * message may carry, and one odd unit at the end of it says nothing about the
 * rest, so a unit that is malformed or too long is left out instead of the
 * whole page. Null only when the array itself is not an array.
 */
internal fun parsePageSnapshotUnits(units: JSONArray?, seq: Int = 0): List<PageTextUnit>? {
    units ?: return null
    val count = minOf(units.length(), PageTranslationMaxSnapshotUnits)
    val parsed = ArrayList<PageTextUnit>(minOf(count, 1024))
    for (index in 0 until count) {
        val unit = units.optJSONObject(index) ?: continue
        val id = unit.opt("id") as? Int ?: continue
        val text = unit.opt("text") as? String ?: continue
        if (text.length > PageTranslationMaxText) continue
        val lane = laneOf(unit) ?: continue
        if (text.isBlank()) continue
        parsed += PageTextUnit(id, text, lane = lane, seq = seq)
    }
    return parsed
}

/**
 * The lane a unit sits in. An older script says only whether it was on screen,
 * and then the rest of the page counts as near; a lane this app does not know
 * makes the unit malformed, like any other wrong field.
 */
private fun laneOf(unit: JSONObject): PageTextLane? {
    if (!unit.has("lane")) {
        // Older scripts did not say: then the unit was on screen.
        return if (unit.opt("visible") as? Boolean ?: true) PageTextLane.VISIBLE else PageTextLane.NEAR
    }
    val name = unit.opt("lane") as? String ?: return null
    return PageTextLane.fromWire(name)
}
