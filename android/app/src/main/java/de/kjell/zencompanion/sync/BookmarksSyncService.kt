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
            // Captured before the network: a sign-out clears the cache while this
            // fetch is in flight, and its tree must not land after that.
            val generation = cacheGeneration.get()
            val read = client.getCollectionWithMetadata(COLLECTION)
            val cleartexts = read.records.mapNotNull { record ->
                runCatching { client.decryptRecord(COLLECTION, record) }.getOrNull()
            }
            val tree = ZenBookmarksTree.build(cleartexts)
            if (context != null && generation == cacheGeneration.get()) {
                cache(context, tree)
            }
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
        plan = { records, meta, previous ->
            ZenBookmarksWriter.planAdd(records, meta, url, title, id, now, previous)
        },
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
            plan = { records, meta, _ -> ZenBookmarksWriter.planRename(records, meta, id, title) },
            onSaved = { Unit },
            onAlreadySaved = { Unit },
        )
    }

    suspend fun delete(context: Context, id: String, expectedBmkUri: String? = null) {
        if (AccountStore.isDemo(context)) {
            DemoCatalog.bookmarks.delete(id)
            return
        }
        AccountStore.withClient(context) { client -> delete(client, id, expectedBmkUri) }
    }

    /**
     * One conditional POST of the tombstone and its parent, then at most one
     * retry (SPEC §7.6 rules 6–7). [expectedBmkUri] pins the URL the caller
     * means to remove: a fresh record with another URL is not deleted.
     */
    suspend fun delete(
        client: SyncClient,
        id: String,
        expectedBmkUri: String? = null,
    ) = withContext(Dispatchers.IO) {
        var previous: BookmarkPostResult? = null
        var lastFailure: PostOutcome = PostOutcome.Applied
        for (attempt in 0 until 2) {
            val read = client.getCollectionWithMetadata(COLLECTION)
            val meta = client.metaGlobalPayload()
            val plan = ZenBookmarksWriter.planDelete(
                collection = cleartexts(client, read.records),
                metaGlobal = meta,
                id = id,
                expectedBmkUri = expectedBmkUri,
                previous = previous,
            )
            when (plan) {
                is BookmarkWritePlan.Post -> {
                    val outcome = client.postRecords(COLLECTION, plan.records, read.lastModified)
                    when (outcome) {
                        is PostOutcome.Applied -> return@withContext
                        is PostOutcome.PartialFailure -> {
                            // The rejected records drive the retry: only what the
                            // server did not store is planned again.
                            previous = BookmarkPostResult(outcome.success, outcome.failed)
                            lastFailure = outcome
                        }
                        is PostOutcome.PreconditionFailed -> lastFailure = outcome
                    }
                }
                // The recovery rule found the parent already rewritten.
                BookmarkWritePlan.Saved -> return@withContext
                BookmarkWritePlan.Changed -> return@withContext
                BookmarkWritePlan.ReadOnly -> throw BookmarksReadOnlyException()
                // A folder, a root, or nothing under this id any more.
                BookmarkWritePlan.InvalidTarget,
                BookmarkWritePlan.NotFound,
                -> throw SyncError.TargetMissing
                BookmarkWritePlan.AlreadySaved,
                BookmarkWritePlan.MobileOccupied,
                -> throw SyncError.Conflict("delete bookmark '$id': impossible plan")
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
        plan: (
            records: List<JSONObject>,
            metaGlobal: String?,
            previous: BookmarkPostResult?,
        ) -> BookmarkWritePlan,
        onSaved: () -> T,
        onAlreadySaved: () -> T,
    ): T = withContext(Dispatchers.IO) {
        var previous: BookmarkPostResult? = null
        var lastFailure: PostOutcome = PostOutcome.Applied
        for (attempt in 0 until 2) {
            val read = client.getCollectionWithMetadata(COLLECTION)
            val records = cleartexts(client, read.records)
            when (val planned = plan(records, client.metaGlobalPayload(), previous)) {
                is BookmarkWritePlan.Post -> {
                    when (val outcome = client.postRecords(COLLECTION, planned.records, read.lastModified)) {
                        is PostOutcome.Applied -> return@withContext onSaved()
                        is PostOutcome.PartialFailure -> {
                            previous = BookmarkPostResult(outcome.success, outcome.failed)
                            lastFailure = outcome
                        }
                        is PostOutcome.PreconditionFailed -> lastFailure = outcome
                    }
                }
                BookmarkWritePlan.AlreadySaved,
                -> return@withContext onAlreadySaved()
                // A recovery rule found the edit already applied.
                BookmarkWritePlan.Saved,
                -> return@withContext onSaved()
                BookmarkWritePlan.ReadOnly -> throw BookmarksReadOnlyException()
                BookmarkWritePlan.MobileOccupied,
                -> throw SyncError.Conflict("$detail: the mobile id is not a folder")
                BookmarkWritePlan.NotFound,
                BookmarkWritePlan.InvalidTarget,
                BookmarkWritePlan.Changed,
                -> throw SyncError.TargetMissing
            }
        }
        throw SyncError.Conflict("$detail: ${failureSummary(lastFailure)}")
    }

    /**
     * Decrypted cleartexts of one planning read. A record with no payload or
     * one that does not decrypt aborts the write — a planner may not build from
     * a collection that was only partly read (SPEC §7.6 rule 2).
     */
    private fun cleartexts(client: SyncClient, records: List<JSONObject>): List<JSONObject> =
        records.map { record ->
            try {
                client.decryptRecord(COLLECTION, record, requirePayload = true)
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

    /**
     * Bumped whenever the cache is cleared (sign-out). A fetch that captured an
     * older generation must not write afterwards: its tree belongs to the
     * account that just left (SPEC §7.6 "Local snapshot cache" is per account).
     */
    private val cacheGeneration = java.util.concurrent.atomic.AtomicLong(0)

    /** Drops the last fetched tree; the next account must never read it. */
    fun clearCache(context: Context) {
        cacheGeneration.incrementAndGet()
        runCatching { cacheFile(context).delete() }
    }

    private fun cacheFile(context: Context) = File(context.filesDir, CACHE_FILE)

    private fun cache(context: Context, tree: List<BookmarkNode>) {
        runCatching {
            val directory = context.filesDir
            directory.mkdirs()
            // A temp file per write: two overlapping refreshes must never share
            // one inode, or the older one keeps writing into the published file.
            val temp = File.createTempFile("bookmarks-sync-cache", ".tmp", directory)
            try {
                temp.writeText(ZenBookmarksCache.encode(tree))
                temp.moveOver(cacheFile(context))
            } finally {
                temp.delete()
            }
        }
    }
}
