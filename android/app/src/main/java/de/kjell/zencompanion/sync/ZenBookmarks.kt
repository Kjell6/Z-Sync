package de.kjell.zencompanion.sync

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/** What one synced `bookmarks` record is (SPEC §7.6). */
enum class BookmarkNodeKind(val storageValue: String) {
    FOLDER("folder"),
    BOOKMARK("bookmark"),
    SEPARATOR("separator"),
    ;

    companion object {
        fun fromStorage(value: String?): BookmarkNodeKind? =
            entries.firstOrNull { it.storageValue == value }
    }
}

/**
 * One node of the visible Zen bookmark tree. Pure data: the platform maps it
 * to rows in the bookmarks list.
 */
data class BookmarkNode(
    val id: String,
    val kind: BookmarkNodeKind,
    val title: String,
    /** The address of a bookmark; null for folders and separators. */
    val url: String? = null,
    val children: List<BookmarkNode> = emptyList(),
    /** One of the four visible roots; the UI never renames, moves or deletes one. */
    val isRoot: Boolean = false,
    /**
     * The tree appends this record under `unfiled` as an orphan (SPEC §7.6
     * tree rule 2) rather than placing it by a child edge. It has no writable
     * edge of its own, so a drop that names it as a sibling is refused.
     */
    val isAppended: Boolean = false,
    /**
     * This folder exists only in the tree, not in the collection: the
     * synthetic `unfiled` root of SPEC §7.6 tree rule 3. No write can name it
     * as its destination, so the pickers never offer it.
     */
    val isSynthetic: Boolean = false,
)

// Root ids, display titles and positions are contract, not data (SPEC §7.6).
internal const val ZEN_BOOKMARKS_PLACES = "places"
internal const val ZEN_BOOKMARKS_MOBILE = "mobile"
internal const val ZEN_BOOKMARKS_UNFILED = "unfiled"

/** Visible roots in display order, with their fixed titles (server titles are ignored). */
internal val ZEN_BOOKMARK_ROOT_TITLES: Map<String, String> = linkedMapOf(
    "toolbar" to "Bookmarks Toolbar",
    "menu" to "Bookmarks Menu",
    ZEN_BOOKMARKS_MOBILE to "Mobile Bookmarks",
    ZEN_BOOKMARKS_UNFILED to "Other Bookmarks",
)

internal val ZEN_BOOKMARK_VISIBLE_ROOT_IDS: List<String> = ZEN_BOOKMARK_ROOT_TITLES.keys.toList()

internal val ZEN_BOOKMARK_ROOT_IDS: Set<String> = ZEN_BOOKMARK_ROOT_TITLES.keys + ZEN_BOOKMARKS_PLACES

/** The kept form of one decrypted bookmark record; [cleartext] is re-uploaded as-is. */
data class ZenBookmarkRecord(
    val id: String,
    val parentId: String?,
    val kind: BookmarkNodeKind,
    val title: String,
    val url: String?,
    val children: List<String>,
    val dateAdded: Long?,
    /** The decrypted record exactly as read, so every unknown field survives a rewrite. */
    val cleartext: JSONObject,
) {
    val isRoot: Boolean get() = id in ZEN_BOOKMARK_ROOT_IDS
}

/** Why a record was dropped, in the order the checks run (SPEC §7.6). */
enum class BookmarkDropReason {
    TOMBSTONE,
    MISSING_ID,
    MISSING_PARENT_ID,
    MISSING_BMK_URI,
    UNSUPPORTED_TYPE,
}

sealed interface ZenBookmarkDecode {
    data class Kept(val record: ZenBookmarkRecord) : ZenBookmarkDecode

    data class Dropped(val reason: BookmarkDropReason) : ZenBookmarkDecode
}

/**
 * Decodes one decrypted `bookmarks` cleartext (SPEC §7.6). Hostile or
 * unknown input is dropped, never guessed at.
 */
object ZenBookmarksDecoder {
    fun decode(cleartext: JSONObject): ZenBookmarkDecode {
        if ((cleartext.opt("deleted") as? Boolean) == true) {
            return ZenBookmarkDecode.Dropped(BookmarkDropReason.TOMBSTONE)
        }
        val id = (cleartext.opt("id") as? String)?.takeIf { it.isNotEmpty() }
            ?: return ZenBookmarkDecode.Dropped(BookmarkDropReason.MISSING_ID)

        val rawParent = cleartext.opt("parentid")
        val parentId: String? = when {
            rawParent is String && rawParent.isNotEmpty() -> rawParent
            // The root `places` is the only record without a parent.
            id == ZEN_BOOKMARKS_PLACES -> null
            else -> return ZenBookmarkDecode.Dropped(BookmarkDropReason.MISSING_PARENT_ID)
        }

        val kind: BookmarkNodeKind
        val url: String?
        val children: List<String>
        when (val type = cleartext.opt("type") as? String) {
            "bookmark" -> {
                kind = BookmarkNodeKind.BOOKMARK
                url = (cleartext.opt("bmkUri") as? String)?.takeIf { it.isNotEmpty() }
                    ?: return ZenBookmarkDecode.Dropped(BookmarkDropReason.MISSING_BMK_URI)
                children = emptyList()
            }
            "folder" -> {
                kind = BookmarkNodeKind.FOLDER
                url = null
                children = stringEntries(cleartext.optJSONArray("children"))
            }
            "separator" -> {
                kind = BookmarkNodeKind.SEPARATOR
                url = null
                children = emptyList()
            }
            else -> {
                // `query`, `livemark`, `microsummary`, a missing type or anything
                // newer is never guessed at.
                return ZenBookmarkDecode.Dropped(BookmarkDropReason.UNSUPPORTED_TYPE)
            }
        }
        return ZenBookmarkDecode.Kept(
            ZenBookmarkRecord(
                id = id,
                parentId = parentId,
                kind = kind,
                title = (cleartext.opt("title") as? String) ?: "",
                url = url,
                children = children,
                dateAdded = decodedDateAdded(cleartext.opt("dateAdded")),
                cleartext = cleartext,
            ),
        )
    }

    /** Kept records of one collection read, dropping tombstones and unknown kinds. */
    fun kept(records: List<JSONObject>): List<ZenBookmarkRecord> =
        records.mapNotNull { (decode(it) as? ZenBookmarkDecode.Kept)?.record }
}

/**
 * Builds the visible tree from kept records (SPEC §7.6): children array order
 * first, then unlisted children by `dateAdded`/`id`, orphans appended to
 * `unfiled`, one visit per id so folder cycles terminate, and empty roots hidden.
 */
object ZenBookmarksTree {
    fun build(records: List<JSONObject>): List<BookmarkNode> =
        buildFrom(ZenBookmarksDecoder.kept(records))

    fun buildFrom(records: List<ZenBookmarkRecord>): List<BookmarkNode> {
        val byId = linkedMapOf<String, ZenBookmarkRecord>()
        for (record in records) byId.putIfAbsent(record.id, record)

        // One index by parentid, so each folder looks at its own children
        // instead of scanning the whole collection (SPEC §7.6 tree rule 1).
        val byParent = HashMap<String, MutableList<ZenBookmarkRecord>>()
        for (record in byId.values) {
            val parentId = record.parentId ?: continue
            byParent.getOrPut(parentId) { mutableListOf() } += record
        }

        fun ordered(folder: ZenBookmarkRecord): List<ZenBookmarkRecord> {
            // A reserved id is a root, never a child, on listed and unlisted
            // edges alike (SPEC §7.6 "Reserved ids").
            val listed = folder.children
                .mapNotNull { byId[it]?.takeIf { child -> child.id !in ZEN_BOOKMARK_ROOT_IDS } }
                .filter { it.id != folder.id }
            val listedIds = folder.children.toHashSet()
            val unlisted = byParent[folder.id].orEmpty()
                .filter { it.id !in listedIds && it.id !in ZEN_BOOKMARK_ROOT_IDS }
                .sortedWith(compareBy({ it.dateAdded ?: 0L }, { it.id }))
            return listed + unlisted
        }

        // A record whose parent is not a kept folder is an orphan. Roots are
        // contract, never orphans, even when `places` is missing.
        val orphans = byId.values
            .filter { it.id !in ZEN_BOOKMARK_ROOT_IDS }
            .filter { record ->
                val parentId = record.parentId ?: return@filter false
                byId[parentId]?.kind != BookmarkNodeKind.FOLDER
            }
            .sortedWith(compareBy({ it.dateAdded ?: 0L }, { it.id }))

        val visited = mutableSetOf<String>()
        // An orphan that `unfiled.children` lists is placed by that child edge
        // (rule 1), so it is not "appended": it owns a writable edge and a
        // drop may anchor on it. Only the rest are extras.
        val listedByUnfiled = byId[ZEN_BOOKMARKS_UNFILED]?.children?.toSet().orEmpty()
        val appendedOrphans = orphans.filter { it.id !in listedByUnfiled }

        fun node(record: ZenBookmarkRecord, extras: List<ZenBookmarkRecord> = emptyList()): BookmarkNode? {
            if (!visited.add(record.id)) return null
            val childRecords = if (record.kind == BookmarkNodeKind.FOLDER) {
                ordered(record) + extras
            } else {
                emptyList()
            }
            // An appended orphan has no child edge of its own: the page marks
            // it so a drop cannot name it as a sibling (rule 10).
            val appendedIds = extras.map { it.id }.toSet()
            return BookmarkNode(
                id = record.id,
                kind = record.kind,
                title = ZEN_BOOKMARK_ROOT_TITLES[record.id] ?: record.title,
                url = record.url,
                children = childRecords.mapNotNull { node(it) }
                    .map { if (it.id in appendedIds) it.copy(isAppended = true) else it },
                isRoot = record.isRoot,
            )
        }

        val top = mutableListOf<BookmarkNode>()
        for (rootId in ZEN_BOOKMARK_VISIBLE_ROOT_IDS) {
            val root = byId[rootId] ?: continue
            if (root.kind != BookmarkNodeKind.FOLDER) continue
            // Orphans land after `unfiled`'s own children, not sorted in.
            val extras = if (rootId == ZEN_BOOKMARKS_UNFILED) appendedOrphans else emptyList()
            val before = visited.toSet()
            val rebuilt = node(root, extras)
            if (rebuilt == null || rebuilt.children.isEmpty()) {
                // A root with no children is hidden; undo everything it visited.
                visited.retainAll(before)
                continue
            }
            top += rebuilt
        }
        // No kept `unfiled` folder but the collection has orphans: show them
        // under a display-only root, never written back (SPEC §7.6 tree rule 3).
        if (orphans.isNotEmpty() && byId[ZEN_BOOKMARKS_UNFILED]?.kind != BookmarkNodeKind.FOLDER) {
            val children = orphans.mapNotNull { node(it)?.copy(isAppended = true) }
            if (children.isNotEmpty()) {
                top += BookmarkNode(
                    id = ZEN_BOOKMARKS_UNFILED,
                    kind = BookmarkNodeKind.FOLDER,
                    title = ZEN_BOOKMARK_ROOT_TITLES.getValue(ZEN_BOOKMARKS_UNFILED),
                    children = children,
                    isRoot = true,
                    isSynthetic = true,
                )
            }
        }
        return top
    }
}

/**
 * Local snapshot of the last fetched tree (`filesDir/bookmarks-sync-cache.json`).
 * The file is bound to the account that fetched it: a tree whose `account`
 * differs from the current session's is never read (a sign-out may have
 * cleared the cache while a fetch was still in flight).
 */
object ZenBookmarksCache {
    /**
     * Bumped when the cached tree's shape changes. Version 3 added the
     * `appended` marker; version 4 added `synthetic`: the display-only
     * `unfiled` root of SPEC §7.6 tree rule 3 is never a write destination,
     * and a version-3 tree cannot say which `unfiled` folder it is. An older
     * cache is migrated on read ([migrate]), never discarded: SPEC §8 allows a
     * cache shape change "provided each platform still migrates its own old
     * caches", and discarding would empty the bookmarks list of an upgrade
     * until a fetch succeeds.
     */
    private const val VERSION = 4

    /** The version that added `appended`: older snapshots cannot tell an appended orphan from a listed child of `unfiled`. */
    private const val APPENDED_VERSION = 3

    /** The oldest cache shape this build can migrate. */
    private const val OLDEST_VERSION = 2

    fun encode(nodes: List<BookmarkNode>, account: String?): String =
        JSONObject()
            .put("version", VERSION)
            .put("account", account ?: JSONObject.NULL)
            .put("nodes", encodeNodes(nodes))
            .toString()

    /** The cached tree for [account], or null when the cache is absent, unreadable or another account's. */
    fun decode(text: String, account: String?): List<BookmarkNode>? = runCatching {
        val root = JSONObject(text)
        val version = root.optInt("version", -1)
        if (version < OLDEST_VERSION || version > VERSION) return null
        val cachedAccount = if (root.isNull("account")) null else root.optString("account")
        if (cachedAccount != account) return null
        val array = root.optJSONArray("nodes") ?: return null
        val nodes = decodeNodes(array)
        if (version == VERSION) nodes else migrate(nodes, version)
    }.getOrNull()

    /**
     * Converts a cache an older build wrote. A migrated snapshot cannot say
     * which `unfiled` children are appended orphans, and it cannot say whether
     * its `unfiled` root exists in the collection at all, so it must not offer
     * a write the planner would refuse:
     *
     * - a shape without `appended` marks every child of the `unfiled` root
     *   appended, so a drop that names one as its sibling is refused;
     * - a shape without `synthetic` marks the `unfiled` root synthetic when all
     *   of its children are appended, so it is never offered as a destination
     *   (after the step above that holds for every migrated root).
     *
     * The first successful fetch restores the exact markers.
     */
    private fun migrate(nodes: List<BookmarkNode>, fromVersion: Int): List<BookmarkNode> {
        var migrated = nodes
        if (fromVersion < APPENDED_VERSION) {
            migrated = migrated.map { node ->
                if (node.id == ZEN_BOOKMARKS_UNFILED) {
                    node.copy(children = node.children.map { it.copy(isAppended = true) })
                } else {
                    node
                }
            }
        }
        return migrated.map { node ->
            if (node.id == ZEN_BOOKMARKS_UNFILED &&
                node.children.isNotEmpty() &&
                node.children.all { it.isAppended }
            ) {
                node.copy(isSynthetic = true)
            } else {
                node
            }
        }
    }

    private fun encodeNodes(nodes: List<BookmarkNode>): JSONArray =
        JSONArray().apply {
            for (node in nodes) {
                put(
                    JSONObject()
                        .put("id", node.id)
                        .put("kind", node.kind.storageValue)
                        .put("title", node.title)
                        .put("url", node.url ?: JSONObject.NULL)
                        .put("isRoot", node.isRoot)
                        .put("appended", node.isAppended)
                        .put("synthetic", node.isSynthetic)
                        .put("children", encodeNodes(node.children)),
                )
            }
        }

    private fun decodeNodes(array: JSONArray): List<BookmarkNode> {
        val nodes = mutableListOf<BookmarkNode>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            val id = obj.optString("id").takeIf { it.isNotEmpty() } ?: continue
            val kind = BookmarkNodeKind.fromStorage(obj.optString("kind")) ?: continue
            nodes += BookmarkNode(
                id = id,
                kind = kind,
                title = obj.optString("title"),
                url = obj.optString("url").takeIf { it.isNotEmpty() },
                children = obj.optJSONArray("children")?.let(::decodeNodes) ?: emptyList(),
                isRoot = obj.optBoolean("isRoot", false),
                isAppended = obj.optBoolean("appended", false),
                isSynthetic = obj.optBoolean("synthetic", false),
            )
        }
        return nodes
    }
}

/**
 * The per-record body of this client's immediately previous POST for the same
 * action (SPEC §7.6 `input.previous`): what the server stored, and what it
 * rejected. Recovery rules 4 and 7 are decided from it.
 *
 * The failure view is normalized (SPEC §7.6 rule 1): an id the server listed
 * in `failed` keeps that reason, and an id this client's POST carried but the
 * response did not list in `success` counts as failed with `missing`. A
 * literal response body (`{"success": [<bookmark>], "failed": {}}`) therefore
 * still reports `mobile` as failed.
 */
data class BookmarkPostResult(
    val success: Set<String>,
    val failed: Map<String, String>,
    /**
     * The ids that POST carried. When known, an id outside it never counts as
     * failed, so recovery cannot rewrite a folder the first POST did not
     * target. Null (fixtures without it) falls back to "not in success".
     */
    val requested: Set<String>? = null,
) {
    /** True when this client's POST carried [id] and did not store it. */
    fun isFailed(id: String): Boolean {
        if (requested != null && id !in requested) return false
        return id in failed || id !in success
    }
}

/**
 * Where a move lands among the destination's visible children: the first slot,
 * the end, or next to a sibling the page showed (rule 10). A sibling is a
 * recorded relation, not a position, so the move keeps the user's choice when
 * the fresh read's order differs; one that is no longer a displayed child of
 * the destination falls back to the end. [Start] is the first slot itself: a
 * drop under an open folder sends it instead of naming that folder's first
 * child, which may be another row in the fresh read.
 */
sealed interface BookmarkMovePlacement {
    data object Start : BookmarkMovePlacement

    data object End : BookmarkMovePlacement

    data class Before(val siblingId: String) : BookmarkMovePlacement

    data class After(val siblingId: String) : BookmarkMovePlacement

    /** The sibling this placement names, or null for the first slot and the end. */
    val anchorId: String?
        get() = when (this) {
            Start, End -> null
            is Before -> siblingId
            is After -> siblingId
        }

    /** The index this placement means among [siblings] (the moved id already out). */
    fun indexIn(siblings: List<String>): Int = when (this) {
        Start -> 0
        End -> siblings.size
        is Before -> siblings.indexOf(siblingId).takeIf { it >= 0 } ?: siblings.size
        is After -> siblings.indexOf(siblingId).let { if (it >= 0) it + 1 else siblings.size }
    }
}

/** The single POST a bookmark edit sends, or why nothing is sent (SPEC §7.6). */
sealed interface BookmarkWritePlan {
    data class Post(val records: List<JSONObject>) : BookmarkWritePlan

    /** The same `bmkUri` is already saved somewhere in the collection. */
    object AlreadySaved : BookmarkWritePlan

    /** A recovery rule found the edit already applied: send nothing, report success. */
    object Saved : BookmarkWritePlan

    /** `meta/global` does not carry a positive `engines.bookmarks.version == 2`. */
    object ReadOnly : BookmarkWritePlan

    /** No kept record under the id and no tombstone this client stored. */
    object NotFound : BookmarkWritePlan

    /** A reserved id or a folder: the target may not be edited (delete only). */
    object InvalidTarget : BookmarkWritePlan

    /** The fresh record's `bmkUri` differs from the caller's expected URL. */
    object Changed : BookmarkWritePlan

    /**
     * Delete recovery found a live record under the id again: another client
     * restored a bookmark this one already tombstoned. Nothing is sent and
     * nothing is removed (SPEC §7.6 rule 7.1).
     */
    object Restored : BookmarkWritePlan

    /** A kept record that is not a folder occupies the `mobile` id. */
    object MobileOccupied : BookmarkWritePlan
}

/**
 * Plans the semantic bookmark edits against one conflict-safe collection read
 * (SPEC §7.6). Pure: ids and the clock are injectable so fixtures stay exact.
 */
object ZenBookmarksWriter {
    private const val BASE64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private const val BOOKMARKS_ENGINE_VERSION = 2.0
    private const val STORAGE_VERSION = 5.0

    /** 12 characters from the base64url alphabet. */
    fun newBookmarkId(): String {
        val random = SecureRandom()
        val id = StringBuilder(12)
        repeat(12) { id.append(BASE64URL[random.nextInt(BASE64URL.length)]) }
        return id.toString()
    }

    /**
     * The bookmark write gate (SPEC §7.6): a positive `engines.bookmarks.version`
     * of `2` inside a `storageVersion: 5` meta/global. Anything else — absent,
     * unparseable, a missing engine, another version — is read-only.
     */
    fun isWritable(metaGlobal: String?): Boolean {
        val payload = metaGlobal ?: return false
        val meta = runCatching { JSONObject(payload) }.getOrNull() ?: return false
        fun number(raw: Any?): Double? = when (raw) {
            is Boolean -> null
            is Number -> raw.toDouble()
            else -> null
        }
        if (meta.has("storageVersion") && number(meta.opt("storageVersion")) != STORAGE_VERSION) return false
        val engines = meta.opt("engines") as? JSONObject ?: return false
        val bookmarks = engines.opt("bookmarks") as? JSONObject ?: return false
        return number(bookmarks.opt("version")) == BOOKMARKS_ENGINE_VERSION
    }

    /**
     * The new bookmark and the rewritten `mobile` folder, in that order. A
     * recovery retry after a partial 200 completes only what the first POST
     * missed (SPEC §7.6 rule 4), before the duplicate no-op is considered.
     */
    fun planAdd(
        collection: List<JSONObject>,
        metaGlobal: String?,
        bmkUri: String,
        title: String,
        id: String = newBookmarkId(),
        now: Long = System.currentTimeMillis(),
        previous: BookmarkPostResult? = null,
        parentId: String? = null,
    ): BookmarkWritePlan {
        if (!isWritable(metaGlobal)) return BookmarkWritePlan.ReadOnly
        val kept = ZenBookmarksDecoder.kept(collection)
        // Rule 9: a named folder other than `mobile`.
        if (!parentId.isNullOrEmpty() && parentId != ZEN_BOOKMARKS_MOBILE) {
            return planAddToFolder(kept, parentId, bmkUri, title, id, now, previous)
        }

        // Add recovery (rule 4): this client stored the bookmark but the
        // folder was not stored. Complete only what the first POST missed,
        // before the duplicate no-op is considered.
        if (previous != null && id in previous.success && previous.isFailed(ZEN_BOOKMARKS_MOBILE)) {
            val own = kept.firstOrNull { it.id == id }
            when {
                // Never stored: plan the normal two-record POST below.
                own == null -> Unit
                // Moved elsewhere or already listed: that is the reader's state.
                own.parentId != ZEN_BOOKMARKS_MOBILE -> return BookmarkWritePlan.Saved
                else -> {
                    val mobile = kept.firstOrNull {
                        it.id == ZEN_BOOKMARKS_MOBILE && it.kind == BookmarkNodeKind.FOLDER
                    }
                    if (mobile != null) {
                        return if (id in mobile.children) {
                            BookmarkWritePlan.Saved
                        } else {
                            BookmarkWritePlan.Post(listOf(mobileWithChild(mobile, id)))
                        }
                    }
                    // The folder itself is absent or tombstoned: recreate it,
                    // listing the accepted bookmark. Leaving the bookmark
                    // parented to a missing `mobile` makes it an orphan.
                    if (isMobileOccupied(collection)) return BookmarkWritePlan.MobileOccupied
                    return BookmarkWritePlan.Post(listOf(newMobileRecord(id, now)))
                }
            }
        }

        val duplicate = kept.firstOrNull { it.kind == BookmarkNodeKind.BOOKMARK && it.url == bmkUri }
        if (duplicate != null && duplicate.id != id) return BookmarkWritePlan.AlreadySaved

        // The record under `mobile` decides: a kept folder is reused, an absent
        // record or a tombstone is created, anything else is refused (rule 3).
        val mobile = kept.firstOrNull {
            it.id == ZEN_BOOKMARKS_MOBILE && it.kind == BookmarkNodeKind.FOLDER
        }
        if (mobile == null && isMobileOccupied(collection)) return BookmarkWritePlan.MobileOccupied

        val bookmark = JSONObject()
            .put("id", id)
            .put("type", "bookmark")
            .put("parentid", ZEN_BOOKMARKS_MOBILE)
            .put("parentName", ZEN_BOOKMARKS_MOBILE)
            .put("title", title)
            .put("bmkUri", bmkUri)
            .put("dateAdded", now)
            .put("tags", JSONArray())

        val mobileRecord = if (mobile != null) {
            // Every other field, including unknown ones, stays exactly as read;
            // the new id is unioned in so an idempotent retry never duplicates it.
            mobileWithChild(mobile, id)
        } else {
            newMobileRecord(id, now)
        }
        return BookmarkWritePlan.Post(listOf(bookmark, mobileRecord))
    }

    /**
     * Rule 9: an add into a kept folder other than `mobile`. Recovery follows
     * rule 4 with that folder, but only `mobile` is ever created.
     */
    private fun planAddToFolder(
        kept: List<ZenBookmarkRecord>,
        folderId: String,
        bmkUri: String,
        title: String,
        id: String,
        now: Long,
        previous: BookmarkPostResult?,
    ): BookmarkWritePlan {
        val byId = keptById(kept)
        val own = byId[id]
        if (previous != null && id in previous.success && previous.isFailed(folderId) && own != null) {
            if (own.kind != BookmarkNodeKind.BOOKMARK || own.parentId != folderId) return BookmarkWritePlan.Saved
            val folder = byId[folderId] ?: return BookmarkWritePlan.NotFound
            if (folder.kind != BookmarkNodeKind.FOLDER) return BookmarkWritePlan.InvalidTarget
            if (id in folder.children) return BookmarkWritePlan.Saved
            return BookmarkWritePlan.Post(listOf(mobileWithChild(folder, id)))
        }

        if (folderId == ZEN_BOOKMARKS_PLACES) return BookmarkWritePlan.InvalidTarget
        val folder = byId[folderId] ?: return BookmarkWritePlan.NotFound
        if (folder.kind != BookmarkNodeKind.FOLDER) return BookmarkWritePlan.InvalidTarget

        if (kept.any { it.kind == BookmarkNodeKind.BOOKMARK && it.url == bmkUri }) {
            return BookmarkWritePlan.AlreadySaved
        }

        val bookmark = JSONObject()
            .put("id", id)
            .put("type", "bookmark")
            .put("parentid", folderId)
            .put("parentName", parentName(folder))
            .put("title", title)
            .put("bmkUri", bmkUri)
            .put("dateAdded", now)
            .put("tags", JSONArray())
        return BookmarkWritePlan.Post(listOf(bookmark, mobileWithChild(folder, id)))
    }

    /**
     * Rule 10: moves a kept bookmark, separator or folder into a kept folder
     * at [placement] (the end by default). [placement] names the sibling
     * relation the user chose, resolved against the destination's **visible**
     * children — the ids its `children` lists, then the kept children that
     * only name it through `parentid` — so a reorder of a folder whose stored
     * `children` is partial, or whose order changed on the server before this
     * write, still keeps the relation the page showed; a sibling that is no
     * longer a visible child of the destination falls back to the end. An
     * anchor the tree only appends under `unfiled` as an orphan is refused
     * instead: placing next to it would rewrite a record the move does not
     * own. [from] is the parent the caller saw when it planned the move, so a
     * retry still clears it. A move that changes nothing is
     * [BookmarkWritePlan.Saved].
     */
    fun planMove(
        collection: List<JSONObject>,
        metaGlobal: String?,
        id: String,
        parentId: String,
        placement: BookmarkMovePlacement = BookmarkMovePlacement.End,
        from: String? = null,
        expectedBmkUri: String? = null,
    ): BookmarkWritePlan {
        if (!isWritable(metaGlobal)) return BookmarkWritePlan.ReadOnly
        if (id in ZEN_BOOKMARK_ROOT_IDS) return BookmarkWritePlan.InvalidTarget
        if (parentId == ZEN_BOOKMARKS_PLACES || parentId == id) return BookmarkWritePlan.InvalidTarget
        val byId = keptById(ZenBookmarksDecoder.kept(collection))
        val target = byId[id] ?: return BookmarkWritePlan.NotFound
        // The URL the caller matched the record by: a record another client
        // repointed meanwhile is not the page the caller means to place.
        if (expectedBmkUri != null && target.url != expectedBmkUri) return BookmarkWritePlan.Changed
        val destination = byId[parentId] ?: return BookmarkWritePlan.NotFound
        if (destination.kind != BookmarkNodeKind.FOLDER) return BookmarkWritePlan.InvalidTarget
        if (target.kind == BookmarkNodeKind.FOLDER &&
            parentId in descendantIds(id, byId, childIndex(byId))
        ) {
            return BookmarkWritePlan.InvalidTarget
        }
        val anchor = placement.anchorId
        if (anchor != null &&
            anchor !in visibleChildIds(destination, byId) &&
            appendedUnder(anchor, parentId, byId)
        ) {
            return BookmarkWritePlan.InvalidTarget
        }

        val writes = mutableListOf<JSONObject>()
        // A folder that lists itself gets its own `children` cleaned in the
        // same record as its parent change: two records under one id would
        // overwrite one another by id on the server (rule 10).
        val selfListed = target.kind == BookmarkNodeKind.FOLDER && id in target.children
        if (target.parentId != parentId || selfListed) {
            val record = JSONObject(target.cleartext.toString())
            if (target.parentId != parentId) {
                record.put("parentid", parentId).put("parentName", parentName(destination))
            }
            if (selfListed) {
                record.put("children", stringArray(target.children.filter { it != id }))
            }
            writes += record
        }

        val sources = sourceIds(id, target, from, parentId, byId)
        for (sourceId in sources) {
            if (sourceId == id) continue // merged into the target's own record above
            val source = byId[sourceId] ?: continue
            if (source.kind != BookmarkNodeKind.FOLDER || id !in source.children) continue
            writes += JSONObject(source.cleartext.toString())
                .put("children", stringArray(source.children.filter { it != id }))
        }

        val current = destination.children
        val children = movedChildren(id, destination, placement, byId)
        if (children != current) {
            writes += JSONObject(destination.cleartext.toString()).put("children", stringArray(children))
        }

        return if (writes.isEmpty()) BookmarkWritePlan.Saved else BookmarkWritePlan.Post(writes)
    }

    /**
     * The folders a move clears [id] from, in POST order: the target's current
     * parent, the caller's [from], then every other kept folder whose
     * `children` still lists the id, in ascending id order — each at most once
     * and never the destination. The extra folders are what a retry needs: the
     * first POST may have targeted a folder the caller's [from] never named (it
     * only saw the displayed parent), and the fresh read still lists the id
     * there, so the retry repairs that folder instead of reporting the move
     * done (SPEC §7.6 rule 10).
     */
    private fun sourceIds(
        id: String,
        target: ZenBookmarkRecord,
        from: String?,
        destinationId: String,
        byId: Map<String, ZenBookmarkRecord>,
    ): List<String> {
        val sources = mutableListOf<String>()
        for (candidate in listOfNotNull(target.parentId, from)) {
            if (candidate != destinationId && candidate !in sources) sources += candidate
        }
        val listing = byId.values
            .filter { it.kind == BookmarkNodeKind.FOLDER && id in it.children }
            .map { it.id }
            .sorted()
        for (candidate in listing) {
            if (candidate != destinationId && candidate !in sources) sources += candidate
        }
        return sources
    }

    /**
     * [destination]'s `children` with [id] at [placement] among its visible
     * children: the visible order is the kept ids the array lists, then the
     * kept children that only name the folder through `parentid` (by
     * `dateAdded` then id — the tree's own order). Writing that order is what
     * pins the position for the unlisted children too; a sibling that is not
     * among them (deleted or moved away since the page was drawn) falls back
     * to the end. Ids the array holds that are not visible (no kept record, or
     * a reserved root) keep their entry after the visible ones, so a move never
     * drops an edge it cannot place.
     */
    private fun movedChildren(
        id: String,
        destination: ZenBookmarkRecord,
        placement: BookmarkMovePlacement,
        byId: Map<String, ZenBookmarkRecord>,
    ): List<String> {
        val children = visibleChildIds(destination, byId).filter { it != id }.toMutableList()
        children.add(placement.indexIn(children), id)
        val placed = children.toSet()
        return children + destination.children.filter { it !in placed && it != id }
    }

    /**
     * One folder's children in the order the page shows them (SPEC §7.6 tree
     * rule 1): the kept ids its `children` lists, then the kept records whose
     * `parentId` names it, each id once. Reserved ids are never child edges.
     */
    private fun visibleChildIds(
        folder: ZenBookmarkRecord,
        byId: Map<String, ZenBookmarkRecord>,
    ): List<String> {
        val ids = mutableListOf<String>()
        val listed = mutableSetOf<String>()
        for (childId in folder.children) {
            if (childId in ZEN_BOOKMARK_ROOT_IDS) continue
            if (childId !in byId) continue
            if (listed.add(childId)) ids += childId
        }
        val unlisted = byId.values
            .filter { it.parentId == folder.id && it.id !in ZEN_BOOKMARK_ROOT_IDS && it.id !in listed }
            .sortedWith(compareBy({ it.dateAdded ?: 0L }, { it.id }))
            .map { it.id }
        return ids + unlisted
    }

    /** The `parentName` a child of [folder] carries: a root's id, otherwise its title (rule 9). */
    private fun parentName(folder: ZenBookmarkRecord): String =
        if (folder.id in ZEN_BOOKMARK_ROOT_IDS) folder.id else folder.title

    /**
     * One list of each id's children by `parentid`, built once per move so the
     * descendant walk does not scan and sort the whole collection per folder
     * (SPEC §7.6 tree rule 1). Order does not matter here: the cycle check
     * only needs membership.
     */
    private fun childIndex(byId: Map<String, ZenBookmarkRecord>): Map<String, List<String>> {
        val index = HashMap<String, MutableList<String>>()
        for (record in byId.values) {
            val parentId = record.parentId ?: continue
            if (record.id in ZEN_BOOKMARK_ROOT_IDS) continue
            index.getOrPut(parentId) { mutableListOf() } += record.id
        }
        return index
    }

    /**
     * True when [id] only appears under [destinationId] because the tree
     * appends it there as an orphan (SPEC §7.6 tree rule 2): its `parentid`
     * names no kept folder, so it has no child edge of its own that a move
     * could place next to.
     */
    private fun appendedUnder(id: String, destinationId: String, byId: Map<String, ZenBookmarkRecord>): Boolean {
        if (destinationId != ZEN_BOOKMARKS_UNFILED) return false
        val record = byId[id] ?: return false
        val parentId = record.parentId ?: return false
        return byId[parentId]?.kind != BookmarkNodeKind.FOLDER
    }

    /**
     * Every id reachable from [id] through both kinds of child edge in the
     * fresh read, each visited once. A partial remote move can leave a folder's
     * `parentId` naming its parent while that parent's `children` omits it
     * (SPEC §7.6 tree rule 1 shows such a child anyway), and that edge alone
     * makes the folder a descendant, so the check traverses both.
     */
    private fun descendantIds(
        id: String,
        byId: Map<String, ZenBookmarkRecord>,
        children: Map<String, List<String>>,
    ): Set<String> {
        val result = mutableSetOf<String>()
        val pending = ArrayDeque(listOf(id))
        while (pending.isNotEmpty()) {
            val folder = byId[pending.removeLast()] ?: continue
            if (folder.kind != BookmarkNodeKind.FOLDER) continue
            val edges = folder.children.asSequence() + children[folder.id].orEmpty().asSequence()
            for (child in edges) {
                if (child in ZEN_BOOKMARK_ROOT_IDS) continue
                if (child !in byId) continue
                if (result.add(child)) pending.addLast(child)
            }
        }
        return result
    }

    /** The first kept record under each id. */
    private fun keptById(kept: List<ZenBookmarkRecord>): Map<String, ZenBookmarkRecord> {
        val byId = LinkedHashMap<String, ZenBookmarkRecord>()
        for (record in kept) byId.putIfAbsent(record.id, record)
        return byId
    }

    /** The same record with only `title` changed; folders and roots are refused. */
    fun planRename(
        collection: List<JSONObject>,
        metaGlobal: String?,
        id: String,
        title: String,
    ): BookmarkWritePlan {
        if (!isWritable(metaGlobal)) return BookmarkWritePlan.ReadOnly
        val record = ZenBookmarksDecoder.kept(collection)
            .firstOrNull { it.id == id && it.kind == BookmarkNodeKind.BOOKMARK }
            ?: return BookmarkWritePlan.NotFound
        return BookmarkWritePlan.Post(
            listOf(JSONObject(record.cleartext.toString()).put("title", title)),
        )
    }

    /**
     * The tombstone and then the rewritten parent folder (SPEC §7.6 rule 6).
     * Only a kept bookmark or separator whose id is not reserved may be
     * deleted; [expectedBmkUri] pins the URL the caller means to remove.
     */
    fun planDelete(
        collection: List<JSONObject>,
        metaGlobal: String?,
        id: String,
        expectedBmkUri: String? = null,
        previous: BookmarkPostResult? = null,
    ): BookmarkWritePlan {
        if (!isWritable(metaGlobal)) return BookmarkWritePlan.ReadOnly
        if (id in ZEN_BOOKMARK_ROOT_IDS) return BookmarkWritePlan.InvalidTarget
        val kept = ZenBookmarksDecoder.kept(collection)
        // Delete recovery (rule 7): this client's own tombstone was accepted by
        // the previous POST. It is never re-sent, whatever the fresh read now
        // shows — a live record under the id is another client's restore.
        if (previous != null && id in previous.success) {
            return planDeleteRecovery(kept, id, expectedBmkUri, previous)
        }
        val record = kept.firstOrNull { it.id == id } ?: return BookmarkWritePlan.NotFound
        if (record.kind != BookmarkNodeKind.BOOKMARK && record.kind != BookmarkNodeKind.SEPARATOR) {
            return BookmarkWritePlan.InvalidTarget
        }
        if (expectedBmkUri != null && record.url != expectedBmkUri) return BookmarkWritePlan.Changed

        val records = mutableListOf(
            JSONObject().put("id", id).put("deleted", true),
        )
        val parent = record.parentId?.let { parentId ->
            kept.firstOrNull { it.id == parentId && it.kind == BookmarkNodeKind.FOLDER }
        }
        // Rule 6: rewrite the parent only when its `children` actually lists
        // the id; otherwise the POST is the tombstone alone.
        if (parent != null && id in parent.children) {
            records += JSONObject(parent.cleartext.toString())
                .put("children", stringArray(parent.children.filter { it != id }))
        }
        return BookmarkWritePlan.Post(records)
    }

    /**
     * Delete recovery (SPEC §7.6 rule 7): the tombstone is stored. A live
     * record under the id is someone else's restore and is left alone; a
     * still-deleted target only needs the kept folders that still list it and
     * that the previous POST did not store, in ascending id order.
     */
    private fun planDeleteRecovery(
        kept: List<ZenBookmarkRecord>,
        id: String,
        expectedBmkUri: String?,
        previous: BookmarkPostResult,
    ): BookmarkWritePlan {
        // Rule 7.1: never delete a restored record again, and never rewrite
        // its parents: the record keeps its listed position.
        val restored = kept.firstOrNull { it.id == id }
        if (restored != null) {
            return if (expectedBmkUri != null && restored.url != expectedBmkUri) {
                BookmarkWritePlan.Changed
            } else {
                BookmarkWritePlan.Restored
            }
        }
        // Rule 7.2: the folders that still list the id and were not stored.
        val records = kept
            .filter { it.kind == BookmarkNodeKind.FOLDER && id in it.children && previous.isFailed(it.id) }
            .sortedBy { it.id }
            .map { folder ->
                JSONObject(folder.cleartext.toString())
                    .put("children", stringArray(folder.children.filter { it != id }))
            }
        return if (records.isEmpty()) BookmarkWritePlan.Saved else BookmarkWritePlan.Post(records)
    }

    /**
     * True when `mobile` exists but is not a folder — a kept bookmark or
     * separator, or a record dropped for another reason. A tombstone is absent.
     */
    private fun isMobileOccupied(collection: List<JSONObject>): Boolean = collection.any { raw ->
        if ((raw.opt("deleted") as? Boolean) == true) return@any false
        if ((raw.opt("id") as? String) != ZEN_BOOKMARKS_MOBILE) return@any false
        val kind = (ZenBookmarksDecoder.decode(raw) as? ZenBookmarkDecode.Kept)?.record?.kind
        kind != BookmarkNodeKind.FOLDER
    }

    /** [folder]'s cleartext with [id] appended to `children`, if it is not there. */
    private fun mobileWithChild(folder: ZenBookmarkRecord, id: String): JSONObject {
        val children = if (id in folder.children) folder.children else folder.children + id
        return JSONObject(folder.cleartext.toString()).put("children", stringArray(children))
    }

    /** A freshly created `mobile` folder listing [childId] (SPEC §7.6 rule 3). */
    private fun newMobileRecord(childId: String, dateAdded: Long): JSONObject = JSONObject()
        .put("id", ZEN_BOOKMARKS_MOBILE)
        .put("type", "folder")
        .put("parentid", ZEN_BOOKMARKS_PLACES)
        .put("parentName", "")
        .put("title", ZEN_BOOKMARKS_MOBILE)
        .put("children", stringArray(listOf(childId)))
        .put("dateAdded", dateAdded)
}

/**
 * `dateAdded` as milliseconds, or null for a value that is absent, not a
 * number, or outside the signed 64-bit range (SPEC §7.6 decoding rule 6).
 * Truncation is toward zero and never traps or saturates: an out-of-range
 * value reads as absent. The raw wire value stays in the record's cleartext
 * and is written back unchanged.
 */
internal fun decodedDateAdded(raw: Any?): Long? = when (raw) {
    is Int -> raw.toLong()
    is Long -> raw
    is Short -> raw.toLong()
    is Byte -> raw.toLong()
    // org.json parses decimal and exponent literals as Double.
    is Number -> {
        val value = raw.toDouble()
        if (!value.isFinite() || value < -LONG_LIMIT_AS_DOUBLE || value >= LONG_LIMIT_AS_DOUBLE) {
            null
        } else {
            value.toLong()
        }
    }
    else -> null
}

/** 2^63: the first double above the signed long range. */
private const val LONG_LIMIT_AS_DOUBLE = 9_223_372_036_854_775_808.0

/**
 * Two addresses are the same bookmark: exact, except a bare origin matches
 * with or without its trailing slash. SPEC §7.6 write rules still compare
 * `bmkUri` exactly.
 *
 * iOS: `BookmarkURL` in `Shared/Sync/ZenBookmarks.swift`.
 */
object BookmarkUrl {
    fun same(a: String?, b: String?): Boolean =
        a != null && b != null && (a == b || key(a) == key(b))

    /** The address with a bare origin's trailing slash dropped. */
    fun key(url: String): String {
        if (!url.endsWith("/")) return url
        val parts = runCatching { java.net.URI(url) }.getOrNull() ?: return url
        if (parts.host == null || parts.path != "/") return url
        if (parts.query != null || parts.fragment != null) return url
        return url.dropLast(1)
    }
}

/** String entries of a raw JSON list, in order; anything else is dropped (SPEC §7.5). */
private fun stringEntries(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    val values = mutableListOf<String>()
    for (index in 0 until array.length()) {
        (array.opt(index) as? String)?.let(values::add)
    }
    return values
}

private fun stringArray(values: List<String>): JSONArray =
    JSONArray().apply { values.forEach(::put) }
