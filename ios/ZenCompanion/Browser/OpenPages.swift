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
    /// when the link is in the peek itself. `point` is where the finger is,
    /// in window coordinates, so the preview can grow out of it.
    func peekLink(_ url: URL, from model: MiniBrowserModel, at point: CGPoint?)
    /// `window.close()`.
    func pageRequestedClose(_ model: MiniBrowserModel)
    func pageDidChange(_ model: MiniBrowserModel)
    func pageDidFinishLoading(_ model: MiniBrowserModel)
    func pageWasPinned(_ model: MiniBrowserModel, url: URL)
    /// Returns true when the page was out of sight and simply went to sleep.
    func pageProcessDidTerminate(_ model: MiniBrowserModel) -> Bool
}

/// One page open on this phone. Pages stay open like in any browser, and on
/// disk, until they are closed or reach the chosen lifetime. They never enter
/// Zen's data.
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
    case twelveHours = "twelve_hours"
    case day
    case threeDays = "three_days"
    case week
    case month
    case never

    var id: String { rawValue }

    var title: String {
        switch self {
        case .twelveHours: return String(localized: "settings.kept_lifetime.twelve_hours")
        case .day: return String(localized: "settings.kept_lifetime.twenty_four_hours")
        case .threeDays: return String(localized: "settings.kept_lifetime.three_days")
        case .week: return String(localized: "settings.kept_lifetime.week")
        case .month: return String(localized: "settings.kept_lifetime.month")
        case .never: return String(localized: "settings.kept_lifetime.never")
        }
    }

    var interval: TimeInterval? {
        switch self {
        case .twelveHours: return 43_200
        case .day: return 86_400
        case .threeDays: return 3 * 86_400
        case .week: return 7 * 86_400
        case .month: return 30 * 86_400
        case .never: return nil
        }
    }

    /// The value beside "Archive inactive tabs": the menu's choice without its
    /// "After", so the row stays on one line at every width.
    var shortTitle: String {
        switch self {
        case .twelveHours: return String(localized: "settings.kept_lifetime_short.twelve_hours")
        case .day: return String(localized: "settings.kept_lifetime_short.twenty_four_hours")
        case .threeDays: return String(localized: "settings.kept_lifetime_short.three_days")
        case .week: return String(localized: "settings.kept_lifetime_short.week")
        case .month: return String(localized: "settings.kept_lifetime_short.month")
        case .never: return String(localized: "settings.kept_lifetime.never")
        }
    }

    /// The archive's note under its lifetime row: what lands there, and when.
    var archiveFooter: String {
        switch self {
        case .twelveHours: return String(localized: "archive.footer.twelve_hours")
        case .day: return String(localized: "archive.footer.twenty_four_hours")
        case .threeDays: return String(localized: "archive.footer.three_days")
        case .week: return String(localized: "archive.footer.week")
        case .month: return String(localized: "archive.footer.month")
        case .never: return String(localized: "archive.footer.never")
        }
    }

    @MainActor
    static func stored(in preferences: PreferencesStoring) -> KeptPageLifetime {
        preferences.string(PreferenceKeys.keptPageLifetime, scope: .standard)
            .flatMap(KeptPageLifetime.init(rawValue:)) ?? .month
    }

    @MainActor
    func store(in preferences: PreferencesStoring) {
        preferences.setString(rawValue, PreferenceKeys.keptPageLifetime, scope: .standard)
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
    /// Any page stays, and a kept one takes its latest address. A page is not
    /// kept when there is nothing worth reopening (no web address, a failed
    /// load), when it was just pinned into a space, or when it is a space's
    /// tab that was opened and left without browsing away from it.
    static func onLeave(
        isKept: Bool,
        url: URL?,
        failed: Bool,
        pinnedHere: Bool,
        openedFromSpace: Bool,
        browsedAway: Bool
    ) -> LeaveAction {
        if isKept { return .update }
        guard let scheme = url?.scheme?.lowercased(), scheme == "https" || scheme == "http" else { return .discard }
        if failed || pinnedHere { return .discard }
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
/// tabs outlast a browser window. Pages stay when the browser closes, unless
/// there is nothing worth reopening, and they close by themselves once the
/// chosen lifetime passes. Only the most recently used pages hold a web view;
/// the others sleep with their history and wake when they are shown. Every page
/// that stays is written to Application Support as one JSON file plus a picture
/// and a history file per page. They belong to the phone and not to the account,
/// so signing out keeps them.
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
    /// A sheet that came up on its own covers the browser: the address field
    /// gives up the keyboard, but its search stays open and goes on after.
    var holdsAddressKeyboard = false

    /// A tab from a space, floating over the spaces instead of opening: not a
    /// page yet. It never enters `pages`, is never saved and keeps out of the
    /// tab switcher, so it either goes or becomes a real page.
    private(set) var peek: MiniBrowserModel?
    /// Where the preview came from, so its controls know what opening means.
    private(set) var peekOrigin: PeekOrigin?
    /// Where the finger held the link that raised the preview, in window
    /// coordinates: the card grows out of it and shrinks back into it.
    private(set) var peekAnchor: CGPoint?
    /// A link's preview is being taken into its page: the card grows over
    /// the screen while the page loads the link, and the browser's bar is
    /// already back above it.
    private(set) var peekOpening = false

    /// Whether this account can write normal tabs. Follows the synced browser.
    @ObservationIgnored var allowsNormalTabs = false {
        didSet { pages.forEach { $0.model.allowsNormalTabs = allowsNormalTabs } }
    }

    /// Whether saving into a space is offered. Follows the signed-in state:
    /// signed out, every page's pin control is off.
    @ObservationIgnored var canSave = true {
        didSet {
            pages.forEach { $0.model.canSave = canSave }
            // An open preview follows too, so its menu drops the signed-in
            // actions on sign-out as the page menu does.
            peek?.canSave = canSave
        }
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
            model.restore(title: saved.title, zoom: saved.zoom, desktop: saved.desktop)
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
    func startPeek(url: URL, title: String?, origin: PeekOrigin = .space, anchor: CGPoint? = nil) {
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
        peekAnchor = anchor
        peekOpening = false
        model.wake(history: nil)
    }

    /// Lets the preview go: its web view is released and nothing stays behind.
    /// No history is saved and nothing is persisted.
    func endPeek() {
        guard let model = peek else { return }
        released(peekOrigin)
        peek = nil
        peekOrigin = nil
        peekAnchor = nil
        peekOpening = false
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
        // A link's preview becomes a page beside the one it was pressed in,
        // as a link opened in a new page does: Back returns there.
        var opener: OpenPage?
        if case .link(let from) = peekOrigin {
            opener = pages.first { $0.model === from }
        }
        released(peekOrigin)
        peek = nil
        peekOrigin = nil
        peekAnchor = nil
        peekOpening = false
        let page = insert(
            OpenPage(model: model, openedFromSpace: false, openerID: opener?.id, lastUsedAt: now()),
            after: opener
        )
        // It is a page now: no press is pending on it, and the address it was
        // showing counts as a visit.
        model.peekingLink = nil
        model.recordVisitOnceAsPage()
        return page
    }

    /// A page the browser slides to from the one on screen, the way the
    /// bar's swipe does. Set when a preview opens in a new tab; the browser
    /// takes it and runs the slide.
    var slideTarget: String?

    /// Opens a link's preview as a new tab right of the page it was pressed
    /// in, without showing it yet: the browser slides over to it (see
    /// `slideTarget`), so it reads as a tab of its own. Anything else opens
    /// the plain way.
    @discardableResult
    func openPeekInNewTab() -> OpenPage? {
        guard case .link(let from) = peekOrigin, let model = peek,
              let opener = pages.first(where: { $0.model === from }), opener.id == activeID else {
            return openPeekAsPage()
        }
        released(peekOrigin)
        peek = nil
        peekOrigin = nil
        peekAnchor = nil
        peekOpening = false
        // The order holds still for the slide, with the new tab as the page's
        // right neighbour: where the bar's swipe finds the next page.
        beginSwitching()
        let page = insert(
            OpenPage(model: model, openedFromSpace: false, openerID: opener.id, lastUsedAt: now()),
            after: opener,
            activates: false
        )
        if var order = switchingOrder, let index = order.firstIndex(of: opener.id) {
            order.removeAll { $0 == page.id }
            order.insert(page.id, at: index + 1)
            switchingOrder = order
        }
        model.peekingLink = nil
        model.recordVisitOnceAsPage()
        slideTarget = page.id
        return page
    }

    /// The first half of taking a link's preview into its page: the page
    /// starts loading the link while the card, grown over the whole screen,
    /// still covers it. The caller ends the preview once the page shows it,
    /// so the reader never sees the page reload. Returns the page's model, or
    /// nil when there was none and the preview was opened the plain way.
    func beginOpeningPeekInPlace() -> MiniBrowserModel? {
        guard case .link(let opener) = peekOrigin, let preview = peek, let url = preview.pageURL,
              let page = pages.first(where: { $0.model === opener }) else {
            openPeekInPlace()
            return nil
        }
        // The press is over: the page may follow the link now.
        released(peekOrigin)
        if page.id != activeID {
            activate(page.id)
        }
        page.model.load(url: url)
        peekOpening = true
        return page.model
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

    private func insert(_ page: OpenPage, after opener: OpenPage?, activates: Bool = true) -> OpenPage {
        page.model.host = self
        page.model.allowsNormalTabs = allowsNormalTabs
        page.model.canSave = canSave
        if let opener, let index = pages.firstIndex(where: { $0.id == opener.id }) {
            pages.insert(page, at: index + 1)
        } else {
            pages.append(page)
        }
        if activates {
            activate(page.id)
        } else {
            persist()
        }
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
        // A locked private page loads behind its cover, without a sound.
        if PrivateTabLock.shared.isLocked(page: page.model.privateLockID) {
            page.model.webView?.setAllMediaPlaybackSuspended(true, completionHandler: nil)
        }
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

    /// The private tabs locked: their sound and video stop and cannot start
    /// again until Face ID opens the tab. One that had any media goes to
    /// sleep, so the system's media controls forget the site as well.
    private func silenceLockedPrivatePages() {
        let lock = PrivateTabLock.shared
        for page in pages where lock.isLocked(page: page.model.privateLockID) {
            guard let webView = page.model.webView else { continue }
            Self.silence(webView)
            Task { @MainActor [weak self] in
                // Paused or suspended still reads as media: any at all put
                // the site into the system's media controls.
                let state = await webView.requestMediaPlaybackState()
                guard let self, state != .none, page.model.webView === webView,
                      lock.isLocked(page: page.model.privateLockID) else { return }
                self.putToSleep(page)
            }
        }
        // A link's preview over a private page shares its data, and its sound.
        if let peek, lock.isLocked(page: peek.privateLockID), let webView = peek.webView {
            Self.silence(webView)
        }
    }

    private static func silence(_ webView: WKWebView) {
        webView.pauseAllMediaPlayback(completionHandler: nil)
        webView.closeAllMediaPresentations(completionHandler: nil)
        webView.setAllMediaPlaybackSuspended(true, completionHandler: nil)
    }

    /// The lock was turned off: the media it suspended may play again.
    private func releasePrivatePages() {
        for page in pages where page.model.isPrivate {
            page.model.webView?.setAllMediaPlaybackSuspended(false, completionHandler: nil)
        }
    }

    /// Face ID opened this private tab: asleep, it wakes; its media may play.
    func privatePageUnlocked(_ page: OpenPage) {
        wake(page, onScreen: page.id == activeID)
        page.model.webView?.setAllMediaPlaybackSuspended(false, completionHandler: nil)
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

    private func keep(_ page: OpenPage) {
        guard !page.isKept else { return }
        page.keptAt = now()
        if let shot = page.shot { writeShot(shot, of: page) }
        saveHistory(of: page)
        persist()
    }

    private func release(_ page: OpenPage) {
        page.keptAt = nil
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
            url: page.url,
            failed: model.pageError != nil,
            pinnedHere: PageTitle.sameDocument(model.pinnedURL, page.url),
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
    func peekLink(_ url: URL, from model: MiniBrowserModel, at point: CGPoint?) {
        if peek === model {
            // Loaded now, on the press: the lift that ends it must not load
            // the same link a second time.
            model.peekingLink = url
            model.load(url: url)
            return
        }
        startPeek(url: url, title: nil, origin: .link(from: model), anchor: point)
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
            release(page)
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
        guard let webView = page.model.webView, webView.window != nil,
              webView.bounds.width > 0, webView.bounds.height > 0 else { return nil }
        // A web view that runs on under the status bar pictures the page
        // from where it starts, as the card shows it.
        let configuration = WKSnapshotConfiguration()
        let top = (webView as? MiniBrowserWebView)?.topClearance ?? 0
        if top > 0, webView.bounds.height > top {
            configuration.rect = CGRect(
                x: 0, y: top, width: webView.bounds.width, height: webView.bounds.height - top
            )
        }
        guard let image = try? await webView.takeSnapshot(configuration: configuration) else { return nil }
        let small = Self.shrunk(image)
        page.shot = small
        page.shotStored = false
        // The page may have been closed while the snapshot was on its way.
        if page.isKept, self.page(page.id) != nil { writeShot(small, of: page) }
        return image
    }

    /// Takes the picture of every page still on screen again. A card is the
    /// page at the size the window gives it now; turning the iPhone changes
    /// that size, and a picture kept from the other orientation is drawn
    /// wrong until the page is opened again. Pages with no live view keep
    /// theirs.
    func refreshShots() async {
        for page in pages where page.model.webView != nil {
            guard !Task.isCancelled else { return }
            await capture(page)
        }
    }

    private static func shrunk(_ image: UIImage) -> UIImage {
        guard image.size.width > shotWidth else { return image }
        let size = CGSize(width: shotWidth, height: image.size.height * shotWidth / image.size.width)
        return UIGraphicsImageRenderer(size: size).image { _ in
            image.draw(in: CGRect(origin: .zero, size: size))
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
            forName: PrivateTabLock.didLock,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.silenceLockedPrivatePages() }
        })
        observers.append(center.addObserver(
            forName: PrivateTabLock.didTurnOff,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.releasePrivatePages() }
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
                lastUsedAt: page.lastUsedAt, zoom: page.model.pageZoom,
                desktop: page.model.requestsDesktopSite,
                privateDataID: page.model.privateDataID, isPrivate: nil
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
        /// The page's own zoom. Absent in files from builds that kept only the
        /// global setting, so such a page starts at it as before.
        let zoom: Double?
        /// The page's own desktop choice, made with the page menu. Absent in
        /// files from builds before pages kept it, so such a page starts at the
        /// reader's setting instead.
        let desktop: Bool?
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
}
