import Foundation
import os
import Security
import UIKit
import WebKit

/// Where the browser keeps session cookies while the app is not running. A
/// signed-in site hands out a cookie without an expiry; WebKit holds it in
/// memory only, so a checkpoint is what carries the sign-in to the next launch.
protocol BrowserSessionCookieVault {
    /// The last checkpoint, nil when there is none.
    func read() throws -> Data?
    func write(_ data: Data) throws
    func delete() throws
}

/// One Keychain record, on this device only. The Keychain outlives an
/// uninstall, so the record carries the install it was written for: a new
/// install reads nothing from it and drops what the old one left behind.
struct KeychainSessionCookieVault: BrowserSessionCookieVault {
    static let installTokenKey = "browserSessionCookies.installToken"
    private static let account = "default"

    private static var service: String {
        (Bundle.main.bundleIdentifier ?? "de.kjell.zencompanion") + ".browser-session-cookies"
    }

    /// Made on first use: a reinstall finds a different one and ignores the
    /// record an earlier install could not delete.
    private static var installToken: String {
        if let token = UserDefaults.standard.string(forKey: installTokenKey) { return token }
        let token = UUID().uuidString
        UserDefaults.standard.set(token, forKey: installTokenKey)
        return token
    }

    private var query: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: Self.service,
            kSecAttrAccount as String: Self.account,
        ]
    }

    private func check(_ status: OSStatus) throws {
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw NSError(domain: NSOSStatusErrorDomain, code: Int(status))
        }
    }

    func read() throws -> Data? {
        var request = query
        request[kSecReturnData as String] = true
        request[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(request as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        try check(status)
        guard let data = result as? Data,
              let envelope = try PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any]
        else { throw CocoaError(.coderReadCorrupt) }
        guard envelope["install"] as? String == Self.installToken else {
            // Written by an install that is gone: no cookie in it is this
            // install's, so the record goes.
            try? delete()
            return nil
        }
        return envelope["cookies"] as? Data
    }

    func write(_ data: Data) throws {
        let envelope = try PropertyListSerialization.data(
            fromPropertyList: ["install": Self.installToken, "cookies": data],
            format: .binary,
            options: 0
        )
        let values: [String: Any] = [
            kSecValueData as String: envelope,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        let status = SecItemUpdate(query as CFDictionary, values as CFDictionary)
        guard status == errSecItemNotFound else {
            try check(status)
            return
        }
        var item = query
        item.merge(values) { _, new in new }
        // Never on the reader's other devices, and readable only on this one.
        item[kSecAttrSynchronizable as String] = false
        let added = SecItemAdd(item as CFDictionary, nil)
        if added == errSecDuplicateItem {
            try check(SecItemUpdate(query as CFDictionary, values as CFDictionary))
            return
        }
        try check(added)
    }

    func delete() throws {
        try check(SecItemDelete(query as CFDictionary))
    }
}

/// The cookies as they sit in the vault. Only session cookies are kept; the
/// ones with an expiry are WebKit's own and never need carrying over.
enum SessionCookieArchive {
    /// Every property is kept, HttpOnly, Secure, SameSite and the exact
    /// domain among them: a cookie that loses one is a different cookie, and
    /// the site would not recognise its own sign-in.
    static func encode(_ cookies: [HTTPCookie]) throws -> Data {
        let rows: [[String: Any]] = cookies.filter(\.isSessionOnly).compactMap { cookie in
            guard let properties = cookie.properties else { return nil }
            return Dictionary(uniqueKeysWithValues: properties.map { key, value in
                (key.rawValue, (value as? URL)?.absoluteString ?? value)
            })
        }
        return try PropertyListSerialization.data(fromPropertyList: rows, format: .binary, options: 0)
    }

    static func decode(_ data: Data) throws -> [HTTPCookie] {
        guard let rows = try PropertyListSerialization.propertyList(from: data, format: nil) as? [[String: Any]] else {
            throw CocoaError(.coderReadCorrupt)
        }
        return rows.compactMap { row in
            HTTPCookie(properties: Dictionary(uniqueKeysWithValues: row.map {
                (HTTPCookiePropertyKey($0.key), $0.value)
            }))
        }.filter { $0.isSessionOnly && ($0.expiresDate.map { $0 > Date() } ?? true) }
    }

    /// How a cookie is recognised after a restart: the same name on the same
    /// site and path, whatever its value has become since.
    static func key(_ cookie: HTTPCookie) -> String {
        "\(cookie.domain)\n\(cookie.path)\n\(cookie.name)"
    }
}

/// Carries the default store's session cookies across a launch: they are put
/// back before the first page loads, and every change to them is saved a
/// moment later. Private pages have stores of their own and never come here.
@MainActor
final class BrowserSessionCookies: NSObject, WKHTTPCookieStoreObserver {
    private static let log = Logger(subsystem: "de.kjell.zencompanion", category: "browser")
    /// The store settles in bursts; one checkpoint a moment after the last
    /// change is enough.
    private static let checkpointDelay = Duration.milliseconds(500)

    private static var existing: BrowserSessionCookies?

    /// Made once the first screen is up, which is where the restore starts,
    /// never earlier: asking for the default store before WebKit is up
    /// crashes the app.
    static var shared: BrowserSessionCookies {
        if let existing { return existing }
        let created = BrowserSessionCookies(store: .default(), vault: KeychainSessionCookieVault())
        existing = created
        return created
    }

    /// The app may not come back: save what the pages left. Nothing is made
    /// for this, so a launch that never browsed saves the snapshot it brought
    /// back, unchanged.
    static func checkpointOnBackground() {
        guard let existing else { return }
        // Without the extra time iOS may suspend the app halfway through the
        // write, and a sign-in or sign-out made just before would be lost.
        var assertion = UIBackgroundTaskIdentifier.invalid
        let end = {
            guard assertion != .invalid else { return }
            UIApplication.shared.endBackgroundTask(assertion)
            assertion = .invalid
        }
        assertion = UIApplication.shared.beginBackgroundTask(withName: "Browser session cookies") { end() }
        Task { @MainActor in
            await existing.checkpointNow()
            end()
        }
    }

    let store: WKWebsiteDataStore
    private let vault: BrowserSessionCookieVault
    private var restoreTask: Task<Void, Never>?
    private var checkpointTask: Task<Void, Never>?
    private var scheduledCheckpoint: Task<Void, Never>?
    /// Only a store that has its cookies back may save them again: an empty
    /// store writing over the backup is exactly what would end a sign-in.
    private var restored = false
    private var isClearing = false
    /// Bumped by `clear()`: a checkpoint that started before it drops its result.
    private var revision = 0
    private var checkpointRun = 0

    init(store: WKWebsiteDataStore, vault: BrowserSessionCookieVault) {
        self.store = store
        self.vault = vault
    }

    /// Whether the saved cookies are already in the store: a page waking after
    /// the first one carries on without waiting.
    var hasRestored: Bool { restored }

    // MARK: - Restoring

    /// Puts the saved cookies back. Awaiting again after the first time is
    /// free, and concurrent callers wait for the same restore.
    func restore() async {
        if let restoreTask {
            await restoreTask.value
            return
        }
        guard !restored else { return }
        let task = Task { @MainActor [self] in await restoreOrKeepBackup() }
        restoreTask = task
        await task.value
        // A vault that could not be read keeps its backup: the next call, on
        // the next page, tries again instead of letting an empty store win.
        if !restored { restoreTask = nil }
    }

    private func restoreOrKeepBackup() async {
        do {
            if let data = try vault.read() {
                let saved = try SessionCookieArchive.decode(data)
                let present = await store.httpCookieStore.allCookies()
                let presentKeys = Set(present.map(SessionCookieArchive.key))
                // A cookie WebKit already has is newer than the checkpoint and
                // stays: replaying the old value would undo a sign-out.
                for cookie in saved where !presentKeys.contains(SessionCookieArchive.key(cookie)) {
                    await store.httpCookieStore.put(cookie)
                }
            }
        } catch {
            Self.log.error("Session cookie restore unavailable: \(String(describing: error), privacy: .public)")
            return
        }
        restored = true
        store.httpCookieStore.add(self)
    }

    // MARK: - Saving

    func cookiesDidChange(in cookieStore: WKHTTPCookieStore) {
        scheduleCheckpoint()
    }

    private func scheduleCheckpoint() {
        guard restored, !isClearing else { return }
        scheduledCheckpoint?.cancel()
        scheduledCheckpoint = Task { @MainActor [weak self] in
            do {
                try await Task.sleep(for: Self.checkpointDelay)
            } catch {
                return
            }
            guard let self else { return }
            self.scheduledCheckpoint = nil
            await self.checkpointNow()
        }
    }

    /// Saves now, as when the app goes to the background.
    func checkpointNow() async {
        scheduledCheckpoint?.cancel()
        scheduledCheckpoint = nil
        if let checkpointTask { await checkpointTask.value }
        guard restored, !isClearing else { return }
        checkpointRun += 1
        let run = checkpointRun
        let task = Task { @MainActor [self] in await writeSnapshot(run: run) }
        checkpointTask = task
        await task.value
        if run == checkpointRun { checkpointTask = nil }
    }

    private func writeSnapshot(run: Int) async {
        let requested = revision
        let cookies = await store.httpCookieStore.allCookies()
        // Two waiters can start runs side by side; only the newest may save,
        // so an older read finishing late cannot undo a newer sign-out.
        guard run == checkpointRun else { return }
        // Cleared while the cookies were being read: an emptied store is not a
        // sign-out to save over the fresh start that follows it.
        guard requested == revision, !isClearing else { return }
        let session = cookies.filter(\.isSessionOnly)
        do {
            if session.isEmpty {
                try vault.delete()
            } else {
                // A full snapshot, never a merge: a site that signed the
                // reader out must disappear from the backup as well.
                try vault.write(try SessionCookieArchive.encode(session))
            }
        } catch {
            Self.log.error("Session cookie checkpoint unavailable: \(String(describing: error), privacy: .public)")
        }
    }

    /// Forgets the backup and empties the store with it. Safe before the
    /// first restore, and no checkpoint runs until the store is empty, so the
    /// old sign-in cannot be written back in between.
    func clear() async {
        revision += 1
        isClearing = true
        scheduledCheckpoint?.cancel()
        scheduledCheckpoint = nil
        if let restoreTask { await restoreTask.value }
        if let checkpointTask { await checkpointTask.value }
        do {
            try vault.delete()
        } catch {
            Self.log.error("Session cookie removal unavailable: \(String(describing: error), privacy: .public)")
        }
        await withCheckedContinuation { continuation in
            store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) {
                continuation.resume()
            }
        }
        isClearing = false
    }
}

extension WKHTTPCookieStore {
    fileprivate func allCookies() async -> [HTTPCookie] {
        await withCheckedContinuation { continuation in
            getAllCookies { continuation.resume(returning: $0) }
        }
    }

    fileprivate func put(_ cookie: HTTPCookie) async {
        await withCheckedContinuation { continuation in
            setCookie(cookie) { continuation.resume() }
        }
    }
}
