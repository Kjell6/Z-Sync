import Foundation
import Observation
import SwiftUI
import os

/// App-shell state owner for `SpacesBrowserView`: snapshot, pager indices,
/// load lifecycle and the share/setup tips. The view keeps navigation
/// identity (`ActiveSheet`), whether that browser was opened full screen,
/// and the notification/scenePhase observers.
@MainActor
@Observable
final class BrowserModel {
    private static let log = Logger(subsystem: "de.kjell.zencompanion", category: "browser")

    var snapshot = ZenSnapshot.empty

    /// The space the pager is on. Writing it is the reader's move — a switcher
    /// tap or a swipe across a page — and arms one selection tick. Launches,
    /// reloads and sign-out go through `restoreSelection`, which never ticks.
    var selectedIndex: Int {
        get { storedSelectedIndex }
        set {
            guard newValue != storedSelectedIndex else { return }
            storedSelectedIndex = newValue
            selectionTickArmed = true
        }
    }
    private var storedSelectedIndex = 0
    /// The pager's leading pages are the bookmarks pages (one per source
    /// that is on), before the first space. `selectedIndex` keeps meaning a
    /// space index throughout, so every `spaces[selectedIndex]` site stays
    /// valid; this says which bookmarks page the pager is on, if any. It is
    /// never persisted: a launch still restores the last space.
    private(set) var bookmarkPage: Int?
    var isShowingBookmarks: Bool { bookmarkPage != nil }
    /// The bookmark sources that have a page, Custom first.
    private(set) var bookmarkSources: [BookmarksSource] = BookmarksSaving.effectiveSources()
    /// Holds the bookmark-source observers, so they are removed with the
    /// model without touching actor state from `deinit`.
    private final class SourceObservers {
        var tokens: [NSObjectProtocol] = []
        deinit { tokens.forEach(NotificationCenter.default.removeObserver) }
    }
    @ObservationIgnored private let sourceObservers = SourceObservers()
    /// A tick is owed the next time the pager comes to rest.
    private var selectionTickArmed = false
    /// The space the last tick was given for: a tap ticks at once, and the
    /// settle that follows it must not tick a second time.
    private var selectionTickedIndex: Int?
    /// The space the pager had come to rest on. A release that puts it back
    /// here is a swipe that snapped back, not a switch: it stays silent.
    private var restedIndex = 0

    // Background, top bar and switcher colors follow displayedIndex: the first
    // page flip of a swipe is adopted immediately (so the melt starts
    // mid-swipe as before), further flips within the same gesture are ignored
    // (they restarted the 0.28s crossfade mid-gesture and flashed bare paper),
    // and the final page is synced exactly once on settle.
    var displayedIndex = 0
    var pagerSettled = true
    var swipeLatched = false
    var loading = false
    var loadError: String?
    var reloading = false
    /// A reload asked for while one was running; it runs right after.
    private var reloadQueued = false
    /// Dedicated zero-spaces state (desktop sync not enabled / empty account),
    /// distinct from network errors in `loadError`.
    var zeroSpaces = false
    /// The "nothing synced yet" setup card is dismissible; the flag survives
    /// launches until the user signs out.
    var syncSetupHintDismissed: Bool
    /// Flipped once when the in-app review dialog should appear. The view
    /// consumes this via StoreKit's `requestReview` environment action.
    var reviewPromptPending = false
    /// Flipped once per process when the app starts, with what that cold start
    /// should open: a new tab, the page used last, or the spaces. The view
    /// consumes it. The tab switcher and a missing space leave it nil.
    var launchPending: LaunchDestination?

    private(set) var isDemo: Bool
    /// Whether an account is signed in. A signed-out browser never reads or
    /// writes the account's spaces: no cache, no refresh, no favicons.
    private(set) var isSignedIn: Bool
    private let repository: SpacesRepository
    private let preferences: PreferencesStoring
    private let favicons: FaviconPrefetching
    private let haptics: HapticsPlaying
    private var reviewPromptTask: Task<Void, Never>?
    /// True once this process has started (or resumed) the review wait, so
    /// later reloads do not restart it.
    private var reviewArmedThisProcess = false
    /// True after the first-look / next-open wait finished. Share-tip dismiss can
    /// then ask without skipping the wait.
    private var reviewWaitElapsed = false
    /// Whether this process has read the launch destination. Only a cold
    /// start applies it; returning from the background changes nothing, and
    /// neither does a new model for a new session: entering or leaving the
    /// sample data rebuilds the home screen, and a search opened again in the
    /// middle of that rebuild left the screen white.
    private let launchGate: LaunchDestinationGate
    private var launchConsidered: Bool {
        get { launchGate.considered }
        set { launchGate.considered = newValue }
    }
    /// The onboarding ran at this launch: the review waits for a later one.
    private let onboardingShownThisLaunch: Bool

    init(
        account: AccountSnapshot?,
        repository: SpacesRepository = AppServices.spaces,
        preferences: PreferencesStoring = AppServices.preferences,
        favicons: FaviconPrefetching = AppServices.favicons,
        haptics: HapticsPlaying = AppServices.haptics,
        onboardingShownThisLaunch: Bool? = nil,
        launchGate: LaunchDestinationGate? = nil
    ) {
        self.launchGate = launchGate ?? .process
        self.onboardingShownThisLaunch = onboardingShownThisLaunch ?? OnboardingStore.shownThisLaunch
        self.isDemo = account?.isDemo ?? false
        self.isSignedIn = account != nil
        self.repository = repository
        self.preferences = preferences
        self.favicons = favicons
        self.haptics = haptics
        self.syncSetupHintDismissed = preferences.bool(
            PreferenceKeys.didDismissSyncSetupHint,
            scope: .standard
        )
        self.essentialsColumns = Self.loadEssentialsColumns(preferences)
        // A source switched on in Settings, or the account changed: the
        // pager's bookmarks pages follow, even while the spaces view is not
        // on screen (Settings opened from the browser).
        sourceObservers.tokens = [Notification.Name.bookmarksDidChange, .zenCompanionSignedOut].map { name in
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in self?.setBookmarkSources(BookmarksSaving.effectiveSources()) }
            }
        }
    }

    /// AppGroup first, standard defaults fallback, `.automatic` default.
    private static func loadEssentialsColumns(_ preferences: PreferencesStoring) -> EssentialsColumns {
        let key = PreferenceKeys.essentialsColumns
        if preferences.hasObject(key, scope: .appGroup),
           let raw = preferences.string(key, scope: .appGroup),
           let value = EssentialsColumns(rawValue: raw) {
            return value
        }
        if let raw = preferences.string(key, scope: .standard),
           let value = EssentialsColumns(rawValue: raw) {
            return value
        }
        return .automatic
    }

    // MARK: - Derived state

    var activeSpace: ZenSpace {
        if snapshot.spaces.indices.contains(displayedIndex) {
            return snapshot.spaces[displayedIndex]
        }
        return snapshot.spaces.first ?? ZenSpace.fallback
    }

    /// Setup card while spaces synced but nothing in them: pinned/normal tabs
    /// and essentials are what this app displays, and they only sync when Zen's
    /// "Sync your sidebar across devices" switch is on.
    var showSyncSetupHint: Bool {
        !snapshot.spaces.isEmpty && !snapshot.hasSyncedTabs && !syncSetupHintDismissed
    }

    var currentTheme: ZenSpaceTheme? {
        snapshot.spaces.indices.contains(displayedIndex) ? snapshot.spaces[displayedIndex].theme : nil
    }

    /// Links from the spaces drawer go to the default browser. App Group
    /// first, standard fallback, with the old global switch read once so an
    /// earlier choice carries over.
    var openSpaceLinksExternally: Bool {
        SettingsModel.storedOpenSpaceLinks(in: preferences)
    }

    /// How many essentials sit on one grid row. Stored rather than re-read
    /// from `preferences` so the grid re-renders live while the settings
    /// sheet is still open.
    var essentialsColumns: EssentialsColumns

    /// Mirrors a column choice made in the settings sheet. Persisting stays
    /// with `SettingsModel`.
    func setEssentialsColumns(_ columns: EssentialsColumns) {
        guard columns != essentialsColumns else { return }
        essentialsColumns = columns
    }

    /// Essentials to show above `space` under the resolved desktop grouping.
    func essentials(for space: ZenSpace) -> [ZenTab] {
        snapshot.essentials(for: space)
    }

    // MARK: - Pager

    func selectSpace(_ index: Int) {
        selectedIndex = index
    }

    // MARK: - Bookmarks page

    /// The pager's scroll position: a bookmarks page is negative, a space is
    /// its index. The pager binds this instead of `selectedIndex` so the
    /// pages before the first space have a home without renumbering spaces.
    var pagerPosition: Int {
        get { bookmarkPage ?? selectedIndex }
        set { pagerMoved(to: newValue) }
    }

    /// The pager id of a source's page: the last bookmarks page is -1, the
    /// one before it -2. Spaces keep their index as their id.
    func bookmarksPageID(for source: BookmarksSource) -> Int {
        guard let offset = bookmarkSources.firstIndex(of: source) else { return -1 }
        return offset - bookmarkSources.count
    }

    /// The source a bookmarks page id shows.
    func bookmarkSource(forPage page: Int) -> BookmarksSource? {
        let offset = page + bookmarkSources.count
        return bookmarkSources.indices.contains(offset) ? bookmarkSources[offset] : nil
    }

    /// The first bookmarks page, or nil when no source is on.
    var firstBookmarksPage: Int? { bookmarkSources.isEmpty ? nil : -bookmarkSources.count }

    /// The sources were switched on or off, or the account changed. A page
    /// that is gone sends the pager back to the selected space.
    func setBookmarkSources(_ sources: [BookmarksSource]) {
        guard sources != bookmarkSources else { return }
        let shown = bookmarkPage.flatMap { bookmarkSource(forPage: $0) }
        bookmarkSources = sources
        if let shown, sources.contains(shown) {
            bookmarkPage = bookmarksPageID(for: shown)
        } else if bookmarkPage != nil {
            bookmarkPage = nil
        }
    }

    /// One tick when the reader moves between the bookmarks page and a space,
    /// at once for a programmatic jump (the drawer row, the switcher), like a
    /// switcher tap. Settling on the bookmarks page leaves `selectedIndex`
    /// alone, so the space behind it is still the one the pager returns to.
    func pagerMoved(to position: Int) {
        if position < 0 {
            guard bookmarkSource(forPage: position) != nil, bookmarkPage != position else { return }
            bookmarkPage = position
            selectionTickArmed = false
            haptics.selectionChanged()
            return
        }
        let cameFromBookmarks = isShowingBookmarks
        bookmarkPage = nil
        if position != storedSelectedIndex {
            // The usual path: the write arms the tick and the view's
            // `onChange(of: selectedIndex)` persists and follows it.
            selectedIndex = position
        } else if cameFromBookmarks {
            // Landing back on the space that was already selected changes no
            // index, so nothing else would tick or restore the dock.
            selectionTickArmed = false
            restedIndex = position
            haptics.selectionChanged()
        }
    }

    /// The drawer row and the switcher's bookmark glyph: jumps the pager to
    /// the bookmarks page. Only exists while there is a pager to jump in.
    func showBookmarks() {
        guard !snapshot.spaces.isEmpty, let first = firstBookmarksPage else { return }
        pagerMoved(to: first)
    }

    /// Moves to a space without treating it as the reader's choice: the launch
    /// restore, a reload that keeps the same space, sign-out. Nothing ticks.
    private func restoreSelection(_ index: Int) {
        selectionTickArmed = false
        storedSelectedIndex = index
        restedIndex = index
    }

    /// One light tick each time the reader lands on another space: at once for
    /// a switcher tap, and for a swipe as soon as the pager commits to the new
    /// page (as the drag passes the page or the finger lifts into it), not
    /// when the glide comes to rest. Never for a snap-back, never for a
    /// restore.
    private func tickSelectionIfOwed() {
        guard selectionTickArmed else { return }
        selectionTickArmed = false
        guard selectedIndex != selectionTickedIndex else { return }
        selectionTickedIndex = selectedIndex
        haptics.selectionChanged()
    }

    /// Tap/programmatic jumps happen while idle: follow immediately. During a
    /// gesture only the first flip of the segment is adopted; further flips
    /// are ignored until settle (see `displayedIndex` comment).
    func selectedIndexChangedFromPager() {
        if pagerSettled {
            displayedIndex = selectedIndex
            // A switcher tap is already at rest: tick now, so the tick lands
            // with the tap instead of after the pager's glide.
            tickSelectionIfOwed()
        } else if !swipeLatched {
            swipeLatched = true
            displayedIndex = selectedIndex
            // The pager has committed to this page, however long its glide
            // takes: the tick belongs here, at the start of the switch.
            tickSelectionIfOwed()
        }
        persistSelectedSpace()
    }

    func pagerSettledChanged(_ isIdle: Bool) {
        pagerSettled = isIdle
        if isIdle {
            // Gesture/glide ended: follow the final page exactly once.
            swipeLatched = false
            displayedIndex = selectedIndex
            // A release back on the space the gesture began on is a
            // snap-back, not a switch: it must not tick.
            if selectedIndex != restedIndex {
                tickSelectionIfOwed()
            }
            restedIndex = selectedIndex
        } else {
            // New gesture segment (drag start, lift into glide): arm the latch
            // so the first flip of this segment comes through.
            swipeLatched = false
        }
    }

    /// Restores the space the user last opened (also written by the share
    /// extension when pinning, so a fresh pin lands on the right space).
    static func restoredIndex(in snapshot: ZenSnapshot, preferences: PreferencesStoring) -> Int? {
        guard let id = preferences.string(PreferenceKeys.lastSpaceId, scope: .appGroup) else { return nil }
        return snapshot.spaces.firstIndex { $0.id == id }
    }

    func persistSelectedSpace() {
        guard snapshot.spaces.indices.contains(selectedIndex) else { return }
        preferences.setString(
            snapshot.spaces[selectedIndex].id,
            PreferenceKeys.lastSpaceId,
            scope: .appGroup
        )
    }

    // MARK: - Session

    /// The account changed under the screen. Signing in starts the account's
    /// load; signing out drops everything the account brought on screen. The
    /// mini-browser is not part of that: its pages and history stay, only
    /// saving into a space needs an account again. The view reloads on
    /// `isSignedIn`, so this only moves the state.
    func accountChanged(isSignedIn: Bool, isDemo: Bool) {
        self.isDemo = isDemo
        guard isSignedIn != self.isSignedIn else { return }
        self.isSignedIn = isSignedIn
        if !isSignedIn {
            resetForSignedOut()
        }
    }

    /// Sign-out already cleared the account's data: its cache, its icons and
    /// the keychain. The model only has to stop showing what the account
    /// brought; the reader's open pages and history are not the account's.
    private func resetForSignedOut() {
        snapshot = .empty
        restoreSelection(0)
        bookmarkPage = nil
        displayedIndex = 0
        loading = false
        reloading = false
        reloadQueued = false
        loadError = nil
        zeroSpaces = false
        deleteError = nil
        // A search should not pop over the home the moment the reader signs
        // out; the launch choice is for the next cold start.
        launchPending = nil
        reviewPromptTask?.cancel()
        reviewPromptTask = nil
        reviewArmedThisProcess = false
    }

    // MARK: - Loading
    func initialLoad() async {
        considerLaunchDestination()
        // Signed out there is no account to read: no cached spaces and no
        // snapshot fetch. The home screen's skeleton is local decoration.
        guard isSignedIn else { return }
        if let cached = repository.cachedSnapshot(), !cached.spaces.isEmpty {
            snapshot = cached
            if let restored = Self.restoredIndex(in: cached, preferences: preferences) {
                restoreSelection(restored)
                Self.log.info("restored last space: \(cached.spaces[restored].id, privacy: .public)")
            } else {
                restoreSelection(min(selectedIndex, max(cached.spaces.count - 1, 0)))
            }
            favicons.prefetch(from: cached)
            considerReviewPrompt()
        }
        considerLaunchDestination()
        await reload()
        // A screen rebuilt for another session meanwhile (the sample data
        // switched on or off) left this model behind: the launch is the new
        // model's to open, so this one must not spend it.
        guard !Task.isCancelled else { return }
        // A first launch waits for its spaces (see `considerLaunchDestination`);
        // this second look is the one that runs once they are in.
        considerLaunchDestination()
    }

    /// Manual pull-to-refresh. Unlike a background reload this must always hit
    /// the network: if a reload is already in flight, wait for it and fetch
    /// again instead of silently doing nothing.
    ///
    /// The fetch runs in its own task. SwiftUI cancels the task of
    /// `.refreshable` when the list under it is rebuilt, and a fetch inside
    /// it would end as "cancelled" and show as a failed refresh, with a retry
    /// that the same cancelled task cannot run either.
    func manualRefresh() async {
        await Task { [weak self] in
            guard let self else { return }
            var waited: Duration = .zero
            while reloading, waited < .seconds(15) {
                try? await Task.sleep(for: .milliseconds(100))
                waited += .milliseconds(100)
            }
            await reload()
        }.value
    }

    func reload(retryAttempted: Bool = false) async {
        guard isSignedIn else { return }
        guard !reloading else {
            // A write's stale signal landed mid-fetch: that fetch may predate
            // the write, so fetch again once it finishes instead of dropping it.
            reloadQueued = true
            return
        }
        await reloadOnce(retryAttempted: retryAttempted)
        await drainQueuedReloads()
    }

    /// Runs any reload queued while a fetch was in flight. `reloadOnce` and
    /// `reloadQuietly` both hold `reloading` during their fetch, so the queue
    /// must be drained after either — otherwise a stale signal that lands
    /// during a quiet foreground refresh stays pending until an arbitrary
    /// later reload happens to run it.
    private func drainQueuedReloads() async {
        while reloadQueued {
            reloadQueued = false
            await reloadOnce(retryAttempted: false)
        }
    }

    private func reloadOnce(retryAttempted: Bool) async {
        reloading = true
        loading = true
        do {
            let fresh = try await repository.refresh()
            loadError = nil
            guard !fresh.spaces.isEmpty else {
                // Sync worked but the account has no spaces: Zen Sync is
                // likely not enabled on the desktop yet. Dedicated help view.
                loadError = nil
                zeroSpaces = true
                bookmarkPage = nil
                snapshot = fresh
                reloading = false
                loading = false
                return
            }
            zeroSpaces = false
            // Keep the space the user is on. Fall back to the persisted id
            // (e.g. no cached snapshot yet) before clamping numerically.
            let currentId = snapshot.spaces.indices.contains(selectedIndex)
                ? snapshot.spaces[selectedIndex].id
                : preferences.string(PreferenceKeys.lastSpaceId, scope: .appGroup)
            snapshot = fresh
            favicons.prefetch(from: fresh)
            if let currentId,
               let index = fresh.spaces.firstIndex(where: { $0.id == currentId }) {
                restoreSelection(index)
            } else {
                restoreSelection(min(selectedIndex, fresh.spaces.count - 1))
            }
            persistSelectedSpace()
            considerReviewPrompt()
        } catch {
            Self.log.error("reload failed: \(String(describing: error), privacy: .public)")
            if Self.isCancellation(error) {
                loadError = String(localized: "error.interrupted")
                if !retryAttempted {
                    // Hold `reloading` through the pause (like Android): a reload
                    // that arrives meanwhile queues and runs after the retry,
                    // instead of fetching alongside it and racing the flag.
                    loading = false
                    try? await Task.sleep(for: .milliseconds(700))
                    await reloadOnce(retryAttempted: true)
                    return
                }
            } else {
                loadError = error.zenUserMessage
            }
        }
        reloading = false
        loading = false
    }

    /// Silent foreground refresh: swap in fresh data without a spinner. A
    /// failure surfaces in the dock's status line like every other refresh
    /// failure (the cached view stays on screen) and clears again on the next
    /// success, matching Android's auto refresh.
    func reloadQuietly() async {
        guard isSignedIn else { return }
        guard !reloading else { return }
        reloading = true
        defer { reloading = false }
        do {
            let fresh = try await repository.refresh()
            loadError = nil
            guard !fresh.spaces.isEmpty else { return }
            let currentId = snapshot.spaces.indices.contains(selectedIndex)
                ? snapshot.spaces[selectedIndex].id
                : preferences.string(PreferenceKeys.lastSpaceId, scope: .appGroup)
            snapshot = fresh
            favicons.prefetch(from: fresh)
            if let currentId,
               let index = fresh.spaces.firstIndex(where: { $0.id == currentId }) {
                restoreSelection(index)
            } else {
                restoreSelection(min(selectedIndex, fresh.spaces.count - 1))
            }
            persistSelectedSpace()
            considerReviewPrompt()
        } catch {
            // No banner and no spinner (that is the quiet part), but not
            // invisible: the dock line offers the retry.
            if Self.isCancellation(error) {
                loadError = String(localized: "error.interrupted")
            } else {
                loadError = error.zenUserMessage
            }
            Self.log.error("quiet reload failed: \(String(describing: error), privacy: .public)")
        }
        await drainQueuedReloads()
    }

    /// Returning to the foreground (e.g. after sharing via the share
    /// extension) refreshes what's on screen against the server.
    func sceneBecameActive() async {
        considerLaunchDestination()
        guard isSignedIn else { return }
        if snapshot.spaces.isEmpty {
            await reload()
        } else {
            await reloadQuietly()
        }
    }

    // MARK: - Launch destination

    /// Applies the cold start's destination once per process: a new tab, the
    /// spaces, or the page used last (which needs no spaces). Waits while
    /// signed in and the spaces are not in yet (scenePhase can fire before the
    /// cache loads). Signed out there are no spaces, so that choice falls back
    /// to the overview and stays open for a session that arrives later in
    /// this launch (a keychain read that failed for a moment, a quick sign-in).
    func considerLaunchDestination(waitsForSpaces: Bool = true) {
        guard !launchConsidered else { return }
        let destination = LaunchDestination.stored(in: preferences)
        guard destination != .tabs else {
            launchConsidered = true
            return
        }
        if waitsForSpaces, isSignedIn, snapshot.spaces.isEmpty, destination != .lastTab { return }
        if destination == .spaces, !isSignedIn { return }
        launchConsidered = true
        switch destination {
        case .search:
            launchPending = .search
        case .lastTab:
            launchPending = .lastTab
        case .spaces:
            if isSignedIn { launchPending = .spaces }
        case .tabs:
            break
        }
    }

    func consumeLaunchDestination() {
        launchPending = nil
    }

    /// The first onboarding is done: the launch it held back follows what was
    /// just chosen there, not what was saved when the app started.
    func reconsiderLaunchDestination() {
        launchPending = nil
        launchConsidered = false
        // Chosen just now: a new search does not wait for the spaces, which
        // an account may never have.
        considerLaunchDestination(waitsForSpaces: false)
    }

    /// This launch opened something else, such as a link.
    func skipLaunchDestination() {
        launchPending = nil
        launchConsidered = true
    }

    // MARK: - In-app review

    /// Native StoreKit stars dialog. Apple decides whether it actually
    /// appears (about three times a year; never on TestFlight). Custom
    /// "rate us" alerts are App Store guideline 5.6.1.
    enum ReviewPrompt {
        /// Time to look at synced spaces before the first ask.
        static let firstLookDelay: Duration = .seconds(12)
        /// Next launch after bouncing before the first-look wait — spaces should already be on screen.
        static let nextOpenDelay: Duration = .seconds(1.5)
    }

    /// Start the wait the first time tabs are on screen, at the earliest on
    /// the launch after the onboarding. If the app was
    /// closed before that, the next launch asks after a short settle.
    func considerReviewPrompt() {
        guard !isDemo else { return }
        // Not on the launch that showed the onboarding: a later launch arms it.
        guard !onboardingShownThisLaunch else { return }
        guard !preferences.bool(PreferenceKeys.didRequestReview, scope: .standard) else { return }
        guard snapshot.hasSyncedTabs else { return }
        let alreadyArmed = preferences.bool(PreferenceKeys.didArmReviewPrompt, scope: .standard)
        if !alreadyArmed {
            preferences.setBool(true, PreferenceKeys.didArmReviewPrompt, scope: .standard)
            reviewArmedThisProcess = true
            scheduleReviewPrompt(after: ReviewPrompt.firstLookDelay)
            return
        }
        guard !reviewArmedThisProcess else { return }
        reviewArmedThisProcess = true
        scheduleReviewPrompt(after: ReviewPrompt.nextOpenDelay)
    }

    func scheduleReviewPrompt(after delay: Duration) {
        guard !preferences.bool(PreferenceKeys.didRequestReview, scope: .standard) else { return }
        reviewPromptTask?.cancel()
        reviewPromptTask = Task { @MainActor in
            try? await Task.sleep(for: delay)
            guard !Task.isCancelled else { return }
            requestReviewIfEligible()
        }
    }

    /// Ask once, after the aha: real synced tabs are on screen and no setup
    /// card covers the spaces.
    func requestReviewIfEligible() {
        guard !isDemo else { return }
        // Not over the What's New sheet, nor right after it.
        guard !WhatsNewStore.shownThisLaunch else { return }
        guard !preferences.bool(PreferenceKeys.didRequestReview, scope: .standard) else { return }
        guard snapshot.hasSyncedTabs else { return }
        guard !showSyncSetupHint else { return }
        guard !loading else { return }
        preferences.setBool(true, PreferenceKeys.didRequestReview, scope: .standard)
        reviewPromptPending = true
    }

    func consumeReviewPrompt() {
        reviewPromptPending = false
    }

    func dismissSyncSetupHint() {
        withAnimation(.easeOut(duration: 0.2)) { syncSetupHintDismissed = true }
        preferences.setBool(true, PreferenceKeys.didDismissSyncSetupHint, scope: .standard)
    }

    // MARK: - Tab deletion

    func deleteTab(id: String) async {
        guard isSignedIn else { return }
        do {
            try await repository.deleteTab(id: id)
        } catch {
            Self.log.error("delete failed: \(String(describing: error), privacy: .public)")
            showDeleteError(error.zenUserMessage)
        }
    }

    /// Shown in the status line for a few seconds after a failed delete.
    private(set) var deleteError: String?
    private var deleteErrorTask: Task<Void, Never>?

    private func showDeleteError(_ message: String) {
        deleteError = "\(String(localized: "home.delete_failed")) \(message)"
        deleteErrorTask?.cancel()
        deleteErrorTask = Task {
            try? await Task.sleep(for: .seconds(5))
            guard !Task.isCancelled else { return }
            deleteError = nil
        }
    }

    func renameTab(id: String, label: String) async {
        guard isSignedIn else { return }
        // Optimistic: apply the custom name to the on-screen snapshot right
        // away, then confirm the write against the server. Without this the
        // name only appeared after the conditional write *and* the follow-up
        // full reload, which read as "the rename did not take". A failed write
        // self-corrects on the next reload.
        let normalized = SpacesSyncService.normalizedStaticLabel(label)
        snapshot = SpacesSyncEdits.renaming(id: id, staticLabel: normalized, in: snapshot)
        try? await repository.renameTab(id: id, label: label)
    }

    func moveTab(id: String, toFolder folderId: String?, in spaceId: String) async {
        guard isSignedIn else { return }
        // Optimistic: the tab changes place before the conditional write and
        // the follow-up reload. A failed write self-corrects on the next reload.
        snapshot = SpacesSyncEdits.moving(id: id, folderId: folderId, in: spaceId, snapshot: snapshot)
        do {
            try await repository.moveTab(id: id, toFolder: folderId, in: spaceId)
        } catch {
            // Put the tab back where the server has it instead of showing a
            // move that never happened.
            await reload()
        }
    }

    func pinTab(id: String, in spaceId: String) async {
        guard isSignedIn else { return }
        // Optimistic: the row leaves the normal section and reappears at the
        // space root of the pinned section before the conditional write. A
        // failed write self-corrects on the next reload.
        snapshot = SpacesSyncEdits.pinning(id: id, in: spaceId, snapshot: snapshot)
        do {
            try await repository.pinTab(id: id, in: spaceId)
        } catch {
            // Put the tab back in the normal section instead of showing a pin
            // that never happened.
            await reload()
        }
    }

    private static func isCancellation(_ error: Error) -> Bool {
        if error is CancellationError { return true }
        if let urlError = error as? URLError, urlError.code == .cancelled { return true }
        let ns = error as NSError
        return ns.domain == NSURLErrorDomain && ns.code == NSURLErrorCancelled
    }
}

/// Whether the cold start's destination has been read. One per process: the
/// home screen builds a new `BrowserModel` for every session, and only the
/// first one may open what the launch was set to.
@MainActor
final class LaunchDestinationGate {
    static let process = LaunchDestinationGate()
    var considered = false

    /// Default arguments are built outside the main actor.
    nonisolated init() {}
}
