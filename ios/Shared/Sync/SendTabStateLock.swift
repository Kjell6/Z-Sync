import Foundation

/// Serialises the read-modify-write of the shared Send Tab state across
/// processes. The app and the ShareExtension each have their own
/// `SendTabService` actor over one Keychain item, so an actor alone cannot
/// order their writes: an exclusive `flock` on a file in the App Group
/// container can. It is never held across a network await, only around the
/// re-read, the check, the apply and the save.
protocol SendTabStateLocking: Sendable {
    func withLock<T>(_ body: () throws -> T) rethrows -> T
}

/// The real lock: `flock(LOCK_EX)` on `send-tab.lock` in the App Group
/// container, which both the app and the extension can open. Where the
/// container is unavailable (unit tests, a build without the group), it
/// degrades to a no-op: each process then only serialises itself, as before.
final class SendTabStateLock: SendTabStateLocking, @unchecked Sendable {
    static let shared = SendTabStateLock()

    private let url: URL?

    init(directory: URL? = FileManager.default.containerURL(
        forSecurityApplicationGroupIdentifier: AppGroup.id
    )) {
        self.url = directory?.appendingPathComponent("send-tab.lock")
    }

    func withLock<T>(_ body: () throws -> T) rethrows -> T {
        guard let url else { return try body() }
        // A lock file only ever holds a lock, never data, so it is created
        // once and left in place.
        let fd = open(url.path, O_CREAT | O_RDWR, 0o600)
        guard fd >= 0 else { return try body() }
        defer {
            flock(fd, LOCK_UN)
            close(fd)
        }
        guard flock(fd, LOCK_EX) == 0 else { return try body() }
        return try body()
    }
}
