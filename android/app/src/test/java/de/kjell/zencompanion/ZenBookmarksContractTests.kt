package de.kjell.zencompanion

import de.kjell.zencompanion.sync.BookmarkDeleteResult
import de.kjell.zencompanion.sync.BookmarkDropReason
import de.kjell.zencompanion.sync.BookmarkMovePlacement
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkPostResult
import de.kjell.zencompanion.sync.BookmarkSaveResult
import de.kjell.zencompanion.sync.BookmarkWritePlan
import de.kjell.zencompanion.sync.BookmarksSyncService
import de.kjell.zencompanion.sync.SyncClient
import de.kjell.zencompanion.sync.SyncCrypto
import de.kjell.zencompanion.sync.SyncError
import de.kjell.zencompanion.sync.SyncHttpRequest
import de.kjell.zencompanion.sync.SyncHttpResponse
import de.kjell.zencompanion.sync.SyncHttpTransport
import de.kjell.zencompanion.sync.TokenServerCreds
import de.kjell.zencompanion.sync.ZenBookmarkDecode
import de.kjell.zencompanion.sync.ZenBookmarksDecoder
import de.kjell.zencompanion.sync.ZenBookmarksTree
import de.kjell.zencompanion.sync.ZenBookmarksWriter
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract conformance for the Firefox Sync `bookmarks` collection
 * (SPEC §7.6): every golden vector in `shared/contract/fixtures/bookmarks/`,
 * plus the one-retry rule for a 412 on the collection POST (SPEC §7.2).
 */
class ZenBookmarksContractTests {
    private fun fail(message: String): Nothing = throw AssertionError(message)

    private fun objects(array: JSONArray): List<JSONObject> =
        (0 until array.length()).map { array.getJSONObject(it) }

    private fun strings(array: JSONArray): List<String> =
        (0 until array.length()).map { array.getString(it) }

    /** Deep, key-order-independent JSON form with every number as a double. */
    private fun normalize(value: Any?): Any? = when {
        value == null || value === JSONObject.NULL -> null
        value is JSONObject -> value.keys().asSequence().sorted().associateWith { normalize(value.opt(it)) }
        value is JSONArray -> (0 until value.length()).map { normalize(value.opt(it)) }
        value is Number -> value.toDouble()
        else -> value
    }

    private fun nodeJson(node: BookmarkNode): JSONObject = JSONObject()
        .put("id", node.id)
        .put("title", node.title)
        .put("kind", node.kind.storageValue)
        .put("children", JSONArray(node.children.map(::nodeJson)))

    // MARK: Decode table

    private fun dropReason(raw: String): BookmarkDropReason = when (raw) {
        "tombstone" -> BookmarkDropReason.TOMBSTONE
        "missingId" -> BookmarkDropReason.MISSING_ID
        "missingParentid" -> BookmarkDropReason.MISSING_PARENT_ID
        "missingBmkUri" -> BookmarkDropReason.MISSING_BMK_URI
        "unsupportedType" -> BookmarkDropReason.UNSUPPORTED_TYPE
        else -> fail("unknown reason '$raw'")
    }

    @Test
    fun decodeTableMatchesEveryCase() {
        val cases = FixtureLoader.cases("bookmarks-decode-table")
        assertTrue("bookmarks-decode-table has no cases", cases.length() > 0)
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            val label = "bookmarks-decode-table/${case.getString("id")}"
            val expect = case.getJSONObject("expect")
            val decoded = ZenBookmarksDecoder.decode(case.getJSONObject("input"))

            if (expect.getBoolean("dropped")) {
                val dropped = decoded as? ZenBookmarkDecode.Dropped ?: fail("$label must be dropped")
                assertEquals(label, dropReason(expect.getString("reason")), dropped.reason)
                continue
            }
            val record = (decoded as? ZenBookmarkDecode.Kept)?.record ?: fail("$label must decode")
            assertEquals(label, expect.getString("kind"), record.kind.storageValue)
            assertEquals(label, expect.getString("id"), record.id)
            val expectedParent = if (expect.isNull("parentid")) null else expect.getString("parentid")
            if (expectedParent == null) assertNull(label, record.parentId) else assertEquals(label, expectedParent, record.parentId)
            assertEquals(label, expect.optString("title", ""), record.title)
            val expectedUrl = if (expect.has("bmkUri")) expect.getString("bmkUri") else null
            if (expectedUrl == null) assertNull(label, record.url) else assertEquals(label, expectedUrl, record.url)
            if (expect.has("children")) {
                assertEquals(label, strings(expect.getJSONArray("children")), record.children)
            }
            // An absent or non-number dateAdded reads as absent (rule 6); the
            // raw wire value is asserted through `preserved`.
            if (!expect.has("dateAdded") || expect.isNull("dateAdded")) {
                assertNull(label, record.dateAdded)
            } else {
                assertEquals(label, expect.getLong("dateAdded"), record.dateAdded)
            }

            if (expect.has("preserved")) {
                val preserved = expect.getJSONObject("preserved")
                for (key in preserved.keys()) {
                    assertEquals(
                        "$label preserved '$key'",
                        normalize(preserved.opt(key)),
                        normalize(record.cleartext.opt(key)),
                    )
                }
            }
        }
    }

    // MARK: Tree

    @Test
    fun treeMatchesFixture() {
        val cases = FixtureLoader.cases("bookmarks-tree")
        assertTrue("bookmarks-tree has no cases", cases.length() > 0)
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            val label = "bookmarks-tree/${case.getString("id")}"
            val records = objects(case.getJSONObject("input").getJSONArray("records"))
            val tree = ZenBookmarksTree.build(records)
            val expected = case.getJSONObject("expect").getJSONArray("top")
            assertEquals(label, normalize(expected), normalize(JSONArray(tree.map(::nodeJson))))
            // The synthetic marker is part of the tree model, not of the wire:
            // `expect.synthetic` lists the top-level ids that carry it. A case
            // published without it says nothing about the marker.
            val synthetic = case.getJSONObject("expect").optJSONArray("synthetic")
                ?.let { array -> (0 until array.length()).mapNotNull { array.optString(it) }.toSet() }
                ?: continue
            for (node in tree) {
                assertEquals("$label[${node.id}]: synthetic marker", node.id in synthetic, node.isSynthetic)
            }
        }
    }

    // MARK: Writes

    /** `input.previous`, when the fixture has one: the last POST's per-record body. */
    private fun previousOf(input: JSONObject): BookmarkPostResult? {
        if (!input.has("previous") || input.isNull("previous")) return null
        val previous = input.getJSONObject("previous")
        val failedObject = previous.getJSONObject("failed")
        val failed = linkedMapOf<String, String>()
        val keys = failedObject.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            failed[key] = failedObject.optString(key)
        }
        return BookmarkPostResult(
            success = strings(previous.getJSONArray("success")).toSet(),
            failed = failed,
        )
    }

    private fun planOf(input: JSONObject): BookmarkWritePlan {
        val collection = objects(input.getJSONArray("collection"))
        val meta = if (input.isNull("metaGlobal")) null else input.getJSONObject("metaGlobal").toString()
        val action = input.getJSONObject("action")
        val previous = previousOf(input)
        return when (action.getString("type")) {
            "add" -> ZenBookmarksWriter.planAdd(
                collection = collection,
                metaGlobal = meta,
                bmkUri = action.getString("bmkUri"),
                title = action.getString("title"),
                id = action.getString("id"),
                now = action.getLong("dateAdded"),
                previous = previous,
                parentId = if (action.has("parentid")) action.getString("parentid") else null,
            )
            "move" -> ZenBookmarksWriter.planMove(
                collection = collection,
                metaGlobal = meta,
                id = action.getString("id"),
                parentId = action.getString("parentid"),
                placement = placementOf(action),
                from = if (action.has("from")) action.getString("from") else null,
                expectedBmkUri = if (action.has("expectedBmkUri")) action.getString("expectedBmkUri") else null,
            )
            "rename" -> ZenBookmarksWriter.planRename(
                collection = collection,
                metaGlobal = meta,
                id = action.getString("id"),
                title = action.getString("title"),
            )
            "delete" -> ZenBookmarksWriter.planDelete(
                collection = collection,
                metaGlobal = meta,
                id = action.getString("id"),
                expectedBmkUri = if (action.has("expectedBmkUri")) action.getString("expectedBmkUri") else null,
                previous = previous,
            )
            else -> fail("unknown action '${action.getString("type")}'")
        }
    }

    /** A fixture's `placement`: `{start: true}`, `{end: true}`, `{before: id}` or `{after: id}`. */
    private fun placementOf(action: JSONObject): BookmarkMovePlacement {
        if (!action.has("placement") || action.isNull("placement")) return BookmarkMovePlacement.End
        val placement = action.getJSONObject("placement")
        if (placement.optBoolean("start", false)) return BookmarkMovePlacement.Start
        if (placement.has("before")) return BookmarkMovePlacement.Before(placement.getString("before"))
        if (placement.has("after")) return BookmarkMovePlacement.After(placement.getString("after"))
        return BookmarkMovePlacement.End
    }

    /** Asserts one case: nothing sent, or exactly the ordered POST records. */
    private fun assertWrite(name: String, input: JSONObject, expect: JSONObject) {
        val plan = planOf(input)
        val expected = if (expect.isNull("post")) null else expect.getJSONArray("post")
        when (expect.getString("outcome")) {
            "readOnly" -> assertSame("$name: read-only", BookmarkWritePlan.ReadOnly, plan)
            "alreadySaved" -> assertSame("$name: already saved", BookmarkWritePlan.AlreadySaved, plan)
            "changed" -> assertSame("$name: changed URL", BookmarkWritePlan.Changed, plan)
            "restored" -> assertSame("$name: restored target", BookmarkWritePlan.Restored, plan)
            "notFound" -> assertSame("$name: not found", BookmarkWritePlan.NotFound, plan)
            "mobileOccupied" -> assertSame("$name: mobile occupied", BookmarkWritePlan.MobileOccupied, plan)
            "invalidTarget" -> assertSame("$name: invalid target", BookmarkWritePlan.InvalidTarget, plan)
            "saved", "moved" -> if (expected == null) {
                assertSame("$name: already applied", BookmarkWritePlan.Saved, plan)
            } else {
                assertPost(name, plan, expected)
            }
            else -> {
                assertNotNull("$name: outcome '${expect.getString("outcome")}' needs a post", expected)
                assertPost(name, plan, requireNotNull(expected))
            }
        }
    }

    private fun assertPost(name: String, plan: BookmarkWritePlan, expected: JSONArray) {
        val post = plan as? BookmarkWritePlan.Post ?: fail("$name: expected a POST, got $plan")
        assertEquals(normalize(expected), normalize(JSONArray(post.records)))
    }

    private fun assertWrite(name: String) {
        val fixture = FixtureLoader.json(name)
        assertWrite(name, fixture.getJSONObject("input"), fixture.getJSONObject("expect"))
    }

    /** Every case of a multi-case write fixture, asserted one by one. */
    private fun assertWriteCases(name: String) {
        val cases = FixtureLoader.cases(name)
        assertTrue("$name has no cases", cases.length() > 0)
        for (index in 0 until cases.length()) {
            val case = cases.getJSONObject(index)
            assertWrite(
                "$name/${case.getString("id")}",
                case.getJSONObject("input"),
                case.getJSONObject("expect"),
            )
        }
    }

    @Test
    fun writeAddPostsBookmarkThenMobile() {
        assertWrite("bookmarks-write-add")
    }

    @Test
    fun writeAddCreatesMobileWhenMissing() {
        assertWrite("bookmarks-write-add-no-mobile")
    }

    @Test
    fun writeAddWithExistingUriSendsNothing() {
        assertWrite("bookmarks-write-add-duplicate")
    }

    @Test
    fun writeAddRefusesAnOccupiedMobile() {
        assertWrite("bookmarks-write-add-mobile-occupied")
    }

    @Test
    fun writeAddRecoveryCompletesOnlyTheFolder() {
        assertWriteCases("bookmarks-write-add-recovery")
    }

    @Test
    fun writeAddIntoANamedFolder() {
        assertWriteCases("bookmarks-write-add-folder")
    }

    @Test
    fun writeMoveReparentsAndReorders() {
        assertWriteCases("bookmarks-write-move")
    }

    @Test
    fun writeRenameKeepsTagsAndUnknownFields() {
        assertWrite("bookmarks-write-rename")
    }

    @Test
    fun writeDeletePostsTombstoneThenParent() {
        assertWrite("bookmarks-write-delete")
    }

    @Test
    fun writeDeleteRewritesOnlyTheParentidFolder() {
        assertWrite("bookmarks-write-delete-parent-only")
    }

    @Test
    fun writeDeleteSkipsAParentThatDoesNotListTheTarget() {
        assertWrite("bookmarks-write-delete-parent-unlisted")
    }

    @Test
    fun writeDeleteValidatesTheExpectedUrl() {
        assertWrite("bookmarks-write-delete-url-changed")
    }

    @Test
    fun writeDeleteRefusesReservedAndFolderTargets() {
        assertWriteCases("bookmarks-write-delete-reserved")
    }

    @Test
    fun writeDeleteRecoveryRewritesOnlyTheRejectedParent() {
        assertWriteCases("bookmarks-write-delete-recovery")
    }

    @Test
    fun writeReadOnlyWithoutABookmarksEngineVersion2() {
        assertWriteCases("bookmarks-write-readonly")
    }

    // MARK: Conflict-safe write (SPEC §7.2)

    private val keys = SyncCrypto.KeyBundle(ByteArray(32) { 0x07 }, ByteArray(32) { 0x09 })

    private val creds = TokenServerCreds(
        uid = "uid-1",
        apiEndpoint = "https://sync.example.com",
        hawkID = "hawk-id",
        hawkKey = "hawk-key".toByteArray(Charsets.UTF_8),
        expiresAtMillis = Long.MAX_VALUE,
    )

    /** An empty page that still advertises a next offset is not the last one. */
    @Test
    fun planningReadFollowsANextOffsetAfterAnEmptyPage() {
        val second = JSONArray().put(JSONObject().put("id", "mobile"))
        val transport = PagedTransport(secondPage = second)
        val client = SyncClient(creds, keys, emptyMap(), transport)

        val read = client.getCollectionWithMetadata("bookmarks")

        assertEquals(listOf("mobile"), read.records.map { it.optString("id") })
        assertEquals(2, transport.requests.size)
        assertTrue(transport.requests[1].url.file.contains("offset=2500"))
    }

    /** An empty page with no next offset ends the collection, as before. */
    @Test
    fun planningReadAcceptsAnEmptyTerminalPage() {
        val transport = PagedTransport(secondPage = null)
        val client = SyncClient(creds, keys, emptyMap(), transport)

        val read = client.getCollectionWithMetadata("bookmarks")

        assertTrue(read.records.isEmpty())
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun addRetriesOnceAfter412KeepingTheSameId() {        val server = BookmarksServer(keys)
        server.metaGlobal = """{"storageVersion":5,"engines":{"bookmarks":{"version":2}}}"""
        server.seed("places", folder("places", parentId = null, children = listOf("mobile")))
        server.seed("mobile", folder("mobile", parentId = "places", children = emptyList()))

        var desktopWrote = false
        server.onBeforeRequest = { request ->
            if (!desktopWrote && request.method == "POST") {
                desktopWrote = true
                // A desktop client appends its own bookmark between read and POST.
                server.seed("desktop-1", bookmark("desktop-1", "Desktop", "https://desktop.example/"))
                server.appendChild("mobile", "desktop-1")
            }
        }

        val client = SyncClient(creds, keys, emptyMap(), server)
        val result = runBlocking {
            BookmarksSyncService.add(
                client = client,
                url = "https://new.example/",
                title = "New",
                id = "newbookmark1",
                now = 1_700_000_000_000L,
            )
        }

        assertEquals(BookmarkSaveResult.SAVED, result)
        val posts = server.requests.filter { it.method == "POST" }
        assertEquals(2, posts.size)
        assertEquals("100.00", posts[0].header("X-If-Unmodified-Since"))
        assertEquals("101.00", posts[1].header("X-If-Unmodified-Since"))

        val first = server.batch(posts[0])
        assertEquals(listOf("newbookmark1", "mobile"), first.map { it.getString("id") })
        assertEquals(
            listOf("newbookmark1"),
            first.first { it.getString("id") == "mobile" }.getJSONArray("children").let(::strings),
        )

        // The retry re-reads, keeps the same new id and unions the desktop child.
        val retry = server.batch(posts[1])
        assertEquals(listOf("newbookmark1", "mobile"), retry.map { it.getString("id") })
        assertEquals(listOf("desktop-1", "newbookmark1"), server.children("mobile"))
        assertEquals("https://new.example/", server.cleartext("newbookmark1")!!.getString("bmkUri"))
        assertEquals("New", server.cleartext("newbookmark1")!!.getString("title"))
    }

    /** A zero-byte 200 is a malformed planning page, not an empty terminal one. */
    @Test
    fun planningReadRejectsAZeroBytePage() {
        val transport = object : SyncHttpTransport {
            override fun execute(request: SyncHttpRequest) = SyncHttpResponse(
                200,
                mapOf("x-last-modified" to "1", "x-weave-next-offset" to "2500"),
                ByteArray(0),
            )
        }
        try {
            SyncClient(creds, keys, emptyMap(), transport).getCollectionWithMetadata("bookmarks")
            fail("a zero-byte page must be rejected")
        } catch (expected: SyncError.Network) {
            // A malformed page, not a complete empty collection.
        }
    }

    /** `[null]` is not an array of WBO objects: a write may not plan from it. */
    @Test
    fun planningReadRejectsANonObjectPageElement() {
        val transport = object : SyncHttpTransport {
            override fun execute(request: SyncHttpRequest) = SyncHttpResponse(
                200,
                mapOf("x-last-modified" to "1"),
                "[null]".toByteArray(Charsets.UTF_8),
            )
        }
        try {
            SyncClient(creds, keys, emptyMap(), transport).getCollectionWithMetadata("bookmarks")
            fail("a non-object page element must be rejected")
        } catch (expected: SyncError.Network) {
            // Malformed page.
        }
    }

    /** A payload that decrypts to `{}` is valid: the decoder drops it as missing-id. */
    @Test
    fun decryptedEmptyObjectDoesNotAbortAPlanningWrite() = runBlocking {
        val server = BookmarksServer(keys)
        server.metaGlobal = """{"storageVersion":5,"engines":{"bookmarks":{"version":2}}}"""
        server.seed("places", folder("places", parentId = null, children = listOf("mobile")))
        server.seed("mobile", folder("mobile", parentId = "places", children = emptyList()))
        server.seedRaw("empty-record", "{}")

        val result = BookmarksSyncService.add(
            client = SyncClient(creds, keys, emptyMap(), server),
            url = "https://new.example/",
            title = "New",
            id = "newbookmark1",
            now = 1_700_000_000_000L,
        )

        assertEquals(BookmarkSaveResult.SAVED, result)
        assertEquals(listOf("newbookmark1"), server.children("mobile"))
    }

    /** A payload that decrypts to a non-object aborts the write (SPEC §7.6 rule 2). */
    @Test
    fun nonObjectCleartextAbortsAPlanningWrite() = runBlocking {
        val server = BookmarksServer(keys)
        server.metaGlobal = """{"storageVersion":5,"engines":{"bookmarks":{"version":2}}}"""
        server.seed("places", folder("places", parentId = null, children = listOf("mobile")))
        server.seed("mobile", folder("mobile", parentId = "places", children = emptyList()))
        server.seedRaw("not-an-object", "[]")

        try {
            BookmarksSyncService.add(
                client = SyncClient(creds, keys, emptyMap(), server),
                url = "https://new.example/",
                title = "New",
                id = "newbookmark1",
            )
            fail("a non-object cleartext must abort the write")
        } catch (expected: SyncError.IncompleteRead) {
            assertTrue(server.requests.none { it.method == "POST" })
        }
    }

    /**
     * A 401 on the planning re-read renews the credentials without restarting
     * the edit: the accepted bookmark keeps its id and only the folder is sent.
     */
    @Test
    fun aPlanningReread401KeepsTheAddsIdAndPartialResult() = runBlocking {
        val server = BookmarksServer(keys)
        server.metaGlobal = """{"storageVersion":5,"engines":{"bookmarks":{"version":2}}}"""
        server.seed("places", folder("places", parentId = null, children = listOf("mobile")))
        server.seed("mobile", folder("mobile", parentId = "places", children = emptyList()))
        server.rejectMobileOnNextPost = true
        server.unauthorizedGetAfterPosts = 1

        val client = SyncClient(creds, keys, emptyMap(), server)
        var renewals = 0
        val result = BookmarksSyncService.add(
            client = client,
            url = "https://new.example/",
            title = "New",
            id = "newbookmark1",
            now = 1_700_000_000_000L,
            renew = {
                renewals++
                client
            },
        )

        assertEquals(BookmarkSaveResult.SAVED, result)
        assertEquals(1, renewals)
        val posts = server.requests.filter { it.method == "POST" }
        assertEquals(2, posts.size)
        val retry = server.batch(posts[1])
        assertEquals(listOf("mobile"), retry.map { it.getString("id") })
        assertEquals(listOf("newbookmark1"), server.children("mobile"))
        assertEquals("New", server.cleartext("newbookmark1")!!.getString("title"))
    }

    /** A 401 on the POST itself renews and retries that POST; the edit id is unchanged. */
    @Test
    fun aPost401RenewsWithoutAConsumingRetryAttempt() = runBlocking {
        val server = BookmarksServer(keys)
        server.metaGlobal = """{"storageVersion":5,"engines":{"bookmarks":{"version":2}}}"""
        server.seed("places", folder("places", parentId = null, children = listOf("mobile")))
        server.seed("mobile", folder("mobile", parentId = "places", children = emptyList()))
        server.unauthorizedPosts = 1

        val client = SyncClient(creds, keys, emptyMap(), server)
        var renewals = 0
        val result = BookmarksSyncService.add(
            client = client,
            url = "https://new.example/",
            title = "New",
            id = "newbookmark1",
            renew = {
                renewals++
                client
            },
        )

        assertEquals(BookmarkSaveResult.SAVED, result)
        assertEquals(1, renewals)
        assertEquals(2, server.requests.count { it.method == "POST" })
        assertEquals(listOf("newbookmark1"), server.children("mobile"))
    }

    /**
     * A delete keeps its accepted tombstone across a 401: the retry rewrites
     * only the rejected parent and never re-sends the tombstone.
     */
    @Test
    fun aPlanningReread401KeepsTheDeletesAcceptedTombstone() = runBlocking {
        val server = BookmarksServer(keys)
        server.metaGlobal = """{"storageVersion":5,"engines":{"bookmarks":{"version":2}}}"""
        server.seed("places", folder("places", parentId = null, children = listOf("mobile")))
        server.seed("mobile", folder("mobile", parentId = "places", children = listOf("b-1")))
        server.seed("b-1", bookmark("b-1", "One", "https://one.example/"))
        server.rejectMobileOnNextPost = true
        server.unauthorizedGetAfterPosts = 1

        val client = SyncClient(creds, keys, emptyMap(), server)
        var renewals = 0
        val result = BookmarksSyncService.delete(
            client = client,
            id = "b-1",
            renew = {
                renewals++
                client
            },
        )

        assertEquals(BookmarkDeleteResult.DELETED, result)
        assertEquals(1, renewals)
        val posts = server.requests.filter { it.method == "POST" }
        assertEquals(2, posts.size)
        assertEquals(listOf("mobile"), server.batch(posts[1]).map { it.getString("id") })
        assertTrue(server.children("mobile").isEmpty())
    }


    private fun folder(id: String, parentId: String?, children: List<String>) = JSONObject()
        .put("id", id)
        .put("type", "folder")
        .also { if (parentId != null) it.put("parentid", parentId) }
        .put("title", id)
        .put("children", JSONArray(children))
        .put("dateAdded", 0)

    private fun bookmark(id: String, title: String, url: String) = JSONObject()
        .put("id", id)
        .put("type", "bookmark")
        .put("parentid", "mobile")
        .put("parentName", "mobile")
        .put("title", title)
        .put("bmkUri", url)
        .put("dateAdded", 1)
        .put("tags", JSONArray())
}

private fun SyncHttpRequest.header(name: String): String? =
    headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

/**
 * Two-page storage for a planning read: the first page is empty but carries a
 * next offset (or, without [secondPage], ends the collection), the second holds
 * [secondPage].
 */
private class PagedTransport(private val secondPage: JSONArray?) : SyncHttpTransport {
    val requests = mutableListOf<SyncHttpRequest>()

    override fun execute(request: SyncHttpRequest): SyncHttpResponse {
        requests += request
        val second = request.url.file.contains("offset=")
        val headers = linkedMapOf("x-last-modified" to "100.00")
        if (!second && secondPage != null) headers["x-weave-next-offset"] = "2500"
        val body = (if (second) secondPage ?: JSONArray() else JSONArray()).toString()
        return SyncHttpResponse(200, headers, body.toByteArray(Charsets.UTF_8))
    }
}

/**
 * In-memory Sync storage for the `bookmarks` collection only: encrypts pages,
 * decrypts POST bodies, and lets a test mutate a record between read and POST.
 */
private class BookmarksServer(
    private val keys: SyncCrypto.KeyBundle,
) : SyncHttpTransport {
    val requests = mutableListOf<SyncHttpRequest>()
    private val records = linkedMapOf<String, JSONObject>()

    /** Records whose cleartext is arbitrary bytes, for hostile payload tests. */
    private val rawPayloads = linkedMapOf<String, String>()

    var metaGlobal: String? = null
    var lastModified: String = "100.00"
        private set
    var onBeforeRequest: ((SyncHttpRequest) -> Unit)? = null

    /** The next POST stores the bookmark but rejects `mobile`. */
    var rejectMobileOnNextPost = false

    /** 401 responses for the next N POSTs (a storage credential rejection). */
    var unauthorizedPosts = 0

    /** 401 responses for a GET that arrives after this many POSTs. */
    var unauthorizedGetAfterPosts = 0

    private var clock = 100
    private var posts = 0

    fun seed(id: String, cleartext: JSONObject) {
        records[id] = cleartext
    }

    /** Seeds a record whose decrypted payload is [cleartext] verbatim. */
    fun seedRaw(id: String, cleartext: String) {
        rawPayloads[id] = cleartext
    }

    fun cleartext(id: String): JSONObject? = records[id]?.let { JSONObject(it.toString()) }

    fun appendChild(parentId: String, childId: String) {
        records.getValue(parentId).getJSONArray("children").put(childId)
        bump()
    }

    fun children(id: String): List<String> {
        val array = records.getValue(id).optJSONArray("children") ?: return emptyList()
        return (0 until array.length()).map { array.getString(it) }
    }

    fun batch(request: SyncHttpRequest): List<JSONObject> {
        val array = JSONArray(String(request.body!!, Charsets.UTF_8))
        return (0 until array.length()).map { index ->
            val bso = array.getJSONObject(index)
            JSONObject(String(SyncCrypto.decryptBSO(bso.getString("payload"), keys), Charsets.UTF_8))
        }
    }

    override fun execute(request: SyncHttpRequest): SyncHttpResponse {
        requests += request
        onBeforeRequest?.invoke(request)
        val path = request.url.file
        return when {
            request.method == "GET" && path == "/storage/meta/global" -> {
                val payload = metaGlobal ?: return SyncHttpResponse(404, emptyMap(), ByteArray(0))
                SyncHttpResponse(
                    200,
                    emptyMap(),
                    JSONObject().put("id", "global").put("payload", payload).toString().toByteArray(Charsets.UTF_8),
                )
            }
            request.method == "GET" && path.startsWith("/storage/bookmarks") -> {
                if (posts > 0 && unauthorizedGetAfterPosts > 0) {
                    unauthorizedGetAfterPosts--
                    SyncHttpResponse(401, emptyMap(), ByteArray(0))
                } else {
                    collectionPage()
                }
            }
            request.method == "POST" && path == "/storage/bookmarks" -> {
                if (unauthorizedPosts > 0) {
                    unauthorizedPosts--
                    SyncHttpResponse(401, emptyMap(), ByteArray(0))
                } else {
                    collectionPost(request)
                }
            }
            else -> error("unexpected ${request.method} $path")
        }
    }

    private fun collectionPage(): SyncHttpResponse {
        val page = JSONArray()
        for ((id, cleartext) in records) {
            page.put(
                JSONObject()
                    .put("id", id)
                    .put("payload", SyncCrypto.encryptBSO(cleartext.toString().toByteArray(Charsets.UTF_8), keys)),
            )
        }
        for ((id, cleartext) in rawPayloads) {
            page.put(
                JSONObject()
                    .put("id", id)
                    .put("payload", SyncCrypto.encryptBSO(cleartext.toByteArray(Charsets.UTF_8), keys)),
            )
        }
        return SyncHttpResponse(
            200,
            mapOf("x-last-modified" to lastModified),
            page.toString().toByteArray(Charsets.UTF_8),
        )
    }

    private fun collectionPost(request: SyncHttpRequest): SyncHttpResponse {
        val condition = request.header("X-If-Unmodified-Since")
        if (condition != null && condition != lastModified) {
            return SyncHttpResponse(412, mapOf("x-last-modified" to lastModified), ByteArray(0))
        }
        val rejectMobile = rejectMobileOnNextPost
        rejectMobileOnNextPost = false
        val array = JSONArray(String(request.body!!, Charsets.UTF_8))
        val success = JSONArray()
        val failed = JSONObject()
        for (index in 0 until array.length()) {
            val bso = array.getJSONObject(index)
            val id = bso.getString("id")
            if (rejectMobile && id == "mobile") {
                failed.put(id, "conflict")
                continue
            }
            records[id] = JSONObject(
                String(SyncCrypto.decryptBSO(bso.getString("payload"), keys), Charsets.UTF_8),
            )
            success.put(id)
        }
        posts++
        bump()
        val body = JSONObject()
            .put("modified", lastModified)
            .put("success", success)
            .put("failed", failed)
        return SyncHttpResponse(200, emptyMap(), body.toString().toByteArray(Charsets.UTF_8))
    }

    private fun bump() {
        clock++
        lastModified = "$clock.00"
    }
}
