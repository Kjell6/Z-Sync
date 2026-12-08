package de.kjell.zencompanion

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarksSyncService
import de.kjell.zencompanion.sync.SyncClient
import de.kjell.zencompanion.sync.SyncCrypto
import de.kjell.zencompanion.sync.SyncHttpRequest
import de.kjell.zencompanion.sync.SyncHttpResponse
import de.kjell.zencompanion.sync.SyncHttpTransport
import de.kjell.zencompanion.sync.TokenServerCreds
import de.kjell.zencompanion.sync.ZenBookmarksCache
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The Zen bookmark tree cache: one publication path, bound to the account that
 * fetched it, committed under the lock a sign-out clears it under.
 */
class BookmarksSyncCacheTests {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var context: CacheContext

    private val keys = SyncCrypto.KeyBundle(ByteArray(32) { 0x07 }, ByteArray(32) { 0x09 })

    private val creds = TokenServerCreds(
        uid = "uid-1",
        apiEndpoint = "https://sync.example.com",
        hawkID = "hawk-id",
        hawkKey = "hawk-key".toByteArray(Charsets.UTF_8),
        expiresAtMillis = Long.MAX_VALUE,
    )

    @Before
    fun setUp() {
        // Signed out: the cache can only be the one this test writes.
        AccountStore.resetForTests()
        AccountStore.secureStoreFactory = { null }
        context = CacheContext(temporary.newFolder("files"))
        // The service is a singleton: the ordering state of a previous test
        // (a cached version and read id) must not decide this one.
        BookmarksSyncService.clearCache(context)
    }

    @After
    fun tearDown() {
        BookmarksSyncService.beforeCachePublish = null
        AccountStore.resetForTests()
        AccountStore.restoreDefaultFactoriesForTests()
    }

    /** A fetch paused at its publication point must not cache after sign-out. */
    @Test
    fun aFetchThatFinishesAfterSignOutDoesNotPublishItsTree() = runBlocking {
        val client = SyncClient(creds, keys, emptyMap(), BookmarkPageTransport(keys))
        val reached = CountDownLatch(1)
        val resume = CountDownLatch(1)
        BookmarksSyncService.beforeCachePublish = {
            reached.countDown()
            assertTrue("the fetch was never resumed", resume.await(5, TimeUnit.SECONDS))
        }

        val fetch = async(Dispatchers.IO) { BookmarksSyncService.fetchTree(client, context) }
        assertTrue("the fetch never reached its publication point", reached.await(5, TimeUnit.SECONDS))

        // Sign-out clears the tree while the fetch waits to publish it.
        BookmarksSyncService.clearCache(context)
        resume.countDown()

        val tree = fetch.await()
        assertTrue("the caller still gets its tree", tree.isNotEmpty())
        assertNull("the departing account's tree must not be cached", BookmarksSyncService.cachedTree(context))
        assertFalse(cacheFile().exists())
    }

    /** A successful fetch publishes, and the same account reads it back. */
    @Test
    fun aCurrentFetchPublishesItsTree() = runBlocking {
        val client = SyncClient(creds, keys, emptyMap(), BookmarkPageTransport(keys))

        val tree = BookmarksSyncService.fetchTree(client, context)

        assertEquals(listOf("menu"), tree.map { it.id })
        assertEquals(tree, BookmarksSyncService.cachedTree(context))
    }

    /** A tree cached by another account is never read as this session's. */
    @Test
    fun aCacheFromAnotherAccountIsNotRead() {
        val tree = listOf(BookmarkNode("mobile", BookmarkNodeKind.FOLDER, "Mobile Bookmarks", isRoot = true))
        cacheFile().writeText(ZenBookmarksCache.encode(tree, "uid-someone-else"))

        assertNull(BookmarksSyncService.cachedTree(context))
    }

    /** The binding cuts both ways: the same account's snapshot still decodes. */
    @Test
    fun aCacheWithNoAccountReadsWhenSignedOut() {
        val tree = listOf(BookmarkNode("mobile", BookmarkNodeKind.FOLDER, "Mobile Bookmarks", isRoot = true))
        cacheFile().writeText(ZenBookmarksCache.encode(tree, null))

        assertEquals(tree, BookmarksSyncService.cachedTree(context))
    }

    /**
     * A tree cached before the `appended`/`synthetic` markers existed is
     * migrated, not discarded (SPEC §8: each platform migrates its own old
     * caches), so an upgrade keeps the snapshot the list reads. A version-2
     * snapshot cannot say which `unfiled` children are appended orphans, so
     * they are all marked appended and the root synthetic — it is never
     * offered as a destination. The next fetch restores the exact markers.
     */
    @Test
    fun anOlderCacheIsMigratedInsteadOfDiscarded() {
        val nodes = JSONArray().put(
            JSONObject()
                .put("id", "unfiled")
                .put("kind", "folder")
                .put("title", "Other Bookmarks")
                .put("isRoot", true)
                .put(
                    "children",
                    JSONArray().put(
                        JSONObject()
                            .put("id", "b-listed")
                            .put("kind", "bookmark")
                            .put("title", "Listed")
                            .put("url", "https://listed.example/")
                            .put("children", JSONArray()),
                    ),
                ),
        )
        cacheFile().writeText(
            JSONObject()
                .put("version", 2)
                .put("account", JSONObject.NULL)
                .put("nodes", nodes)
                .toString(),
        )

        val tree = BookmarksSyncService.cachedTree(context)
        assertEquals("an old cache must still read", "unfiled", tree?.firstOrNull()?.id)
        assertEquals("the snapshot is kept, not discarded", "Listed", tree?.firstOrNull()?.children?.firstOrNull()?.title)
        assertTrue("a migrated child may be an orphan", tree?.firstOrNull()?.children?.firstOrNull()?.isAppended == true)
        assertTrue("a migrated root is not a destination", tree?.firstOrNull()?.isSynthetic == true)
    }

    /** A version-3 cache has the appended markers but no synthetic one: they survive, and an ordinary child keeps the root writable. */
    @Test
    fun aCacheWithAppendedMarkersKeepsThemWhenMigrated() {
        val nodes = JSONArray().put(
            JSONObject()
                .put("id", "unfiled")
                .put("kind", "folder")
                .put("title", "Other Bookmarks")
                .put("isRoot", true)
                .put(
                    "children",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("id", "b-listed")
                                .put("kind", "bookmark")
                                .put("title", "Listed")
                                .put("url", "https://listed.example/")
                                .put("appended", false)
                                .put("children", JSONArray()),
                        )
                        .put(
                            JSONObject()
                                .put("id", "b-orphan")
                                .put("kind", "bookmark")
                                .put("title", "Orphan")
                                .put("url", "https://orphan.example/")
                                .put("appended", true)
                                .put("children", JSONArray()),
                        ),
                ),
        )
        cacheFile().writeText(
            JSONObject()
                .put("version", 3)
                .put("account", JSONObject.NULL)
                .put("nodes", nodes)
                .toString(),
        )

        val root = BookmarksSyncService.cachedTree(context)?.firstOrNull()
        assertEquals(listOf(false, true), root?.children?.map { it.isAppended })
        assertEquals("a root with an ordinary child exists in the collection", false, root?.isSynthetic)
    }

    /** The current shape round-trips both markers. */
    @Test
    fun theCurrentCacheRoundTripsTheSyntheticMarker() {
        val tree = listOf(
            BookmarkNode(
                id = "unfiled",
                kind = BookmarkNodeKind.FOLDER,
                title = "Other Bookmarks",
                children = listOf(
                    BookmarkNode("b-orphan", BookmarkNodeKind.BOOKMARK, "Orphan", url = "https://o.example/", isAppended = true),
                ),
                isRoot = true,
                isSynthetic = true,
            ),
        )
        cacheFile().writeText(ZenBookmarksCache.encode(tree, null))

        assertEquals(tree, BookmarksSyncService.cachedTree(context))
    }

    /**
     * Publication is ordered by the collection version each read observed, not
     * by request start. A read that restarted its pagination after a 412 keeps
     * its read id but returns a newer state, so a read that merely started
     * later must not discard it. A genuinely older snapshot that finishes late
     * still loses.
     */
    @Test
    fun aNewerCollectionVersionPublishesDespiteAnEarlierReadID() = runBlocking {
        val parked = AtomicBoolean(false)
        val reached = CountDownLatch(1)
        val resume = CountDownLatch(1)
        BookmarksSyncService.beforeCachePublish = {
            // Only the first publication parks: it is the read that started
            // first and will finish last.
            if (parked.compareAndSet(false, true)) {
                reached.countDown()
                assertTrue("the first read was never resumed", resume.await(5, TimeUnit.SECONDS))
            }
        }
        // Read 1 (parks, then returns the newer state 200), read 2 (state 100),
        // and every later read state 100 again: one transport, so the page
        // order follows the request order.
        val pages = listOf(
            BookmarkPageTransport.Page("Restarted", "200.00"),
            BookmarkPageTransport.Page("Second", "100.00"),
        )
        val transport = BookmarkPageTransport(keys, pages)

        val older = async(Dispatchers.IO) {
            BookmarksSyncService.fetchTree(SyncClient(creds, keys, emptyMap(), transport), context)
        }
        assertTrue("the first read never reached its publication point", reached.await(5, TimeUnit.SECONDS))

        BookmarksSyncService.fetchTree(SyncClient(creds, keys, emptyMap(), transport), context)
        assertEquals("the later read publishes while the first waits", "Second", cachedTitle())

        resume.countDown()
        older.await()
        assertEquals(
            "a newer observed version must publish despite its earlier read id",
            "Restarted",
            cachedTitle(),
        )

        // A third read observes an older state than the cache: it must not win.
        BookmarksSyncService.fetchTree(SyncClient(creds, keys, emptyMap(), transport), context)
        assertEquals("a genuinely older snapshot must not replace a newer one", "Restarted", cachedTitle())
    }

    /**
     * An absent collection (HTTP 404) reports the timestamp sentinel "0". It is
     * no version: a later read that finds every bookmark deleted must still
     * replace a cache stored at a real version.
     */
    @Test
    fun theMissingTimestampSentinelDoesNotRankAsVersionZero() {
        assertEquals(null, BookmarksSyncService.cacheVersion("0"))
        assertEquals(null, BookmarksSyncService.cacheVersion(null))
        assertEquals(100.5, BookmarksSyncService.cacheVersion("100.50")!!, 0.0)
        assertTrue(
            "an unknown version falls back to the later read id",
            BookmarksSyncService.supersedesCache(
                BookmarksSyncService.cacheVersion("0"), readId = 2, cachedVersion = 100.0, cachedReadId = 1,
            ),
        )
    }

    /**
     * The watermark advances only after the snapshot is really stored: a read
     * whose cache write fails must not block an older read that succeeds
     * afterwards, or a recovered disk leaves the cache stale or absent.
     */
    @Test
    fun aFailedCacheWriteDoesNotBlockAnOlderRead() = runBlocking {
        // A cache path that cannot be replaced: a non-empty directory.
        val blocked = cacheFile()
        assertTrue(blocked.mkdirs())
        File(blocked, "keep").writeText("x")

        val parked = AtomicBoolean(false)
        val reached = CountDownLatch(1)
        val resume = CountDownLatch(1)
        BookmarksSyncService.beforeCachePublish = {
            if (parked.compareAndSet(false, true)) {
                reached.countDown()
                assertTrue("the older read was never resumed", resume.await(5, TimeUnit.SECONDS))
            }
        }

        val older = async(Dispatchers.IO) {
            BookmarksSyncService.fetchTree(SyncClient(creds, keys, emptyMap(), BookmarkPageTransport(keys)), context)
        }
        assertTrue(reached.await(5, TimeUnit.SECONDS))

        // Read 2 cannot write its cache: its watermark must not stick.
        BookmarksSyncService.fetchTree(SyncClient(creds, keys, emptyMap(), BookmarkPageTransport(keys)), context)
        assertNull("a failed write stores nothing", BookmarksSyncService.cachedTree(context))

        File(blocked, "keep").delete()
        assertTrue(blocked.delete())
        resume.countDown()
        val tree = older.await()

        assertEquals("the older read's tree is still returned", "One", tree.firstOrNull()?.children?.firstOrNull()?.title)
        assertEquals("a failed write must not watermark an older read out", tree, BookmarksSyncService.cachedTree(context))
    }

    /** The one bookmark's title in the cached tree, or null. */
    private fun cachedTitle(): String? =
        BookmarksSyncService.cachedTree(context)
            ?.firstOrNull { it.id == "menu" }
            ?.children?.firstOrNull()?.title

    private fun cacheFile() = File(context.filesDir, "bookmarks-sync-cache.json")

    /** One page holding a `menu` folder and its bookmark, encrypted with [keys]. */
    private class BookmarkPageTransport(
        private val keys: SyncCrypto.KeyBundle,
        private val pages: List<Page> = listOf(Page("One", "100.00")),
    ) : SyncHttpTransport {        /** The bookmark's title and the collection version this page reports. */
        data class Page(val title: String, val version: String)

        private val lock = Any()
        private var index = 0

        /** The page for this request; later requests repeat the last one. */
        private fun next(): Page = synchronized(lock) {
            val page = pages[minOf(index, pages.size - 1)]
            index++
            page
        }

        override fun execute(request: SyncHttpRequest): SyncHttpResponse {
            val page = next()
            val folder = JSONObject()
                .put("id", "menu")
                .put("type", "folder")
                .put("parentid", "places")
                .put("title", "menu")
                .put("children", JSONArray().put("b-1"))
                .toString()
            val bookmark = JSONObject()
                .put("id", "b-1")
                .put("type", "bookmark")
                .put("parentid", "menu")
                .put("title", page.title)
                .put("bmkUri", "https://one.example/")
                .toString()
            val body = JSONArray()
                .put(
                    JSONObject()
                        .put("id", "menu")
                        .put("payload", SyncCrypto.encryptBSO(folder.toByteArray(Charsets.UTF_8), keys)),
                )
                .put(
                    JSONObject()
                        .put("id", "b-1")
                        .put("payload", SyncCrypto.encryptBSO(bookmark.toByteArray(Charsets.UTF_8), keys)),
                )
            return SyncHttpResponse(
                200,
                mapOf("x-last-modified" to page.version),
                body.toString().toByteArray(Charsets.UTF_8),
            )
        }
    }

    /** A files dir plus empty preferences, so AccountStore reads as signed out. */
    private class CacheContext(private val dir: File) : ContextWrapper(null) {
        private val prefs = EmptyPreferences()

        override fun getApplicationContext(): Context = this

        override fun getFilesDir(): File = dir

        override fun getNoBackupFilesDir(): File = dir

        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    private class EmptyPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values

        override fun getString(key: String?, defValue: String?): String? =
            values[key] as? String ?: defValue

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            defValues

        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = EmptyEditor(values)

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }

    private class EmptyEditor(private val values: MutableMap<String, Any?>) : SharedPreferences.Editor {
        override fun putString(key: String?, value: String?) = apply { values[key ?: ""] = value }

        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
            this.values[key ?: ""] = values
        }

        override fun putInt(key: String?, value: Int) = apply { values[key ?: ""] = value }

        override fun putLong(key: String?, value: Long) = apply { values[key ?: ""] = value }

        override fun putFloat(key: String?, value: Float) = apply { values[key ?: ""] = value }

        override fun putBoolean(key: String?, value: Boolean) = apply { values[key ?: ""] = value }

        override fun remove(key: String?) = apply { values.remove(key) }

        override fun clear() = apply { values.clear() }

        override fun commit(): Boolean = true

        override fun apply() = Unit
    }
}
