package de.kjell.zencompanion.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.kjell.zencompanion.data.AccountStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Send Tab, behind a small interface so the UI (and demo mode) can swap in a
 * stand-in. Nothing here touches the account, kB, or the Sync token flow: it
 * only borrows the existing session token for `/account/device` calls.
 */
interface SendTabProvider {
    /** Registers this device once per session and again daily; otherwise no-op. */
    suspend fun registerIfNeeded()

    /** The account's other devices that can receive tabs, most recent first. */
    suspend fun devices(): List<SendTabDevice>

    /** Sends one tab to [to]. */
    suspend fun send(url: String, title: String, to: SendTabDevice)

    /** Polls the command stream and appends anything received to the inbox. */
    suspend fun receive()

    /** Returns the received tabs and clears them, for the poll that asked. */
    suspend fun drainInbox(sessionHash: String?): List<ReceivedTab>

    /** Hash of the session a poll would run for now; null when signed out. */
    suspend fun currentSessionHash(): String?

    /**
     * Forgets what belongs to the session that signed out. Pass its hash as
     * [sessionHash]; a record another sign-in completed in the meantime is
     * left alone. Null clears everything.
     */
    suspend fun reset(sessionHash: String?)
}

/** Hash of a session token, as the Send Tab service stores and compares it. */
fun sendTabSessionHash(sessionTokenHex: String): String =
    FxACrypto.hex(FxACrypto.sha256(sessionTokenHex.toByteArray(Charsets.UTF_8)))

/** The account details Send Tab needs; [isDemo] accounts have no network. */
internal data class SendTabAccount(val sessionTokenHex: String, val kBHex: String)

/** One JSON blob of Send Tab state, written atomically. */
internal interface SendTabStateStore {
    fun load(): String?
    fun save(json: String)
    fun clear()
}

/**
 * The real Send Tab implementation, driven by Firefox Account device commands.
 *
 * - Registers this app as a device and publishes its send-tab keys, sealed
 *   with the account Sync key, under the `open-uri` command.
 * - Sends by opening the target device's published keys and encrypting the tab
 *   for it (Web Push aes128gcm), then asking the account server to deliver it.
 * - Receives by polling the command stream; there are no Mozilla push
 *   credentials, so tabs are collected when the app next asks.
 *
 * A single [Mutex] serialises every entry point, so two concurrent
 * [receive] calls cannot both deliver the same command, and a registration
 * cannot race a poll.
 */
class SendTabService internal constructor(
    private val store: SendTabStateStore,
    private val account: () -> SendTabAccount?,
    /** Read fresh for the drain's owner check: a storage failure throws. */
    private val liveAccount: () -> SendTabAccount? = account,
    transport: SyncHttpTransport = UrlConnectionTransport(readTimeoutMs = 30_000),
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) : SendTabProvider {
    private val client = FxAClient(transport)
    private val mutex = Mutex()

    override suspend fun registerIfNeeded() = mutex.withLock {
        registerLocked(requireAccount())
    }

    override suspend fun devices(): List<SendTabDevice> = mutex.withLock {
        val account = requireAccount()
        registerLocked(account)
        fetchDevices(account)
    }

    override suspend fun send(url: String, title: String, to: SendTabDevice) = mutex.withLock {
        val account = requireAccount()
        // Sent from a registered device, so the other end can name the source.
        registerLocked(account)
        val kB = FxACrypto.unhex(account.kBHex)
        val keys = SendTabProtocol.parseKeysBlob(to.keysBlob, kB)
        val payload = SendTabProtocol.buildPayload(
            url = url,
            title = title,
            flowId = SendTabProtocol.randomId(random),
            streamId = SendTabProtocol.randomId(random),
        )
        val encrypted = WebPushEce.encrypt(payload, keys.publicKey, keys.authSecret)
        val body = JSONObject()
            .put("command", SendTabProtocol.COMMAND)
            .put("target", to.id)
            .put("payload", JSONObject().put("encrypted", base64url(encrypted)))
        client.deviceApi("account/devices/invoke_command", "POST", body, account.sessionTokenHex)
        Unit
    }

    override suspend fun receive() = mutex.withLock {
        val account = requireAccount()
        val session = hashOf(account)
        registerLocked(account)
        pollCommands(account, session)
    }

    override suspend fun drainInbox(sessionHash: String?): List<ReceivedTab> = mutex.withLock {
        val state = loadState() ?: return@withLock emptyList<ReceivedTab>()
        // A failed account read is not a sign-out: the inbox and the cursor
        // stay as they are, waiting for the next poll to answer.
        val live = try {
            liveAccount()?.let(::hashOf)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withLock emptyList<ReceivedTab>()
        }
        // A batch belongs to the poll that started it. Signed out, no poll can
        // claim it and the stale inbox is dropped as before; with a live
        // account it stays for that account's own poll.
        if (sessionHash == null) {
            if (live == null && state.inbox.isNotEmpty()) {
                state.inbox.clear()
                saveState(state)
            }
            return@withLock emptyList<ReceivedTab>()
        }
        // The session that asked is gone: its tabs are not another session's
        // to open, so the inbox is left exactly as it is.
        if (live != sessionHash) return@withLock emptyList<ReceivedTab>()
        // Tabs belong to the account that received them: an inbox written for
        // a session that is gone is dropped instead of opened.
        if (state.sessionHash != sessionHash) {
            if (state.inbox.isNotEmpty()) {
                state.inbox.clear()
                saveState(state)
            }
            return@withLock emptyList<ReceivedTab>()
        }
        if (state.inbox.isEmpty()) return@withLock emptyList<ReceivedTab>()
        val drained = state.inbox.toList()
        state.inbox.clear()
        saveState(state)
        drained
    }

    override suspend fun currentSessionHash(): String? = mutex.withLock {
        account()?.let(::hashOf)
    }

    override suspend fun reset(sessionHash: String?) = mutex.withLock {
        if (sessionHash != null) {
            val owner = loadState()?.sessionHash
            // A record another sign-in already completed is not the departing
            // session's to clear. An unowned one may be its own registration,
            // interrupted before it finished, so that still goes.
            if (owner != null && owner != sessionHash) return@withLock
        }
        store.clear()
    }

    // MARK: - Registration

    private suspend fun registerLocked(account: SendTabAccount) {
        val kB = FxACrypto.unhex(account.kBHex)
        val kid = SendTabProtocol.kid(kB)
        val sessionHash = hashOf(account)

        val stored = loadState()
        val state = stored ?: SendTabState()
        val newSession = state.sessionHash != sessionHash
        if (newSession) {
            // A new session is a new device: the old record, its command
            // position and its unread tabs belong to the previous one.
            state.deviceId = null
            state.lastIndex = 0
            state.inbox.clear()
        }
        val missingKeys = state.privateKey == null || state.publicKey == null || state.authSecret == null
        if (missingKeys) {
            val (privateKey, publicKey) = WebPushEce.generateKeyPair()
            state.privateKey = privateKey
            state.publicKey = publicKey
            state.authSecret = ByteArray(16).also { random.nextBytes(it) }
        }
        val generatedKeys = missingKeys
        val upToDate = stored != null && !newSession && !missingKeys &&
            state.deviceId != null &&
            state.kidHex == kid &&
            clock() - state.registeredAtMillis < REGISTER_INTERVAL_MS
        if (upToDate) return
        // The keys need a home across the request: a later registration for the
        // same session has to publish the same ones. A record that was missing
        // part of them gets the new set written down before the POST, marked
        // as not yet published: if the POST fails, the next attempt must not
        // read the old timestamp as "up to date" and leave the server on
        // other keys.
        if (generatedKeys) state.registeredAtMillis = 0
        if (stored == null || generatedKeys) saveState(state)

        val publicKey = state.publicKey ?: return
        val authSecret = state.authSecret ?: return
        val blob = SendTabProtocol.buildKeysBlob(publicKey, authSecret, kB)
        val body = JSONObject()
            .put("name", DEVICE_NAME)
            .put("type", "mobile")
            .put("availableCommands", JSONObject().put(SendTabProtocol.COMMAND, blob))
        state.deviceId?.let { body.put("id", it) }

        val response = try {
            client.deviceApi("account/device", "POST", body, account.sessionTokenHex)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FxAClient.DeviceException) {
            when (e.errno) {
                // errno 123: the record this app saved is gone from the
                // account. The session may own one created elsewhere, or none.
                FxAClient.DeviceException.UNKNOWN_DEVICE -> {
                    val current = currentDeviceId(account)
                    if (current != null) {
                        body.put("id", current)
                        client.deviceApi("account/device", "POST", body, account.sessionTokenHex)
                    } else {
                        // A new device reads a new command stream, so the
                        // stored index no longer applies. The inbox is untouched.
                        body.remove("id")
                        client.deviceApi("account/device", "POST", body, account.sessionTokenHex)
                    }
                }
                // errno 124: the session already owns a device record, e.g. a
                // create whose response was lost, so we hold keys but no id.
                // Adopt the record and publish the retained keys by updating it.
                FxAClient.DeviceException.DEVICE_SESSION_CONFLICT -> {
                    val current = currentDeviceId(account) ?: throw e
                    body.put("id", current)
                    client.deviceApi("account/device", "POST", body, account.sessionTokenHex)
                }
                else -> throw e
            }
        }
        val id = (response as? JSONObject)?.optString("id")?.takeIf { it.isNotEmpty() }
            ?: throw SendTabException.Server("The account didn't accept this device.")

        // Another caller may have registered or polled while the request was
        // in flight, and sign-out may have cleared everything: merge into the
        // state stored now, and only while the same session is signed in.
        val live = account() ?: return
        if (hashOf(live) != sessionHash) return
        val merged = loadState() ?: state
        if (merged.sessionHash != sessionHash) {
            // The stored record belongs to a session that is gone.
            merged.lastIndex = 0
            merged.inbox.clear()
        }
        // The record about to be committed carries the keys this request
        // published. A record that was missing part of them (an old or torn
        // write) must not keep dropping them on the floor.
        if (generatedKeys) {
            merged.privateKey = state.privateKey
            merged.publicKey = state.publicKey
            merged.authSecret = state.authSecret
        }
        val previousDeviceId = merged.deviceId
        merged.deviceId = id
        merged.sessionHash = sessionHash
        merged.kidHex = kid
        merged.registeredAtMillis = clock()
        // Another device id reads another command stream, however it was
        // reached (a fresh create or adopting one through recovery), so the
        // stored position no longer applies. The same id keeps its cursor.
        if (previousDeviceId != id) merged.lastIndex = 0
        saveState(merged)
    }

    /** The record the account keeps for this session, if any. */
    private suspend fun currentDeviceId(account: SendTabAccount): String? {
        // A lookup that fails is not "no device": the caller must keep what it
        // saved instead of creating a second device, so errors propagate.
        // Only a list that arrived without a current device answers null.
        val list = client.deviceApi("account/devices", "GET", null, account.sessionTokenHex) as? JSONArray
            ?: throw SendTabException.Server("The account's device list couldn't be read.")
        for (i in 0 until list.length()) {
            val device = list.optJSONObject(i) ?: continue
            if (device.optBoolean("isCurrentDevice", false)) {
                // A JSON null id is not an id: a list this app cannot read is
                // an error, never "no device".
                val id = device.opt("id") as? String
                return id?.takeIf { it.isNotEmpty() }
                    ?: throw SendTabException.Server("The account's device list couldn't be read.")
            }
        }
        return null
    }

    // MARK: - Device list

    private suspend fun fetchDevices(account: SendTabAccount): List<SendTabDevice> {
        val list = client.deviceApi("account/devices", "GET", null, account.sessionTokenHex) as? JSONArray
            ?: return emptyList()
        val devices = mutableListOf<Pair<Long, SendTabDevice>>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optBoolean("isCurrentDevice", false)) continue
            val id = item.optString("id").takeIf { it.isNotEmpty() } ?: continue
            val commands = item.optJSONObject("availableCommands") ?: continue
            val blob = commands.optString(SendTabProtocol.COMMAND).takeIf { it.isNotEmpty() } ?: continue
            devices.add(
                item.optLong("lastAccessTime", 0) to SendTabDevice(
                    id = id,
                    name = item.optString("name").takeIf { it.isNotEmpty() } ?: "Device",
                    // The account names the kind itself; a device that doesn't
                    // say stays unstated rather than being called a desktop.
                    type = item.optString("type"),
                    keysBlob = blob,
                ),
            )
        }
        return devices.sortedByDescending { it.first }.map { it.second }
    }

    // MARK: - Receiving

    private suspend fun pollCommands(account: SendTabAccount, sessionHash: String) {
        var pages = 0
        var names: Map<String, String>? = null
        while (pages < MAX_POLL_PAGES) {
            var state = loadState() ?: return
            if (state.sessionHash != sessionHash) return
            if (state.privateKey == null || state.publicKey == null || state.authSecret == null) return
            // The page belongs to the device the poll started for: a
            // registration that replaced it in the meantime reads another
            // command stream, so this answer is no longer ours to apply.
            val polledForDevice = state.deviceId
            val response = client.deviceApi(
                "account/device/commands?index=${state.lastIndex + 1}",
                "GET",
                null,
                account.sessionTokenHex,
            )
            val body = response as? JSONObject ?: return
            val messages = SendTabProtocol.parseMessages(body)
            if (messages.isNotEmpty()) {
                val senderNames = names ?: deviceNames(account).also { names = it }
                // Re-read after the network awaits: a save that landed while the
                // request was in flight must not be overwritten, and nothing
                // lands once the account that asked is gone or replaced.
                state = loadState() ?: return
                if (state.sessionHash != sessionHash) return
                if (state.deviceId != polledForDevice) return
                if (account()?.let(::hashOf) != sessionHash) return
                val privateKey = state.privateKey ?: return
                val publicKey = state.publicKey ?: return
                val authSecret = state.authSecret ?: return
                val outcome = SendTabProtocol.mergeMessages(
                    lastIndex = state.lastIndex,
                    messages = messages,
                    decrypt = { encrypted ->
                        runCatching { WebPushEce.decrypt(encrypted, privateKey, publicKey, authSecret) }.getOrNull()
                    },
                    senderName = { sender -> sender?.let { senderNames[it] } },
                )
                // Index and inbox land in one write: nothing is lost if the
                // app dies before the UI drains it.
                state.lastIndex = outcome.lastIndex
                state.inbox.addAll(outcome.tabs)
                saveState(state)
            }
            if (body.optBoolean("last", true)) return
            pages++
        }
    }

    /** id → name of every device on the account, for "from" labels. */
    private suspend fun deviceNames(account: SendTabAccount): Map<String, String> {
        val list = try {
            client.deviceApi("account/devices", "GET", null, account.sessionTokenHex) as? JSONArray
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return emptyMap()
        val names = mutableMapOf<String, String>()
        for (i in 0 until list.length()) {
            val device = list.optJSONObject(i) ?: continue
            val id = device.optString("id").takeIf { it.isNotEmpty() } ?: continue
            val name = device.optString("name").takeIf { it.isNotEmpty() } ?: continue
            names[id] = name
        }
        return names
    }

    // MARK: - Plumbing

    private fun requireAccount(): SendTabAccount =
        account() ?: throw SendTabException.NotSignedIn

    /** Hash of the session token that would register this device. */
    private fun hashOf(account: SendTabAccount): String =
        sendTabSessionHash(account.sessionTokenHex)

    private fun loadState(): SendTabState? = store.load()?.let(SendTabState::fromJSON)

    private fun saveState(state: SendTabState) {
        store.save(state.toJSON().toString())
    }

    companion object {
        const val DEVICE_NAME = "Tara Browser on Android"
        private const val REGISTER_INTERVAL_MS = 24L * 60 * 60 * 1000
        private const val MAX_POLL_PAGES = 10

        /** Production wiring: the account's existing session plus encrypted prefs. */
        fun create(context: Context): SendTabProvider {
            val app = context.applicationContext
            fun loadAccount(): SendTabAccount? =
                AccountStore.load(app)
                    ?.takeUnless { it.isDemo }
                    ?.let { SendTabAccount(sessionTokenHex = it.sessionTokenHex, kBHex = it.kBHex) }
            return SendTabService(
                store = PrefsSendTabStateStore.open(app),
                account = ::loadAccount,
                // The drain must tell "signed out" from "storage failed":
                // only the former may drop the inbox.
                liveAccount = {
                    AccountStore.loadStrict(app)
                        ?.takeUnless { it.isDemo }
                        ?.let { SendTabAccount(sessionTokenHex = it.sessionTokenHex, kBHex = it.kBHex) }
                },
            )
        }
    }
}

/**
 * Send Tab state in its own `EncryptedSharedPreferences` file, written with
 * `commit()` so an index advance and its inbox are one durable write.
 */
internal class PrefsSendTabStateStore(private val prefs: SharedPreferences) : SendTabStateStore {
    override fun load(): String? = runCatching { prefs.getString(KEY, null) }.getOrNull()

    override fun save(json: String) {
        val written = runCatching { prefs.edit().putString(KEY, json).commit() }.getOrDefault(false)
        if (!written) throw SendTabException.Storage
    }

    override fun clear() {
        runCatching { prefs.edit().remove(KEY).commit() }
    }

    companion object {
        const val PREFS_NAME = "send_tab"
        private const val KEY = "state"

        fun open(context: Context): SendTabStateStore {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return PrefsSendTabStateStore(
                EncryptedSharedPreferences.create(
                    context,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                ),
            )
        }
    }
}

/** In-memory store for tests and for a build without secure storage. */
internal class MemorySendTabStateStore : SendTabStateStore {
    var data: String? = null

    override fun load(): String? = data

    override fun save(json: String) {
        data = json
    }

    override fun clear() {
        data = null
    }
}
