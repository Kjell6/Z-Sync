import Foundation
import WebKit
import XCTest

@testable import ZenCompanion

/// What carries the browser's session cookies across a launch: the archive
/// keeps every property that makes a cookie a sign-in, and the checkpoint only
/// ever saves after the store has its own cookies back.
@MainActor
final class BrowserSessionCookiesTests: XCTestCase {
    /// Stands in for the Keychain record on the device.
    private final class MemoryVault: BrowserSessionCookieVault {
        var data: Data?
        var readError: Error?
        var writes: [Data] = []
        var deletes = 0

        func read() throws -> Data? {
            if let readError { throw readError }
            return data
        }

        func write(_ data: Data) throws {
            writes.append(data)
            self.data = data
        }

        func delete() throws {
            deletes += 1
            data = nil
        }
    }

    private let host = "session-regression.invalid"

    private func cookie(
        name: String,
        value: String,
        path: String = "/account",
        maxAge: Int? = nil,
        expires: String? = nil
    ) throws -> HTTPCookie {
        var header = "\(name)=\(value); Domain=\(host); Path=\(path); Secure; HttpOnly; SameSite=Strict"
        if let maxAge { header += "; Max-Age=\(maxAge)" }
        if let expires { header += "; Expires=\(expires)" }
        return try XCTUnwrap(HTTPCookie.cookies(
            withResponseHeaderFields: ["Set-Cookie": header],
            for: URL(string: "https://\(host)/account")!
        ).first)
    }

    private func put(_ cookie: HTTPCookie, in store: WKWebsiteDataStore) async {
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            store.httpCookieStore.setCookie(cookie) { continuation.resume() }
        }
    }

    private func remove(_ cookie: HTTPCookie, from store: WKWebsiteDataStore) async {
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            store.httpCookieStore.delete(cookie) { continuation.resume() }
        }
    }

    private func cookies(in store: WKWebsiteDataStore) async -> [HTTPCookie] {
        await withCheckedContinuation { continuation in
            store.httpCookieStore.getAllCookies { continuation.resume(returning: $0) }
        }
    }

    // MARK: - Archive

    func testArchiveKeepsSessionCookiePropertiesOnly() throws {
        let login = try cookie(name: "login", value: "session-secret")
        let persistent = try cookie(name: "persistent", value: "webkit-owned", maxAge: 3_600)
        // A cookie that expired while the app was away is a sign-out: gone.
        let expired = try cookie(name: "expired", value: "old", expires: "Thu, 01 Jan 1970 00:00:00 GMT")
        XCTAssertTrue(login.isSessionOnly)
        XCTAssertFalse(persistent.isSessionOnly)
        XCTAssertFalse(expired.isSessionOnly)

        let decoded = try SessionCookieArchive.decode(SessionCookieArchive.encode([login, persistent, expired]))

        XCTAssertEqual(decoded.map(\.name), ["login"])
        let restored = try XCTUnwrap(decoded.first)
        XCTAssertEqual(restored.value, "session-secret")
        XCTAssertEqual(restored.domain, login.domain)
        XCTAssertEqual(restored.path, "/account")
        XCTAssertTrue(restored.isHTTPOnly)
        XCTAssertTrue(restored.isSecure)
        XCTAssertEqual(restored.sameSitePolicy, HTTPCookieStringPolicy.sameSiteStrict)
        XCTAssertTrue(restored.isSessionOnly)
        XCTAssertNil(restored.expiresDate)
    }

    func testTheKeyNamesTheCookieASiteSignsOut() throws {
        let cookie = try cookie(name: "login", value: "a")
        // WebKit writes the domain with its leading dot; the key keeps it as is.
        XCTAssertEqual(SessionCookieArchive.key(cookie), "\(cookie.domain)\n/account\nlogin")
        XCTAssertTrue(cookie.domain.hasSuffix("session-regression.invalid"))
    }

    // MARK: - Restoring

    func testRestorePutsTheSavedCookiesBack() async throws {
        let vault = MemoryVault()
        vault.data = try SessionCookieArchive.encode([try cookie(name: "login", value: "saved")])
        let store = WKWebsiteDataStore.nonPersistent()

        let session = BrowserSessionCookies(store: store, vault: vault)
        await session.restore()

        let restored = await cookies(in: store)
        XCTAssertEqual(restored.map(\.name), ["login"])
        XCTAssertEqual(restored.first?.value, "saved")
        XCTAssertTrue(restored.allSatisfy(\.isSessionOnly))
    }

    func testRestoreLeavesANewerCookieAlone() async throws {
        let vault = MemoryVault()
        vault.data = try SessionCookieArchive.encode([try cookie(name: "login", value: "stale")])
        let store = WKWebsiteDataStore.nonPersistent()
        await put(try cookie(name: "login", value: "newer"), in: store)

        let session = BrowserSessionCookies(store: store, vault: vault)
        await session.restore()

        let restored = await cookies(in: store)
        XCTAssertEqual(restored.first { $0.name == "login" }?.value, "newer")
        // The checkpoint then carries the newer value, not the stale one.
        await session.checkpointNow()
        XCTAssertEqual(try SessionCookieArchive.decode(XCTUnwrap(vault.data)).first?.value, "newer")
    }

    func testALockedVaultNeitherRestoresNorSaves() async throws {
        let vault = MemoryVault()
        vault.data = try SessionCookieArchive.encode([try cookie(name: "login", value: "saved")])
        vault.readError = CocoaError(.fileReadNoPermission)
        let store = WKWebsiteDataStore.nonPersistent()

        let session = BrowserSessionCookies(store: store, vault: vault)
        await session.restore()
        let restored = await cookies(in: store)
        XCTAssertTrue(restored.isEmpty)

        // The observer was not put on, so nothing of the empty store is saved
        // over the backup that is still waiting there.
        await put(try cookie(name: "login", value: "typed-in"), in: store)
        await session.checkpointNow()
        XCTAssertTrue(vault.writes.isEmpty)
        XCTAssertEqual(try SessionCookieArchive.decode(XCTUnwrap(vault.data)).first?.value, "saved")

        // The next call tries again, as the next page after an unlock does.
        vault.readError = nil
        await session.restore()
        let retried = await cookies(in: store)
        XCTAssertEqual(retried.first { $0.name == "login" }?.value, "typed-in")
    }

    // MARK: - Saving

    func testCheckpointReplacesTheSnapshotSoASignOutIsSaved() async throws {
        let vault = MemoryVault()
        let store = WKWebsiteDataStore.nonPersistent()
        let session = BrowserSessionCookies(store: store, vault: vault)
        await session.restore()

        let kept = try cookie(name: "kept", value: "a")
        let signedOut = try cookie(name: "signed-out", value: "b")
        await put(kept, in: store)
        await put(signedOut, in: store)
        await session.checkpointNow()
        XCTAssertEqual(try SessionCookieArchive.decode(XCTUnwrap(vault.data)).map(\.name).sorted(), ["kept", "signed-out"])

        await remove(signedOut, from: store)
        await session.checkpointNow()
        XCTAssertEqual(try SessionCookieArchive.decode(XCTUnwrap(vault.data)).map(\.name), ["kept"])
    }

    func testNoSessionCookiesDeletesTheBackup() async throws {
        let vault = MemoryVault()
        vault.data = try SessionCookieArchive.encode([try cookie(name: "login", value: "saved")])
        let store = WKWebsiteDataStore.nonPersistent()
        let session = BrowserSessionCookies(store: store, vault: vault)
        await session.restore()

        // Only a cookie with an expiry is left: WebKit keeps that one itself.
        let saved = await cookies(in: store)
        for cookie in saved { await remove(cookie, from: store) }
        await put(try cookie(name: "persistent", value: "webkit-owned", maxAge: 3_600), in: store)
        await session.checkpointNow()

        XCTAssertNil(vault.data)
        XCTAssertGreaterThan(vault.deletes, 0)
    }

    func testClearBeforeRestoreIsSafe() async throws {
        let vault = MemoryVault()
        vault.data = try SessionCookieArchive.encode([try cookie(name: "login", value: "saved")])
        let store = WKWebsiteDataStore.nonPersistent()
        let session = BrowserSessionCookies(store: store, vault: vault)

        await session.clear()
        XCTAssertNil(vault.data)
        let restored = await cookies(in: store)
        XCTAssertTrue(restored.isEmpty)
    }

    func testAClearRacingACheckpointLeavesNothingBehind() async throws {
        let vault = MemoryVault()
        let store = WKWebsiteDataStore.nonPersistent()
        let session = BrowserSessionCookies(store: store, vault: vault)
        await session.restore()
        await put(try cookie(name: "login", value: "saved"), in: store)
        await session.checkpointNow()
        XCTAssertNotNil(vault.data)

        // The checkpoint is already under way when the clear starts: whichever
        // of the two finishes last, the sign-in must not be left in the vault.
        let checkpoint = Task { await session.checkpointNow() }
        await Task.yield()
        await session.clear()
        await checkpoint.value

        XCTAssertNil(vault.data)
    }
}
