import SwiftUI

extension EnvironmentValues {
    /// Overrides the chrome's ink: a private page's dark chrome uses the
    /// system's white, not the app's warm paper tone.
    @Entry var browserInk: Color?
    /// The corner of the page menu's cards and tiles. The menu's own sheet
    /// sets it to sit concentric with the sheet's corner.
    @Entry var menuCardRadius: CGFloat = 20
}

/// How tall the floating chrome is. One source of truth: the rows draw with
/// these values and the page keeps exactly this much clear at the bottom
/// (`MiniBrowserWebView.obscuredContentInsets`), so the two cannot drift.
enum MiniBrowserChromeMetrics {
    /// The navigation bar row (back, address, reload).
    static let navBarHeight: CGFloat = 44
    /// Air between the navigation bar and the dock.
    static let rowSpacing: CGFloat = 8
    /// The dock row. The side buttons are square at this size.
    static let dockHeight: CGFloat = 44
    /// The menu's nav row in minimal mode: a touch taller than the bar
    /// itself, so the pill has the air the rows around it have.
    static let menuNavBarHeight: CGFloat = 50
    /// How far the menu's rows reach past the nav row's glass: the pill sits
    /// a little narrower than the options, so it reads as its own row.
    static let menuNavBarSpread: CGFloat = 2
    /// The same row over the overview, where the buttons are all there is.
    static let overviewDockHeight: CGFloat = 48
    /// How much further up the dock sits over the overview.
    static let overviewDockLift: CGFloat = 16
    /// The pill the address bar shrinks into while the page scrolls down
    /// (two-row layout only): just the domain, small, as in Safari.
    static let minimizedBarHeight: CGFloat = 36
    /// Air on each side of the domain inside that pill.
    static let minimizedBarPadding: CGFloat = 16
    /// How far the pill's touch area reaches past its glass on each side
    /// (three quarters of it above and below): 36pt of pill becomes a 60pt
    /// target.
    static let minimizedHitOutset: CGFloat = 16
    /// In minimal mode the dock's swipes start this far above its glass too:
    /// the thumb reaches for where the top bar would be.
    static let dockSwipeReach: CGFloat = 24

    /// The minimized pill sits lower than the full chrome, just above the
    /// home indicator: it reaches into the safe area, leaving the indicator
    /// its own strip.
    static func minimizedBottomPadding(safeBottom: CGFloat) -> CGFloat {
        max(10, safeBottom - 17)
    }

    /// The widest the chrome gets. Wider than any iPhone, narrower than the
    /// open iPhone Duo held upright, so on iPad and the Duo it stays a bar
    /// rather than a strip across the screen.
    static let maxWidth: CGFloat = 560
    /// Air above the first row of the search sheet, inside its glass.
    static let searchSheetTopInset: CGFloat = 14
    /// The search sheet's round top while it holds rows or essentials.
    static let searchSheetCornerRadius: CGFloat = 44
    /// The page menu as a sheet on iPhone: the inset of its content from the
    /// sheet's sides, from its top edge, and above the navigation row.
    static let menuSheetSideInset: CGFloat = 16
    static let menuSheetTopInset: CGFloat = 20
    static let menuSheetNavSpacing: CGFloat = 16
    /// Every row of the page menu and Site Settings: the air above and below
    /// its text, and the height of a one-line row. A row with a second line
    /// grows by that line and keeps the same air.
    static let menuRowTextInset: CGFloat = 12
    static let menuRowMinHeight: CGFloat = 44
    /// The sheet's cards: its top corner less the inset, so the first card
    /// is concentric with it, and every other card takes the same corner.
    static let menuSheetCardRadius: CGFloat = 26
    /// On iPhone the page menu is a system sheet: it opens, drags and closes
    /// the way every sheet does. iPad keeps the panel over the bar, where a
    /// sheet would be a form in the middle of the screen.
    @MainActor static var menuInSheet: Bool { UIDevice.current.userInterfaceIdiom == .phone }

    /// How far the address sheet runs past the bar on each side to reach the
    /// window's edges: the bar's own margin upright, and the sensor housing's
    /// side insets too when the phone lies sideways, where the sheet covers
    /// them as the keyboard does.
    struct SheetReach: Equatable {
        var leading: CGFloat
        var trailing: CGFloat
    }

    /// Nothing measured yet (or a bar already against both edges) reaches
    /// nowhere, so the sheet is never narrower than the bar it sits under.
    static func sheetReach(barFrame: CGRect, windowWidth: CGFloat) -> SheetReach {
        guard windowWidth > 0, barFrame.width > 0 else { return SheetReach(leading: 0, trailing: 0) }
        return SheetReach(
            leading: max(0, barFrame.minX),
            trailing: max(0, windowWidth - barFrame.maxX)
        )
    }

    /// The width the address sheet has to span. The whole window when the
    /// browser is the window's safe-area content: sideways on an iPhone the
    /// pane is a strip narrower than the window, and the sheet reaches the
    /// glass on both sides. Any other pane (a sheet narrower than the window)
    /// keeps its own width, so the sheet never spills past it.
    static func sheetWindowWidth(pane: CGRect, windowWidth: CGFloat) -> CGFloat {
        guard pane.width > 0, windowWidth > 0, windowWidth >= pane.width else { return pane.width }
        let centred = abs((windowWidth - pane.width) / 2 - pane.minX) <= 1
        return centred ? windowWidth : pane.width
    }

    /// Dock bottom to navigation bar top.
    static var height: CGFloat { height(minimal: false) }

    /// Dock bottom to the top of the chrome on screen. Minimal mode shows the
    /// dock alone, so the navigation bar's row and the air above it are gone.
    static func height(minimal: Bool) -> CGFloat {
        minimal ? dockHeight : navBarHeight + rowSpacing + dockHeight
    }

    /// Screen bottom to navigation bar top, given the bar's bottom padding.
    static func height(above bottomPadding: CGFloat) -> CGFloat {
        height(minimal: false, above: bottomPadding)
    }

    /// The same, with the chrome on screen now.
    static func height(minimal: Bool, above bottomPadding: CGFloat) -> CGFloat {
        bottomPadding + height(minimal: minimal)
    }

    /// Air a toast keeps above the chrome's top edge.
    static let toastAir: CGFloat = 16
    /// Where a toast sits over the two-row chrome. Kept at its old fixed value
    /// so the normal chrome does not move.
    static let toastLift: CGFloat = 132

    /// How far a toast or pill sits above the screen bottom: over the dock
    /// alone in minimal mode, at its old fixed height otherwise.
    static func toastLift(minimal: Bool, bottomPadding: CGFloat) -> CGFloat {
        guard minimal else { return toastLift }
        return bottomPadding + height(minimal: true) + toastAir
    }
}

/// How a pull upwards on the address bar ended.
struct PagePullEnd {
    let translation: CGSize
    /// Points per second; negative is upwards.
    let velocity: CGFloat
    /// A system gesture or a call took the finger away.
    let cancelled: Bool
}

/// What a drag on the chrome means: nothing yet, a sideways page switch, or a
/// pull upwards to the pages. The top bar reads both, and so does the dock in
/// minimal mode, where it is the whole chrome.
enum BrowserChromeDrag: Equatable {
    case none
    case sideways
    case up
}

/// The chrome's drag classification, kept apart from the gesture so the top
/// bar and the dock read a finger the same way.
enum BrowserChromeGestures {
    /// The bar keeps its old minimum, so a tap is not swallowed by a drag.
    static let minimumDistance: CGFloat = 10
    /// Sideways needs to lead clearly, or a slightly slanted tap becomes a swipe.
    static let sidewaysRatio: CGFloat = 1.2

    static func classify(_ translation: CGSize, allowsUp: Bool) -> BrowserChromeDrag {
        let width = abs(translation.width)
        let height = abs(translation.height)
        if allowsUp, translation.height < 0, height > width {
            return .up
        }
        if width > height * sidewaysRatio {
            return .sideways
        }
        return .none
    }
}

/// Bottom browser chrome: two rows of floating Liquid Glass, bottom to top.
///
///   [pages] [+] [⋯]    the dock: the open pages, a new page, the page menu
///   [history] [+] [spaces]  the same dock over the overview: history, a new
///                           page and the way to the spaces
///   [navigation bar]   the full-width address bar, handed in as `navBar`
///   [menu panel]       only while the page menu is open: it grows above the bar
///
/// Minimal mode (`hidesTopBar`) drops the navigation bar and shows the dock
/// alone; the bar's controls move to the menu's last row and its swipe to the
/// dock. Nothing spans the screen edge to edge and nothing has a hard edge:
/// the page stays visible behind the glass.
struct MiniBrowserChrome<NavBar: View>: View {
    var model: MiniBrowserModel
    var pages: OpenPagesStore
    let space: ZenSpace
    let allSpaces: [ZenSpace]
    /// Whether saving into a space is offered. Signed out the pin tile and its
    /// saved-to row are gone, and the row of page tools closes up.
    var canSave = true
    /// Closes the mini-browser. The dock's middle control used to be a
    /// placeholder; it is the way out now that there is no sheet to swipe down.
    var onClose: () -> Void
    /// While the address is being typed the bar rides on the keyboard, and the
    /// dock would only sit under the keys: it is dropped then.
    var addressEditing = false
    /// A tapped suggestion goes through the same submit path as typed text.
    var onPickSuggestion: (String) -> Void
    /// The row that acts on what was typed opens it the way Return does.
    var onPickAddress: (String) -> Void = { _ in }
    /// A page from the history, picked from the list.
    var onPickVisit: (BrowserVisit) -> Void
    /// Opens the overview of the open pages.
    var onOpenPages: () -> Void
    /// The overview is up. The dock stays in place and its outer controls turn
    /// into the overview's: one set of buttons, never two stacked on each other.
    var overviewShown = false
    /// Whether the page menu offers "Send to Device": signed in, on a web
    /// page, never in private browsing.
    var canSendToDevice = false
    var onSendToDevice: () -> Void = {}
    /// Whether a page is open behind the overview, so there is a browser to leave.
    var onNewPage: () -> Void = {}
    /// Opens the browser's own history from the overview.
    var onOpenHistory: () -> Void = {}
    /// Opens the list of downloads from the page menu.
    var onOpenDownloads: () -> Void = {}
    var onCloseAll: () -> Void = {}
    /// Opens or closes the page menu from the dock's ellipsis.
    var onToggleMenu: () -> Void = {}
    /// The top bar is away (minimal mode on a page): the dock alone stays,
    /// the menu ends with the navigation row and the dock swipes pages.
    var hidesTopBar = false
    /// Scrolled away in the two-row layout: the dock leaves and the address
    /// bar (drawn by `navBar`) shrinks into a small pill.
    var minimized = false
    /// The pill was tapped open: the dock fades in under the bar once it has
    /// grown, instead of rising with it as on a scroll up.
    var expandsFromTap = false
    /// Starts editing the address, from the menu's navigation row.
    var onBeginAddressEdit: () -> Void = {}
    /// Gives the address field the keyboard if editing is on but the field
    /// is not focused: a field cannot take it while a sheet is still up.
    var onFocusAddress: () -> Void = {}
    /// Back with nothing left to go back to, on a page a link opened.
    var onReturnToOpener: () -> Void = {}
    /// A sideways swipe on the dock: the page follows, the dock stays still.
    var onSwipeStart: () -> Void = {}
    var onSwipeMove: (CGFloat) -> Void = { _ in }
    var onSwipeEnd: (PageSwipeEnd) -> Void = { _ in }
    /// A pull up on the dock in minimal mode: the top bar's gesture to the
    /// pages, with the page following the finger.
    var onDockPullStart: () -> Void = {}
    var onDockPullChange: (CGSize) -> Void = { _ in }
    var onDockPullEnd: (PagePullEnd) -> Void = { _ in }
    /// A pull up on the menu sheet's address bar: the page follows the finger
    /// as from the top bar, with the sheet out of sight but still up.
    var onSheetPullStart: () -> Void = {}
    var onSheetPullChange: (CGSize) -> Void = { _ in }
    var onSheetPullEnd: (PagePullEnd) -> Void = { _ in }
    /// The navigation bar. It stays in place while the menu grows above it.
    @ViewBuilder var navBar: () -> NavBar
    /// The address sheet's width: the window's, so it reaches both edges even
    /// where the bar sits inside the safe area's side insets.
    var screenWidth: CGFloat = 0
    /// The essentials row of the search layer, already resolved from its
    /// source. Empty when the row is off or the source has none.
    var essentials: [SearchEssential] = []

    @Environment(\.colorScheme) private var scheme
    @Environment(\.browserInk) private var inkOverride
    /// The app's ink, or the system's white on a private page.
    private var ink: Color { inkOverride ?? Palette.ink(scheme) }
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.spacesDrawer) private var spacesDrawer
    @State private var copied = false
    /// What the menu leaves to do once its sheet is gone: a sheet or the
    /// find bar cannot come up while the menu's sheet still is.
    @State private var afterMenuSheet: (() -> Void)?
    /// The bookmark sheet, open over the page.
    @State private var bookmarkDraft: MiniBrowserModel.BookmarkDraft?
    /// The sheet's two pages, measured, so the sheet is exactly the height
    /// of the one on screen. Keyed by whether it is Site Settings.
    @State private var menuSheetPageHeights: [Bool: CGFloat] = [:]
    /// The sheet's detent, and the heights it may sit at. Normally that is
    /// one; while the sheet moves from one page's height to the other it
    /// holds both, because the system only animates a sheet between detents
    /// it already has.
    @State private var menuSheetDetent: PresentationDetent = .medium
    @State private var menuSheetDetents: Set<PresentationDetent> = [.medium]
    @State private var menuSheetResize = 0
    /// The spaces are open over the browser. An explicit `accessibilityHidden`
    /// overrides one from further out, so each one here folds this in.
    private var coveredByDrawer: Bool { spacesDrawer?.isOpen == true }
    /// Where the suggestions and the bar sit on screen.
    @State private var sheetFrame: CGRect = .zero
    @State private var copyGeneration = 0
    /// The menu's navigation row, measured so its domain is laid out the same
    /// way as the top bar's.
    @State private var menuNavigationWidth: CGFloat = 0
    /// A sideways swipe on the dock is under way, and how the last one pointed.
    @State private var dockSwiping = false
    @State private var dockSwipeDirection: CGFloat = 1
    /// Where the finger was lost, so an interrupted swipe still settles.
    @GestureState private var dockFingerDown = false
    @State private var dockSwipeLetGo = false
    /// A pull upwards on the dock is under way, and where it took over.
    @State private var dockPulling = false
    @State private var dockPullOrigin: CGSize = .zero
    /// The dock's width: the threshold for a committed swipe.
    @State private var dockWidth: CGFloat = 0
    /// The finger is dragging on the menu sheet's row, any way: the address
    /// under it must not open when it lifts.
    @State private var sheetBarDragging = false
    /// The row is pulling the page up to the pages. The sheet is out of
    /// sight meanwhile, so the page under it is what the finger moves.
    @State private var sheetBarPulling = false
    /// Where the pull took over, so the page does not jump by the distance
    /// the gesture needed to recognise itself.
    @State private var sheetBarPullOrigin: CGSize = .zero
    /// Resets however the drag ends: a system gesture or a call ends it
    /// without `onEnded`, and the page must not stay where it was left.
    @GestureState private var sheetBarFingerDown = false
    @State private var sheetBarLetGo = false

    private var controlSide: CGFloat {
        overviewShown ? MiniBrowserChromeMetrics.overviewDockHeight : MiniBrowserChromeMetrics.dockHeight
    }
    /// The glyphs grow with their buttons.
    private var glyphSize: CGFloat { overviewShown ? 19 : 18 }
    /// Menu tiles keep the app's own tile corner.

    private var motion: Animation {
        reduceMotion ? .easeOut(duration: 0.12) : .spring(response: 0.24, dampingFraction: 0.82)
    }

    /// The suggestion list's motion: short and ease-out, with no bounce, so a
    /// row arriving does not kick the panel. Reduce Motion keeps a quicker
    /// fade and drops the travel.
    private var suggestionMotion: Animation {
        reduceMotion ? .easeOut(duration: 0.12) : .easeOut(duration: 0.26)
    }

    private var menuOpen: Bool { model.menuExpanded }

    /// The sheet is up for as long as the address is edited. Without
    /// suggestions it folds down to the bar.
    private var showsSuggestions: Bool { addressEditing }
    /// Air above the first suggestion, inside the sheet.
    static var suggestionTopInset: CGFloat { MiniBrowserChromeMetrics.searchSheetTopInset }
    /// How far the sheet runs on below the bar: past the keyboard and off the
    /// screen, so it never shows a bottom edge.
    static var sheetRunout: CGFloat { 700 }
    /// A sheet's round top, well past the keyboard's own corners. Folded
    /// down to the bar it rounds less (concentric with the bar: its 22pt end
    /// plus the 14pt inset), and opens to the full curve in the same move as
    /// the list.
    private var sheetCornerRadius: CGFloat { model.suggestionRows.isEmpty && !showsEssentials ? 36 : MiniBrowserChromeMetrics.searchSheetCornerRadius }

    /// The essentials take the place of the suggestions while nothing has been
    /// typed: the field is empty, or still holds the page's own address. The
    /// first keystroke hands the space to the suggestions. A private page
    /// shows none: they belong to the normal profile.
    private var showsEssentials: Bool {
        addressEditing && !essentials.isEmpty && !model.isPrivate && addressUntyped
    }

    private var addressUntyped: Bool {
        let text = model.addressText.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty { return true }
        // The editor opens on the effective address (see
        // `prepareAddressForEditing`); the page's own one counts as well.
        return text == model.effectiveURL?.absoluteString
            || text == model.pageURL?.absoluteString
            || text == model.failedURL?.absoluteString
    }

    /// The essentials store, read here so the menu's tile and the search
    /// layer follow the settings page live.
    private var essentialsStore: SearchEssentialsStore { .shared }

    /// The page menu offers "Add to Essentials": the row is on and shows the
    /// custom set, and this is a normal page with a web address.
    private var offersAddToEssentials: Bool {
        essentialsStore.acceptsAdditions(signedIn: canSave)
            && !model.isPrivate
            && model.pageError == nil
            && isWebAddress(model.pageURL)
    }

    private func isWebAddress(_ url: URL?) -> Bool {
        guard let scheme = url?.scheme?.lowercased() else { return false }
        return scheme == "http" || scheme == "https"
    }

    /// The glass the suggestions and the bar sit on. The bar keeps its own
    /// glass on top.
    private var suggestionGlass: some View {
        SearchSheetGlass(cornerRadius: sheetCornerRadius)
    }

    var body: some View {
        VStack(spacing: MiniBrowserChromeMetrics.rowSpacing) {
            if menuOpen, !MiniBrowserChromeMetrics.menuInSheet {
                // The menu opens from the bar under the thumb, so when it has
                // to scroll (an iPhone held sideways) it starts at the bottom.
                ScrollsWhenTall(anchor: .bottom) {
                    menuPanel
                        .frame(maxWidth: .infinity)
                }
                .floatingGlassPanel(cornerRadius: 26)
                    // Grows out of the bar it sits on: quick, and with enough
                    // travel to read as a card unfolding rather than a fade.
                    .transition(
                        .asymmetric(
                            insertion: .scale(scale: 0.88, anchor: .bottom)
                                .combined(with: .opacity),
                            removal: .opacity
                                .combined(with: .scale(scale: 0.95, anchor: .bottom))
                        )
                    )
            }

            // Only while the address field is open. The suggestions and the
            // bar sit on one sheet of glass that runs from edge to edge and on
            // under the keyboard. The bar keeps its place in the tree, so the
            // field never loses the keyboard.
            if !hidesTopBar {
                VStack(spacing: 4) {
                    if showsEssentials {
                        ScrollsWhenTall(anchor: .bottom) {
                            essentialsRow
                                .frame(maxWidth: .infinity)
                        }
                        .scrollDismissesKeyboard(.never)
                        .transition(.opacity)
                    } else if addressEditing, !model.suggestionRows.isEmpty {
                        // The best match is the top row: a list that has to scroll
                        // shows it first, and scrolling never drops the keyboard.
                        // On an iPhone held sideways the screen is shorter than the
                        // list, so it scrolls there instead of running off the top.
                        ScrollsWhenTall(anchor: .top) {
                            suggestionList
                                .frame(maxWidth: .infinity)
                        }
                        .scrollDismissesKeyboard(.never)
                        .transition(.opacity)
                    }

                    navBar()
                        .opacity(overviewShown ? 0 : 1)
                        .allowsHitTesting(!overviewShown)
                        .accessibilityHidden(overviewShown || coveredByDrawer)
                }
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { sheetFrame = $0 }
                .background {
                    if showsSuggestions {
                        // A sheet from edge to edge that runs on under the
                        // keyboard, so the keyboard sits in it like in a system
                        // sheet instead of the list floating above the keys.
                        let reach = MiniBrowserChromeMetrics.sheetReach(
                            barFrame: sheetFrame, windowWidth: screenWidth
                        )
                        suggestionGlass
                            .padding(.top, -Self.suggestionTopInset)
                            .padding(.leading, -reach.leading)
                            .padding(.trailing, -reach.trailing)
                            .padding(.bottom, -Self.sheetRunout)
                            .transition(.opacity)
                    }
                }
            }

            if !addressEditing, !minimized {
                dockRow
                    // Sinks and fades under the bar that shrinks into its place.
                    .transition(dockTransition)
            }
        }
        // No `GlassEffectContainer` around the chrome on purpose. A container
        // merges neighbouring glass into one effect, so as soon as the menu or
        // the suggestion list grows in, the bar and dock that were already on
        // screen change their look. Each control keeps its own `.glassEffect`
        // so the chrome looks the same whatever is open.
        .onChange(of: model.addressText) { _, _ in
            model.refreshSuggestions(isEditing: addressEditing)
        }
        .onChange(of: addressEditing) { _, editing in
            model.refreshSuggestions(isEditing: editing)
        }
        .sheet(isPresented: menuSheetShown, onDismiss: runAfterMenuSheet) {
            menuSheet
        }
        .sheet(item: $bookmarkDraft) { draft in
            BrowserBookmarkSheet(draft: draft, model: model, scheme: scheme)
        }
        // A private page that locks takes its bookmark sheet along: its
        // title and address stay under the cover.
        .onReceive(NotificationCenter.default.publisher(for: PrivateTabLock.didLock)) { _ in
            if PrivateTabLock.shared.isLocked(page: model.privateLockID) { bookmarkDraft = nil }
        }
        .animation(motion, value: overviewShown)
        .animation(motion, value: model.menuExpanded)
        .animation(motion, value: model.menuSiteSettings)
        // The list arrives on its own, so its own motion is what carries it:
        // the column's height and the rows' opacity together.
        .animation(suggestionMotion, value: model.suggestionRows)
        .animation(suggestionMotion, value: showsEssentials)
        // Chrome, not content: the rows have fixed 44pt metrics, so type stops
        // at the first accessibility size instead of overflowing the bar.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        // The chrome is drawn for the page on screen, and only for it, so its
        // own appearance — and a switch of tabs — is what tells a page it is
        // the one in front now.
        .onChange(of: ObjectIdentifier(model), initial: true) {
            model.pageDidBecomeActive()
        }
    }

    // MARK: - Dock

    private var dockTransition: AnyTransition {
        let slide = AnyTransition.opacity.combined(with: .scale(scale: 0.85, anchor: .bottom))
        guard expandsFromTap, !reduceMotion else { return slide }
        return .asymmetric(
            insertion: .opacity.animation(.easeOut(duration: 0.22).delay(0.1)),
            removal: slide
        )
    }

    /// The loading pill over the dock in minimal mode, and its gap to it.
    private static var loadingPillHeight: CGFloat { 6 }
    private static var loadingPillGap: CGFloat { 8 }

    /// The dock: the open pages, a new page and the page menu. In minimal mode
    /// it is the whole chrome, so it carries the loading line and the sideways
    /// swipe that the top bar has otherwise.
    private var dockContent: some View {
        HStack(spacing: 10) {
            leadingControl
            Spacer(minLength: 0)
            // A new page, on a page and over the overview alike: the dock
            // reads the same in both, so nothing trades places.
            middleControl
            Spacer(minLength: 0)
            // The way out on a page; over the overview, the way to
            // the spaces behind the browser.
            trailingControl
        }
        .overlay(alignment: .top) {
            if hidesTopBar {
                // The bar's whole fill has no bar to sit in: the same progress
                // as a pill of glass that floats a little above the dock and
                // grows from the left as the page loads.
                LoadingFill(
                    isLoading: model.isLoading,
                    progress: model.estimatedProgress,
                    // Darker on a light page, lighter on a dark one: plain
                    // glass alone is hard to see that thin.
                    tint: ink.opacity(0.12),
                    glassPill: true
                )
                .frame(height: Self.loadingPillHeight)
                .offset(y: -(Self.loadingPillHeight + Self.loadingPillGap))
                .id(pages.active?.id)
                .allowsHitTesting(false)
            }
        }
        // Pulls the outer buttons inwards. The navigation bar above keeps its
        // full width. The loading pill sits on the buttons' own width.
        .padding(.horizontal, 7)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { dockWidth = $0 }
    }

    @ViewBuilder
    private var dockRow: some View {
        Group {
            if hidesTopBar {
                dockContent
                    // The gaps between the buttons must count too, or a swipe
                    // that starts there never reaches the row's gesture; and
                    // so must a strip above the glass, where the bar would be.
                    .contentShape(TopReachingRectangle(
                        // Not over the overview's cards, nor over the menu's
                        // last row right above the dock.
                        reach: overviewShown || menuOpen ? 0 : MiniBrowserChromeMetrics.dockSwipeReach
                    ))
                    .simultaneousGesture(dockSwipeGesture)
            } else {
                dockContent
            }
        }
        .onChange(of: dockFingerDown) { _, down in
            guard !down else {
                dockSwipeLetGo = false
                return
            }
            if dockPulling, !dockSwipeLetGo {
                dockPulling = false
                onDockPullEnd(PagePullEnd(translation: .zero, velocity: 0, cancelled: true))
            }
            guard dockSwiping, !dockSwipeLetGo else { return }
            dockSwiping = false
            onSwipeEnd(PageSwipeEnd(target: .stay, direction: dockSwipeDirection, velocity: 0))
        }
        .transition(.opacity)
    }

    /// Past the last page there is a new one, as in Safari. Not from a page
    /// that is itself still empty.
    private var offersNewPage: Bool { pages.neighbours.next == nil && model.pageURL != nil }

    /// A dock button's action, unless the finger was swiping or pulling on
    /// the dock: a button the drag started on still sees its lift as a tap.
    private func dockTap(_ action: @escaping () -> Void) -> () -> Void {
        { guard !dockSwiping, !dockPulling else { return }; action() }
    }

    /// The top bar's gestures, on the dock that stays still: sideways only
    /// the page follows the finger; upwards the page is pulled to the pages.
    private var dockSwipeGesture: some Gesture {
        DragGesture(minimumDistance: BrowserChromeGestures.minimumDistance, coordinateSpace: .global)
            .updating($dockFingerDown) { _, down, _ in down = true }
            .onChanged { value in
                if !dockSwiping, !dockPulling {
                    // Over the overview the page is already on its card.
                    switch BrowserChromeGestures.classify(value.translation, allowsUp: !overviewShown) {
                    case .up:
                        dockPulling = true
                        dockPullOrigin = value.translation
                        onDockPullStart()
                    case .sideways:
                        dockSwiping = true
                        dockSwipeDirection = value.translation.width < 0 ? -1 : 1
                        onSwipeStart()
                    case .none:
                        return
                    }
                }
                if dockPulling {
                    onDockPullChange(CGSize(
                        width: value.translation.width - dockPullOrigin.width,
                        height: value.translation.height - dockPullOrigin.height
                    ))
                    return
                }
                let width = value.translation.width
                dockSwipeDirection = width < 0 ? -1 : 1
                let neighbours = pages.neighbours
                let hasTarget = width < 0
                    ? neighbours.next != nil || offersNewPage
                    : neighbours.previous != nil
                // The page moves as one with the finger; the dock does not move.
                onSwipeMove(width * (hasTarget ? 1 : 0.2))
            }
            .onEnded { value in
                if dockPulling {
                    dockSwipeLetGo = true
                    // A beat later: the lifted finger must not count as a tap
                    // on the button under it.
                    DispatchQueue.main.async { dockPulling = false }
                    onDockPullEnd(PagePullEnd(
                        translation: CGSize(
                            width: value.translation.width - dockPullOrigin.width,
                            height: value.translation.height - dockPullOrigin.height
                        ),
                        velocity: value.velocity.height,
                        cancelled: false
                    ))
                    return
                }
                guard dockSwiping else { return }
                dockSwipeLetGo = true
                let neighbours = pages.neighbours
                let width = value.translation.width
                let flung = value.predictedEndTranslation.width
                let target: PageSwipeEnd.Target
                switch width < 0 {
                case true: target = neighbours.next.map { .page($0.id) } ?? (offersNewPage ? .newPage : .stay)
                case false: target = neighbours.previous.map { .page($0.id) } ?? .stay
                }
                let passedHalf = abs(width) > dockWidth * 0.5
                let thrownThatWay = abs(flung) > dockWidth * 0.5 && (flung < 0) == (width < 0)
                onSwipeEnd(PageSwipeEnd(
                    target: passedHalf || thrownThatWay ? target : .stay,
                    direction: width < 0 ? -1 : 1,
                    velocity: value.velocity.width
                ))
                DispatchQueue.main.async { dockSwiping = false }
            }
    }


    // MARK: - Essentials

    /// The essentials in the search layer: tiles above the field, opened like
    /// a typed address. A custom tile can be removed with a long press.
    private var essentialsRow: some View {
        SearchEssentialsGrid(
            essentials: essentials,
            tileHeight: 50,
            onOpen: { onPickAddress($0.url) },
            onRemove: { essential in
                guard let id = essential.customID else { return }
                essentialsStore.removeCustom(id: id)
            }
        )
        .searchEssentialsInsets()
        .accessibilityElement(children: .contain)
        .accessibilityLabel(Text("essentials.title"))
    }

    // MARK: - Suggestions

    /// Part of the address editing state, not a new layer: the rows sit on the
    /// same glass as the bar and use the menu's ink and row height.
    ///
    /// One list, keyed by what each row says. The model merges the history and
    /// the answer, so the answer arriving can only add a row: a page from the
    /// history keeps its place at the top, and a row that stays is not rebuilt
    /// when the rows around it change.
    private var suggestionList: some View {
        VStack(spacing: 0) {
            ForEach(Array(model.suggestionRows.enumerated()), id: \.element.id) { index, row in
                suggestionRow(row, last: index == model.suggestionRows.count - 1)
                    // Only the rows that come or go fade; the rest stay still.
                    .transition(.opacity)
            }
        }
        .padding(.top, 4)
        .accessibilityElement(children: .contain)
    }

    /// One line per row: a page prints only its name, a search its phrase.
    /// The arrow on the right puts the row into the field without opening it,
    /// as in most browsers.
    private func suggestionRow(_ row: AddressSuggestion, last: Bool) -> some View {
        Button {
            if let submit = row.submit {
                onPickAddress(submit)
            } else if let visit = row.visit {
                onPickVisit(visit)
            } else {
                onPickSuggestion(row.text)
            }
        } label: {
            AddressSuggestionRowLabel(row: row, typed: model.addressText, ink: ink)
        }
        .buttonStyle(SuggestionPressStyle())
        // On top of the row, so its own tap wins.
        .overlay(alignment: .trailing) {
            Button {
                model.addressText = row.visit?.displayAddress ?? row.text
            } label: {
                Image(systemName: "arrow.up.right")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(ink.opacity(0.5))
                    .frame(width: 44, height: 44)
                    .contentShape(Circle())
            }
            .buttonStyle(SuggestionPressStyle())
            .accessibilityLabel(Text("browser.complete_suggestion"))
        }
        .overlay(alignment: .bottom) {
            if !last { AddressSuggestionDivider() }
        }
    }

    /// The open pages, or the archive once the overview is up. One piece of
    /// glass: only what is printed on it changes.
    private var leadingControl: some View {
        let count = pages.pages.count
        return pageOrOverview {
            Button(action: dockTap(onOpenPages)) {
                PageCountBadge(count: count)
                    .foregroundStyle(ink)
                    .frame(width: controlSide, height: controlSide)
                    .contentShape(Capsule())
            }
            .buttonStyle(GlassPressStyle())
            .accessibilityLabel(Text("browser.page_count \(count)"))
        } overview: {
            Button(action: dockTap(onOpenHistory)) {
                Image(systemName: "archivebox")
                    .font(.system(size: glyphSize, weight: .semibold))
                    .foregroundStyle(ink)
                    .frame(width: controlSide, height: controlSide)
                    .contentShape(Capsule())
            }
            .buttonStyle(GlassPressStyle())
            .accessibilityLabel(Text("archive.title"))
        }
        .floatingGlassCapsule()
    }

    /// A new page, the middle of the dock: a wide capsule, on a page and over
    /// the overview alike. A long press closes everything.
    private var newPageButton: some View {
        Menu {
            Button(role: .destructive, action: onCloseAll) {
                Label {
                    Text("kept.close_all")
                } icon: {
                    Image(systemName: "xmark")
                }
            }
            .disabled(pages.pages.isEmpty)
        } label: {
            Image(systemName: "plus")
                .font(.system(size: overviewShown ? 20 : 19, weight: .semibold))
                .foregroundStyle(ink)
                .frame(width: overviewShown ? 100 : 92, height: overviewShown ? 46 : 42)
                .contentShape(Capsule())
        } primaryAction: {
            dockTap(onNewPage)()
        }
        .accessibilityLabel(Text("kept.new_page"))
    }

    /// One piece of glass that prints the page's control or the overview's.
    /// Only the one in use exists: VoiceOver does not honour
    /// `accessibilityHidden` on controls inside glass, so a faded-out twin
    /// would still be read out.
    private func pageOrOverview<Page: View, Overview: View>(
        @ViewBuilder page: () -> Page,
        @ViewBuilder overview: () -> Overview
    ) -> some View {
        ZStack {
            if overviewShown {
                overview().transition(.opacity)
            } else {
                page().transition(.opacity)
            }
        }
    }

    /// The middle of the dock. Without a drawer it is the way out. With the
    /// spaces behind the browser it opens a new page, the same in both modes.
    @ViewBuilder
    private var middleControl: some View {
        if spacesDrawer != nil {
            newPageButton
                .floatingGlassCapsule()
        } else {
            closeButton
        }
    }

    /// The trailing control: the page's menu on a page, the way to the spaces
    /// over the overview. One piece of glass, balanced with the leading one,
    /// so the plus stays centred in the row.
    @ViewBuilder
    private var trailingControl: some View {
        pageOrOverview {
            if spacesDrawer != nil {
                pageMenuButton
            } else {
                closeButton
            }
        } overview: {
            if spacesDrawer != nil {
                spacesButton
            } else {
                closeButton
            }
        }
    }

    /// The way to the spaces from the overview.
    private var spacesButton: some View {
        Button(action: dockTap { spacesDrawer?.open() }) {
            Image(systemName: "laptopcomputer")
                .font(.system(size: glyphSize, weight: .semibold))
                .foregroundStyle(ink)
                .frame(width: controlSide, height: controlSide)
                .contentShape(Capsule())
                .floatingGlassCapsule()
        }
        .buttonStyle(GlassPressStyle())
        .accessibilityLabel(Text("Show spaces"))
    }

    /// The page's own menu, the ellipsis.
    private var pageMenuButton: some View {
        Button(action: dockTap { withAnimation(motion) { onToggleMenu() } }) {
            Image(systemName: "ellipsis")
                .font(.system(size: glyphSize, weight: .semibold))
                .foregroundStyle(ink)
                .frame(width: controlSide, height: controlSide)
                .contentShape(Capsule())
                .floatingGlassCapsule()
        }
        .buttonStyle(GlassPressStyle())
        .accessibilityLabel(Text(menuOpen ? "browser.close_menu" : "browser.more"))
    }

    /// Closes the mini-browser. As big as the other side button.
    private var closeButton: some View {
        Button(action: dockTap(onClose)) {
            Image(systemName: "xmark")
                .font(.system(size: glyphSize - 1, weight: .semibold))
                .foregroundStyle(ink)
                .frame(width: controlSide, height: controlSide)
                .contentShape(Capsule())
                // Inside the label on purpose: the pressed state has to move
                // the whole pill, not only the glyph on it.
                .floatingGlassCapsule()
        }
        .buttonStyle(GlassPressStyle())
        .accessibilityLabel(Text("browser.close"))
    }

    // MARK: - Expanded menu

    /// The open menu: one glass panel with two pages. Site Settings is the
    /// second one, so opening the site's switches never stacks a sheet on top
    /// of the menu; only the panel's content and height change.
    private var menuPanel: some View {
        VStack(spacing: 0) {
            menuPage
            if hidesTopBar {
                menuNavigationRow
                    .padding(.top, 14)
            }
        }
        .padding(14)
    }

    /// The menu's page on screen: its own, or Site Settings.
    @ViewBuilder
    private var menuPage: some View {
        if model.menuSiteSettings, let host = model.blockingHost {
            siteSettingsPage(host: host)
        } else {
            expandedContent
        }
    }

    // MARK: - Menu sheet (iPhone)

    private var menuSheetShown: Binding<Bool> {
        Binding(
            get: { MiniBrowserChromeMetrics.menuInSheet && model.menuExpanded },
            set: { shown in
                if !shown, model.menuExpanded { model.collapseMenu() }
            }
        )
    }

    /// The menu's page over its navigation row. The row is there in both
    /// modes: the sheet covers the bar it would otherwise stand in for. The
    /// page scrolls only when it is taller than the screen (an iPhone held
    /// sideways); the row stays at the bottom.
    private var menuSheet: some View {
        ScrollView(.vertical) {
            // Site Settings pushes in from the side like a navigation page,
            // and the sheet follows to the new page's height in the same
            // move. The pages overlap while they pass, so the column is never
            // both of them stacked.
            ZStack(alignment: .top) {
                if model.menuSiteSettings, let host = model.blockingHost {
                    menuSheetPage(siteSettings: true) { siteSettingsPage(host: host) }
                        .transition(.move(edge: .trailing))
                } else {
                    menuSheetPage(siteSettings: false) { expandedContent }
                        .transition(.move(edge: .leading))
                }
            }
        }
        .scrollBounceBehavior(.basedOnSize)
        .safeAreaInset(edge: .bottom, spacing: MiniBrowserChromeMetrics.menuSheetNavSpacing) {
            menuNavigationRow
                // The row stands in for the top bar: pulled up, it takes
                // the page along to the pages.
                .contentShape(Rectangle())
                .simultaneousGesture(sheetBarGesture)
                .onChange(of: sheetBarFingerDown) { _, down in
                    guard !down else {
                        sheetBarLetGo = false
                        return
                    }
                    // A system gesture took the finger: no `onEnded` comes,
                    // so the address takes taps again and the page goes back.
                    guard !sheetBarLetGo else { return }
                    sheetBarDragging = false
                    guard sheetBarPulling else { return }
                    endSheetBarPull(PagePullEnd(translation: .zero, velocity: 0, cancelled: true))
                }
                .padding(.horizontal, MiniBrowserChromeMetrics.menuSheetSideInset)
        }
        .environment(\.menuCardRadius, MiniBrowserChromeMetrics.menuSheetCardRadius)
        // The chrome is light or dark with the page under it, not with the
        // system. The sheet's glass is drawn by the system, so it is told the
        // same appearance; otherwise a dark page's white ink and switches sat
        // on light glass.
        .preferredColorScheme(scheme)
        // While the row pulls the page, the sheet and its dimming are out of
        // sight but still up, so the finger keeps its hold on the row.
        .background(SheetContainerFader(hidden: sheetBarPulling))
        .onChange(of: menuSheetHeight, initial: true) { old, new in
            resizeMenuSheet(from: old, to: new)
        }
        .presentationDetents(menuSheetDetents, selection: $menuSheetDetent)
        .presentationDragIndicator(.hidden)
    }

    /// One of the sheet's pages in its inset, measured. A new height moves
    /// the sheet with the menu's motion instead of snapping it there.
    private func menuSheetPage<Page: View>(
        siteSettings: Bool,
        @ViewBuilder page: () -> Page
    ) -> some View {
        page()
            .padding(.horizontal, MiniBrowserChromeMetrics.menuSheetSideInset)
            .padding(.top, MiniBrowserChromeMetrics.menuSheetTopInset)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height in
                menuSheetPageHeights[siteSettings] = height
            }
    }

    /// The page, the air above the row and the row. Below it the sheet keeps
    /// its own safe area.
    private var menuSheetHeight: CGFloat {
        let onSiteSettings = model.menuSiteSettings && model.blockingHost != nil
        let page = menuSheetPageHeights[onSiteSettings] ?? menuSheetPageHeights[!onSiteSettings] ?? 0
        return page
            + MiniBrowserChromeMetrics.menuSheetNavSpacing
            + MiniBrowserChromeMetrics.menuNavBarHeight
    }

    /// Moves the sheet to a page's height. The first height is simply set;
    /// a later one is added next to the current, selected with animation so
    /// the system moves the sheet there, and the old one is dropped once it
    /// has.
    private func resizeMenuSheet(from old: CGFloat, to new: CGFloat) {
        guard new > 0 else { return }
        let target = PresentationDetent.height(new)
        guard old > 0, menuSheetDetents != [target] else {
            menuSheetDetents = [target]
            menuSheetDetent = target
            return
        }
        menuSheetResize += 1
        let resize = menuSheetResize
        menuSheetDetents = [menuSheetDetent, target]
        withAnimation(motion) { menuSheetDetent = target }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) {
            guard resize == menuSheetResize else { return }
            menuSheetDetents = [target]
        }
    }

    /// Closes the menu, then does what the row asked for. With the menu in a
    /// sheet that waits for the sheet to be gone; the panel goes at once.
    private func closeMenu(then action: @escaping () -> Void) {
        guard MiniBrowserChromeMetrics.menuInSheet, model.menuExpanded else {
            withAnimation(motion) { model.collapseMenu() }
            action()
            return
        }
        afterMenuSheet = action
        model.collapseMenu()
    }

    private func runAfterMenuSheet() {
        // The sheet can go while a finger is still on its row, and then the
        // row's gesture never ends: nothing of it may outlive the sheet.
        if sheetBarPulling, !sheetBarLetGo {
            onSheetPullEnd(PagePullEnd(translation: .zero, velocity: 0, cancelled: true))
        }
        sheetBarDragging = false
        sheetBarPulling = false
        let action = afterMenuSheet
        afterMenuSheet = nil
        action?()
    }

    /// A pull up on the sheet's navigation row, the top bar's own gesture:
    /// the sheet goes out of sight and the page follows the finger from the
    /// first point on, shrinking towards its card. Let go far enough up, the
    /// page lands on its card and the sheet is gone; pulled back, the page
    /// returns and the sheet with it. Sideways means nothing here: the page
    /// switch stays with the bar and the dock.
    private var sheetBarGesture: some Gesture {
        DragGesture(minimumDistance: BrowserChromeGestures.minimumDistance, coordinateSpace: .global)
            .updating($sheetBarFingerDown) { _, down, _ in down = true }
            .onChanged { value in
                sheetBarDragging = true
                if !sheetBarPulling {
                    guard BrowserChromeGestures.classify(value.translation, allowsUp: true) == .up else { return }
                    sheetBarPulling = true
                    sheetBarPullOrigin = value.translation
                    onSheetPullStart()
                }
                onSheetPullChange(CGSize(
                    width: value.translation.width - sheetBarPullOrigin.width,
                    height: value.translation.height - sheetBarPullOrigin.height
                ))
            }
            .onEnded { value in
                defer {
                    // A beat later: the address button may still take the
                    // lifted finger as a tap on itself.
                    DispatchQueue.main.async { sheetBarDragging = false }
                }
                sheetBarLetGo = true
                guard sheetBarPulling else { return }
                endSheetBarPull(PagePullEnd(
                    translation: CGSize(
                        width: value.translation.width - sheetBarPullOrigin.width,
                        height: value.translation.height - sheetBarPullOrigin.height
                    ),
                    velocity: value.velocity.height,
                    cancelled: false
                ))
            }
    }

    /// Hands the end of the pull to the page. If the page went to the pages
    /// the menu is closed by now and its sheet goes unseen; if the page came
    /// back, so does the sheet.
    private func endSheetBarPull(_ end: PagePullEnd) {
        onSheetPullEnd(end)
        if model.menuExpanded { sheetBarPulling = false }
    }

    /// The page menu's last row in minimal mode: the same navigation row the
    /// top bar would show, a touch taller and sitting a little narrower than
    /// the menu's rows, so the pill reads as its own row rather than one of
    /// the options. Back, forward and reload do their thing and close the
    /// menu; the address closes it and opens the editor in its usual place,
    /// where the suggestions are anchored, never inside the panel.
    private var menuNavigationRow: some View {
        let back = model.canGoBack || pages.active?.openerID != nil
        return BrowserNavigationBar(
            canGoBack: back,
            canGoForward: model.canGoForward,
            isLoading: model.isLoading,
            progress: model.estimatedProgress,
            addressText: MiniBrowserTopBar.addressText(for: model),
            addressSymbol: MiniBrowserTopBar.symbol(
                for: model.pageError == nil ? model.effectiveURL : nil,
                notSecure: model.loadedUnderCertificateException
            ),
            addressTitle: MiniBrowserTopBar.accessibilityTitle(for: model),
            connectionLabel: MiniBrowserTopBar.connectionLabel(for: model),
            addressDimmed: model.pageHost.isEmpty,
            pageID: pages.active?.id,
            width: $menuNavigationWidth,
            onBack: {
                if model.canGoBack { model.goBack() } else { onReturnToOpener() }
                withAnimation(motion) { model.collapseMenu() }
            },
            onForward: {
                model.goForward()
                withAnimation(motion) { model.collapseMenu() }
            },
            onAddress: {
                guard !sheetBarDragging else { return }
                guard MiniBrowserChromeMetrics.menuInSheet, model.menuExpanded else {
                    closeMenu(then: onBeginAddressEdit)
                    return
                }
                // The editor and its suggestions come up while the sheet goes
                // down, not after it: one move instead of two in a row. The
                // keyboard follows as soon as the field can take it.
                afterMenuSheet = onFocusAddress
                onBeginAddressEdit()
            },
            onReload: {
                if model.isLoading { model.stopLoading() } else { model.reload() }
                withAnimation(motion) { model.collapseMenu() }
            },
            onHardReload: {
                model.hardReload()
                withAnimation(motion) { model.collapseMenu() }
            },
            onReloadWithoutBlocking: {
                model.reloadWithoutBlocking()
                withAnimation(motion) { model.collapseMenu() }
            },
            offersReloadWithoutBlocking: model.offersReloadWithoutBlocking,
            height: MiniBrowserChromeMetrics.menuNavBarHeight
        )
        // Inside the panel's inset, so the pill sits a little narrower than
        // the menu's rows while keeping the taller height.
        .padding(.horizontal, MiniBrowserChromeMetrics.menuNavBarSpread)
    }

    /// The menu's second page. Its header is a quiet inline nav bar: the
    /// chevron at the leading edge, title and site centred, both a touch
    /// smaller so the row still belongs to the panel. Its groups are the
    /// menu's own flat cards.
    private func siteSettingsPage(host: String) -> some View {
        VStack(spacing: 8) {
            siteSettingsHeader(host: host)
            SiteSettingsControls(
                host: host,
                permissions: model.sitePermissions,
                rules: model.siteTranslationRules,
                canTranslate: model.canTranslatePage,
                blockedCount: model.blockedCount,
                scheme: scheme,
                onTranslationRuleChange: { model.siteTranslationRuleChanged($0) },
                onChange: {
                    // A moved switch ends a page loaded without blocking, so
                    // the switch never reads on over an unblocked page.
                    model.endBlockingBypass()
                    model.blockingSettingsDidChange()
                }
            )
        }
    }

    private func siteSettingsHeader(host: String) -> some View {
        ZStack {
            VStack(spacing: 0) {
                Text("browser.site_settings")
                    .zenFont(16, weight: .semibold, design: .rounded)
                    .foregroundStyle(Color.primary)
                Text(blockingSiteKey(host))
                    .zenFont(12, design: .rounded)
                    .foregroundStyle(Color.primary.opacity(0.55))
                    .lineLimit(1)
                    .truncationMode(.middle)
            }
            // Clear of the chevron on both sides, so a long site name shrinks
            // in the middle instead of running under the button.
            .padding(.horizontal, 52)
            .frame(maxWidth: .infinity)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)

            HStack(spacing: 0) {
                Button {
                    withAnimation(motion) { model.closeSiteSettings() }
                } label: {
                    Image(systemName: "chevron.backward")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(Color.primary)
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(GlyphPressStyle())
                .accessibilityLabel(Text("browser.back"))

                Spacer(minLength: 0)
            }
        }
        .frame(minHeight: 44)
    }

    /// The menu's first page: the page's destinations, its tools, the quick
    /// actions and the save row. Everything inside shares the panel's single
    /// outer inset, so rows, tiles and the pin row start on the same edge on
    /// every side.
    private var expandedContent: some View {
        VStack(spacing: 8) {
            // Downloads and Site Settings: one destination each, in one card.
            VStack(spacing: 0) {
                downloadsRow
                rowDivider
                siteSettingsRow
            }
            .menuCard(scheme)

            if canSendToDevice {
                sendToDeviceRow
                    .menuCard(scheme)
            }

            // The page tools, grouped into one card. The rows keep their
            // dividers inside it, so the card reads as a list rather than
            // three chips.
            VStack(spacing: 0) {
                copyRow
                rowDivider
                desktopRow
                rowDivider
                zoomRow
                rowDivider
                readerRow
                if model.canTranslatePage {
                    rowDivider
                    translateRow
                }
            }
            .padding(.horizontal, 14)
            .menuCard(scheme)

            actionRow

            if model.showPinBanner, canSave {
                // No opacity transition. The sheet just grows by this card.
                pinSavedSection
                    .transition(.identity)
            }
        }
    }

    /// The saved setting, unless the capability forbids normal tabs.
    private var effectiveSaveKind: SaveKind { model.allowsNormalTabs ? model.saveKind : .pinned }

    /// Bottom row, trailing edge first for the thumb: Pin sits on the right.
    /// Left to right: Find, Share, Save, Pin.
    private var actionRow: some View {
        HStack(spacing: 8) {
            tile(
                systemName: "magnifyingglass",
                title: "browser.find_short",
                accessibility: "browser.find_on_page"
            ) {
                closeMenu(then: model.presentFindOnPage)
            }
            shareTile
            if model.offersBookmarks || offersAddToEssentials {
                saveTile
            }
            if canSave {
                tile(
                    systemName: "pin",
                    // Without the capability the save lands as a pin, whatever
                    // the setting says.
                    title: effectiveSaveKind == .normal ? "browser.save_short" : "browser.pin_short",
                    accessibility: effectiveSaveKind == .normal ? "browser.save_short" : "browser.pin_to_space",
                    // A page that failed to load has nothing worth pinning.
                    enabled: model.pageError == nil
                ) {
                    // Stay open. The saved-to row grows the sheet instead of a banner.
                    model.triggerPinBanner(spaces: allSpaces, fallbackSpace: space)
                }
            }
        }
    }

    /// The page is in the custom essentials.
    private var isEssential: Bool { essentialsStore.containsCustom(url: model.pageURL) }

    /// The Save tile: bookmarks and essentials only. It only saves: its icon
    /// never shows whether the page is saved already. A bookmark opens the
    /// bookmark sheet (a saved page opens on its current place). With both on
    /// it opens a menu; with one, a tap saves.
    @ViewBuilder
    private var saveTile: some View {
        if model.offersBookmarks && offersAddToEssentials {
            Menu {
                Button {
                    beginBookmark()
                } label: {
                    Label("bookmark.add", systemImage: "bookmark")
                }
                .disabled(model.bookmarkBusy)

                essentialMenuButton
            } label: {
                saveTileLabel
            }
            .disabled(!model.canBookmarkPage)
            .accessibilityLabel(Text("browser.save_short"))
        } else if model.offersBookmarks {
            Button {
                beginBookmark()
            } label: {
                saveTileLabel
            }
            .buttonStyle(TilePressStyle())
            .disabled(!model.canBookmarkPage || model.bookmarkBusy)
            .accessibilityLabel(Text("bookmark.add"))
        } else {
            Button {
                toggleEssential()
            } label: {
                saveTileLabel
            }
            .buttonStyle(TilePressStyle())
            .disabled(!model.canBookmarkPage || (!isEssential && essentialsFull))
            .accessibilityLabel(Text(isEssential ? "essentials.remove" : "essentials.add_page"))
        }
    }

    /// Closes the menu, then opens the bookmark sheet over the page.
    private func beginBookmark() {
        Task { @MainActor in
            guard let draft = await model.prepareBookmarkDraft() else { return }
            closeMenu {
                // Locked while the draft was made: it is not shown.
                guard !PrivateTabLock.shared.isLocked(page: model.privateLockID) else { return }
                bookmarkDraft = draft
            }
        }
    }

    private var essentialsFull: Bool {
        essentialsStore.custom.count >= SearchEssentialsStore.customLimit
    }

    private func toggleEssential() {
        guard let url = model.pageURL else { return }
        if isEssential {
            essentialsStore.removeCustom(url: url)
        } else {
            essentialsStore.addCustom(url: url, title: model.pageTitle)
        }
        AppServices.haptics.selectionChanged()
    }

    /// Adds the page to the custom essentials, or takes it out again. Shown
    /// in the Save menu only while the custom set is what the search shows.
    private var essentialMenuButton: some View {
        let added = isEssential
        return Button {
            toggleEssential()
        } label: {
            Label(
                added ? "essentials.remove" : "essentials.add_page",
                systemImage: added ? "minus.square" : "plus.square"
            )
        }
        .disabled(!added && essentialsFull)
    }

    private var saveTileLabel: some View {
        tileLabel(
            systemName: "bookmark",
            title: "browser.save_short"
        )
        // A page with nothing to save reads dimmed, like Share without a link.
        .opacity(model.canBookmarkPage ? 1 : 0.4)
    }

    /// Where the page was saved, and the control that changes that place.
    /// Sits under the quick actions so the open sheet grows upward.
    private var pinSavedSection: some View {
        HStack(spacing: 10) {
            if model.allowsNormalTabs {
                // Same choice as the share sheet, in the row's own scale:
                // small enough to belong, raised enough to read as a button.
                SaveKindMenuButton(
                    kind: model.pinSaveKind,
                    scheme: scheme,
                    style: .compact,
                    onOpen: { model.pinMenuWillOpen() },
                    onMenuDidDismiss: { model.pinMenuDidDismiss() }
                ) { kind in
                    model.selectPinSaveKind(kind)
                }
            } else {
                Image(systemName: "pin.fill")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 24)
                    .foregroundStyle(Color.primary)
            }
            Text(model.pinSaveKind == .pinned ? "browser.pinned" : "browser.saved_as_normal")
                .zenFont(16, weight: .medium, design: .rounded)
                .foregroundStyle(Color.primary)
                .lineLimit(1)
            Spacer(minLength: 8)
            PinDestinationMenuButton(
                destination: model.pinnedDestination,
                spaces: allSpaces,
                scheme: scheme,
                titleSize: 15,
                allowsFolders: model.pinSaveKind == .pinned,
                onSelect: { chosen in
                    model.selectPinDestination(chosen)
                },
                onMenuWillOpen: {
                    model.pinMenuWillOpen()
                },
                onMenuDidDismiss: {
                    model.pinMenuDidDismiss()
                }
            )
        }
        .frame(minHeight: 44)
        // Room above and below: the row reads as its own card, not a strip.
        .padding(.vertical, 6)
        .padding(.horizontal, 14)
        .menuCard(scheme)
    }

    @ViewBuilder
    /// The system share sheet, which also carries Print for the page, as in
    /// Safari: the menu keeps no print row of its own.
    private var shareTile: some View {
        if model.effectiveURL != nil {
            Button {
                model.presentShare()
            } label: {
                tileLabel(systemName: "square.and.arrow.up", title: "browser.share")
            }
            .buttonStyle(TilePressStyle())
            .accessibilityLabel(Text("browser.share"))
        } else {
            tileLabel(systemName: "square.and.arrow.up", title: "browser.share")
                .opacity(0.4)
        }
    }

    private func tile(
        systemName: String,
        title: LocalizedStringKey,
        accessibility: LocalizedStringKey,
        enabled: Bool = true,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            tileLabel(systemName: systemName, title: title)
        }
        .buttonStyle(TilePressStyle())
        .disabled(!enabled || model.effectiveURL == nil)
        .accessibilityLabel(Text(accessibility))
    }

    private func tileLabel(systemName: String, title: LocalizedStringKey) -> some View {
        VStack(spacing: 6) {
            Image(systemName: systemName)
                .font(.system(size: 20, weight: .semibold))
                .frame(height: 24)
            Text(title)
                .zenFont(11, weight: .semibold, design: .rounded)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
        .foregroundStyle(ink.opacity(0.85))
        .frame(maxWidth: .infinity)
        .frame(height: 60)
        .menuCard(scheme)
    }

    /// The page's own desktop request, first of the page tools. Per tab and
    /// session-only, moved here from Site Settings.
    private var desktopRow: some View {
        HStack(spacing: 12) {
            Image(systemName: "laptopcomputer")
                .font(.system(size: 16, weight: .semibold))
                .frame(width: 24)
            Text("browser.desktop_site")
                .zenFont(16, weight: .medium, design: .rounded)
                .menuRowText()
                .lineLimit(2)
            Spacer(minLength: 8)
            Toggle(
                "",
                isOn: Binding(
                    get: { model.requestsDesktopSite },
                    set: { _ in model.toggleDesktopSite() }
                )
            )
            .labelsHidden()
            // The system's switch colour, not the browser's ink around it.
            .tint(Color(uiColor: .systemGreen))
        }
        .frame(minHeight: 44)
        .accessibilityElement(children: .combine)
    }

    /// The page's own zoom, under its desktop request. Per tab and
    /// session-only, moved here from Site Settings.
    private var zoomRow: some View {
        HStack(spacing: 12) {
            Image(systemName: "textformat.size")
                .font(.system(size: 16, weight: .semibold))
                .frame(width: 24)
            Text("browser.page_zoom")
                .zenFont(16, weight: .medium, design: .rounded)
                .menuRowText()
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Spacer(minLength: 8)
            HStack(spacing: 0) {
                zoomStepButton(systemName: "minus", label: "browser.zoom_out", enabled: model.canZoomOut) {
                    model.zoomOut()
                }
                Button(action: { model.resetPageZoom() }) {
                    Text(MiniBrowserTools.zoomPercentLabel(model.pageZoom))
                        .zenFont(15, weight: .semibold, design: .rounded)
                        .monospacedDigit()
                        .fixedSize()
                        .frame(minWidth: 52)
                        .frame(height: 32)
                        .contentShape(Rectangle())
                }
                .buttonStyle(CardPressStyle())
                .disabled(!model.canResetZoom)
                .accessibilityLabel(
                    model.canResetZoom
                        ? Text("browser.zoom_reset")
                        : Text(verbatim: MiniBrowserTools.zoomPercentLabel(model.pageZoom))
                )
                zoomStepButton(systemName: "plus", label: "browser.zoom_in", enabled: model.canZoomIn) {
                    model.zoomIn()
                }
            }
            .padding(2)
            .background(
                Color.primary.opacity(scheme == .dark ? 0.12 : 0.06),
                in: Capsule()
            )
        }
        .frame(minHeight: 44)
    }

    private func zoomStepButton(
        systemName: String,
        label: LocalizedStringKey,
        enabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 14, weight: .bold))
                .frame(width: 36, height: 32)
                .foregroundStyle(enabled ? Color.primary : Color.secondary.opacity(0.4))
                .contentShape(Rectangle())
        }
        .buttonStyle(CardPressStyle())
        .disabled(!enabled)
        .accessibilityLabel(Text(label))
    }

    private var copyRow: some View {
        Button {
            guard model.copyCurrentLink() else { return }
            copyGeneration += 1
            copied = true
            let generation = copyGeneration
            Task {
                try? await Task.sleep(for: .seconds(1.6))
                guard generation == copyGeneration else { return }
                copied = false
            }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: copied ? "checkmark" : "link")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 24)
                    .foregroundStyle(copied ? ink : Color.primary)
                Text(copied ? "browser.copied" : "browser.copy_link")
                    .zenFont(16, weight: .medium, design: .rounded)
                    .menuRowText()
                    .foregroundStyle(copied ? ink : Color.primary)
                Spacer(minLength: 0)
            }
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(CardPressStyle())
        .disabled(model.effectiveURL == nil)
    }

    /// Lifts the article out of the page. Same shape as the other rows.
    private var readerRow: some View {
        Button {
            model.toggleReader()
            withAnimation(motion) {
                model.collapseMenu()
            }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "doc.plaintext")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 24)
                    .foregroundStyle(Color.primary)
                Text("browser.reader")
                    .zenFont(16, weight: .medium, design: .rounded)
                    .menuRowText()
                    .foregroundStyle(Color.primary)
                Spacer(minLength: 8)
                if model.readerLoading {
                    ProgressView()
                        .controlSize(.small)
                } else if model.readerArticle != nil {
                    Image(systemName: "checkmark")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(ink)
                }
            }
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(CardPressStyle())
        .disabled(model.effectiveURL == nil || model.readerLoading)
    }

    /// Translates the page on the device, and back. Same shape as the others.
    /// A second tap while it works takes the page back as it was written. The
    /// action belongs to the document on screen at the tap: the model drops it
    /// if another one commits before it runs.
    private var translateRow: some View {
        Button {
            model.translationRowTapped()
            withAnimation(motion) {
                model.collapseMenu()
            }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "translate")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 24)
                    .foregroundStyle(Color.primary)
                Text(translateLabel)
                    .zenFont(16, weight: .medium, design: .rounded)
                    .menuRowText()
                    .foregroundStyle(Color.primary)
                Spacer(minLength: 8)
                if model.translation.isWorking {
                    ProgressView()
                        .controlSize(.small)
                } else if model.translation.state == .translated {
                    Image(systemName: "checkmark")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(ink)
                }
            }
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(CardPressStyle())
    }

    private var translateLabel: LocalizedStringKey {
        switch model.translation.state {
        // A tap while it works cancels the run and puts the page back, so the
        // row says what it does rather than what is happening.
        case .preparing, .translating: "browser.translate.cancel"
        case .translated: "browser.translate.original"
        case .idle, .failed: "browser.translate.page"
        }
    }

    private var siteSettingsRow: some View {
        Button {
            withAnimation(motion) { model.openSiteSettings() }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "slider.horizontal.3")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 24)
                    .foregroundStyle(Color.primary)
                Text("browser.site_settings")
                    .zenFont(16, weight: .medium, design: .rounded)
                    .menuRowText()
                    .foregroundStyle(Color.primary)
                Spacer(minLength: 8)
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Color.primary.opacity(0.35))
            }
            .padding(.horizontal, 14)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(CardPressStyle())
        .disabled(model.blockingHost == nil)
    }

    /// Sends this page to another of the account's devices. Its own card, like
    /// Site Settings: one destination, and the device list opens over the page.
    private var sendToDeviceRow: some View {
        Button {
            closeMenu(then: onSendToDevice)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "laptopcomputer.and.iphone")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 24)
                    .foregroundStyle(Color.primary)
                Text("send_tab.title")
                    .zenFont(16, weight: .medium, design: .rounded)
                    .menuRowText()
                    .foregroundStyle(Color.primary)
                Spacer(minLength: 8)
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Color.primary.opacity(0.35))
            }
            .padding(.horizontal, 14)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(CardPressStyle())
    }

    private var rowDivider: some View {
        Rectangle()
            .fill(Color.primary.opacity(0.08))
            .frame(height: 0.5)
            .padding(.leading, 36)
    }

    /// The finished downloads, and the files still arriving. Leaving the menu
    /// first keeps the sheet off a panel that is collapsing under it.
    private var downloadsRow: some View {
        Button {
            closeMenu(then: onOpenDownloads)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "arrow.down.circle")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 24)
                    .foregroundStyle(Color.primary)
                Text("browser.downloads.title")
                    .zenFont(16, weight: .medium, design: .rounded)
                    .menuRowText()
                    .foregroundStyle(Color.primary)
                Spacer(minLength: 8)
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Color.primary.opacity(0.35))
            }
            .padding(.horizontal, 14)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(CardPressStyle())
    }
}

/// Press feedback for the address area: no fill of its own, which read as a
/// second shape inside the pill. It reports the press instead, and the whole
/// bar answers it the way a glass button does (see `BrowserNavigationBar`).
private struct AddressPressStyle: ButtonStyle {
    var onPressChange: (Bool) -> Void

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .onChange(of: configuration.isPressed) { _, pressed in
                onPressChange(pressed)
            }
    }
}

/// Press feedback for a glass control: the whole pill answers the finger, not
/// only the glyph printed on it. Same values as the app's other buttons.
struct GlassPressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label.pressedFeedback(
            isPressed: configuration.isPressed,
            reduceMotion: reduceMotion
        )
    }
}

/// Press feedback for a control with no surface of its own: the glyph dims and
/// shrinks a touch, without a fill of its own. A small rounded-square fill in
/// the middle of the bar's capsule read as a second, wrong shape; on a glass
/// bar the glyph answering the finger is enough.
private struct GlyphPressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label.pressedFeedback(
            isPressed: configuration.isPressed,
            reduceMotion: reduceMotion
        )
    }
}

/// Press feedback for a tile that is its own card. The fill sits inside the
/// tile's 20-pt continuous corner, so no rectangle shows behind the rounded
/// tile, and the card brightens as one piece under the finger.
private struct TilePressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.menuCardRadius) private var radius

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .overlay {
                RoundedRectangle(cornerRadius: radius, style: .continuous)
                    .fill(Color.primary.opacity(configuration.isPressed ? 0.07 : 0))
                    .allowsHitTesting(false)
            }
            .scaleEffect(!reduceMotion && configuration.isPressed ? 0.98 : 1)
            .opacity(configuration.isPressed ? 0.6 : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.08), value: configuration.isPressed)
    }
}

/// Press feedback for rows inside the bar: a soft fill and a small dim, since
/// the row already sits on the panel's own surface. Shared with Site Settings,
/// which the menu draws as rows of its own.
struct CardPressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(configuration.isPressed ? Color.primary.opacity(0.08) : Color.clear)
            .scaleEffect(!reduceMotion && configuration.isPressed ? 0.98 : 1)
            .opacity(configuration.isPressed ? 0.6 : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.08), value: configuration.isPressed)
    }
}

/// No pressed look at all: a tapped suggestion or arrow looks the same until
/// it acts.
private struct SuggestionPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
    }
}

/// A rectangle that reaches past its frame's top edge: a touch area that
/// starts above the glass it belongs to.
struct TopReachingRectangle: Shape {
    let reach: CGFloat

    func path(in rect: CGRect) -> Path {
        Path(CGRect(x: rect.minX, y: rect.minY - reach, width: rect.width, height: rect.height + reach))
    }
}

/// How a swipe on the address bar ended.
struct PageSwipeEnd {
    enum Target: Equatable {
        case stay
        case page(String)
        case newPage
    }

    let target: Target
    /// Where the current page leaves to: -1 left, 1 right.
    let direction: CGFloat
    /// The finger's speed at release, in points per second.
    let velocity: CGFloat
}

/// Loading fills the whole bar from the left. A line on its edge would never
/// sit right against the capsule's curve. However the load ends, the fill first
/// reaches the end of the bar and only then fades away.
private struct LoadingFill: View {
    let isLoading: Bool
    let progress: Double
    let tint: Color
    /// The progress is itself a pill of glass that grows from the left, for
    /// progress that floats on its own instead of filling a bar, lightly
    /// tinted with `tint`.
    var glassPill = false

    @State private var shown: Double = 0
    @State private var opacity: Double = 0
    /// Tells a finish apart from a load that started while it was running.
    @State private var run = 0

    var body: some View {
        GeometryReader { proxy in
            if glassPill {
                // Never narrower than it is tall, so it starts as a round dot.
                Color.clear
                    .frame(width: max(proxy.size.height, proxy.size.width * shown))
                    .tintedGlassCapsule(tint)
            } else {
                Rectangle()
                    .fill(tint)
                    .frame(width: proxy.size.width * shown)
            }
        }
        // The glass pill is its own capsule: clipping it again would cut off
        // the soft edge of the glass and darken its ends.
        .clipShape(Capsule().inset(by: glassPill ? -4 : 0))
        .opacity(opacity)
        .allowsHitTesting(false)
        .onChange(of: isLoading, initial: true) { _, loading in
            if loading {
                start()
            } else if opacity > 0 {
                finish()
            }
        }
        .onChange(of: progress) { _, next in
            guard isLoading, next > shown else { return }
            withAnimation(.easeOut(duration: 0.25)) { shown = next }
        }
    }

    private func start() {
        run += 1
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) {
            shown = 0
            opacity = 1
        }
        withAnimation(.easeOut(duration: 0.25)) { shown = progress < 1 ? progress : 0 }
    }

    private func finish() {
        run += 1
        let current = run
        withAnimation(.easeOut(duration: 0.28)) {
            shown = 1
        } completion: {
            guard current == run else { return }
            withAnimation(.easeOut(duration: 0.3)) {
                opacity = 0
            } completion: {
                guard current == run else { return }
                shown = 0
            }
        }
    }
}

// MARK: - Navigation row

/// Back, forward, the address and reload: the row the top bar shows, and the
/// last row of the page menu when minimal mode takes the top bar away. One
/// implementation, so the two can never drift apart.
struct BrowserNavigationControls: View {
    /// Only while they lead somewhere.
    var canGoBack: Bool
    var canGoForward: Bool
    var isLoading: Bool
    /// What VoiceOver reads on the address: the page's title, else the host.
    var addressTitle: String
    var connectionLabel: String?
    var onBack: () -> Void
    var onForward: () -> Void
    var onAddress: () -> Void
    /// A finger went down on the address, or let go.
    var onAddressPressChange: (Bool) -> Void = { _ in }
    var onReload: () -> Void
    /// A long press on the reload opens the two reloads a tap does not offer:
    /// past the cache, and past this site's blocking.
    var onHardReload: () -> Void = {}
    var onReloadWithoutBlocking: () -> Void = {}
    /// Whether this site has blocking on, so the second reload has something
    /// to lift. Hidden when it does not.
    var offersReloadWithoutBlocking = false
    /// The row's height: the bar's own, or taller in the menu, where the
    /// buttons fill the row instead of sitting in a fixed slot.
    var height: CGFloat = MiniBrowserChromeMetrics.navBarHeight

    @Environment(\.colorScheme) private var scheme
    @Environment(\.browserInk) private var inkOverride
    /// The app's ink, or the system's white on a private page.
    private var ink: Color { inkOverride ?? Palette.ink(scheme) }
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// The same slots as the bar always had, so the peek bars line up.
    static let barPadding: CGFloat = 8
    static let glyphSpacing: CGFloat = 2
    static let glyphSlot: CGFloat = 44

    private var barHeight: CGFloat { height }

    /// Back and forward, each only when it is shown.
    static func leadingInset(back: Bool, forward: Bool) -> CGFloat {
        barPadding + CGFloat((back ? 1 : 0) + (forward ? 1 : 0)) * (glyphSlot + glyphSpacing)
    }

    /// The reload; the menu lives in the dock.
    static let trailingInset: CGFloat = barPadding + glyphSlot + glyphSpacing

    var body: some View {
        HStack(spacing: Self.glyphSpacing) {
            if canGoBack {
                iconButton(systemName: "chevron.backward", label: "browser.back", action: onBack)
                    .transition(.opacity)
            }
            if canGoForward {
                iconButton(systemName: "chevron.forward", label: "browser.forward", action: onForward)
                    .transition(.opacity)
            }

            Button(action: onAddress) {
                // The label itself is drawn over the bar by the caller.
                Color.clear
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
            }
            // An open padlock is the only sign of an unencrypted page, so
            // VoiceOver hears the connection too.
            .accessibilityValue(Text(connectionLabel ?? ""))
            .buttonStyle(AddressPressStyle(onPressChange: onAddressPressChange))
            // The page's own title for VoiceOver, so the bar does not hide
            // where the reader is, while the eye gets the domain.
            .accessibilityLabel(Text(addressTitle))

            // A long press on the reload opens its two alternatives; a tap,
            // the system's primary action, reloads as it always did. While a
            // load runs the slot is Stop, a plain button with no menu.
            if isLoading {
                iconButton(systemName: "xmark", label: "browser.stop", action: onReload)
            } else {
                reloadMenu
            }
        }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: canGoBack)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: canGoForward)
    }

    /// Tap reloads, long press offers Hard Reload and Reload without Blocking.
    /// The native menu keeps the usual iOS behaviour, so nothing has to time
    /// the press by hand.
    private var reloadMenu: some View {
        Menu {
            Button {
                onHardReload()
            } label: {
                Label("browser.reload.hard", systemImage: "arrow.clockwise.circle")
            }
            if offersReloadWithoutBlocking {
                Button {
                    onReloadWithoutBlocking()
                } label: {
                    Label("browser.reload.without_blocking", systemImage: "shield.slash")
                }
            }
        } label: {
            glyphLabel(systemName: "arrow.clockwise")
        } primaryAction: {
            onReload()
        }
        .menuStyle(.button)
        .buttonStyle(GlyphPressStyle())
        .accessibilityLabel(Text("browser.reload"))
    }

    private func iconButton(
        systemName: String,
        label: LocalizedStringKey,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            glyphLabel(systemName: systemName)
        }
        .buttonStyle(GlyphPressStyle())
        .accessibilityLabel(Text(label))
    }

    /// One glyph in the bar's own slot: the platform's least touch target,
    /// filling the bar's height.
    private func glyphLabel(systemName: String) -> some View {
        Image(systemName: systemName)
            .font(.system(size: 18, weight: .semibold))
            .foregroundStyle(ink.opacity(0.85))
            .frame(width: 32, height: barHeight - 8)
            .frame(minWidth: 44, minHeight: barHeight)
            .contentShape(Rectangle())
    }
}

// MARK: - Navigation bar

/// The whole navigation bar as one piece: the controls, the address printed
/// over them, the loading fill inside and the floating glass around. The top
/// bar and the page menu's last row both use it, so the two cannot drift.
struct BrowserNavigationBar: View {
    var canGoBack: Bool
    var canGoForward: Bool
    var isLoading: Bool
    var progress: Double
    /// The domain (or the prompt on an empty page) the caller draws over the
    /// buttons, so the label knows where they end.
    var addressText: String
    var addressSymbol: String?
    var addressTitle: String
    var connectionLabel: String?
    var addressDimmed: Bool
    /// The page a load belongs to: a switch starts the fill afresh.
    var pageID: AnyHashable?
    /// The measured width the label is laid out against.
    @Binding var width: CGFloat
    var onBack: () -> Void
    var onForward: () -> Void
    var onAddress: () -> Void
    var onReload: () -> Void
    var onHardReload: () -> Void = {}
    var onReloadWithoutBlocking: () -> Void = {}
    var offersReloadWithoutBlocking = false
    /// The pill's height: the bar's own 44, or a touch taller as the page
    /// menu's last row in minimal mode, where the pill should read as its
    /// own row rather than a copy of the bar above.
    var height: CGFloat = MiniBrowserChromeMetrics.navBarHeight
    /// Scrolled away: the same glass shrinks into a small pill that shows
    /// the domain only, and a tap on it calls `onExpand`. The controls stay
    /// laid out at full width under the pill and fade, so the glass morphs
    /// between the two instead of one bar replacing the other.
    var minimized = false
    var onExpand: () -> Void = {}
    /// The pill was tapped open: the controls wait for the glass to grow
    /// before they show. A scroll keeps the bar's own motion for them.
    var expandsFromTap = false

    @Environment(\.colorScheme) private var scheme
    @Environment(\.browserInk) private var inkOverride
    /// The app's ink, or the system's white on a private page.
    private var ink: Color { inkOverride ?? Palette.ink(scheme) }
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// The width the full bar has, measured outside the glass, so the pill
    /// can morph between two numbers rather than from a flexible frame.
    @State private var fullWidth: CGFloat = 0
    /// The minimized domain's own width.
    @State private var compactLabelWidth: CGFloat = 0
    /// A finger is on the minimized pill: it swells a little under it, the
    /// way the system's glass buttons do.
    @State private var pillPressed = false
    /// A finger is on the address: the full bar is one glass button then and
    /// swells under it as a whole. Back, forward and reload keep their own
    /// feedback; only the address between them presses the bar.
    @State private var addressPressed = false

    /// How far the full bar swells under the finger: a few points, like a
    /// glass button, not the pill's share, which would be far too much on
    /// a bar this wide.
    private var barPressScale: CGFloat {
        guard fullWidth > 0 else { return 1.03 }
        return 1 + 10 / fullWidth
    }

    private var pressScale: CGFloat {
        if minimized { return pillPressed ? 1.12 : 1 }
        return addressPressed ? barPressScale : 1
    }

    private var pressed: Bool { minimized ? pillPressed : addressPressed }

    private var barHeight: CGFloat { minimized ? MiniBrowserChromeMetrics.minimizedBarHeight : height }

    /// The domain in the pill is the bar's own label, scaled down from 16pt
    /// to about 13pt: one piece of text that shrinks with the glass, never
    /// a second one swapped in.
    static let minimizedTextScale: CGFloat = 13.0 / 16.0

    /// The glass's width now: the full bar, or the pill around the domain.
    private var glassWidth: CGFloat? {
        guard fullWidth > 0 else { return nil }
        guard minimized else { return fullWidth }
        let pill = compactLabelWidth * Self.minimizedTextScale
            + 2 * MiniBrowserChromeMetrics.minimizedBarPadding
        return min(fullWidth, max(MiniBrowserChromeMetrics.minimizedBarHeight * 2, pill))
    }

    var body: some View {
        ZStack {
            fullBar
                .frame(width: fullWidth > 0 ? fullWidth : nil)
                .allowsHitTesting(!minimized)
                .accessibilityHidden(minimized)
            // Only measures the pill and speaks for it; the visible domain
            // is the bar's label.
            compactLabel
                .opacity(0)
                .accessibilityHidden(!minimized)
        }
        // The pill and the full bar are one piece of geometry: without this
        // the controls, laid out at full width, jump to the pill's edge and
        // slide back in sideways while the glass grows (seen when a link
        // preview hands the folded bar back).
        .geometryGroup()
        .frame(width: glassWidth, height: barHeight)
        .background {
            LoadingFill(
                isLoading: isLoading,
                progress: progress,
                tint: ink.opacity(0.1)
            )
            // A page brings its own load: nothing carries over a switch.
            .id(pageID)
        }
        .floatingGlassCapsule()
        // Minimized, the pill is a glass button: it swells under the finger
        // and a short tap brings the full bar back. A long press does
        // nothing, and never reaches the page behind.
        // Full size, a press on the address swells the whole bar the same way.
        .scaleEffect(pressScale)
        // Springy going in; calm coming out, since letting go of a tap is
        // when the bar opens, and a rebound there reads as a wobble.
        .animation(
            reduceMotion ? nil : pressed
                ? .spring(response: 0.28, dampingFraction: 0.6)
                : .spring(response: 0.3, dampingFraction: 1),
            value: pressed
        )
        .overlay {
            if minimized {
                // Larger than the pill, invisibly: the pill is small and sits
                // low, and a finger landing just beside it should still hit.
                PillPressTarget(
                    onPressChange: { pillPressed = $0 },
                    onTap: onExpand
                )
                .padding(.horizontal, -MiniBrowserChromeMetrics.minimizedHitOutset)
                .padding(.vertical, -MiniBrowserChromeMetrics.minimizedHitOutset * 0.75)
                .accessibilityHidden(true)
            }
        }
        .onChange(of: minimized) { _, _ in
            pillPressed = false
            addressPressed = false
        }
        // `minWidth: 0` makes the measured width the room the bar is given,
        // never the full bar's last width: without it, a bar laid out wide
        // (an iPhone held sideways) keeps that width when the room shrinks
        // (turned upright) and runs off both edges, the dock beside it too.
        .frame(minWidth: 0, maxWidth: .infinity)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: {
            fullWidth = $0
            width = $0
        }
    }

    /// The domain alone, small, for the minimized pill.
    private var compactLabel: some View {
        // Laid out exactly like `AddressLabel`, so its width is the label's.
        HStack(spacing: 5) {
            if let addressSymbol {
                Image(systemName: addressSymbol)
                    .font(.system(size: 13, weight: .semibold))
            }
            Text(verbatim: addressText)
                .zenFont(16, weight: .semibold, design: .rounded)
                .lineLimit(1)
        }
        .fixedSize()
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { compactLabelWidth = $0 }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: addressTitle))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { onExpand() }
    }

    /// The bar at full size: controls, the domain over them.
    private var fullBar: some View {
        BrowserNavigationControls(
            canGoBack: canGoBack,
            canGoForward: canGoForward,
            isLoading: isLoading,
            addressTitle: addressTitle,
            connectionLabel: connectionLabel,
            onBack: onBack,
            onForward: onForward,
            onAddress: onAddress,
            onAddressPressChange: { addressPressed = $0 },
            onReload: onReload,
            onHardReload: onHardReload,
            onReloadWithoutBlocking: onReloadWithoutBlocking,
            offersReloadWithoutBlocking: offersReloadWithoutBlocking,
            height: height
        )
        .padding(.horizontal, BrowserNavigationControls.barPadding)
        .frame(height: height)
        // Coming back, the controls wait until the glass has grown most of
        // the way, so they appear in the bar rather than being uncovered by
        // it. Going, they leave at once.
        .opacity(minimized ? 0 : 1)
        .transaction(value: minimized) { transaction in
            guard expandsFromTap, !minimized else { return }
            transaction.animation = reduceMotion
                ? .easeOut(duration: 0.15)
                : .easeOut(duration: 0.2).delay(0.12)
        }
        // Drawn over the whole bar, not inside the address button: the
        // button's frame jumps when back or forward come and go, the label's
        // place on the bar does not. Minimized, the same label centres and
        // shrinks into the pill with the glass.
        .overlay(alignment: .leading) {
            AddressLabel(
                text: addressText,
                symbol: addressSymbol,
                barWidth: width,
                leadingInset: minimized ? 0 : BrowserNavigationControls.leadingInset(
                    back: canGoBack, forward: canGoForward
                ),
                trailingInset: minimized ? 0 : BrowserNavigationControls.trailingInset,
                dimmed: addressDimmed
            )
            // The text answers the finger too, a touch paler while pressed.
            .opacity(addressPressed && !minimized ? 0.7 : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.12), value: addressPressed)
            .scaleEffect(minimized ? Self.minimizedTextScale : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: canGoBack)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: canGoForward)
        }
    }
}

// MARK: - Top bar

/// Full-width navigation bar over the page, as in Safari: back and forward
/// only while they go somewhere, the domain centred, then the page menu and
/// the reload. Same glass as the dock below.
struct MiniBrowserTopBar: View {
    var model: MiniBrowserModel
    var page: OpenPage?
    var pages: OpenPagesStore
    var addressEditing: Bool
    /// Whether the page menu is open above the bar.
    var menuOpen = false
    /// A blank page is sliding in (the dock's plus): the bar beside this one is
    /// the new page's, even when a next page exists.
    var revealsNewPage = false
    /// Scrolled away: the bar is a small pill with the domain only.
    var minimized = false
    /// A tap on the minimized pill brings the full bar back.
    var onExpand: () -> Void = {}
    /// The bar is opening from a tap on the pill, not from a scroll.
    var expandsFromTap = false
    var onToggleMenu: () -> Void = {}
    @Binding var isAddressFocused: Bool
    /// How far the swipe between pages has moved the page.
    @Binding var swipeOffset: CGFloat
    /// One page plus the gap: the distance the page travels in a full swipe.
    var pageSpan: CGFloat
    var onBeginAddressEdit: () -> Void
    var onCancel: () -> Void
    var onSubmit: () -> Void
    /// Back with nothing left to go back to, on a page a link opened.
    var onReturnToOpener: () -> Void
    var onSwipeStart: () -> Void
    var onSwipeEnd: (PageSwipeEnd) -> Void
    /// A pull upwards on the bar, the home-bar gesture that opens the pages.
    /// The page follows the finger from the first point on.
    var onPullStart: () -> Void = {}
    var onPullChange: (CGSize) -> Void = { _ in }
    var onPullEnd: (PagePullEnd) -> Void = { _ in }

    @Environment(\.colorScheme) private var scheme
    @Environment(\.browserInk) private var inkOverride
    /// The app's ink, or the system's white on a private page.
    private var ink: Color { inkOverride ?? Palette.ink(scheme) }
    /// A swipe is under way; the address under the finger must not open.
    @State private var swiping = false
    /// A pull upwards is under way.
    @State private var pulling = false
    /// Where the pull took over, so the page does not jump by the distance
    /// the gesture needed to recognise itself.
    @State private var pullOrigin: CGSize = .zero
    /// Resets when the drag ends in any way. A system gesture or a call ends
    /// it without `onEnded`, and the page must not stay where it was left.
    @GestureState private var fingerDown = false
    @State private var swipeLetGo = false
    @State private var barWidth: CGFloat = 0

    private let barHeight: CGFloat = MiniBrowserChromeMetrics.navBarHeight
    /// Space between the bar and the next page's bar while swiping.
    private let peekGap: CGFloat = 12

    var body: some View {
        if addressEditing {
            // Safari's editing state: the field is one capsule and the close
            // control is its own circle beside it, not a glyph inside the field.
            // A long address grows the field, and the close control grows
            // with it, from the circle to an upright pill of the same height.
            HStack(spacing: 8) {
                editor
                closeCircle
            }
            .fixedSize(horizontal: false, vertical: true)
        } else {
            BrowserNavigationBar(
                canGoBack: canGoBack,
                canGoForward: model.canGoForward,
                isLoading: model.isLoading,
                progress: model.estimatedProgress,
                addressText: addressText,
                addressSymbol: Self.symbol(
                    for: model.pageError == nil ? model.effectiveURL : nil,
                    notSecure: model.loadedUnderCertificateException
                ),
                addressTitle: accessibilityTitle,
                connectionLabel: connectionLabel,
                addressDimmed: model.pageHost.isEmpty,
                pageID: page?.id,
                width: $barWidth,
                onBack: {
                    if model.canGoBack { model.goBack() } else { onReturnToOpener() }
                },
                onForward: { model.goForward() },
                onAddress: {
                    guard !swiping, !pulling else { return }
                    onBeginAddressEdit()
                },
                onReload: {
                    if model.isLoading { model.stopLoading() } else { model.reload() }
                },
                onHardReload: { model.hardReload() },
                onReloadWithoutBlocking: { model.reloadWithoutBlocking() },
                offersReloadWithoutBlocking: model.offersReloadWithoutBlocking,
                minimized: minimized,
                onExpand: onExpand,
                expandsFromTap: expandsFromTap
            )
            .offset(x: barOffset)
            .background { peekBars }
            .simultaneousGesture(swipeGesture, including: minimized ? .none : .all)
            .onChange(of: fingerDown) { _, down in
                guard !down else {
                    swipeLetGo = false
                    return
                }
                if pulling, !swipeLetGo {
                    pulling = false
                    onPullEnd(PagePullEnd(translation: .zero, velocity: 0, cancelled: true))
                }
                guard swiping, !swipeLetGo else { return }
                swiping = false
                onSwipeEnd(PageSwipeEnd(target: .stay, direction: swipeOffset < 0 ? -1 : 1, velocity: 0))
            }
        }
    }

    // MARK: - Swipe between pages

    /// The bar and the page travel the same share of their own width, so they
    /// reach the end together while the bar stays under the finger.
    private var barSpan: CGFloat { barWidth + peekGap }
    private var barOffset: CGFloat {
        pageSpan > 0 ? swipeOffset * barSpan / pageSpan : swipeOffset
    }

    /// Past the last page there is a new one, as in Safari. Not from a page
    /// that is itself still empty.
    private var offersNewPage: Bool { pages.neighbours.next == nil && model.pageURL != nil }

    /// The neighbours' bars wait just off the edges and follow the finger.
    @ViewBuilder
    private var peekBars: some View {
        if swipeOffset != 0 {
            let neighbours = pages.neighbours
            ZStack {
                if let previous = neighbours.previous {
                    peekBar(previous).offset(x: barOffset - barSpan)
                }
                if let next = neighbours.next, !revealsNewPage {
                    peekBar(next).offset(x: barOffset + barSpan)
                } else if offersNewPage || revealsNewPage, barOffset < 0 {
                    newPagePill
                }
            }
        }
    }

    /// Past the last page there is nothing to show an address for: a pill opens
    /// in the space the bar leaves behind, as wide as the finger has pulled it.
    private var newPagePill: some View {
        let width = max(0, -barOffset - peekGap)
        return Image(systemName: "plus")
            .font(.system(size: 18, weight: .semibold))
            .foregroundStyle(ink.opacity(0.85))
            .opacity(min(1, width / 90))
            .frame(width: width, height: barHeight)
            .floatingGlassCapsule()
            .offset(x: barWidth / 2 + peekGap + barOffset + width / 2)
            .allowsHitTesting(false)
    }

    /// The whole bar of the page coming in, drawn exactly like the real one:
    /// when the swipe ends, the real bar takes over without a visible change.
    private func peekBar(_ page: OpenPage) -> some View {
        let peek = page.model
        // A locked private page keeps its address to itself as it slides in.
        let locked = PrivateTabLock.shared.isLocked(page: peek.privateLockID)
        let url = locked ? nil : page.url
        let back = peek.canGoBack || page.openerID != nil
        return HStack(spacing: Self.glyphSpacing) {
            if back {
                peekGlyph("chevron.backward")
            }
            if peek.canGoForward {
                peekGlyph("chevron.forward")
            }
            Spacer(minLength: 0)
            peekGlyph("arrow.clockwise")
        }
        .padding(.horizontal, Self.barPadding)
        .frame(width: barWidth, height: barHeight)
        .overlay(alignment: .leading) {
            AddressLabel(
                text: locked ? String(localized: "kept.private_tab")
                    : url.map(Self.domain(of:)) ?? String(localized: "browser.search_placeholder"),
                symbol: Self.symbol(for: url, notSecure: peek.loadedUnderCertificateException),
                barWidth: barWidth,
                leadingInset: Self.leadingInset(back: back, forward: peek.canGoForward),
                trailingInset: Self.trailingInset,
                dimmed: url == nil
            )
        }
        .floatingGlassCapsule()
        .allowsHitTesting(false)
    }

    private func peekGlyph(_ systemName: String, upright: Bool = false) -> some View {
        Image(systemName: systemName)
            .font(.system(size: 18, weight: .semibold))
            .rotationEffect(.degrees(upright ? 90 : 0))
            .foregroundStyle(ink.opacity(0.85))
            .frame(width: 32, height: barHeight - 8)
            // The same 44pt slot the real bar's glyphs take, so the bar that
            // slides in matches the one it replaces.
            .frame(minWidth: 44, minHeight: 44)
    }

    private var swipeGesture: some Gesture {
        // Global: the bar itself moves and shrinks under the finger.
        DragGesture(minimumDistance: 10, coordinateSpace: .global)
            .updating($fingerDown) { _, down, _ in down = true }
            .onChanged { value in
                let width = value.translation.width
                let height = value.translation.height
                if !swiping, !pulling {
                    // Up with the bar belongs to the pages, the way the home
                    // bar opens the app switcher. Sideways switches pages.
                    switch BrowserChromeGestures.classify(value.translation, allowsUp: true) {
                    case .up:
                        pulling = true
                        pullOrigin = value.translation
                        onPullStart()
                    case .sideways:
                        swiping = true
                        onSwipeStart()
                    case .none:
                        return
                    }
                }
                if pulling {
                    onPullChange(CGSize(
                        width: width - pullOrigin.width,
                        height: height - pullOrigin.height
                    ))
                    return
                }
                let neighbours = pages.neighbours
                let hasTarget = width < 0
                    ? neighbours.next != nil || offersNewPage
                    : neighbours.previous != nil
                // Page and finger move as one. With nothing that way the page
                // gives a little and comes back.
                let scale = barSpan > 0 ? pageSpan / barSpan : 1
                swipeOffset = width * (hasTarget ? scale : 0.2)
            }
            .onEnded { value in
                if pulling {
                    swipeLetGo = true
                    // A beat later: the bar travels with the finger, so the
                    // address button still sees this as a tap on itself.
                    DispatchQueue.main.async { pulling = false }
                    onPullEnd(PagePullEnd(
                        translation: CGSize(
                            width: value.translation.width - pullOrigin.width,
                            height: value.translation.height - pullOrigin.height
                        ),
                        velocity: value.velocity.height,
                        cancelled: false
                    ))
                    return
                }
                guard swiping else { return }
                swipeLetGo = true
                let neighbours = pages.neighbours
                let width = value.translation.width
                let flung = value.predictedEndTranslation.width
                let target: PageSwipeEnd.Target
                switch width < 0 {
                case true: target = neighbours.next.map { .page($0.id) } ?? (offersNewPage ? .newPage : .stay)
                case false: target = neighbours.previous.map { .page($0.id) } ?? .stay
                }
                let passedHalf = abs(width) > barWidth * 0.5
                let thrownThatWay = abs(flung) > barWidth * 0.5 && (flung < 0) == (width < 0)
                onSwipeEnd(PageSwipeEnd(
                    target: passedHalf || thrownThatWay ? target : .stay,
                    direction: width < 0 ? -1 : 1,
                    velocity: value.velocity.width
                ))
                DispatchQueue.main.async { swiping = false }
            }
    }

    private var canGoBack: Bool { model.canGoBack || page?.openerID != nil }

    /// The bar's layout, so the label can know where the buttons end without
    /// measuring them: a measured frame arrives a frame late and the label
    /// would jump while back or forward fade.
    static let barPadding = BrowserNavigationControls.barPadding
    static let glyphSpacing = BrowserNavigationControls.glyphSpacing
    static let glyphSlot = BrowserNavigationControls.glyphSlot
    /// Back and forward, each only when it is shown.
    static func leadingInset(back: Bool, forward: Bool) -> CGFloat {
        BrowserNavigationControls.leadingInset(back: back, forward: forward)
    }
    /// The reload; the menu lives in the dock.
    static let trailingInset = BrowserNavigationControls.trailingInset

    /// The domain, the way Safari prints it, or the prompt on an empty page.
    private var addressText: String { Self.addressText(for: model) }

    static func addressText(for model: MiniBrowserModel) -> String {
        guard let url = model.effectiveURL, !model.pageHost.isEmpty else {
            return String(localized: "browser.search_placeholder")
        }
        return domain(of: url)
    }

    private var accessibilityTitle: String { Self.accessibilityTitle(for: model) }

    static func accessibilityTitle(for model: MiniBrowserModel) -> String {
        let title = model.pageTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        if !title.isEmpty { return title }
        let host = model.pageHost
        return host.isEmpty ? String(localized: "browser.search_placeholder") : host
    }

    /// The host without a leading "www.", as Safari shows it.
    static func domain(of url: URL) -> String {
        guard let host = url.host, !host.isEmpty else { return url.absoluteString }
        return host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    }

    /// An open padlock for an unencrypted page, the magnifier for an empty one,
    /// nothing for an encrypted page: the domain alone says enough there. A page
    /// that only loaded past a certificate error says so instead.
    static func symbol(for url: URL?, notSecure: Bool = false) -> String? {
        switch url?.scheme?.lowercased() {
        case "https": return notSecure ? "exclamationmark.triangle.fill" : nil
        case "http": return "lock.open"
        case nil: return "magnifyingglass"
        default: return nil
        }
    }

    /// Whether the page came over an encrypted connection, for VoiceOver.
    /// An error page (a bad certificate among them) made no connection to
    /// vouch for, so it says nothing. A page that only loaded past the reader's
    /// certificate exception is not secure, however encrypted it is.
    private var connectionLabel: String? { Self.connectionLabel(for: model) }

    static func connectionLabel(for model: MiniBrowserModel) -> String? {
        guard model.pageError == nil else { return nil }
        switch model.effectiveURL?.scheme?.lowercased() {
        case "https":
            return model.loadedUnderCertificateException
                ? String(localized: "browser.connection_insecure")
                : String(localized: "browser.connection_secure")
        case "http": return String(localized: "browser.connection_insecure")
        default: return nil
        }
    }

    private var editor: some View {
        // The clear button stays in the middle of the field, however many
        // lines the address runs to.
        HStack(spacing: 0) {
            NativeAddressField(
                text: Binding(get: { model.addressText }, set: { model.addressText = $0 }),
                placeholder: String(localized: "browser.search_placeholder"),
                ink: UIColor(ink),
                // The system tint, so caret and selection use the usual iOS accent.
                caret: UIColor.tintColor,
                isFocused: isAddressFocused && !pages.holdsAddressKeyboard,
                onSubmit: onSubmit,
                onFocusChange: { focused in
                    if !pages.holdsAddressKeyboard { isAddressFocused = focused }
                }
            )
            if !model.addressText.isEmpty {
                clearButton
            } else if model.opensWithSearch, page != nil {
                // Nothing typed into a new page yet: the slot of the clear
                // button chooses whether the page opens private.
                incognitoButton
            }
        }
        .padding(.leading, 16)
        // The clear glyph ends on the same inset the text starts on. The
        // button fills the pill's end, so the target stays large without the
        // air that made the right side look wider.
        .padding(.trailing, 2)
        .frame(minHeight: barHeight)
        .floatingGlassField()
        .accessibilityLabel(Text("browser.search_placeholder"))
        .onAppear {
            // The field is created before it can become first responder.
            DispatchQueue.main.async {
                guard addressEditing else { return }
                isAddressFocused = true
            }
        }
    }

    /// Clears the address while typing. Drawn here rather than by the text
    /// field: the system button brings its own trailing inset inside the
    /// field, which left a wider gap on that side than the text has on the
    /// other, and its touch area is only as big as its glyph.
    private var clearButton: some View {
        Button {
            model.addressText = ""
        } label: {
            Image(systemName: "xmark.circle.fill")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(ink.opacity(0.35))
                // A full-height slot in the capsule's round end: 44pt of
                // target, with the glyph in the middle of it.
                .frame(width: barHeight, height: barHeight)
                .contentShape(Circle())
        }
        .buttonStyle(GlyphPressStyle())
        .accessibilityLabel(Text("browser.clear_search"))
    }

    /// Open eyes for a normal page; lowered lids once it is private. The
    /// field is short, so no label: the private page says so behind it.
    private var incognitoButton: some View {
        Button {
            withAnimation(.easeInOut(duration: 0.25)) {
                model.setPrivate(!model.isPrivate)
            }
            AppServices.haptics.selectionChanged()
        } label: {
            Group {
                if model.isPrivate {
                    Image("incognito")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 22, height: 18)
                } else {
                    Image(systemName: "eyes")
                        .font(.system(size: 17, weight: .semibold))
                }
            }
            .foregroundStyle(ink.opacity(model.isPrivate ? 0.8 : 0.4))
            .transition(.opacity)
            .frame(width: barHeight, height: barHeight)
            .contentShape(Circle())
        }
        .buttonStyle(GlyphPressStyle())
        .accessibilityLabel(Text("browser.incognito"))
        .accessibilityAddTraits(model.isPrivate ? .isSelected : [])
        .accessibilityHint(Text("browser.incognito.hint"))
    }

    /// The way out of editing. Safari keeps it outside the field, as a circle.
    private var closeCircle: some View {
        AddressCloseCircle(ink: ink, stretches: true, action: onCancel)
    }
}

/// The domain in the navigation bar, drawn over the whole bar. It sits in the
/// middle of the bar, as in Safari, so back appearing beside it does not push
/// it around; only when the buttons leave too little room does it slide
/// aside. A domain too long for the space fades out at its end instead of
/// breaking off with "…". Its space comes in as insets from the bar's edges,
/// worked out from which buttons show, so it moves in the same animation as
/// the buttons rather than a frame after them.
struct AddressLabel: View {
    let text: String
    let symbol: String?
    let barWidth: CGFloat
    /// Where the buttons on either side end, from the bar's edges.
    let leadingInset: CGFloat
    let trailingInset: CGFloat
    /// The prompt on an empty page is quieter than a real domain.
    var dimmed = false

    @Environment(\.colorScheme) private var scheme
    @State private var contentWidth: CGFloat = 0

    /// How long the fade at the end is.
    private let fadeLength: CGFloat = 28

    private var areaWidth: CGFloat { max(0, barWidth - leadingInset - trailingInset) }
    private var overflows: Bool { contentWidth > areaWidth + 0.5 }

    /// Where the text starts on the bar: centred while it fits there, else as
    /// close to that as its space allows.
    private var x: CGFloat {
        guard !overflows else { return leadingInset }
        let centred = (barWidth - contentWidth) / 2
        return min(max(centred, leadingInset), barWidth - trailingInset - contentWidth)
    }

    var body: some View {
        HStack(spacing: 5) {
            if let symbol {
                Image(systemName: symbol)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))
            }
            Text(verbatim: text)
                .zenFont(16, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(dimmed ? 0.55 : 1))
                .lineLimit(1)
        }
        .fixedSize()
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { contentWidth = $0 }
        .offset(x: x)
        .frame(width: barWidth, alignment: .leading)
        // Only the space between the buttons shows text; past its end it fades.
        .mask(alignment: .leading) {
            LinearGradient(
                stops: overflows
                    ? [
                        .init(color: .black, location: 0),
                        .init(color: .black, location: max(0, 1 - fadeLength / max(areaWidth, 1))),
                        .init(color: .clear, location: 1),
                    ]
                    : [.init(color: .black, location: 0), .init(color: .black, location: 1)],
                startPoint: .leading,
                endPoint: .trailing
            )
            .frame(width: areaWidth)
            .offset(x: leadingInset)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// Its content at its own height while it fits above the bar, a scroll view
/// of the height that is left once it does not. In portrait the menu and the
/// suggestions always fit; on an iPhone held sideways, more so with the
/// keyboard up, the screen is shorter than either, and without this they ran
/// off its top edge.
private struct ScrollsWhenTall<Content: View>: View {
    var anchor: UnitPoint
    @ViewBuilder var content: () -> Content

    var body: some View {
        ViewThatFits(in: .vertical) {
            content()
                .fixedSize(horizontal: false, vertical: true)
            ScrollView(.vertical) {
                content()
            }
            .scrollBounceBehavior(.basedOnSize)
            .defaultScrollAnchor(anchor)
        }
    }
}


/// A card or tile inside the page menu: a flat grey fill on a big continuous
/// corner, with no rim, over the menu's glass. Site Settings is drawn by the
/// same cards, so its groups use it too. The content is clipped to the card's
/// shape, so a pressed row's fill follows the card's rounded ends instead of
/// squaring them off.
extension View {
    func menuCard(_ scheme: ColorScheme) -> some View {
        modifier(MenuCard(scheme: scheme))
    }
}

extension View {
    /// A menu row's text, with the air every row keeps above and below it.
    /// On the text, not the row: a switch or a stepper beside it is taller
    /// than one line and would add its own height to the air.
    func menuRowText() -> some View {
        padding(.vertical, MiniBrowserChromeMetrics.menuRowTextInset)
    }
}

private struct MenuCard: ViewModifier {
    var scheme: ColorScheme
    @Environment(\.menuCardRadius) private var radius

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        return content
            .background(
                scheme == .dark ? Color.white.opacity(0.10) : Color.black.opacity(0.05),
                in: shape
            )
            .clipShape(shape)
    }
}

/// Hides a sheet, its dimming included, without dismissing it: the sheet's
/// container fades out and back in, and so does the dimming the system lays
/// over the screen under it. A finger already on the sheet keeps its hold,
/// which a dismissal would take away.
private struct SheetContainerFader: UIViewRepresentable {
    var hidden: Bool

    final class Coordinator {
        /// What was faded out, to fade back in.
        var faded: [UIView] = []
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.isUserInteractionEnabled = false
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        let coordinator = context.coordinator
        if hidden {
            guard coordinator.faded.isEmpty, let container = Self.container(of: view) else { return }
            var views = [container]
            if let window = container.window { views += Self.dimmingViews(in: window, depth: 3) }
            coordinator.faded = views
            UIView.animate(withDuration: 0.12, delay: 0, options: [.beginFromCurrentState, .allowUserInteraction]) {
                views.forEach { $0.alpha = 0 }
            }
        } else {
            guard !coordinator.faded.isEmpty else { return }
            let views = coordinator.faded
            coordinator.faded = []
            UIView.animate(withDuration: 0.2, delay: 0, options: [.beginFromCurrentState, .allowUserInteraction]) {
                views.forEach { $0.alpha = 1 }
            }
        }
    }

    static func dismantleUIView(_ view: UIView, coordinator: Coordinator) {
        // The sheet went while hidden. Its container goes with it, but the
        // dimming under it belongs to the screen below and must come back.
        coordinator.faded.forEach { $0.alpha = 1 }
        coordinator.faded = []
    }

    /// The presentation's container: from the view, up to its view
    /// controller, up to the one that was presented.
    private static func container(of view: UIView) -> UIView? {
        var responder: UIResponder? = view
        while let next = responder?.next, !(next is UIViewController) { responder = next }
        guard var controller = responder?.next as? UIViewController else { return nil }
        while let parent = controller.parent { controller = parent }
        return controller.presentationController?.containerView
    }

    /// The system's dimming layers near the top of the window: the sheet's
    /// own and the one it lays over the screen it was presented from.
    private static func dimmingViews(in view: UIView, depth: Int) -> [UIView] {
        guard depth > 0 else { return [] }
        return view.subviews.flatMap { sub -> [UIView] in
            let dims = String(describing: type(of: sub)).hasSuffix("DimmingView")
            return (dims ? [sub] : []) + dimmingViews(in: sub, depth: depth - 1)
        }
    }
}

private extension View {
    /// A capsule of glass with a light tint, so a thin one still shows.
    @ViewBuilder
    func tintedGlassCapsule(_ tint: Color) -> some View {
        if #available(iOS 26.0, *) {
            glassEffect(.regular.tint(tint), in: Capsule())
        } else {
            background(.ultraThinMaterial, in: Capsule())
                .background(tint, in: Capsule())
        }
    }
}
