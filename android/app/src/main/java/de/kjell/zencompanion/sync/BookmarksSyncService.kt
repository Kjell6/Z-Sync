package de.kjell.zencompanion.sync

import android.content.Context
import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.data.DemoCatalog
import de.kjell.zencompanion.util.moveOver
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Outcome of saving one link as a bookmark. */
enum class BookmarkSaveResult {
    SAVED,
    ALREADY_SAVED,
}

/** The account's `meta/global` does not allow bookmark writes (SPEC §7.6). */
const val ZEN_BOOKMARKS_READ_ONLY_MESSAGE = "Zen bookmarks are read-only for this account."

class BookmarksReadOnlyException : Exception(ZEN_BOOKMARKS_READ_ONLY_MESSAGE)

/**
 * Reads and writes the Firefox Sync `bookmarks` collection that backs the Zen
 * bookmark source (SPEC §7.6): a conflict-safe read, one conditional POST, and
 * one re-read/retry on 412 or a partial per-record outcome.
 */
object BookmarksSyncService {
    const val COLLECTION = "bookmarks"

    private const val CACHE_FILE = "bookmarks-sync-cache.json"

    // MARK: - Read

    /** The visible tree from the server (demo: the bundled catalog). */
    suspend fun fetchTree(context: Context): List<BookmarkNode> {
        if (AccountStore.isDemo(context)) return DemoCatalog.bookmarks.tree()
        return AccountStore.withClient(context) { client -> fetchTree(client, context) }
    }

    suspend fun fetchTree(client: SyncClient, context: Context? = null): List<BookmarkNode> =
        withContext(Dispatchers.IO) {
            val read = client.getCollectionWithMetadata(COLLECTION)
            val cleartexts = read.records.mapNotNull { record ->
                runCatching { client.decryptRecord(COLLECTION, record) }.getOrNull()
            }
            val tree = ZenBookmarksTree.build(cleartexts)
            if (context != null) cache(context, tree)
            tree
        }

    /** The last fetched tree, or null when nothing was cached yet. */
    fun cachedTree(context: Context): List<BookmarkNode>? {
        if (AccountStore.isDemo(context)) return DemoCatalog.bookmarks.tree()
        val text = runCatching { cacheFile(context).readText() }.getOrNull()
        if (text.isNullOrBlank()) return null
        return ZenBookmarksCache.decode(text)
    }

    /** True when [url] is in the last fetched tree. Never hits the network. */
    fun isBookmarked(context: Context, url: String): Boolean {
        if (AccountStore.isDemo(context)) return DemoCatalog.bookmarks.bookmark(url) != null
        return cachedTree(context).orEmpty().anyNode { it.url == url }
    }

    private fun List<BookmarkNode>.anyNode(predicate: (BookmarkNode) -> Boolean): Boolean =
        any { predicate(it) || it.children.anyNode(predicate) }

    // MARK: - Write

    suspend fun add(context: Context, url: String, title: String): BookmarkSaveResult {
        if (AccountStore.isDemo(context)) return DemoCatalog.bookmarks.add(url, title)
        return AccountStore.withClient(context) { client -> add(client, url, title) }
    }

    suspend fun add(
        client: SyncClient,
        url: String,
        title: String,
        id: String = ZenBookmarksWriter.newBookmarkId(),
        now: Long = System.currentTimeMillis(),
    ): BookmarkSaveResult = write(
        client = client,
        detail = "add bookmark '$id'",
        plan = { records, meta -> ZenBookmarksWriter.planAdd(records, meta, url, title, id, now) },
        onSaved = { BookmarkSaveResult.SAVED },
        onAlreadySaved = { BookmarkSaveResult.ALREADY_SAVED },
    )

    suspend fun rename(context: Context, id: String, title: String) {
        if (AccountStore.isDemo(context)) {
            DemoCatalog.bookmarks.rename(id, title)
            return
        }
        AccountStore.withClient(context) { client -> rename(client, id, title) }
    }

    suspend fun rename(client: SyncClient, id: String, title: String) {
        write(
            client = client,
            detail = "rename bookmark '$id'",
            plan = { records, meta -> ZenBookmarksWriter.planRename(records, meta, id, title) },
            onSaved = { Unit },
            onAlreadySaved = { Unit },
        )
    }

    suspend fun delete(context: Context, id: String) {
        if (AccountStore.isDemo(context)) {
            DemoCatalog.bookmarks.delete(id)
            return
        }
        AccountStore.withClient(context) { client -> delete(client, id) }
    }

    suspend fun delete(client: SyncClient, id: String) = withContext(Dispatchers.IO) {
        var lastFailure: PostOutcome = PostOutcome.Applied
        for (attempt in 0 until 2) {
            val read = client.getCollectionWithMetadata(COLLECTION)
            val meta = client.metaGlobalPayload()
            when (val plan = ZenBookmarksWriter.planDelete(cleartexts(client, read.records), meta, id)) {
                is BookmarkWritePlan.Post -> {
                    when (val outcome = client.postRecords(COLLECTION, plan.records, read.lastModified)) {
                        is PostOutcome.Applied -> return@withContext
                        else -> lastFailure = outcome
                    }
                }
                // The first read still had the record; a retry no longer does
                // because our own tombstone was stored. Finish any parent
                // rewrite the server rejected.
                BookmarkWritePlan.NotFound -> {
                    if (attempt == 0) throw SyncError.TargetMissing
                    val cleanup = ZenBookmarksWriter.planRemoveFromParents(cleartexts(client, read.records), id)
                    if (cleanup.isEmpty()) return@withContext
                    when (val outcome = client.postRecords(COLLECTION, cleanup, read.lastModified)) {
                        is PostOutcome.Applied -> return@withContext
                        else -> lastFailure = outcome
                    }
                }
                BookmarkWritePlan.ReadOnly -> throw BookmarksReadOnlyException()
                BookmarkWritePlan.AlreadySaved -> return@withContext
            }
        }
        throw SyncError.Conflict("delete bookmark '$id': ${failureSummary(lastFailure)}")
    }

    /**
     * One conflict-safe read, one conditional POST, then at most one retry
     * that recomputes the same edit (same new id) against a fresh read.
     */
    private suspend fun <T> write(
        client: SyncClient,
        detail: String,
        plan: (records: List<JSONObject>, metaGlobal: String?) -> BookmarkWritePlan,
        onSaved: () -> T,
        onAlreadySaved: () -> T,
    ): T = withContext(Dispatchers.IO) {
        var lastFailure: PostOutcome = PostOutcome.Applied
        for (attempt in 0 until 2) {
            val read = client.getCollectionWithMetadata(COLLECTION)
            val records = cleartexts(client, read.records)
            when (val planned = plan(records, client.metaGlobalPayload())) {
                is BookmarkWritePlan.Post -> {
                    when (val outcome = client.postRecords(COLLECTION, planned.records, read.lastModified)) {
                        is PostOutcome.Applied -> return@withContext onSaved()
                        else -> lastFailure = outcome
                    }
                }
                BookmarkWritePlan.AlreadySaved -> return@withContext onAlreadySaved()
                BookmarkWritePlan.ReadOnly -> throw BookmarksReadOnlyException()
                BookmarkWritePlan.NotFound -> throw SyncError.TargetMissing
            }
        }
        throw SyncError.Conflict("$detail: ${failureSummary(lastFailure)}")
    }

    /** Decrypted cleartexts of one planning read; an undecryptable record refuses the write (SPEC §7.5). */
    private fun cleartexts(client: SyncClient, records: List<JSONObject>): List<JSONObject> =
        records.map { record ->
            try {
                client.decryptRecord(COLLECTION, record)
            } catch (_: Exception) {
                throw SyncError.IncompleteRead
            }
        }

    private fun failureSummary(outcome: PostOutcome): String = when (outcome) {
        is PostOutcome.PreconditionFailed -> "conditional write lost the race twice"
        is PostOutcome.PartialFailure -> {
            val failed = outcome.failed.entries.joinToString { "${it.key}=${it.value}" }
            val missing = outcome.missingIds.joinToString()
            "batch rejected (failed: [$failed], missing: [$missing])"
        }
        is PostOutcome.Applied -> "applied"
    }

    // MARK: - Cache

    private fun cacheFile(context: Context) = File(context.filesDir, CACHE_FILE)

    private fun cache(context: Context, tree: List<BookmarkNode>) {
        runCatching {
            val file = cacheFile(context)
            val temp = File(file.parentFile, file.name + ".tmp")
            file.parentFile?.mkdirs()
            temp.writeText(ZenBookmarksCache.encode(tree))
            temp.moveOver(file)
        }
    }
}
