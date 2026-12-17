import Foundation

/// Everything the share flow needs from the outside world: session check,
/// cached/fresh snapshots and the tab write. Mirrors Android `ShareRepository`.
@MainActor
protocol ShareSessioning {
    func isSignedIn() -> Bool
    func cachedSnapshot() -> ZenSnapshot?
    func lastSpaceId() -> String?
    func setLastSpaceId(_ id: String?)
    func refresh() async throws -> ZenSnapshot
    func addTab(
        url: URL,
        title: String,
        to spaceId: String,
        folderId: String?,
        kind: SaveKind
    ) async throws -> AddTabOutcome
    func errorText(_ error: Error) -> String
    func noSpacesErrorText() -> String
    func saveKind() -> SaveKind
    /// The bookmark sources switched on and usable, Custom first.
    func bookmarkSources() -> [BookmarksSource]
    /// A source's folders as far as they are known without the network.
    func bookmarkTree(for source: BookmarksSource) -> [BookmarkNode]
    /// Reads the Zen tree again (and caches it), for the folder menu.
    func refreshZenBookmarks() async -> [BookmarkNode]?
    /// The sources that hold `url` already, in whatever folder.
    func bookmarkSources(holding url: URL, in trees: [BookmarksSource: [BookmarkNode]]) async -> Set<BookmarksSource>
    /// Where the last bookmark went, or the first source's root.
    func defaultBookmarkDestination() -> BookmarkDestination?
    /// Saves the link as a bookmark at `destination`.
    func saveBookmark(url: URL, title: String, to destination: BookmarkDestination) async throws -> BookmarkSaveResult
    /// A bookmark write's failure, as the sheet shows it.
    func bookmarkErrorText(_ error: Error) -> String
    /// The last share was saved as a bookmark: the next one opens there.
    func lastShareWasBookmark() -> Bool
    func setLastShareWasBookmark(_ value: Bool)
}

extension ShareSessioning {
    func bookmarkSources(
        holding url: URL,
        in trees: [BookmarksSource: [BookmarkNode]]
    ) async -> Set<BookmarksSource> {
        SavedPage.sources(holding: url.absoluteString, in: trees)
    }

    /// The read-only Zen case says what it is; the rest is the usual friendly
    /// message.
    func bookmarkErrorText(_ error: Error) -> String {
        if let bookmarksError = error as? BookmarksSyncError {
            return bookmarksError == .readOnly
                ? String(localized: "bookmark.zen_read_only")
                : bookmarksError.localizedDescription
        }
        return error.zenUserMessage
    }
}

struct LiveShareSession: ShareSessioning {
    nonisolated init() {}

    func isSignedIn() -> Bool { AccountStore.isSignedIn }

    func cachedSnapshot() -> ZenSnapshot? { SpacesSyncService.cachedSnapshot() }

    func lastSpaceId() -> String? {
        AppGroup.defaults.string(forKey: "lastSpaceId")
    }

    func setLastSpaceId(_ id: String?) {
        AppGroup.defaults.set(id, forKey: "lastSpaceId")
    }

    func refresh() async throws -> ZenSnapshot {
        try await SpacesSyncService.refresh()
    }

    func addTab(
        url: URL,
        title: String,
        to spaceId: String,
        folderId: String?,
        kind: SaveKind
    ) async throws -> AddTabOutcome {
        try await SpacesSyncService.addTab(
            url: url,
            title: title,
            to: spaceId,
            folderId: folderId,
            kind: kind
        )
    }

    func errorText(_ error: Error) -> String { error.zenUserMessage }

    func noSpacesErrorText() -> String {
        String(localized: "share.no_spaces")
    }

    /// AppGroup-first, standard fallback, `.pinned` default (mirrors
    /// `SettingsModel.loadSaveKind`; the key matches `PreferenceKeys.saveKind`
    /// in the app target, which the extension does not compile).
    func saveKind() -> SaveKind {
        let key = "save_kind"
        if let raw = AppGroup.defaults.string(forKey: key), let value = SaveKind(rawValue: raw) {
            return value
        }
        if let raw = UserDefaults.standard.string(forKey: key), let value = SaveKind(rawValue: raw) {
            return value
        }
        return .pinned
    }

    /// The extension shares the App Group, so the local file is the same one
    /// the app writes; Zen falls back to local while signed out, as in the app.
    func bookmarkSources() -> [BookmarksSource] { BookmarksSaving.effectiveSources() }

    func bookmarkTree(for source: BookmarksSource) -> [BookmarkNode] {
        BookmarksSaving.tree(for: source) ?? []
    }

    func refreshZenBookmarks() async -> [BookmarkNode]? {
        try? await BookmarksSyncService.fetchTree()
    }

    /// Off the main thread: a tree can hold thousands of bookmarks.
    func bookmarkSources(
        holding url: URL,
        in trees: [BookmarksSource: [BookmarkNode]]
    ) async -> Set<BookmarksSource> {
        let address = url.absoluteString
        return await Task.detached(priority: .userInitiated) {
            SavedPage.sources(holding: address, in: trees)
        }.value
    }

    func defaultBookmarkDestination() -> BookmarkDestination? { BookmarksSaving.lastDestination() }

    func saveBookmark(url: URL, title: String, to destination: BookmarkDestination) async throws -> BookmarkSaveResult {
        try await BookmarksSaving.save(url: url.absoluteString, title: title, to: destination)
    }

    static let lastShareModeKey = "shareLastWasBookmark"

    func lastShareWasBookmark() -> Bool {
        AppGroup.defaults.bool(forKey: Self.lastShareModeKey)
    }

    func setLastShareWasBookmark(_ value: Bool) {
        AppGroup.defaults.set(value, forKey: Self.lastShareModeKey)
    }
}

/// Shared items can smuggle `file://` or custom-scheme URLs into the sync
/// write path; only http(s) is ever pinned, mirroring Android `ShareActivity`.
enum ShareLink {
    static func httpURL(from url: URL) -> URL? {
        let scheme = url.scheme?.lowercased()
        guard scheme == "http" || scheme == "https" else { return nil }
        #if DEBUG
        return FaviconLoader.demoPage(url) ?? url
        #else
        return url
        #endif
    }

    static func httpURL(from item: NSSecureCoding?) -> URL? {
        if let url = item as? URL { return httpURL(from: url) }
        if let text = item as? String { return link(in: text) }
        if let text = item as? NSString { return link(in: text as String) }
        if let data = item as? Data, let url = URL(dataRepresentation: data, relativeTo: nil) {
            return httpURL(from: url)
        }
        return nil
    }

    /// Android `ShareActivity.sharedLink` checks the whole text first and
    /// then each word, so a share like "look at this https://…" keeps its
    /// link. Only a text without inner whitespace can be one address.
    private static func link(in text: String) -> URL? {
        if !text.contains(where: { $0.isWhitespace }), let url = candidate(text) {
            return url
        }
        for word in text.split(whereSeparator: { $0.isWhitespace }) {
            if let url = candidate(String(word)) { return url }
        }
        return nil
    }

    /// One candidate word or the whole text, without the marks the sentence
    /// around it adds. Only an http(s) address with a host is a link.
    private static func candidate(_ text: String) -> URL? {
        let bare = trimmingSurroundingMarks(text)
        guard !bare.isEmpty, let url = URL(string: bare), let http = httpURL(from: url),
              http.host?.isEmpty == false else { return nil }
        return http
    }

    /// Marks a sentence puts before a link; they never belong to its address.
    private static let leadingMarks: Set<Character> = ["\"", "'", "“", "”", "‘", "’", "(", "[", "{", "<"]

    /// Marks a sentence puts right after a link.
    private static let sentenceMarks: Set<Character> = [".", ",", ";", ":", "!", "?", "…"]
    private static let quoteMarks: Set<Character> = ["\"", "'", "“", "”", "‘", "’"]
    /// Closing bracket → the opening bracket it has to pair with.
    private static let bracketPairs: [Character: Character] = [")": "(", "]": "[", "}": "{", ">": "<"]

    /// Android `trimSurroundingMarks`: drops the leading quotes and brackets,
    /// then the sentence marks that close the sentence around the link, then
    /// the quotes and unbalanced closing brackets it is wrapped in. A mark
    /// inside that wrapper stays, since an address may end in one: a quoted
    /// `…?q=wow!` keeps its `!`. A closing bracket only goes while it is
    /// unbalanced, so a linked `Function_(mathematics)` keeps its own `)`.
    private static func trimmingSurroundingMarks(_ text: String) -> String {
        var characters = Array(
            text.trimmingCharacters(in: .whitespacesAndNewlines)
                .drop(while: { leadingMarks.contains($0) })
        )
        while let last = characters.last, sentenceMarks.contains(last) {
            characters.removeLast()
        }
        // Each character is counted once, so a long run of closing brackets
        // costs one step per removed mark instead of a recount of the whole
        // array.
        var counts = characters.reduce(into: [Character: Int]()) { $0[$1, default: 0] += 1 }
        while let last = characters.last {
            if quoteMarks.contains(last) {
                characters.removeLast()
                continue
            }
            if let opener = bracketPairs[last] {
                let opens = counts[opener] ?? 0
                let closes = counts[last] ?? 0
                guard opens < closes else { break }
                characters.removeLast()
                counts[last] = closes - 1
                continue
            }
            break
        }
        return String(characters)
    }

    static func headlineTitle(pageTitle: String, url: URL?) -> String {
        PageTitle.headline(pageTitle, url: url)
    }
}

/// Bootstrap / refresh / save state machine for the share sheet. Port of
/// Android `ShareViewModel`. The view owns item-provider loading and chrome.
@MainActor
@Observable
final class ShareModel {
    enum Phase: Equatable {
        case loading, pick, saving, saved, failed, signedOut, bookmarkSaving
    }

    var url: URL? {
        didSet { if url != oldValue { updateSavedPlaces() } }
    }
    var pageTitle: String
    var spaces: [ZenSpace] = []
    var destination = PinDestination(spaceId: "")
    var phase: Phase = .loading
    var error: String?
    /// Pinned or normal for *this* share. Starts at the persisted setting and
    /// is only changed by the user in this sheet; it is never written back.
    var saveKind: SaveKind = .pinned
    var savedAsPinnedFallback = false
    /// The last save was a bookmark, not a tab: the confirmation says so.
    var bookmarkSaved = false
    /// That bookmark was already there.
    var bookmarkAlreadySaved = false
    /// The sheet shows the bookmark picker instead of the space picker: the
    /// same layout, with a bookmark destination in place of the space.
    var isPickingBookmark = false
    var bookmarkDestination: BookmarkDestination?
    /// The bookmark sheet's title field. Left as it started, the save uses
    /// the page title resolved at save time instead.
    var bookmarkTitle = ""
    private var bookmarkTitleSeed = ""
    /// True once the reader picks a bookmark place in this share: the
    /// automatic destination resolved before or after a Zen read must never
    /// replace that choice.
    @ObservationIgnored private var hasChosenBookmarkDestination = false
    private(set) var bookmarkSources: [BookmarksSource] = []
    private(set) var bookmarkTrees: [BookmarksSource: [BookmarkNode]] = [:] {
        didSet { updateBookmarkedSources() }
    }
    /// What each space holds of this link already, by space id.
    private var savedPlaces: [String: SavedPage] = [:]
    /// The bookmark sources that hold this link already.
    private var bookmarkedSources: Set<BookmarksSource> = []
    /// The synced browser's normal-tabs capability. Normal is impossible
    /// unless this is `.enabled` (SPEC §7), so the per-share choice is hidden
    /// until the browser proves it can write normal records.
    private(set) var normalTabsCapability: NormalTabsCapability = .absent
    /// Set when the auto-close delay elapses after a successful save.
    var didFinish = false

    var allowsNormalTabs: Bool { normalTabsCapability.allowsNormalTabs }

    var hideFolders: Bool { saveKind == .normal }

    /// The chosen space, or the chosen bookmark source, has this link
    /// already. It only says so: saving works as ever. Another space's pin of
    /// the same link is fine and not mentioned.
    var alreadySaved: SavedPage? {
        guard isPickingBookmark else { return savedPlaces[destination.spaceId] }
        guard let source = bookmarkDestination?.source, bookmarkedSources.contains(source) else { return nil }
        return .bookmarked
    }

    var selectedSpace: ZenSpace? {
        spaces.first(where: { $0.id == destination.spaceId })
    }

    var canSave: Bool {
        !destination.spaceId.isEmpty && url != nil && phase != .saving && phase != .bookmarkSaving
    }

    /// "Add to Bookmarks" needs only the link and a source switched on: no
    /// account, no space.
    var canBookmark: Bool {
        url != nil && !session.bookmarkSources().isEmpty
            && phase != .saving && phase != .bookmarkSaving && phase != .saved
    }

    /// Whether "Add to Bookmarks" is offered at all.
    var offersBookmarks: Bool { !session.bookmarkSources().isEmpty }

    /// The bookmark picker's Save is ready.
    var canSaveBookmark: Bool {
        url != nil && bookmarkDestination != nil && phase != .bookmarkSaving && phase != .saved
    }

    /// Back from the bookmark picker leads to the space picker only when
    /// there is one; otherwise the sheet closes.
    var bookmarkPickerReturnsToSpaces: Bool {
        !spaces.isEmpty && session.isSignedIn()
    }

    var savedBookmarkDestinationName: String {
        guard let bookmarkDestination else { return "" }
        return BookmarkDestinationNames.title(
            for: bookmarkDestination,
            trees: bookmarkTrees,
            showsSource: bookmarkSources.count > 1
        )
    }

    var savedDestinationName: String {
        guard let space = selectedSpace else {
            return String(localized: "share.workspace")
        }
        return PinDestinationModel.displayName(destination: destination, in: space)
    }

    var headlineTitle: String {
        ShareLink.headlineTitle(pageTitle: pageTitle, url: url)
    }

    var onFinished: (() -> Void)?

    private let session: ShareSessioning
    private let sleep: (Duration) async -> Void
    private let titleResolver: @Sendable (String, URL) async -> String?
    /// The saved setting, applied until the user overrides this share.
    private let preferredSaveKind: SaveKind
    @ObservationIgnored private var hasChosenSaveKind = false
    @ObservationIgnored private var resolveTask: Task<Void, Never>?
    /// A spaces request that failed while the bookmark picker was up: the
    /// Pin view shows it when the picker is left.
    @ObservationIgnored private var deferredSpacesError: String?
    /// Bumped by every opening of the bookmark picker: only the newest one
    /// may publish a Zen folder list.
    @ObservationIgnored private var bookmarkPickingGeneration = 0
    /// The spaces `savedPlaces` was read from: the cache, then the server.
    @ObservationIgnored private var snapshot: ZenSnapshot?
    @ObservationIgnored private var bookmarkedSourcesTask: Task<Void, Never>?

    init(
        session: ShareSessioning,
        pageTitle: String = "",
        url: URL? = nil,
        sleep: @escaping (Duration) async -> Void = { try? await Task.sleep(for: $0) },
        titleResolver: @escaping @Sendable (String, URL) async -> String? = { _, _ in nil }
    ) {
        let cachedCapability = session.cachedSnapshot()?.normalTabsCapability ?? .absent
        self.session = session
        self.pageTitle = pageTitle
        self.url = url
        self.sleep = sleep
        self.titleResolver = titleResolver
        self.preferredSaveKind = session.saveKind()
        self.normalTabsCapability = cachedCapability
        self.saveKind = cachedCapability.allowsNormalTabs ? preferredSaveKind : .pinned
    }

    /// Replaces a missing or URL-shaped name with the page's real title.
    /// Safe to call more than once; a save waits for the in-flight lookup.
    func resolveSharedTitle() async {
        guard let url else { return }
        guard PageTitle.usable(pageTitle, url: url) == nil else { return }
        if let resolveTask {
            await resolveTask.value
            return
        }
        let task = Task { await resolveSharedTitleNow() }
        resolveTask = task
        await task.value
    }

    private func resolveSharedTitleNow() async {
        guard let url, PageTitle.usable(pageTitle, url: url) == nil else { return }
        guard let resolved = await titleResolver(pageTitle, url) else { return }
        guard PageTitle.usable(pageTitle, url: url) == nil else { return }
        pageTitle = resolved
    }

    func selectDestination(_ chosen: PinDestination) {
        destination = hideFolders
            ? PinDestination(spaceId: chosen.spaceId)
            : chosen
    }

    /// Per-share override from the sheet's save-kind control. Deliberately
    /// does not touch the persisted setting: the next share starts at the
    /// saved default again.
    func selectSaveKind(_ kind: SaveKind) {
        guard kind == .pinned || allowsNormalTabs else { return }
        hasChosenSaveKind = true
        guard kind != saveKind else { return }
        saveKind = kind
        // A normal tab always lands at the space root, so drop a folder that
        // belonged to the pinned choice.
        if kind == .normal {
            destination = PinDestination(spaceId: destination.spaceId)
        }
    }

    /// Applies the synced capability without clobbering a choice the user
    /// already made in this sheet.
    private func applyCapability(_ capability: NormalTabsCapability) {
        normalTabsCapability = capability
        guard capability.allowsNormalTabs else {
            saveKind = .pinned
            return
        }
        if !hasChosenSaveKind {
            saveKind = preferredSaveKind
        }
    }

    func bootstrap() async {
        guard session.isSignedIn() else {
            phase = .signedOut
            return
        }
        if let cached = session.cachedSnapshot() {
            applyCapability(cached.normalTabsCapability)
        }

        if let cached = session.cachedSnapshot(), !cached.spaces.isEmpty {
            spaces = cached.spaces
            snapshot = cached
            updateSavedPlaces()
            destination = lastDestination(fallback: cached.spaces)
            phase = .pick
        }

        await refreshSpaces()
    }

    func refreshSpaces() async {
        do {
            let fresh = try await session.refresh()
            guard !fresh.spaces.isEmpty else {
                // Nothing cached and nothing synced: say so instead of
                // spinning forever.
                if spaces.isEmpty { noteSpacesUnavailable(session.noSpacesErrorText(), as: .failed) }
                return
            }
            spaces = fresh.spaces
            snapshot = fresh
            updateSavedPlaces()
            deferredSpacesError = nil
            applyCapability(fresh.normalTabsCapability)
            if !fresh.spaces.contains(where: { $0.id == destination.spaceId }) {
                destination = lastDestination(fallback: fresh.spaces)
            } else if hideFolders {
                destination = PinDestination(spaceId: destination.spaceId)
            } else if let folderId = destination.folderId,
                      let currentSpace = selectedSpace,
                      PinDestinationModel.folderName(folderId: folderId, in: currentSpace) == nil {
                destination = PinDestination(spaceId: destination.spaceId)
            }
            // A refresh that lands mid-save must not re-enable the button,
            // and one that lands after a failed write must not hide the error.
            if phase != .saved && phase != .saving && phase != .bookmarkSaving && phase != .failed {
                phase = .pick
            }
        } catch {
            if spaces.isEmpty {
                noteSpacesUnavailable(
                    session.errorText(error),
                    as: session.isSignedIn() ? .failed : .signedOut
                )
            }
        }
    }

    private func updateSavedPlaces() {
        // A refresh that lands mid-save may hold the tab being saved.
        guard phase != .saving, phase != .saved else { return }
        guard let url, let snapshot else {
            savedPlaces = [:]
            return
        }
        savedPlaces = SavedPage.places(of: url.absoluteString, in: snapshot)
    }

    private func updateBookmarkedSources() {
        bookmarkedSourcesTask?.cancel()
        guard let url else { return }
        let trees = bookmarkTrees
        bookmarkedSourcesTask = Task { [weak self, session] in
            let holding = await session.bookmarkSources(holding: url, in: trees)
            guard !Task.isCancelled, let self else { return }
            // As above: the tree may hold the bookmark being saved.
            guard self.phase != .bookmarkSaving, self.phase != .saved else { return }
            self.bookmarkedSources = holding
        }
    }

    /// Test seam: production never waits.
    func waitForBookmarkedSources() async {
        await bookmarkedSourcesTask?.value
    }

    /// The spaces request failed or came back empty. The Pin view says why,
    /// but the bookmark picker keeps its own save state: the extension can
    /// restore Bookmark mode while this request is still running, and
    /// replacing `.bookmarkSaving` or the confirmation would re-enable Save.
    private func noteSpacesUnavailable(_ message: String, as unavailable: Phase) {
        guard !isPickingBookmark else {
            deferredSpacesError = message
            return
        }
        error = message
        phase = unavailable
    }

    func save() async {
        guard let url, phase != .saving, phase != .bookmarkSaving, phase != .saved else { return }
        if spaces.isEmpty {
            error = session.noSpacesErrorText()
            phase = .failed
            return
        }
        guard let selected = selectedSpace else { return }
        phase = .saving
        // Capture the user's choice before the title lookup yields: a refresh
        // landing during the await must not change what this tap writes.
        let kind = saveKind
        let folderId = kind == .normal ? nil : destination.folderId
        await resolveSharedTitle()
        do {
            let outcome = try await session.addTab(
                url: url,
                title: headlineTitle,
                to: selected.id,
                folderId: folderId,
                kind: kind
            )
            savedAsPinnedFallback = outcome.fellBackToPinned
            session.setLastSpaceId(selected.id)
            session.setLastShareWasBookmark(false)
            phase = .saved
            await sleep(.milliseconds(outcome.fellBackToPinned ? 2400 : 480))
            didFinish = true
            onFinished?()
        } catch {
            self.error = session.errorText(error)
            phase = .failed
        }
    }

    /// Opens the bookmark picker: the last bookmark destination, the
    /// sources' folders, and Zen's folders read again in the background.
    func startBookmark() {
        guard canBookmark else { return }
        error = nil
        bookmarkSources = session.bookmarkSources()
        var trees: [BookmarksSource: [BookmarkNode]] = [:]
        for source in bookmarkSources { trees[source] = session.bookmarkTree(for: source) }
        bookmarkTrees = trees
        // Coming back to the picker in the same share keeps the place chosen
        // a moment ago; a new draft, or a place that is gone, starts at the
        // remembered default.
        if let previous = bookmarkDestination, Self.isAvailable(previous, in: trees) {
            bookmarkDestination = previous
        } else {
            bookmarkDestination = session.defaultBookmarkDestination()
        }
        bookmarkTitle = headlineTitle
        bookmarkTitleSeed = bookmarkTitle
        isPickingBookmark = true
        bookmarkPickingGeneration += 1
        let generation = bookmarkPickingGeneration
        if bookmarkSources.contains(.zen) {
            Task { [weak self] in
                guard let self, let fresh = await self.session.refreshZenBookmarks() else { return }
                // Only the newest opening publishes its folder list: a slower
                // older refresh must not bring back a deleted folder.
                guard generation == self.bookmarkPickingGeneration else { return }
                self.bookmarkTrees[.zen] = fresh
                if self.hasChosenBookmarkDestination {
                    // A selected Zen folder that the refresh no longer has needs
                    // a new choice; a still-valid one stays.
                    if let selected = self.bookmarkDestination, selected.source == .zen,
                       !Self.isAvailable(selected, in: [.zen: fresh]) {
                        self.bookmarkDestination = nil
                    }
                } else if ![.bookmarkSaving, .saved, .failed].contains(self.phase) {
                    // The remembered place may only be known now (a Zen folder
                    // with no cache before the read): resolve the automatic
                    // destination again, never a place picked meanwhile, and
                    // never once Save started (the place shown is the one
                    // written). The default comes from the cache, whose write
                    // may have failed: it must exist in the fresh tree too.
                    let resolved = self.session.defaultBookmarkDestination() ?? self.bookmarkDestination
                    self.bookmarkDestination = resolved.flatMap {
                        $0.source != .zen || Self.isAvailable($0, in: [.zen: fresh]) ? $0 : nil
                    }
                }
            }
        }
    }

    /// Whether `destination` still names a place that exists in `trees`.
    private static func isAvailable(
        _ destination: BookmarkDestination,
        in trees: [BookmarksSource: [BookmarkNode]]
    ) -> Bool {
        guard let tree = trees[destination.source] else { return false }
        guard let folderId = destination.folderId else { return true }
        if destination.source == .zen, folderId == BookmarksSaving.toolbarID { return true }
        return tree.contains { $0.node(withID: folderId)?.kind == .folder }
    }

    /// The last share went to the bookmarks: this one opens there too, once
    /// the link is known. Pinning stays one tap away in the corner menu.
    func restoreLastMode() {
        guard !isPickingBookmark, session.lastShareWasBookmark() else { return }
        startBookmark()
    }

    /// The page title arrived after the bookmark mode opened: an untouched
    /// title field follows it.
    func followResolvedTitle() {
        guard isPickingBookmark, bookmarkTitle == bookmarkTitleSeed else { return }
        bookmarkTitle = headlineTitle
        bookmarkTitleSeed = bookmarkTitle
    }

    /// Back to the space picker.
    func cancelBookmark() {
        guard phase != .bookmarkSaving else { return }
        isPickingBookmark = false
        if phase == .failed, !spaces.isEmpty { phase = .pick }
        // A spaces request that failed while the picker was up now has the
        // Pin view to report itself to.
        if spaces.isEmpty, let message = deferredSpacesError {
            deferredSpacesError = nil
            error = message
            phase = session.isSignedIn() ? .failed : .signedOut
        }
    }

    func selectBookmarkDestination(_ destination: BookmarkDestination) {
        guard phase != .bookmarkSaving else { return }
        hasChosenBookmarkDestination = true
        bookmarkDestination = destination
    }

    /// Saves the link as a bookmark at the chosen destination. No account or
    /// space is needed for Custom. The confirmation is the same one a tab
    /// save shows, and it closes the sheet on the same beat.
    func saveBookmark() async {
        guard let url, let destination = bookmarkDestination,
              phase != .saving, phase != .bookmarkSaving, phase != .saved else { return }
        phase = .bookmarkSaving
        error = nil
        bookmarkSaved = false
        bookmarkAlreadySaved = false
        let edited = bookmarkTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        let title: String
        if bookmarkTitle != bookmarkTitleSeed, !edited.isEmpty {
            title = edited
        } else {
            await resolveSharedTitle()
            title = headlineTitle
        }
        do {
            let result = try await session.saveBookmark(url: url, title: title, to: destination)
            session.setLastShareWasBookmark(true)
            savedAsPinnedFallback = false
            bookmarkSaved = true
            bookmarkAlreadySaved = result == .alreadySaved
            phase = .saved
            await sleep(.milliseconds(result == .alreadySaved ? 1400 : 700))
            didFinish = true
            onFinished?()
        } catch {
            // The form stays, with the error under the places: the reader
            // can pick another place or try again.
            self.error = session.bookmarkErrorText(error)
            phase = .failed
        }
    }

    /// Only the space is remembered across shares — never the folder.
    private func lastDestination(fallback spaces: [ZenSpace]) -> PinDestination {
        if let lastSpaceId = session.lastSpaceId(),
           spaces.contains(where: { $0.id == lastSpaceId }) {
            return PinDestination(spaceId: lastSpaceId)
        }
        if let first = spaces.first {
            return PinDestination(spaceId: first.id)
        }
        return PinDestination(spaceId: "")
    }
}
