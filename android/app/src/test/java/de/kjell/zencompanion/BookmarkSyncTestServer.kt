package de.kjell.zencompanion

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.sync.SyncCrypto
import de.kjell.zencompanion.sync.SyncHttpRequest
import de.kjell.zencompanion.sync.SyncHttpResponse
import de.kjell.zencompanion.sync.SyncHttpTransport
import java.io.File
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * A Firefox Sync server for the tests: it answers the sign-in round trip and
 * serves one `bookmarks` collection from [records], so a test can drive the
 * Zen read and write paths without a network and can move the server on by
 * swapping the records.
 *
 * Writes are refused unless [metaGlobal] allows them, which is the cheapest
 * way to make a write fail without a POST; a POST that still happens is a
 * test bug and answers 500.
 */
internal class BookmarkSyncTestServer(
    private val kB: ByteArray,
    private val keys: SyncCrypto.KeyBundle,
) : SyncHttpTransport {
    /** The cleartext records the next read returns. */
    @Volatile
    var records: List<JSONObject> = emptyList()

    /** The `meta/global` payload the write gate reads; null refuses every bookmark write. */
    @Volatile
    var metaGlobal: String? = null

    /**
     * When true, a bookmark POST is applied: every record's payload is
     * decrypted into [records] and the ids are reported as stored. When
     * false a POST is a test bug and answers 500.
     */
    @Volatile
    var acceptsWrites = false

    /**
     * When true, every `bookmarks` read answers 500: a write and its recovery
     * read both fail offline.
     */
    @Volatile
    var failBookmarkReads = false

    /** Runs before each `bookmarks` read; a test parks one here. */
    @Volatile
    var beforeBookmarkRead: (() -> Unit)? = null

    @Volatile
    var bookmarkReads = 0
        private set

    @Volatile
    var bookmarkPosts = 0
        private set

    override fun execute(request: SyncHttpRequest): SyncHttpResponse {
        // A read hook runs outside the server lock: a test parks a read here,
        // and the requests it needs meanwhile must not block behind it.
        if (request.method != "POST" && request.url.path.endsWith("/storage/bookmarks")) {
            beforeBookmarkRead?.invoke()
        }
        return synchronized(this) { respond(request) }
    }

    private fun respond(request: SyncHttpRequest): SyncHttpResponse {
        val host = request.url.host
        val path = request.url.path
        fun json(body: Any, status: Int = 200) = SyncHttpResponse(
            status,
            mapOf("x-last-modified" to "1.00"),
            body.toString().toByteArray(Charsets.UTF_8),
        )
        return when {
            host == "oauth.accounts.firefox.com" || path.endsWith("/oauth/token") ->
                json(JSONObject().put("access_token", "access"))
            path.endsWith("/account/scoped-key-data") ->
                json(
                    JSONObject().put(
                        "https://identity.mozilla.com/apps/oldsync",
                        JSONObject().put("keyRotationTimestamp", 0),
                    ),
                )
            host == "token.services.mozilla.com" ->
                json(
                    JSONObject()
                        .put("uid", "0")
                        .put("api_endpoint", "https://sync.example.com/1.0/sync/1.5")
                        .put("id", "hawk-id")
                        .put("key", "hawk-key")
                        .put("duration", 3600),
                )
            host != "sync.example.com" -> SyncHttpResponse(404, emptyMap(), ByteArray(0))
            path.endsWith("/storage/crypto/keys") -> json(keysRecord())
            path.endsWith("/storage/meta/global") -> metaGlobal
                ?.let { payload -> json(JSONObject().put("id", "global").put("payload", payload)) }
                ?: json(JSONArray())
            path.endsWith("/storage/bookmarks") -> when (request.method) {
                "POST" -> {
                    bookmarkPosts++
                    if (!acceptsWrites) SyncHttpResponse(500, emptyMap(), ByteArray(0)) else applyPost(request)
                }
                else -> {
                    bookmarkReads++
                    if (failBookmarkReads) {
                        SyncHttpResponse(500, emptyMap(), ByteArray(0))
                    } else {
                        json(page())
                    }
                }
            }
            else -> json(JSONArray())
        }
    }

    private fun page(): JSONArray {
        val current = records
        return JSONArray().apply {
            for (record in current) {
                put(
                    JSONObject()
                        .put("id", record.optString("id"))
                        .put(
                            "payload",
                            SyncCrypto.encryptBSO(record.toString().toByteArray(Charsets.UTF_8), keys),
                        ),
                )
            }
        }
    }

    /** One accepted POST: decrypt every payload into [records] and report the ids. */
    private fun applyPost(request: SyncHttpRequest): SyncHttpResponse {
        val body = request.body?.let { String(it, Charsets.UTF_8) }
        val array = body?.let { JSONArray(it) } ?: JSONArray()
        val stored = mutableListOf<String>()
        val current = records.toMutableList()
        for (index in 0 until array.length()) {
            val record = array.optJSONObject(index) ?: continue
            val id = record.optString("id")
            val payload = record.optString("payload")
            if (id.isEmpty() || payload.isEmpty()) continue
            val cleartext = JSONObject(
                SyncCrypto.decryptBSO(payload, keys).toString(Charsets.UTF_8),
            )
            current.removeAll { it.optString("id") == id }
            current += cleartext
            stored += id
        }
        records = current
        return SyncHttpResponse(
            200,
            mapOf("x-last-modified" to "2.00"),
            JSONObject().put("success", JSONArray(stored)).toString().toByteArray(Charsets.UTF_8),
        )
    }

    private fun keysRecord(): JSONObject {
        val bundle = JSONObject()
            .put("default", JSONArray().put(b64(keys.encryptionKey)).put(b64(keys.hmacKey)))
            .put("collections", JSONObject())
        val payload = SyncCrypto.encryptBSO(
            bundle.toString().toByteArray(Charsets.UTF_8),
            SyncCrypto.syncKeyBundle(kB),
        )
        return JSONObject().put("id", "keys").put("payload", payload)
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
}

/** Preferences a test account lives in: nothing reaches the device keystore. */
internal class TestAccountPrefs : AccountStore.AccountPrefsStore {
    private val values = mutableMapOf<String, String>()

    override fun read(key: String): String? = values[key]

    override fun write(key: String, value: String): Boolean {
        values[key] = value
        return true
    }

    override fun remove(key: String) {
        values.remove(key)
    }
}

/** A legacy plaintext store with nothing in it. */
internal object NoPlainAccountStore : AccountStore.LegacyPlainStore {
    override fun read(key: String): String? = null

    override fun delete() {}
}

/**
 * Signs [context] in against [server] with a fixed test account. The caller
 * restores the account state afterwards (`resetForTests` plus
 * `restoreDefaultFactoriesForTests`).
 */
internal fun signInForTests(context: Context, server: SyncHttpTransport) {
    val prefs = TestAccountPrefs()
    AccountStore.secureStoreFactory = { prefs }
    AccountStore.legacyStoreFactory = { NoPlainAccountStore }
    AccountStore.authTransport = server
    AccountStore.syncTransport = server
    AccountStore.save(
        context,
        AccountStore.AccountSnapshot(
            email = "sync@example.com",
            uid = "uid-1",
            sessionTokenHex = "01".repeat(32),
            kBHex = "ab".repeat(32),
        ),
    )
}

/** The kB a test account signed in with [signInForTests] encrypts its Sync keys with. */
internal val testAccountKb: ByteArray
    get() = ByteArray(32) { 0xAB.toByte() }

/** The storage keys [BookmarkSyncTestServer] encrypts its collection with. */
internal fun testStorageKeys() = SyncCrypto.KeyBundle(ByteArray(32) { 0x11 }, ByteArray(32) { 0x22 })

/**
 * The storage the bookmark stores use: a files dir and one in-memory
 * preferences file, so a test never touches the app's data.
 */
internal class TestFilesContext(private val dir: File) : ContextWrapper(null) {
    private val prefs = TestPreferences()

    override fun getApplicationContext(): Context = this

    override fun getFilesDir(): File = dir

    override fun getNoBackupFilesDir(): File = dir

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
}

/** Preferences held in memory: every name is the same file, which is enough here. */
internal class TestPreferences : SharedPreferences {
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

    override fun edit(): SharedPreferences.Editor = TestPreferencesEditor(values)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

private class TestPreferencesEditor(private val values: MutableMap<String, Any?>) :
    SharedPreferences.Editor {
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
