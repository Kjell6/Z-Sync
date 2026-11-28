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

    private func makeService(
        transport: SyncHTTPTransport,
        store: SendTabStateStore,
        account snapshot: AccountSnapshot? = nil
    ) -> SendTabService {
        let snapshot = snapshot ?? accountSnapshot
        return SendTabService(
            transport: transport,
            store: store,
            account: { snapshot },
            deviceName: { "Z-Sync on iPhone" },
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
        XCTAssertEqual(device["name"] as? String, "Z-Sync on iPhone")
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

    func testRegisterFallsBackToCurrentDeviceOnCreateFailure() async throws {
        let transport = FakeSyncTransport()
        let store = MemorySendTabStateStore()
        let service = makeService(transport: transport, store: store)
        transport.stubs = [
            .init(status: 400, body: try json(["error": "invalid", "message": "device exists"])),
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
            deviceName: { "Z-Sync on iPhone" }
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
            deviceName: { "Z-Sync on iPhone" }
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
                "id": "self-id", "name": "Z-Sync on iPhone", "isCurrentDevice": true,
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
                ["id": "self-id", "name": "Z-Sync on iPhone", "isCurrentDevice": true],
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

        await service.reset()

        XCTAssertNil(store.load())
        let tabs = await service.drainInbox()
        XCTAssertTrue(tabs.isEmpty)
    }
}

/// Test-side account source whose value can change between calls.
final class MutableAccount: @unchecked Sendable {
    var snapshot: AccountSnapshot?

    init(_ snapshot: AccountSnapshot?) {
        self.snapshot = snapshot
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

    func save(_ state: SendTabState) {
        lock.withLock { self.state = state }
    }

    func clear() {
        lock.withLock { state = nil }
    }
}
