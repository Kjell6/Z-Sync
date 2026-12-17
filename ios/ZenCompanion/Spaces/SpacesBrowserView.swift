import StoreKit
import SwiftUI

/// The whole app: the browser is the screen, and the spaces lie behind it on
/// the right as a back drawer (see `SpacesDrawer`). The spaces screen swipes
/// between spaces (pinned tabs + folders per space) with the space switcher at
/// the bottom; Settings and the activity live in the browser's overview now,
/// so the spaces carry no action bar. Signed out the same screen stands: the
/// account's content is a placeholder skeleton and a card offers sign-in.
struct SpacesBrowserView: View {
    /// The signed-in account, nil while the reader uses the app without one.
    let account: AccountSnapshot?
    /// Why the last session ended, shown in the signed-out card.
    var sessionNotice: String? = nil
    /// A web link another app handed to Tara Browser before this screen was up. It
    /// opens at once, signed in or out.
    var incomingLink: URL? = nil
    /// The link was taken: it opens once, like a tab tapped here.
    var onConsumeIncomingLink: (URL) -> Void = { _ in }
    /// What a widget was tapped for. Acted on once, like `incomingLink`.
    var incomingWidgetLink: WidgetLink? = nil
    var onConsumeWidgetLink: () -> Void = {}
    /// Starts the existing Mozilla sign-in flow from the signed-out card.
    var onPresentSignIn: () -> Void = {}
    /// The sign-in help sheet under the card.
    var onPresentSignInHelp: () -> Void = {}
    /// The hidden demo unlock behind the card's app mark and title.
    var onDemoTap: () -> Void = {}
    /// The onboarding is up over this screen: nothing opens by itself until
    /// it is gone (the launch page, a link, a sent tab), so no keyboard comes
    /// up over it.
    var isCovered = false
    /// Settings › About asked for the onboarding again. It comes up after the
    /// sheet is gone, in the same presentation the first launch uses.
    var onReplayOnboarding: () -> Void = {}

    /// Once, when the onboarding goes: whether this launch waited for it.
    /// Kept by the caller, since signing in builds this screen anew.
    var takeLaunchAfterOnboarding: () -> Bool = { false }

    @Environment(\.colorScheme) private var scheme
    @Environment(\.scenePhase) private var scenePhase
    /// Compact on an iPhone held sideways, which hides the status bar.
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.requestReview) private var requestReview
    @State private var model: BrowserModel

    private enum ActiveSheet: Identifiable, Equatable {
        case account
        case syncSetup
        case bookmarks
        case whatsNew

        var id: String {
            switch self {
            case .account: return "account"
            case .syncSetup: return "syncSetup"
            case .bookmarks: return "bookmarks"
            case .whatsNew: return "whatsNew"
            }
        }

        static func == (lhs: SpacesBrowserView.ActiveSheet, rhs: SpacesBrowserView.ActiveSheet) -> Bool {
            lhs.id == rhs.id
        }
    }

    @State private var activeSheet: ActiveSheet?
    /// A widget's Search tapped with a sheet up: it opens once the sheet is gone.
    @State private var searchAfterSheet = false
    /// Settings › About asked for the onboarding: it is shown once the sheet
    /// has finished dismissing.
    @State private var replayOnboardingAfterSettings = false
    /// Settings confirmed a sign-out: it runs once the sheet has finished
    /// dismissing. Signing out rebuilds this screen, the sheet's presenter,
    /// and doing that while the sheet slides away could leave its dimming
    /// over a home that no longer answers touches.
    @State private var signOutAfterSettings: (@MainActor () -> Void)?
    /// A pin inside the mini-browser (or a delete from it) fired while a sheet
    /// was up; refresh once the last sheet is gone.
    @State private var pendingStaleReload = false
    /// The spaces behind the browser. With no page open the app starts on
    /// them; otherwise on the open pages' overview.
    @State private var drawer: SpacesDrawer
    /// A widget's space that was not loaded yet when the tap arrived.
    @State private var pendingWidgetSpaceID: String?
    /// "Show spaces full screen": the spaces take the whole width, without a
    /// strip of the browser left at the leading edge. Live: toggling it in
    /// Settings applies to the next layout.
    @AppStorage(PreferenceKeys.spacesFullScreen) private var spacesFullScreen = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// How far along a peek card is. The card and its scrim share it, so they
    /// fade in and out as one; both are gone once the peek is.
    @State private var peekShown = false
    @State private var peekExit: SpacePeekExit?
    /// Bumped when the scrim is tapped, so the card runs its own close
    /// animation instead of vanishing.
    @State private var peekCloseRequests = 0
    /// Where the spaces pager stands between two spaces, for the background
    /// and the content's tone. A swipe moves it every frame; nothing else here
    /// reads it, so the pages are not rebuilt per frame.
    @State private var swipe = SpaceSwipeState()
    /// One model per bookmarks page: Custom and Zen. The pager shows the
    /// sources that are on; the sheet used when there is no pager shows the
    /// source picked in the sheet, or the first of them.
    @State private var customBookmarks = BookmarksModel(source: .local)
    @State private var zenBookmarks = BookmarksModel(source: .zen)
    /// The source the standalone bookmark sheet shows while both are on.
    @State private var sheetBookmarkSource: BookmarksSource?

    private func bookmarksModel(for source: BookmarksSource) -> BookmarksModel {
        source == .local ? customBookmarks : zenBookmarks
    }

    /// "Bookmarks" while one source has a page; each source's own name once
    /// both do, so the two pages can be told apart.
    private func bookmarksTitle(for source: BookmarksSource) -> String {
        model.bookmarkSources.count > 1
            ? BookmarkDestinationNames.sourceTitle(source)
            : String(localized: "bookmarks.title")
    }

    init(
        account: AccountSnapshot?,
        sessionNotice: String? = nil,
        incomingLink: URL? = nil,
        onConsumeIncomingLink: @escaping (URL) -> Void = { _ in },
        incomingWidgetLink: WidgetLink? = nil,
        onConsumeWidgetLink: @escaping () -> Void = {},
        onPresentSignIn: @escaping () -> Void = {},
        onPresentSignInHelp: @escaping () -> Void = {},
        onDemoTap: @escaping () -> Void = {},
        isCovered: Bool = false,
        onReplayOnboarding: @escaping () -> Void = {},
        takeLaunchAfterOnboarding: @escaping () -> Bool = { false }
    ) {
        self.account = account
        self.sessionNotice = sessionNotice
        self.incomingLink = incomingLink
        self.onConsumeIncomingLink = onConsumeIncomingLink
        self.incomingWidgetLink = incomingWidgetLink
        self.onConsumeWidgetLink = onConsumeWidgetLink
        self.onPresentSignIn = onPresentSignIn
        self.onPresentSignInHelp = onPresentSignInHelp
        self.onDemoTap = onDemoTap
        self.isCovered = isCovered
        self.onReplayOnboarding = onReplayOnboarding
        self.takeLaunchAfterOnboarding = takeLaunchAfterOnboarding
        _model = State(initialValue: BrowserModel(account: account))
        // "Open app to: Spaces" is there on the first frame: the drawer must
        // not slide open under the reader's eyes after the start.
        let opensOnSpaces = account != nil
            && LaunchDestination.stored(in: AppServices.preferences) == .spaces
        _drawer = State(initialValue: SpacesDrawer(
            isOpen: OpenPagesStore.shared.pages.isEmpty || opensOnSpaces
        ))
    }

    private var isSignedIn: Bool { account != nil }

    /// Scrolls the pager back to the selected space at once. Deferred one
    /// turn so it runs against the new page width, not the old one.
    private func realignPager(_ pager: ScrollViewProxy) {
        DispatchQueue.main.async {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                pager.scrollTo(model.pagerPosition, anchor: .leading)
            }
        }
    }
    private var isDemo: Bool { account?.isDemo == true }

    private var effectiveScheme: ColorScheme {
        // The pager's blended tone first: the background melts with the finger,
        // so the chrome on it has to change with the same blend rather than
        // when the page finally settles. Without spaces there is no blend, only
        // the system's tone.
        if !model.snapshot.spaces.isEmpty, let blended = swipe.scheme { return blended }
        if let isDark = model.currentTheme?.isDarkTheme {
            return isDark ? .dark : .light
        }
        return scheme
    }

    var body: some View {
        // The width comes from the layout, so the drawer fits any window
        // (iPad split view, Slide Over). `travel` is read by gestures only,
        // never by a body, so keeping it current updates nothing.
        // The stage is the whole window, the side safe areas included
        // (landscape's sensor housing); the spaces and the browser get those
        // insets back as fixed values. Left to the window, the browser's
        // edges were measured against the safe area wherever the card stood:
        // moved off it, the card lost the strip it reaches into beside the
        // housing, and its edge jumped in at the first point of the slide.
        // The outer reader keeps to the safe area and so reports its insets;
        // the inner one, which ignores them, would report none.
        GeometryReader { safe in
            GeometryReader { proxy in
                let leading = safe.safeAreaInsets.leading
                let trailing = safe.safeAreaInsets.trailing
                let safeWidth = safe.size.width
                // Full screen the card travels the window's whole width: the
                // spaces take every point of it, so no edge of the browser may
                // stay in view beside the leading inset.
                let travel = DrawerMotion.travel(
                    forWidth: safeWidth,
                    fullScreen: spacesFullScreen,
                    sideInsets: leading + trailing,
                    trailingInset: trailing
                )
                stage(
                    travel: travel,
                    inset: max(0, proxy.size.width - leading - travel),
                    sideInsets: (leading, trailing),
                    fullScreen: spacesFullScreen
                )
                .onChange(of: travel, initial: true) { _, travel in drawer.travel = travel }
            }
            .ignoresSafeArea(edges: .horizontal)
        }
        .onChange(of: reduceMotion, initial: true) { _, reduce in drawer.reduceMotion = reduce }
        .onAppear {
            // Not in `init`: writing the shared store while the view is
            // being built feeds back into the same update.
            prepareOpenPages()
        }
        .onChange(of: drawer.isOpen) { _, open in
            if !open, case .space? = openPages.peekOrigin {
                // The spaces were covered while their preview was up: the card
                // goes with them, so the next peek starts from nothing.
                closePeek()
            }
            guard open else { return }
            // Showing the spaces leaves the browser, as going home did: the
            // pages that stay are saved and put to sleep, the others go.
            if openPages.activeID != nil { openPages.endBrowserSession() }
            // A link's preview belongs to the browser being covered: it goes.
            openPages.endLinkPeek()
            if pendingStaleReload {
                pendingStaleReload = false
                Task { await model.reload() }
            }
        }
        // What depends on `isCovered` and the links belongs out here, not on the
        // spaces inside the geometry reader: signed out, SwiftUI did not update
        // those when the onboarding went away, and links stayed unopened until
        // the next launch.
        .task { await receiveSendTabs() }
        .task { await presentWhatsNew() }
        // Waiting from before this screen was up: a cold start, a new session.
        .task(id: incomingLink) {
            takeIncomingLink(incomingLink)
        }
        .task(id: incomingWidgetLink) {
            takeWidgetLink(incomingWidgetLink)
        }
        // Arriving while this screen is up, taken on the spot.
        .onReceive(LinkArrival.arrived) { arrival in
            switch arrival {
            case .page(let url): takeIncomingLink(url)
            case .widget(let link): takeWidgetLink(link)
            }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background {
                // The app may be ended in the background, with the browser up.
                openPages.saveStayingPages()
            }
            // Returning to the foreground (e.g. after sharing via the share
            // extension) refreshes what's on screen against the server. The
            // launch choice is for a cold start only, so it stays spent.
            guard phase == .active else { return }
            openPages.closeExpired()
            Task { await model.sceneBecameActive() }
            // Other devices' tabs arrive the same way: the app asks whenever
            // it comes back, and what it finds opens in the browser.
            Task { await receiveSendTabs() }
        }
        .onChange(of: model.launchPending) { _, pending in
            guard let pending, !isCovered else { return }
            // Leave an open browser or settings sheet where the user left it.
            // A link from another app is the page this launch is for.
            if activeSheet == nil || activeSheet == .whatsNew, incomingLink == nil, incomingWidgetLink == nil {
                applyLaunchDestination(pending)
            }
            model.consumeLaunchDestination()
        }
        .onChange(of: isCovered) { _, covered in
            guard !covered else { return }
            // What waited behind the onboarding. A link is the page this
            // launch is for; otherwise the launch opens what was just chosen.
            let hadLink = incomingLink != nil || incomingWidgetLink != nil
            takeIncomingLink(incomingLink)
            takeWidgetLink(incomingWidgetLink)
            if takeLaunchAfterOnboarding(), !hadLink, activeSheet == nil {
                // Saved spaces opened the drawer underneath; with another
                // choice it must not stay over the open pages.
                if !openPages.pages.isEmpty, drawer.isOpen,
                   LaunchDestination.stored(in: AppServices.preferences) == .tabs {
                    drawer.closeQuietly()
                }
                model.reconsiderLaunchDestination()
                if let pending = model.launchPending {
                    applyLaunchDestination(pending)
                    model.consumeLaunchDestination()
                }
            } else {
                model.skipLaunchDestination()
            }
            Task { await receiveSendTabs() }
        }
    }

    /// The spaces full screen behind, the browser over them as a card. The
    /// drawer's progress is read only inside the layer modifiers, so a swipe
    /// rebuilds neither the browser nor the spaces.
    private func stage(
        travel: CGFloat, inset: CGFloat, sideInsets: (leading: CGFloat, trailing: CGFloat), fullScreen: Bool
    ) -> some View {
        ZStack {
            // One background over the whole screen; the content keeps to the
            // part the browser card uncovers.
            spacesScreen(inset: inset, showsBackHandle: fullScreen)
                .safeAreaPadding(.leading, sideInsets.leading)
                .safeAreaPadding(.trailing, sideInsets.trailing)
                // Before the first page (or anywhere without a pager) a swipe
                // to the right brings the browser back with the finger. The
                // bookmarks page is that first page now: at it, the swipe
                // closes the drawer again.
                .drawerClosePan(drawer) { [model, isSignedIn] in
                    !isSignedIn || model.snapshot.spaces.isEmpty
                        || model.pagerPosition == (model.firstBookmarksPage ?? 0)
                }
                .modifier(DrawerBackLayer(drawer: drawer))

            DrawerCardShadow(drawer: drawer, travel: travel)

            // In the tree from the first frame and never removed: every page
            // opens in this one browser.
            miniBrowser
                .environment(\.spacesDrawer, drawer)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                // Fixed, so they move with the card: the browser keeps clear
                // of the housing exactly as it does at rest, wherever the
                // card stands, and its backdrop runs out to the card's edges.
                .safeAreaPadding(.leading, sideInsets.leading)
                .safeAreaPadding(.trailing, sideInsets.trailing)
                .modifier(DrawerCardLayer(drawer: drawer, travel: travel, fullScreen: fullScreen))
        }
        // Never pinned to the width the geometry reader reported: a fixed
        // width feeds back up and the window's hosting root adopts it, so a
        // width measured at a landscape cold start would stay after the turn
        // to portrait, with the whole app laid out 750pt wide in a 402pt
        // window. The stage takes the room the window gives it instead.
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func spacesScreen(inset: CGFloat, showsBackHandle: Bool) -> some View {
        @Bindable var model = model

        return NavigationStack {
            ZStack {
                SpaceBlendBackground(
                    spaces: model.snapshot.spaces,
                    swipe: swipe,
                    systemScheme: scheme,
                    // TEST (dark-mode experiment): follow the system appearance
                    // so Light and Dark Mode visibly differ. Revert by deleting.
                    darkenDots: scheme == .dark
                )
                .ignoresSafeArea()

                VStack(spacing: 0) {
                    // Without a pager (signed out or no spaces) the bookmarks
                    // page has no place to swipe to, so a quiet row opens it
                    // as a sheet. With a pager the page sits before the first
                    // space and the switcher's leading glyph reaches it.
                    if (!isSignedIn || model.snapshot.spaces.isEmpty), !model.bookmarkSources.isEmpty {
                        bookmarksRow(scheme: effectiveScheme)
                    }

                    // The browser is the search and Settings has moved up to
                    // its overview, so the spaces open straight into content.
                    if !isSignedIn {
                        signedOutHome(scheme: effectiveScheme)
                            .frame(maxWidth: SpacesLayout.maxWidth)
                    } else if model.snapshot.spaces.isEmpty {
                        Spacer(minLength: 0)
                        if model.zeroSpaces {
                            ZeroSpacesHelp(reloading: model.reloading, scheme: effectiveScheme, onSetup: {
                                activeSheet = .syncSetup
                            }, onRetry: {
                                Task { await model.reload() }
                            })
                            .frame(maxWidth: SpacesLayout.maxWidth)
                        } else {
                            stateArea(scheme: effectiveScheme)
                                .frame(maxWidth: SpacesLayout.maxWidth)
                        }
                        Spacer(minLength: 0)
                    } else {
                        if model.showSyncSetupHint {
                            SyncSetupHint(scheme: effectiveScheme) {
                                activeSheet = .syncSetup
                            } onDismiss: {
                                model.dismissSyncSetupHint()
                            }
                            .padding(.horizontal, 20)
                            .padding(.bottom, 8)
                            .frame(maxWidth: SpacesLayout.maxWidth)
                            .transition(.opacity)
                        }

                        GeometryReader { windowProxy in
                            let width = windowProxy.size.width
                            let height = windowProxy.size.height
                            // Resolved once per render so adjacent pages can be
                            // compared by their effective grid, not just by
                            // container guid.
                            let essentialsBySpace = model.snapshot.spaces.map { model.essentials(for: $0) }

                            ScrollViewReader { pager in
                            ScrollView(.horizontal, showsIndicators: false) {
                                LazyHStack(spacing: 0) {
                                    // The bookmarks pages sit before the first
                                    // space: one per source that is on.
                                    ForEach(model.bookmarkSources, id: \.self) { source in
                                        let pageID = model.bookmarksPageID(for: source)
                                        BookmarksPageView(
                                            model: bookmarksModel(for: source),
                                            scheme: swipe.scheme ?? scheme,
                                            title: bookmarksTitle(for: source),
                                            onOpen: { openBookmark($0) },
                                            // A write from the browser (or another
                                            // process) must not read the whole Zen
                                            // collection for a page nobody sees.
                                            isActive: model.bookmarkPage == pageID && drawer.isOpen
                                        )
                                        .frame(maxWidth: SpacesLayout.maxWidth)
                                        .frame(width: width, height: height)
                                        .id(pageID)
                                    }

                                    ForEach(Array(model.snapshot.spaces.enumerated()), id: \.element.id) { index, space in
                                        let spaceScheme = SpaceBackgroundBlend.tone(of: space, system: scheme)
                                        let spaceEssentials = essentialsBySpace[index]
                                        let prevSharesEssentials = index > 0
                                            && essentialsGridsMatch(essentialsBySpace[index - 1], spaceEssentials)
                                        let nextSharesEssentials = index < essentialsBySpace.count - 1
                                            && essentialsGridsMatch(essentialsBySpace[index + 1], spaceEssentials)
                                        SpacePageContainer(
                                            space: space,
                                            essentials: spaceEssentials,
                                            prevSharesEssentials: prevSharesEssentials,
                                            nextSharesEssentials: nextSharesEssentials,
                                            spaceScheme: spaceScheme,
                                            index: index,
                                            swipe: swipe,
                                            containerWidth: min(width, SpacesLayout.maxWidth),
                                            pagerWidth: width,
                                            pagerSpace: SpacesPagerSpace.name,
                                            essentialsColumns: model.essentialsColumns,
                                            onRefresh: {
                                                await model.manualRefresh()
                                            },
                                            onOpenTab: { tab, space in
                                                openTab(tab, in: space)
                                            },
                                            onDeleteTab: { id in
                                                await model.deleteTab(id: id)
                                            },
                                            onRenameTab: { id, label in
                                                await model.renameTab(id: id, label: label)
                                            },
                                            onMoveTab: { id, folderId in
                                                await model.moveTab(id: id, toFolder: folderId, in: space.id)
                                            },
                                            onPinTab: { id in
                                                await model.pinTab(id: id, in: space.id)
                                            }
                                        )
                                        // The page stays as wide as the pager, so a
                                        // swipe pages from edge to edge; its
                                        // content keeps to the centred column.
                                        .frame(maxWidth: SpacesLayout.maxWidth)
                                        .frame(width: width, height: height)
                                        .id(index)
                                    }
                                }
                                .scrollTargetLayout()
                            }
                            // Snap to the pages themselves, not to the
                            // scroll view's width: sideways on iPhone the
                            // scroll view reaches into the side safe areas,
                            // so `.paging` steps further than a page is wide
                            // and every later space lands further left.
                            .scrollTargetBehavior(.viewAligned(limitBehavior: .always))
                            // A new width builds a new pager. Paging keeps its
                            // offset in points, so after the width changes
                            // (full-screen spaces on or off, rotating, iPhone
                            // Duo, iPad windows) it rested between two spaces;
                            // a fresh pager starts on the selected one.
                            .id(width)
                            .coordinateSpace(name: SpacesPagerSpace.name)
                            // A scroll view draws on into the safe area beside
                            // it. iPhone Duo keeps its status bar and camera in
                            // a strip at the side, where the next space would
                            // peek through; end the pages at the safe area
                            // sideways and leave top and bottom untouched.
                            .mask {
                                Rectangle().padding(.vertical, -10_000)
                            }
                            .scrollPosition(id: Binding(
                                get: { model.pagerPosition },
                                set: { if let val = $0 { model.pagerMoved(to: val) } }
                            ))
                            // The live swipe fraction: the background and the
                            // content's tone follow this instead of the page
                            // index, so neither can arrive after the other.
                            .onPreferenceChange(SpacePageOffsetKey.self) { offsets in
                                swipe.update(
                                    offsets: offsets,
                                    pageWidth: width,
                                    spaces: model.snapshot.spaces,
                                    systemScheme: scheme,
                                    darkenDots: scheme == .dark,
                                    fallback: model.pagerPosition,
                                    leadingPages: model.bookmarkSources.count
                                )
                            }
                            // A tone change without a swipe: the system's
                            // appearance or a space's theme.
                            .onChange(of: scheme) { _, newScheme in
                                swipe.retone(
                                    spaces: model.snapshot.spaces,
                                    systemScheme: newScheme,
                                    darkenDots: newScheme == .dark
                                )
                            }
                            .onChange(of: model.snapshot.spaces.map(\.theme)) { _, _ in
                                swipe.retone(
                                    spaces: model.snapshot.spaces,
                                    systemScheme: scheme,
                                    darkenDots: scheme == .dark
                                )
                            }
                            .onPagerSettleCompat { _, isIdle in
                                model.pagerSettledChanged(isIdle)
                            }
                            .onChange(of: model.selectedIndex) { _, _ in
                                model.selectedIndexChangedFromPager()
                            }
                            // The pager keeps its offset in points when the
                            // window changes size: opening or closing iPhone
                            // Duo, rotating, resizing an iPad window. The old
                            // offset then lands on another page than the
                            // selected space. Put the selected space back
                            // in view, without animation, once the new width
                            // is laid out.
                            .onChange(of: width) { _, _ in
                                realignPager(pager)
                            }
                            // Reopening the drawer puts the reader back on the
                            // space they were last on, even if the pager was
                            // left elsewhere while the browser covered it.
                            .onChange(of: drawer.isOpen) { _, open in
                                if open { realignPager(pager) }
                            }
                            .onAppear {
                                realignPager(pager)
                            }
                            }
                        }
                        // The essentials grid is the topmost row and would sit
                        // under the iPadOS 26 window controls; reserve that
                        // band. No-op when the insets are zero (full screen,
                        // iPhone, iOS < 26).
                        .containerCornerOffsetCompat(.top)

                        // Sits between the content and the switcher: the dock
                        // keeps its shape and the text never reads as part of
                        // the toolbar below it.
                        statusLine(scheme: effectiveScheme)
                            .frame(maxWidth: SpacesLayout.maxWidth)

                        SpaceSwitcher(
                            spaces: model.snapshot.spaces,
                            selectedIndex: Binding(
                                get: { model.selectedIndex },
                                set: { model.pagerMoved(to: $0) }
                            ),
                            scheme: effectiveScheme,
                            bookmarkSources: model.bookmarkSources,
                            showingBookmarkSource: model.bookmarkSource(forPage: model.pagerPosition),
                            onSelectBookmarks: { source in
                                withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                                    model.pagerMoved(to: model.bookmarksPageID(for: source))
                                }
                            }
                        )
                        // The switcher is the last row, so it takes the air
                        // above the screen's bottom edge.
                        .padding(.bottom, 4)
                        .frame(maxWidth: SpacesLayout.maxWidth)
                    }
                }
                // 30pt on a phone with a home indicator: the inset minus a
                // hair, so the dock hugs the safe-area edge without falling
                // into the indicator or the display corners.
                // Sideways an iPhone has no status bar and no top safe area,
                // and the first row would sit against the glass.
                .padding(.top, verticalSizeClass == .compact ? 8 : 0)
                .padding(.bottom, BottomDock.padding)
                // The keyboard too: a field in an alert (New Folder, Rename)
                // must not lift the switcher off the bottom.
                .ignoresSafeArea([.container, .keyboard], edges: .bottom)
                // The browser card covers the leading strip.
                .padding(.leading, inset)

                // A tab asked for from a space floats over the spaces, in the
                // part the browser card leaves showing, until the reader closes
                // it or opens it as a page (see `SpacePeekCard`).
                if let peek = spacePeek {
                    // Over the whole screen, not just the part beside the
                    // browser strip: the strip's leading edge is rounded, and
                    // the corners cut into it would show the spaces' bright
                    // background in a crescent along the card's edge.
                    SpacePeekScrim(shown: peekShown, exit: peekExit) {
                        peekCloseRequests += 1
                    }

                    SpacePeekOverlay(
                        peek: peek,
                        scheme: effectiveScheme,
                        openLabel: "Open as page",
                        shown: $peekShown,
                        exit: $peekExit,
                        closeRequest: peekCloseRequests,
                        onClose: { closePeek() },
                        onOpen: { openPeekAsPage() }
                    )
                    .padding(.leading, inset)
                }
            }
            // Full screen there is no strip of browser to tap or drag: the
            // handle on the left edge brings it back instead. Inside the
            // accessibility container, so VoiceOver reaches it.
            .overlay(alignment: .leading) {
                if showsBackHandle {
                    DrawerBackHandle(drawer: drawer)
                }
            }
            .modifier(DrawerAccessibility(drawer: drawer, shownWhenOpen: true))
        }
        // Keyboard from the mini-browser sheet must not lift the space switcher.
        .ignoresSafeArea(.keyboard)
        .sheet(item: $activeSheet, onDismiss: {
            openPages.holdsAddressKeyboard = false
            if searchAfterSheet {
                searchAfterSheet = false
                showSearch()
            }
            if let signOut = signOutAfterSettings {
                signOutAfterSettings = nil
                signOut()
                return
            }
            // About › Onboarding waits for the sheet to be gone, so it is not
            // shown under one still sliding away.
            guard replayOnboardingAfterSettings else { return }
            replayOnboardingAfterSettings = false
            onReplayOnboarding()
        }) { sheet in
            switch sheet {
            case .account:
                SettingsSheet(
                    account: account,
                    loadError: model.loadError,
                    normalTabsCapability: model.snapshot.normalTabsCapability,
                    snapshot: model.snapshot,
                    onEssentialsColumnsChange: { model.setEssentialsColumns($0) },
                    onSignIn: { onPresentSignIn() },
                    onReplayOnboarding: { replayOnboardingAfterSettings = true },
                    onSignOutConfirmed: { signOutAfterSettings = $0 }
                )
                // Single detent on purpose: with `[.fraction(0.85), .large]`
                // the sheet dropped back to the small detent when a page with
                // little content (Advanced, Search engine) was pushed, so that
                // screen no longer filled the height. `.large` keeps every
                // page full height, like the app's other sheets.
                .presentationDetents([.large])
                .presentationDragIndicator(.visible)
            case .syncSetup:
                SyncSetupSheet(scheme: scheme, onRefresh: {
                    Task { await model.reload() }
                })
                .presentationDetents([.large])
                .presentationDragIndicator(.visible)
            case .bookmarks:
                // Signed out or without spaces there is no pager to hold the
                // page, so the drawer row opens it here. The page keeps its
                // own title and Done. Both sources are on: the sheet lets the
                // reader choose, since there is no pager to swipe.
                let sources = model.bookmarkSources
                let sheetSource = sheetBookmarkSource.flatMap { sources.contains($0) ? $0 : nil }
                    ?? sources.first ?? .local
                VStack(spacing: 0) {
                    if sources.count > 1 {
                        Picker(String(localized: "bookmarks.destination"), selection: Binding(
                            get: { sheetSource },
                            set: { sheetBookmarkSource = $0 }
                        )) {
                            ForEach(sources, id: \.self) { source in
                                Text(BookmarkDestinationNames.shortTitle(source)).tag(source)
                            }
                        }
                        .pickerStyle(.segmented)
                        .padding(.horizontal, BookmarksPageView.sideMargin + 8)
                        .padding(.top, 10)
                    }
                    BookmarksPageView(
                        model: bookmarksModel(for: sheetSource),
                        scheme: scheme,
                        onOpen: { openBookmark($0) },
                        onClose: { activeSheet = nil },
                        drawsBackground: true
                    )
                    // Each source's page keeps its own open folders: a new
                    // identity per source, as the pager gives its pages.
                    .id(sheetSource)
                }
                .presentationDetents([.large])
                .presentationDragIndicator(.visible)
            case .whatsNew:
                WhatsNewSheet()
            }
        }
        .task(id: model.isSignedIn) { await model.initialLoad() }
        .onChange(of: account?.uid) { _, _ in
            // The sign-in sheet can replace the session under this screen.
            // The browser model follows the account; the open pages do not go
            // anywhere, they just cannot be saved into a space without one.
            model.accountChanged(isSignedIn: isSignedIn, isDemo: isDemo)
            openPages.canSave = isSignedIn
        }
        .onChange(of: model.snapshot.spaces.map(\.id)) { _, ids in
            // A widget asked for a space before the spaces were loaded.
            guard let id = pendingWidgetSpaceID, let index = ids.firstIndex(of: id) else { return }
            pendingWidgetSpaceID = nil
            model.pagerMoved(to: index)
        }
        .task(id: widgetDataKey) {
            WidgetPublisher.shared.update(
                essentials: widgetEssentials,
                signedIn: isSignedIn,
                spacesFetchedAt: model.snapshot.spaces.isEmpty ? nil : model.snapshot.fetchedAt
            )
        }
        // A source switched on or off, or the account changed: the pager's
        // bookmarks pages follow.
        .onReceive(NotificationCenter.default.publisher(for: .bookmarksDidChange)) { _ in
            model.setBookmarkSources(BookmarksSaving.effectiveSources())
        }
        .onReceive(NotificationCenter.default.publisher(for: .zenCompanionSignedOut)) { _ in
            model.setBookmarkSources(BookmarksSaving.effectiveSources())
        }
        .onChange(of: isSignedIn) { _, _ in
            model.setBookmarkSources(BookmarksSaving.effectiveSources())
        }
        .onReceive(NotificationCenter.default.publisher(for: .zenCompanionSnapshotStale)) { _ in
            // A pin inside the browser happens while the browser is up; the
            // spaces reload once they are shown, not underneath it.
            guard activeSheet == nil, drawer.isOpen else {
                pendingStaleReload = true
                return
            }
            Task { await model.reload() }
        }
        .onChange(of: activeSheet) { _, sheet in
            // A pin inside the mini-browser (or a delete from it) fired while
            // a sheet was up; refresh once the last sheet is gone.
            if sheet == nil, pendingStaleReload {
                pendingStaleReload = false
                Task { await model.reload() }
            }
        }
        .onChange(of: model.reviewPromptPending) { _, pending in
            guard pending else { return }
            requestReview()
            model.consumeReviewPrompt()
        }
    }

    private var openPages: OpenPagesStore { .shared }

    /// The release notes, once, at a plain start of the app. After a moment,
    /// so the first frame has settled and a link that opened the app is in.
    private func presentWhatsNew() async {
        // Left over if a new session replaced the screen under the sheet.
        openPages.holdsAddressKeyboard = false
        guard (try? await Task.sleep(for: .milliseconds(600))) != nil, mayPresentWhatsNew else { return }
        // A launch into the search has its keyboard up, over half the notes.
        // It goes first: a sheet coming up over it would keep it.
        if openPages.active?.model.opensWithSearch == true {
            openPages.holdsAddressKeyboard = true
            try? await Task.sleep(for: .milliseconds(400))
            guard !Task.isCancelled, mayPresentWhatsNew else {
                openPages.holdsAddressKeyboard = false
                return
            }
        }
        // New notes start on their first page, whatever an earlier sheet left.
        if WhatsNewStore().shouldPresent { WhatsNewStore().setDefaultPagePending(false) }
        WhatsNewStore().markPresented()
        WhatsNewStore.noteShownAtLaunch()
        openPages.holdsAddressKeyboard = true
        activeSheet = .whatsNew
    }

    private var mayPresentWhatsNew: Bool {
        // Away already: the next plain start shows them, they count as shown once up.
        UIApplication.shared.applicationState == .active
            && !isDemo && !isCovered && activeSheet == nil
            && !WhatsNewStore.launchHasLink && !WhatsNewStore.shownThisLaunch && !OnboardingStore.shownThisLaunch
            && (WhatsNewStore().shouldPresent || WhatsNewStore().defaultPagePending && !DefaultBrowser().current())
    }

    /// Polls the account for tabs other devices sent here and opens them.
    /// Signed out there is no account and demo mode has no server to ask;
    /// every failure is silent, since a missing tab is not worth a message.
    /// The browser is the drawer's card here, always up: the newest arrival
    /// becomes its page, brought back over the spaces.
    private func receiveSendTabs() async {
        guard isSignedIn, !isDemo, !isCovered else { return }
        // The save capability follows the account before a page is opened, so
        // an arrival is kept the same way a tapped tab is.
        prepareOpenPages()
        let opened = await SendTabInbox.shared.receive(pages: openPages, provider: SendTabProviders.current())
        guard opened > 0, openPages.active != nil else { return }
        // A sheet would cover the page, like every other way into the browser.
        // What's New comes only once and stays: the page waits under it.
        if activeSheet != .whatsNew { activeSheet = nil }
        drawer.showRequestedPage()
    }

    /// Brings the shared page store in line with this session before it opens
    /// a browser: normal saves follow the synced capability, and saving at all
    /// follows the account.
    private func prepareOpenPages() {
        openPages.allowsNormalTabs = model.snapshot.normalTabsCapability.allowsNormalTabs
        openPages.canSave = isSignedIn
    }

    /// A tapped bookmark opens in the mini-browser exactly like a tab row in
    /// a space: the same page viewer, the same save capability.
    private func openBookmark(_ row: BookmarkRow) {
        guard let string = row.url, let url = URL(string: string) else { return }
        openSavedLink(url, title: row.title, peeking: false)
    }

    /// A bookmark or tab whose site has an app, a Google Docs link say, is
    /// handled as a tapped link is: the app takes it at once. Without one the
    /// page opens here.
    private func openSavedLink(_ url: URL, title: String?, peeking: Bool) {
        let show = {
            if peeking {
                prepareOpenPages()
                openPages.startPeek(url: url, title: title)
            } else {
                presentBrowser(url: url, title: title, openedFromSpace: true)
            }
        }
        guard BrowserInput.isWebAddress(url) else { return show() }
        ExternalBrowser.openUniversalLink(url) { opened in
            guard !opened else { return }
            Task { @MainActor in show() }
        }
    }

    private func openTab(_ tab: ZenTab, in space: ZenSpace) {
        guard let url = URL(string: tab.url) else { return }
        if model.openSpaceLinksExternally {
            ExternalBrowser.open(url)
            return
        }
        // With previews on, a tap on a tab leaves the spaces open and floats
        // the page over them instead.
        openSavedLink(url, title: tab.displayTitle, peeking: peekSpaceTabs)
    }

    /// "Preview tabs from spaces": a standard-defaults choice, read at the tap
    /// so a change in Settings applies without leaving the screen.
    private var peekSpaceTabs: Bool {
        AppServices.preferences.bool(PreferenceKeys.peekSpaceTabs, scope: .standard)
    }

    /// A peek from a space, drawn here. A link's peek belongs to the browser,
    /// which covers this screen, and is drawn there.
    private var spacePeek: MiniBrowserModel? {
        guard case .space? = openPages.peekOrigin else { return nil }
        return openPages.peek
    }

    /// The preview became a page: it keeps its live web view, so nothing
    /// loads again, and the browser comes back over the spaces on that page.
    private func openPeekAsPage() {
        prepareOpenPages()
        let opened = openPages.openPeekAsPage()
        resetPeekChrome()
        guard opened != nil else { return }
        drawer.showRequestedPage()
    }

    /// Lets the preview go and clears the card's fade state, so the next one
    /// starts from nothing.
    private func closePeek() {
        openPages.endPeek()
        resetPeekChrome()
    }

    private func resetPeekChrome() {
        peekShown = false
        peekExit = nil
    }

    private func openNewTab(animated: Bool = true) {
        presentBrowser(url: nil, title: nil, animated: animated)
    }

    private func openNewTab(in space: ZenSpace) {
        presentBrowser(url: nil, title: nil)
    }

    /// The cold start's choice. The tab switcher needs nothing: it is what the
    /// app shows when no page opens.
    private func applyLaunchDestination(_ destination: LaunchDestination) {
        switch destination {
        case .search:
            // The launch page is simply there: no card growing into it.
            openNewTab(animated: false)
        case .lastTab:
            // No page stayed: the tab switcher, as with the default.
            guard openPages.activeID == nil else { return }
            prepareOpenPages()
            if openPages.reopenLastUsed() {
                drawer.showRequestedPage(animated: false)
            }
        case .spaces:
            // The spaces are open from the first frame (see `init`); this is
            // then nothing at all: no glide and no tick.
            drawer.open()
        case .tabs:
            break
        }
    }

    /// The search essentials as the search shows them: what the widgets show.
    private var widgetEssentials: [SearchEssential] {
        SearchEssentialsStore.shared.tiles(snapshot: model.snapshot, signedIn: isSignedIn)
    }

    /// Changes whenever something a widget shows may have changed.
    private var widgetDataKey: String {
        let tiles = widgetEssentials.map { "\($0.id)|\($0.url)|\($0.title)" }.joined(separator: ",")
        let stamp = model.snapshot.fetchedAt.timeIntervalSince1970
        return "\(tiles)#\(isSignedIn)#\(model.snapshot.spaces.count)#\(stamp)"
    }

    /// Acts on a widget's tap, exactly once. Each one lands where the same
    /// action in the app leads.
    private func takeWidgetLink(_ link: WidgetLink?) {
        guard let link else { return }
        WhatsNewStore.noteLink()
        guard !isCovered else { return }
        onConsumeWidgetLink()
        searchAfterSheet = false
        switch link {
        case .search:
            // A closing sheet moves the keyboard, which would end a search
            // opened under it.
            if activeSheet != nil {
                searchAfterSheet = true
                activeSheet = nil
            } else {
                showSearch()
            }
        case .tabs:
            openPages.endPeek()
            resetPeekChrome()
            activeSheet = nil
            drawer.close()
            NotificationCenter.default.post(name: .taraShowTabSwitcher, object: nil)
        case .spaces:
            activeSheet = nil
            // The space last looked at, never the bookmarks page: the pager
            // keeps that space's index while the bookmarks show.
            if model.isShowingBookmarks {
                model.pagerMoved(to: model.selectedIndex)
            }
            drawer.open()
        case .bookmarks:
            if !isSignedIn || model.snapshot.spaces.isEmpty {
                activeSheet = .bookmarks
            } else {
                activeSheet = nil
                model.showBookmarks()
                drawer.open()
            }
        case .essentials:
            activeSheet = .account
        case .space(let id):
            activeSheet = nil
            if let index = model.snapshot.spaces.firstIndex(where: { $0.id == id }) {
                model.pagerMoved(to: index)
            } else {
                pendingWidgetSpaceID = id
            }
            drawer.open()
        case .open(let url):
            presentBrowser(url: url, title: nil)
        }
    }

    /// A new tab still waiting for its address is that search already.
    private func showSearch() {
        if let page = openPages.active?.model, page.opensWithSearch, !page.isPrivate {
            drawer.showRequestedPage()
        } else {
            openNewTab()
        }
    }

    /// Opens the link another app handed over, exactly once.
    private func takeIncomingLink(_ url: URL?) {
        guard let url else { return }
        WhatsNewStore.noteLink()
        guard !isCovered else { return }
        onConsumeIncomingLink(url)
        // A search still waiting for a sheet must not cover this page.
        searchAfterSheet = false
        presentBrowser(url: url, title: nil)
    }

    /// Opens a page in the browser and brings the browser back over the
    /// spaces. A sheet that is up goes first.
    /// The launch alone passes `animated: false`: nothing moves, the page is
    /// there. Any preview still up ends first, so no live preview is left
    /// hidden behind the browser; the preview's own "Open as page" has already
    /// taken it down, and this does nothing then.
    private func presentBrowser(
        url: URL?, title: String?, openedFromSpace: Bool = false, animated: Bool = true
    ) {
        openPages.endPeek()
        // The card's own fade state starts from nothing for the next peek.
        resetPeekChrome()
        // What's New comes only once: a launch that waited for the spaces opens
        // its page under it.
        if animated || activeSheet != .whatsNew { activeSheet = nil }
        openPage(url: url, title: title, openedFromSpace: openedFromSpace, animated: animated)
    }

    private func openPage(url: URL?, title: String?, openedFromSpace: Bool, animated: Bool = true) {
        prepareOpenPages()
        openPages.open(url: url, title: title, openedFromSpace: openedFromSpace)
        drawer.showRequestedPage(animated: animated)
    }

    private var miniBrowser: some View {
        MiniBrowserView(
            pages: openPages,
            space: model.activeSpace,
            allSpaces: model.snapshot.spaces,
            allowsNormalTabs: model.snapshot.normalTabsCapability.allowsNormalTabs,
            canSave: isSignedIn,
            essentials: SearchEssentialsStore.shared.tiles(snapshot: model.snapshot, signedIn: isSignedIn),
            onOpenSettings: { activeSheet = .account },
            startsInOverview: true,
            // On the drawer the browser never closes; it has nowhere to go.
            onDismiss: {}
        )
    }

    // MARK: States (shown until the first successful sync)

    /// The drawer's row to the bookmarks page. With a pager it jumps there;
    /// signed out or without spaces there is no pager, so the same page is
    /// presented as a sheet.
    private func bookmarksRow(scheme: ColorScheme) -> some View {
        Button {
            if !isSignedIn || model.snapshot.spaces.isEmpty {
                activeSheet = .bookmarks
            } else {
                withAnimation(.spring(response: 0.32, dampingFraction: 0.9)) {
                    model.showBookmarks()
                }
            }
        } label: {
            // The same row as a bookmark or tab row: a 28pt icon slot, the
            // title at row size, a chevron, and at least a 44pt target. The
            // old 13pt label read as a caption, not the way in.
            HStack(spacing: 12) {
                Image(systemName: "bookmark")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                    .frame(width: 28, height: 28)
                Text("bookmarks.title")
                    .zenFont(17, weight: .medium)
                    .foregroundStyle(Palette.ink(scheme))
                    .lineLimit(1)
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.3))
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 9)
            .frame(minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .frame(maxWidth: SpacesLayout.maxWidth)
        .accessibilityAddTraits(model.isShowingBookmarks ? [.isSelected] : [])
    }

    /// A quiet line between the content and the space switcher, shown only
    /// when a delete or a refresh over cached spaces failed. Sitting above the
    /// switcher keeps it out of the toolbar and it reads as part of the list.
    @ViewBuilder
    private func statusLine(scheme: ColorScheme) -> some View {
        if let deleteError = model.deleteError {
            Text(deleteError)
                .zenFont(12, weight: .medium, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                .multilineTextAlignment(.center)
                .padding(.horizontal, 20)
                .padding(.bottom, 2)
                .accessibilityAddTraits(.updatesFrequently)
        } else if model.loadError != nil, !model.reloading {
            Button {
                Task { await model.reload() }
            } label: {
                Text("home.refresh_failed")
                    .zenFont(12, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                    .padding(.horizontal, 20)
                    .padding(.vertical, 4)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
    }

    @ViewBuilder
    private func stateArea(scheme: ColorScheme) -> some View {
        if model.loading && model.loadError == nil {
            VStack(spacing: 14) {
                ProgressView()
                    .controlSize(.large)
                Text("spaces.connecting")
                    .zenFont(15, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))
            }
        } else if let loadError = model.loadError {
            VStack(spacing: 16) {
                Image(systemName: "exclamationmark.triangle")
                    .font(.system(size: 30, weight: .medium))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.35))
                Text(loadError)
                    .zenFont(15, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 32)
                Button { Task { await model.reload() } } label: {
                    Label(String(localized: "spaces.retry"), systemImage: "arrow.clockwise")
                        .zenFont(16, weight: .semibold, design: .rounded)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 12)
                        .modifier(DomedFill(shape: Capsule(), scheme: scheme))
                        .glassRimCapsule()
                        .foregroundStyle(Palette.ink(scheme))
                }
                .buttonStyle(LiquidPressButtonStyle())
            }
        }
    }

    // MARK: - Signed out: the same home with the account's content sketched

    /// The signed-in layout with the account's content as a skeleton: six
    /// essentials and four tab rows, then the sign-in prompt where the rest
    /// of the space would be. The space switcher is left out, since it does
    /// not work without an account.
    @ViewBuilder
    private func signedOutHome(scheme: ColorScheme) -> some View {
        if verticalSizeClass == .compact {
            // Sideways an iPhone has not the height the sketch needs: it and
            // the four rows would push the sign-in step under the bottom edge.
            // The prompt stands alone, in the middle, and still scrolls when
            // the type is large.
            GeometryReader { proxy in
                ScrollView(.vertical, showsIndicators: false) {
                    signInPrompt(scheme: scheme)
                        .padding(.vertical, 12)
                        .frame(maxWidth: .infinity)
                        .frame(minHeight: proxy.size.height)
                }
            }
        } else {
            SignedOutEssentialsSkeleton(
                columns: model.essentialsColumns.columnCount(forItemCount: SignedOutEssentialsSkeleton.tileCount),
                scheme: scheme
            )
            // The real grid's place on the screen, with its own air.
            .padding(.top, 4)
            .padding(.bottom, 6)

            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: 0) {
                    SignedOutTabsSkeleton(scheme: scheme)

                    signInPrompt(scheme: scheme)
                        .padding(.top, 28)
                        .padding(.bottom, 18)
                }
                .frame(maxWidth: .infinity)
            }
        }
    }

    /// The prompt under the skeleton rows: one line of title, a short pill
    /// button and the help link, centred and each narrower than the last, so
    /// the three read as one quiet step down instead of three equal blocks.
    /// The title keeps the hidden demo unlock.
    private func signInPrompt(scheme: ColorScheme) -> some View {
        VStack(spacing: 0) {
            Text("signedout.title")
                .zenFont(22, weight: .bold, design: .rounded)
                .tracking(-0.3)
                .foregroundStyle(Palette.ink(scheme))
                .fixedSize(horizontal: false, vertical: true)
                .contentShape(Rectangle())
                .onTapGesture { onDemoTap() }
                .accessibilityAddTraits(.isHeader)

            if let sessionNotice {
                Text(sessionNotice)
                    .zenFont(15, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 6)
            }

            Button { onPresentSignIn() } label: {
                Text("signedout.sign_in")
                    .zenFont(15, weight: .semibold, design: .rounded)
                    .lineLimit(1)
                    .padding(.horizontal, 22)
                    .padding(.vertical, 11)
                    .foregroundStyle(Palette.onInk(scheme))
                    .modifier(DomedFill(shape: Capsule(), scheme: scheme, fill: Palette.ink(scheme)))
                    .contentShape(Capsule())
            }
            .buttonStyle(LiquidPressButtonStyle())
            .padding(.top, 16)

            Button { onPresentSignInHelp() } label: {
                Text("signin.help.link")
                    .zenFont(15, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                    .padding(.vertical, 10)
                    .padding(.horizontal, 12)
                    .contentShape(Rectangle())
            }
            .buttonStyle(PressedButtonStyle())
            .padding(.top, 4)

            // The first screen names Zen, so it says up front that the app
            // is not Zen's own.
            Text("affiliation.disclaimer \(AppBrand.name)")
                .zenFont(12, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 6)
        }
        .multilineTextAlignment(.center)
        .padding(.horizontal, 20)
        .frame(maxWidth: .infinity)
    }
}

// MARK: - Background that melts with the swipe

/// The spaces screen's background, mixed at the pager's live position. Reading
/// the position here, and nowhere else in this file, keeps a moving finger from
/// rebuilding the pages or the browser: only this layer follows it.
private struct SpaceBlendBackground: View {
    let spaces: [ZenSpace]
    let swipe: SpaceSwipeState
    let systemScheme: ColorScheme
    let darkenDots: Bool

    var body: some View {
        if swipe.position < 0, let first = spaces.first {
            // The bookmarks page before the first space: the app's own neutral
            // surface (a page, not a bare sheet of paper: the dark tone is the
            // one the rest of the app's pages use), melting into the first
            // space's theme as the finger pulls that page in.
            let neutral = SpaceBackgroundSide(
                theme: nil,
                scheme: systemScheme,
                darkenDots: darkenDots,
                paper: Palette.backgroundValue(systemScheme)
            )
            let side = SpaceBackgroundSide(
                theme: first.theme,
                scheme: SpaceBackgroundBlend.tone(of: first, system: systemScheme),
                darkenDots: darkenDots
            )
            let blend = SpaceBackgroundBlend.between(
                neutral,
                side,
                fraction: min(max(swipe.position + 1, 0), 1)
            )
            ZenSpaceGradientBackground(blend: blend, darkenDots: darkenDots)
        } else if let blend = SpaceBackgroundBlend.at(
            position: swipe.position,
            spaces: spaces,
            systemScheme: systemScheme,
            darkenDots: darkenDots
        ) {
            ZenSpaceGradientBackground(blend: blend, darkenDots: darkenDots)
        } else {
            // No spaces: the plain paper, as before.
            ZenSpaceGradientBackground(theme: nil, scheme: systemScheme, darkenDots: darkenDots)
        }
    }
}

// MARK: - Signed-out placeholders

/// Six rounded tiles where the essentials grid is, drawn with the grid's own
/// metrics. Decoration: hidden from VoiceOver, never tappable.
private struct SignedOutEssentialsSkeleton: View {
    static let tileCount = 6

    let columns: Int
    let scheme: ColorScheme

    private var rows: Int {
        let perRow = max(1, columns)
        return (Self.tileCount + perRow - 1) / perRow
    }

    var body: some View {
        VStack(spacing: 10) {
            ForEach(0..<rows, id: \.self) { row in
                HStack(spacing: 10) {
                    // A short last row stretches, like the real grid's.
                    ForEach(0..<min(max(1, columns), Self.tileCount - row * max(1, columns)), id: \.self) { _ in
                        RoundedRectangle(cornerRadius: Palette.liftCornerRadius, style: .continuous)
                            .fill(Palette.lift(scheme))
                            .frame(maxWidth: .infinity)
                            .frame(height: 54)
                            .glassRim(cornerRadius: Palette.liftCornerRadius)
                    }
                }
            }
        }
        .padding(.horizontal, 20)
        .skeletonShimmer()
        .accessibilityHidden(true)
        .allowsHitTesting(false)
    }
}

/// Placeholder rows in the shape of pinned tabs: a favicon-sized square and a
/// title-sized bar. Decoration only.
private struct SignedOutTabsSkeleton: View {
    let scheme: ColorScheme

    var body: some View {
        VStack(spacing: 0) {
            tabRow(titleWidth: 168)
            tabRow(titleWidth: 112)
            tabRow(titleWidth: 196)
            tabRow(titleWidth: 136)
        }
        .skeletonShimmer()
        .accessibilityHidden(true)
        .allowsHitTesting(false)
    }

    private func tabRow(titleWidth: CGFloat) -> some View {
        HStack(spacing: 12) {
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .fill(Palette.lift(scheme))
                .frame(width: 28, height: 28)
                .glassRim(cornerRadius: 8)
            RoundedRectangle(cornerRadius: 5, style: .continuous)
                .fill(Palette.ink(scheme).opacity(0.1))
                .frame(width: titleWidth, height: 11)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 9)
    }
}

/// A very slow breath on the placeholder shapes. Reduce Motion keeps them
/// still; the skeletons hide themselves from VoiceOver.
private struct SkeletonShimmer: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var bright = false

    func body(content: Content) -> some View {
        // The endless animation is scoped to the opacity alone. Attached to
        // the whole view, it also took up a size or position change made in
        // the same update (the skeleton appearing while the screen turned) and
        // swung the tiles back and forth forever.
        content
            .animation(reduceMotion ? nil : .easeInOut(duration: 2.8).repeatForever(autoreverses: true)) {
                $0.opacity(reduceMotion ? 1 : (bright ? 1 : 0.72))
            }
            .onAppear {
                guard !reduceMotion else { return }
                bright = true
            }
    }
}

private extension View {
    func skeletonShimmer() -> some View {
        modifier(SkeletonShimmer())
    }
}

extension Notification.Name {
    static let zenCompanionSignedOut = Notification.Name("zenCompanionSignedOut")
}

// MARK: - Pinned folder block (Collapsible with distinct open/closed icons)

struct FolderBlock: View {
    let folder: ZenFolder
    let scheme: ColorScheme
    var onOpenTab: (ZenTab) -> Void = { _ in }
    var onDeleteTab: (String) async -> Void = { _ in }
    var onRenameTab: (String, String) async -> Void = { _, _ in }
    var onMoveTab: (String, String?) async -> Void = { _, _ in }
    var moveSpace: ZenSpace? = nil
    /// True when rendered inside another folder's expanded content. The
    /// parent already applies the level indent via `.padding(.leading, 20)`,
    /// so a nested block must not add its own horizontal padding — otherwise
    /// sub-folders sit 20pt further right than sibling tabs on the same level
    /// (Android parity: nested FolderBlocks get no extra padding).
    var isNested: Bool = false

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var isExpanded = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button {
                AppServices.haptics.selectionChanged()
                // Critically damped: an underdamped spring carried the rows
                // past their place and back, and the header seemed to shake.
                withAnimation(.spring(response: 0.35, dampingFraction: 1)) {
                    isExpanded.toggle()
                }
            } label: {
                HStack(spacing: 12) {
                    folderIconView

                    Text(folder.name.isEmpty ? String(localized: "tabs.folder") : folder.name)
                        .zenFont(17, weight: .bold)
                        .foregroundStyle(Palette.ink(scheme))
                        .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)

                    Spacer(minLength: 0)
                }
                .padding(.vertical, 9)
                .contentShape(Rectangle())
            }
            .buttonStyle(PressedButtonStyle())

            if isExpanded {
                if let live = folder.live,
                   let source = live.sourceURL,
                   folder.tabs.isEmpty,
                   folder.subfolders?.isEmpty ?? true {
                    liveFolderSource(source, type: live.type)
                        .padding(.leading, isNested ? 0 : 20)
                        .transition(.opacity)
                }
                ForEach(folder.tabs) { tab in
                    TabRow(
                        tab: tab,
                        scheme: scheme,
                        deletable: true,
                        currentFolderId: folder.id,
                        moveSpace: moveSpace,
                        onOpen: { onOpenTab(tab) },
                        onDelete: { await onDeleteTab(tab.id) },
                        onRename: { label in await onRenameTab(tab.id, label) },
                        onMove: { folderId in await onMoveTab(tab.id, folderId) }
                    )
                    .padding(.leading, 20)
                    .transition(.opacity)
                }
                ForEach(folder.subfolders ?? []) { subfolder in
                    FolderBlock(
                        folder: subfolder,
                        scheme: scheme,
                        onOpenTab: onOpenTab,
                        onDeleteTab: onDeleteTab,
                        onRenameTab: onRenameTab,
                        onMoveTab: onMoveTab,
                        moveSpace: moveSpace,
                        isNested: true
                    )
                    .padding(.leading, 20)
                    .transition(.opacity)
                }
            }
        }
        .padding(.horizontal, isNested ? 0 : 20)
    }

    @ViewBuilder
    private var folderIconView: some View {
        // The folder silhouette is always the row's icon; a user-chosen icon
        // renders inside it, exactly like Zen Desktop's folder SVG. Replacing
        // the silhouette made folders indistinguishable from tabs.
        ZenFolderSidebarIcon(
            isExpanded: isExpanded,
            scheme: scheme,
            userIcon: userIcon
        )
        .frame(width: 28, height: 28)
    }

    /// The folder's user icon, nil for "no icon" and the plain folder emojis
    /// older records may carry (raw or inside Zen's emoji SVG).
    private var userIcon: String? {
        ZenIconDecoder.folderFlapIcon(folder.icon)
    }

    /// Zen syncs only a live folder's provider configuration, never the items it
    /// generates. When the folder is empty (the normal case on mobile), the
    /// expanded body offers the configured source instead of looking broken.
    private func liveFolderSource(_ source: String, type: String?) -> some View {
        let url = URL(string: source)
        let label = providerLabel(type)
        return Button {
            onOpenTab(ZenTab(id: "live-source-\(folder.id)", url: source, title: label))
        } label: {
            HStack(spacing: 10) {
                Image(systemName: "link")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                VStack(alignment: .leading, spacing: 1) {
                    Text(label)
                        .zenFont(13, weight: .semibold, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                    Text(sourceDisplay(url))
                        .zenFont(11, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.3))
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(
                Palette.lift(scheme),
                in: RoundedRectangle(cornerRadius: 10, style: .continuous)
            )
            .contentShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .buttonStyle(PressedButtonStyle())
        .accessibilityLabel(Text(label))
        .accessibilityValue(Text(sourceDisplay(url)))
    }

    /// Provider label for the source row; unknown ids fall back to a neutral
    /// label rather than exposing the raw id.
    private func providerLabel(_ type: String?) -> String {
        switch type {
        case "rss": return String(localized: "folder.live.rss")
        case "github": return String(localized: "folder.live.github")
        default: return String(localized: "folder.live.other")
        }
    }

    /// Host plus path, so `github.com/pulls` stays readable without the scheme.
    private func sourceDisplay(_ url: URL?) -> String {
        guard let url, let host = url.host, !host.isEmpty else {
            return url?.absoluteString ?? ""
        }
        let path = url.path
        return path.isEmpty || path == "/" ? host : host + path
    }
}

/// How wide the spaces screen's content gets. On a wide display (iPad, the
/// open iPhone Duo) tabs, essentials, switcher and toolbar keep to a centred
/// column as wide as the mini-browser's bar; only the background reaches the
/// edges. Phones are narrower than this, so nothing changes there.
enum SpacesLayout {
    static let maxWidth: CGFloat = MiniBrowserChromeMetrics.maxWidth
}
