package de.kjell.zencompanion.data

import android.content.Context
import de.kjell.zencompanion.util.moveOver
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Why a page was closed: by the reader, or by the browser itself. */
enum class ClosedPageReason(val wire: String) {
    MANUAL("manual"),
    AUTOMATIC("automatic"),
    ;

    companion object {
        fun fromWire(value: String?): ClosedPageReason = entries.firstOrNull { it.wire == value } ?: MANUAL
    }
}

/**
 * One page the reader closed, kept so it can be opened again. A page closed
 * twice is two entries, unless the second close follows at once.
 */
data class ClosedPage(
    /** A UUID of its own, so two entries of one address stay apart. */
    val id: String,
    val url: String,
    /** The page's title, when it had one. */
    val title: String?,
    val closedAt: Long,
    val reason: ClosedPageReason,
) {
    /** The site's name as the history rows print it: no `www`, no scheme. */
    val host: String get() = hostOf(url)
}

internal const val MAX_CLOSED_PAGES = 100
internal const val CLOSED_PAGE_MAX_AGE_MS = 30L * 24 * 60 * 60 * 1_000
/** Two closes of one page this close together are one close. */
internal const val CLOSED_PAGE_DUPLICATE_MS = 2_000L

/** [pages] without what is not a web page, and with every login taken out of the address. */
internal fun cleanedClosedPages(pages: List<ClosedPage>): List<ClosedPage> = pages.mapNotNull { page ->
    val address = historyAddress(page.url) ?: return@mapNotNull null
    if (address == page.url) page else page.copy(url = address)
}

/** [pages] newest first, without what is older than 30 days, and no more than [limit]. */
internal fun prunedClosedPages(
    pages: List<ClosedPage>,
    now: Long,
    limit: Int = MAX_CLOSED_PAGES,
): List<ClosedPage> = pages
    .filter { now - it.closedAt <= CLOSED_PAGE_MAX_AGE_MS }
    .sortedByDescending(ClosedPage::closedAt)
    .take(limit)

/**
 * [pages] with [page] on top. A close of the page already on top, within two
 * seconds of its own close, replaces that entry instead of adding a second.
 */
internal fun withClosedPage(
    pages: List<ClosedPage>,
    page: ClosedPage,
    limit: Int = MAX_CLOSED_PAGES,
): List<ClosedPage> {
    val top = pages.firstOrNull()
    val gap = top?.let { page.closedAt - it.closedAt }
    val updated = if (top != null && top.url == page.url && gap != null && gap in 0..CLOSED_PAGE_DUPLICATE_MS) {
        // The page's own close, told twice: it stays one entry, under the id
        // it already has.
        listOf(page.copy(id = top.id, title = page.title ?: top.title)) + pages.drop(1)
    } else {
        listOf(page) + pages
    }
    return prunedClosedPages(updated, page.closedAt, limit)
}

/**
 * The pages closed in the browser, on this phone only: it never enters Zen's
 * data and stays out of device backups. It is the phone's, not the account's,
 * so signing out keeps it.
 *
 * Private pages are never recorded here: the store knows nothing of privacy,
 * and the caller leaves a private page out.
 *
 * The list is read once [start] runs, pruned as it is read.
 *
 * iOS port: `ClosedPagesStore` in `Browser/ClosedPages.swift`.
 */
object ClosedPages {
    private const val FILE = "closed-pages.json"
    private const val SAVE_DELAY_MS = 1_000L

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var file: File? = null
    private var pendingSave: Job? = null
    @Volatile private var hasPendingSave = false
    private val lock = Any()

    private val _entries = MutableStateFlow<List<ClosedPage>>(emptyList())
    /** Newest first. */
    val entries: StateFlow<List<ClosedPage>> = _entries.asStateFlow()

    fun start(context: Context) = start(File(context.filesDir, FILE))

    /** Loads the list from [stored], pruned as it is read. */
    internal fun start(stored: File) {
        pendingSave?.cancel()
        pendingSave = null
        hasPendingSave = false
        file = stored
        val saved = runCatching { decode(stored.readText()) }.getOrDefault(emptyList())
        synchronized(lock) {
            val loaded = prunedClosedPages(cleanedClosedPages(saved), System.currentTimeMillis())
            _entries.value = loaded
            // Nothing waits to be saved here: the loaded list is what goes.
            if (loaded != saved) write()
        }
    }

    /**
     * Remembers a page the reader closed. Only a web page is kept, and the
     * address loses its login, exactly as history does it.
     */
    fun record(url: String?, title: String?, reason: ClosedPageReason, at: Long = System.currentTimeMillis()) {
        val address = historyAddress(url) ?: return
        val page = ClosedPage(
            id = UUID.randomUUID().toString(),
            url = address,
            title = title?.ifEmpty { null },
            closedAt = at,
            reason = reason,
        )
        synchronized(lock) { _entries.update { withClosedPage(it, page) } }
        scheduleSave()
    }

    /** Drops what is older than 30 days, and what a full list pushes out. */
    fun prune(now: Long = System.currentTimeMillis()) {
        val changed = synchronized(lock) {
            val current = _entries.value
            val pruned = prunedClosedPages(current, now)
            if (pruned == current) return@synchronized false
            _entries.value = pruned
            true
        }
        if (changed) scheduleSave()
    }

    /** Takes one page out of the list and hands it back, or null when it was not there. */
    fun remove(id: String): ClosedPage? {
        val removed = synchronized(lock) {
            val current = _entries.value
            val found = current.firstOrNull { it.id == id }
            if (found != null) _entries.value = current.filterNot { it.id == id }
            found
        }
        if (removed != null) scheduleSave()
        return removed
    }

    fun removeAll() {
        synchronized(lock) { _entries.value = emptyList() }
        pendingSave?.cancel()
        pendingSave = null
        hasPendingSave = false
        // Deleted here, not in a coroutine, so a reload right after cannot read
        // the list back.
        file?.delete()
        temporaryFile()?.delete()
    }

    /** Writes a waiting save right away. Nothing is waiting after [removeAll], so this cannot bring a removed list back. */
    fun saveNow() {
        if (!hasPendingSave) return
        pendingSave?.cancel()
        pendingSave = null
        hasPendingSave = false
        write()
    }

    private fun scheduleSave() {
        pendingSave?.cancel()
        hasPendingSave = true
        pendingSave = scope.launch {
            delay(SAVE_DELAY_MS)
            pendingSave = null
            hasPendingSave = false
            write()
        }
    }

    private fun write() {
        val target = file ?: return
        val temp = temporaryFile() ?: return
        val entries = _entries.value
        runCatching {
            temp.writeText(encode(entries))
            temp.moveOver(target)
        }
    }

    private fun temporaryFile(): File? = file?.let { File(it.parentFile, "$FILE.tmp") }

    private fun encode(pages: List<ClosedPage>): String = JSONArray().apply {
        pages.forEach { page ->
            put(
                JSONObject()
                    .put("id", page.id)
                    .put("url", page.url)
                    .put("title", page.title ?: JSONObject.NULL)
                    .put("closedAt", page.closedAt)
                    .put("reason", page.reason.wire),
            )
        }
    }.toString()

    /**
     * The list a stored file holds, newest first. A file that is not a list
     * reads as empty, and an entry that cannot be read is left out.
     */
    private fun decode(text: String): List<ClosedPage> {
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id")
                val url = item.optString("url")
                if (id.isEmpty() || url.isEmpty()) continue
                add(
                    ClosedPage(
                        id = id,
                        url = url,
                        title = if (item.isNull("title")) null else item.optString("title").ifEmpty { null },
                        closedAt = item.optLong("closedAt"),
                        reason = ClosedPageReason.fromWire(item.optString("reason")),
                    ),
                )
            }
        }
    }
}
