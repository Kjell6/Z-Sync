import SwiftUI
import WebKit

/// In-app mini-browser. The page stays full-bleed behind the floating glass
/// bar, but its layout viewport ends above the bar while the bar is up, so
/// page content is never trapped under the glass.
/// The open menu and the address composer draw over the page, so the page
/// itself does not move. The address composer keeps running down to the
/// screen bottom, behind the keys (`MiniBrowserChrome`). A field on the page
/// does not lift that bar: the keys cover it, and a checkmark above them
/// closes the keyboard.
struct MiniBrowserView: View {
    /// The open pages. The view shows the active one and owns none of them.
    let pages: OpenPagesStore
    let space: ZenSpace
    let allSpaces: [ZenSpace]
    /// Whether a save here may write a normal tab. Comes from the synced
    /// browser's capability, like the share sheet.
    var allowsNormalTabs = false
    /// Whether saving into a space is offered at all. Signed out the pin
    /// control is hidden and no save can be started.
    var canSave = true
    /// The essentials row of the search layer, resolved from its source.
    var essentials: [SearchEssential] = []
    /// Opens Settings from the overview's top corner. Nil keeps the button
    /// out; the spaces drawer hands it in.
    var onOpenSettings: (() -> Void)?
    var onDismiss: () -> Void

    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.spacesDrawer) private var spacesDrawer
    @Environment(\.scenePhase) private var scenePhase
    /// Private tabs behind Face ID, when that is on in Settings.
    @State private var privateLock = PrivateTabLock.shared
    /// The locked page and lock that last asked for Face ID by itself.
    @State private var autoUnlockAsked: String?
    /// The controls mode: `.minimal` keeps only the dock, with the navigation
    /// row moved into the page menu. Live: toggling it in Settings applies to
    /// the browser that is on screen. Nothing stored yet, the migrated older
    /// switch decides (see `BrowserControlsMode.stored`).
    @AppStorage(PreferenceKeys.browserControlsMode) private var controlsMode = ""

    private var minimalMode: Bool {
        (BrowserControlsMode(rawValue: controlsMode)
            ?? BrowserControlsMode.stored(in: AppServices.preferences)) == .minimal
    }
    /// Stands in for the frame between the last page going and the cover closing.
    @State private var placeholder = MiniBrowserModel(initialURL: nil)
    /// The native address field owns the real first responder; this mirrors it
    /// so the chrome can react (composer, keyboard, selection).
    @State private var isAddressFocused = false
    /// Composer is up. Separate from focus so the text field is created
    /// before it becomes first responder, and removed only after it resigns.
    @State private var editingAddress = false
    /// First-frame search chrome when opened from the search pill, so the
    /// sheet never animates unfocused → focused (X button, toolbar, alignment).
    @State private var startsInSearch: Bool
    /// Why the address edit is ending, while it is: a field that resigned for
    /// a submitted address leaves the page alone, a field that went by itself
    /// (a tap off it, the keyboard swiped down) cancels the edit.
    @State private var addressEnding: AddressEnding?
    /// Chrome springs stay off while the sheet presents, so the address bar
    /// rides the sheet instead of running a second animation.
    @State private var animateAddressChrome = false
    /// Distance from the screen bottom to the top of the keyboard.
    @State private var keyboardOverlap: CGFloat = 0
    /// Home-indicator inset. The plate fills it; the buttons sit above it.
    @State private var safeBottom: CGFloat = Self.windowSafeBottom()
    /// The key window's width. Sideways on an iPhone the browser's pane is a
    /// strip narrower than it (the sensor housing's insets), and the address
    /// sheet spans the window, not the strip.
    @State private var windowWidth: CGFloat = 0
    /// The overview is up, over the page and the chrome.
    @State private var showOverview: Bool
    @State private var confirmCloseAll = false
    /// The dock shows the overview's controls.
    @State private var overviewControls: Bool
    /// How far the deck has come in: 0 is only the page, 1 is the whole deck.
    @State private var overviewReveal: CGFloat
    /// The live page on its way between full screen and its card.
    @State private var pagePose = PageCardPose.identity
    /// The page is above the deck, moving with the finger or landing on its card.
    @State private var pageFloats = false
    /// How far a private page's cover has come over it in the move: faded in
    /// as the page lifts off, out again if it goes back.
    @State private var privateCoverFade: Double = 0
    /// A private card opened from the deck: its cover stays over the page
    /// once the card has gone, and fades away into it.
    @State private var privateCoverHolds = false
    @State private var chromeFade: CGFloat = 1
    /// The pull has let go for the overview; the bar takes no new one.
    @State private var committingPull = false
    @State private var pullPassedPoint = false
    /// Every move of the overview takes a new number. A move that finishes
    /// after another has started finds its number gone and leaves things alone.
    @State private var transitionEpoch = 0
    /// The deck's cards above the page's own; see `OpenPagesOverview`.
    @State private var aheadReveal: CGFloat = 1
    /// A new page from the deck: its address field waits until it has flown in.
    @State private var holdsNewPageSearch = false
    /// A new deck each time the page leaves for it, with the order fresh.
    @State private var deckGeneration = 0
    /// The card growing back into its page, and how far it has got.
    @State private var expandingCardID: String?
    @State private var cardExpansion: CGFloat = 0
    /// Where the grid's cards sit, for the page to fly into and out of.
    @State private var gridFrames = GridCardFrames()
    /// The browser's own history is up. It belongs to the browser, not to a
    /// page: the overview has no page behind it when it is opened from home.
    @State private var historyShown = false
    /// The browser's downloads are up, in the same way the history is: they
    /// belong to the browser, not to a page.
    @State private var downloadsShown = false
    /// The browser's downloads: it belongs to the browser, not to a page, so
    /// the capsule shows on whichever page is in front.
    @State private var downloads = BrowserDownloads.shared
    /// The card the live page stands in for; it shows once the page lands.
    @State private var hiddenCardID: String?
    /// The overview is on its way out for a new page and shows no changes.
    @State private var overviewHoldsCards = false
    @State private var pageFrame: CGRect = .zero
    /// The neighbours sit beside the page while the address bar is swiped.
    @State private var peeking = false
    /// The swipe heads past the last page, towards a new one. Stays set until
    /// the page has settled, so the way back animates too.
    @State private var revealingNewPage = false
    /// Set once the browser is closing, so a second tap cannot close it twice.
    @State private var leaving = false
    /// How far the address bar swipe has moved the page.
    @State private var pageSwipe: CGFloat = 0
    @State private var paneWidth: CGFloat = 0
    /// The page the device sheet was opened for, with the title it had then.
    @State private var sendTabTarget: SendTabTarget?
    /// Tabs other devices sent here, and the line that announces them.
    @State private var inbox = SendTabInbox.shared

    /// Why the address edit is ending, while it is. See `addressEnding`.
    private enum AddressEnding {
        /// An address was submitted or picked: the page keeps it.
        case submitted
        /// The edit was dismissed, by its button or by the keyboard leaving:
        /// a page that never loaded an address goes with it.
        case cancelled
    }

    init(
        pages: OpenPagesStore,
        space: ZenSpace,
        allSpaces: [ZenSpace],
        allowsNormalTabs: Bool = false,
        canSave: Bool = true,
        essentials: [SearchEssential] = [],
        onOpenSettings: (() -> Void)? = nil,
        startsInOverview: Bool = false,
        onDismiss: @escaping () -> Void
    ) {
        self.pages = pages
        self.space = space
        self.allSpaces = allSpaces
        self.allowsNormalTabs = allowsNormalTabs
        self.canSave = canSave
        self.essentials = essentials
        self.onOpenSettings = onOpenSettings
        self.onDismiss = onDismiss
        let locked = PrivateTabLock.shared.isLocked(page: pages.active?.model.privateLockID)
        _startsInSearch = State(initialValue: !locked && (pages.active?.model.opensWithSearch ?? false))
        _showOverview = State(initialValue: startsInOverview)
        // From home it comes up with the cover, like the browser does.
        _overviewControls = State(initialValue: startsInOverview)
        _overviewReveal = State(initialValue: startsInOverview ? 1 : 0)
    }

    /// The page on screen.
    private var model: MiniBrowserModel { pages.active?.model ?? placeholder }

    /// The page on screen is private and waits for Face ID: it shows its
    /// card's cover, grown to the page, and the controls to unlock it.
    private var privateLocked: Bool {
        pages.active != nil && privateLock.isLocked(page: model.privateLockID)
    }

    /// The locked page is in front, with only the dock over it.
    private var showsLockControls: Bool {
        privateLocked && !overviewControls && !showOverview
    }

    /// Once per lock and page, a locked page in front asks by itself.
    private var autoUnlockKey: String? {
        guard showsLockControls, !pageFloats, scenePhase == .active,
              !privateLock.unlocksManually, let id = model.privateLockID else { return nil }
        return "\(id)-\(privateLock.lockCount)"
    }

    /// A loaded page steps back behind the address sheet while it is edited.
    /// A new page has nothing to step back. "Loaded" is not `pageURL != nil`:
    /// a typed `data:` string, an `about:` page or a failed load has a document
    /// on screen and no address the model kept, and it was the one page that
    /// stayed full screen under the sheet — a black wall on a dark page.
    private var pageRecedes: Bool {
        addressEditing && !model.opensWithSearch && !showOverview && !pageFloats && !revealingNewPage
    }

    /// The receded page keeps a 12pt margin on each side.
    private var recededScale: CGFloat {
        guard paneWidth > 0 else { return 1 }
        return (paneWidth - 24) / paneWidth
    }

    /// The receded card's corner on screen.
    private static let recededCorner: CGFloat = 40

    /// Behind the receded page: the tab switcher's fog.
    private var recededBackdrop: some View { NebelwaldBackground(drifts: pageRecedes) }

    /// Keyboard focus, the tap that opens the composer, or the search-open first paint.
    private var addressEditing: Bool { editingAddress || isAddressFocused || startsInSearch }

    /// Minimal mode takes the upper row away once a page is there, leaving
    /// the dock alone. Editing the address brings the row back exactly as it
    /// is normally: the field, the suggestions, and no dock. With no page
    /// nothing changes.
    private var hidesTopBar: Bool {
        guard pages.active != nil else { return false }
        return privateLocked || (minimalMode && !addressEditing)
    }

    /// The page in front just locked: nothing of it may stay above its
    /// cover. The menu folds, an address edit ends (keeping the page), a
    /// link's preview goes and the page's questions are dropped.
    private func pageDidLock() {
        model.collapseMenu()
        model.dropDialogs()
        model.endFindOnPage()
        // The dock stays over the cover, however far the page was scrolled.
        model.setScrollHidesBar(false)
        pages.endLinkPeek()
        if addressEditing {
            addressEnding = .submitted
            isAddressFocused = false
            finishAddressEditing()
        }
    }

    /// Face ID for the page in front. Opened, it wakes if its sound had put
    /// it to sleep, and its media may play again.
    @discardableResult
    private func unlockFrontPage() async -> Bool {
        guard let page = pages.active, scenePhase == .active else { return false }
        guard await privateLock.unlock(page.model.privateLockID) else { return false }
        // Another page came to the front while Face ID was up: the one it
        // was asked for does not stay open behind it.
        guard pages.activeID == page.id, !showOverview else {
            privateLock.lock()
            return false
        }
        pages.privatePageUnlocked(page)
        return true
    }

    /// Behind everything: the app's ground, the page stepping back, and
    /// the dark of a private page's cover reaching under the status bar.
    private var browserBackdrop: some View {
        ZStack {
            baseBackdrop
            // Shows around the page while it steps back.
            recededBackdrop
                .opacity(pageRecedes ? 1 : 0)
            // The status bar goes dark with the private page's cover.
            if model.isPrivate, pageFloats || privateCoverHolds {
                Palette.background(.dark).opacity(privateCoverFade)
            }
            if privateLocked, !pageFloats, !showOverview {
                Palette.background(.dark)
            }
        }
        .ignoresSafeArea()
    }

    /// Back in the app with no finger on the screen, a page still caught
    /// between itself and its card goes back to being the page, so it can
    /// never stay floating over the tab switcher.
    private func returnStrandedPage() {
        guard pageFloats, !committingPull, expandingCardID == nil else { return }
        returnPage()
    }

    private func browserAppeared() {
        safeBottom = Self.windowSafeBottom()
        // Opened straight into the tab switcher: what ran out of time
        // goes before the list shows it.
        if showOverview { pages.closeExpired() }
        // Tabs that arrived before this page was on screen join the
        // open pages now, rather than waiting for a later arrival.
        inbox.consume(into: pages)
        // Opened from home for the overview, no page has asked for this.
        if pages.active != nil, model.opensWithSearch, !privateLocked {
            isAddressFocused = true
        }
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(450))
            animateAddressChrome = true
        }
    }

    /// The lock's reactions to this browser, kept out of `body`: the
    /// compiler cannot check it in time with them in it.
    private var lockEvents: PrivateLockEvents {
        PrivateLockEvents(
            autoUnlockKey: autoUnlockKey,
            overviewSettled: showOverview && !pageFloats,
            showOverview: showOverview,
            onAutoUnlock: { key in
                guard key != autoUnlockAsked else { return }
                autoUnlockAsked = key
                await unlockFrontPage()
            },
            activePageID: pages.activeID,
            lockedAtRest: privateLocked && !pageFloats,
            dialogCount: model.dialogs.count,
            onLocked: pageDidLock,
            frontPageLockID: { pages.active?.model.privateLockID },
            scenePhase: scenePhase,
            onBecameActive: returnStrandedPage
        )
    }

    /// The page menu belongs to the page: a locked one opens it only once
    /// Face ID has opened the page.
    private func toggleMenu() {
        guard privateLocked, !model.menuExpanded else {
            model.toggleMenu()
            return
        }
        Task {
            let page = pages.active
            guard await unlockFrontPage(), pages.active === page else { return }
            model.toggleMenu()
        }
    }

    /// The bar rides above the keyboard while the address is edited, so the
    /// text being typed stays visible. Otherwise it sits on the screen bottom.
    /// The dock leaves before the keyboard has moved, so the bar holds its
    /// place until the keyboard reaches it: it goes up in one move, never
    /// down first.
    private var chromeBottomInset: CGFloat {
        if barMinimized { return MiniBrowserChromeMetrics.minimizedBottomPadding(safeBottom: safeBottom) }
        guard addressEditing else { return chromeBottomPadding }
        let aboveDock = chromeBottomPadding + MiniBrowserChromeMetrics.dockHeight
            + MiniBrowserChromeMetrics.rowSpacing
        return max(aboveDock, keyboardOverlap + 10)
    }

    /// Air between the controls and the physical bottom. The home indicator
    /// occupies the bottom of the safe area; the controls sit just above it.
    private var chromeBottomPadding: CGFloat {
        max(8, safeBottom - 14)
    }

    /// The bar tucks away while the page scrolls down and returns on the way
    /// up. Anything layered over the page keeps it in place: editing the
    /// address, the menu, a toast or pin banner, an error panel, the reader, a
    /// site dialog, and the keyboard. Android's `barVisible` keeps the bar for
    /// the same overlays (it has no in-page keyboard case: the chrome waits
    /// behind the keys there).
    private var barCollapsed: Bool {
        // A long-pressed link's card takes the screen: the bar folds away
        // with the card's growth, as if the page had scrolled, and comes
        // back in the same move when the card goes.
        guard model.scrollHidesBar || (linkPeekShowing && !pages.peekOpening),
              !showOverview,
              !addressEditing,
              !model.menuExpanded,
              model.pinNotice == nil,
              downloads.tasks.isEmpty,
              !model.showPinBanner,
              model.pageError == nil,
              model.readerArticle == nil,
              model.dialogs.isEmpty,
              keyboardOverlap == 0 else { return false }
        return true
    }

    /// A long-pressed link's preview is up over this browser.
    private var linkPeekShowing: Bool {
        guard pages.peek != nil, case .link = pages.peekOrigin else { return false }
        return true
    }

    /// Scrolled away with both rows on screen: the dock leaves, but the
    /// address bar does not. It shrinks into a small pill with the domain at
    /// the screen bottom, the way Safari's bar does, and a tap brings both
    /// rows back. Minimal mode keeps its dock-only bar leaving outright.
    private var barMinimized: Bool {
        barCollapsed && !minimalMode && pages.active != nil && !model.findBarShown
    }

    /// Out of sight: scrolled away, or the find bar stands in for it, which
    /// would otherwise stack on top of the browser's own bar. A minimized bar
    /// stays on screen.
    private var chromeHidden: Bool {
        (barCollapsed && !barMinimized) || (model.findBarShown && !showOverview)
    }

    private var privateChrome: Bool { model.isPrivate && !overviewControls }

    /// Whether the page menu offers "Send to Device": the same signed-in flag
    /// that unlocks saving, a web page, never a private one.
    private var canSendToDevice: Bool {
        SendToDeviceMenu.isVisible(signedIn: canSave, isPrivate: model.isPrivate, url: model.effectiveURL)
    }

    /// Opens the device list for the page that is on screen now.
    private func presentSendToDevice() {
        guard let url = model.effectiveURL else { return }
        let title = model.pageTitle
        withAnimation(barMotion) { model.collapseMenu() }
        sendTabTarget = SendTabTarget(url: url, title: title)
    }

    /// The pill was tapped: the bar opens out of it with the scroll's own
    /// spring (no overshoot, so the domain never swings sideways), but the
    /// controls and the dock wait for the glass instead of rising with it.
    @State private var expandingFromTap = false
    /// A link's preview was up a moment ago: the bar it folded comes back the
    /// way a tapped pill opens, the bar growing first and the dock fading in
    /// under it.
    @State private var expandingAfterPeek = false
    /// The bar coming back over a link preview that is being opened: it
    /// fades in above the growing card instead of rising after it.
    @State private var peekOpeningFade: Double = 1

    private func expandFromPill() {
        expandingFromTap = true
        model.expandBarFromTap()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { expandingFromTap = false }
    }

    private var barMotion: Animation {
        reduceMotion ? .easeOut(duration: 0.15) : .spring(response: 0.35, dampingFraction: 0.86)
    }

    /// How far a toast or pill sits above the screen bottom: the two-row
    /// chrome's old fixed lift normally, and the dock it now sits on in
    /// minimal mode.
    private var noticeLift: CGFloat {
        MiniBrowserChromeMetrics.toastLift(
            minimal: hidesTopBar, bottomPadding: chromeBottomPadding
        )
    }

    /// A page without a theme color takes the app's normal background, so the
    /// browser starts on the same surface as the Settings sheet. The web view
    /// paints its own page over it.
    private var defaultBackground: Color {
        Palette.background(scheme)
    }

    /// The page's own color, or the error panel's while it covers the page:
    /// the failed load leaves the previous page's color behind.
    private var sheetBackground: Color { pageColor(of: model) }

    /// Nothing has loaded in the page on screen yet: a new tab. It wears the
    /// tab switcher's fog instead of a blank white sheet. A private page keeps
    /// its own dark look.
    private var showsEmptyPage: Bool {
        pages.active != nil && model.opensWithSearch && !model.isPrivate
    }

    /// The screen behind the page and the status bar's strip: the deck's fog
    /// while a new tab has nothing in it yet.
    @ViewBuilder
    private var baseBackdrop: some View {
        Group {
            if showsEmptyPage {
                NebelwaldBackground()
            } else {
                sheetBackground
            }
        }
        // Here rather than on the body: the body's modifier chain is at the
        // compiler's limit. The backdrop is always on screen.
        .onReceive(NotificationCenter.default.publisher(for: .taraShowTabSwitcher)) { _ in
            showOverviewFromWidget()
        }
    }

    /// A widget's Tabs button: the same way in as the dock's. A search still
    /// open ends first, which the dock never has to do: its buttons are under
    /// the keyboard then. A new tab without an address goes, as on cancel.
    private func showOverviewFromWidget() {
        guard !showOverview else { return }
        if addressEditing {
            addressEnding = .cancelled
            // No resign by hand: the field would still be told to hold the
            // focus, and take the keyboard back over the overview.
            isAddressFocused = false
            finishAddressEditing()
            if let page = pages.active, pages.emptyAddressEnding(of: page.id) != nil {
                fadeOverviewIn()
                pages.endEmptyAddress(page.id)
                // An empty tab behind it would open its own search over the
                // overview: it goes the same way.
                while let next = pages.active, pages.emptyAddressEnding(of: next.id) != nil {
                    pages.endEmptyAddress(next.id)
                }
                return
            }
        }
        openOverview()
    }

    /// Behind the page's clear web view. A new tab lets the fog below show
    /// through; a loaded page paints its own colour up to its edges.
    @ViewBuilder
    private var pageBackdrop: some View {
        if revealingNewPage || pageFloats || showsEmptyPage {
            Color.clear
        } else {
            sheetBackground
        }
    }

    private func pageColor(of page: MiniBrowserModel) -> Color {
        if page.pageError != nil { return Palette.background(pageScheme(page)) }
        return page.themeColor ?? Palette.background(pageScheme(page))
    }

    /// A private page is dark, whatever the system says.
    private func pageScheme(_ page: MiniBrowserModel) -> ColorScheme {
        page.isPrivate ? .dark : scheme
    }

    /// The bar's surface: the page's own color, nudged a touch darker or
    /// lighter so the plate is visible against it while still reading as the
    /// site's color. Without a theme color, the system background is nudged.
    private var barBackground: Color {
        (model.themeColor ?? Palette.background(pageScheme(model))).nudgedForBar() ?? sheetBackground
    }

    /// The bar is nearly the page's color, so the page decides whether the
    /// controls must be light or dark — not the system theme.
    private var barScheme: ColorScheme {
        barBackground.isDarkBackground ? .dark : .light
    }

    /// The floating bar and dock, over the page, the overview and the
    /// picture flying between them.
    private var chrome: some View {
        // Hung from an empty layer: with the keyboard up and a full list of
        // suggestions the column is taller than the screen, and laid out as a
        // sibling it would stretch the whole browser, page and bar with it.
        Color.clear.overlay(alignment: .bottom) {
            MiniBrowserChrome(
                model: model,
                pages: pages,
                space: space,
                allSpaces: allSpaces,
                canSave: canSave,
                onClose: { leaveBrowser() },
                addressEditing: addressEditing,
                onPickSuggestion: pickSuggestion,
                onPickAddress: pickAddress,
                onPickVisit: pickVisit,
                onOpenPages: openOverview,
                overviewShown: overviewControls,
                canSendToDevice: canSendToDevice,
                onSendToDevice: presentSendToDevice,
                onNewPage: { overviewControls ? openNewPage() : openNewPageFromBar() },
                onOpenHistory: openHistory,
                onOpenDownloads: openDownloads,
                onCloseAll: { confirmCloseAll = true },
                onToggleMenu: toggleMenu,
                hidesTopBar: hidesTopBar,
                minimized: barMinimized,
                expandsFromTap: expandingFromTap || expandingAfterPeek,
                onBeginAddressEdit: beginAddressEditing,
                onFocusAddress: {
                    if addressEditing, !isAddressFocused { isAddressFocused = true }
                },
                onReturnToOpener: returnToOpener,
                onSwipeStart: beginSwipe,
                onSwipeMove: { pageSwipe = $0 },
                onSwipeEnd: finishSwipe,
                onDockPullStart: { beginPagePull() },
                onDockPullChange: updatePagePull,
                onDockPullEnd: { endPagePull($0) },
                onSheetPullStart: { beginPagePull(keepsMenu: true) },
                onSheetPullChange: updatePagePull,
                onSheetPullEnd: { endPagePull($0, closesMenu: true) },
                navBar: {
                    MiniBrowserTopBar(
                        model: model,
                        page: pages.active,
                        pages: pages,
                        addressEditing: addressEditing,
                        menuOpen: model.menuExpanded,
                        revealsNewPage: revealingNewPage,
                        minimized: barMinimized,
                        onExpand: expandFromPill,
                        expandsFromTap: expandingFromTap || expandingAfterPeek,
                        onToggleMenu: toggleMenu,
                        isAddressFocused: $isAddressFocused,
                        swipeOffset: $pageSwipe,
                        pageSpan: paneWidth + PageHostView.pageGap,
                        onBeginAddressEdit: beginAddressEditing,
                        onCancel: cancelAddressEditing,
                        onSubmit: submitAddress,
                        onReturnToOpener: returnToOpener,
                        onSwipeStart: beginSwipe,
                        onSwipeEnd: finishSwipe,
                        onPullStart: { beginPagePull() },
                        onPullChange: updatePagePull,
                        onPullEnd: { endPagePull($0) }
                    )
                },
                screenWidth: windowWidth > 0 ? windowWidth : paneWidth,
                essentials: essentials
            )
            // On a wide display (iPad, the open iPhone Duo) the bar and the
            // overview's buttons keep a width the thumbs can span, centred,
            // instead of running from edge to edge.
            .frame(maxWidth: MiniBrowserChromeMetrics.maxWidth)
            .padding(.horizontal, 16)
            .padding(.bottom, chromeBottomInset + (overviewControls ? MiniBrowserChromeMetrics.overviewDockLift : 0))
            .animation(.spring(response: 0.24, dampingFraction: 0.82), value: overviewControls)
            .frame(maxWidth: .infinity)
            // Air above a menu or list that fills the height: on an iPhone held
            // sideways there is no status bar to keep it off the top edge.
            .padding(.top, 8)
            .offset(y: chromeHidden ? 220 : 0)
            // The bar stays where it is while the page is pulled: the overview's
            // controls are separate buttons, so they only fade, never ride.
            // With nothing left to show, the cover is on its way out.
            .opacity(chromeHidden || (pages.active == nil && !showOverview) ? 0 : Double(chromeFade))
            .allowsHitTesting(!committingPull && !chromeHidden)
            // An explicit value here overrides one from further out, so the
            // drawer's covering is folded in.
            .accessibilityHidden(chromeHidden || spacesDrawer?.isOpen == true)
        }
    }

    /// Bottom to top: the page, the overview, the picture flying between them,
    /// and the chrome. The dock stays on top of it all, so a page zooming into
    /// its card passes under the buttons, never over them.
    /// The page, its card while it moves, and the menu scrim: the browser's
    /// own layer under the controls.
    private var pageLayer: some View {
        ZStack {
            if revealingNewPage {
                newPagePeek
            }

            ZStack {
                // A new page is still blank while it flies in. Its own
                // surface fills the card, so the deck behind it does
                // not show through the empty web view.
                if holdsNewPageSearch {
                    ZStack {
                        RoundedRectangle(cornerRadius: pagePose.corner, style: .continuous)
                            .fill(defaultBackground)
                        if model.isPrivate {
                            RoundedRectangle(cornerRadius: pagePose.corner, style: .continuous)
                                .fill(Palette.lift(scheme))
                        } else {
                            // The fog the page shows once it is there,
                            // so the flight does not start white.
                            NebelwaldBackground()
                                .clipShape(RoundedRectangle(
                                    cornerRadius: pagePose.corner, style: .continuous
                                ))
                        }
                    }
                    .glassRim(cornerRadius: pagePose.corner)
                }

                webPane
                    .overlay {
                        if let error = model.pageError {
                            errorPanel(error)
                        } else if model.isPrivate, model.opensWithSearch, !holdsNewPageSearch {
                            incognitoNote
                        }
                    }

                if let article = model.readerArticle {
                    ReaderView(
                        article: article,
                        scheme: scheme,
                        bottomClearance: pageBottomClearance
                    ) {
                        model.closeReader()
                    }
                    .transition(.opacity)
                }
            }
            // A grid cell is shorter than the page: on its way there the page
            // loses its bottom, the way the cell crops its picture.
            .clipShape(PageBottomCut(cut: pagePose.cut, radius: pagePose.corner))
            // VoiceOver reads nothing of a locked page: the site, its reader
            // article and its error panel all stay under the cover.
            .accessibilityHidden(privateLocked)
            .overlay {
                // On its way to its card the page already is the
                // card: the site never shows in the move, nor does
                // an article open in the reader over it.
                if model.isPrivate, pageFloats || privateCoverHolds {
                    PrivatePageCover()
                        // The page's own outline, corner for corner,
                        // so nothing shows past it.
                        .clipShape(floatingPageShape)
                        .opacity(privateCoverFade)
                        .allowsHitTesting(false)
                }
            }
            .overlay {
                // Locked: the card's cover stays on the page, eyes and name
                // where they were on the card, until Face ID opens it.
                // Under the tab switcher the deck's own card is the cover;
                // this one is the page's only while it is in front or flies.
                ZStack {
                    if privateLocked, !showOverview || pageFloats {
                        LockedPageCover(
                            method: privateLock.methodName,
                            // On its way to or from its card it is a
                            // picture, not a button.
                            showsButton: !pageFloats
                        ) {
                            Task { await unlockFrontPage() }
                        }
                        .clipShape(floatingPageShape)
                    }
                }
                // Locking and unlocking are cuts: no frame of the site is
                // left for the app switcher's picture, and no fade lingers.
                .animation(nil, value: privateLocked)
            }
            .background(pageBackdrop)
            .background { floatingPageShadow }
            .overlay {
                // A tap on the page while it lands takes it back.
                if committingPull {
                    Color.clear
                        .contentShape(Rectangle())
                        .onTapGesture { returnPage() }
                }
            }
            .offset(x: pageSwipe)
            .scaleEffect(pagePose.scale, anchor: .bottom)
            .offset(x: pagePose.x, y: pagePose.y)
            // While the address is edited the page steps back: a
            // dimmed card with round corners, the sheet in front.
            .overlay {
                Color.black
                    .opacity(pageRecedes ? 0.18 : 0)
                    .allowsHitTesting(false)
                if pageRecedes {
                    PageDismissScrim { cancelAddressEditing() }
                        .accessibilityLabel(Text("common.cancel"))
                }
            }
            .clipShape(RecedingPageClip(radius: pageRecedes ? Self.recededCorner / recededScale : 0))
            .scaleEffect(pageRecedes ? recededScale : 1, anchor: .top)
            .offset(y: pageRecedes ? 6 : 0)

            // On iPhone the menu is a sheet with its own dimming and dismissal.
            if model.menuExpanded, !MiniBrowserChromeMetrics.menuInSheet {
                // UIKit scrim, not a SwiftUI tap gesture. A SwiftUI
                // gesture left on top of the web view kept eating
                // touches after the menu closed.
                PageDismissScrim {
                    withAnimation(.spring(response: 0.38, dampingFraction: 0.86)) {
                        model.collapseMenu()
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityLabel(Text("browser.close_menu"))
                .accessibilityAddTraits(.isButton)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: {
            pageFrame = $0
            paneWidth = $0.width
            // Turning the iPhone changes the home indicator's strip
            // (34pt upright, 21pt sideways); the bar follows it.
            safeBottom = Self.windowSafeBottom()
            // The sheet spans the window where the pane is only its
            // safe-area content, and the pane's own width anywhere else.
            windowWidth = MiniBrowserChromeMetrics.sheetWindowWidth(
                pane: $0, windowWidth: Self.windowWidth()
            )
        }
    }

    var body: some View {
        // No NavigationStack: the browser pushes nothing, and a stack is a
        // UIKit container that sizes itself against the window's safe area
        // wherever it stands. On the spaces drawer's card that cost the
        // strip beside the sensor housing the moment the card moved.
        Group {
            ZStack {
                // Type-erased: the full view type grew deep enough to
                // overflow the main thread's stack at launch.
                AnyView(pageLayer)
                .zIndex(pageFloats ? 2 : 0)

                if showOverview {
                    overview
                        .id(deckGeneration)
                        .allowsHitTesting(expandingCardID == nil && !overviewHoldsCards)
                        .zIndex(1)
                }

                // The page runs out into a soft blur at the bottom instead of
                // stopping against the controls.
                PageBottomFade()
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                    // Back before the card has finished growing, so the page
                    // does not change at the bottom when the card goes.
                    .opacity(chromeHidden || barMinimized || (showOverview && expandingCardID == nil) ? 0 : 1)
                    .animation(barMotion, value: barCollapsed)
                    .animation(.easeOut(duration: 0.12), value: showOverview)
                    .animation(.easeOut(duration: 0.3), value: expandingCardID)
                    .zIndex(4)

                // A locked page shows nothing of itself, its notices included.
                if let notice = model.pinNotice, !privateLocked {
                    pinNoticeToast(notice)
                        .frame(maxWidth: MiniBrowserChromeMetrics.maxWidth)
                        .padding(.horizontal, 20)
                        .padding(.bottom, noticeLift)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                        .environment(\.colorScheme, barScheme)
                        .zIndex(5)
                }

                if let notice = model.actionNotice, !privateLocked {
                    BrowserActionNoticeView(
                        notice: notice,
                        scheme: barScheme,
                        onAction: { model.runActionNotice(notice) },
                        onDismiss: { model.dismissActionNotice() }
                    )
                    .frame(maxWidth: MiniBrowserChromeMetrics.maxWidth)
                    .padding(.horizontal, 20)
                    .padding(.bottom, model.pinNotice == nil ? noticeLift : noticeLift + 64)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                    .environment(\.colorScheme, barScheme)
                    .zIndex(5)
                }

                if let hint = inbox.hint {
                    receivedTabsToast(hint)
                        .frame(maxWidth: MiniBrowserChromeMetrics.maxWidth)
                        .padding(.horizontal, 20)
                        .padding(.bottom, model.pinNotice == nil ? noticeLift : noticeLift + 64)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                        .environment(\.colorScheme, barScheme)
                        .zIndex(5)
                }

                if let capsule = BrowserDownloadCapsule.content(for: downloads.tasks) {
                    downloadCapsule(capsule)
                        .frame(maxWidth: MiniBrowserChromeMetrics.maxWidth)
                        .padding(.horizontal, 20)
                        .padding(.bottom, noticeLift
                            + (model.pinNotice == nil ? 0 : 64)
                            + (model.actionNotice == nil ? 0 : 64))
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                        .environment(\.colorScheme, barScheme)
                        .zIndex(5)
                }

                chrome
                    // Private pages wear the dark chrome, with the system's
                    // own white for its glyphs; the overview keeps the app's look.
                    .environment(\.colorScheme, privateChrome ? .dark : scheme)
                    .environment(\.browserInk, privateChrome ? .white : nil)
                    .opacity(peekOpeningFade)
                    .zIndex(6)

                // A long-pressed link previews over the browser, chrome
                // included. Once it is being opened, the bar is back on top
                // of it, so the page grows in under the bar it will have.
                LinkPeekPresenter(pages: pages, scheme: scheme)
                    // This stack runs past the bottom safe area; the card is
                    // laid out against the screen's real one.
                    .safeAreaPadding(.bottom, safeBottom)
                    .zIndex(pages.peekOpening ? 5.5 : 7)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
            .background { browserBackdrop }
            .onChange(of: pages.peekOpening) { _, opening in
                guard opening else { return }
                // Unfolded at once, unseen, then faded in: the bar does not
                // rise from below, it appears where it will stay.
                var transaction = Transaction()
                transaction.disablesAnimations = true
                withTransaction(transaction) { peekOpeningFade = 0 }
                withAnimation(.easeOut(duration: 0.3)) { peekOpeningFade = 1 }
            }
            .onChange(of: linkPeekShowing) { _, showing in
                if showing {
                    expandingAfterPeek = true
                } else {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) {
                        if !linkPeekShowing { expandingAfterPeek = false }
                    }
                }
            }
            .modifier(lockEvents)
            .onChange(of: pageFloats) { _, floats in
                guard !floats, !privateCoverHolds else { return }
                var transaction = Transaction()
                transaction.disablesAnimations = true
                withTransaction(transaction) { privateCoverFade = 0 }
            }
            .ignoresSafeArea(edges: .bottom)
            .ignoresSafeArea(.keyboard)
            // The pill sits right above the home indicator. As in Safari, a
            // touch there goes to the pill first; the system's own gestures
            // (going home, Siri on a tap) need the swipe again.
            .defersSystemGestures(on: barMinimized ? .bottom : [])
            .modifier(DrawerAccessibility(drawer: spacesDrawer, shownWhenOpen: false))
            .presentationBackground(pages.active == nil ? Palette.background(scheme) : barBackground)
            .modifier(BrowserDialogPresenter(model: model))
            .modifier(BrowserArchivePresenter(
                isPresented: $historyShown,
                allSpaces: allSpaces,
                scheme: scheme,
                canSave: canSave,
                onOpen: openVisit,
                onOpenClosed: openClosedPage,
                onOpenURL: openArchiveURL
            ))
            .modifier(BrowserDownloadsPresenter(isPresented: $downloadsShown, onOpen: openDownloadPage))
            .modifier(PageTranslationTask(translator: model.translation))
            .confirmationDialog(
                Text("kept.close_all_title"),
                isPresented: $confirmCloseAll,
                titleVisibility: .visible
            ) {
                Button(role: .destructive) {
                    withAnimation(.spring(duration: 0.3, bounce: 0)) { pages.closeAll() }
                } label: {
                    Text("kept.close_all")
                }
            } message: {
                Text("kept.close_all_message")
            }
            .sheet(item: $sendTabTarget) { target in
                SendToDeviceSheet(
                    provider: SendTabProviders.current(),
                    url: target.url,
                    title: target.title
                ) {
                    sendTabTarget = nil
                }
            }
            .onChange(of: pageSwipe) { _, offset in
                if offset < 0, pages.neighbours.next == nil, !revealingNewPage { revealingNewPage = true }
            }
            .onChange(of: pages.slideTarget) { _, id in
                guard let id else { return }
                slideToNewTab(id)
            }
            .onChange(of: pages.activeID) { _, id in
                guard id != nil else {
                    // The overview stays up empty, like Safari's; its Done goes.
                    // On the spaces drawer the browser never goes: it shows
                    // the overview instead.
                    if !showOverview {
                        if spacesDrawer != nil { fadeOverviewIn() } else { onDismiss() }
                    }
                    return
                }
                activePageChanged()
            }
            .onChange(of: spacesDrawer?.pageRequests) { _, _ in
                cutToActivePage()
            }
            .onDisappear {
                // A link's preview floats over this browser only: it goes with
                // the cover first, so the page it shares data with is closed
                // after it.
                pages.endLinkPeek()
                // The cover can go without the close button, for one with the
                // session. Whatever is still open ends the same way.
                if pages.activeID != nil { pages.endBrowserSession() }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillChangeFrameNotification)) { note in
                let overlap = Self.keyboardOverlap(from: note)
                // While the address field is focused, a frame that reports the
                // keyboard gone is a transient (predictive bar, dictation, a
                // hardware keyboard taking over). Dropping the composer to the
                // dock and springing it back is what made it jump under the
                // finger while typing.
                guard !(isAddressFocused && overlap == 0 && keyboardOverlap > 0) else { return }
                if overlap > 0 || keyboardOverlap > 0 { model.setScrollHidesBar(false) }
                withAnimation(Self.keyboardAnimation(from: note)) {
                    keyboardOverlap = overlap
                }
            }
            .animation(
                animateAddressChrome ? .spring(response: 0.35, dampingFraction: 0.85) : nil,
                value: addressEditing
            )
            .animation(barMotion, value: barCollapsed)
            .animation(barMotion, value: model.findBarShown)
            .animation(.spring(response: 0.38, dampingFraction: 0.86), value: model.pinNotice != nil)
            .animation(.spring(response: 0.38, dampingFraction: 0.86), value: model.actionNotice?.id)
            .animation(.spring(response: 0.38, dampingFraction: 0.86), value: inbox.hint)
            .animation(.spring(response: 0.38, dampingFraction: 0.86), value: downloads.tasks.isEmpty)
            .animation(.easeInOut(duration: 0.25), value: model.themeColor)
            .tint(Palette.ink(scheme))
            .onAppear(perform: browserAppeared)
            .onChange(of: model.currentURL) { _, newURL in
                model.currentURLDidChange(newURL, isAddressFocused: isAddressFocused)
            }
            .onChange(of: scheme, initial: true) { _, appearance in
                applyForceDark(deviceIsDark: appearance == .dark)
            }
            .onReceive(NotificationCenter.default.publisher(for: UserDefaults.didChangeNotification)) { _ in
                applyForceDark(deviceIsDark: scheme == .dark)
            }
            .onChange(of: model.failedURL) { _, _ in
                model.pageErrorDidChange(isAddressFocused: isAddressFocused)
            }
            .onChange(of: model.pinNotice) { _, notice in
                // The refusal toast sits above the collapsed bar. An open
                // sheet would cover it, so a notice closes the menu.
                guard notice != nil, model.menuExpanded else { return }
                withAnimation(.spring(response: 0.38, dampingFraction: 0.86)) {
                    model.collapseMenu()
                }
            }
            .onChange(of: model.actionNotice?.id) { _, notice in
                // Same as the refusal toast: an open sheet would cover it.
                guard notice != nil, model.menuExpanded else { return }
                withAnimation(.spring(response: 0.38, dampingFraction: 0.86)) {
                    model.collapseMenu()
                }
            }
            .onChange(of: isAddressFocused) { _, focused in
                if focused {
                    // A sheet that closes hands the keyboard back to the field
                    // it took it from, even when that edit has ended and the
                    // open pages are up. There is nothing to type there.
                    if showOverview, !editingAddress, !startsInSearch {
                        addressEnding = .cancelled
                        isAddressFocused = false
                        return
                    }
                    model.collapseMenu()
                } else {
                    // Resign first. Remove the field and restore the short
                    // label only after that update, so the text write cannot
                    // hit a live editor.
                    DispatchQueue.main.async {
                        guard !isAddressFocused else { return }
                        let ending = addressEnding
                        addressEnding = nil
                        guard ending != nil else {
                            // The keyboard left without a submit: the edit was
                            // cancelled, and a new page with nothing in it goes.
                            cancelAddressEditing()
                            return
                        }
                        finishAddressEditing()
                    }
                }
            }
        }
    }

    private var overview: some View {
        OpenPagesOverview(
            pages: pages,
            spaces: allSpaces,
            saveKind: allowsNormalTabs ? model.saveKind : .pinned,
            hiddenCardID: hiddenCardID,
            expandingCardID: expandingCardID,
            expansion: cardExpansion,
            gridFrames: gridFrames,
            excludedCardID: overviewHoldsCards ? pages.activeID : nil,
            reveal: overviewReveal,
            aheadReveal: aheadReveal,
            topInset: pageFrame.minY,
            bottomClearance: MiniBrowserChromeMetrics.overviewDockHeight + MiniBrowserChromeMetrics.overviewDockLift
                + chromeBottomPadding + 10,
            onOpenSettings: onOpenSettings,
            canSendToDevice: canSave,
            onSendToDevice: { url, title in sendTabTarget = SendTabTarget(url: url, title: title) },
            onOpen: closeOverview(to:)
        )
    }

    /// The flying page's outline: its bottom corners round with the card, its
    /// top ones only as it nears the card's size, as the web view clips them.
    private var floatingPageShape: FloatingPageOutline {
        FloatingPageOutline(top: pageTopCorner, bottom: pagePose.corner, cut: pagePose.cut)
    }

    /// The same shadow the card has, there from the moment the page leaves
    /// the screen's edges. Sized up by what the page's scale will take off.
    @ViewBuilder
    private var floatingPageShadow: some View {
        if pageFloats {
            // In the page's own color: a new page has nothing painted yet.
            floatingPageShape
                .fill(sheetBackground)
                .shadow(color: .black.opacity(0.26), radius: 20, x: -4.4, y: 0)
                .opacity(Double(overviewReveal))
        }
    }

    /// How far the page brings its color up into the status bar. A card is
    /// the page alone: once the page flies, the strip stays where it is, in
    /// the color behind everything, and the deck's backdrop covers it.
    private var pageStrip: CGFloat {
        pageFloats ? 0 : pageFrame.minY
    }

    /// The flying page's top corners: square while it still meets the
    /// strip, its card's own curve once it has shrunk into the card. Read
    /// from the page's own scale, so it follows every flight.
    private var pageTopCorner: CGFloat {
        guard pageFloats, let card = cardPose(), card.scale < 1 else { return 0 }
        let share = (1 - pagePose.scale) / (1 - card.scale)
        return pagePose.corner * min(1, max(0, share))
    }

    private var screenSize: CGSize {
        CGSize(width: pageFrame.width, height: pageFrame.maxY)
    }

    /// The reader, an error panel and the address editor own the page's
    /// gestures, so a pull there is not a reload. The find bar is handled by
    /// the web view itself.
    private var pullToRefreshAllowed: Bool {
        !addressEditing && model.readerArticle == nil && model.pageError == nil
    }

    /// The page stops at the bar: the plate is opaque, so there is nothing to
    /// paint under it and no viewport inset to reserve.
    /// What a new private page shows until something loads in it.
    private var incognitoNote: some View {
        VStack(spacing: 12) {
            Image("incognito")
                .resizable()
                .scaledToFit()
                .frame(width: 48, height: 38)
            Text("browser.incognito.note")
                .zenFont(19, weight: .semibold, design: .rounded)
        }
        .foregroundStyle(.secondary)
        .environment(\.colorScheme, .dark)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(.bottom, 160)
        .allowsHitTesting(false)
        .transition(.opacity)
    }

    private var webPane: some View {
        let neighbours = pages.neighbours
        return MiniBrowserRepresentable(
            model: model,
            locked: privateLocked,
            bottomClearance: pageBottomClearance,
            pullToRefreshAllowed: pullToRefreshAllowed,
            previous: peeking ? neighbours.previous.map(peek) : nil,
            next: peeking ? neighbours.next.map(peek) : nil,
            slidingColor: peeking || pageFloats ? UIColor(sheetBackground) : nil,
            topOverflow: pageFrame.minY,
            currentTopOverflow: pageStrip,
            cornerRadius: revealingNewPage ? DisplayCorners.radius : pagePose.corner,
            topCornerRadius: pageTopCorner,
            clipsTop: pageFloats
        )
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    /// Height the page has to keep clear at the bottom. Exactly the floating
    /// chrome while it is up, zero once it tucks away, computed from the same
    /// metrics the chrome draws with. The page stays full-bleed behind the
    /// glass; only its layout viewport ends above the bar, so cookie banners
    /// and sticky CTAs lay out in the visible strip instead of under it.
    private var pageBottomClearance: CGFloat {
        // Nothing to keep clear of while the chrome is away, the find bar's
        // turn included.
        guard !chromeHidden else { return 0 }
        if barMinimized { return chromeBottomInset + MiniBrowserChromeMetrics.minimizedBarHeight }
        return MiniBrowserChromeMetrics.height(minimal: hidesTopBar, above: chromeBottomInset)
    }

    /// What waits past the last page: not a page yet, so it does not pretend to
    /// be one. A blank sheet grows up out of the background as the finger
    /// pulls it in, the way Safari's does.
    private var newPagePeek: some View {
        let span = paneWidth + PageHostView.pageGap
        let progress = span > 0 ? min(1, max(0, -pageSwipe / span)) : 0
        return ZStack {
            Palette.background(scheme)
                .ignoresSafeArea()
            // The new tab shows the deck's fog, not a white sheet, so pulling
            // in one is no colour change.
            NebelwaldBackground()
                .clipShape(RoundedRectangle(cornerRadius: DisplayCorners.radius, style: .continuous))
                .ignoresSafeArea()
                .scaleEffect(0.9 + 0.1 * progress)
                .offset(x: (1 - progress) * paneWidth * 0.3)
                .opacity(0.45 + 0.55 * progress)
        }
        .allowsHitTesting(false)
    }

    private func peek(_ page: OpenPage) -> PeekingPage {
        // A locked private page beside this one shows nothing of its site
        // while it slides in: only its dark surface, until it is unlocked.
        if privateLock.isLocked(page: page.model.privateLockID) {
            return PeekingPage(webView: nil, shot: nil, color: UIColor(Palette.background(.dark)))
        }
        return PeekingPage(webView: page.model.webView, shot: page.shot, color: UIColor(pageColor(of: page.model)))
    }

    private static func windowSafeBottom() -> CGFloat {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .first(where: \.isKeyWindow)?
            .safeAreaInsets.bottom ?? 0
    }

    private static func windowWidth() -> CGFloat {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .first(where: \.isKeyWindow)?
            .bounds.width ?? 0
    }

    private static func keyboardOverlap(from note: Notification) -> CGFloat {
        guard let frame = note.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect else {
            return 0
        }
        let screenHeight = (note.object as? UIScreen)?.bounds.height
            ?? UIApplication.shared.connectedScenes
                .compactMap { $0 as? UIWindowScene }
                .flatMap(\.windows)
                .first(where: \.isKeyWindow)?
                .bounds.height
            ?? 0
        guard screenHeight > 0 else { return 0 }
        return max(0, screenHeight - frame.minY)
    }

    private static func keyboardAnimation(from note: Notification) -> Animation {
        let duration = note.userInfo?[UIResponder.keyboardAnimationDurationUserInfoKey] as? Double ?? 0.25
        let raw = note.userInfo?[UIResponder.keyboardAnimationCurveUserInfoKey] as? Int
            ?? UIView.AnimationCurve.easeInOut.rawValue
        switch UIView.AnimationCurve(rawValue: raw) {
        case .linear:
            return .linear(duration: duration)
        case .easeIn:
            return .easeIn(duration: duration)
        case .easeOut:
            return .easeOut(duration: duration)
        default:
            return .easeInOut(duration: duration)
        }
    }

}

private extension MiniBrowserView {
    /// Closes the browser. What happens to each page is the store's call; the
    /// picture for the list is taken before the page goes away.
    private func leaveBrowser() {
        guard !leaving else { return }
        if spacesDrawer != nil {
            // On the spaces drawer the browser stays: the page goes, and the
            // open pages' overview takes its place.
            guard let page = pages.active else { return }
            fadeOverviewIn()
            pages.close(page.id)
            return
        }
        leaving = true
        Task { @MainActor in
            if let page = pages.active { await pages.capture(page) }
            // The session ends once the cover is gone: while it slides away
            // it keeps showing the page, not an empty browser.
            onDismiss()
        }
    }

    /// Another page came on screen: the chrome starts over for it, in one
    /// step. A new page goes straight into the address field, the same way a
    /// tap on the bar does: the bar opens up while the keyboard comes.
    private func activePageChanged() {
        // No cancel: a page change is not the user dismissing the address, and
        // the page being left keeps its own ending.
        addressEnding = .cancelled
        if isAddressFocused { isAddressFocused = false }
        keyboardOverlap = 0
        guard model.opensWithSearch else {
            holdChromeAnimation()
            editingAddress = false
            startsInSearch = false
            model.restoreAddressDisplay()
            return
        }
        guard !holdsNewPageSearch, !privateLocked else { return }
        startNewPageSearch()
    }

    private func startNewPageSearch() {
        addressEnding = nil
        startsInSearch = true
        editingAddress = true
        DispatchQueue.main.async { isAddressFocused = true }
    }

    /// "Force dark mode", its schedule and the device's own appearance: every
    /// open page hears it at once, without a reload.
    private func applyForceDark(deviceIsDark: Bool) {
        for page in pages.pages {
            page.model.applyForceDark(deviceIsDark: deviceIsDark)
        }
    }

    /// The chrome's springs belong to the user editing the address, not to a
    /// page change: they would run the bar through a morph mid-switch.
    private func holdChromeAnimation() {
        animateAddressChrome = false
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(450))
            animateAddressChrome = true
        }
    }

    /// How far up the finger has to go for the page to reach its card's size.
    private var pullTravel: CGFloat { max(screenSize.height * 0.32, 1) }

    /// The page's place in the deck: the front, unless it was just swiped to.
    private var activeDeckIndex: Int {
        let ordered = pages.deckOrder
        return ordered.firstIndex { $0.id == pages.activeID } ?? max(0, ordered.count - 1)
    }

    /// Where the page has to be to lie exactly on its card.
    private func cardPose() -> PageCardPose? {
        guard screenSize.width > 0, screenSize.height > 0 else { return nil }
        if TabLayout.stored(in: AppServices.preferences) == .grid { return gridCardPose() }
        let deck = PageDeckGeometry(
            screen: screenSize,
            count: CGFloat(pages.pages.count),
            topInset: pageFrame.minY
        )
        let place = CGFloat(activeDeckIndex)
        let card = deck.frame(index: place, focus: place)
        let scale = card.width / screenSize.width
        return PageCardPose(
            x: card.midX - screenSize.width / 2,
            y: card.maxY - screenSize.height,
            scale: scale,
            corner: PageDeckGeometry.cornerRadius / scale
        )
    }

    /// Where the page has to be to lie exactly on its grid cell: the cell's
    /// width, its top edge, and only as much of the page as the cell shows.
    /// Nil until the grid has laid the cell out.
    private func gridCardPose() -> PageCardPose? {
        guard let id = pages.activeID, let cell = gridFrames.frames[id], cell.width > 1 else { return nil }
        let pageHeight = max(1, screenSize.height - pageFrame.minY)
        let scale = cell.width / screenSize.width
        return PageCardPose(
            x: cell.midX - screenSize.width / 2,
            y: cell.minY + pageHeight * scale - screenSize.height,
            scale: scale,
            corner: OpenPagesOverview.gridCorner / scale,
            cut: max(0, pageHeight - cell.height / scale)
        )
    }

    /// The finger took hold of the page: the deck goes in behind it right
    /// away, and the page's picture is taken while it is still the whole page.
    /// The menu sheet's address bar starts it with the menu still up: the
    /// sheet only goes once the pull is let go on its way to the pages, and
    /// stays if the page comes back.
    private func beginPagePull(keepsMenu: Bool = false) {
        guard let page = pages.active, !committingPull else { return }
        transitionEpoch += 1
        // A page can pass its lifetime while the browser stays on screen: the
        // list about to come up must not hold one that has. Before the deck's
        // order and size are read below.
        pages.closeExpired()
        // A flight cut short must not hold back the search of later new pages.
        holdsNewPageSearch = false
        aheadReveal = activeDeckIndex < pages.pages.count - 1 ? 0 : 1
        pullPassedPoint = false
        // A card may still be growing into this page, and that deck has its
        // focus and order from before. A page coming back keeps its deck.
        if !pageFloats {
            deckGeneration += 1
            // The new grid lays its cells out afresh; the old places are stale.
            gridFrames.frames = [:]
        }
        expandingCardID = nil
        cardExpansion = 0
        overviewHoldsCards = false
        if !keepsMenu {
            withAnimation(.spring(response: 0.38, dampingFraction: 0.86)) { model.collapseMenu() }
        }
        hiddenCardID = page.id
        // Round from the first point on: the display's own curve, so nothing
        // changes where the page meets the screen's edge.
        if let card = cardPose() { pagePose.corner = card.corner }
        pageFloats = true
        // A card's cover cut short on its way out is this flight's now.
        privateCoverHolds = false
        if model.isPrivate {
            withAnimation(.easeOut(duration: 0.22)) { privateCoverFade = 1 }
        }
        showOverview = true
        // The overview's controls are there from the first point on, where
        // they will stay: the deck's buttons, not part of the page in flight.
        withAnimation(.easeOut(duration: 0.18)) { overviewControls = true }
        Task { @MainActor in
            await pages.capture(page)
        }
    }

    /// The page shrinks under the finger, like an app pulled up from the home
    /// bar: bottom edge with the finger, the deck coming in around it.
    private func updatePagePull(_ translation: CGSize) {
        guard pageFloats, !committingPull, let card = cardPose() else { return }
        let progress = min(1, max(0, -translation.height / pullTravel))
        let eased = 1 - pow(1 - progress, 1.7)
        let scale = 1 - (1 - card.scale) * eased
        let cut = card.cut * eased
        pagePose = PageCardPose(
            x: translation.width * 0.6,
            // The bottom that still shows stays with the finger.
            y: min(0, translation.height) + cut * scale,
            scale: scale,
            corner: card.corner,
            cut: cut
        )
        let appearing = min(1, max(0, (progress - 0.03) / 0.52))
        overviewReveal = appearing * appearing * (3 - 2 * appearing)
        let passed = progress > Self.pullCommitPoint
        if passed != pullPassedPoint {
            pullPassedPoint = passed
            if passed { AppServices.haptics.selectionChanged() }
        }
    }

    private static let pullCommitPoint: CGFloat = 0.16

    /// A pull past the point, or a throw upwards, goes on to the deck. A pull
    /// back down, or too short a one, gives the page back.
    private func endPagePull(_ end: PagePullEnd, closesMenu: Bool = false) {
        guard pageFloats, !committingPull else { return }
        let progress = -end.translation.height / pullTravel
        let opens = !end.cancelled && end.velocity < 250
            && (progress > Self.pullCommitPoint || end.velocity < -350)
        if opens {
            // The menu's sheet is already out of sight; it goes without a move.
            if closesMenu { model.collapseMenu() }
            landOnCard(velocity: end.velocity)
        } else {
            returnPage()
        }
    }

    /// The page lands on its card at the finger's speed. The card takes over
    /// once it is there, and the dock changes its controls while the page flies.
    private func landOnCard(velocity: CGFloat) {
        guard let card = cardPose() else {
            settleFloatingPage()
            fadeOverviewIn()
            return
        }
        transitionEpoch += 1
        let epoch = transitionEpoch
        committingPull = true
        let distance = card.y - pagePose.y
        let speed = distance == 0 ? 0 : min(10, max(-10, velocity / distance))
        withAnimation(.interpolatingSpring(duration: 0.42, bounce: 0, initialVelocity: speed)) {
            pagePose = card
            overviewReveal = 1
        } completion: {
            guard epoch == transitionEpoch else { return }
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                hiddenCardID = nil
                pageFloats = false
                pagePose = .identity
                committingPull = false
            }
            withAnimation(.spring(duration: 0.32, bounce: 0)) { aheadReveal = 1 }
        }
        // The controls are already the overview's (see `beginPagePull`).
        overviewControls = true
    }

    /// The page at once where a landing would leave it, under its card.
    private func settleFloatingPage() {
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) {
            hiddenCardID = nil
            pageFloats = false
            pagePose = .identity
            committingPull = false
            chromeFade = 1
            overviewReveal = 1
            aheadReveal = 1
        }
    }

    private func returnPage() {
        transitionEpoch += 1
        let epoch = transitionEpoch
        committingPull = false
        withAnimation(.easeOut(duration: 0.18)) { overviewControls = false }
        withAnimation(.spring(duration: 0.36, bounce: 0)) {
            pagePose = PageCardPose(x: 0, y: 0, scale: 1, corner: pagePose.corner)
            overviewReveal = 0
            chromeFade = 1
            privateCoverFade = 0
        } completion: {
            guard epoch == transitionEpoch else { return }
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                pagePose = .identity
                showOverview = false
                pageFloats = false
                hiddenCardID = nil
                aheadReveal = 1
            }
        }
    }

    /// The dock's button takes the same way the finger does.
    private func openOverview() {
        guard !reduceMotion, pages.active != nil else {
            withAnimation(.spring(response: 0.38, dampingFraction: 0.86)) { model.collapseMenu() }
            fadeOverviewIn()
            return
        }
        beginPagePull()
        let epoch = transitionEpoch
        Task { @MainActor in
            // The deck has to be on screen for its way in to animate, and the
            // grid has to have laid out the cell the page lands on.
            try? await Task.sleep(for: .milliseconds(30))
            for _ in 0..<15 where cardPose() == nil {
                try? await Task.sleep(for: .milliseconds(16))
            }
            guard epoch == transitionEpoch, pageFloats else { return }
            landOnCard(velocity: 0)
        }
    }

    /// A page opened from the spaces. The drawer covers the browser while it
    /// closes, so the overview goes in a cut, without its way out.
    private func cutToActivePage() {
        guard showOverview else { return }
        transitionEpoch += 1
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) {
            showOverview = false
            overviewControls = false
            overviewReveal = 0
            overviewHoldsCards = false
            expandingCardID = nil
            cardExpansion = 0
            pageFloats = false
            pagePose = .identity
            hiddenCardID = nil
            aheadReveal = 1
        }
        activePageChanged()
    }

    private func fadeOverviewIn() {
        // Same as the finger's way in: what ran out of time goes first.
        pages.closeExpired()
        // A fade-out still running must not hide the deck coming back.
        transitionEpoch += 1
        overviewHoldsCards = false
        holdsNewPageSearch = false
        showOverview = true
        overviewControls = true
        // With no flight, a private page is covered as the deck fades in
        // over it, so the site never shows through.
        if model.isPrivate { privateCoverHolds = true }
        withAnimation(.easeOut(duration: 0.2)) {
            overviewReveal = 1
            if model.isPrivate { privateCoverFade = 1 }
        }
    }

    private func fadeOverviewOut() {
        transitionEpoch += 1
        let epoch = transitionEpoch
        overviewControls = false
        // The page coming back: covered under the deck, uncovered with it.
        if model.isPrivate {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                privateCoverHolds = true
                privateCoverFade = 1
            }
        }
        withAnimation(.easeOut(duration: 0.2)) {
            overviewReveal = 0
            privateCoverFade = 0
        } completion: {
            guard epoch == transitionEpoch else { return }
            showOverview = false
            privateCoverHolds = false
        }
    }

    /// The tapped card grows to the whole screen inside the deck, so the
    /// cards lying on it run off over it instead of it jumping in front of them.
    /// In the grid it grows out of its cell while the other cells fade. The
    /// live page takes over under the finished card.
    private func closeOverview(to page: OpenPage) {
        guard expandingCardID == nil else { return }
        if pageFloats {
            // Tapped while the page was still landing.
            if page.id == pages.activeID {
                returnPage()
                return
            }
            settleFloatingPage()
        }
        let wasAsleep = page.model.webView == nil
        // Chosen here, it is the current page at once. The deck's order still
        // holds for a moment, so going straight back to the deck — or swiping
        // from the page — finds the tab where it was, not already at the front.
        pages.beginSwitching()
        pages.activate(page.id)
        pages.finishSwitching(after: .seconds(1.5))
        guard !reduceMotion else {
            fadeOverviewOut()
            return
        }
        transitionEpoch += 1
        let epoch = transitionEpoch
        overviewControls = false
        if page.model.isPrivate {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                privateCoverHolds = true
                privateCoverFade = 1
            }
        }
        let grow = {
            withAnimation(PageDeckGeometry.openMotion) {
                expandingCardID = page.id
                cardExpansion = 1
                overviewReveal = 0
            } completion: {
                guard epoch == transitionEpoch else { return }
                Task { @MainActor in
                    if wasAsleep { await waitForFirstPaint(of: page) }
                    guard epoch == transitionEpoch else { return }
                    // A cut, not a fade: the card shows this very page, and the
                    // two blended into each other dimmed for a few frames.
                    var transaction = Transaction()
                    transaction.disablesAnimations = true
                    withTransaction(transaction) {
                        showOverview = false
                        expandingCardID = nil
                        cardExpansion = 0
                    }
                    // The card's cover is the page's now, and fades into the site.
                    if privateCoverHolds { releasePrivateCover() }
                }
            }
        }
        guard TabLayout.stored(in: AppServices.preferences) == .grid else {
            grow()
            return
        }
        // The grid's growing card is a view of its own, there only while it
        // grows: it goes on screen in its cell first and grows from there on
        // the next turn. Put in and grown in one update, it would only fade in
        // where it ends.
        var placed = Transaction()
        placed.disablesAnimations = true
        withTransaction(placed) {
            expandingCardID = page.id
            cardExpansion = 0
        }
        DispatchQueue.main.async {
            guard epoch == transitionEpoch else { return }
            grow()
        }
    }

    private func releasePrivateCover() {
        withAnimation(.easeOut(duration: 0.28)) { privateCoverFade = 0 } completion: {
            guard privateCoverFade == 0 else { return }
            privateCoverHolds = false
        }
    }

    /// The browser's own archive, opened from the overview's dock.
    private func openHistory() {
        historyShown = true
    }

    /// The browser's downloads, opened from the page menu.
    private func openDownloads() {
        downloadsShown = true
    }

    /// A page a download came from, picked from the downloads list. It lands
    /// in the page on screen the way a visit from the history does, or in a new
    /// page when the browser has none.
    private func openDownloadPage(_ url: URL) {
        let page: OpenPage
        if let active = pages.active {
            active.model.load(url: url)
            page = active
        } else {
            page = pages.open(url: url)
        }
        guard showOverview else { return }
        closeOverview(to: page)
    }

    /// A page from the browser's history. It lands in the page on screen, the
    /// way a typed address would; with the overview opened from home there is
    /// no page yet, so a new one takes it.
    private func openVisit(_ visit: BrowserVisit) {
        guard let url = URL(string: visit.url) else { return }
        let page: OpenPage
        if let active = pages.active {
            active.model.loadVisit(visit)
            page = active
        } else {
            page = pages.open(url: url)
        }
        guard showOverview else { return }
        // The sheet has already closed; the deck goes with it.
        closeOverview(to: page)
    }

    /// A page from the Zen archive. The sheet goes and the page lands in the
    /// one on screen, as a visit from this phone's history would; with the
    /// overview opened from home there is no page yet, so a new one takes it.
    private func openArchiveURL(_ url: URL) {
        historyShown = false
        let page: OpenPage
        if let active = pages.active {
            active.model.load(url: url)
            page = active
        } else {
            page = pages.open(url: url)
        }
        guard showOverview else { return }
        closeOverview(to: page)
    }

    /// A page from the archive's recently closed list: it comes back as a page
    /// of its own, never a private one, and leaves the list.
    private func openClosedPage(_ closed: ClosedPage) {
        guard let url = URL(string: closed.url) else { return }
        ClosedPagesStore.shared.remove(id: closed.id)
        let page = pages.open(url: url, title: closed.title)
        guard showOverview else { return }
        closeOverview(to: page)
    }

    /// A page that was asleep has an empty web view at first, and fading the
    /// card away would flash it. The card stays over it until the page has
    /// loaded. It lets touches through meanwhile, so waiting blocks nothing.
    private func waitForFirstPaint(of page: OpenPage) async {
        var sawLoading = false
        for _ in 0..<80 {
            let model = page.model
            if model.isLoading { sawLoading = true }
            if model.estimatedProgress >= 0.9 || (sawLoading && !model.isLoading) { return }
            try? await Task.sleep(for: .milliseconds(50))
        }
    }

    /// Where a new page starts: beside the deck, as the card after the last.
    private func newPageStartPose() -> PageCardPose? {
        guard screenSize.width > 0, screenSize.height > 0 else { return nil }
        let count = pages.pages.count
        let deck = PageDeckGeometry(
            screen: screenSize,
            count: CGFloat(count),
            topInset: pageFrame.minY
        )
        let last = CGFloat(max(0, count - 1))
        // The grid has no card after the last one beside the focus: the new
        // page grows out of the middle of the screen instead.
        let grid = TabLayout.stored(in: AppServices.preferences) == .grid
        let card = deck.frame(index: last, focus: grid ? last : last - 1)
        let scale = card.width / screenSize.width
        return PageCardPose(
            x: card.midX - screenSize.width / 2,
            y: card.maxY - screenSize.height,
            scale: scale,
            corner: PageDeckGeometry.cornerRadius / scale
        )
    }

    /// A blank sheet comes in from the right and grows to the whole screen.
    /// The deck stays exactly where it is: only the new page moves, and the
    /// cards are covered instead of sliding or fading away under it.
    private func openNewPage() {
        transitionEpoch += 1
        let epoch = transitionEpoch
        // A cover held for the page the deck faded in over is not the new page's.
        privateCoverHolds = false
        pages.releaseSwitchingOrder()
        // The deck stays as it was while it goes: no card joins it on the way out.
        overviewHoldsCards = true
        holdsNewPageSearch = !reduceMotion
        pages.open(url: nil)
        guard !reduceMotion, let start = newPageStartPose() else {
            // No flight follows: the page change starts the search as usual.
            holdsNewPageSearch = false
            overviewControls = false
            withAnimation(.easeOut(duration: 0.2)) { overviewReveal = 0 } completion: {
                guard epoch == transitionEpoch else { return }
                showOverview = false
                overviewHoldsCards = false
            }
            return
        }
        var placed = Transaction()
        placed.disablesAnimations = true
        withTransaction(placed) {
            pagePose = start
            pageFloats = true
        }
        Task { @MainActor in
            // On screen where it starts, before it moves.
            try? await Task.sleep(for: .milliseconds(30))
            guard epoch == transitionEpoch else { return }
            withAnimation(.spring(duration: 0.42, bounce: 0)) {
                pagePose = PageCardPose(x: 0, y: 0, scale: 1, corner: start.corner)
            } completion: {
                guard epoch == transitionEpoch else { return }
                var transaction = Transaction()
                transaction.disablesAnimations = true
                withTransaction(transaction) {
                    pagePose = .identity
                    pageFloats = false
                    // The page covers the deck by now; it goes without a trace.
                    showOverview = false
                    overviewHoldsCards = false
                    overviewReveal = 0
                    overviewControls = false
                }
                // Only now: bringing up the keyboard holds the main thread,
                // and the flight would stop dead in the middle.
                holdsNewPageSearch = false
                startNewPageSearch()
                withAnimation(.easeOut(duration: 0.22)) { chromeFade = 1 }
            }
            withAnimation(.easeOut(duration: 0.1)) { chromeFade = 0 }
        }
    }

    /// The dock's plus on a page: the page slides off to the left and a blank
    /// one grows in behind it, the same as swiping the bar past the last page.
    /// An empty page needs no new one: its search opens instead.
    private func openNewPageFromBar() {
        // The model's own rule, so a page whose first load failed counts as a page.
        guard !model.opensWithSearch else {
            startNewPageSearch()
            return
        }
        model.collapseMenu()
        guard !reduceMotion else {
            pages.open(url: nil)
            return
        }
        transitionEpoch += 1
        let epoch = transitionEpoch
        revealingNewPage = true
        let span = paneWidth + PageHostView.pageGap
        withAnimation(.spring(duration: 0.38, bounce: 0), completionCriteria: .logicallyComplete) {
            pageSwipe = -span
        } completion: {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                // Another transition (the overview, say) took over meanwhile:
                // the page comes back and no blank one opens under it.
                if epoch == transitionEpoch { pages.open(url: nil) }
                revealingNewPage = false
                pageSwipe = 0
            }
        }
        AppServices.haptics.selectionChanged()
    }

    /// A link's preview opened in a new tab: the page slides off to the left
    /// and the tab comes in from the right, the same as swiping the bar to
    /// it, so it is plain that the link is in a tab of its own.
    private func slideToNewTab(_ id: String) {
        pages.slideTarget = nil
        guard !reduceMotion, pages.neighbours.next?.id == id else {
            pages.activate(id)
            pages.finishSwitching()
            return
        }
        transitionEpoch += 1
        let epoch = transitionEpoch
        pages.prepareNeighbours()
        peeking = true
        let span = paneWidth + PageHostView.pageGap
        withAnimation(.spring(duration: 0.38, bounce: 0), completionCriteria: .logicallyComplete) {
            pageSwipe = -span
        } completion: {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                // Another transition took over meanwhile: the tab stays open
                // where it is, and the page on screen keeps its place.
                if epoch == transitionEpoch { pages.activate(id) }
                peeking = false
                pageSwipe = 0
            }
            pages.finishSwitching()
        }
        AppServices.haptics.selectionChanged()
    }

    /// A swipe started: the neighbours wake and take their places beside the page.
    private func beginSwipe() {
        pages.beginSwitching()
        pages.prepareNeighbours()
        peeking = true
        Task { await pictureActivePage() }
    }

    private func pictureActivePage() async {
        guard let page = pages.active else { return }
        await pages.capture(page)
    }

    /// Back on a page a link opened, once it has no history left: it ends, and
    /// the page that opened it comes back.
    private func returnToOpener() {
        guard let page = pages.active else { return }
        pages.close(page.id)
    }

    /// The finger let go. The spring takes over at the finger's own speed, so
    /// the page never changes pace. Pages already sit where they end up, so
    /// the switch itself shows nothing.
    private func finishSwipe(_ end: PageSwipeEnd) {
        pages.finishSwitching()
        let span = paneWidth + PageHostView.pageGap
        guard end.target != .stay else {
            let speed = pageSwipe == 0 ? 0 : -end.velocity / pageSwipe
            withAnimation(.interpolatingSpring(duration: 0.3, bounce: 0, initialVelocity: speed)) {
                pageSwipe = 0
            } completion: {
                guard pageSwipe == 0 else { return }
                peeking = false
                revealingNewPage = false
            }
            return
        }
        let destination = end.direction * span
        let distance = destination - pageSwipe
        let speed = distance == 0 ? 0 : end.velocity / distance
        withAnimation(
            .interpolatingSpring(duration: 0.3, bounce: 0, initialVelocity: speed),
            completionCriteria: .logicallyComplete
        ) {
            pageSwipe = destination
        } completion: {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                switch end.target {
                case .page(let id): pages.activate(id)
                case .newPage: pages.open(url: nil)
                case .stay: break
                }
                peeking = false
                revealingNewPage = false
                pageSwipe = 0
            }
        }
        AppServices.haptics.selectionChanged()
    }

    private func beginAddressEditing() {
        // The full URL is written while the collapsed bar is still a label.
        // The text field is created afterwards, already holding that string.
        addressEnding = nil
        model.prepareAddressForEditing()
        model.collapseMenu()
        editingAddress = true
    }

    /// The edit ended and the field let go: the composer goes, and the short
    /// label comes back once the editor is gone.
    private func finishAddressEditing() {
        editingAddress = false
        startsInSearch = false
        DispatchQueue.main.async {
            guard !isAddressFocused else { return }
            model.restoreAddressDisplay()
        }
    }

    /// The edit ends without an address. A page that never loaded one is a tab
    /// the user did not want: it goes, and the page before it comes back, or
    /// the open pages when nothing came before. A loaded page stays as it is.
    private func cancelAddressEditing() {
        // Either way an ending: the unfocus that follows is this one, not the
        // keyboard leaving on its own.
        addressEnding = .cancelled
        // The browser is closing: the page goes with the session, not back to
        // another one.
        guard !leaving else {
            finishAddressEditing()
            return
        }
        guard let page = pages.active, let ending = pages.emptyAddressEnding(of: page.id) else {
            endAddressEditing()
            return
        }
        endAddressEditing()
        switch ending {
        case .back:
            slideBack(from: page)
        case .overview:
            // The empty page goes and the deck takes its place, the way the
            // drawer's close fades it in: no cut to an empty screen.
            fadeOverviewIn()
            pages.endEmptyAddress(page.id)
        }
    }

    /// The way back from a new page runs the way it came: the keyboard goes
    /// down while the page before slides in from the side, live.
    private func slideBack(from page: OpenPage) {
        pages.prepareNeighbours()
        peeking = true
        NewTabCloseTransition.run(
            // Let the field go now, while it is still in the hierarchy. Only
            // clearing the focus state asks the field on the next runloop,
            // after the composer has started to leave, and the keyboard then
            // waited for the slide to finish before it dropped. Resigning here
            // starts its dismissal with the slide.
            resign: AddressKeyboard.resignNow,
            slide: { slidePageBack(from: page) }
        )
    }

    private func slidePageBack(from page: OpenPage) {
        endAddressEditing()
        withAnimation(
            .spring(duration: 0.34, bounce: 0),
            completionCriteria: .logicallyComplete
        ) {
            pageSwipe = paneWidth + PageHostView.pageGap
        } completion: {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                // The page that slid in stays; closing alone would pick by list.
                pages.endEmptyAddress(page.id)
                peeking = false
                pageSwipe = 0
            }
        }
    }

    private func errorPanel(_ error: BrowserPageError) -> some View {
        BrowserErrorPanel(
            error: error,
            host: model.failedURL.map(BrowserInput.displayText(for:)) ?? "",
            onRetry: { model.retryFailedLoad() },
            onVisitAnyway: {
                if error == .httpsUnavailable {
                    model.continueOverHTTP()
                } else {
                    model.proceedToUntrustedSite()
                }
            }
        )
    }

    private func submitAddress() {
        // Resolve first. Closing the field clears the "just submitted" latch,
        // and a text change in between must not start a suggest request.
        model.submitAddress()
        endAddressEditing(afterSubmit: true)
    }

    private func pickSuggestion(_ suggestion: String) {
        model.selectSuggestion(suggestion)
        endAddressEditing(afterSubmit: true)
    }

    /// The list's own row for what was typed runs the Return key's path, so
    /// "example.com" opens as an address and a phrase searches.
    private func pickAddress(_ text: String) {
        model.addressText = text
        model.submitAddress()
        endAddressEditing(afterSubmit: true)
    }

    private func pickVisit(_ visit: BrowserVisit) {
        model.openVisit(visit)
        endAddressEditing(afterSubmit: true)
    }

    /// Ends the edit. The field lets go first; the composer and the short
    /// label follow once it has. A submitted address marks the ending, so the
    /// page is not taken for a new one that was cancelled: the URL reaches
    /// the page only once the load starts.
    private func endAddressEditing(afterSubmit: Bool = false) {
        if afterSubmit { addressEnding = .submitted }
        if isAddressFocused {
            isAddressFocused = false
        } else {
            finishAddressEditing()
        }
    }

    // MARK: - Pin Refusal Toast

    /// Tabs another device sent here: the browser's own toast, so an arrival
    /// reads like every other short message in the browser.
    private func receivedTabsToast(_ text: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: "laptopcomputer.and.iphone")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(.primary)

            Text(verbatim: text)
                .zenFont(16, weight: .semibold, design: .rounded)
                .foregroundStyle(.primary)
                .lineLimit(2)
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 48)
        .liquidGlassCapsule(interactive: true)
        .floatingGlassShadow(scheme: scheme)
        .transition(.asymmetric(
            insertion: .move(edge: .bottom).combined(with: .opacity).combined(with: .scale(scale: 0.95)),
            removal: .move(edge: .bottom).combined(with: .opacity)
        ))
        .accessibilityLabel(Text(verbatim: text))
    }

    private func pinNoticeToast(_ text: String) -> some View {
        BrowserPlainNoticeView(text: text, symbol: model.pinNoticeSymbol, scheme: scheme)
    }

    // MARK: - Download Capsule

    /// A file arriving, waiting for its folder, or the answer to either: the
    /// same glass as the browser's other toasts, with the bar's colour so it
    /// reads on any page.
    private func downloadCapsule(_ capsule: BrowserDownloadCapsule.Content) -> some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Text(downloadTitle(capsule))
                        .zenFont(15, weight: .semibold, design: .rounded)
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                        .truncationMode(.middle)
                    if capsule.kind == .fetching, let fraction = capsule.fraction {
                        Text(BrowserDownloadCapsule.percentLabel(fraction))
                            .zenFont(13, weight: .medium, design: .rounded)
                            .foregroundStyle(.primary.opacity(0.6))
                            .monospacedDigit()
                    }
                }

                switch capsule.kind {
                case .fetching:
                    downloadProgressBar(capsule.fraction)
                case .failed:
                    if let reason = capsule.reason {
                        Text(reason)
                            .zenFont(12, weight: .regular, design: .rounded)
                            .foregroundStyle(.primary.opacity(0.6))
                            .lineLimit(2)
                    }
                case .choosingFolder, .saved:
                    EmptyView()
                }
            }

            if capsule.kind == .fetching {
                Button {
                    BrowserDownloads.shared.cancel(taskIDs: capsule.taskIDs)
                } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(.primary.opacity(0.6))
                        .frame(width: 26, height: 26)
                        .background(Circle().fill(.primary.opacity(0.1)))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("browser.download.cancel"))
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(minHeight: 48)
        .liquidGlassCapsule(interactive: true)
        .floatingGlassShadow(scheme: scheme)
        .transition(.asymmetric(
            insertion: .move(edge: .bottom).combined(with: .opacity).combined(with: .scale(scale: 0.95)),
            removal: .move(edge: .bottom).combined(with: .opacity)
        ))
    }

    /// A thin bar that fills as the bytes arrive; a file whose size the server
    /// never named spins instead, because the bar would be a guess.
    @ViewBuilder
    private func downloadProgressBar(_ fraction: Double?) -> some View {
        if let fraction {
            GeometryReader { space in
                ZStack(alignment: .leading) {
                    Capsule().fill(.primary.opacity(0.12))
                    Capsule()
                        .fill(.primary.opacity(0.75))
                        .frame(width: max(2, space.size.width * fraction))
                }
            }
            .frame(width: 148, height: 3)
        } else {
            ProgressView()
                .controlSize(.mini)
        }
    }

    private func downloadTitle(_ capsule: BrowserDownloadCapsule.Content) -> String {
        switch capsule.kind {
        case .fetching:
            return capsule.count == 1
                ? String(localized: "browser.download.started \(capsule.fileName)")
                : String(localized: "browser.download.started_many \(capsule.count)")
        case .choosingFolder:
            return capsule.count == 1
                ? String(localized: "browser.download.choose_folder \(capsule.fileName)")
                : String(localized: "browser.download.choose_folder_many \(capsule.count)")
        case .saved:
            return capsule.count == 1
                ? String(localized: "browser.download.finished \(capsule.fileName)")
                : String(localized: "browser.download.saved_many \(capsule.count)")
        case .failed:
            return capsule.count == 1
                ? String(localized: "browser.download.failed_name \(capsule.fileName)")
                : String(localized: "browser.download.failed_many \(capsule.count)")
        }
    }
}

/// The live page between full screen and its card. Scaled about the bottom
/// edge, the one that travels with the finger.
struct PageCardPose: Equatable {
    var x: CGFloat
    var y: CGFloat
    var scale: CGFloat
    var corner: CGFloat
    /// How much of the page's bottom is cut away, in the page's own points:
    /// a grid cell shows only the top of its page.
    var cut: CGFloat = 0

    static let identity = PageCardPose(x: 0, y: 0, scale: 1, corner: 0)
}

/// The flying page's outline: its own top and bottom corners, and its bottom
/// raised by what a grid cell cuts away.
struct FloatingPageOutline: Shape {
    var top: CGFloat
    var bottom: CGFloat
    var cut: CGFloat

    var animatableData: AnimatablePair<CGFloat, AnimatablePair<CGFloat, CGFloat>> {
        get { AnimatablePair(top, AnimatablePair(bottom, cut)) }
        set {
            top = newValue.first
            bottom = newValue.second.first
            cut = newValue.second.second
        }
    }

    func path(in rect: CGRect) -> Path {
        var shown = rect
        shown.size.height = max(0, rect.height - cut)
        return UnevenRoundedRectangle(
            topLeadingRadius: top,
            bottomLeadingRadius: bottom,
            bottomTrailingRadius: bottom,
            topTrailingRadius: top,
            style: .continuous
        ).path(in: shown)
    }
}

/// Cuts the page's bottom off on its way into a grid cell, with the cell's
/// round corners there. Uncut, it clips nothing: the page reaches up into the
/// status bar's strip, and its own corners are drawn by the web view.
private struct PageBottomCut: Shape {
    var cut: CGFloat
    var radius: CGFloat

    var animatableData: AnimatablePair<CGFloat, CGFloat> {
        get { AnimatablePair(cut, radius) }
        set {
            cut = newValue.first
            radius = newValue.second
        }
    }

    func path(in rect: CGRect) -> Path {
        guard cut > 0.5 else { return Path(rect.insetBy(dx: -2000, dy: -2000)) }
        let shown = CGRect(x: rect.minX, y: rect.minY - 2000, width: rect.width, height: rect.height + 2000 - cut)
        return UnevenRoundedRectangle(
            topLeadingRadius: 0,
            bottomLeadingRadius: radius,
            bottomTrailingRadius: radius,
            topTrailingRadius: 0,
            style: .continuous
        ).path(in: shown)
    }
}

// MARK: - Reading view

/// The page as plain text. Covers the web pane and stops clear of the bar, so
/// the browser controls stay where they are while reading.
private struct ReaderView: View {
    let article: ReaderArticle
    let scheme: ColorScheme
    /// Height of the floating chrome the text must stay above.
    var bottomClearance: CGFloat = 0
    var onClose: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                topBar

                if !article.title.isEmpty {
                    Text(article.title)
                        .zenFont(26, weight: .bold, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                        .fixedSize(horizontal: false, vertical: true)
                }

                if !article.byline.isEmpty {
                    Text(article.byline)
                        .zenFont(13, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                }

                ForEach(blocks) { block in
                    blockView(block)
                }
            }
            .padding(.horizontal, 22)
            .padding(.top, 14)
            .padding(.bottom, 36 + bottomClearance)
            .frame(maxWidth: 680, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(Palette.background(scheme))
        .accessibilityLabel(Text("browser.reader"))
    }

    /// The extracted body. A leading heading that just repeats the title is
    /// dropped so the title is not printed twice.
    private var blocks: [ReaderBlock] {
        var items = article.blocks
        while let first = items.first, first.kind == "h1" || first.kind == "h2" {
            guard first.text.caseInsensitiveCompare(article.title) == .orderedSame else { break }
            items.removeFirst()
        }
        return items
    }

    private var topBar: some View {
        HStack(spacing: 10) {
            Text(article.site.isEmpty ? article.title : article.site)
                .zenFont(12, weight: .semibold, design: .rounded)
                .tracking(0.6)
                .foregroundStyle(Palette.ink(scheme).opacity(0.45))
                .lineLimit(1)

            Spacer(minLength: 8)

            Button(action: onClose) {
                Image(systemName: "xmark")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                    .frame(width: 32, height: 32)
                    .background(Palette.lift(scheme), in: Circle())
                    .glassRim(cornerRadius: 16)
                    .contentShape(Circle())
            }
            .buttonStyle(SquircleButtonStyle())
            .accessibilityLabel(Text("common.done"))
        }
    }

    @ViewBuilder
    private func blockView(_ block: ReaderBlock) -> some View {
        switch block.kind {
        case "h1", "h2":
            Text(block.text)
                .zenFont(20, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.ink(scheme))
                .padding(.top, 8)
                .fixedSize(horizontal: false, vertical: true)
        case "h3", "h4", "h5", "h6":
            Text(block.text)
                .zenFont(17, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.ink(scheme))
                .padding(.top, 4)
                .fixedSize(horizontal: false, vertical: true)
        case "blockquote":
            Text(block.text)
                .zenFont(16, design: .rounded)
                .italic()
                .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                .padding(.leading, 14)
                .overlay(alignment: .leading) {
                    Rectangle()
                        .fill(Palette.ink(scheme).opacity(0.25))
                        .frame(width: 2)
                }
                .fixedSize(horizontal: false, vertical: true)
        case "pre":
            Text(block.text)
                .zenFont(13.5, design: .monospaced)
                .foregroundStyle(Palette.ink(scheme).opacity(0.85))
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    Palette.lift(scheme),
                    in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                )
        case "li":
            HStack(alignment: .firstTextBaseline, spacing: 9) {
                Text(verbatim: "•")
                    .zenFont(15, weight: .bold, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                Text(block.text)
                    .zenFont(17, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.9))
                    .fixedSize(horizontal: false, vertical: true)
            }
        default:
            Text(block.text)
                .zenFont(17, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.9))
                .lineSpacing(5)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// The browser's notice with one action, drawn above the bottom chrome: what
/// the page tried on its own, and a way to go there after all. A small view of
/// its own keeps the browser's body from nesting any deeper. Shared with the
/// preview card, which answers the same requests inside it.
struct BrowserActionNoticeView: View {
    let notice: BrowserActionNotice
    let scheme: ColorScheme
    let onAction: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        HStack(spacing: 10) {
            Text(notice.message)
                .zenFont(15, weight: .semibold, design: .rounded)
                .foregroundStyle(.primary)
                .lineLimit(2)
                .fixedSize(horizontal: false, vertical: true)

            Spacer(minLength: 4)

            Button(action: onAction) {
                Text(notice.actionTitle)
                    .zenFont(14, weight: .bold, design: .rounded)
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background(Color.primary.opacity(0.12), in: Capsule())
            }
            .buttonStyle(.plain)

            Button(action: onDismiss) {
                Image(systemName: "xmark")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(.primary.opacity(0.6))
                    .padding(6)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("Dismiss"))
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 48)
        .liquidGlassCapsule(interactive: true)
        .floatingGlassShadow(scheme: scheme)
        .transition(.asymmetric(
            insertion: .move(edge: .bottom).combined(with: .opacity).combined(with: .scale(scale: 0.95)),
            removal: .move(edge: .bottom).combined(with: .opacity)
        ))
    }
}

/// The browser's plain toast, drawn above the bottom chrome: a refusal or a
/// dead end with no action to take (an app link nothing can open). Shared with
/// the preview card, which has no chrome of its own to draw one on.
struct BrowserPlainNoticeView: View {
    let text: String
    let symbol: String
    let scheme: ColorScheme

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(.primary)

            Text(text)
                .zenFont(16, weight: .semibold, design: .rounded)
                .foregroundStyle(.primary)
                .lineLimit(2)
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 48)
        .liquidGlassCapsule(interactive: true)
        .floatingGlassShadow(scheme: scheme)
        .transition(.asymmetric(
            insertion: .move(edge: .bottom).combined(with: .opacity).combined(with: .scale(scale: 0.95)),
            removal: .move(edge: .bottom).combined(with: .opacity)
        ))
    }
}

/// The browser's archive, over whatever is on screen: a page or the overview.
/// One sheet with this phone's closed tabs, and the history behind its "…"
/// menu. A modifier of its own so the browser's body stays one expression the
/// type checker can still read.
private struct BrowserArchivePresenter: ViewModifier {
    @Binding var isPresented: Bool
    var allSpaces: [ZenSpace]
    var scheme: ColorScheme
    var canSave: Bool
    var onOpen: (BrowserVisit) -> Void
    var onOpenClosed: (ClosedPage) -> Void
    var onOpenURL: (URL) -> Void

    func body(content: Content) -> some View {
        content.sheet(isPresented: $isPresented) {
            BrowserArchiveSheet(
                allSpaces: allSpaces,
                scheme: scheme,
                canSave: canSave,
                onOpen: onOpen,
                onOpenClosed: onOpenClosed,
                onOpenURL: { url, _ in onOpenURL(url) }
            )
            .presentationDragIndicator(.visible)
        }
    }
}

/// The browser's downloads, over whatever is on screen. A modifier of its own,
/// like the history's, so the browser's body stays one expression the type
/// checker can still read.
private struct BrowserDownloadsPresenter: ViewModifier {
    @Binding var isPresented: Bool
    var onOpen: (URL) -> Void

    func body(content: Content) -> some View {
        content.sheet(isPresented: $isPresented) {
            BrowserDownloadsView(onOpen: onOpen)
        }
    }
}

/// Clips the page to a rounded card while it steps back. At radius 0 it does
/// not clip at all: the page paints its color up into the status bar, past
/// its own frame, and that must stay.
private struct RecedingPageClip: Shape {
    var radius: CGFloat

    var animatableData: CGFloat {
        get { radius }
        set { radius = newValue }
    }

    func path(in rect: CGRect) -> Path {
        guard radius > 0.5 else { return Path(rect.insetBy(dx: -2000, dy: -2000)) }
        return Path(roundedRect: rect, cornerRadius: radius, style: .continuous)
    }
}

/// The page the device sheet was opened for. Its address and title are taken
/// when the menu row is tapped, so a later navigation cannot swap the page
/// that is being sent.
private struct SendTabTarget: Identifiable {
    let id = UUID()
    let url: URL
    let title: String
}

/// Gives up the first responder now, so the keyboard starts down in the same
/// frame as the animation that follows.
@MainActor
enum AddressKeyboard {
    static func resignNow() {
        UIApplication.shared.sendAction(
            #selector(UIResponder.resignFirstResponder),
            to: nil,
            from: nil,
            for: nil
        )
    }
}

/// The order a new tab closes in: the keyboard lets go of the field first, then
/// the page slides back. The slide is what the user sees; the resign has to
/// happen before it starts, never when the field leaves the hierarchy.
@MainActor
enum NewTabCloseTransition {
    static func run(resign: () -> Void, slide: () -> Void) {
        resign()
        slide()
    }
}

