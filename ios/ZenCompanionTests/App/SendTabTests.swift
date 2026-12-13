import CryptoKit
import XCTest

@testable import ZenCompanion

/// Send Tab protocol helpers and the service against a scripted transport:
/// registration, device list, sending, polling and the sign-out reset.
final class SendTabTests: XCTestCase {
    private let kB = Data(repeating: 0x5A, count: 32)
    private let sessionToken = String(repeating: "a1", count: 32)
    private lazy var accountSnapshot = AccountSnapshot(
        email: "reader@example.com",
        uid: "uid-1",
        sessionTokenHex: sessionToken,
        kBHex: FxACrypto.hex(kB)
    )

    private func json(_ object: Any) throws -> Data {
        try JSONSerialization.data(withJSONObject: object)
    }

    private func body(of request: SyncHTTPRequest) throws -> [String: Any] {
        let data = try XCTUnwrap(request.body)
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    /// The transport's own failure, or the cause a wrapper carries.
    private func underlyingURLError(_ error: Error) -> URLError? {
        if let url = error as? URLError { return url }
        guard let cause = (error as NSError).userInfo[NSUnderlyingErrorKey] as? Error else { return nil }
        return underlyingURLError(cause)
    }

    private func makeService(
        transport: SyncHTTPTransport,
        store: SendTabStateStore,
        account snapshot: AccountSnapshot? = nil,
        lock: SendTabStateLocking = SendTabStateLock.shared
    ) -> SendTabService {
        let snapshot = snapshot ?? accountSnapshot
        return SendTabService(
            transport: transport,
            store: store,
            lock: lock,
            account: { snapshot },
            freshAccount: { snapshot },
            deviceName: { "Tara Browser on iPhone" },
            now: { Date() }
        )
    }

    private func url(_ string: String) throws -> URL {
        try XCTUnwrap(URL(string: string))
    }

    private func tab(index: Int) throws -> ReceivedTab {
        ReceivedTab(
            url: try url("https://example.com/\(index)"),
            title: "Tab \(index)",
            fromDeviceName: "Zen on MacBook Pro",
            index: index
        )
    }

    /// A `commands` message with a tab encrypted for `key`, as another device
    /// would send it.
    private func message(
        index: Int,
        url text: String,
        title: String,
        sender: String,
        key: P256.KeyAgreement.PrivateKey,
        authSecret: Data,
        command: String = SendTabProtocol.command
    ) throws -> [String: Any] {
        let payload = try SendTabProtocol.payloadJSON(
            url: try url(text),
            title: title,
            flowID: SendTabProtocol.randomID(),
            streamID: SendTabProtocol.randomID()
        )
        let encrypted = try WebPushECE.encrypt(
            payload,
            receiverPublicKey: key.publicKey.x963Representation,
            authSecret: authSecret
        )
        return [
            "index": index,
            "data": [
                "command": command,
                "payload": ["encrypted": encrypted.base64URLNoPad],
                "sender": sender
            ]
        ]
    }

    /// Registers once (consuming one stub) and returns the private key the
    /// service keeps, so tests can encrypt tabs for it.
    private func register(
        _ service: SendTabService,
        transport: FakeSyncTransport,
        store: MemorySendTabStateStore
    ) async throws -> (key: P256.KeyAgreement.PrivateKey, authSecret: Data) {
        transport.stubs.append(.init(status: 200, body: try json(["id": "self-id"])))
        try await service.registerIfNeeded()
        let state = try XCTUnwrap(store.load())
        return (
            try P256.KeyAgreement.PrivateKey(rawRepresentation: state.privateKey),
            state.authSecret
        )
    }

    // MARK: - Key id

    /// The published kid is the hex of our client-state bytes — not the
    /// token server's "<keysChangedAt>-<base64>" key id.
    func testKidIsClientStateHex() {
        let kid = SendTabProtocol.kid(kB: kB)
        XCTAssertEqual(kid, FxACrypto.hex(FxACrypto.clientStateBytes(kB: kB)))
        XCTAssertEqual(kid.count, 32)
        XCTAssertEqual(kid, kid.lowercased())
        XCTAssertFalse(kid.contains("-"))
    }

    // MARK: - Keys blob

    func testKeysBlobRoundTripsThroughSyncCrypto() throws {
        let privateKey = P256.KeyAgreement.PrivateKey()
        let authSecret = try SyncCrypto.secureRandomBytes(16)
        let blob = try SendTabProtocol.keysBlob(
            kB: kB,
            publicKey: privateKey.publicKey.x963Representation,
            authSecret: authSecret
        )

        let envelope = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(blob.utf8)) as? [String: Any])
        XCTAssertEqual(envelope["kid"] as? String, SendTabProtocol.kid(kB: kB))
        XCTAssertNil(envelope["id"])

        let plain = try SyncCrypto.decryptBSO(payloadJSON: blob, keys: SyncCrypto.syncKeyBundle(fromKB: kB))
        let sealed = try XCTUnwrap(try JSONSerialization.jsonObject(with: plain) as? [String: Any])
        XCTAssertEqual(sealed["publicKey"] as? String, privateKey.publicKey.x963Representation.base64URLNoPad)
        XCTAssertEqual(sealed["authSecret"] as? String, authSecret.base64URLNoPad)

        let parsed = try SendTabProtocol.keys(fromBlob: blob, kB: kB)
        XCTAssertEqual(parsed.publicKey, privateKey.publicKey.x963Representation)
        XCTAssertEqual(parsed.authSecret, authSecret)
    }

    func testKeysBlobFromAnotherAccountGenerationNeedsReconnect() throws {
        let privateKey = P256.KeyAgreement.PrivateKey()
        let foreign = try SendTabProtocol.keysBlob(
            kB: Data(repeating: 0x11, count: 32),
            publicKey: privateKey.publicKey.x963Representation,
            authSecret: try SyncCrypto.secureRandomBytes(16)
        )
        XCTAssertThrowsError(try SendTabProtocol.keys(fromBlob: foreign, kB: kB)) { error in
            XCTAssertEqual(error as? SendTabError, .deviceNeedsReconnect)
        }
    }

    // MARK: - Payload

    func testPayloadPrefersCurrentEntry() throws {
        let payload = try json([
            "entries": [
                ["url": "https://one.example/", "title": "One"],
                ["url": "https://two.example/", "title": "Two"],
                ["url": "https://three.example/", "title": "Three"]
            ],
            "current": 1
        ])
        let parsed = try XCTUnwrap(SendTabProtocol.tab(fromPayload: payload))
        XCTAssertEqual(parsed.url.absoluteString, "https://two.example/")
        XCTAssertEqual(parsed.title, "Two")
    }

    func testPayloadFallsBackToLastEntry() throws {
        let withoutCurrent = try json([
            "entries": [
                ["url": "https://one.example/", "title": "One"],
                ["url": "https://two.example/", "title": "Two"]
            ]
        ])
        XCTAssertEqual(
            try XCTUnwrap(SendTabProtocol.tab(fromPayload: withoutCurrent)).url.absoluteString,
            "https://two.example/"
        )

        let outOfRange = try json([
            "entries": [["url": "https://one.example/", "title": "One"]],
            "current": 7
        ])
        XCTAssertEqual(
            try XCTUnwrap(SendTabProtocol.tab(fromPayload: outOfRange)).url.absoluteString,
            "https://one.example/"
        )
    }

    func testPayloadRejectsNonWebURLs() throws {
        let payload = try json(["entries": [["url": "zsync://open?url=https://example.com"]]])
        XCTAssertNil(SendTabProtocol.tab(fromPayload: payload))
    }

    /// Firefox can send a tab from a private window. The flag must survive the
    /// payload parse so the receiver can drop it, and a payload without the
    /// field is an ordinary tab.
    func testPayloadKeepsThePrivateFlag() throws {
        let privatePayload = try json([
            "entries": [["url": "https://private.example/", "title": "Private", "private": true]]
        ])
        let parsed = try XCTUnwrap(SendTabProtocol.tab(fromPayload: privatePayload))
        XCTAssertTrue(parsed.isPrivate)

        let plainPayload = try json([
            "entries": [["url": "https://plain.example/", "title": "Plain"]]
        ])
        XCTAssertFalse(try XCTUnwrap(SendTabProtocol.tab(fromPayload: plainPayload)).isPrivate)
    }

    // MARK: - Merge

    func testMergeDropsHandledIndicesAndStopsAtHighest() throws {
        var state = try SendTabProtocol.freshState()
        state.lastIndex = 3
        state.inbox = []

        let commands = [
            SendTabProtocol.PolledCommand(index: 2, tab: try tab(index: 2)),
            SendTabProtocol.PolledCommand(index: 3, tab: try tab(index: 3)),
            SendTabProtocol.PolledCommand(index: 4, tab: try tab(index: 4)),
            SendTabProtocol.PolledCommand(index: 5, tab: nil)
        ]
        SendTabProtocol.merge(commands, into: &state)

        XCTAssertEqual(state.lastIndex, 5, "the index moves to the highest returned")
        XCTAssertEqual(state.inbox.map(\.index), [4], "already handled indices are dropped")
    }

    func testMergeEmptyMessagesKeepsIndex() throws {
        var state = try SendTabProtocol.freshState()
        state.lastIndex = 7
        state.inbox = [try tab(index: 7)]

        SendTabProtocol.merge([], into: &state)

        XCTAssertEqual(state.lastIndex, 7, "an empty page never moves the index")
        XCTAssertEqual(state.inbox.map(\.index), [7])
    }

    func testMergeKeepsEverythingWhenBatchIsNew() throws {
        var state = try SendTabProtocol.freshState()
        let commands = try (1...3).map {
            SendTabProtocol.PolledCommand(index: $0, tab: try tab(index: $0))
        }

        SendTabProtocol.merge(commands, into: &state)

        XCTAssertEqual(state.lastIndex, 3)
        XCTAssertEqual(state.inbox.map(\.index), [1, 2, 3])
    }

    /// A tab sent from a private window is never stored, but its command is
    /// handled: the index still moves past it.
    func testMergeDropsPrivateTabsAndStillAdvancesTheIndex() throws {
        var state = try SendTabProtocol.freshState()
        let privateTab = ReceivedTab(
            url: try url("https://private.example/"),
            title: "Private",
            fromDeviceName: "Zen on MacBook Pro",
            index: 2,
            isPrivate: true
        )
        let commands = [
            SendTabProtocol.PolledCommand(index: 1, tab: try tab(index: 1)),
            SendTabProtocol.PolledCommand(index: 2, tab: privateTab),
            SendTabProtocol.PolledCommand(index: 3, tab: try tab(index: 3))
        ]

        SendTabProtocol.merge(commands, into: &state)

        XCTAssertEqual(state.lastIndex, 3)
        XCTAssertEqual(state.inbox.map(\.index), [1, 3])
        XCTAssertFalse(state.inbox.contains { $0.isPrivate })
    }

    // MARK: - Registration

    func testRegisterPublishesKeysOncePerSessionAndDay() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        let keys = try await register(service, transport: transport, store: store)

        XCTAssertEqual(transport.requests.count, 1)
        XCTAssertEqual(transport.requests[0].method, "POST")
        XCTAssertEqual(transport.requests[0].url.path, "/v1/account/device")
        let device = try body(of: transport.requests[0])
        XCTAssertEqual(device["name"] as? String, "Tara Browser on iPhone")
        XCTAssertEqual(device["type"] as? String, "mobile")
        XCTAssertNil(device["id"], "a create must not carry an id")
        let commands = try XCTUnwrap(device["availableCommands"] as? [String: Any])
        let blob = try XCTUnwrap(commands[SendTabProtocol.command] as? String)
        XCTAssertEqual(try SendTabProtocol.keys(fromBlob: blob, kB: kB).publicKey, keys.key.publicKey.x963Representation)

        let state = try XCTUnwrap(store.load())
        XCTAssertEqual(state.deviceID, "self-id")
        XCTAssertEqual(state.sessionHash, SendTabProtocol.sessionHash(sessionToken))

        // Within the day and session the registration is a no-op.
        try await service.registerIfNeeded()
        XCTAssertEqual(transport.requests.count, 1)
    }

    /// A first write that fails is a storage error: registration stops before
    /// the POST, so this device never publishes keys it does not hold.
    func testRegisterStopsBeforeTheRequestWhenTheFirstWriteFails() async throws {
        let transport = FakeSyncTransport()
        let service = makeService(transport: transport, store: FailingInsertSendTabStateStore())

        do {
            try await service.registerIfNeeded()
            XCTFail("expected .storage")
        } catch {
            XCTAssertEqual(error as? SendTabError, .storage)
        }

        XCTAssertTrue(transport.requests.isEmpty, "nothing is published without a home for the keys")
    }

    func testRegisterFallsBackToCurrentDeviceOnCreateFailure() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        // errno 123: the record this app saved is gone from the account.
        transport.stubs = [
            .init(status: 400, body: try json(["errno": 123, "message": "Unknown device"])),
            .init(status: 200, body: try json([
                ["id": "self-id", "isCurrentDevice": true],
                ["id": "other-id", "isCurrentDevice": false]
            ])),
            .init(status: 200, body: try json(["id": "self-id"]))
        ]

        try await service.registerIfNeeded()

        XCTAssertEqual(transport.requests.count, 3)
        XCTAssertEqual(transport.requests[1].method, "GET")
        XCTAssertEqual(transport.requests[1].url.path, "/v1/account/devices")
        XCTAssertEqual(transport.requests[2].url.path, "/v1/account/device")
        XCTAssertEqual(try body(of: transport.requests[2])["id"] as? String, "self-id")
        XCTAssertEqual(store.load()?.deviceID, "self-id")
    }

    /// A failed device lookup is not "no current device": the error
    /// propagates, and the saved record keeps its id and position.
    func testRegisterRethrowsWhenTheDeviceLookupFails() async throws {
        var previous = try SendTabProtocol.freshState()
        previous.deviceID = "self-id"
        previous.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        previous.publishedKid = "stale-kid"
        previous.registeredAt = Date(timeIntervalSinceNow: -2 * 24 * 3600)
        previous.lastIndex = 2
        let store = MemorySendTabStateStore(previous)

        let transport = FakeSyncTransport()
        transport.stubs = [
            .init(status: 400, body: try json(["errno": 123, "message": "Unknown device"])),
            .init(error: URLError(.notConnectedToInternet))
        ]
        let service = makeService(transport: transport, store: store)

        do {
            try await service.registerIfNeeded()
            XCTFail("expected the failed lookup")
        } catch {
            XCTAssertFalse(error is FxADeviceError, "the network failure is not a device verdict")
            XCTAssertEqual(
                underlyingURLError(error)?.code,
                .notConnectedToInternet,
                "the offline failure is the one the lookup threw"
            )
        }

        XCTAssertEqual(transport.requests.count, 2, "no create without an answer from the account")
        XCTAssertEqual(transport.requests[1].url.path, "/v1/account/devices")
        let state = try XCTUnwrap(store.load())
        XCTAssertEqual(state.deviceID, "self-id")
        XCTAssertEqual(state.lastIndex, 2, "no cursor reset without a device list")
    }

    /// errno 124: the session already owns a device record — a create
    /// succeeded but its response was lost, so we hold keys but no id. The
    /// registration adopts that record and publishes the keys we retained.
    func testRegisterAdoptsTheSessionsDeviceOnSessionConflict() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        transport.stubs = [
            .init(status: 400, body: try json(["errno": 124, "message": "Device session conflict"])),
            .init(status: 200, body: try json([["id": "existing-id", "isCurrentDevice": true]])),
            .init(status: 200, body: try json(["id": "existing-id"]))
        ]

        try await service.registerIfNeeded()

        XCTAssertEqual(transport.requests.count, 3)
        XCTAssertNil(try body(of: transport.requests[0])["id"], "the create had no id to send")
        XCTAssertEqual(transport.requests[1].url.path, "/v1/account/devices")
        XCTAssertEqual(try body(of: transport.requests[2])["id"] as? String, "existing-id")
        let state = try XCTUnwrap(store.load())
        XCTAssertEqual(state.deviceID, "existing-id")
        // The retry publishes exactly the keys the first create published.
        let firstCommands = try XCTUnwrap(try body(of: transport.requests[0])["availableCommands"] as? [String: Any])
        let firstBlob = try XCTUnwrap(firstCommands[SendTabProtocol.command] as? String)
        let firstKeys = try SendTabProtocol.keys(fromBlob: firstBlob, kB: kB)
        let commands = try XCTUnwrap(try body(of: transport.requests[2])["availableCommands"] as? [String: Any])
        let blob = try XCTUnwrap(commands[SendTabProtocol.command] as? String)
        let published = try SendTabProtocol.keys(fromBlob: blob, kB: kB)
        XCTAssertEqual(published.publicKey, firstKeys.publicKey)
        XCTAssertEqual(published.authSecret, firstKeys.authSecret)
        XCTAssertEqual(
            published.publicKey,
            try SendTabProtocol.publicKey(for: state),
            "the retained keys are the ones published"
        )
        XCTAssertEqual(published.authSecret, state.authSecret)
    }

    /// With no device to adopt, a session conflict is rethrown instead of
    /// being retried forever.
    func testRegisterRethrowsTheSessionConflictWithNoCurrentDevice() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        transport.stubs = [
            .init(status: 400, body: try json(["errno": 124, "message": "Device session conflict"])),
            .init(status: 200, body: try json([]))
        ]

        do {
            try await service.registerIfNeeded()
            XCTFail("expected the session conflict")
        } catch let error as FxADeviceError {
            XCTAssertEqual(error.errno, FxADeviceError.deviceSessionConflict)
        }

        XCTAssertEqual(transport.requests.count, 2, "no second create without a device")
    }

    /// Only errno 123 means the saved record is gone. A transient failure
    /// keeps it, so a later attempt can still update the same device.
    func testRegisterKeepsTheSavedDeviceOnTransientFailure() async throws {
        var previous = try SendTabProtocol.freshState()
        previous.deviceID = "self-id"
        previous.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        previous.publishedKid = "stale-kid"
        previous.registeredAt = Date(timeIntervalSinceNow: -2 * 24 * 3600)
        let store = MemorySendTabStateStore(previous)

        let transport = FakeSyncTransport()
        transport.stubs = [.init(status: 500, body: try json(["error": "boom"]))]
        let service = makeService(transport: transport, store: store)

        do {
            try await service.registerIfNeeded()
            XCTFail("expected the server failure")
        } catch {
            XCTAssertFalse(error is FxADeviceError)
        }

        XCTAssertEqual(transport.requests.count, 1, "no lookup, no retry")
        XCTAssertEqual(store.load()?.deviceID, "self-id")
    }

    /// With no record of the session anywhere, registration creates a device
    /// afresh and resets the command position: a new device reads a new
    /// stream. Tabs already in the inbox are kept.
    func testRegisterCreatesANewDeviceWhenTheSavedOneIsUnknown() async throws {
        var previous = try SendTabProtocol.freshState()
        previous.deviceID = "gone-id"
        previous.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        previous.publishedKid = "stale-kid"
        previous.registeredAt = Date(timeIntervalSinceNow: -2 * 24 * 3600)
        previous.lastIndex = 7
        previous.inbox = [try tab(index: 7)]
        let store = MemorySendTabStateStore(previous)

        let transport = FakeSyncTransport()
        transport.stubs = [
            .init(status: 400, body: try json(["errno": 123, "message": "Unknown device"])),
            .init(status: 200, body: try json([])),
            .init(status: 200, body: try json(["id": "fresh-id"]))
        ]
        let service = makeService(transport: transport, store: store)

        try await service.registerIfNeeded()

        XCTAssertEqual(transport.requests.count, 3)
        XCTAssertEqual(try body(of: transport.requests[0])["id"] as? String, "gone-id")
        XCTAssertNil(try body(of: transport.requests[2])["id"], "a new device is created, not updated")
        let state = try XCTUnwrap(store.load())
        XCTAssertEqual(state.deviceID, "fresh-id")
        XCTAssertEqual(state.lastIndex, 0, "a new device reads a new command stream")
        XCTAssertEqual(state.inbox.map(\.index), [7], "tabs already received are kept")
    }

    /// Recovery that adopts a device the account already lists (a create whose
    /// response was lost) still switches command streams: the old device's
    /// cursor must not carry over, or the new device's first commands are skipped.
    func testRegisterResetsTheCursorWhenRecoveryAdoptsAnotherDevice() async throws {
        var previous = try SendTabProtocol.freshState()
        previous.deviceID = "gone-id"
        previous.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        previous.publishedKid = "stale-kid"
        previous.registeredAt = Date(timeIntervalSinceNow: -2 * 24 * 3600)
        previous.lastIndex = 100
        let store = MemorySendTabStateStore(previous)

        let transport = FakeSyncTransport()
        transport.stubs = [
            .init(status: 400, body: try json(["errno": 123, "message": "Unknown device"])),
            .init(status: 200, body: try json([["id": "replacement-id", "isCurrentDevice": true]])),
            .init(status: 200, body: try json(["id": "replacement-id"]))
        ]
        let service = makeService(transport: transport, store: store)

        try await service.registerIfNeeded()

        XCTAssertEqual(transport.requests.count, 3)
        XCTAssertEqual(try body(of: transport.requests[2])["id"] as? String, "replacement-id")
        let state = try XCTUnwrap(store.load())
        XCTAssertEqual(state.deviceID, "replacement-id")
        XCTAssertEqual(state.lastIndex, 0, "the adopted device reads its own command stream")
    }

    /// A create without an id that returns the id already stored is the same
    /// device another registrant adopted: its advanced cursor stays.
    func testRegisterKeepsTheCursorWhenTheNewDeviceIsTheStoredOne() async throws {
        var previous = try SendTabProtocol.freshState()
        previous.deviceID = "self-id"
        previous.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        previous.publishedKid = "stale-kid"
        previous.registeredAt = Date(timeIntervalSinceNow: -2 * 24 * 3600)
        previous.lastIndex = 7
        let store = MemorySendTabStateStore(previous)

        let transport = FakeSyncTransport()
        transport.stubs = [
            .init(status: 400, body: try json(["errno": 123, "message": "Unknown device"])),
            .init(status: 200, body: try json([])),
            .init(status: 200, body: try json(["id": "self-id"]))
        ]
        let service = makeService(transport: transport, store: store)

        try await service.registerIfNeeded()

        XCTAssertNil(try body(of: transport.requests[2])["id"], "a new device is created, not updated")
        let state = try XCTUnwrap(store.load())
        XCTAssertEqual(state.deviceID, "self-id")
        XCTAssertEqual(state.lastIndex, 7, "the stored cursor belongs to the same device")
    }

    /// The app and the ShareExtension share the state: a registration must
    /// merge into whatever the other process stored while its request was in
    /// flight, never write back the snapshot it started from.
    func testRegisterMergesIntoStateWrittenDuringTheRequest() async throws {
        var previous = try SendTabProtocol.freshState()
        previous.deviceID = "self-id"
        previous.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        previous.publishedKid = "stale-kid"
        previous.registeredAt = Date(timeIntervalSinceNow: -2 * 24 * 3600)
        previous.lastIndex = 2

        let lens = RecordingSendTabStateLock()
        let transport = FakeSyncTransport()
        let memory = MemorySendTabStateStore(previous)
        let store = TracingSendTabStateStore(memory, trace: lens)
        let service = makeService(transport: transport, store: store, lock: lens)
        transport.responder = { _, _ in
            // The ShareExtension polls two commands while the POST is out.
            var latest = store.load()!
            latest.lastIndex = 9
            latest.inbox = [try! self.tab(index: 8)]
            store.save(latest)
            lens.note("poll")
            return .init(status: 200, body: try! self.json(["id": "self-id"]))
        }

        try await service.registerIfNeeded()

        let state = try XCTUnwrap(memory.load())
        XCTAssertEqual(state.deviceID, "self-id")
        XCTAssertEqual(state.lastIndex, 9, "the index the other writer advanced survives")
        XCTAssertEqual(state.inbox.map(\.index), [8], "the inbox the other writer filled survives")
        // The commit's own read and write happen inside the cross-process
        // critical section.
        let events = lens.events
        let enter = try XCTUnwrap(events.firstIndex(of: "lock.enter"))
        let exit = try XCTUnwrap(events.lastIndex(of: "lock.exit"))
        XCTAssertEqual(
            Array(events[(enter + 1)..<exit]),
            ["store.load", "store.save"],
            "the commit re-reads and writes the state inside the cross-process lock"
        )
    }

    /// A response that comes back after a sign-out (here or in the
    /// ShareExtension) must not bring the cleared state back.
    func testRegisterWritesNothingAfterASignOutDuringTheRequest() async throws {
        let lens = RecordingSendTabStateLock()
        let store = MemorySendTabStateStore()
        let accountBox = MutableAccount(accountSnapshot)
        let transport = FakeSyncTransport()
        let service = SendTabService(
            transport: transport,
            store: store,
            lock: lens,
            account: { accountBox.snapshot },
            freshAccount: { accountBox.snapshot },
            deviceName: { "Tara Browser on iPhone" }
        )
        transport.responder = { _, _ in
            // The other process signs out while the POST is out.
            accountBox.snapshot = nil
            store.clear()
            lens.note("response")
            return .init(status: 200, body: try! self.json(["id": "self-id"]))
        }

        try await service.registerIfNeeded()

        XCTAssertNil(store.load(), "no state is written back after sign-out")
        XCTAssertEqual(
            Array(lens.events.suffix(3)),
            ["response", "lock.enter", "lock.exit"],
            "the response lands before the commit, which then writes nothing"
        )
    }

    /// Another registration can replace the keys while this one is out. The
    /// server holds those keys last, so this response is dropped: the stored
    /// state stays, and the next attempt republishes its keys.
    func testRegisterDiscardsTheResponseWhenAnotherRegistrationChangedTheKeys() async throws {
        var previous = try SendTabProtocol.freshState()
        previous.deviceID = "self-id"
        previous.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        previous.publishedKid = "stale-kid"
        previous.registeredAt = Date(timeIntervalSinceNow: -2 * 24 * 3600)
        previous.lastIndex = 2
        let store = MemorySendTabStateStore(previous)
        let transport = FakeSyncTransport()
        let service = makeService(transport: transport, store: store)
        let otherKeys = try SendTabProtocol.freshState()

        transport.responder = { _, _ in
            // The ShareExtension registered first, with its own keys.
            var latest = store.load()!
            latest.privateKey = otherKeys.privateKey
            latest.authSecret = otherKeys.authSecret
            latest.publishedKid = SendTabProtocol.kid(kB: self.kB)
            latest.registeredAt = Date()
            latest.lastIndex = 5
            store.save(latest)
            return .init(status: 200, body: try! self.json(["id": "other-id"]))
        }

        try await service.registerIfNeeded()

        let state = try XCTUnwrap(store.load())
        XCTAssertEqual(state.privateKey, otherKeys.privateKey, "the other registration's keys are kept")
        XCTAssertEqual(state.authSecret, otherKeys.authSecret)
        XCTAssertEqual(state.deviceID, "self-id")
        XCTAssertEqual(state.lastIndex, 5)
        XCTAssertNil(state.registeredAt, "the next registration republishes the stored keys")

        // And the next call does exactly that, with the stored keys.
        transport.responder = nil
        transport.stubs = [.init(status: 200, body: try json(["id": "self-id"]))]
        try await service.registerIfNeeded()

        let request = try XCTUnwrap(transport.requests.last)
        XCTAssertEqual(try body(of: request)["id"] as? String, "self-id")
        let commands = try XCTUnwrap(try body(of: request)["availableCommands"] as? [String: Any])
        let blob = try XCTUnwrap(commands[SendTabProtocol.command] as? String)
        XCTAssertEqual(
            try SendTabProtocol.keys(fromBlob: blob, kB: kB).publicKey,
            try SendTabProtocol.publicKey(for: otherKeys)
        )
    }

    /// The first write is insert-only: when the ShareExtension registered
    /// first, this process publishes the keys that are already stored and
    /// leaves their inbox and command position alone.
    func testRegisterAdoptsStateAnotherProcessInsertedFirst() async throws {
        var shared = try SendTabProtocol.freshState()
        shared.deviceID = "shared-id"
        shared.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        shared.publishedKid = "stale-kid"
        shared.registeredAt = Date(timeIntervalSinceNow: -2 * 24 * 3600)
        shared.lastIndex = 4
        shared.inbox = [try tab(index: 4)]
        let store = RacingSendTabStateStore(shared)

        let transport = FakeSyncTransport()
        transport.stubs = [.init(status: 200, body: try json(["id": "shared-id"]))]
        let service = makeService(transport: transport, store: store)

        try await service.registerIfNeeded()

        let commands = try XCTUnwrap(try body(of: transport.requests[0])["availableCommands"] as? [String: Any])
        let blob = try XCTUnwrap(commands[SendTabProtocol.command] as? String)
        XCTAssertEqual(
            try SendTabProtocol.keys(fromBlob: blob, kB: kB).publicKey,
            try SendTabProtocol.publicKey(for: shared),
            "the keys stored by the other process are the ones published"
        )
        let state = try XCTUnwrap(store.load())
        XCTAssertEqual(state.privateKey, shared.privateKey)
        XCTAssertEqual(state.authSecret, shared.authSecret)
        XCTAssertEqual(state.lastIndex, 4, "the cursor is not overwritten")
        XCTAssertEqual(state.inbox.map(\.index), [4], "the inbox is not overwritten")
        XCTAssertEqual(state.deviceID, "shared-id")
    }

    func testNewSessionIsANewDevice() async throws {
        var previous = try SendTabProtocol.freshState()
        previous.deviceID = "old-device"
        previous.sessionHash = SendTabProtocol.sessionHash("ff")
        previous.lastIndex = 7
        previous.inbox = [try tab(index: 7)]
        let store = MemorySendTabStateStore(previous)

        let transport = FakeSyncTransport()
        transport.stubs = [.init(status: 200, body: try json(["id": "new-device"]))]
        let service = makeService(transport: transport, store: store)

        try await service.registerIfNeeded()

        XCTAssertNil(try body(of: transport.requests[0])["id"], "a new session creates a new device")
        let state = try XCTUnwrap(store.load())
        XCTAssertEqual(state.deviceID, "new-device")
        XCTAssertEqual(state.lastIndex, 0)
        XCTAssertTrue(state.inbox.isEmpty)
        let drained = await service.drainInbox()
        XCTAssertTrue(drained.isEmpty)
    }

    /// A new kB means a new kid, so the published blob must be re-sealed even
    /// inside the daily window.
    func testKeyChangeReregistersWithTheNewKid() async throws {
        let accountBox = MutableAccount(accountSnapshot)
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = SendTabService(
            transport: transport,
            store: store,
            account: { accountBox.snapshot },
            freshAccount: { accountBox.snapshot },
            deviceName: { "Tara Browser on iPhone" }
        )
        transport.stubs = [.init(status: 200, body: try json(["id": "self-id"]))]
        try await service.registerIfNeeded()
        XCTAssertEqual(store.load()?.publishedKid, SendTabProtocol.kid(kB: kB))

        let rotatedKB = Data(repeating: 0x77, count: 32)
        accountBox.snapshot = AccountSnapshot(
            email: accountSnapshot.email,
            uid: accountSnapshot.uid,
            sessionTokenHex: sessionToken,
            kBHex: FxACrypto.hex(rotatedKB)
        )
        transport.stubs = [.init(status: 200, body: try json(["id": "self-id"]))]
        try await service.registerIfNeeded()

        XCTAssertEqual(transport.requests.count, 2, "the key change re-registers")
        XCTAssertEqual(try body(of: transport.requests[1])["id"] as? String, "self-id", "an update, not a new device")
        let commands = try XCTUnwrap(try body(of: transport.requests[1])["availableCommands"] as? [String: Any])
        let blob = try XCTUnwrap(commands[SendTabProtocol.command] as? String)
        XCTAssertEqual(try SendTabProtocol.keys(fromBlob: blob, kB: rotatedKB).publicKey.count, 65)
        XCTAssertEqual(store.load()?.publishedKid, SendTabProtocol.kid(kB: rotatedKB))
    }

    func testNotSignedIn() async throws {
        let service = SendTabService(
            transport: FakeSyncTransport(),
            store: MemorySendTabStateStore(),
            account: { nil },
            freshAccount: { nil },
            deviceName: { "Tara Browser on iPhone" }
        )
        do {
            try await service.registerIfNeeded()
            XCTFail("expected .notSignedIn")
        } catch {
            XCTAssertEqual(error as? SendTabError, .notSignedIn)
        }
    }

    func testDemoAccountIsNotSignedIn() async throws {
        let demo = AccountSnapshot(
            email: "demo@example.com",
            uid: "demo",
            sessionTokenHex: sessionToken,
            kBHex: FxACrypto.hex(kB),
            isDemo: true
        )
        let service = makeService(transport: FakeSyncTransport(), store: MemorySendTabStateStore(), account: demo)
        do {
            _ = try await service.devices()
            XCTFail("expected .notSignedIn")
        } catch {
            XCTAssertEqual(error as? SendTabError, .notSignedIn)
        }
    }

    // MARK: - Device list

    func testDevicesDropCurrentDeviceAndSortByLastAccess() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        _ = try await register(service, transport: transport, store: store)
        transport.stubs = [.init(status: 200, body: try json([
            [
                "id": "self-id", "name": "Tara Browser on iPhone", "isCurrentDevice": true,
                "availableCommands": [SendTabProtocol.command: "self-blob"]
            ],
            [
                "id": "mac", "name": "Zen on MacBook Pro", "type": "desktop", "lastAccessTime": 100,
                "availableCommands": [SendTabProtocol.command: "mac-blob"]
            ],
            [
                "id": "pixel", "name": "Firefox on Pixel", "type": "mobile", "lastAccessTime": 200,
                "availableCommands": [SendTabProtocol.command: "pixel-blob"]
            ],
            ["id": "tv", "name": "TV", "type": "tv", "lastAccessTime": 300]
        ]))]

        let devices = try await service.devices()

        XCTAssertEqual(devices.map(\.id), ["pixel", "mac"])
        XCTAssertEqual(devices.first?.type, "mobile")
        XCTAssertEqual(devices.first?.keysBlob, "pixel-blob")
    }

    /// FxA's `type` is the only kind the account gives a device, so the
    /// row's icon is exactly that field: a desktop browser draws a laptop
    /// whatever its name says, and a device that states no kind draws the
    /// generic device rather than being assumed to be a desktop.
    func testDeviceListTypesDriveTheRowIcons() throws {
        let blob = [SendTabProtocol.command: "blob"]
        let list: [[String: Any]] = [
            [
                "id": "twilight", "name": "kjell’s Twilight on Kjells-MacBook", "type": "desktop",
                "lastAccessTime": 400, "availableCommands": blob
            ],
            ["id": "pixel", "name": "Firefox on Pixel", "type": "mobile",
             "lastAccessTime": 300, "availableCommands": blob],
            ["id": "pad", "name": "Firefox on iPad", "type": "tablet",
             "lastAccessTime": 200, "availableCommands": blob],
            ["id": "mystery", "name": "Some device",
             "lastAccessTime": 100, "availableCommands": blob]
        ]
        let response = try JSONSerialization.jsonObject(with: try json(list))
        let devices = SendTabProtocol.devices(from: response)
        let byID = Dictionary(uniqueKeysWithValues: devices.map { ($0.id, $0) })

        XCTAssertEqual(devices.map(\.id), ["twilight", "pixel", "pad", "mystery"])
        XCTAssertEqual(byID["mystery"]?.type, "")
        XCTAssertEqual(SendToDeviceKind.symbol(for: try XCTUnwrap(byID["twilight"]?.type)), "laptopcomputer")
        XCTAssertEqual(SendToDeviceKind.symbol(for: try XCTUnwrap(byID["pixel"]?.type)), "iphone")
        XCTAssertEqual(SendToDeviceKind.symbol(for: try XCTUnwrap(byID["pad"]?.type)), "ipad")
        XCTAssertEqual(SendToDeviceKind.symbol(for: try XCTUnwrap(byID["mystery"]?.type)), "laptopcomputer.and.iphone")
    }

    // MARK: - Sending

    func testSendEncryptsForTheTargetDevice() async throws {
        let targetKey = P256.KeyAgreement.PrivateKey()
        let targetAuthSecret = try SyncCrypto.secureRandomBytes(16)
        let target = SendTabDevice(
            id: "mac",
            name: "Zen on MacBook Pro",
            type: "desktop",
            keysBlob: try SendTabProtocol.keysBlob(
                kB: kB,
                publicKey: targetKey.publicKey.x963Representation,
                authSecret: targetAuthSecret
            )
        )
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        _ = try await register(service, transport: transport, store: store)
        transport.stubs = [.init(status: 200, body: try json([:]))]

        try await service.send(url: try url("https://example.com/read"), title: "Read me", to: target)

        XCTAssertEqual(transport.requests.count, 2)
        let request = transport.requests[1]
        XCTAssertEqual(request.url.path, "/v1/account/devices/invoke_command")
        let sent = try body(of: request)
        XCTAssertEqual(sent["command"] as? String, SendTabProtocol.command)
        XCTAssertEqual(sent["target"] as? String, "mac")
        let payload = try XCTUnwrap(sent["payload"] as? [String: Any])
        let encrypted = try XCTUnwrap((payload["encrypted"] as? String).flatMap(Data.init(base64URL:)))
        let plain = try WebPushECE.decrypt(encrypted, privateKey: targetKey, authSecret: targetAuthSecret)
        let parsed = try XCTUnwrap(try JSONSerialization.jsonObject(with: plain) as? [String: Any])
        let entries = try XCTUnwrap(parsed["entries"] as? [[String: Any]])
        XCTAssertEqual(entries.count, 1)
        XCTAssertEqual(entries[0]["url"] as? String, "https://example.com/read")
        XCTAssertEqual(entries[0]["title"] as? String, "Read me")
        XCTAssertEqual(entries[0]["private"] as? Bool, false)
        XCTAssertEqual((parsed["flowID"] as? String)?.count, 12)
        XCTAssertEqual((parsed["streamID"] as? String)?.count, 12)
    }

    func testSendToDeviceWithAForeignKidNeedsReconnect() async throws {
        let target = SendTabDevice(
            id: "mac",
            name: "Zen on MacBook Pro",
            type: "desktop",
            keysBlob: try SendTabProtocol.keysBlob(
                kB: Data(repeating: 0x11, count: 32),
                publicKey: P256.KeyAgreement.PrivateKey().publicKey.x963Representation,
                authSecret: try SyncCrypto.secureRandomBytes(16)
            )
        )
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        _ = try await register(service, transport: transport, store: store)

        do {
            try await service.send(url: try url("https://example.com/"), title: "Read me", to: target)
            XCTFail("expected .deviceNeedsReconnect")
        } catch {
            XCTAssertEqual(error as? SendTabError, .deviceNeedsReconnect)
        }
        XCTAssertEqual(transport.requests.count, 1, "nothing is invoked for an unreadable device")
    }

    func testSendRejectsNonWebURLs() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        _ = try await register(service, transport: transport, store: store)
        let target = SendTabDevice(id: "mac", name: "Mac", type: "desktop", keysBlob: "{}")

        do {
            try await service.send(url: try url("file:///etc/hosts"), title: "Hosts", to: target)
            XCTFail("expected .invalidURL")
        } catch {
            XCTAssertEqual(error as? SendTabError, .invalidURL)
        }
    }

    // MARK: - Receiving

    func testReceiveMakesOneTabPerCommand() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        let keys = try await register(service, transport: transport, store: store)
        let messages = [
            try message(index: 1, url: "https://one.example/", title: "One", sender: "mac", key: keys.key, authSecret: keys.authSecret),
            try message(index: 2, url: "https://two.example/", title: "Two", sender: "mac", key: keys.key, authSecret: keys.authSecret),
            try message(index: 3, url: "https://three.example/", title: "Three", sender: "mac", key: keys.key, authSecret: keys.authSecret)
        ]
        transport.stubs = [
            .init(status: 200, body: try json(["index": 3, "last": true, "messages": messages])),
            .init(status: 200, body: try json([
                ["id": "self-id", "name": "Tara Browser on iPhone", "isCurrentDevice": true],
                ["id": "mac", "name": "Zen on MacBook Pro", "isCurrentDevice": false]
            ]))
        ]

        try await service.receive()

        let tabs = await service.drainInbox()
        XCTAssertEqual(tabs.map(\.index), [1, 2, 3], "every command becomes its own tab")
        XCTAssertEqual(tabs.map { $0.url.absoluteString }, [
            "https://one.example/", "https://two.example/", "https://three.example/"
        ])
        XCTAssertEqual(tabs.map(\.title), ["One", "Two", "Three"])
        XCTAssertEqual(tabs.first?.fromDeviceName, "Zen on MacBook Pro")

        XCTAssertTrue(transport.requests[1].url.query?.contains("index=1") == true, "poll starts at lastIndex + 1")
        XCTAssertEqual(store.load()?.lastIndex, 3)
        XCTAssertEqual(store.load()?.inbox.count, 0, "draining clears the persisted inbox")

        let second = await service.drainInbox()
        XCTAssertTrue(second.isEmpty)
    }

    func testReceiveSkipsAlreadyHandledIndices() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        let keys = try await register(service, transport: transport, store: store)

        transport.stubs = [
            .init(status: 200, body: try json(["last": true, "messages": [
                try message(index: 1, url: "https://one.example/", title: "One", sender: "mac", key: keys.key, authSecret: keys.authSecret)
            ]])),
            .init(status: 200, body: try json([["id": "mac", "name": "Zen on MacBook Pro"]]))
        ]
        try await service.receive()
        let first = await service.drainInbox()
        XCTAssertEqual(first.map(\.index), [1])

        // A server that repeats a handled command must not deliver it twice.
        transport.stubs = [
            .init(status: 200, body: try json(["last": true, "messages": [
                try message(index: 1, url: "https://one.example/", title: "One", sender: "mac", key: keys.key, authSecret: keys.authSecret),
                try message(index: 2, url: "https://two.example/", title: "Two", sender: "mac", key: keys.key, authSecret: keys.authSecret)
            ]])),
            .init(status: 200, body: try json([["id": "mac", "name": "Zen on MacBook Pro"]]))
        ]
        try await service.receive()
        let second = await service.drainInbox()
        XCTAssertEqual(second.map(\.index), [2])
        XCTAssertEqual(store.load()?.lastIndex, 2)
        XCTAssertTrue(transport.requests[3].url.query?.contains("index=2") == true)
    }

    func testReceiveEmptyMessagesNeverMoveIndex() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        _ = try await register(service, transport: transport, store: store)
        transport.stubs = [.init(status: 200, body: try json(["index": 9, "last": true, "messages": []]))]

        try await service.receive()

        XCTAssertEqual(store.load()?.lastIndex, 0, "the top-level index is not a handled index")
        let tabs = await service.drainInbox()
        XCTAssertTrue(tabs.isEmpty)
    }

    func testReceiveAdvancesPastUnreadableAndForeignCommands() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        let keys = try await register(service, transport: transport, store: store)
        transport.stubs = [
            .init(status: 200, body: try json(["last": true, "messages": [
                try message(index: 1, url: "https://one.example/", title: "One", sender: "mac", key: keys.key, authSecret: keys.authSecret, command: "https://identity.mozilla.com/cmd/other"),
                ["index": 2, "data": ["command": SendTabProtocol.command, "payload": ["encrypted": "AAAA"], "sender": "mac"]]
            ]])),
            .init(status: 200, body: try json([["id": "mac", "name": "Zen on MacBook Pro"]]))
        ]

        try await service.receive()

        let tabs = await service.drainInbox()
        XCTAssertTrue(tabs.isEmpty)
        XCTAssertEqual(store.load()?.lastIndex, 2, "ignored commands still advance the index")
    }

    func testReceiveFollowsPagesUntilLast() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        let keys = try await register(service, transport: transport, store: store)
        transport.stubs = [
            .init(status: 200, body: try json(["last": false, "messages": [
                try message(index: 1, url: "https://one.example/", title: "One", sender: "mac", key: keys.key, authSecret: keys.authSecret)
            ]])),
            .init(status: 200, body: try json([["id": "mac", "name": "Zen on MacBook Pro"]])),
            .init(status: 200, body: try json(["last": true, "messages": [
                try message(index: 2, url: "https://two.example/", title: "Two", sender: "mac", key: keys.key, authSecret: keys.authSecret)
            ]]))
        ]

        try await service.receive()

        let tabs = await service.drainInbox()
        XCTAssertEqual(tabs.map(\.index), [1, 2])
        XCTAssertEqual(store.load()?.lastIndex, 2)
        XCTAssertEqual(transport.requests.count, 4)
        XCTAssertTrue(transport.requests[1].url.query?.contains("index=1") == true)
        XCTAssertTrue(transport.requests[3].url.query?.contains("index=2") == true)
    }

    /// A write that would land after the account changed belongs to nobody:
    /// the polled commands are discarded rather than stored under a session
    /// that is no longer signed in.
    func testReceiveDiscardsCommandsWhenTheAccountChangesDuringThePoll() async throws {
        var state = try SendTabProtocol.freshState()
        state.deviceID = "self-id"
        state.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        state.publishedKid = SendTabProtocol.kid(kB: kB)
        state.registeredAt = Date()
        let store = MemorySendTabStateStore(state)

        let accountBox = MutableAccount(accountSnapshot)
        let transport = FakeSyncTransport()
        let service = SendTabService(
            transport: transport,
            store: store,
            account: { accountBox.snapshot },
            freshAccount: { accountBox.snapshot },
            deviceName: { "Tara Browser on iPhone" }
        )
        let keys = (
            try P256.KeyAgreement.PrivateKey(rawRepresentation: state.privateKey),
            state.authSecret
        )
        let otherAccount = AccountSnapshot(
            email: "other@example.com",
            uid: "uid-2",
            sessionTokenHex: String(repeating: "b2", count: 32),
            kBHex: FxACrypto.hex(kB)
        )
        transport.responder = { _, _ in
            accountBox.snapshot = otherAccount
            return .init(status: 200, body: try! self.json(["last": true, "messages": [
                try! self.message(
                    index: 1,
                    url: "https://one.example/",
                    title: "One",
                    sender: "mac",
                    key: keys.0,
                    authSecret: keys.1
                )
            ]]))
        }

        try await service.receive()

        XCTAssertEqual(store.load()?.lastIndex, 0, "nothing lands for an account that is gone")
        XCTAssertTrue(store.load()?.inbox.isEmpty == true)
    }

    /// A page answers the device that asked for it. A registration that
    /// replaced the device during the request reads another stream, so its
    /// page is discarded rather than applied to the new device's cursor.
    func testReceiveDiscardsAPageForAReplacedDevice() async throws {
        var state = try SendTabProtocol.freshState()
        state.deviceID = "self-id"
        state.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        state.publishedKid = SendTabProtocol.kid(kB: kB)
        state.registeredAt = Date()
        state.lastIndex = 0
        let store = MemorySendTabStateStore(state)
        let keys = (
            try P256.KeyAgreement.PrivateKey(rawRepresentation: state.privateKey),
            state.authSecret
        )
        let transport = FakeSyncTransport()
        let service = makeService(transport: transport, store: store)
        transport.responder = { _, request in
            if request.url.path.contains("commands") {
                // Another registrant replaces the device while the poll is out.
                var latest = store.load()!
                latest.deviceID = "other-id"
                store.save(latest)
                return .init(status: 200, body: try! self.json(["last": true, "messages": [
                    try! self.message(
                        index: 1,
                        url: "https://one.example/",
                        title: "One",
                        sender: "mac",
                        key: keys.0,
                        authSecret: keys.1
                    )
                ]]))
            }
            return .init(status: 200, body: try! self.json([["id": "mac", "name": "Zen on MacBook Pro"]]))
        }

        try await service.receive()

        let stored = try XCTUnwrap(store.load())
        XCTAssertEqual(stored.deviceID, "other-id")
        XCTAssertEqual(stored.lastIndex, 0, "the replaced device's cursor is not moved")
        XCTAssertTrue(stored.inbox.isEmpty, "the page belongs to a device that is gone")
    }

    // MARK: - Drain

    func testDrainDropsTabsStoredForAnotherSession() async throws {
        var state = try SendTabProtocol.freshState()
        state.deviceID = "old-id"
        state.sessionHash = SendTabProtocol.sessionHash("ff")
        state.inbox = [try tab(index: 4)]
        let store = MemorySendTabStateStore(state)
        let service = makeService(transport: FakeSyncTransport(), store: store)

        let tabs = await service.drainInbox()

        XCTAssertTrue(tabs.isEmpty)
        XCTAssertTrue(store.load()?.inbox.isEmpty == true, "the stale inbox is cleared")
    }

    func testDrainWithNoAccountDropsTheInbox() async throws {
        var state = try SendTabProtocol.freshState()
        state.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        state.inbox = [try tab(index: 5)]
        let store = MemorySendTabStateStore(state)
        let service = SendTabService(
            transport: FakeSyncTransport(),
            store: store,
            account: { nil },
            freshAccount: { nil },
            deviceName: { "Tara Browser on iPhone" }
        )

        let tabs = await service.drainInbox()

        XCTAssertTrue(tabs.isEmpty)
        XCTAssertTrue(store.load()?.inbox.isEmpty == true)
    }

    /// A failed poll is no reason to lose what earlier polls already stored.
    func testDrainKeepsTheActiveSessionsTabsAfterAFailedPoll() async throws {
        var state = try SendTabProtocol.freshState()
        state.deviceID = "self-id"
        state.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        state.publishedKid = SendTabProtocol.kid(kB: kB)
        state.registeredAt = Date()
        state.inbox = [try tab(index: 3)]
        let store = MemorySendTabStateStore(state)

        let transport = FakeSyncTransport()
        transport.stubs = [.init(error: URLError(.notConnectedToInternet))]
        let service = makeService(transport: transport, store: store)

        do {
            try await service.receive()
            XCTFail("expected the network failure")
        } catch {
            // Offline: the next resume tries again.
        }

        let tabs = await service.drainInbox()

        XCTAssertEqual(tabs.map(\.index), [3])
        XCTAssertTrue(store.load()?.inbox.isEmpty == true)
    }

    /// A Keychain read that fails is not a sign-out: the inbox and the cursor
    /// wait for the next poll instead of being cleared.
    func testDrainLeavesTheInboxWhenTheFreshAccountReadFails() async throws {
        var state = try SendTabProtocol.freshState()
        state.deviceID = "self-id"
        state.sessionHash = SendTabProtocol.sessionHash(sessionToken)
        state.publishedKid = SendTabProtocol.kid(kB: kB)
        state.registeredAt = Date()
        state.lastIndex = 3
        state.inbox = [try tab(index: 3)]
        let store = MemorySendTabStateStore(state)
        let service = SendTabService(
            transport: FakeSyncTransport(),
            store: store,
            account: { self.accountSnapshot },
            freshAccount: { throw SyncError.storageUnavailable },
            deviceName: { "Tara Browser on iPhone" }
        )

        let tabs = await service.drainInbox()

        XCTAssertTrue(tabs.isEmpty)
        let stored = try XCTUnwrap(store.load())
        XCTAssertEqual(stored.inbox.map(\.index), [3], "the inbox is intact")
        XCTAssertEqual(stored.lastIndex, 3, "the cursor is intact")
    }

    // MARK: - Sign-out

    func testResetDropsKeysDeviceIndexAndInbox() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        let keys = try await register(service, transport: transport, store: store)
        transport.stubs = [
            .init(status: 200, body: try json(["last": true, "messages": [
                try message(index: 1, url: "https://one.example/", title: "One", sender: "mac", key: keys.key, authSecret: keys.authSecret)
            ]])),
            .init(status: 200, body: try json([["id": "mac", "name": "Zen on MacBook Pro"]]))
        ]
        try await service.receive()
        XCTAssertNotNil(store.load())

        await service.reset(session: SendTabProtocol.sessionHash(sessionToken))

        XCTAssertNil(store.load())
        let tabs = await service.drainInbox()
        XCTAssertTrue(tabs.isEmpty)
    }

    /// Sign-out's reset is queued behind the account going away. A sign-in
    /// that completes its registration first keeps its state: it is not the
    /// departing session's to clear.
    func testResetKeepsAnotherSessionsCompletedState() async throws {
        var other = try SendTabProtocol.freshState()
        other.deviceID = "other-id"
        other.sessionHash = SendTabProtocol.sessionHash(String(repeating: "b2", count: 32))
        other.publishedKid = SendTabProtocol.kid(kB: kB)
        other.registeredAt = Date()
        other.lastIndex = 5
        let store = MemorySendTabStateStore(other)
        let service = makeService(transport: FakeSyncTransport(), store: store)

        await service.reset(session: SendTabProtocol.sessionHash(sessionToken))

        let kept = try XCTUnwrap(store.load())
        XCTAssertEqual(kept.sessionHash, other.sessionHash, "another account's state stays")
        XCTAssertEqual(kept.deviceID, "other-id")
        XCTAssertEqual(kept.lastIndex, 5)

        // The departing session's own record still goes.
        await service.reset(session: other.sessionHash)
        XCTAssertNil(store.load())
    }
}

/// Test-side account source whose value can change between calls.
final class MutableAccount: @unchecked Sendable {
    var snapshot: AccountSnapshot?

    init(_ snapshot: AccountSnapshot?) {
        self.snapshot = snapshot
    }
}

/// Test double for the cross-process lock: it excludes like the real one and
/// records when each critical section runs, so tests can assert ordering
/// against events they trigger themselves.
final class RecordingSendTabStateLock: SendTabStateLocking, @unchecked Sendable {
    private let mutex = NSRecursiveLock()
    private var recorded: [String] = []

    var events: [String] {
        mutex.withLock { recorded }
    }

    func note(_ event: String) {
        mutex.withLock { recorded.append(event) }
    }

    func withLock<T>(_ body: () throws -> T) rethrows -> T {
        mutex.lock()
        defer { mutex.unlock() }
        note("lock.enter")
        defer { note("lock.exit") }
        return try body()
    }
}

/// Test-side state store; the real one is the Keychain.
final class MemorySendTabStateStore: SendTabStateStore, @unchecked Sendable {
    private let lock = NSLock()
    private var state: SendTabState?

    init(_ state: SendTabState? = nil) {
        self.state = state
    }

    func load() -> SendTabState? {
        lock.withLock { state }
    }

    func insertIfAbsent(_ state: SendTabState) throws -> SendTabState {
        lock.withLock {
            if let existing = self.state { return existing }
            self.state = state
            return state
        }
    }

    func save(_ state: SendTabState) {
        lock.withLock { self.state = state }
    }

    func clear() {
        lock.withLock { state = nil }
    }
}

/// A store that looks empty to the first read and holds another process's
/// state from then on, as a cross-process write racing registration would.
final class RacingSendTabStateStore: SendTabStateStore, @unchecked Sendable {
    private let lock = NSLock()
    private var state: SendTabState?
    private var reads = 0

    init(_ existing: SendTabState) {
        state = existing
    }

    func load() -> SendTabState? {
        lock.withLock {
            reads += 1
            return reads == 1 ? nil : state
        }
    }

    func insertIfAbsent(_ state: SendTabState) throws -> SendTabState {
        lock.withLock {
            if let existing = self.state { return existing }
            self.state = state
            return state
        }
    }

    func save(_ state: SendTabState) {
        lock.withLock { self.state = state }
    }

    func clear() {
        lock.withLock { state = nil }
    }
}

/// A store whose reads and writes land in the same event trace as the lock,
/// so a test can prove the commit happens inside the critical section.
final class TracingSendTabStateStore: SendTabStateStore, @unchecked Sendable {
    private let base: SendTabStateStore
    private let trace: RecordingSendTabStateLock

    init(_ base: SendTabStateStore, trace: RecordingSendTabStateLock) {
        self.base = base
        self.trace = trace
    }

    func load() -> SendTabState? {
        trace.note("store.load")
        return base.load()
    }

    func insertIfAbsent(_ state: SendTabState) throws -> SendTabState {
        trace.note("store.insert")
        return try base.insertIfAbsent(state)
    }

    func save(_ state: SendTabState) {
        trace.note("store.save")
        base.save(state)
    }

    func clear() {
        trace.note("store.clear")
        base.clear()
    }
}

/// A store whose first write fails, as an unavailable Keychain would.
final class FailingInsertSendTabStateStore: SendTabStateStore, @unchecked Sendable {
    func load() -> SendTabState? { nil }

    func insertIfAbsent(_ state: SendTabState) throws -> SendTabState {
        throw SendTabError.storage
    }

    func save(_ state: SendTabState) {}

    func clear() {}
}
