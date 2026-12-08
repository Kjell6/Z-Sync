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
     * A tree cached before the `appended` marker existed cannot tell an
     * appended orphan from a listed child, so the page could offer a drop the
     * planner refuses. The older schema is never read: the next fetch replaces
     * it.
     */
    @Test
    fun aCacheFromTheOlderSchemaIsNotRead() {
        val nodes = JSONArray().put(
            JSONObject()
                .put("id", "unfiled")
                .put("kind", "folder")
                .put("title", "Other Bookmarks")
                .put("isRoot", true)
                .put("children", JSONArray()),
        )
        cacheFile().writeText(
            JSONObject()
                .put("version", 2)
                .put("account", JSONObject.NULL)
                .put("nodes", nodes)
                .toString(),
        )

        assertNull(BookmarksSyncService.cachedTree(context))
    }

    private fun cacheFile() = File(context.filesDir, "bookmarks-sync-cache.json")

    /** One page holding a `menu` folder and its bookmark, encrypted with [keys]. */
    private class BookmarkPageTransport(private val keys: SyncCrypto.KeyBundle) : SyncHttpTransport {
        override fun execute(request: SyncHttpRequest): SyncHttpResponse {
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
                .put("title", "One")
                .put("bmkUri", "https://one.example/")
                .toString()
            val page = JSONArray()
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
                mapOf("x-last-modified" to "100.00"),
                page.toString().toByteArray(Charsets.UTF_8),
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
