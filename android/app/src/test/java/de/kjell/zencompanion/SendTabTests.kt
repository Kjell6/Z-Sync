package de.kjell.zencompanion

import de.kjell.zencompanion.sync.CommandMessage
import de.kjell.zencompanion.sync.FxAClient
import de.kjell.zencompanion.sync.FxACrypto
import de.kjell.zencompanion.sync.MemorySendTabStateStore
import de.kjell.zencompanion.sync.ReceivedTab
import de.kjell.zencompanion.sync.SendTabAccount
import de.kjell.zencompanion.sync.SendTabDevice
import de.kjell.zencompanion.sync.SendTabException
import de.kjell.zencompanion.sync.SendTabProtocol
import de.kjell.zencompanion.sync.SendTabService
import de.kjell.zencompanion.sync.SendTabState
import de.kjell.zencompanion.sync.SyncError
import de.kjell.zencompanion.sync.SyncHttpRequest
import de.kjell.zencompanion.sync.SyncHttpResponse
import de.kjell.zencompanion.sync.SyncHttpTransport
import de.kjell.zencompanion.sync.WebPushEce
import de.kjell.zencompanion.ui.sheets.SendTabDeviceKind
import de.kjell.zencompanion.ui.sheets.deviceKind
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64

/**
 * The Send Tab wire format and service: keys blobs, payloads, command
 * polling and de-duplication, registration, sending, and sign-out reset.
 *
 * The protocol facts these assert come from Firefox's own implementation
 * (`FxAccountsCommands.sys.mjs`, application-services `commands/send_tab.rs`)
 * as written down in the Send Tab spec: kid is hex of the client state, the
 * index only moves past messages actually returned, and every command becomes
 * its own tab.
 */
class SendTabTests {
    private val sessionTokenHex = "01".repeat(32)
    private val kB = ByteArray(32) { 0x2A }
    private val now = 1_700_000_000_000L

    private val store = MemorySendTabStateStore()
    private val keyPair = WebPushEce.generateKeyPair()
    private val privateKey = keyPair.first
    private val publicKey = keyPair.second
    private val authSecret = ByteArray(16) { 0x11 }

    private val command = SendTabProtocol.COMMAND

    // MARK: - Protocol

    @Test
    fun kidIsLowercaseHexOfTheAccountClientState() {
        val kid = SendTabProtocol.kid(kB)

        assertEquals(FxACrypto.hex(FxACrypto.clientStateBytes(kB)), kid)
        assertEquals(32, kid.length)
        assertTrue(kid.matches(Regex("[0-9a-f]{32}")))
    }

    @Test
    fun keysBlobRoundTripsAndCarriesTheKid() {
        val blob = SendTabProtocol.buildKeysBlob(publicKey, authSecret, kB)

        val envelope = JSONObject(blob)
        assertEquals(SendTabProtocol.kid(kB), envelope.getString("kid"))
        // The cleartext must be exactly the two key fields — Firefox publishes
        // no id, and a stray field would break its parser.
        val cleartext = JSONObject(
            String(
                de.kjell.zencompanion.sync.SyncCrypto.decryptBSO(
                    blob,
                    de.kjell.zencompanion.sync.SyncCrypto.syncKeyBundle(kB),
                ),
                Charsets.UTF_8,
            ),
        )
        assertEquals(setOf("publicKey", "authSecret"), cleartext.keys().asSequence().toSet())

        val keys = SendTabProtocol.parseKeysBlob(blob, kB)
        assertArrayEquals(publicKey, keys.publicKey)
        assertArrayEquals(authSecret, keys.authSecret)
    }

    @Test
    fun keysBlobWithAnotherAccountsKidIsRejected() {
        val blob = SendTabProtocol.buildKeysBlob(publicKey, authSecret, kB)
        val otherKB = ByteArray(32) { 0x7C }

        assertThrows(SendTabException.DeviceNeedsReconnect::class.java) {
            SendTabProtocol.parseKeysBlob(blob, otherKB)
        }
    }

    @Test
    fun payloadUsesTheCurrentEntryWhenItIsInRange() {
        val payload = payloadJson(
            entries = listOf("https://example.com/first" to "First", "https://example.com/second" to "Second"),
            current = 1,
        )

        val tab = SendTabProtocol.parsePayload(payload)

        assertNotNull(tab)
        assertEquals("https://example.com/second", tab!!.url)
        assertEquals("Second", tab.title)
    }

    @Test
    fun payloadFallsBackToTheLastEntry() {
        val withoutCurrent = payloadJson(
            entries = listOf("https://example.com/first" to "First", "https://example.com/second" to "Second"),
            current = null,
        )
        val outOfRange = payloadJson(
            entries = listOf("https://example.com/first" to "First", "https://example.com/second" to "Second"),
            current = 9,
        )

        assertEquals("https://example.com/second", SendTabProtocol.parsePayload(withoutCurrent)?.url)
        assertEquals("https://example.com/second", SendTabProtocol.parsePayload(outOfRange)?.url)
    }

    @Test
    fun payloadRejectsNonHttpLinks() {
        val payload = payloadJson(entries = listOf("file:///etc/passwd" to "Local"), current = null)

        assertNull(SendTabProtocol.parsePayload(payload))
    }

    // MARK: - Merging polled commands

    @Test
    fun mergeDropsMessagesAtOrBelowTheStoredIndex() {
        val messages = listOf(
            message(3, encryptedFor("https://example.com/old-3")),
            message(5, encryptedFor("https://example.com/old-5")),
            message(6, encryptedFor("https://example.com/new")),
        )

        val outcome = SendTabProtocol.mergeMessages(5, messages, decrypt = ::identity, senderName = { null })

        assertEquals(6L, outcome.lastIndex)
        assertEquals(listOf("https://example.com/new"), outcome.tabs.map { it.url })
    }

    @Test
    fun mergeNeverMovesTheIndexForAnEmptyPage() {
        val outcome = SendTabProtocol.mergeMessages(9, emptyList(), decrypt = ::identity, senderName = { null })

        assertEquals(9L, outcome.lastIndex)
        assertTrue(outcome.tabs.isEmpty())
    }

    @Test
    fun mergeAdvancesOnlyToTheHighestMessageActuallyReturned() {
        val messages = listOf(message(4, encryptedFor("https://example.com/a")), message(5, encryptedFor("https://example.com/b")))

        val outcome = SendTabProtocol.mergeMessages(0, messages, decrypt = ::identity, senderName = { null })

        assertEquals(5L, outcome.lastIndex)
    }

    @Test
    fun mergeTurnsEveryCommandIntoItsOwnTab() {
        val messages = listOf(
            message(10, encryptedFor("https://example.com/one")),
            message(11, encryptedFor("https://example.com/two")),
            message(12, encryptedFor("https://example.com/three")),
        )

        val outcome = SendTabProtocol.mergeMessages(0, messages, decrypt = ::identity, senderName = { "Zen on Mac" })

        assertEquals(listOf("https://example.com/one", "https://example.com/two", "https://example.com/three"), outcome.tabs.map { it.url })
        assertEquals(3, outcome.tabs.size)
        assertEquals(listOf(10L, 11L, 12L), outcome.tabs.map { it.index })
        assertTrue(outcome.tabs.all { it.fromDeviceName == "Zen on Mac" })
    }

    @Test
    fun mergeAdvancesPastForeignAndUndecryptableCommandsWithoutATab() {
        val messages = listOf(
            CommandMessage(index = 2, command = "https://example.com/other", encrypted = null, sender = null),
            CommandMessage(index = 3, command = command, encrypted = encryptedFor("https://example.com/x"), sender = null),
        )

        val outcome = SendTabProtocol.mergeMessages(0, messages, decrypt = { null }, senderName = { null })

        assertEquals(3L, outcome.lastIndex)
        assertTrue(outcome.tabs.isEmpty())
    }

    @Test
    fun payloadKeepsThePrivateFlag() {
        val payload = JSONObject()
            .put(
                "entries",
                JSONArray().put(
                    JSONObject()
                        .put("url", "https://private.example/")
                        .put("title", "Private")
                        .put("private", true),
                ),
            )
            .toString()
            .toByteArray(Charsets.UTF_8)

        val tab = SendTabProtocol.parsePayload(payload)

        assertNotNull(tab)
        assertTrue(tab!!.isPrivate)
        assertFalse(SendTabProtocol.parsePayload(payloadJson(listOf("https://plain.example/" to "Plain"), null))!!.isPrivate)
    }

    /** A tab sent from a private window is dropped, but its command is handled. */
    @Test
    fun mergeDropsPrivateTabsAndStillAdvancesTheIndex() {
        val privatePayload = JSONObject()
            .put(
                "entries",
                JSONArray().put(
                    JSONObject()
                        .put("url", "https://private.example/")
                        .put("private", true),
                ),
            )
            .toString()
            .toByteArray(Charsets.UTF_8)
        val private = Base64.getUrlEncoder().withoutPadding().encodeToString(privatePayload)
        val messages = listOf(
            message(1, encryptedFor("https://example.com/one")),
            message(2, private),
            message(3, encryptedFor("https://example.com/three")),
        )

        val outcome = SendTabProtocol.mergeMessages(0, messages, decrypt = ::identity, senderName = { null })

        assertEquals(3L, outcome.lastIndex)
        assertEquals(listOf("https://example.com/one", "https://example.com/three"), outcome.tabs.map { it.url })
        assertTrue(outcome.tabs.none { it.isPrivate })
    }

    // MARK: - Registration

    @Test
    fun registersADeviceAndStoresItsIdAndKeys() {
        val http = FakeHttpTransport()
        http.enqueue(ok(JSONObject().put("id", "dev-42")))
        val service = service(http)

        runBlocking { service.registerIfNeeded() }

        assertEquals(1, http.requests.size)
        val request = http.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/v1/account/device", request.url.path)
        assertTrue(request.headers.getValue("Authorization").startsWith("Hawk "))

        val body = JSONObject(String(request.body!!, Charsets.UTF_8))
        assertEquals("Tara Browser on Android", body.getString("name"))
        assertEquals("mobile", body.getString("type"))
        assertTrue(body.getJSONObject("availableCommands").has(command))
        assertFalse(body.has("id"))

        val state = loadedState()
        assertEquals("dev-42", state.deviceId)
        assertEquals(SendTabProtocol.kid(kB), state.kidHex)
        assertEquals(sessionHash(), state.sessionHash)
        assertEquals(32, state.privateKey!!.size)
        assertEquals(16, state.authSecret!!.size)

        // Still fresh: a second call must not touch the network.
        runBlocking { service.registerIfNeeded() }
        assertEquals(1, http.requests.size)
    }

    @Test
    fun registrationFallsBackToTheSessionsOwnDeviceRecord() {
        val http = FakeHttpTransport()
        // errno 123: the record this app saved is gone from the account.
        http.enqueue(
            SyncHttpResponse(400, emptyMap(), json("errno" to 123, "message" to "Unknown device")),
            ok(JSONArray().put(JSONObject().put("id", "existing-1").put("isCurrentDevice", true))),
            ok(JSONObject().put("id", "existing-1")),
        )
        val service = service(http)

        runBlocking { service.registerIfNeeded() }

        assertEquals(3, http.requests.size)
        assertEquals("/v1/account/devices", http.requests[1].url.path)
        val retried = JSONObject(String(http.requests[2].body!!, Charsets.UTF_8))
        assertEquals("existing-1", retried.getString("id"))
        assertEquals("existing-1", loadedState().deviceId)
    }

    /**
     * errno 124: the session already owns a device record — a create succeeded
     * but its reply was lost, so we hold keys but no id. Registration adopts
     * the record and publishes the keys we kept by updating it.
     */
    @Test
    fun registrationAdoptsTheSessionsDeviceOnCreateConflict() {
        val http = FakeHttpTransport()
        http.enqueue(
            SyncHttpResponse(400, emptyMap(), json("errno" to 124, "message" to "Device session conflict")),
            ok(JSONArray().put(JSONObject().put("id", "existing-1").put("isCurrentDevice", true))),
            ok(JSONObject().put("id", "existing-1")),
        )
        val service = service(http)

        runBlocking { service.registerIfNeeded() }

        assertEquals(3, http.requests.size)
        assertFalse(JSONObject(String(http.requests[0].body!!, Charsets.UTF_8)).has("id"))
        assertEquals("/v1/account/devices", http.requests[1].url.path)
        val retried = JSONObject(String(http.requests[2].body!!, Charsets.UTF_8))
        assertEquals("existing-1", retried.getString("id"))
        // The retry publishes exactly the keys the first create published.
        val first = SendTabProtocol.parseKeysBlob(
            JSONObject(String(http.requests[0].body!!, Charsets.UTF_8))
                .getJSONObject("availableCommands").getString(command),
            kB,
        )
        val state = loadedState()
        assertEquals("existing-1", state.deviceId)
        val published = SendTabProtocol.parseKeysBlob(
            retried.getJSONObject("availableCommands").getString(command),
            kB,
        )
        assertArrayEquals(first.publicKey, published.publicKey)
        assertArrayEquals(first.authSecret, published.authSecret)
        assertArrayEquals(state.publicKey, published.publicKey)
        assertArrayEquals(state.authSecret, published.authSecret)
    }

    /**
     * A stored record without the full key set is not "up to date": new keys
     * are generated, published, and kept in the committed record.
     */
    @Test
    fun registrationReplacesAnIncompleteKeySetAndKeepsTheNewOne() {
        store.data = SendTabState(
            privateKey = privateKey,
            publicKey = publicKey,
            authSecret = null,
            deviceId = "dev-1",
            sessionHash = sessionHash(),
            kidHex = SendTabProtocol.kid(kB),
            registeredAtMillis = now,
        ).toJSON().toString()
        val http = FakeHttpTransport()
        http.enqueue(ok(JSONObject().put("id", "dev-1")))
        val service = service(http)

        runBlocking { service.registerIfNeeded() }

        // A complete and fresh record would have made this a no-op.
        assertEquals(1, http.requests.size)
        val body = JSONObject(String(http.requests.single().body!!, Charsets.UTF_8))
        val published = SendTabProtocol.parseKeysBlob(
            body.getJSONObject("availableCommands").getString(command),
            kB,
        )
        val state = loadedState()
        assertEquals("dev-1", state.deviceId)
        assertEquals(32, state.privateKey!!.size)
        assertNotNull(state.publicKey)
        assertNotNull(state.authSecret)
        assertArrayEquals(state.publicKey, published.publicKey)
        assertArrayEquals(state.authSecret, published.authSecret)
    }

    /**
     * Regenerated keys are saved before the POST. If that POST fails, the
     * record's old fresh timestamp must not make the retry a no-op: the retry
     * publishes exactly the saved keys.
     */
    @Test
    fun registrationRetriesTheRegeneratedKeysAfterAFailedPost() {
        store.data = SendTabState(
            privateKey = privateKey,
            publicKey = publicKey,
            authSecret = null,
            deviceId = "dev-1",
            sessionHash = sessionHash(),
            kidHex = SendTabProtocol.kid(kB),
            registeredAtMillis = now,
        ).toJSON().toString()
        val http = FakeHttpTransport()
        http.enqueue(
            SyncHttpResponse(500, emptyMap(), json("error" to "boom")),
            ok(JSONObject().put("id", "dev-1")),
        )
        val service = service(http)

        assertThrows(SyncError.Auth::class.java) {
            runBlocking { service.registerIfNeeded() }
        }
        val saved = loadedState()
        runBlocking { service.registerIfNeeded() }

        assertEquals(2, http.requests.size)
        val retry = SendTabProtocol.parseKeysBlob(
            JSONObject(String(http.requests[1].body!!, Charsets.UTF_8))
                .getJSONObject("availableCommands").getString(command),
            kB,
        )
        assertArrayEquals(saved.publicKey, retry.publicKey)
        assertArrayEquals(saved.authSecret, retry.authSecret)
        assertEquals(16, saved.authSecret!!.size)
    }

    /** A JSON null id in the device list is unreadable, not an id. */
    @Test
    fun registrationTreatsANullCurrentDeviceIdAsUnreadable() {
        seed(lastIndex = 2, registeredAt = 0)
        val http = FakeHttpTransport()
        http.enqueue(
            SyncHttpResponse(400, emptyMap(), json("errno" to 123, "message" to "Unknown device")),
            ok(JSONArray().put(JSONObject().put("id", JSONObject.NULL).put("isCurrentDevice", true))),
        )
        val service = service(http)

        assertThrows(SendTabException.Server::class.java) {
            runBlocking { service.registerIfNeeded() }
        }

        // No create on a guess, and the saved record stays as it was.
        assertEquals(2, http.requests.size)
        assertEquals("dev-1", loadedState().deviceId)
    }

    /** With no record to adopt, a session conflict is rethrown, not retried. */
    @Test
    fun registrationRethrowsTheSessionConflictWithNoCurrentDevice() {
        val http = FakeHttpTransport()
        http.enqueue(
            SyncHttpResponse(400, emptyMap(), json("errno" to 124, "message" to "Device session conflict")),
            ok(JSONArray()),
        )
        val service = service(http)

        val error = assertThrows(FxAClient.DeviceException::class.java) {
            runBlocking { service.registerIfNeeded() }
        }

        assertEquals(FxAClient.DeviceException.DEVICE_SESSION_CONFLICT, error.errno)
        assertEquals(2, http.requests.size)
    }

    /**
     * A failed device lookup is not "no current device": the error propagates
     * and the saved record (id, position) is left alone.
     */
    @Test
    fun registrationRethrowsWhenTheDeviceLookupFails() {
        seed(lastIndex = 2, registeredAt = 0)
        var calls = 0
        val transport = LambdaTransport {
            calls++
            if (calls == 1) {
                SyncHttpResponse(400, emptyMap(), json("errno" to 123, "message" to "Unknown device"))
            } else {
                throw java.io.IOException("offline")
            }
        }
        val service = SendTabService(
            store = store,
            account = { SendTabAccount(sessionTokenHex, FxACrypto.hex(kB)) },
            transport = transport,
            clock = { now },
            random = SecureRandom(),
        )

        assertThrows(java.io.IOException::class.java) {
            runBlocking { service.registerIfNeeded() }
        }

        assertEquals(2, transport.requests.size)
        assertEquals("/v1/account/devices", transport.requests[1].url.path)
        val state = loadedState()
        assertEquals("dev-1", state.deviceId)
        assertEquals(2L, state.lastIndex)
    }

    /** Only errno 123 means the saved record is gone; a transient failure keeps it. */
    @Test
    fun registrationKeepsTheSavedDeviceOnTransientFailure() {
        seed(lastIndex = 2, registeredAt = 0)
        val http = FakeHttpTransport()
        http.enqueue(SyncHttpResponse(500, emptyMap(), json("error" to "boom")))
        val service = service(http)

        assertThrows(SyncError.Auth::class.java) {
            runBlocking { service.registerIfNeeded() }
        }

        assertEquals(1, http.requests.size)
        assertEquals("dev-1", loadedState().deviceId)
    }

    /**
     * With no record of the session anywhere, registration creates a device
     * afresh and resets the command position: a new device reads a new stream.
     * Tabs already received are kept.
     */
    @Test
    fun registrationCreatesANewDeviceWhenTheSavedOneIsUnknown() {
        seed(
            lastIndex = 7,
            registeredAt = 0,
            inbox = listOf(ReceivedTab("https://example.com/waiting", null, null, 7)),
        )
        val http = FakeHttpTransport()
        http.enqueue(
            SyncHttpResponse(400, emptyMap(), json("errno" to 123, "message" to "Unknown device")),
            ok(JSONArray()),
            ok(JSONObject().put("id", "fresh-1")),
        )
        val service = service(http)

        runBlocking { service.registerIfNeeded() }

        assertEquals(3, http.requests.size)
        assertEquals("dev-1", JSONObject(String(http.requests[0].body!!, Charsets.UTF_8)).getString("id"))
        assertFalse(JSONObject(String(http.requests[2].body!!, Charsets.UTF_8)).has("id"))
        val state = loadedState()
        assertEquals("fresh-1", state.deviceId)
        assertEquals(0L, state.lastIndex)
        assertEquals(listOf(7L), state.inbox.map { it.index })
    }

    /**
     * Recovery that adopts a device the account already lists (a create whose
     * response was lost) still switches command streams: the old device's
     * cursor must not carry over.
     */
    @Test
    fun registrationResetsTheCursorWhenRecoveryAdoptsAnotherDevice() {
        seed(lastIndex = 100, registeredAt = 0)
        val http = FakeHttpTransport()
        http.enqueue(
            SyncHttpResponse(400, emptyMap(), json("errno" to 123, "message" to "Unknown device")),
            ok(JSONArray().put(JSONObject().put("id", "replacement-1").put("isCurrentDevice", true))),
            ok(JSONObject().put("id", "replacement-1")),
        )
        val service = service(http)

        runBlocking { service.registerIfNeeded() }

        assertEquals(3, http.requests.size)
        assertEquals("replacement-1", JSONObject(String(http.requests[2].body!!, Charsets.UTF_8)).getString("id"))
        val state = loadedState()
        assertEquals("replacement-1", state.deviceId)
        assertEquals(0L, state.lastIndex)
    }

    /**
     * The share sheet and the spaces screen share one service and one state:
     * a registration must merge into whatever was stored while its request was
     * in flight, never write back the snapshot it started from.
     */
    @Test
    fun registrationMergesIntoStateWrittenDuringTheRequest() {
        seed(lastIndex = 2, registeredAt = 0, kidHex = "stale-kid")
        val transport = LambdaTransport { request ->
            // A poll lands two commands while the POST is out.
            val latest = loadedState()
            latest.lastIndex = 9
            latest.inbox.add(ReceivedTab("https://example.com/new", null, null, 8))
            store.data = latest.toJSON().toString()
            ok(JSONObject().put("id", "dev-1"))
        }
        val service = SendTabService(
            store = store,
            account = { SendTabAccount(sessionTokenHex, FxACrypto.hex(kB)) },
            transport = transport,
            clock = { now },
            random = SecureRandom(),
        )

        runBlocking { service.registerIfNeeded() }

        assertEquals(1, transport.requests.size)
        val state = loadedState()
        assertEquals("dev-1", state.deviceId)
        assertEquals(SendTabProtocol.kid(kB), state.kidHex)
        assertEquals(9L, state.lastIndex)
        assertEquals(listOf(8L), state.inbox.map { it.index })
    }

    // MARK: - Draining

    @Test
    fun drainDropsInboxStoredForAnotherSession() {
        seed(inbox = listOf(ReceivedTab("https://example.com/old", null, null, 4)))
        val state = loadedState()
        state.sessionHash = FxACrypto.hex(FxACrypto.sha256("other-session".toByteArray(Charsets.UTF_8)))
        store.data = state.toJSON().toString()
        val service = service(FakeHttpTransport())

        val drained = runBlocking { service.drainInbox(sessionHash()) }

        assertTrue(drained.isEmpty())
        assertTrue(loadedState().inbox.isEmpty())
    }

    @Test
    fun drainWithNoAccountDropsTheInbox() {
        seed(inbox = listOf(ReceivedTab("https://example.com/old", null, null, 5)))
        val service = SendTabService(
            store = store,
            account = { null },
            transport = FakeHttpTransport(),
            clock = { now },
        )

        val drained = runBlocking { service.drainInbox(null) }

        assertTrue(drained.isEmpty())
        assertTrue(loadedState().inbox.isEmpty())
    }

    /**
     * A batch belongs to the poll that started it: once that session is gone,
     * its tabs stay in the inbox for the session that owns it now, and are
     * never handed to the caller that asked for the old one.
     */
    @Test
    fun drainLeavesTheInboxWhenThePollingSessionIsGone() {
        seed(inbox = listOf(ReceivedTab("https://example.com/waiting", null, null, 3)))
        val service = service(FakeHttpTransport())
        val goneSession = FxACrypto.hex(FxACrypto.sha256("previous-session".toByteArray(Charsets.UTF_8)))

        val drained = runBlocking { service.drainInbox(goneSession) }

        assertTrue(drained.isEmpty())
        assertEquals(listOf(3L), loadedState().inbox.map { it.index })
    }

    /** A failed poll must not lose what an earlier one already stored. */
    @Test
    fun drainKeepsTheActiveSessionsTabsAfterAFailedPoll() {
        seed(inbox = listOf(ReceivedTab("https://example.com/waiting", null, null, 3)))
        val http = FakeHttpTransport(failWith = java.io.IOException("offline"))
        val service = service(http)

        runCatching { runBlocking { service.receive() } }

        val drained = runBlocking { service.drainInbox(sessionHash()) }
        assertEquals(listOf(3L), drained.map { it.index })
        assertTrue(loadedState().inbox.isEmpty())
    }

    /** Commands polled while the account changes are discarded, not stored. */
    @Test
    fun receiveDiscardsCommandsWhenTheAccountChangesDuringThePoll() {
        seed(lastIndex = 0)
        val otherAccount = SendTabAccount("99".repeat(32), FxACrypto.hex(kB))
        var account = SendTabAccount(sessionTokenHex, FxACrypto.hex(kB))
        val transport = LambdaTransport {
            account = otherAccount
            ok(
                JSONObject()
                    .put("last", true)
                    .put(
                        "messages",
                        JSONArray().put(
                            command(1, command, encryptFor(publicKey, "https://example.com/one", "One")),
                        ),
                    ),
            )
        }
        val service = SendTabService(
            store = store,
            account = { account },
            transport = transport,
            clock = { now },
            random = SecureRandom(),
        )

        runBlocking { service.receive() }

        val state = loadedState()
        assertEquals(0L, state.lastIndex)
        assertTrue(state.inbox.isEmpty())
    }

    // MARK: - Devices and sending

    /**
     * FxA's `type` is the only kind the account gives a device, so the row's
     * icon is exactly that field: a desktop browser draws a laptop whatever
     * its name says, and a device that states no kind draws the generic
     * device rather than being assumed to be a desktop.
     */
    @Test
    fun deviceListTypesDecideTheRowIcons() {
        seed()
        val blob = JSONObject().put(command, "blob")
        val http = FakeHttpTransport()
        http.enqueue(
            ok(
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", "twilight")
                            .put("name", "kjell’s Twilight on Kjells-MacBook")
                            .put("type", "desktop")
                            .put("lastAccessTime", 400)
                            .put("availableCommands", blob),
                    )
                    .put(
                        JSONObject()
                            .put("id", "pixel")
                            .put("name", "Firefox on Pixel")
                            .put("type", "mobile")
                            .put("lastAccessTime", 300)
                            .put("availableCommands", blob),
                    )
                    .put(
                        JSONObject()
                            .put("id", "pad")
                            .put("name", "Firefox on iPad")
                            .put("type", "tablet")
                            .put("lastAccessTime", 200)
                            .put("availableCommands", blob),
                    )
                    .put(
                        JSONObject()
                            .put("id", "mystery")
                            .put("name", "Some device")
                            .put("lastAccessTime", 100)
                            .put("availableCommands", blob),
                    ),
            ),
        )

        val devices = runBlocking { service(http).devices() }
        val byId = devices.associateBy { it.id }

        assertEquals(listOf("twilight", "pixel", "pad", "mystery"), devices.map { it.id })
        assertEquals("", byId.getValue("mystery").type)
        assertEquals(SendTabDeviceKind.Laptop, deviceKind(byId.getValue("twilight").type))
        assertEquals(SendTabDeviceKind.Phone, deviceKind(byId.getValue("pixel").type))
        assertEquals(SendTabDeviceKind.Tablet, deviceKind(byId.getValue("pad").type))
        assertEquals(SendTabDeviceKind.Device, deviceKind(byId.getValue("mystery").type))
    }

    @Test
    fun sendsATabEncryptedForTheTargetDevice() {
        seed()
        val (targetPrivate, targetPublic) = WebPushEce.generateKeyPair()
        val targetAuth = ByteArray(16) { 0x77 }
        val target = SendTabDevice(
            id = "dev-2",
            name = "Zen on MacBook",
            type = "desktop",
            keysBlob = SendTabProtocol.buildKeysBlob(targetPublic, targetAuth, kB),
        )
        val http = FakeHttpTransport()
        http.enqueue(ok(JSONObject().put("ok", true)))

        runBlocking { service(http).send("https://example.com/read", "A page", target) }

        val request = http.requests.single()
        assertEquals("/v1/account/devices/invoke_command", request.url.path)
        val body = JSONObject(String(request.body!!, Charsets.UTF_8))
        assertEquals(command, body.getString("command"))
        assertEquals("dev-2", body.getString("target"))

        val sealed = Base64.getUrlDecoder().decode(body.getJSONObject("payload").getString("encrypted"))
        val plaintext = WebPushEce.decrypt(sealed, targetPrivate, targetPublic, targetAuth)
        val payload = JSONObject(String(plaintext, Charsets.UTF_8))
        val entry = payload.getJSONArray("entries").getJSONObject(0)
        assertEquals("https://example.com/read", entry.getString("url"))
        assertEquals("A page", entry.getString("title"))
        assertEquals(12, payload.getString("flowID").length)
        assertEquals(12, payload.getString("streamID").length)
    }

    @Test
    fun sendRefusesADeviceWhoseKidDoesNotMatch() {
        seed()
        val otherKB = ByteArray(32) { 0x55 }
        val (_, otherPublic) = WebPushEce.generateKeyPair()
        val target = SendTabDevice(
            id = "dev-2",
            name = "Zen on MacBook",
            type = "desktop",
            keysBlob = SendTabProtocol.buildKeysBlob(otherPublic, ByteArray(16) { 3 }, otherKB),
        )
        val http = FakeHttpTransport()

        assertThrows(SendTabException.DeviceNeedsReconnect::class.java) {
            runBlocking { service(http).send("https://example.com", "x", target) }
        }
        assertTrue(http.requests.isEmpty())
    }

    // MARK: - Receiving

    @Test
    fun receiveStoresEveryTabAndAdvancesTheIndexInOneWrite() {
        seed(lastIndex = 0)
        val receiverPublic = publicKey
        val first = encryptFor(receiverPublic, "https://example.com/one", "One")
        val skipped = encryptFor(receiverPublic, "https://example.com/two", "Two")
        val third = encryptFor(receiverPublic, "https://example.com/three", "Three")

        val http = FakeHttpTransport()
        http.enqueue(
            ok(
                JSONObject()
                    .put("index", 3)
                    .put("last", true)
                    .put(
                        "messages",
                        JSONArray()
                            .put(command(1, command, first))
                            .put(command(2, "https://identity.mozilla.com/cmd/close-uri", skipped))
                            .put(command(3, command, third)),
                    ),
            ),
            ok(
                JSONArray()
                    .put(JSONObject().put("id", "sender-1").put("name", "Zen on MacBook"))
                    .put(JSONObject().put("id", "dev-1").put("name", "Tara Browser on Android").put("isCurrentDevice", true)),
            ),
        )
        val service = service(http)

        runBlocking { service.receive() }

        assertEquals(2, http.requests.size)
        assertEquals("/v1/account/device/commands", http.requests[0].url.path)
        assertEquals("index=1", http.requests[0].url.query)

        val state = loadedState()
        assertEquals(3L, state.lastIndex)
        assertEquals(listOf(1L, 3L), state.inbox.map { it.index })
        assertEquals(listOf("https://example.com/one", "https://example.com/three"), state.inbox.map { it.url })
        assertTrue(state.inbox.all { it.fromDeviceName == "Zen on MacBook" })

        val drained = runBlocking { service.drainInbox(sessionHash()) }
        assertEquals(2, drained.size)
        // Draining clears the inbox but keeps the read position.
        assertEquals(3L, loadedState().lastIndex)
        assertTrue(loadedState().inbox.isEmpty())
        assertTrue(runBlocking { service.drainInbox(sessionHash()) }.isEmpty())
    }

    @Test
    fun receiveWithNoMessagesKeepsTheIndex() {
        seed(lastIndex = 4)
        val http = FakeHttpTransport()
        http.enqueue(ok(JSONObject().put("index", 9).put("last", true).put("messages", JSONArray())))
        val service = service(http)

        runBlocking { service.receive() }

        assertEquals(1, http.requests.size)
        assertEquals("index=5", http.requests[0].url.query)
        assertEquals(4L, loadedState().lastIndex)
        assertTrue(loadedState().inbox.isEmpty())
    }

    @Test
    fun receiveDoesNotRedeliverCommandsAlreadyHandled() {
        seed(lastIndex = 3)
        val receiverPublic = publicKey
        val http = FakeHttpTransport()
        http.enqueue(
            ok(
                JSONObject()
                    .put("index", 3)
                    .put("last", true)
                    .put("messages", JSONArray().put(command(3, command, encryptFor(receiverPublic, "https://example.com/old", null)))),
            ),
            ok(JSONArray().put(JSONObject().put("id", "sender-1").put("name", "Zen on MacBook"))),
        )
        val service = service(http)

        runBlocking { service.receive() }

        assertEquals("index=4", http.requests[0].url.query)
        assertEquals(3L, loadedState().lastIndex)
        assertTrue(loadedState().inbox.isEmpty())
    }

    @Test
    fun receiveWithoutAStoredStateDoesNothing() {
        val http = FakeHttpTransport()
        // registerIfNeeded creates the state first, so give it its response.
        http.enqueue(ok(JSONObject().put("id", "dev-9")), ok(JSONObject().put("index", 1).put("last", true)))

        runBlocking { service(http).receive() }

        assertEquals(2, http.requests.size)
        assertEquals("dev-9", loadedState().deviceId)
        assertTrue(loadedState().inbox.isEmpty())
    }

    // MARK: - Reset

    @Test
    fun resetClearsKeysIndexAndInbox() {
        seed(
            lastIndex = 8,
            inbox = listOf(ReceivedTab("https://example.com/waiting", null, null, 8)),
        )
        val service = service(FakeHttpTransport())

        runBlocking { service.reset(sessionHash()) }

        assertNull(store.data)
        assertTrue(runBlocking { service.drainInbox(sessionHash()) }.isEmpty())
    }

    /**
     * A sign-out's reset is queued behind the account going away. If another
     * sign-in completes its registration first, that account's state is not
     * the departing one's to clear.
     */
    @Test
    fun resetKeepsAnotherSessionsCompletedState() {
        seed(deviceId = "dev-b")
        val otherSession = FxACrypto.hex(FxACrypto.sha256("session-b".toByteArray(Charsets.UTF_8)))
        val b = loadedState()
        b.sessionHash = otherSession
        store.data = b.toJSON().toString()
        val service = service(FakeHttpTransport())

        runBlocking { service.reset(sessionHash()) }

        val kept = loadedState()
        assertEquals(otherSession, kept.sessionHash)
        assertEquals("dev-b", kept.deviceId)

        // The departing session's own record still goes when it is the one
        // stored, and an unowned (interrupted) registration goes too.
        runBlocking { service.reset(otherSession) }
        assertNull(store.data)
    }

    // MARK: - Fixtures

    private fun service(http: FakeHttpTransport) = SendTabService(
        store = store,
        account = { SendTabAccount(sessionTokenHex, FxACrypto.hex(kB)) },
        transport = http,
        clock = { now },
        random = SecureRandom(),
    )

    private fun sessionHash(): String =
        FxACrypto.hex(FxACrypto.sha256(sessionTokenHex.toByteArray(Charsets.UTF_8)))

    private fun seed(
        lastIndex: Long = 0,
        deviceId: String? = "dev-1",
        registeredAt: Long = now,
        kidHex: String = SendTabProtocol.kid(kB),
        inbox: List<ReceivedTab> = emptyList(),
    ) {
        store.data = SendTabState(
            privateKey = privateKey,
            publicKey = publicKey,
            authSecret = authSecret,
            deviceId = deviceId,
            sessionHash = sessionHash(),
            kidHex = kidHex,
            registeredAtMillis = registeredAt,
            lastIndex = lastIndex,
            inbox = inbox.toMutableList(),
        ).toJSON().toString()
    }

    private fun loadedState(): SendTabState {
        val raw = store.data ?: error("no Send Tab state")
        return SendTabState.fromJSON(raw) ?: error("unreadable Send Tab state")
    }

    private fun message(index: Long, encrypted: String): CommandMessage =
        CommandMessage(index = index, command = command, encrypted = encrypted, sender = null)

    private fun command(index: Long, name: String, encrypted: String): JSONObject = JSONObject()
        .put("index", index)
        .put(
            "data",
            JSONObject()
                .put("command", name)
                .put("sender", "sender-1")
                .put("payload", JSONObject().put("encrypted", encrypted)),
        )

    /** The merge tests feed decryption a fixed payload; [identity] passes it through. */
    private fun identity(bytes: ByteArray): ByteArray = bytes

    private fun encryptedFor(url: String): String {
        val payload = SendTabProtocol.buildPayload(url, "title", "flow12345678", "stream123456")
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
    }

    private fun encryptFor(receiverPublic: ByteArray, url: String, title: String?): String {
        val payload = JSONObject()
            .put(
                "entries",
                JSONArray().put(
                    JSONObject()
                        .put("url", url)
                        .apply { if (title != null) put("title", title) },
                ),
            )
            .toString()
            .toByteArray(Charsets.UTF_8)
        val sealed = WebPushEce.encrypt(payload, receiverPublic, authSecret)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(sealed)
    }

    private fun payloadJson(entries: List<Pair<String, String>>, current: Int?): ByteArray {
        val array = JSONArray()
        for ((url, title) in entries) array.put(JSONObject().put("url", url).put("title", title))
        val obj = JSONObject().put("entries", array)
        current?.let { obj.put("current", it) }
        return obj.toString().toByteArray(Charsets.UTF_8)
    }

    private fun ok(body: JSONObject): SyncHttpResponse = ok(body.toString())

    private fun ok(body: JSONArray): SyncHttpResponse = ok(body.toString())

    private fun ok(body: String): SyncHttpResponse =
        SyncHttpResponse(200, emptyMap(), body.toByteArray(Charsets.UTF_8))

    private fun json(vararg entries: Pair<String, Any>): ByteArray {
        val obj = JSONObject()
        for ((key, value) in entries) obj.put(key, value)
        return obj.toString().toByteArray(Charsets.UTF_8)
    }
}

/** A transport that answers through a lambda, for tests that write mid-request. */
internal class LambdaTransport(private val handler: (SyncHttpRequest) -> SyncHttpResponse) : SyncHttpTransport {
    val requests = mutableListOf<SyncHttpRequest>()

    override fun execute(request: SyncHttpRequest): SyncHttpResponse {
        requests += request
        return handler(request)
    }
}
