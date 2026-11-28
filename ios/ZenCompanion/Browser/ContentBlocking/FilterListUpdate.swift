import Foundation

/// The validators a list's last download left behind: what the server sent, so
/// the next request can ask "only if changed". A 304 then costs no body.
struct FilterListValidators: Equatable, Sendable {
    var etag: String?
    var lastModified: String?

    static let none = FilterListValidators()

    var isEmpty: Bool { etag == nil && lastModified == nil }

    /// `If-None-Match` / `If-Modified-Since`, only for what was stored.
    var requestHeaders: [String: String] {
        var headers: [String: String] = [:]
        if let etag { headers["If-None-Match"] = etag }
        if let lastModified { headers["If-Modified-Since"] = lastModified }
        return headers
    }
}

/// What the last check of one list left behind. `checkedAt` is when a server
/// last answered for this list (a full copy or a 304); a failed download
/// leaves it alone, so the next launch tries that list again.
struct FilterListState: Codable, Equatable, Sendable {
    var etag: String?
    var lastModified: String?
    var checkedAt: Date?

    var validators: FilterListValidators {
        FilterListValidators(etag: etag, lastModified: lastModified)
    }
}

/// The answer to one list's conditional request.
enum FilterListDownload: Equatable, Sendable {
    /// 304: the file we have is current. Keep it.
    case notModified
    /// A full copy arrived, with its new validators. Replace the file only if
    /// it passes the list checks.
    case downloaded(text: String, validators: FilterListValidators)
    /// Anything else: keep the file, try again later.
    case failed
}

/// The per-list check state, one small JSON file next to the downloaded lists.
struct FilterListStateStore {
    var file: URL

    func load() -> [String: FilterListState] {
        guard let data = try? Data(contentsOf: file) else { return [:] }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        return (try? decoder.decode([String: FilterListState].self, from: data)) ?? [:]
    }

    func save(_ states: [String: FilterListState]) {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        encoder.outputFormatting = [.sortedKeys]
        guard let data = try? encoder.encode(states) else { return }
        try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? data.write(to: file, options: .atomic)
    }
}
