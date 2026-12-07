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
                dateAdded = (cleartext.opt("dateAdded") as? Number)?.toLong(),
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

        fun node(record: ZenBookmarkRecord, extras: List<ZenBookmarkRecord> = emptyList()): BookmarkNode? {
            if (!visited.add(record.id)) return null
            val childRecords = if (record.kind == BookmarkNodeKind.FOLDER) {
                ordered(record) + extras
            } else {
                emptyList()
            }
            return BookmarkNode(
                id = record.id,
                kind = record.kind,
                title = ZEN_BOOKMARK_ROOT_TITLES[record.id] ?: record.title,
                url = record.url,
                children = childRecords.mapNotNull { node(it) },
                isRoot = record.isRoot,
            )
        }

        val top = mutableListOf<BookmarkNode>()
        for (rootId in ZEN_BOOKMARK_VISIBLE_ROOT_IDS) {
            val root = byId[rootId] ?: continue
            if (root.kind != BookmarkNodeKind.FOLDER) continue
            // Orphans land after `unfiled`'s own children, not sorted in.
            val extras = if (rootId == ZEN_BOOKMARKS_UNFILED) orphans else emptyList()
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
            val children = orphans.mapNotNull { node(it) }
            if (children.isNotEmpty()) {
                top += BookmarkNode(
                    id = ZEN_BOOKMARKS_UNFILED,
                    kind = BookmarkNodeKind.FOLDER,
                    title = ZEN_BOOKMARK_ROOT_TITLES.getValue(ZEN_BOOKMARKS_UNFILED),
                    children = children,
                    isRoot = true,
                )
            }
        }
        return top
    }
}

/** Local snapshot of the last fetched tree (`filesDir/bookmarks-sync-cache.json`). */
object ZenBookmarksCache {
    private const val VERSION = 1

    fun encode(nodes: List<BookmarkNode>): String =
        JSONObject()
            .put("version", VERSION)
            .put("nodes", encodeNodes(nodes))
            .toString()

    /** The cached tree, or null when the cache is absent or unreadable. */
    fun decode(text: String): List<BookmarkNode>? = runCatching {
        val root = JSONObject(text)
        if (root.optInt("version", -1) != VERSION) return null
        val array = root.optJSONArray("nodes") ?: return null
        decodeNodes(array)
    }.getOrNull()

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
            )
        }
        return nodes
    }
}

/**
 * The per-record body of this client's immediately previous POST for the same
 * action (SPEC §7.6 `input.previous`): what the server stored, and what it
 * rejected. Recovery rules 4 and 7 are decided from it.
 */
data class BookmarkPostResult(
    val success: Set<String>,
    val failed: Map<String, String>,
)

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
    ): BookmarkWritePlan {
        if (!isWritable(metaGlobal)) return BookmarkWritePlan.ReadOnly
        val kept = ZenBookmarksDecoder.kept(collection)

        // Add recovery (rule 4): the bookmark was stored, the folder was not.
        if (previous != null && id in previous.success && ZEN_BOOKMARKS_MOBILE in previous.failed) {
            val own = kept.firstOrNull { it.id == id }
            val mobile = kept.firstOrNull {
                it.id == ZEN_BOOKMARKS_MOBILE && it.kind == BookmarkNodeKind.FOLDER
            }
            when {
                // Never stored: plan the normal two-record POST below.
                own == null -> Unit
                // Only the folder is missing: the bookmark itself is not re-sent.
                mobile != null && own.parentId == ZEN_BOOKMARKS_MOBILE && id !in mobile.children ->
                    return BookmarkWritePlan.Post(listOf(mobileWithChild(mobile, id)))
                // Already listed there, or moved elsewhere: that is the reader's state.
                else -> return BookmarkWritePlan.Saved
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
            JSONObject()
                .put("id", ZEN_BOOKMARKS_MOBILE)
                .put("type", "folder")
                .put("parentid", ZEN_BOOKMARKS_PLACES)
                .put("parentName", "")
                .put("title", ZEN_BOOKMARKS_MOBILE)
                .put("children", stringArray(listOf(id)))
                .put("dateAdded", now)
        }
        return BookmarkWritePlan.Post(listOf(bookmark, mobileRecord))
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
        val record = kept.firstOrNull { it.id == id }
        if (record == null) {
            // Absent or tombstoned. Only this client's own stored tombstone
            // makes that a recovery rather than someone else's removal.
            if (previous != null && id in previous.success) {
                return planDeleteRecovery(kept, id, previous)
            }
            return BookmarkWritePlan.NotFound
        }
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
        if (parent != null) {
            records += JSONObject(parent.cleartext.toString())
                .put("children", stringArray(parent.children.filter { it != id }))
        }
        return BookmarkWritePlan.Post(records)
    }

    /**
     * Delete recovery (SPEC §7.6 rule 7): the tombstone is stored, so only the
     * parent folders the previous POST rejected are rewritten — and only those
     * that still list the id.
     */
    private fun planDeleteRecovery(
        kept: List<ZenBookmarkRecord>,
        id: String,
        previous: BookmarkPostResult,
    ): BookmarkWritePlan {
        val failedIds = previous.failed.keys - id
        val records = kept
            .filter { it.kind == BookmarkNodeKind.FOLDER && it.id in failedIds && id in it.children }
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
