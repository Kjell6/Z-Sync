import Foundation
import Observation
import WebKit

/// What a site can ask for. The browser asks first; the system's own question
/// only follows once the reader has allowed the site.
enum SitePermission: String, CaseIterable, Codable, Identifiable {
    case camera
    case microphone
    case location

    var id: String { rawValue }

    var symbol: String {
        switch self {
        case .camera: "camera"
        case .microphone: "mic"
        case .location: "location"
        }
    }

    var title: LocalizedStringResource {
        switch self {
        case .camera: "site_permission.camera"
        case .microphone: "site_permission.microphone"
        case .location: "site_permission.location"
        }
    }
}

/// A remembered answer for one site. No entry means the browser asks.
enum SitePermissionChoice: String, Codable {
    case allow
    case block
}

enum SitePermissionDecision: Equatable {
    case grant
    case deny
    case ask
}

/// The browser's answers per site, on this phone only: never synced and left
/// out of device backups.
///
/// Android port: `SitePermissionStore` in `data/SitePermissions.kt`.
@MainActor
@Observable
final class SitePermissionStore {
    static let shared = SitePermissionStore()

    private(set) var choices: [String: SitePermissionChoice]
    /// Kinds each site has asked for, as `host|kind` keys. Site Settings shows
    /// a permission only once its site asked for it.
    private(set) var asked: Set<String>
    /// The certificate the reader chose to go past for a host, as the SHA-256
    /// fingerprint of its leaf. As in Safari, the exception names that one
    /// certificate: the same host presenting another is asked about again. A
    /// private page keeps its own only in memory.
    private(set) var certificateFingerprints: [String: String]
    /// Nil for private pages: their answers live in memory only.
    @ObservationIgnored private let fileURL: URL?
    /// Beside the answers: the kinds each site asked for.
    @ObservationIgnored private let askedFileURL: URL?
    /// Beside the answers: the certificate exceptions, one host each.
    @ObservationIgnored private let certificateFileURL: URL?
    /// Beside the answers: notes that the old keys were folded, once.
    @ObservationIgnored private let migrationMarkerURL: URL?
    /// Kinds whose question went unanswered this run: no until the app restarts.
    @ObservationIgnored private var unanswered: Set<String> = []
    /// Sites whose closed system access was already explained this run.
    @ObservationIgnored private var explainedSystemAccess: Set<String> = []

    /// Answers that end with the private pages: nothing read, nothing written.
    static func inMemory() -> SitePermissionStore {
        SitePermissionStore(memoryOnly: ())
    }

    private init(memoryOnly: Void) {
        self.fileURL = nil
        askedFileURL = nil
        certificateFileURL = nil
        migrationMarkerURL = nil
        choices = [:]
        asked = []
        certificateFingerprints = [:]
    }

    init(fileURL: URL = SitePermissionStore.defaultFileURL) {
        self.fileURL = fileURL
        let askedFileURL = fileURL.appendingPathExtension(Self.askedExtension)
        self.askedFileURL = askedFileURL
        let certificateFileURL = fileURL.appendingPathExtension(Self.certificateExtension)
        self.certificateFileURL = certificateFileURL
        let migrationMarkerURL = fileURL.appendingPathExtension(Self.keysFoldedExtension)
        self.migrationMarkerURL = migrationMarkerURL
        let saved = (try? Data(contentsOf: fileURL))
            .flatMap { try? JSONDecoder().decode([String: SitePermissionChoice].self, from: $0) }
        asked = Set(
            (try? Data(contentsOf: askedFileURL))
                .flatMap { try? JSONDecoder().decode([String].self, from: $0) } ?? []
        )
        // The exceptions name the certificate itself: a host saved by an older
        // version (a bare list of hosts) grants nothing, so it asks again.
        certificateFingerprints = (try? Data(contentsOf: certificateFileURL))
            .flatMap { try? JSONDecoder().decode([String: String].self, from: $0) } ?? [:]
        // Answers saved under a leading `www.` move over once, so a later
        // change and a read agree on the same key. The marker keeps the fold
        // to the first launch: folding again would eat a second `www.`.
        if FileManager.default.fileExists(atPath: migrationMarkerURL.path) {
            choices = saved ?? [:]
        } else {
            choices = Self.foldingLegacyKeys(saved ?? [:])
            if let saved, choices != saved { save() }
            markKeysFolded()
        }
        // A site with an answer asked for that kind: before this list existed,
        // its answer was the only trace. Fold those in once, so a cleared
        // answer does not take the kind away from Site Settings.
        let answered = choices.keys.filter { !asked.contains($0) }
        if !answered.isEmpty {
            asked.formUnion(answered)
            saveAsked()
        }
    }

    /// One blocked kind blocks the whole request, and every kind must be
    /// allowed for it to pass without asking.
    func decision(for kinds: [SitePermission], host: String) -> SitePermissionDecision {
        let answers: [SitePermissionChoice?] = kinds.map { kind in
            // A question that went away unanswered is a no for the rest of this
            // run, so the page hears the refusal instead of asking again.
            unanswered.contains(Self.key(kind, host: host)) ? .block : choice(for: kind, host: host)
        }
        if answers.contains(.block) { return .deny }
        if !answers.isEmpty, answers.allSatisfy({ $0 == .allow }) { return .grant }
        return .ask
    }

    func choice(for kind: SitePermission, host: String) -> SitePermissionChoice? {
        choices[Self.key(kind, host: host)]
    }

    func set(_ choice: SitePermissionChoice?, for kinds: [SitePermission], host: String) {
        for kind in kinds {
            let key = Self.key(kind, host: host)
            choices[key] = choice
            // A real answer replaces what an unanswered question left behind.
            unanswered.remove(key)
        }
        save()
    }

    /// Nobody answered the question: that is a no for the rest of this run,
    /// and only in memory, so the next launch asks again.
    func markUnanswered(for kinds: [SitePermission], host: String) {
        for kind in kinds {
            unanswered.insert(Self.key(kind, host: host))
        }
    }

    /// The kinds this site has asked for. A kind it answered for before the
    /// list existed counts too, so an older install shows what it already has
    /// an answer for.
    func askedKinds(for host: String) -> Set<SitePermission> {
        Set(SitePermission.allCases.filter { kind in
            let key = Self.key(kind, host: host)
            return asked.contains(key) || choices[key] != nil
        })
    }

    /// The site asked for these kinds: Site Settings offers them from now on,
    /// whichever way the question was answered.
    func markAsked(for kinds: [SitePermission], host: String) {
        let keys = kinds.map { Self.key($0, host: host) }
        guard keys.contains(where: { !asked.contains($0) }) else { return }
        asked.formUnion(keys)
        saveAsked()
    }

    /// True only the first time this run explains that the system refuses a
    /// site, so a page asking again just hears the refusal.
    func shouldExplainSystemAccess(host: String) -> Bool {
        explainedSystemAccess.insert(Self.foldedHost(host)).inserted
    }

    /// The reader chose to visit a site whose certificate isn't valid: its
    /// server trust is answered with the reader's own exception only while
    /// that exact host presents that same leaf certificate. Another host,
    /// `www.` or not, and another certificate on the same host are not
    /// trusted here and get the insecure page again.
    func isCertificateTrusted(host: String, fingerprint: String) -> Bool {
        let host = Self.certificateHost(host)
        let fingerprint = fingerprint.lowercased()
        guard !host.isEmpty, !fingerprint.isEmpty, let stored = certificateFingerprints[host] else {
            return false
        }
        return stored == fingerprint
    }

    /// True while the site has a certificate the reader went past, whichever
    /// certificate it is. Site Settings offers the way back on this alone.
    func hasCertificateException(host: String) -> Bool {
        certificateFingerprints[Self.certificateHost(host)] != nil
    }

    /// Remembers the certificate the reader went past on this host, replacing
    /// any earlier one. A private page's store writes nothing down: the next
    /// launch asks again.
    func trustCertificate(host: String, fingerprint: String) {
        let host = Self.certificateHost(host)
        let fingerprint = fingerprint.lowercased()
        guard !host.isEmpty, !fingerprint.isEmpty else { return }
        guard certificateFingerprints[host] != fingerprint else { return }
        certificateFingerprints[host] = fingerprint
        saveCertificates()
    }

    /// Asks about the site's certificate again. No entry means WebKit's own
    /// handling keeps the page from loading.
    func forgetCertificate(host: String) {
        guard certificateFingerprints.removeValue(forKey: Self.certificateHost(host)) != nil else { return }
        saveCertificates()
    }

    func removeAll() {
        choices = [:]
        asked = []
        certificateFingerprints = [:]
        unanswered = []
        explainedSystemAccess = []
        if let fileURL { try? FileManager.default.removeItem(at: fileURL) }
        if let askedFileURL { try? FileManager.default.removeItem(at: askedFileURL) }
        if let certificateFileURL { try? FileManager.default.removeItem(at: certificateFileURL) }
    }

    private func save() {
        guard let fileURL, let data = try? JSONEncoder().encode(choices) else { return }
        write(data, to: fileURL)
    }

    private func saveAsked() {
        guard let askedFileURL, let data = try? JSONEncoder().encode(asked.sorted()) else { return }
        write(data, to: askedFileURL)
    }

    private func saveCertificates() {
        guard let certificateFileURL,
              let data = try? JSONEncoder().encode(certificateFingerprints) else { return }
        write(data, to: certificateFileURL)
    }

    /// A small file beside the answers, out of the device backup like them.
    private func write(_ data: Data, to url: URL) {
        try? FileManager.default.createDirectory(
            at: url.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        guard (try? data.write(to: url, options: .atomic)) != nil else { return }
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var target = url
        try? target.setResourceValues(values)
    }

    /// The fold has happened: a launch from now on reads the keys as they are.
    private func markKeysFolded() {
        guard let migrationMarkerURL else { return }
        try? FileManager.default.createDirectory(
            at: migrationMarkerURL.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try? Data().write(to: migrationMarkerURL, options: .atomic)
    }

    /// A leading `www.` is the same site as the bare host: one answer covers
    /// both. Only that one prefix is folded, so maps.google.com keeps its own.
    static func foldedHost(_ host: String) -> String {
        let lower = host.lowercased()
        return lower.hasPrefix("www.") ? String(lower.dropFirst(4)) : lower
    }

    /// The host a certificate exception names: only its case is normalized.
    /// Unlike `foldedHost`, a leading `www.` stays, because `www.example.com`
    /// and `example.com` are separate TLS hosts: approving one must not
    /// approve the other.
    static func certificateHost(_ host: String) -> String {
        host.lowercased()
    }

    private static func key(_ kind: SitePermission, host: String) -> String {
        "\(foldedHost(host))|\(kind.rawValue)"
    }

    /// Keys saved before `www.` folded into the bare host keep working: an
    /// answer already stored for the bare host wins over the old `www.` one.
    private static func foldingLegacyKeys(
        _ saved: [String: SitePermissionChoice]
    ) -> [String: SitePermissionChoice] {
        var folded: [String: SitePermissionChoice] = [:]
        for (key, choice) in saved {
            let bare = key.hasPrefix("www.") ? String(key.dropFirst(4)) : key
            if folded[bare] == nil || bare == key { folded[bare] = choice }
        }
        return folded
    }

    nonisolated static var defaultFileURL: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("site-permissions.json")
    }

    private static let keysFoldedExtension = "keysFolded"
    private static let askedExtension = "asked"
    private static let certificateExtension = "certificates"
}

/// What the browser keeps for websites. Open pages and history are the
/// reader's own and stay.
enum BrowserWebsiteData {
    @MainActor
    static func clearAll() {
        // The backup goes with the store's data, so no signed-in cookie is
        // left behind for the next launch.
        Task { @MainActor in await BrowserSessionCookies.shared.clear() }
        SitePermissionStore.shared.removeAll()
    }
}
