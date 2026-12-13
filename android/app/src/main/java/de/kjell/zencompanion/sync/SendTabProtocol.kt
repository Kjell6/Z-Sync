package de.kjell.zencompanion.sync

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64

/**
 * User-facing Send Tab failures. Messages are short English sentences the UI
 * can show as-is.
 */
sealed class SendTabException(message: String) : Exception(message) {
    object NotSignedIn : SendTabException("Sign in with your Mozilla account to send tabs.")
    object NoDevices : SendTabException(
        "No other device can receive tabs yet. Open Firefox or Tara Browser on it once, then try again.",
    )
    object DeviceNeedsReconnect : SendTabException(
        "That device's keys can't be read. Open Firefox or Tara Browser on it once, then try again.",
    )
    object Storage : SendTabException("Send Tab couldn't save its state on this device.")
    class Server(message: String) : SendTabException(message)
}

/** A device on the Mozilla account that can receive tabs. */
data class SendTabDevice(
    val id: String,
    val name: String,
    /** "desktop", "mobile", "tablet", … as the device reports itself. */
    val type: String,
    /** The device's send-tab keys, as published (sealed with the account key). */
    val keysBlob: String,
)

/** A tab another device sent here. */
data class ReceivedTab(
    val url: String,
    val title: String?,
    val fromDeviceName: String?,
    /** The command index the tab arrived under, used for de-duplication. */
    val index: Long,
    /**
     * Firefox can send a tab from one of its private windows. It is never
     * kept: private browsing owns its own WebView profile, and an arrived page
     * has none to open in, so such a tab is dropped before the inbox.
     */
    val isPrivate: Boolean = false,
)

/** This device's send-tab keys, recovered from a published blob. */
internal data class SendTabKeys(val publicKey: ByteArray, val authSecret: ByteArray)

/** The tab carried by one decrypted `open-uri` payload. */
internal data class PayloadTab(val url: String, val title: String?, val isPrivate: Boolean = false)

/** One entry of `GET /account/device/commands`. */
internal data class CommandMessage(
    val index: Long,
    val command: String?,
    val encrypted: String?,
    val sender: String?,
)

/** What one merge of polled messages changed. */
internal data class MergeOutcome(val lastIndex: Long, val tabs: List<ReceivedTab>)

/**
 * Send Tab state: this device's keys, its device record, how far it has read
 * the command stream and the received tabs not yet handed to the UI. It is
 * persisted as one JSON blob so an index advance and its tabs land together.
 */
internal class SendTabState(
    var privateKey: ByteArray? = null,
    var publicKey: ByteArray? = null,
    var authSecret: ByteArray? = null,
    var deviceId: String? = null,
    var sessionHash: String? = null,
    var kidHex: String? = null,
    var registeredAtMillis: Long = 0,
    /** Highest command index already handled; 0 means nothing read yet. */
    var lastIndex: Long = 0,
    val inbox: MutableList<ReceivedTab> = mutableListOf(),
) {
    fun toJSON(): JSONObject {
        val obj = JSONObject()
        privateKey?.let { obj.put("privateKey", base64url(it)) }
        publicKey?.let { obj.put("publicKey", base64url(it)) }
        authSecret?.let { obj.put("authSecret", base64url(it)) }
        deviceId?.let { obj.put("deviceId", it) }
        sessionHash?.let { obj.put("sessionHash", it) }
        kidHex?.let { obj.put("kidHex", it) }
        obj.put("registeredAt", registeredAtMillis)
        obj.put("lastIndex", lastIndex)
        val tabs = JSONArray()
        for (tab in inbox) {
            tabs.put(
                JSONObject()
                    .put("url", tab.url)
                    .put("title", tab.title ?: JSONObject.NULL)
                    .put("fromDeviceName", tab.fromDeviceName ?: JSONObject.NULL)
                    .put("index", tab.index)
                    .put("private", tab.isPrivate),
            )
        }
        obj.put("inbox", tabs)
        return obj
    }

    companion object {
        fun fromJSON(raw: String): SendTabState? = runCatching {
            val obj = JSONObject(raw)
            val inbox = mutableListOf<ReceivedTab>()
            val tabs = obj.optJSONArray("inbox") ?: JSONArray()
            for (i in 0 until tabs.length()) {
                val tab = tabs.optJSONObject(i) ?: continue
                val url = tab.optString("url").takeIf { it.isNotEmpty() } ?: continue
                inbox.add(
                    ReceivedTab(
                        url = url,
                        title = if (tab.isNull("title")) null else tab.optString("title"),
                        fromDeviceName = if (tab.isNull("fromDeviceName")) null else tab.optString("fromDeviceName"),
                        index = tab.optLong("index", 0),
                        isPrivate = tab.optBoolean("private", false),
                    ),
                )
            }
            SendTabState(
                privateKey = obj.optString("privateKey").takeIf { it.isNotEmpty() }?.let(::base64urlOrNull),
                publicKey = obj.optString("publicKey").takeIf { it.isNotEmpty() }?.let(::base64urlOrNull),
                authSecret = obj.optString("authSecret").takeIf { it.isNotEmpty() }?.let(::base64urlOrNull),
                deviceId = obj.optString("deviceId").takeIf { it.isNotEmpty() },
                sessionHash = obj.optString("sessionHash").takeIf { it.isNotEmpty() },
                kidHex = obj.optString("kidHex").takeIf { it.isNotEmpty() },
                registeredAtMillis = obj.optLong("registeredAt", 0),
                lastIndex = obj.optLong("lastIndex", 0),
                inbox = inbox,
            )
        }.getOrNull()
    }
}

/**
 * The wire format of Send Tab, independent of HTTP and storage: keys blobs,
 * payloads, and how polled commands fold into state.
 *
 * Firefox's protocol: our per-device keys are sealed with the account Sync key
 * and published under the `open-uri` command; a sender encrypts the tab for
 * our published P-256 key and delivers it as a command addressed to us.
 */
object SendTabProtocol {
    const val COMMAND = "https://identity.mozilla.com/cmd/open-uri"

    /**
     * Key id of our sealed blobs: lowercase hex of sha256(kB)[0..16], which is
     * the account's client state. Deliberately not the token server's
     * `"<keysChangedAt>-<b64url>"` form — Firefox drops the timestamp here.
     */
    fun kid(kB: ByteArray): String = FxACrypto.hex(FxACrypto.clientStateBytes(kB))

    /** `{"kid", "IV", "hmac", "ciphertext"}` as a JSON string, as Firefox publishes it. */
    fun buildKeysBlob(publicKey: ByteArray, authSecret: ByteArray, kB: ByteArray): String {
        if (authSecret.size != 16) throw WebPushEce.Failure("bad auth secret")
        val plain = JSONObject()
            .put("publicKey", base64url(publicKey))
            .put("authSecret", base64url(authSecret))
            .toString()
            .toByteArray(Charsets.UTF_8)
        val sealed = SyncCrypto.encryptBSO(plain, SyncCrypto.syncKeyBundle(kB))
        return JSONObject(sealed).put("kid", kid(kB)).toString()
    }

    /**
     * Verifies a published blob belongs to this account and opens it. A kid
     * mismatch means the device was sealed with another key: fail typed,
     * never try to guess.
     */
    internal fun parseKeysBlob(blob: String, kB: ByteArray): SendTabKeys {
        val envelope = try {
            JSONObject(blob)
        } catch (_: Exception) {
            throw SendTabException.DeviceNeedsReconnect
        }
        if (envelope.optString("kid").lowercase() != kid(kB)) throw SendTabException.DeviceNeedsReconnect
        val plain = try {
            SyncCrypto.decryptBSO(blob, SyncCrypto.syncKeyBundle(kB))
        } catch (_: Exception) {
            throw SendTabException.DeviceNeedsReconnect
        }
        val obj = try {
            JSONObject(String(plain, Charsets.UTF_8))
        } catch (_: Exception) {
            throw SendTabException.DeviceNeedsReconnect
        }
        val publicKey = base64urlOrNull(obj.optString("publicKey"))
        val authSecret = base64urlOrNull(obj.optString("authSecret"))
        if (publicKey == null || publicKey.size != 65 || authSecret == null || authSecret.size != 16) {
            throw SendTabException.DeviceNeedsReconnect
        }
        return SendTabKeys(publicKey, authSecret)
    }

    /** The plaintext of a send-tab command (before ECE). */
    fun buildPayload(url: String, title: String, flowId: String, streamId: String): ByteArray {
        val entries = JSONArray().put(
            JSONObject()
                .put("title", title)
                .put("url", url)
                .put("private", false),
        )
        return JSONObject()
            .put("entries", entries)
            .put("flowID", flowId)
            .put("streamID", streamId)
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    /**
     * Mozilla's receiver rule: use `entries[current]` when a `current` field
     * points inside the list, otherwise the last entry. Only http(s) links are
     * accepted, so nothing can steer the app into another intent scheme.
     */
    internal fun parsePayload(plaintext: ByteArray): PayloadTab? {
        val obj = try {
            JSONObject(String(plaintext, Charsets.UTF_8))
        } catch (_: Exception) {
            return null
        }
        val entries = obj.optJSONArray("entries") ?: return null
        if (entries.length() == 0) return null
        val current = obj.optInt("current", -1)
        val index = if (current in 0 until entries.length()) current else entries.length() - 1
        val entry = entries.optJSONObject(index) ?: return null
        val url = entry.optString("url").takeIf { it.isNotEmpty() } ?: return null
        val scheme = try {
            java.net.URI(url).scheme?.lowercase()
        } catch (_: Exception) {
            null
        }
        if (scheme != "http" && scheme != "https") return null
        return PayloadTab(
            url = url,
            title = entry.optString("title").takeIf { it.isNotEmpty() },
            isPrivate = entry.optBoolean("private", false),
        )
    }

    /** 12 random alphanumerics, as Firefox's flowID/streamID. */
    fun randomId(random: SecureRandom = SecureRandom()): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val out = StringBuilder(12)
        repeat(12) { out.append(alphabet[random.nextInt(alphabet.length)]) }
        return out.toString()
    }

    internal fun parseMessages(body: JSONObject): List<CommandMessage> {
        val array = body.optJSONArray("messages") ?: return emptyList()
        val messages = mutableListOf<CommandMessage>()
        for (i in 0 until array.length()) {
            val message = array.optJSONObject(i) ?: continue
            val data = message.optJSONObject("data")
            val payload = data?.optJSONObject("payload")
            messages.add(
                CommandMessage(
                    index = message.optLong("index", -1),
                    command = data?.optString("command")?.takeIf { it.isNotEmpty() },
                    encrypted = payload?.optString("encrypted")?.takeIf { it.isNotEmpty() },
                    sender = data?.optString("sender")?.takeIf { it.isNotEmpty() },
                ),
            )
        }
        return messages.filter { it.index >= 0 }
    }

    /**
     * Folds one page of polled commands into the stored position.
     *
     * - A message at or below [lastIndex] was already handled: drop it, so a
     *   retried page cannot deliver a tab twice.
     * - The index only advances to the highest message actually returned, so
     *   an empty page (or a page the server reports oddly) never moves it.
     * - Every `open-uri` message becomes its own tab: a sender may batch
     *   several, and collapsing them would lose all but one.
     * - A tab a sender marked private is dropped here, before the inbox: this
     *   app's private browsing has its own WebView profile, and an arrived page
     *   has none to open in. The index still advances past it.
     * - Other commands and undecryptable ones advance the index but add
     *   nothing, which is what Firefox does too.
     */
    internal fun mergeMessages(
        lastIndex: Long,
        messages: List<CommandMessage>,
        decrypt: (ByteArray) -> ByteArray?,
        senderName: (String?) -> String?,
    ): MergeOutcome {
        var highest = lastIndex
        val tabs = mutableListOf<ReceivedTab>()
        for (message in messages.sortedBy { it.index }) {
            if (message.index <= highest) continue
            highest = message.index
            if (message.command != COMMAND) continue
            val encrypted = message.encrypted?.let(::base64urlOrNull) ?: continue
            val plaintext = decrypt(encrypted) ?: continue
            val tab = parsePayload(plaintext) ?: continue
            if (tab.isPrivate) continue
            tabs.add(ReceivedTab(tab.url, tab.title, senderName(message.sender), message.index))
        }
        return MergeOutcome(highest, tabs)
    }
}

internal fun base64urlOrNull(text: String): ByteArray? = try {
    Base64.getUrlDecoder().decode(text)
} catch (_: IllegalArgumentException) {
    null
}
