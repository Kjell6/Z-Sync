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

        fun ordered(folder: ZenBookmarkRecord): List<ZenBookmarkRecord> {
            val listed = folder.children.mapNotNull { byId[it] }.filter { it.id != folder.id }
            val listedIds = folder.children.toHashSet()
            val unlisted = byId.values
                .filter { it.parentId == folder.id && it.id !in listedIds }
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

/** The single POST a bookmark edit sends, or why nothing is sent (SPEC §7.6). */
sealed interface BookmarkWritePlan {
    data class Post(val records: List<JSONObject>) : BookmarkWritePlan

    /** The same `bmkUri` is already saved somewhere in the collection. */
    object AlreadySaved : BookmarkWritePlan

    /** `meta/global` does not carry a positive `engines.bookmarks.version == 2`. */
    object ReadOnly : BookmarkWritePlan

    /** The target is gone, a folder, or a root: nothing may be edited. */
    object NotFound : BookmarkWritePlan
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
     * The new bookmark and the rewritten `mobile` folder, in that order. An
     * existing `bmkUri` anywhere means nothing is written; an existing record
     * with this same new id (a half-applied retry) is completed instead.
     */
    fun planAdd(
        collection: List<JSONObject>,
        metaGlobal: String?,
        bmkUri: String,
        title: String,
        id: String = newBookmarkId(),
        now: Long = System.currentTimeMillis(),
    ): BookmarkWritePlan {
        if (!isWritable(metaGlobal)) return BookmarkWritePlan.ReadOnly
        val kept = ZenBookmarksDecoder.kept(collection)
        val duplicate = kept.firstOrNull { it.kind == BookmarkNodeKind.BOOKMARK && it.url == bmkUri }
        if (duplicate != null && duplicate.id != id) return BookmarkWritePlan.AlreadySaved

        val bookmark = JSONObject()
            .put("id", id)
            .put("type", "bookmark")
            .put("parentid", ZEN_BOOKMARKS_MOBILE)
            .put("parentName", ZEN_BOOKMARKS_MOBILE)
            .put("title", title)
            .put("bmkUri", bmkUri)
            .put("dateAdded", now)
            .put("tags", JSONArray())

        val mobile = kept.firstOrNull { it.id == ZEN_BOOKMARKS_MOBILE && it.kind == BookmarkNodeKind.FOLDER }
        val mobileRecord = if (mobile != null) {
            // Every other field, including unknown ones, stays exactly as read;
            // the new id is unioned in so an idempotent retry never duplicates it.
            val children = if (id in mobile.children) mobile.children else mobile.children + id
            JSONObject(mobile.cleartext.toString())
                .put("children", stringArray(children))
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
     * The tombstone and then the rewritten parent folder. Only a kept bookmark
     * or separator may be deleted — never a folder or root.
     */
    fun planDelete(
        collection: List<JSONObject>,
        metaGlobal: String?,
        id: String,
    ): BookmarkWritePlan {
        if (!isWritable(metaGlobal)) return BookmarkWritePlan.ReadOnly
        val kept = ZenBookmarksDecoder.kept(collection)
        val record = kept.firstOrNull {
            it.id == id && (it.kind == BookmarkNodeKind.BOOKMARK || it.kind == BookmarkNodeKind.SEPARATOR)
        } ?: return BookmarkWritePlan.NotFound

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
     * Every folder still listing [id] in `children`, with it removed. Completes
     * a delete whose tombstone was stored but whose parent rewrite was not.
     */
    fun planRemoveFromParents(collection: List<JSONObject>, id: String): List<JSONObject> =
        ZenBookmarksDecoder.kept(collection)
            .filter { it.kind == BookmarkNodeKind.FOLDER && id in it.children }
            .map { folder ->
                JSONObject(folder.cleartext.toString())
                    .put("children", stringArray(folder.children.filter { it != id }))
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
