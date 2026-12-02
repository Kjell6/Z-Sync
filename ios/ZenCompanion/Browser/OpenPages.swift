import Foundation
import UIKit
import WebKit

/// What a page reports to the open pages it belongs to.
@MainActor
protocol MiniBrowserPageHost: AnyObject {
    /// `target=_blank` or `window.open`. Returns the web view of the new page,
    /// built on WebKit's [configuration].
    func openPopup(from model: MiniBrowserModel, url: URL?, configuration: WKWebViewConfiguration) -> WKWebView?
    func openInNewPage(_ url: URL, from model: MiniBrowserModel)
    /// A long press on a link: peek it over the browser, or inside the peek
    /// when the link is in the peek itself.
    func peekLink(_ url: URL, from model: MiniBrowserModel)
    /// `window.close()`.
    func pageRequestedClose(_ model: MiniBrowserModel)
    func pageDidChange(_ model: MiniBrowserModel)
    func pageDidFinishLoading(_ model: MiniBrowserModel)
    func pageWasPinned(_ model: MiniBrowserModel, url: URL)
    /// Returns true when the page was out of sight and simply went to sleep.
    func pageProcessDidTerminate(_ model: MiniBrowserModel) -> Bool
}

/// One page open on this phone. Pages stay open like in any browser, and on
/// disk, until they are closed; with "Keep only chosen pages" on, only those the
/// user keeps do. Neither kind ever enters Zen's data.
@MainActor
@Observable
final class OpenPage: Identifiable {
    let id: String
    let model: MiniBrowserModel
    /// Opened from one of a space's own tabs: it stays only once the user
    /// browses away, so the list does not fill with copies of pinned tabs.
    let openedFromSpace: Bool
    /// The page a link opened this one from. Back returns there once this
    /// page's own history runs out.
    var openerID: String?
    /// When the page was saved to stay; nil until then.
    var keptAt: Date?
    var lastUsedAt: Date
    /// The page as it last looked, for the list and the address bar swipe.
    var shot: UIImage?
    /// Bumped when `shot` is let go, so a load still under way does not bring it back.
    @ObservationIgnored var shotGeneration = 0
    /// True when `shot` is the picture on disk, so letting go of it loses nothing.
    @ObservationIgnored var shotStored = false
    /// The user stopped keeping this page, so it goes with the browser.
    @ObservationIgnored var released = false
    /// WebKit's history blob while the page has no web view.
    @ObservationIgnored var history: Any?

    var isKept: Bool { keptAt != nil }
    var url: URL? { model.pageURL }
    var title: String {
        guard let url else { return String(localized: "kept.new_page") }
        return PageTitle.headline(model.pageTitle, url: url)
    }

    init(
        id: String = UUID().uuidString,
        model: MiniBrowserModel,
        openedFromSpace: Bool = false,
        openerID: String? = nil,
        keptAt: Date? = nil,
        lastUsedAt: Date
    ) {
        self.id = id
        self.model = model
        self.openedFromSpace = openedFromSpace
        self.openerID = openerID
        self.keptAt = keptAt
        self.lastUsedAt = lastUsedAt
    }
}

/// How long a page stays once the user has left it. A month by default.
enum KeptPageLifetime: String, CaseIterable, Identifiable {
    case never
    case day
    case week
    case month

    var id: String { rawValue }

    var title: String {
        switch self {
        case .never: return String(localized: "settings.kept_lifetime.never")
        case .day: return String(localized: "settings.kept_lifetime.day")
        case .week: return String(localized: "settings.kept_lifetime.week")
        case .month: return String(localized: "settings.kept_lifetime.month")
        }
    }

    var interval: TimeInterval? {
        switch self {
        case .never: return nil
        case .day: return 86_400
        case .week: return 7 * 86_400
        case .month: return 30 * 86_400
        }
    }

    @MainActor
    static func stored(in preferences: PreferencesStoring) -> KeptPageLifetime {
        preferences.string(PreferenceKeys.keptPageLifetime, scope: .standard)
            .flatMap(KeptPageLifetime.init(rawValue:)) ?? .month
    }
}

/// What ending a browser session does with a page.
enum LeaveAction: Equatable {
    case update
    case keep
    case discard
}

/// How ending the address edit of a page that never got an address goes. Such
/// a page is a tab the user did not want: it closes instead of staying empty.
enum EmptyAddressEnding: Equatable {
    /// The page before it comes back on screen.
    case back(previousID: String)
    /// Nothing came before it: the open pages' overview takes its place.
    case overview
}

enum KeptPagesPolicy {
    /// A kept page stays and takes its latest address. Any other page stays too,
    /// unless "Keep only chosen pages" is on. Even then a page is not kept
    /// when there is nothing worth reopening (no web address, a failed load),
    /// when it was just pinned into a space, when the user stopped keeping it
    /// during this visit, or when it is a space's tab that was opened and left
    /// without browsing away from it.
    static func onLeave(
        isKept: Bool,
        keepEveryPage: Bool,
        url: URL?,
        failed: Bool,
        pinnedHere: Bool,
        releasedHere: Bool,
        openedFromSpace: Bool,
        browsedAway: Bool
    ) -> LeaveAction {
        if isKept { return .update }
        guard keepEveryPage else { return .discard }
        guard let scheme = url?.scheme?.lowercased(), scheme == "https" || scheme == "http" else { return .discard }
        if failed || pinnedHere || releasedHere { return .discard }
        if openedFromSpace && !browsedAway { return .discard }
        return .keep
    }
}

/// What a preview was opened from. A tab in the spaces opens as a page; a
/// link long-pressed in a page takes over that page instead.
enum PeekOrigin {
    case space
    case link(from: MiniBrowserModel)
}

/// Every page open on this phone, the one on screen and what stays on disk.
///
/// The pages live here and not in the browser view, so they outlast it, the way
/// tabs outlast a browser window. Pages that were never saved to stay go when
/// the browser closes, and the setting decides which ones those are. Only the most
/// recently used pages hold a web view; the others sleep with their history and
/// wake when they are shown. Kept pages live in Application Support as one JSON
/// file plus a picture and a history file per page. They belong to the phone
/// and not to the account, so signing out keeps them.
@MainActor
@Observable
final class OpenPagesStore: MiniBrowserPageHost {
    static let shared: OpenPagesStore = {
        let store = OpenPagesStore(
            directory: FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
                .appendingPathComponent("OpenPages", isDirectory: true)
        )
        store.observeSystem()
        return store
    }()

    /// Pages with a live web view, the one on screen included. A live page
    /// comes back instantly with its scripts still running; each one costs a
    /// web content process.
    static let liveLimit = 4

    /// Oldest first; new pages join at the end, or right after their opener.
    private(set) var pages: [OpenPage] = []
    /// The page on screen; nil while the browser is closed.
    private(set) var activeID: String?

    /// A tab from a space, floating over the spaces instead of opening: not a
    /// page yet. It never enters `pages`, is never saved and keeps out of the
    /// tab switcher, so it either goes or becomes a real page.
    private(set) var peek: MiniBrowserModel?
    /// Where the preview came from, so its controls know what opening means.
    private(set) var peekOrigin: PeekOrigin?

    /// Whether this account can write normal tabs. Follows the synced browser.
    @ObservationIgnored var allowsNormalTabs = false {
        didSet { pages.forEach { $0.model.allowsNormalTabs = allowsNormalTabs } }
    }

    /// Whether saving into a space is offered. Follows the signed-in state:
    /// signed out, every page's pin control is off.
    @ObservationIgnored var canSave = true {
        didSet { pages.forEach { $0.model.canSave = canSave } }
    }

    @ObservationIgnored private let directory: URL
    @ObservationIgnored private let preferences: PreferencesStoring
    @ObservationIgnored private let now: () -> Date
    /// Where a page that closes leaves its address for the archive. Injected
    /// in tests, which never write the reader's own list.
    @ObservationIgnored private let closedPages: ClosedPagesStore
    /// Page ids in the order the address bar swipes through, while switching.
    private var switchingOrder: [String]?
    @ObservationIgnored private var switchingRelease: Task<Void, Never>?
    @ObservationIgnored private let makeModel: @MainActor (URL?) -> MiniBrowserModel
    @ObservationIgnored private var observers: [NSObjectProtocol] = []

    init(
        directory: URL,
        preferences: PreferencesStoring = AppServices.preferences,
        now: @escaping () -> Date = Date.init,
        closedPages: ClosedPagesStore? = nil,
        makeModel: @escaping @MainActor (URL?) -> MiniBrowserModel = { MiniBrowserModel(initialURL: $0) }
    ) {
        self.directory = directory
        self.preferences = preferences
        self.now = now
        self.closedPages = closedPages ?? ClosedPagesStore.shared
        self.makeModel = makeModel
        pages = Self.read(from: directory).map { saved in
            let model = makeModel(saved.url)
            model.restore(title: saved.title)
            // Written before each private page had a store of its own: a fresh one.
            if let id = saved.privateDataID ?? (saved.isPrivate == true ? UUID() : nil) {
                model.makePrivate(id)
            }
            model.markAddressAsVisited()
            let page = OpenPage(id: saved.id, model: model, keptAt: saved.keptAt, lastUsedAt: saved.lastUsedAt)
            model.host = self
            return page
        }
        closeExpired()
        // Their sign-ins stay; what an earlier run left without a page goes.
        PrivateBrowsing.startUp(keeping: privateDataIDs)
    }

    // MARK: - Reading

    var active: OpenPage? {
        guard let activeID else { return nil }
        return page(activeID)
    }

    func page(_ id: String) -> OpenPage? {
        pages.first { $0.id == id }
    }

    /// Puts the page used last back on screen: what "Last tab" does when the
    /// app starts. False when no page stayed, so the overview shows instead.
    @discardableResult
    func reopenLastUsed() -> Bool {
        guard let last = pages.max(by: { $0.lastUsedAt < $1.lastUsedAt }) else { return false }
        activate(last.id)
        return true
    }

    /// Least recently used first, the page on screen last: the order of the
    /// deck, where further right is more recent, as with the running apps.
    var recencyOrder: [OpenPage] {
        pages.filter { $0.id != activeID }.sorted { $0.lastUsedAt < $1.lastUsedAt }
            + pages.filter { $0.id == activeID }
    }

    /// The order the deck and the address bar share. It holds still while the
    /// user is switching, so swiping back lands on the page just left and a
    /// page swiped to does not jump to the front of the deck yet.
    var deckOrder: [OpenPage] {
        guard let switchingOrder else { return recencyOrder }
        return switchingOrder.compactMap(page(_:))
            + pages.filter { !switchingOrder.contains($0.id) }
    }

    /// The pages either side of the active one, for the address bar swipe:
    /// the same neighbours the deck shows it between.
    var neighbours: (previous: OpenPage?, next: OpenPage?) {
        let ordered = deckOrder
        guard let activeID, let index = ordered.firstIndex(where: { $0.id == activeID }) else { return (nil, nil) }
        return (
            index > 0 ? ordered[index - 1] : nil,
            index < ordered.count - 1 ? ordered[index + 1] : nil
        )
    }

    /// A swipe started: the order stays as it is until the user settles.
    func beginSwitching() {
        switchingRelease?.cancel()
        if switchingOrder == nil { switchingOrder = recencyOrder.map(\.id) }
    }

    /// A swipe ended. A page stayed on for a moment becomes the most recent
    /// one, the way a running app moves to the front once it has been used.
    func finishSwitching(after delay: Duration = .seconds(3)) {
        switchingRelease?.cancel()
        switchingRelease = Task { @MainActor [weak self] in
            try? await Task.sleep(for: delay)
            guard !Task.isCancelled else { return }
            self?.switchingOrder = nil
        }
    }

    /// A page was chosen in the deck: it is the current one at once.
    func releaseSwitchingOrder() {
        switchingRelease?.cancel()
        switchingOrder = nil
    }

    /// Keeping a page is a choice only with "Keep only chosen pages" on; the
    /// Keep controls exist for that mode alone.
    var keepsOnlyChosenPages: Bool {
        preferences.bool(PreferenceKeys.keepOnlyChosenPages, scope: .standard)
    }

    func canKeep(_ page: OpenPage) -> Bool {
        if page.isKept { return true }
        guard page.model.pageError == nil else { return false }
        return Self.isWebAddress(page.url)
    }

    // MARK: - Opening and switching

    /// Opens a new page and puts it on screen.
    @discardableResult
    func open(url: URL?, title: String? = nil, openedFromSpace: Bool = false) -> OpenPage {
        let model = makeModel(url)
        if let title { model.restore(title: title) }
        return insert(OpenPage(model: model, openedFromSpace: openedFromSpace, lastUsedAt: now()), after: nil)
    }

    /// Shows `url` as a preview. A preview already up goes. It loads right
    /// away, so opening it needs no second request.
    func startPeek(url: URL, title: String?, origin: PeekOrigin = .space) {
        endPeek()
        let model = makeModel(url)
        if let title { model.restore(title: title) }
        model.host = self
        model.allowsNormalTabs = allowsNormalTabs
        model.canSave = canSave
        // Looked at, not opened: a preview writes no browser history.
        model.isPreview = true
        // A link from a private page is previewed privately, in that page's
        // own store, so it sees the same sign-ins and leaves nothing behind.
        if case .link(let opener) = origin {
            model.inheritPrivacy(from: opener, sharingData: true)
            opener.peekingLink = url
        }
        peek = model
        peekOrigin = origin
        model.wake(history: nil)
    }

    /// Lets the preview go: its web view is released and nothing stays behind.
    /// No history is saved and nothing is persisted.
    func endPeek() {
        guard let model = peek else { return }
        released(peekOrigin)
        peek = nil
        peekOrigin = nil
        model.didLeaveScreen()
        // A press inside the preview is over with it.
        model.peekingLink = nil
        model.sleep()
        discardPreviewData(model)
    }

    /// A preview is going: the press that raised its card over a page is over,
    /// so its release guard goes too and a later tap follows its link as any.
    private func released(_ origin: PeekOrigin?) {
        guard case .link(let opener) = origin else { return }
        opener.peekingLink = nil
        opener.peekEnded()
    }

    /// Ends a link's preview, and only a link's: a space's preview belongs to
    /// the spaces screen and stays when the browser's cover goes.
    func endLinkPeek() {
        guard case .link = peekOrigin else { return }
        endPeek()
    }

    /// Opens the preview as a real page, keeping its live web view, so the page
    /// carries on where the reader left it. Nil when no preview was up.
    @discardableResult
    func openPeekAsPage() -> OpenPage? {
        guard let model = peek else { return nil }
        released(peekOrigin)
        peek = nil
        peekOrigin = nil
        let page = insert(
            OpenPage(model: model, openedFromSpace: false, lastUsedAt: now()),
            after: nil
        )
        // It is a page now: no press is pending on it, and the address it was
        // showing counts as a visit.
        model.peekingLink = nil
        model.recordVisitOnceAsPage()
        return page
    }

    /// A link preview taken into the page it was pressed in: that page becomes
    /// the link instead of a new one opening.
    func openPeekInPlace() {
        guard case .link(let opener) = peekOrigin, let preview = peek, let url = preview.pageURL else {
            endPeek()
            return
        }
        // The page the link was pressed in can be gone while the card is up (a
        // snapshot replaced the pages): the link then becomes a page of its
        // own, rather than loading into a page nothing owns any more.
        guard let page = pages.first(where: { $0.model === opener }) else {
            openPeekAsPage()
            return
        }
        endPeek()
        // The page that becomes the link is the one the reader is on, awake
        // before it takes the new address.
        if page.id != activeID {
            activate(page.id)
        }
        page.model.load(url: url)
    }

    private func insert(_ page: OpenPage, after opener: OpenPage?) -> OpenPage {
        page.model.host = self
        page.model.allowsNormalTabs = allowsNormalTabs
        page.model.canSave = canSave
        if let opener, let index = pages.firstIndex(where: { $0.id == opener.id }) {
            pages.insert(page, at: index + 1)
        } else {
            pages.append(page)
        }
        activate(page.id)
        return page
    }

    /// Puts a page on screen and leaves the one that was there.
    func activate(_ id: String) {
        guard let page = page(id) else { return }
        if let current = active, current.id != id {
            leaveScreen(current)
        }
        page.lastUsedAt = now()
        activeID = id
        wake(page, onScreen: true)
        trimLivePages()
        persist()
    }

    private func leaveScreen(_ page: OpenPage) {
        page.model.commitPendingPinSave()
        page.model.didLeaveScreen()
        page.lastUsedAt = now()
        saveHistory(of: page)
    }

    private func wake(_ page: OpenPage, onScreen: Bool) {
        guard page.model.webView == nil else { return }
        page.model.wake(history: page.history ?? storedHistory(of: page), onScreen: onScreen)
        page.history = nil
    }

    /// Wakes the pages either side of the active one, so they can follow the
    /// finger as real pages rather than as pictures. They are not the tab in
    /// front, so their automatic translation waits until they are swiped to.
    func prepareNeighbours() {
        let around = neighbours
        for page in [around.previous, around.next].compactMap({ $0 }) {
            // The swipe shows this picture until the woken page paints.
            Task { await loadShot(of: page) }
            wake(page, onScreen: false)
        }
    }

    private func putToSleep(_ page: OpenPage) {
        if let history = page.model.sleep() {
            page.history = history
            writeHistory(history, of: page)
        }
    }

    /// Keeps the most recently used pages live.
    private func trimLivePages(limit: Int = OpenPagesStore.liveLimit) {
        let live = pages
            .filter { $0.model.webView != nil && $0.id != activeID }
            .sorted { $0.lastUsedAt > $1.lastUsedAt }
        for page in live.dropFirst(max(0, limit - 1)) {
            putToSleep(page)
        }
    }

    /// Puts a page where another one is. The swipe follows the same order.
    func move(_ id: String, onto target: String) {
        guard id != target,
              let from = pages.firstIndex(where: { $0.id == id }),
              let to = pages.firstIndex(where: { $0.id == target }) else { return }
        pages.move(fromOffsets: IndexSet(integer: from), toOffset: to > from ? to + 1 : to)
        persist()
    }

    // MARK: - A new page left without an address

    /// A page still waiting for its first address, whose address edit is
    /// ending: that tab was never wanted, so it closes. Nil for a page that
    /// loaded something, which stays as it is.
    func emptyAddressEnding(of id: String) -> EmptyAddressEnding? {
        guard let page = page(id), page.model.opensWithSearch else { return nil }
        if let previous = neighbours.previous, previous.id != id {
            return .back(previousID: previous.id)
        }
        return .overview
    }

    /// Ends a page nothing was ever loaded in: the page before it comes back,
    /// or the overview does when none came before. Returns the page left on
    /// screen, nil when no page is left.
    @discardableResult
    func endEmptyAddress(_ id: String) -> OpenPage? {
        guard let ending = emptyAddressEnding(of: id) else { return page(id) }
        if case .back(let previousID) = ending {
            activate(previousID)
        }
        discardWithoutRecord(id)
        return active
    }

    // MARK: - Closing

    /// Ends a page the reader closed: the menu, the card thrown away, the last
    /// one of a close-all, `window.close()`. Back on screen comes the page that
    /// opened it, otherwise the one used last. Returns false when no page is
    /// left on screen.
    @discardableResult
    func close(_ id: String) -> Bool {
        end(id, closedAs: .manual)
    }

    /// Ends a page the browser let go of itself, which the archive keeps too.
    private func closeByItself(_ id: String) {
        end(id, closedAs: .automatic)
    }

    /// Ends a page that did not close: one that moved into a space, or a new
    /// tab nothing was ever loaded in. Neither belongs in the archive.
    private func discardWithoutRecord(_ id: String) {
        end(id, closedAs: nil)
    }

    /// Takes a page off the list, after writing it down when [reason] asks for
    /// it. The page is written down while its address and title are still
    /// there, before its model and files go.
    @discardableResult
    private func end(_ id: String, closedAs reason: ClosedPageReason?) -> Bool {
        guard let index = pages.firstIndex(where: { $0.id == id }) else { return activeID != nil }
        let page = pages[index]
        let wasActive = activeID == id
        recordClosed(page, reason: reason)
        page.model.commitPendingPinSave()
        page.model.sleep()
        pages.remove(at: index)
        removeFiles(of: page)
        discardPrivateData(of: [page])
        for other in pages where other.openerID == id {
            other.openerID = page.openerID
        }
        if wasActive {
            activeID = nil
            // The deck runs by recency: the page used last comes back.
            let next = page.openerID.flatMap(self.page) ?? pages.max { $0.lastUsedAt < $1.lastUsedAt }
            if let next {
                activate(next.id)
            }
        }
        persist()
        return activeID != nil
    }

    /// Ends every page. The browser, if it was open, closes with them.
    func closeAll() {
        for page in pages {
            recordClosed(page, reason: .manual)
            page.model.commitPendingPinSave()
            page.model.sleep()
        }
        let gone = pages
        pages = []
        activeID = nil
        discardPrivateData(of: gone)
        try? FileManager.default.removeItem(at: directory)
    }

    /// Writes a page down for the archive, before it is gone. A private page is
    /// never written down, and only a web address is worth reopening.
    private func recordClosed(_ page: OpenPage, reason: ClosedPageReason?) {
        guard let reason, !page.model.isPrivate, let url = page.url else { return }
        closedPages.record(
            url: url,
            title: PageTitle.usable(page.model.pageTitle, url: url),
            reason: reason,
            at: now()
        )
    }

    /// A page the browser does not carry into its next session: "Keep only
    /// chosen pages" let go of it, or there was nothing worth reopening. A page
    /// that moved into a space has not closed, so it is left out.
    private func recordDiscarded(_ page: OpenPage) {
        let model = page.model
        guard !PageTitle.sameDocument(model.pinnedURL, page.url) else { return }
        let browsedAway = model.webView?.canGoBack ?? model.sleptWithBackHistory
        guard !(page.openedFromSpace && !browsedAway) else { return }
        guard model.pageError == nil else { return }
        recordClosed(page, reason: .automatic)
    }

    /// Pages that stay let go of their web views; the others go.
    func endBrowserSession() {
        let onScreen = activeID
        activeID = nil
        for page in pages {
            page.model.commitPendingPinSave()
            page.model.didLeaveScreen()
            // Only what was in use: the others keep counting down.
            if page.id == onScreen { page.lastUsedAt = now() }
            saveIfItStays(page)
            guard page.isKept else {
                recordDiscarded(page)
                page.model.sleep()
                removeFiles(of: page)
                continue
            }
            putToSleep(page)
        }
        let gone = pages.filter { !$0.isKept }
        pages.removeAll { !$0.isKept }
        discardPrivateData(of: gone)
        // A page's way back ends with the page it led to.
        for page in pages where page.openerID.flatMap(self.page) == nil {
            page.openerID = nil
        }
        persist()
    }

    /// Saves what would stay if the browser closed now, without taking any
    /// page off screen: the app may be ended in the background while the
    /// browser is up.
    func saveStayingPages() {
        for page in pages { saveIfItStays(page) }
        persist()
    }

    /// Pages past the chosen lifetime close by themselves. The page on
    /// screen is in use, so it is never one of them.
    func closeExpired() {
        guard let interval = KeptPageLifetime.stored(in: preferences).interval else { return }
        let deadline = now().addingTimeInterval(-interval)
        for page in pages where page.isKept && page.id != activeID && page.lastUsedAt <= deadline {
            closeByItself(page.id)
        }
    }

    // MARK: - Keeping

    /// Keep Page / Kept. Tapping again lets the page go with the browser.
    func toggleKeep(_ id: String) {
        guard let page = page(id) else { return }
        if page.isKept {
            release(page)
            AppServices.haptics.selectionChanged()
        } else if canKeep(page) {
            keep(page)
            AppServices.haptics.pinSucceeded()
        }
    }

    private func keep(_ page: OpenPage) {
        guard !page.isKept else { return }
        page.keptAt = now()
        page.released = false
        if let shot = page.shot { writeShot(shot, of: page) }
        saveHistory(of: page)
        persist()
    }

    private func release(_ page: OpenPage, byUser: Bool = true) {
        page.keptAt = nil
        if byUser { page.released = true }
        restoreShot(of: page)
        removeFiles(of: page)
        persist()
    }

    private var privateDataIDs: Set<UUID> {
        var ids = Set(pages.compactMap(\.model.privateDataID))
        // A preview shares its opener's store and is not a page yet: while it
        // is up, that store is in use even when the opener has gone.
        if let id = peek?.privateDataID { ids.insert(id) }
        return ids
    }

    /// Private pages that went take their website data with them, unless a
    /// popup of theirs, or a preview, still has it open.
    private func discardPrivateData(of gone: [OpenPage]) {
        let inUse = privateDataIDs
        for id in Set(gone.compactMap(\.model.privateDataID)) where !inUse.contains(id) {
            PrivateBrowsing.discard(id)
        }
    }

    /// An ending preview takes its private store with it when no page shows
    /// that store any more; a preview of a normal page keeps nothing.
    private func discardPreviewData(_ model: MiniBrowserModel) {
        guard let id = model.privateDataID, !privateDataIDs.contains(id) else { return }
        PrivateBrowsing.discard(id)
    }

    private func saveIfItStays(_ page: OpenPage) {
        let model = page.model
        let action = KeptPagesPolicy.onLeave(
            isKept: page.isKept,
            keepEveryPage: !keepsOnlyChosenPages,
            url: page.url,
            failed: model.pageError != nil,
            pinnedHere: PageTitle.sameDocument(model.pinnedURL, page.url),
            releasedHere: page.released,
            openedFromSpace: page.openedFromSpace,
            browsedAway: model.webView?.canGoBack ?? model.sleptWithBackHistory
        )
        if action == .keep { keep(page) }
    }

    // MARK: - Page reports

    func openPopup(from model: MiniBrowserModel, url: URL?, configuration: WKWebViewConfiguration) -> WKWebView? {
        // A preview has no window to give: a popup loads inside it.
        if peek === model {
            if let url { model.load(url: url) }
            return nil
        }
        let opener = pages.first { $0.model === model }
        let popup = makeModel(url ?? URL(string: "about:blank"))
        popup.inheritPrivacy(from: model, sharingData: true)
        let webView = MiniBrowserWebDriver.attach(to: popup, configuration: configuration)
        let page = OpenPage(model: popup, openerID: opener?.id, lastUsedAt: now())
        _ = insert(page, after: opener)
        return webView
    }

    func openInNewPage(_ url: URL, from model: MiniBrowserModel) {
        // A preview has only itself: the link opens in it.
        if peek === model {
            model.load(url: url)
            return
        }
        let opener = pages.first { $0.model === model }
        let newModel = makeModel(url)
        newModel.inheritPrivacy(from: model, sharingData: false)
        let page = OpenPage(model: newModel, openerID: opener?.id, lastUsedAt: now())
        _ = insert(page, after: opener)
    }

    /// A long press on a link. From a page it peeks the link over the browser;
    /// inside the preview it loads there, so the reader can go on browsing it.
    func peekLink(_ url: URL, from model: MiniBrowserModel) {
        if peek === model {
            // Loaded now, on the press: the lift that ends it must not load
            // the same link a second time.
            model.peekingLink = url
            model.load(url: url)
            return
        }
        startPeek(url: url, title: nil, origin: .link(from: model))
    }

    func pageRequestedClose(_ model: MiniBrowserModel) {
        // A page inside the preview asks to close: the preview goes.
        if peek === model {
            endPeek()
            return
        }
        guard let page = pages.first(where: { $0.model === model }) else { return }
        close(page.id)
    }

    func pageDidChange(_ model: MiniBrowserModel) {
        guard pages.contains(where: { $0.model === model && $0.isKept }) else { return }
        persist()
    }

    /// A page that stays is saved as soon as it has loaded, not only when the
    /// browser closes: the app can end at any moment without saying so.
    func pageDidFinishLoading(_ model: MiniBrowserModel) {
        guard let page = pages.first(where: { $0.model === model }) else { return }
        saveIfItStays(page)
        saveHistory(of: page)
        guard page.id == activeID else { return }
        Task { await capture(page) }
    }

    func pageWasPinned(_ model: MiniBrowserModel, url: URL) {
        guard let page = pages.first(where: { $0.model === model }), page.isKept else { return }
        // Still pinned? A page that moved on stays what it was.
        guard PageTitle.sameDocument(url, page.url) else { return }
        if page.id == activeID {
            // Still on screen; it stays if the user browses on from here.
            release(page, byUser: false)
        } else {
            discardWithoutRecord(page.id)
        }
    }

    func pageProcessDidTerminate(_ model: MiniBrowserModel) -> Bool {
        guard let page = pages.first(where: { $0.model === model }), page.id != activeID else { return false }
        putToSleep(page)
        return true
    }

    // MARK: - Pictures

    /// Pictures the page as it looks now. Only the web view is drawn, so the
    /// bar and menus never end up in it, and it has to be on screen. The page
    /// keeps a small copy; the full picture comes back for the zoom into the
    /// overview and is not held on to.
    @discardableResult
    func capture(_ page: OpenPage) async -> UIImage? {
        guard let image = await snapshot(page) else { return nil }
        keep(image, for: page)
        return image
    }

    /// The page as it looks now, whole. Only the web view is drawn, so the bar
    /// and menus never end up in it, and it has to be on screen.
    private func snapshot(_ page: OpenPage) async -> UIImage? {
        guard let webView = page.model.webView, webView.window != nil,
              webView.bounds.width > 0, webView.bounds.height > 0 else { return nil }
        return try? await webView.takeSnapshot(configuration: WKSnapshotConfiguration())
    }

    /// The page keeps a small copy; the full picture comes back for the zoom
    /// into the overview and is not held on to.
    private func keep(_ image: UIImage, for page: OpenPage) {
        let small = Self.shrunk(image)
        page.shot = small
        page.shotStored = false
        // The page may have been closed while the snapshot was on its way.
        if page.isKept, self.page(page.id) != nil { writeShot(small, of: page) }
    }

    /// A picture with nothing on it: one flat colour, which is what a web view
    /// looks like for a moment while it lays itself out again.
    private static func looksEmpty(_ image: UIImage) -> Bool {
        guard let cgImage = image.cgImage else { return false }
        let side = 16
        var pixels = [UInt8](repeating: 0, count: side * side * 4)
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let space = CGColorSpace(name: CGColorSpace.sRGB),
                  let context = CGContext(
                    data: buffer.baseAddress,
                    width: side,
                    height: side,
                    bitsPerComponent: 8,
                    bytesPerRow: side * 4,
                    space: space,
                    bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
                  ) else { return false }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: side, height: side))
            return true
        }
        guard drawn else { return false }
        var low = 255
        var high = 0
        for index in stride(from: 0, to: pixels.count, by: 4) {
            for channel in 0..<3 {
                let value = Int(pixels[index + channel])
                low = min(low, value)
                high = max(high, value)
            }
        }
        return high - low <= 6
    }

    private static func shrunk(_ image: UIImage) -> UIImage {
        guard image.size.width > shotWidth else { return image }
        let size = CGSize(width: shotWidth, height: image.size.height * shotWidth / image.size.width)
        return UIGraphicsImageRenderer(size: size).image { _ in
            image.draw(in: CGRect(origin: .zero, size: size))
        }
    }

    /// Takes the picture of every page still on screen again, for cards of the
    /// shape `cardAspect` (height over width). A card is the page at the size
    /// the window gives it now: turning the iPhone changes that shape, and the
    /// picture kept was the old one — letterboxed at the top of a taller card,
    /// or clipped in a wider one, until the page was opened again. A picture
    /// that already has the card's shape stays, as does every picture of a
    /// page with no live view.
    func refreshShots(cardAspect: CGFloat) async {
        guard cardAspect > 0.05 else { return }
        for page in pages where page.model.webView != nil {
            if let shot = page.shot,
               abs(shot.size.height / max(shot.size.width, 1) - cardAspect) <= cardAspect * 0.04 {
                continue
            }
            // A rotation leaves the web view unpainted for a moment, and its
            // page can be reloading. A blank picture must not take the place
            // of the page's own, so the old one stays while this looks again,
            // with more air as the page settles.
            for attempt in 0..<20 {
                guard !Task.isCancelled else { return }
                if let image = await snapshot(page), !Self.looksEmpty(image) {
                    keep(image, for: page)
                    break
                }
                try? await Task.sleep(for: .milliseconds(attempt < 4 ? 200 : 400))
            }
        }
    }

    func loadShot(of page: OpenPage) async {
        guard page.shot == nil else { return }
        let file = fileURL(page.id, "jpg")
        let generation = page.shotGeneration
        let data = await Task.detached(priority: .utility) { try? Data(contentsOf: file) }.value
        // Let go again while it loaded: the card is no longer near the focus.
        guard page.shotGeneration == generation else { return }
        if page.shot == nil, let data, let image = UIImage(data: data) {
            page.shot = image
            // What the disk holds, so letting go of it costs nothing.
            page.shotStored = true
        }
    }

    /// Reads a kept page's picture back from its file. Letting go of the page
    /// deletes that file, and a card far from the deck's focus has already
    /// dropped the picture, so it must be here before that happens.
    private func restoreShot(of page: OpenPage) {
        guard page.shot == nil else { return }
        guard let data = try? Data(contentsOf: fileURL(page.id, "jpg")), let image = UIImage(data: data) else { return }
        page.shot = image
        // The file goes right after this.
        page.shotStored = false
    }

    /// A card far from the deck's focus lets go of its picture, but only when
    /// the disk can give it back: the page is kept and the picture it holds is
    /// the one on disk (writes are synchronous here, so a write that failed
    /// left an older file behind). The page on screen and pages with a web view
    /// keep theirs.
    func dropShot(of page: OpenPage) {
        guard page.id != activeID, page.model.webView == nil, page.isKept else { return }
        if page.shot != nil {
            guard page.shotStored, FileManager.default.fileExists(atPath: fileURL(page.id, "jpg").path) else { return }
        }
        page.shotGeneration += 1
        page.shot = nil
        page.shotStored = false
    }

    private static let shotWidth = 240.0

    private func writeShot(_ image: UIImage, of page: OpenPage) {
        guard let data = image.jpegData(compressionQuality: 0.72) else { return }
        ensureDirectory()
        // On the main actor, like the removal: a write still under way could
        // otherwise bring back the file of a page that just went. A failed
        // write leaves the older file, so the page keeps the newer picture.
        page.shotStored = (try? data.write(to: fileURL(page.id, "jpg"), options: .atomic)) != nil
    }

    // MARK: - History

    private func saveHistory(of page: OpenPage) {
        // A sleeping page holds what its web view gave up.
        guard let history = page.model.webView?.interactionState ?? page.history else { return }
        page.history = history
        writeHistory(history, of: page)
    }

    private func writeHistory(_ history: Any, of page: OpenPage) {
        guard page.isKept, let data = history as? Data else { return }
        ensureDirectory()
        try? data.write(to: fileURL(page.id, "state"), options: .atomic)
    }

    private func storedHistory(of page: OpenPage) -> Any? {
        guard page.isKept else { return nil }
        return try? Data(contentsOf: fileURL(page.id, "state"))
    }

    // MARK: - System

    private func observeSystem() {
        let center = NotificationCenter.default
        observers.append(center.addObserver(
            forName: UIApplication.didEnterBackgroundNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.didEnterBackground() }
        })
        observers.append(center.addObserver(
            forName: UIApplication.didReceiveMemoryWarningNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.trimLivePages(limit: 1) }
        })
    }

    /// The app may not come back, so what would stay on close is saved now.
    private func didEnterBackground() {
        for page in pages {
            saveIfItStays(page)
            if page.id == activeID { page.lastUsedAt = now() }
            saveHistory(of: page)
        }
        persist()
    }

    // MARK: - Files

    private func fileURL(_ id: String, _ suffix: String) -> URL {
        directory.appendingPathComponent("\(id).\(suffix)")
    }

    private func removeFiles(of page: OpenPage) {
        try? FileManager.default.removeItem(at: fileURL(page.id, "jpg"))
        try? FileManager.default.removeItem(at: fileURL(page.id, "state"))
    }

    /// Never in a device backup: the pages are local by promise.
    private func ensureDirectory() {
        guard !FileManager.default.fileExists(atPath: directory.path) else { return }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var target = directory
        try? target.setResourceValues(values)
    }

    private func persist() {
        let saved = pages.compactMap { page -> SavedPage? in
            guard let keptAt = page.keptAt, let url = page.url else { return nil }
            return SavedPage(
                id: page.id, url: url, title: page.model.pageTitle, keptAt: keptAt,
                lastUsedAt: page.lastUsedAt, privateDataID: page.model.privateDataID, isPrivate: nil
            )
        }
        ensureDirectory()
        guard let data = try? JSONEncoder().encode(saved) else { return }
        // The list in memory still holds; the next write tries again.
        try? data.write(to: directory.appendingPathComponent(Self.fileName), options: .atomic)
    }

    /// Writes the pages that stay down now, without waiting for the next
    /// change. Nothing is written away: what is on disk is replaced by what is
    /// here.
    func writeKeptPages() {
        persist()
    }

    private struct SavedPage: Codable {
        let id: String
        /// A page without one was never a real page; it is not restored.
        let url: URL?
        let title: String
        let keptAt: Date
        let lastUsedAt: Date
        /// A private page's own website data; absent for a normal page.
        let privateDataID: UUID?
        /// Written by builds before each private page had a store of its own.
        let isPrivate: Bool?
    }

    private static let fileName = "pages.json"

    private static func read(from directory: URL) -> [SavedPage] {
        guard let data = try? Data(contentsOf: directory.appendingPathComponent(fileName)) else { return [] }
        // A damaged file loses the list, not the app. A page written without
        // an address — by an older build, or a kept page that never loaded —
        // has nothing to reopen and goes.
        let saved = (try? JSONDecoder().decode([SavedPage].self, from: data)) ?? []
        return saved.filter { $0.url != nil }
    }

    private static func isWebAddress(_ url: URL?) -> Bool {
        guard let scheme = url?.scheme?.lowercased() else { return false }
        return scheme == "http" || scheme == "https"
    }
}
