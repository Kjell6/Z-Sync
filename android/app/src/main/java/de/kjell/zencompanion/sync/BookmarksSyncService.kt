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

/**
 * Outcome of deleting one bookmark (SPEC §7.6 rules 6–7). Only [DELETED] means
 * the bookmark was actually removed; [CHANGED] and [RESTORED] send nothing.
 */
enum class BookmarkDeleteResult {
    DELETED,

    /** The record now holds another URL: not removed. */
    CHANGED,

    /** Another client restored the bookmark after this one tombstoned it: not removed. */
    RESTORED,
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

    /**
     * Test seam: runs after a fetch has read the collection but before it
     * publishes the tree. Pausing here lets a regression test sign out
     * between the fetch and the cache write.
     */
    internal var beforeCachePublish: (() -> Unit)? = null

    /**
     * Test seam: runs after a fetch's cache publication attempt has finished,
     * whatever its outcome. A test can wait on it instead of sleeping to learn
     * that a superseded read is done.
     */
    internal var afterCachePublish: (() -> Unit)? = null

    // MARK: - Read

    /** The visible tree from the server (demo: the bundled catalog). */
    suspend fun fetchTree(context: Context): List<BookmarkNode> {
        if (AccountStore.isDemo(context)) return DemoCatalog.bookmarks.tree()
        // Session ownership is captured before the client is acquired: a
        // sign-out (and a new sign-in) while credentials are being fetched
        // must not let the old account's tree be cached under the new one.
        val generation = cacheGeneration.get()
        val account = accountUid(context)
        return AccountStore.withClient(context) { client ->
            fetchTree(client, context, generation, account)
        }
    }

    suspend fun fetchTree(
        client: SyncClient,
        context: Context? = null,
        capturedGeneration: Long? = null,
        capturedAccount: String? = null,
    ): List<BookmarkNode> =
        withContext(Dispatchers.IO) {
            // Captured before the network: a sign-out clears the cache while this
            // fetch is in flight, and its tree must not land after that. The
            // generation is checked again inside the publication lock, together
            // with the file replacement.
            val generation = capturedGeneration ?: cacheGeneration.get()
            val account = capturedAccount ?: context?.let(::accountUid)
            // Orders the cache commits of overlapping reads: a read that began
            // earlier holds older data, so it must not overwrite what a later
            // read already stored (a failed move's recovery read racing a
            // newer refresh).
            val readId = readSequence.incrementAndGet()
            val read = client.getCollectionWithMetadata(COLLECTION)
            val cleartexts = read.records.mapNotNull { record ->
                runCatching { client.decryptRecord(COLLECTION, record) }.getOrNull()
            }
            val tree = ZenBookmarksTree.build(cleartexts)
            if (context != null) {
                beforeCachePublish?.invoke()
                // The version the read observed decides which overlapping read
                // owns the cache (see `supersedesCache`).
                cache(context, tree, generation, account, readId, cacheVersion(read.lastModified))
                afterCachePublish?.invoke()
            }
            tree
        }

    /** The last fetched tree for the current account, or null when nothing is cached. */
    fun cachedTree(context: Context): List<BookmarkNode>? {
        if (AccountStore.isDemo(context)) return DemoCatalog.bookmarks.tree()
        val text = runCatching { cacheFile(context).readText() }.getOrNull()
        if (text.isNullOrBlank()) return null
        return ZenBookmarksCache.decode(text, accountUid(context))
    }

    /** True when [url] is in the last fetched tree. Never hits the network. */
    fun isBookmarked(context: Context, url: String): Boolean {
        if (AccountStore.isDemo(context)) return DemoCatalog.bookmarks.bookmark(url) != null
        return cachedTree(context).orEmpty().anyNode { it.url == url }
    }

    private fun List<BookmarkNode>.anyNode(predicate: (BookmarkNode) -> Boolean): Boolean =
        any { predicate(it) || it.children.anyNode(predicate) }

    // MARK: - Write

    /** Adds [url] to [parentId] (null or `mobile`: Mobile Bookmarks), SPEC §7.6 rules 3 and 9. */
    suspend fun add(context: Context, url: String, title: String, parentId: String? = null): BookmarkSaveResult {
        if (AccountStore.isDemo(context)) return DemoCatalog.bookmarks.add(url, title, parentId)
        return AccountStore.withRenewingClient(context) { client, renew ->
            add(client, url, title, parentId = parentId, renew = renew)
        }
    }

    suspend fun add(
        client: SyncClient,
        url: String,
        title: String,
        id: String = ZenBookmarksWriter.newBookmarkId(),
        now: Long = System.currentTimeMillis(),
        parentId: String? = null,
        renew: (suspend () -> SyncClient)? = null,
    ): BookmarkSaveResult = write(
        session = EditSession(client, renew),
        detail = "add bookmark '$id'",
        plan = { records, meta, previous ->
            ZenBookmarksWriter.planAdd(records, meta, url, title, id, now, previous, parentId)
        },
        onSaved = { BookmarkSaveResult.SAVED },
        onAlreadySaved = { BookmarkSaveResult.ALREADY_SAVED },
    )

    /**
     * Moves [id] into [parentId] at [placement] among the destination's
     * visible children (the end by default), SPEC §7.6 rule 10. [from] is the
     * parent the caller saw, so a retry still clears it.
     */
    suspend fun move(
        context: Context,
        id: String,
        parentId: String,
        placement: BookmarkMovePlacement = BookmarkMovePlacement.End,
        from: String? = null,
        expectedBmkUri: String? = null,
    ) {
        if (AccountStore.isDemo(context)) {
            val siblings = demoDestinationChildren(id, parentId)
            if (!DemoCatalog.bookmarks.move(id, parentId, placement.indexIn(siblings))) {
                throw SyncError.TargetMissing
            }
            return
        }
        AccountStore.withRenewingClient(context) { client, renew ->
            move(client, id, parentId, placement, from, renew, expectedBmkUri)
        }
    }

    /** [id]'s future siblings in the demo tree: [parentId]'s children without it. */
    private fun demoDestinationChildren(id: String, parentId: String): List<String> {
        fun find(nodes: List<BookmarkNode>, target: String): BookmarkNode? {
            for (node in nodes) {
                if (node.id == target) return node
                find(node.children, target)?.let { return it }
            }
            return null
        }
        return find(DemoCatalog.bookmarks.tree(), parentId)?.children.orEmpty()
            .map { it.id }
            .filter { it != id }
    }

    suspend fun move(
        client: SyncClient,
        id: String,
        parentId: String,
        placement: BookmarkMovePlacement = BookmarkMovePlacement.End,
        from: String? = null,
        renew: (suspend () -> SyncClient)? = null,
        expectedBmkUri: String? = null,
    ) {
        write(
            session = EditSession(client, renew),
            detail = "move bookmark '$id'",
            // A record repointed to another URL plans `Changed`, which throws
            // before the caller can drop the other source's copy.
            plan = { records, meta, _ ->
                ZenBookmarksWriter.planMove(records, meta, id, parentId, placement, from, expectedBmkUri)
            },
            onSaved = { Unit },
            onAlreadySaved = { Unit },
        )
    }

    suspend fun rename(context: Context, id: String, title: String) {
        if (AccountStore.isDemo(context)) {
            DemoCatalog.bookmarks.rename(id, title)
            return
        }
        AccountStore.withRenewingClient(context) { client, renew -> rename(client, id, title, renew) }
    }

    suspend fun rename(
        client: SyncClient,
        id: String,
        title: String,
        renew: (suspend () -> SyncClient)? = null,
    ) {
        write(
            session = EditSession(client, renew),
            detail = "rename bookmark '$id'",
            plan = { records, meta, _ -> ZenBookmarksWriter.planRename(records, meta, id, title) },
            onSaved = { Unit },
            onAlreadySaved = { Unit },
        )
    }

    suspend fun delete(
        context: Context,
        id: String,
        expectedBmkUri: String? = null,
    ): BookmarkDeleteResult {
        if (AccountStore.isDemo(context)) {
            DemoCatalog.bookmarks.delete(id)
            return BookmarkDeleteResult.DELETED
        }
        return AccountStore.withRenewingClient(context) { client, renew ->
            delete(client, id, expectedBmkUri, renew)
        }
    }

    /**
     * One conditional POST of the tombstone and its parent, then at most one
     * retry (SPEC §7.6 rules 6–7). [expectedBmkUri] pins the URL the caller
     * means to remove: a fresh record with another URL is not deleted and the
     * result is [BookmarkDeleteResult.CHANGED], never a reported removal.
     */
    suspend fun delete(
        client: SyncClient,
        id: String,
        expectedBmkUri: String? = null,
        renew: (suspend () -> SyncClient)? = null,
    ): BookmarkDeleteResult = withContext(Dispatchers.IO) {
        val session = EditSession(client, renew)
        var previous: BookmarkPostResult? = null
        var lastFailure: PostOutcome = PostOutcome.Applied
        for (attempt in 0 until 2) {
            val (read, meta) = session.request { active ->
                active.getCollectionWithMetadata(COLLECTION) to active.metaGlobalPayload()
            }
            val plan = ZenBookmarksWriter.planDelete(
                collection = cleartexts(session.current, read.records),
                metaGlobal = meta,
                id = id,
                expectedBmkUri = expectedBmkUri,
                previous = previous,
            )
            when (plan) {
                is BookmarkWritePlan.Post -> {
                    val outcome = session.request { active ->
                        active.postRecords(COLLECTION, plan.records, read.lastModified)
                    }
                    when (outcome) {
                        is PostOutcome.Applied -> return@withContext BookmarkDeleteResult.DELETED
                        is PostOutcome.PartialFailure -> {
                            // The rejected records drive the retry: only what the
                            // server did not store is planned again.
                            previous = previousOf(outcome)
                            lastFailure = outcome
                        }
                        is PostOutcome.PreconditionFailed -> {
                            // A 412 stored nothing: the next read plans from scratch.
                            previous = null
                            lastFailure = outcome
                        }
                    }
                }
                // The recovery rule found the parent already rewritten.
                BookmarkWritePlan.Saved -> return@withContext BookmarkDeleteResult.DELETED
                // The record holds another URL: nothing was removed.
                BookmarkWritePlan.Changed -> return@withContext BookmarkDeleteResult.CHANGED
                // Another client restored it after this client's tombstone.
                BookmarkWritePlan.Restored -> return@withContext BookmarkDeleteResult.RESTORED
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
        session: EditSession,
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
            val (read, meta) = session.request { active ->
                active.getCollectionWithMetadata(COLLECTION) to active.metaGlobalPayload()
            }
            val records = cleartexts(session.current, read.records)
            when (val planned = plan(records, meta, previous)) {
                is BookmarkWritePlan.Post -> {
                    val outcome = session.request { active ->
                        active.postRecords(COLLECTION, planned.records, read.lastModified)
                    }
                    when (outcome) {
                        is PostOutcome.Applied -> return@withContext onSaved()
                        is PostOutcome.PartialFailure -> {
                            previous = previousOf(outcome)
                            lastFailure = outcome
                        }
                        is PostOutcome.PreconditionFailed -> {
                            previous = null
                            lastFailure = outcome
                        }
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
                BookmarkWritePlan.Restored,
                -> throw SyncError.TargetMissing
            }
        }
        throw SyncError.Conflict("$detail: ${failureSummary(lastFailure)}")
    }

    /**
     * The normalized failure map of one partial POST (SPEC §7.6 rule 1): the
     * server's explicit reasons plus every requested id it did not list in
     * `success`, as `missing`. The planner's recovery rules read this, never
     * the literal response body.
     */
    private fun previousOf(outcome: PostOutcome.PartialFailure): BookmarkPostResult {
        val failed = linkedMapOf<String, String>()
        failed.putAll(outcome.failed)
        for (id in outcome.missingIds) failed.putIfAbsent(id, "missing")
        return BookmarkPostResult(
            success = outcome.success,
            failed = failed,
            requested = outcome.success + failed.keys,
        )
    }

    /**
     * Decrypted cleartexts of one planning read. A record with no payload, one
     * that does not decrypt, or one whose payload is not a JSON object aborts
     * the write — a planner may not build from a collection that was only
     * partly read (SPEC §7.6 rule 2). A payload that decrypts to `{}` is a
     * valid object: the decoder drops it as `missing-id` and the write
     * proceeds from the other records.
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

    /**
     * One semantic edit's client. A 401 renews the credentials and retries just
     * the rejected request, so the edit keeps its id, its `previous` partial
     * result and its POST retry budget (SPEC §7.6 rule 1). A renewed client
     * that is rejected again surfaces as-is; the edit is never restarted.
     */
    private class EditSession(
        private var client: SyncClient,
        private val renew: (suspend () -> SyncClient)?,
    ) {
        val current: SyncClient get() = client

        suspend fun <T> request(block: suspend (SyncClient) -> T): T =
            try {
                block(client)
            } catch (unauthorized: SyncError.Unauthorized) {
                client = renew?.invoke() ?: throw unauthorized
                block(client)
            }
    }

    // MARK: - Cache

    /**
     * Bumped whenever the cache is cleared (sign-out). A fetch that captured an
     * older generation must not write afterwards: its tree belongs to the
     * account that just left (SPEC §7.6 "Local snapshot cache" is per account).
     */
    private val cacheGeneration = java.util.concurrent.atomic.AtomicLong(0)

    /** Numbers reads so an older one cannot overwrite a newer read's cache. */
    private val readSequence = java.util.concurrent.atomic.AtomicLong(0)

    /** The [readSequence] value of the newest tree in the cache. */
    private val cachedReadId = java.util.concurrent.atomic.AtomicLong(0)

    /** The collection version (`X-Last-Modified`) of the newest tree in the cache, when known. Guarded by [cacheLock]. */
    private var cachedVersion: Double? = null

    /** Serializes cache clearing with cache publication. */
    private val cacheLock = Any()

    /**
     * True when a read that observed [version] supersedes the cached tree.
     *
     * The observed collection version decides first: a read that restarted its
     * pagination after a 412 keeps its original read id while holding a newer
     * state, so ordering by request-start alone would discard it. A genuinely
     * older snapshot that finishes late loses on its version. [readId] only
     * breaks ties — the same version, or a publisher that knows no version.
     */
    /**
     * The collection version a read observed, for cache ordering only. The
     * missing-timestamp sentinel `"0"` (an absent collection, HTTP 404) is no
     * version: ordering it as 0 would keep a tree whose bookmarks were all
     * deleted. Conditional writes keep sending the raw sentinel.
     */
    internal fun cacheVersion(lastModified: String?): Double? =
        lastModified?.toDoubleOrNull()?.takeIf { it > 0 }

    internal fun supersedesCache(
        version: Double?,
        readId: Long,
        cachedVersion: Double?,
        cachedReadId: Long,
    ): Boolean {
        if (version != null && cachedVersion != null) {
            if (version < cachedVersion) return false
            if (version > cachedVersion) return true
        }
        return readId > cachedReadId
    }

    /** The signed-in account the cached tree belongs to, or null when signed out. */
    private fun accountUid(context: Context): String? =
        runCatching { AccountStore.load(context)?.uid }.getOrNull()

    /** Drops the last fetched tree; the next account must never read it. */
    fun clearCache(context: Context) {
        synchronized(cacheLock) {
            cacheGeneration.incrementAndGet()
            runCatching { cacheFile(context).delete() }
            // The ordering state goes with the tree: the next account's
            // collection versions are its own, so a stale watermark must not
            // reject them.
            cachedReadId.set(0)
            cachedVersion = null
        }
    }

    private fun cacheFile(context: Context) = File(context.filesDir, CACHE_FILE)

    /**
     * Publishes [tree] only while [generation] is still current, and only
     * inside the lock a sign-out clears the cache under. A fetch that resumes
     * after sign-out therefore leaves no file for the next account.
     *
     * [readId] and [version] order overlapping reads: a read that observed an
     * older collection version holds older data and is dropped, while a read
     * that restarted after a 412 publishes its newer state even though it kept
     * its original read id (see [supersedesCache]). The watermark advances only
     * after the file replacement succeeded, so a failed write cannot make a
     * later read look superseded.
     */
    private fun cache(
        context: Context,
        tree: List<BookmarkNode>,
        generation: Long,
        account: String?,
        readId: Long,
        version: Double?,
    ) {
        synchronized(cacheLock) {
            if (generation != cacheGeneration.get()) return
            if (!supersedesCache(version, readId, cachedVersion, cachedReadId.get())) return
            val written = runCatching {
                val directory = context.filesDir
                directory.mkdirs()
                // A temp file per write: two overlapping refreshes must never share
                // one inode, or the older one keeps writing into the published file.
                val temp = File.createTempFile("bookmarks-sync-cache", ".tmp", directory)
                try {
                    temp.writeText(ZenBookmarksCache.encode(tree, account))
                    temp.moveOver(cacheFile(context))
                } finally {
                    temp.delete()
                }
            }.getOrDefault(false)
            if (!written) return
            cachedReadId.set(readId)
            cachedVersion = version
        }
    }
}
