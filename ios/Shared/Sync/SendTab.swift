import CryptoKit
import Foundation
import Security
import UIKit

/// A device on the Firefox account that publishes send-tab keys.
struct SendTabDevice: Identifiable, Hashable, Sendable {
    let id: String
    let name: String
    /// "desktop", "mobile", "tablet", … as the device reports itself; empty
    /// when the account's list carries no kind.
    let type: String
    /// The device's send-tab keys as published: an encrypted JSON string.
    let keysBlob: String
}

/// A tab another device sent here, as this app keeps it.
struct ReceivedTab: Codable, Hashable, Sendable {
    let url: URL
    let title: String?
    let fromDeviceName: String?
    /// The account command index, monotonic per account.
    let index: Int
    /// Firefox can send a tab from one of its private windows. It is never
    /// kept: private browsing in this app owns its own data stores, so such a
    /// tab is dropped before it reaches the inbox.
    let isPrivate: Bool

    init(url: URL, title: String?, fromDeviceName: String?, index: Int, isPrivate: Bool = false) {
        self.url = url
        self.title = title
        self.fromDeviceName = fromDeviceName
        self.index = index
        self.isPrivate = isPrivate
    }

    private enum CodingKeys: String, CodingKey {
        case url, title, fromDeviceName, index, isPrivate
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        url = try c.decode(URL.self, forKey: .url)
        title = try c.decodeIfPresent(String.self, forKey: .title)
        fromDeviceName = try c.decodeIfPresent(String.self, forKey: .fromDeviceName)
        index = try c.decode(Int.self, forKey: .index)
        // Written before the flag existed, and absent from older payloads.
        isPrivate = try c.decodeIfPresent(Bool.self, forKey: .isPrivate) ?? false
    }
}

enum SendTabError: LocalizedError, Equatable {
    case notSignedIn
    case noDevices
    case deviceNeedsReconnect
    case invalidURL
    case storage
    case server(String)

    var errorDescription: String? {
        switch self {
        case .notSignedIn:
            "Sign in with your Firefox account to send tabs."
        case .noDevices:
            "No other device is signed in to this Firefox account."
        case .deviceNeedsReconnect:
            "That device's keys can't be read. Open Firefox or Zen on it once, then try again."
        case .invalidURL:
            "Only web links can be sent to another device."
        case .storage:
            "Send Tab couldn't save its state on this device."
        case .server(let message):
            message
        }
    }
}

/// Send Tab over Firefox Account device commands: the protocol Firefox and
/// Zen use. This app registers itself as a device, publishes its send-tab
/// keys under the `open-uri` command, encrypts a tab for the target device,
/// and polls the account for tabs other devices sent here.
protocol SendTabProviding: Sendable {
    func registerIfNeeded() async throws
    func devices() async throws -> [SendTabDevice]
    func send(url: URL, title: String, to device: SendTabDevice) async throws
    func receive() async throws
    func drainInbox() async -> [ReceivedTab]
    /// Clears what belongs to the session that signed out. A record another
    /// sign-in completed in the meantime is left alone; nil clears everything.
    func reset(session: String?) async
}

/// What this device keeps for Send Tab. One Codable blob, so the command
/// index and the inbox advance in a single write.
struct SendTabState: Codable, Equatable, Sendable {
    /// Raw representation of a P-256 key-agreement private key.
    var privateKey: Data
    var authSecret: Data
    var deviceID: String?
    /// Hash of the session token that registered the device: a new sign-in is
    /// a new device on the account.
    var sessionHash: String?
    /// The kid published with the keys; a changed kB means the published blob
    /// was sealed with a key no one can read any more.
    var publishedKid: String?
    var registeredAt: Date?
    /// The highest command index already handled.
    var lastIndex: Int
    /// Tabs received but not yet taken by the UI.
    var inbox: [ReceivedTab]

    init(
        privateKey: Data,
        authSecret: Data,
        deviceID: String? = nil,
        sessionHash: String? = nil,
        publishedKid: String? = nil,
        registeredAt: Date? = nil,
        lastIndex: Int = 0,
        inbox: [ReceivedTab] = []
    ) {
        self.privateKey = privateKey
        self.authSecret = authSecret
        self.deviceID = deviceID
        self.sessionHash = sessionHash
        self.publishedKid = publishedKid
        self.registeredAt = registeredAt
        self.lastIndex = lastIndex
        self.inbox = inbox
    }

    private enum CodingKeys: String, CodingKey {
        case privateKey, authSecret, deviceID, sessionHash, publishedKid, registeredAt, lastIndex, inbox
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        privateKey = try c.decode(Data.self, forKey: .privateKey)
        authSecret = try c.decode(Data.self, forKey: .authSecret)
        deviceID = try c.decodeIfPresent(String.self, forKey: .deviceID)
        sessionHash = try c.decodeIfPresent(String.self, forKey: .sessionHash)
        publishedKid = try c.decodeIfPresent(String.self, forKey: .publishedKid)
        registeredAt = try c.decodeIfPresent(Date.self, forKey: .registeredAt)
        lastIndex = try c.decodeIfPresent(Int.self, forKey: .lastIndex) ?? 0
        inbox = try c.decodeIfPresent([ReceivedTab].self, forKey: .inbox) ?? []
    }
}

/// Where the Send Tab state lives. The app and the ShareExtension share the
/// Keychain access group, so both processes see the same device.
protocol SendTabStateStore: Sendable {
    func load() -> SendTabState?
    /// Insert-only write: returns the state that is stored now, which is the
    /// caller's own when the insert won and the existing one otherwise.
    /// Throws when the write fails and no stored record can be adopted.
    func insertIfAbsent(_ state: SendTabState) throws -> SendTabState
    func save(_ state: SendTabState)
    func clear()
}

/// Keychain `AfterFirstUnlockThisDeviceOnly`, one generic password, shared
/// with the ShareExtension through the keychain access group.
final class KeychainSendTabStateStore: SendTabStateStore, @unchecked Sendable {
    static let service = "de.kjell.zencompanion.sendtab"
    static let account = "device"

    func load() -> SendTabState? {
        var query = Self.keychainBase
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data
        else { return nil }
        return try? JSONDecoder().decode(SendTabState.self, from: data)
    }

    func save(_ state: SendTabState) {
        guard let data = try? JSONEncoder().encode(state) else { return }
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]
        if SecItemUpdate(Self.keychainBase as CFDictionary, attributes as CFDictionary) == errSecSuccess {
            return
        }
        var entry = Self.keychainBase
        entry.merge(attributes) { $1 }
        SecItemAdd(entry as CFDictionary, nil)
    }

    /// Insert-only, so a registration can never replace a record another
    /// process (the ShareExtension) wrote first: the loser publishes the keys
    /// that are already stored. A write that fails, or a duplicate that cannot
    /// be read back, is a storage error: registration must not publish keys
    /// this device does not hold.
    func insertIfAbsent(_ state: SendTabState) throws -> SendTabState {
        guard let data = try? JSONEncoder().encode(state) else { throw SendTabError.storage }
        var entry = Self.keychainBase
        entry[kSecValueData as String] = data
        entry[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        switch SecItemAdd(entry as CFDictionary, nil) {
        case errSecSuccess:
            return state
        case errSecDuplicateItem:
            guard let existing = load() else { throw SendTabError.storage }
            return existing
        default:
            throw SendTabError.storage
        }
    }

    func clear() {
        SecItemDelete(Self.keychainBase as CFDictionary)
    }

    private static var keychainBase: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
    }
}

/// The protocol's pure pieces: how keys and payloads are shaped, how the
/// device list is read, and how polled commands merge into the stored state.
/// Everything here takes plain values so tests can drive it without a server.
enum SendTabProtocol {
    static let command = "https://identity.mozilla.com/cmd/open-uri"

    /// How many pages one poll reads before leaving the rest for next time.
    static let maxPages = 10

    /// Re-register at most once a day.
    static let registrationLifetime: TimeInterval = 24 * 3600

    /// The key id Firefox publishes: lowercase hex of the first 16 bytes of
    /// sha256(kB), i.e. the client-state bytes without the token-server
    /// timestamp prefix.
    static func kid(kB: Data) -> String {
        FxACrypto.hex(FxACrypto.clientStateBytes(kB: kB))
    }

    static func sessionHash(_ sessionTokenHex: String) -> String {
        FxACrypto.hex(Data(SHA256.hash(data: Data(sessionTokenHex.utf8))))
    }

    static func freshState() throws -> SendTabState {
        SendTabState(
            privateKey: P256.KeyAgreement.PrivateKey().rawRepresentation,
            authSecret: try SyncCrypto.secureRandomBytes(16)
        )
    }

    static func defaultDeviceName() -> String {
        "Tara Browser on \(UIDevice.current.model)"
    }

    static func publicKey(for state: SendTabState) throws -> Data {
        try P256.KeyAgreement.PrivateKey(rawRepresentation: state.privateKey).publicKey.x963Representation
    }

    // MARK: - Keys blob

    /// The published value: `{"kid", "IV", "hmac", "ciphertext"}` as a JSON
    /// string, sealing `{"publicKey", "authSecret"}` with the account's Sync
    /// key bundle.
    static func keysBlob(kB: Data, publicKey: Data, authSecret: Data) throws -> String {
        let plain: [String: String] = [
            "publicKey": publicKey.base64URLNoPad,
            "authSecret": authSecret.base64URLNoPad
        ]
        let sealed = try SyncCrypto.encryptBSO(
            plaintext: try JSONSerialization.data(withJSONObject: plain),
            keys: SyncCrypto.syncKeyBundle(fromKB: kB)
        )
        guard var envelope = try JSONSerialization.jsonObject(with: Data(sealed.utf8)) as? [String: Any] else {
            throw SendTabError.server("Couldn't prepare this device's keys.")
        }
        envelope["kid"] = kid(kB: kB)
        return String(decoding: try JSONSerialization.data(withJSONObject: envelope), as: UTF8.self)
    }

    /// Reads a published blob back. A kid that is not ours means that device
    /// belongs to another account generation; never decrypt with a wrong key.
    static func keys(fromBlob blob: String, kB: Data) throws -> (publicKey: Data, authSecret: Data) {
        guard let envelope = try? JSONSerialization.jsonObject(with: Data(blob.utf8)) as? [String: Any],
              let blobKid = envelope["kid"] as? String,
              blobKid.lowercased() == kid(kB: kB)
        else { throw SendTabError.deviceNeedsReconnect }
        guard let plain = try? SyncCrypto.decryptBSO(
                  payloadJSON: blob,
                  keys: SyncCrypto.syncKeyBundle(fromKB: kB)
              ),
              let keys = try? JSONSerialization.jsonObject(with: plain) as? [String: Any],
              let publicKey = (keys["publicKey"] as? String).flatMap(Data.init(base64URL:)),
              let authSecret = (keys["authSecret"] as? String).flatMap(Data.init(base64URL:)),
              publicKey.count == 65,
              authSecret.count == 16
        else { throw SendTabError.deviceNeedsReconnect }
        return (publicKey, authSecret)
    }

    // MARK: - Payload

    static func randomID() -> String {
        let letters = Array("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")
        return String((0..<12).map { _ in letters.randomElement()! })
    }

    /// `{"entries":[{"title", "url", "private": false}], "flowID", "streamID"}`
    /// — one tab per payload, as Firefox sends it.
    static func payloadJSON(url: URL, title: String, flowID: String, streamID: String) throws -> Data {
        let entry: [String: Any] = ["title": title, "url": url.absoluteString, "private": false]
        return try JSONSerialization.data(withJSONObject: [
            "entries": [entry],
            "flowID": flowID,
            "streamID": streamID
        ])
    }

    /// Mozilla's receiver rule: `entries[current]` when `current` is in range,
    /// otherwise the last entry. Only web links are accepted.
    static func tab(fromPayload data: Data) -> (url: URL, title: String?, isPrivate: Bool)? {
        guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let entries = object["entries"] as? [[String: Any]],
              !entries.isEmpty
        else { return nil }
        let current = (object["current"] as? NSNumber)?.intValue
        let entry: [String: Any]?
        if let current, entries.indices.contains(current) {
            entry = entries[current]
        } else {
            entry = entries.last
        }
        guard let entry,
              let text = entry["url"] as? String,
              let url = URL(string: text),
              let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https"
        else { return nil }
        return (url, entry["title"] as? String, (entry["private"] as? Bool) ?? false)
    }

    // MARK: - Device list

    /// Every other device that publishes send-tab keys, most recently used
    /// first.
    static func devices(from response: Any) -> [SendTabDevice] {
        guard let list = response as? [[String: Any]] else { return [] }
        let parsed: [(device: SendTabDevice, seen: Double)] = list.compactMap { item in
            guard (item["isCurrentDevice"] as? Bool) != true,
                  let id = item["id"] as? String,
                  let commands = item["availableCommands"] as? [String: Any],
                  let blob = commands[command] as? String
            else { return nil }
            let seen = (item["lastAccessTime"] as? NSNumber)?.doubleValue ?? 0
            let device = SendTabDevice(
                id: id,
                name: (item["name"] as? String) ?? "Device",
                // The account names the kind itself; a device that doesn't
                // say stays unstated rather than being called a desktop.
                type: (item["type"] as? String) ?? "",
                keysBlob: blob
            )
            return (device, seen)
        }
        return parsed
            .sorted { $0.seen > $1.seen }
            .map(\.device)
    }

    /// The session's own record id. Nil only when a readable list has no
    /// current device; an unreadable list or a current entry without an id
    /// is an error, so recovery never creates a second device on a guess.
    static func currentDeviceID(in response: Any) throws -> String? {
        guard let list = response as? [[String: Any]] else {
            throw SendTabError.server("The account's device list couldn't be read.")
        }
        guard let current = list.first(where: { ($0["isCurrentDevice"] as? Bool) == true }) else {
            return nil
        }
        guard let id = current["id"] as? String, !id.isEmpty else {
            throw SendTabError.server("The account's device list couldn't be read.")
        }
        return id
    }

    static func deviceNames(from response: Any) -> [String: String] {
        guard let list = response as? [[String: Any]] else { return [:] }
        var names: [String: String] = [:]
        for item in list {
            if let id = item["id"] as? String, let name = item["name"] as? String {
                names[id] = name
            }
        }
        return names
    }

    // MARK: - Polled commands

    /// One message from a poll, already decrypted when it was a readable
    /// open-uri command.
    struct PolledCommand: Hashable, Sendable {
        let index: Int
        let tab: ReceivedTab?

        init(index: Int, tab: ReceivedTab?) {
            self.index = index
            self.tab = tab
        }
    }

    static func receivedTab(
        from message: [String: Any],
        privateKey: P256.KeyAgreement.PrivateKey,
        authSecret: Data,
        senderNames: [String: String]
    ) -> ReceivedTab? {
        guard let index = (message["index"] as? NSNumber)?.intValue,
              let data = message["data"] as? [String: Any],
              data["command"] as? String == command,
              let payload = data["payload"] as? [String: Any],
              let encrypted = (payload["encrypted"] as? String).flatMap(Data.init(base64URL:)),
              let plain = try? WebPushECE.decrypt(encrypted, privateKey: privateKey, authSecret: authSecret),
              let tab = tab(fromPayload: plain)
        else { return nil }
        let sender = data["sender"] as? String
        return ReceivedTab(
            url: tab.url,
            title: tab.title,
            fromDeviceName: sender.flatMap { senderNames[$0] },
            index: index,
            isPrivate: tab.isPrivate
        )
    }

    /// Merges a poll into the stored state: commands at or below `lastIndex`
    /// were already handled and are dropped, the index only moves to the high
    /// mark of what the server actually returned (skipped commands advance it
    /// too), and every readable tab is appended in order. A tab a sender marked
    /// private is dropped here, before it can reach the inbox: this app's
    /// private browsing has its own data stores, and an arrived page has no
    /// private one to open in.
    static func merge(_ commands: [PolledCommand], into state: inout SendTabState) {
        guard let highest = commands.map(\.index).max(), highest > state.lastIndex else { return }
        for command in commands where command.index > state.lastIndex {
            if let tab = command.tab, !tab.isPrivate {
                state.inbox.append(tab)
            }
        }
        state.lastIndex = highest
    }
}

/// The real Send Tab implementation: Firefox Account device APIs over the
/// existing `FxAClient` Hawk machinery, Web Push encryption, and polling for
/// incoming commands. No push credentials, so tabs arrive when the app asks.
actor SendTabService: SendTabProviding {
    static let shared = SendTabService()

    private let client: FxAClient
    private let store: SendTabStateStore
    private let lock: SendTabStateLocking
    private let accountProvider: @Sendable () -> AccountSnapshot?
    /// The account read fresh from the Keychain, for the commit checks: the
    /// app and the ShareExtension cache separately, so a sign-out in the other
    /// process must still stop this one writing. A read that fails throws, so
    /// a drain can tell "signed out" from "couldn't tell".
    private let freshAccountProvider: @Sendable () throws -> AccountSnapshot?
    private let deviceName: @Sendable () -> String
    private let now: @Sendable () -> Date
    /// A second poll would race the first for the same index, so it is
    /// dropped while one is in flight.
    private var receiveInFlight = false
    /// Bumped by `reset()`. Work that was suspended across a sign-out checks
    /// it before writing, so it can never bring back state sign-out cleared.
    private var generation = 0

    init(
        transport: SyncHTTPTransport = URLSessionTransport.shared,
        store: SendTabStateStore = KeychainSendTabStateStore(),
        lock: SendTabStateLocking = SendTabStateLock.shared,
        account: @escaping @Sendable () -> AccountSnapshot? = { AccountStore.load() },
        freshAccount: @escaping @Sendable () throws -> AccountSnapshot? = {
            try AccountStore.loadFromKeychainOrThrow()
        },
        deviceName: @escaping @Sendable () -> String = { SendTabProtocol.defaultDeviceName() },
        now: @escaping @Sendable () -> Date = { Date() }
    ) {
        self.client = FxAClient(transport: transport)
        self.store = store
        self.lock = lock
        self.accountProvider = account
        self.freshAccountProvider = freshAccount
        self.deviceName = deviceName
        self.now = now
    }

    /// Applies one change to the stored state as a single cross-process
    /// critical section: inside the lock the state is re-read, the live
    /// account re-checked fresh from the Keychain, the change applied and
    /// saved. Never held across a network await. Returns false when nothing
    /// was written.
    private func commit(
        startGeneration: Int,
        session: String,
        _ apply: (inout SendTabState) -> Bool
    ) -> Bool {
        lock.withLock {
            guard generation == startGeneration,
                  let live = try? freshAccountProvider(), !live.isDemo,
                  SendTabProtocol.sessionHash(live.sessionTokenHex) == session,
                  var state = store.load()
            else { return false }
            guard apply(&state) else { return false }
            store.save(state)
            return true
        }
    }

    // MARK: - Registration

    /// Registers this app as a device that receives tabs, once per session and
    /// once a day, so the record keeps its keys and name.
    func registerIfNeeded() async throws {
        let startGeneration = generation
        let account = try signedInAccount()
        let session = SendTabProtocol.sessionHash(account.sessionTokenHex)
        // The state this registration starts from: the stored one, or a fresh
        // insert when there is none, so a second process registering the same
        // session publishes the same keys.
        guard var state = try beginRegistration(startGeneration: startGeneration, session: session) else {
            return
        }
        let startingKeys = state.privateKey
        let kB = try FxACrypto.unhex(account.kBHex)
        let currentKid = SendTabProtocol.kid(kB: kB)
        if state.sessionHash == session,
           state.deviceID != nil,
           state.publishedKid == currentKid,
           let registeredAt = state.registeredAt,
           now().timeIntervalSince(registeredAt) < SendTabProtocol.registrationLifetime {
            return
        }
        if state.sessionHash != session {
            // A new sign-in is a new device: the old record, index and inbox
            // belong to a session that is gone.
            state.deviceID = nil
            state.lastIndex = 0
            state.inbox = []
        }

        let blob = try SendTabProtocol.keysBlob(
            kB: kB,
            publicKey: try SendTabProtocol.publicKey(for: state),
            authSecret: state.authSecret
        )
        var body: [String: Any] = [
            "name": deviceName(),
            "type": "mobile",
            "availableCommands": [SendTabProtocol.command: blob]
        ]
        if let deviceID = state.deviceID {
            body["id"] = deviceID
        }

        var response: Any
        do {
            response = try await client.deviceAPI(
                path: "account/device",
                method: "POST",
                json: body,
                sessionTokenHex: account.sessionTokenHex
            )
        } catch let error as FxADeviceError where error.errno == FxADeviceError.unknownDevice {
            // errno 123: the record this app saved is gone from the account.
            // The session may own a record another process created (the
            // ShareExtension registers on its own), or none at all. Only a
            // list that actually arrived may say "none": a failed lookup is
            // not a reason to reset what this device saved.
            let current = try await currentDeviceID(sessionTokenHex: account.sessionTokenHex)
            if let current {
                body["id"] = current
                response = try await client.deviceAPI(
                    path: "account/device",
                    method: "POST",
                    json: body,
                    sessionTokenHex: account.sessionTokenHex
                )
            } else {
                // A new device reads a new command stream, so the stored
                // index no longer applies. The inbox is untouched.
                body.removeValue(forKey: "id")
                response = try await client.deviceAPI(
                    path: "account/device",
                    method: "POST",
                    json: body,
                    sessionTokenHex: account.sessionTokenHex
                )
            }
        } catch let error as FxADeviceError where error.errno == FxADeviceError.deviceSessionConflict {
            // errno 124: the session already owns a device record, e.g. a
            // create whose response was lost, so we hold keys but no id. Adopt
            // the record and publish our retained keys by updating it.
            guard let current = try await currentDeviceID(sessionTokenHex: account.sessionTokenHex) else {
                throw error
            }
            body["id"] = current
            response = try await client.deviceAPI(
                path: "account/device",
                method: "POST",
                json: body,
                sessionTokenHex: account.sessionTokenHex
            )
        }
        guard let id = (response as? [String: Any])?["id"] as? String else {
            throw SendTabError.server("The account didn't accept this device.")
        }
        // Another process may have registered or polled while this request was
        // in flight, and sign-out may have cleared everything: this response is
        // merged into the state that is stored now, and only while the same
        // session is signed in.
        _ = commit(startGeneration: startGeneration, session: session) { merged in
            // Another registration replaced the keys while this request was
            // out. Its keys are the ones the server holds last, so this
            // response is dropped: the stored state stays, and `registeredAt`
            // nil makes the next registerIfNeeded republish those keys.
            if merged.sessionHash == session,
               merged.deviceID != nil,
               merged.privateKey != startingKeys {
                merged.registeredAt = nil
                return true
            }
            if merged.sessionHash != session {
                // The stored record belongs to a session that is gone.
                merged.lastIndex = 0
                merged.inbox = []
            }
            // The record now carries the keys this request published, so those
            // are the ones that must decrypt what arrives for it.
            merged.privateKey = state.privateKey
            merged.authSecret = state.authSecret
            let previousDeviceID = merged.deviceID
            merged.deviceID = id
            merged.sessionHash = session
            merged.publishedKid = currentKid
            merged.registeredAt = now()
            // Another device id reads another command stream, however it was
            // reached (a fresh create or adopting one through recovery), so
            // the stored cursor no longer applies. The same id keeps it.
            if previousDeviceID != id {
                merged.lastIndex = 0
            }
            return true
        }
    }

    /// The state a registration starts from: the stored one, or a fresh
    /// insert when there is none. Read, live check and insert are one locked
    /// section, so two processes never publish different keys for a session.
    /// A first write that fails throws: registration must not publish keys
    /// this device could not keep.
    private func beginRegistration(startGeneration: Int, session: String) throws -> SendTabState? {
        if let stored = store.load() { return stored }
        return try lock.withLock {
            guard generation == startGeneration,
                  let live = try? freshAccountProvider(), !live.isDemo,
                  SendTabProtocol.sessionHash(live.sessionTokenHex) == session,
                  let fresh = try? SendTabProtocol.freshState()
            else { return nil }
            // Insert-only: a record another process wrote first is adopted.
            return try store.insertIfAbsent(fresh)
        }
    }

    private func currentDeviceID(sessionTokenHex: String) async throws -> String? {
        let response = try await client.deviceAPI(
            path: "account/devices",
            method: "GET",
            json: nil,
            sessionTokenHex: sessionTokenHex
        )
        return try SendTabProtocol.currentDeviceID(in: response)
    }

    // MARK: - Sending

    /// The account's other devices that receive tabs, most recently used first.
    func devices() async throws -> [SendTabDevice] {
        let account = try signedInAccount()
        // Listing still works when registration fails; it only costs the
        // "current device" marker on the server.
        try? await registerIfNeeded()
        let response = try await client.deviceAPI(
            path: "account/devices",
            method: "GET",
            json: nil,
            sessionTokenHex: account.sessionTokenHex
        )
        return SendTabProtocol.devices(from: response)
    }

    /// Sends one tab to `device`.
    func send(url: URL, title: String, to device: SendTabDevice) async throws {
        guard let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https" else {
            throw SendTabError.invalidURL
        }
        let account = try signedInAccount()
        // Delivered from a registered device, so the other end can name the
        // sender.
        try await registerIfNeeded()
        let kB = try FxACrypto.unhex(account.kBHex)
        let keys = try SendTabProtocol.keys(fromBlob: device.keysBlob, kB: kB)
        let payload = try SendTabProtocol.payloadJSON(
            url: url,
            title: title,
            flowID: SendTabProtocol.randomID(),
            streamID: SendTabProtocol.randomID()
        )
        let encrypted = try WebPushECE.encrypt(
            payload,
            receiverPublicKey: keys.publicKey,
            authSecret: keys.authSecret
        )
        _ = try await client.deviceAPI(
            path: "account/devices/invoke_command",
            method: "POST",
            json: [
                "command": SendTabProtocol.command,
                "target": device.id,
                "payload": ["encrypted": encrypted.base64URLNoPad]
            ],
            sessionTokenHex: account.sessionTokenHex
        )
    }

    // MARK: - Receiving

    /// Collects the tabs other devices sent here since the last look into the
    /// inbox. The index and the inbox are written together, so nothing is lost
    /// if the app dies between requests and a later `drainInbox()` call.
    func receive() async throws {
        guard !receiveInFlight else { return }
        receiveInFlight = true
        defer { receiveInFlight = false }

        let startGeneration = generation
        let account = try signedInAccount()
        let session = SendTabProtocol.sessionHash(account.sessionTokenHex)
        try await registerIfNeeded()
        guard generation == startGeneration, let state = store.load(), state.sessionHash == session else { return }
        let privateKey: P256.KeyAgreement.PrivateKey
        do {
            privateKey = try P256.KeyAgreement.PrivateKey(rawRepresentation: state.privateKey)
        } catch {
            throw SendTabError.deviceNeedsReconnect
        }

        var senderNames: [String: String]?
        for _ in 0..<SendTabProtocol.maxPages {
            // Re-read after every await: another poll (or the ShareExtension)
            // may have handled commands in the meantime. The page belongs to
            // the device that asked for it: a registration that replaced the
            // device reads another stream, so its answer is not ours.
            let base = store.load() ?? state
            let polledForDevice = base.deviceID
            let response = try await client.deviceAPI(
                path: "account/device/commands?index=\(base.lastIndex + 1)",
                method: "GET",
                json: nil,
                sessionTokenHex: account.sessionTokenHex
            )
            guard let object = response as? [String: Any],
                  let messages = object["messages"] as? [[String: Any]]
            else { break }

            if !messages.isEmpty && senderNames == nil {
                let list = (try? await client.deviceAPI(
                    path: "account/devices",
                    method: "GET",
                    json: nil,
                    sessionTokenHex: account.sessionTokenHex
                )) ?? []
                senderNames = SendTabProtocol.deviceNames(from: list)
            }
            let names = senderNames ?? [:]

            let polled = messages.compactMap { message -> SendTabProtocol.PolledCommand? in
                guard let index = (message["index"] as? NSNumber)?.intValue else { return nil }
                let tab = SendTabProtocol.receivedTab(
                    from: message,
                    privateKey: privateKey,
                    authSecret: base.authSecret,
                    senderNames: names
                )
                return SendTabProtocol.PolledCommand(index: index, tab: tab)
            }

            // Nothing lands once the account that asked is gone or has been
            // replaced, whichever process wrote state in the meantime, and a
            // page for a device this registration no longer is stays unread.
            guard commit(startGeneration: startGeneration, session: session, { merged in
                guard merged.sessionHash == session, merged.deviceID == polledForDevice else {
                    return false
                }
                SendTabProtocol.merge(polled, into: &merged)
                return true
            }) else { return }

            if (object["last"] as? Bool) != false { break }
        }
    }

    /// Hands the received tabs to the UI and clears them. Tabs only belong to
    /// the account that received them: with no signed-in account, or another
    /// one than the state was written for, the stale inbox is dropped. A
    /// Keychain read that fails is not a sign-out: the inbox and cursor are
    /// left exactly as they are for the next poll.
    func drainInbox() async -> [ReceivedTab] {
        let startGeneration = generation
        return lock.withLock {
            guard generation == startGeneration, var state = store.load() else { return [] }
            let fresh: AccountSnapshot?
            do {
                fresh = try freshAccountProvider()
            } catch {
                return []
            }
            let live = fresh.flatMap { account in
                account.isDemo ? nil : SendTabProtocol.sessionHash(account.sessionTokenHex)
            }
            guard let live, live == state.sessionHash else {
                if !state.inbox.isEmpty {
                    state.inbox = []
                    store.save(state)
                }
                return []
            }
            guard !state.inbox.isEmpty else { return [] }
            let tabs = state.inbox
            state.inbox = []
            store.save(state)
            return tabs
        }
    }

    // MARK: - Sign-out

    /// Drops everything this device kept for Send Tab. The device record
    /// itself goes away with the session `session/destroy` signs out, so this
    /// never calls `/account/device/destroy` (which would kill the session).
    ///
    /// [session] is the hash of the session that signed out. Its reset runs
    /// after the account is gone, so another sign-in can complete its own
    /// registration first: that account's state is not the departing one's to
    /// clear. Nil clears everything.
    func reset(session: String?) async {
        // The same cross-process lock, so a commit already inside its critical
        // section finishes first and cannot write anything back afterwards.
        lock.withLock {
            if let session, let owner = store.load()?.sessionHash, owner != session {
                return
            }
            generation += 1
            store.clear()
            receiveInFlight = false
        }
    }

    private func signedInAccount() throws -> AccountSnapshot {
        guard let account = accountProvider(), !account.isDemo else { throw SendTabError.notSignedIn }
        return account
    }
}
