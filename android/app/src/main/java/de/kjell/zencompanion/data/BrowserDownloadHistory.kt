package de.kjell.zencompanion.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.kjell.zencompanion.util.moveOver
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** How a download ended, as the list remembers it. */
internal enum class DownloadOutcome { SAVED, FAILED, CANCELLED }

/**
 * A file the browser downloaded, as the list shows it after the capsule is
 * gone. [documentUri] is the document the reader chose, kept readable across
 * launches for as long as the entry is in the list.
 */
internal data class BrowserDownloadRecord(
    /** A UUID of its own: two downloads of one file are two entries. */
    val id: String,
    val fileName: String,
    /** The page it came from, shown by the host. */
    val pageUrl: String?,
    /** The file's own address, the host's fallback. */
    val fileUrl: String?,
    val finishedAt: Long,
    /** The file's size, or -1 when it is unknown. */
    val bytes: Long,
    val outcome: DownloadOutcome,
    /** The name of the failure, for a file that did not make it. */
    val failure: String?,
    /** The document the reader chose, for a file that did. */
    val documentUri: String?,
) {
    /** The site the file belongs to: its page's, or the file's own address. */
    val host: String?
        get() = hostOf(pageUrl) ?: hostOf(fileUrl)
}

/** The host of a web address, without `www.`, or null for anything else. */
private fun hostOf(url: String?): String? {
    val address = url.orEmpty()
    val scheme = address.substringBefore(':', "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    val authority = address.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
        .substringAfter('@')
    // Without the port, as iOS shows it: `[::1]:8080` keeps its brackets.
    val host = if (authority.startsWith('[')) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    return host.removePrefix("www.").ifEmpty { null }
}

internal const val MAX_DOWNLOAD_RECORDS = 500

/** [records] with [record] newest first, the oldest over [limit] gone. */
internal fun addDownloadRecord(
    records: List<BrowserDownloadRecord>,
    record: BrowserDownloadRecord,
    limit: Int = MAX_DOWNLOAD_RECORDS,
): List<BrowserDownloadRecord> = (listOf(record) + records).take(limit)

private fun encodeRecord(record: BrowserDownloadRecord): JSONObject = JSONObject()
    .put("id", record.id)
    .put("fileName", record.fileName)
    .put("pageUrl", record.pageUrl ?: JSONObject.NULL)
    .put("fileUrl", record.fileUrl ?: JSONObject.NULL)
    .put("finishedAt", record.finishedAt)
    .put("bytes", record.bytes)
    .put("outcome", record.outcome.name)
    .put("failure", record.failure ?: JSONObject.NULL)
    .put("documentUri", record.documentUri ?: JSONObject.NULL)

/** The list as JSON, newest first. */
internal fun encodeDownloadRecords(records: List<BrowserDownloadRecord>): String = JSONArray().apply {
    records.forEach { put(encodeRecord(it)) }
}.toString()

/**
 * The list a stored file holds, newest first. A file that is not a list reads
 * as empty, and an entry that cannot be read is left out: one broken download
 * never costs the rest.
 */
internal fun decodeDownloadRecords(text: String): List<BrowserDownloadRecord> {
    val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            decodeRecord(item)?.let(::add)
        }
    }
}

private fun decodeRecord(item: JSONObject): BrowserDownloadRecord? {
    val outcome = item.optString("outcome").let { name ->
        DownloadOutcome.entries.firstOrNull { it.name == name }
    } ?: return null
    return runCatching {
        BrowserDownloadRecord(
            id = item.getString("id"),
            fileName = item.getString("fileName"),
            pageUrl = item.nullableString("pageUrl"),
            fileUrl = item.nullableString("fileUrl"),
            finishedAt = item.getLong("finishedAt"),
            bytes = item.optLong("bytes", -1L),
            outcome = outcome,
            failure = item.nullableString("failure"),
            documentUri = item.nullableString("documentUri"),
        )
    }.getOrNull()
}

private fun JSONObject.nullableString(name: String): String? =
    if (isNull(name)) null else optString(name).ifEmpty { null }

/**
 * The files the browser downloaded, on this phone only: newest first, kept
 * across launches. An entry only goes when the reader removes it or a newer
 * one pushes it over the cap, and its document access goes with it. Removing
 * an entry never deletes the file.
 */
internal object BrowserDownloadHistory {
    private const val FILE = "browser-downloads.json"

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val lock = Any()
    private var file: File? = null
    /** The application, for the document access that goes with a removed entry. */
    private var appContext: Context? = null

    private val _records = MutableStateFlow<List<BrowserDownloadRecord>>(emptyList())
    /** Newest first. */
    val records: StateFlow<List<BrowserDownloadRecord>> = _records.asStateFlow()

    fun start(context: Context) {
        val stored = File(context.filesDir, FILE)
        file = stored
        scope.launch {
            val saved = runCatching { decodeDownloadRecords(stored.readText()) }.getOrDefault(emptyList())
            synchronized(lock) {
                // Anything recorded while this was reading stays on top.
                val current = _records.value
                _records.value = (current + saved.filterNot { record -> current.any { it.id == record.id } })
                    .take(MAX_DOWNLOAD_RECORDS)
            }
        }
    }

    /** Adds [record] at the top, and forgets the documents the cap pushes out. */
    fun record(context: Context, record: BrowserDownloadRecord) {
        val dropped = synchronized(lock) {
            val current = _records.value
            val updated = addDownloadRecord(current, record)
            _records.value = updated
            current.filter { old -> updated.none { it.id == old.id } }
        }
        appContext = context.applicationContext
        save(dropped)
    }

    fun remove(context: Context, id: String) {
        val removed = synchronized(lock) {
            val current = _records.value
            val updated = current.filterNot { it.id == id }
            _records.value = updated
            current.filter { it.id == id }
        }
        appContext = context.applicationContext
        save(removed)
    }

    fun clear(context: Context) {
        val removed = synchronized(lock) {
            val current = _records.value
            _records.value = emptyList()
            current
        }
        appContext = context.applicationContext
        save(removed)
    }

    /** Only the list goes: the files stay where the reader saved them. */
    private fun save(released: List<BrowserDownloadRecord>) {
        val target = file
        val app = appContext
        scope.launch {
            if (app != null) released.forEach { release(app, it) }
            if (target == null) return@launch
            val temp = File(target.parentFile, "$FILE.tmp")
            runCatching {
                temp.writeText(encodeDownloadRecords(_records.value))
                temp.moveOver(target)
            }
        }
    }

    private fun release(context: Context, record: BrowserDownloadRecord) {
        val uri = record.documentUri ?: return
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(uri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }
}
