package de.kjell.zencompanion.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.kjell.zencompanion.sync.FxAClient
import de.kjell.zencompanion.sync.FxACrypto
import de.kjell.zencompanion.sync.SyncClient
import de.kjell.zencompanion.sync.SyncError
import de.kjell.zencompanion.sync.SyncHttpTransport
import de.kjell.zencompanion.sync.TokenServerCreds
import de.kjell.zencompanion.sync.UrlConnectionTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.KeyStore

/**
 * Port of `Shared/AccountStore.swift`. Secrets live exclusively in
 * EncryptedSharedPreferences backed by the Android Keystore — the Android
 * equivalent of Keychain `AfterFirstUnlockThisDeviceOnly`. Token-server
 * credentials stay memory-only and refresh 45s before expiry.
 *
 * Plaintext SharedPreferences are never written. A legacy
 * `zen_secure_prefs_plain.xml` is imported once into the encrypted store and
 * deleted immediately; if the secure store is unavailable it is deleted just
 * the same and only held in memory for the current process.
 */
object AccountStore {
    const val PREFS_NAME = "zen_secure_prefs"
    private const val LEGACY_PREFS_NAME = "zen_secure_prefs_plain"
    private const val KEY_ACCOUNT = "fxa"

    /** Test seam over the encrypted preferences. */
    internal interface AccountPrefsStore {
        fun read(key: String): String?
        fun write(key: String, value: String): Boolean
        fun remove(key: String)
    }

    /** Test seam over the legacy plaintext preferences. */
    internal interface LegacyPlainStore {
        fun read(key: String): String?
        fun delete()
    }

    private class SharedPrefsStore(private val prefs: SharedPreferences) : AccountPrefsStore {
        override fun read(key: String): String? = prefs.getString(key, null)

        override fun write(key: String, value: String): Boolean =
            prefs.edit().putString(key, value).commit()

        override fun remove(key: String) {
            prefs.edit().remove(key).commit()
        }
    }

    private class PlainLegacyStore(private val context: Context) : LegacyPlainStore {
        private fun prefs(): SharedPreferences =
            context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)

        override fun read(key: String): String? = prefs().getString(key, null)

        override fun delete() {
            runCatching { context.deleteSharedPreferences(LEGACY_PREFS_NAME) }
            runCatching { legacyPrefsFile(context).delete() }
        }
    }

    /** Injectable factories; production defaults resolve the real stores. */
    internal var secureStoreFactory: (Context) -> AccountPrefsStore? = { securePrefsOrNull(it) }
    internal var legacyStoreFactory: (Context) -> LegacyPlainStore = { PlainLegacyStore(it) }

    /** Injectable FxA/token-server transport: 30s read timeout as before stage 2a. */
    internal var authTransport: SyncHttpTransport = UrlConnectionTransport(readTimeoutMs = 30_000)

    /** Injectable Sync storage transport: 60s read timeout as before stage 2a. */
    internal var syncTransport: SyncHttpTransport = UrlConnectionTransport()

    @Volatile
    private var cachedSnapshot: AccountSnapshot? = null

    @Volatile
    private var cachedCreds: TokenServerCreds? = null

    /**
     * Bumped by [save] and [clear]. Work that started under an older
     * generation (a credential fetch, a refresh) must not publish its result,
     * so a sign-out can't be undone by a request that was already in flight.
     */
    private var generation = 0

    @Volatile
    private var secureStore: AccountPrefsStore? = null

    @Volatile
    private var secureStoreResolved = false

    private val credsMutex = Mutex()

    class AccountSnapshot(
        val email: String,
        val uid: String,
        val sessionTokenHex: String,
        val kBHex: String,
        val isDemo: Boolean = false,
    ) {
        fun toJSON(): JSONObject = JSONObject()
            .put("email", email)
            .put("uid", uid)
            .put("sessionTokenHex", sessionTokenHex)
            .put("kBHex", kBHex)
            .put("isDemo", isDemo)

        companion object {
            fun fromJSON(obj: JSONObject): AccountSnapshot? = runCatching {
                val email = obj.getString("email")
                val uid = obj.getString("uid")
                val sessionTokenHex = obj.getString("sessionTokenHex")
                val kBHex = obj.getString("kBHex")
                val isDemo = obj.optBoolean("isDemo", false)
                AccountSnapshot(email, uid, sessionTokenHex, kBHex, isDemo)
            }.getOrNull()
        }
    }

    /**
     * Clears all in-memory state to simulate a fresh process. Injected test
     * factories are intentionally kept so their backing stores stay reachable.
     */
    internal fun resetForTests() {
        synchronized(this) {
            secureStore = null
            secureStoreResolved = false
            cachedSnapshot = null
            cachedCreds = null
        }
    }

    /**
     * Restores the production store factories. Test classes that inject fakes
     * must call this in tearDown so state cannot leak into other test classes.
     */
    internal fun restoreDefaultFactoriesForTests() {
        secureStoreFactory = { securePrefsOrNull(it) }
        legacyStoreFactory = { PlainLegacyStore(it) }
    }

    private fun securePrefs(context: Context): AccountPrefsStore? {
        secureStore?.let { return it }
        synchronized(this) {
            secureStore?.let { return it }
            if (secureStoreResolved) return null
            secureStoreResolved = true
            val store = runCatching { secureStoreFactory(context) }.getOrNull()
            secureStore = store
            return store
        }
    }

    private fun legacyStore(context: Context): LegacyPlainStore =
        runCatching { legacyStoreFactory(context) }.getOrElse { PlainLegacyStore(context) }

    /**
     * Fail-soft on broken device keystores (seen on old API 26-28 devices):
     * deletes the unrecoverable prefs file and master key once and retries; if
     * it still fails, logs once and disables secure storage. Plaintext
     * preferences are never used as a fallback.
     */
    private fun securePrefsOrNull(context: Context): AccountPrefsStore? {
        runCatching { SharedPrefsStore(encryptedPrefs(context)) }.getOrNull()?.let { return it }

        runCatching { prefsFile(context).delete() }
        runCatching { deleteMasterKeyAlias() }

        runCatching { SharedPrefsStore(encryptedPrefs(context)) }.getOrNull()?.let { return it }

        android.util.Log.e(
            "AccountStore",
            "EncryptedSharedPreferences unavailable; secure account storage disabled",
        )
        return null
    }

    private fun encryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private fun deleteMasterKeyAlias() {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        if (keyStore.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) {
            keyStore.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
        }
    }

    private fun prefsFile(context: Context): File =
        File(context.applicationInfo.dataDir, "shared_prefs/$PREFS_NAME.xml")

    private fun legacyPrefsFile(context: Context): File =
        File(context.applicationInfo.dataDir, "shared_prefs/$LEGACY_PREFS_NAME.xml")

    /**
     * Persists to the encrypted store; never touches the legacy plain store.
     * Throws [SyncError.StorageUnavailable] when the secret cannot be written,
     * mirroring `AccountStore.save` on iOS.
     */
    fun save(context: Context, snapshot: AccountSnapshot) {
        val store = securePrefs(context)
        if (store == null) {
            android.util.Log.e("AccountStore", "Secure storage unavailable; account not persisted")
            throw SyncError.StorageUnavailable
        }
        val persisted = runCatching {
            store.write(KEY_ACCOUNT, snapshot.toJSON().toString())
        }.getOrDefault(false)
        if (!persisted) {
            android.util.Log.e("AccountStore", "Failed to persist account snapshot")
            throw SyncError.StorageUnavailable
        }
        synchronized(this) {
            generation++
            cachedCreds = null
            cachedSnapshot = snapshot
        }
    }

    fun load(context: Context): AccountSnapshot? {
        cachedSnapshot?.let { return it }
        // A clear() that runs while this read is on disk wins: the read must
        // not cache (or return) the account that was just signed out.
        val started = synchronized(this) { generation }

        val store = securePrefs(context)
        if (store != null) {
            val raw = runCatching { store.read(KEY_ACCOUNT) }.getOrNull()
            if (raw != null) {
                val snapshot = decode(raw) ?: return null
                if (!cacheIfCurrent(snapshot, started)) return null
                runCatching { legacyStore(context).delete() }
                return snapshot
            }
            return migrateLegacy(context, store, started)
        }

        // Secure storage unavailable: keep the plaintext snapshot in memory for
        // this process only, delete the file immediately and never persist it.
        val legacy = legacyStore(context)
        val raw = runCatching { legacy.read(KEY_ACCOUNT) }.getOrNull()
        runCatching { legacy.delete() }
        val snapshot = raw?.let(::decode) ?: return null
        if (!cacheIfCurrent(snapshot, started)) return null
        return snapshot
    }

    /**
     * Like [load], but a storage read or decode failure throws
     * [SyncError.StorageUnavailable] instead of reading as signed out. Only a
     * confirmed absent account answers null. Send Tab's drain uses it, so a
     * keystore hiccup cannot drop another account's arrivals.
     */
    internal fun loadStrict(context: Context): AccountSnapshot? {
        cachedSnapshot?.let { return it }
        val started = synchronized(this) { generation }
        val store = securePrefs(context) ?: return load(context)
        val raw = try {
            store.read(KEY_ACCOUNT)
        } catch (_: Exception) {
            throw SyncError.StorageUnavailable
        }
        if (raw == null) {
            // No key in the secure store: the one-time legacy import may still
            // find one, exactly as [load] does.
            return migrateLegacy(context, store, started)
        }
        val snapshot = decode(raw) ?: throw SyncError.StorageUnavailable
        if (!cacheIfCurrent(snapshot, started)) return null
        runCatching { legacyStore(context).delete() }
        return snapshot
    }

    private fun cacheIfCurrent(snapshot: AccountSnapshot, started: Int): Boolean =
        synchronized(this) {
            (generation == started).also { if (it) cachedSnapshot = snapshot }
        }

    /**
     * One-time import of `zen_secure_prefs_plain.xml` into the encrypted
     * store. The plaintext file is deleted whether or not the write succeeds.
     */
    private fun migrateLegacy(context: Context, store: AccountPrefsStore, started: Int): AccountSnapshot? {
        val legacy = legacyStore(context)
        val raw = runCatching { legacy.read(KEY_ACCOUNT) }.getOrNull() ?: return null
        val snapshot = decode(raw) ?: run {
            runCatching { legacy.delete() }
            return null
        }
        val persisted = runCatching {
            store.write(KEY_ACCOUNT, snapshot.toJSON().toString())
        }.getOrDefault(false)
        runCatching { legacy.delete() }
        if (!persisted) return null
        if (!cacheIfCurrent(snapshot, started)) return null
        return snapshot
    }

    private fun decode(raw: String): AccountSnapshot? =
        runCatching { AccountSnapshot.fromJSON(JSONObject(raw)) }.getOrNull()

    fun clear(context: Context) {
        // One critical section with the removal: a load() that starts while
        // this runs waits for it and then reads an empty store, and one that
        // started earlier sees the new generation and caches nothing.
        synchronized(this) {
            generation++
            cachedSnapshot = null
            cachedCreds = null
            // Always remove the persisted key, even when no instance was
            // created in this process yet.
            runCatching { securePrefs(context)?.remove(KEY_ACCOUNT) }
            runCatching { legacyStore(context).delete() }
        }
    }

    /** Persisted truth: reads the encrypted store, not just the memory cache. */
    fun isSignedIn(context: Context): Boolean = load(context) != null

    fun isDemo(context: Context): Boolean = load(context)?.isDemo == true

    /** Re-creates a SyncClient with fresh token-server credentials as needed. */
    suspend fun connect(context: Context): SyncClient = withContext(Dispatchers.IO) {
        // Blocking HttpURLConnection work (FxA credential refresh, crypto/keys
        // fetch) must never run on the caller's Main dispatcher.
        val started = currentGeneration
        val account = load(context)?.takeUnless { it.isDemo } ?: throw SyncError.NotSignedIn
        val kB = FxACrypto.unhex(account.kBHex)

        val existing = credsMutex.withLock { cachedCreds?.takeIf { it.expiresAtMillis > System.currentTimeMillis() + 45_000 } }
        if (existing != null) {
            return@withContext SyncClient(creds = existing, kB = kB, transport = syncTransport)
        }

        val fxa = FxAClient(transport = authTransport)
        val creds = fxa.syncCredentials(sessionToken = account.sessionTokenHex, kB = kB)
        // Signed out, or into another account, while the fetch ran: drop it.
        val published = credsMutex.withLock {
            synchronized(this@AccountStore) {
                (generation == started).also { if (it) cachedCreds = creds }
            }
        }
        if (!published) throw SyncError.NotSignedIn
        SyncClient(creds = creds, kB = kB, transport = syncTransport)
    }

    /**
     * Runs [operation] with a connected client. When the storage server rejects
     * the cached token-server credentials (401), they are dropped and the
     * operation runs once more with fresh ones. A 401 rejects its own request
     * before storing any record in it, so re-running one request is safe.
     * The legacy multi-PUT paths (safe-sync off) are the exception: a 401 on a
     * later PUT leaves the earlier ones applied, and the retry cannot tell that
     * apart from a cold call.
     *
     * When a failure proves the stored account session is dead, the app is
     * told via [AppEvents.sessionExpired] so it can sign out and show the
     * sign-in screen instead of a passive error line.
     */
    suspend fun <T> withClient(context: Context, operation: suspend (SyncClient) -> T): T {
        val generation = currentGeneration
        return try {
            try {
                operation(connect(context))
            } catch (_: SyncError.Unauthorized) {
                invalidateCreds()
                operation(connect(context))
            }
        } catch (e: Throwable) {
            reportIfSessionInvalid(e, generation)
            throw e
        }
    }

    /**
     * Runs [operation] with a connected client and a credential renewal
     * function. A 401 in the middle of a semantic edit renews the credentials
     * and retries only the failed request: the operation itself is never
     * replayed, so a bookmark add or delete keeps its edit id, its partial
     * `previous` result and its POST retry budget (SPEC §7.6 rule 1).
     */
    suspend fun <T> withRenewingClient(
        context: Context,
        operation: suspend (client: SyncClient, renew: suspend () -> SyncClient) -> T,
    ): T {
        val generation = currentGeneration
        return try {
            val renew: suspend () -> SyncClient = {
                invalidateCreds()
                connect(context)
            }
            operation(connect(context), renew)
        } catch (e: Throwable) {
            reportIfSessionInvalid(e, generation)
            throw e
        }
    }

    /**
     * A rejection only counts for the sign-in that made the request. Signing
     * out revokes the session itself, so a request still in flight can come
     * back rejected after the user left or signed in again.
     */
    private fun reportIfSessionInvalid(error: Throwable, generation: Int) {
        if ((error as? SyncError)?.isSessionInvalid != true || !isCurrent(generation)) return
        android.util.Log.e("AccountStore", "Account session rejected; signing out")
        AppEvents.emitSessionExpired()
    }

    /** The current sign-in generation; pass it to [isCurrent] after async work. */
    val currentGeneration: Int
        get() = synchronized(this) { generation }

    /** False once the user signed out or switched accounts since [generation]. */
    fun isCurrent(generation: Int): Boolean = currentGeneration == generation

    fun invalidateCreds() {
        synchronized(this) { cachedCreds = null }
    }
}
