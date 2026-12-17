import SwiftUI
import UIKit

/// How round this display's corners are. Apple has no public API for it, so
/// the values come by panel height; only home-button phones and unknown panels
/// fall through to square.
///
/// Read from the scene's current screen every time: iPhone Duo moves the app
/// between its outer and inner display while it runs, and the two panels are
/// rounded differently.
@MainActor
enum DisplayCorners {
    static var radius: CGFloat {
        guard let screen = currentScreen else { return 0 }
        if screen.traitCollection.userInterfaceIdiom == .pad { return 18 }
        switch Int(max(screen.nativeBounds.width, screen.nativeBounds.height)) {
        case 2622, 2736, 2868: return 62
        case 2556, 2796: return 55
        // iPhone Duo inner display. Its outer display rounds only the
        // camera side this much (the hinge side barely at all); the larger
        // value is used, since a card has one radius for all four corners.
        case 2853: return 44.8
        case 2034: return 49.5
        case 2778: return 53.33
        case 2532: return 47.33
        case 2340: return 44
        case 1792: return 41.5
        case 2436, 2688: return 39
        default: return 0
        }
    }

    /// The screen the foreground scene is on, not `UIScreen.main`, which a
    /// two-display iPhone cannot answer.
    private static var currentScreen: UIScreen? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        return (scenes.first { $0.activationState == .foregroundActive } ?? scenes.first)?.screen
    }
}

/// Where the iPhone's app switcher puts its cards, as one pure calculation, so
/// the page can land exactly on its card without measuring anything.
///
/// A card is the page alone, without the status bar's strip above it, in the
/// page's own proportions. The focused card sits right of
/// the middle; each card further right lies on top and runs away quickly,
/// each card further left tucks in behind with less and less showing.
struct PageDeckGeometry {
    let screen: CGSize
    /// How many cards the deck holds. A card on its way out already counts as
    /// gone, so the cards sliding into its place do not move a second time
    /// when it is removed.
    let count: CGFloat
    /// The status bar's height: the page starts below it, and so does a card
    /// grown back to the page.
    var topInset: CGFloat = 0

    /// The part of the screen the page fills.
    var pageHeight: CGFloat { max(0, screen.height - topInset) }

    /// Gentler than the display's own curve scaled down with the card: a
    /// page's header sits right in the top corners and would be cut off.
    @MainActor static var cornerRadius: CGFloat { max(14, DisplayCorners.radius * focusScale * cornerShare) }
    private static let cornerShare: CGFloat = 0.8
    /// A tapped card growing back into its page, and the deck parting around it.
    static let openMotion = Animation.spring(duration: 0.4, bounce: 0)

    private static let focusScale: CGFloat = 0.6875
    private static let scaleStep: CGFloat = 0.0105
    /// The focused card's left edge, as a share of the width.
    private static let restingLeft: CGFloat = 0.29
    /// Left edges grow as `spread * (growth^offset - 1)` from there. Two curves
    /// that meet without a kink: one tucks the cards behind, one throws them off.
    private static let behindSpread: CGFloat = 0.369
    private static let behindGrowth: CGFloat = 2.39
    private static let aheadSpread: CGFloat = 0.3876
    private static let aheadGrowth: CGFloat = 2.29
    /// A card's middle, as a share of the height. A little below the
    /// screen's own: a card is the page alone, shorter than the screen.
    private static let middle: CGFloat = 0.52

    /// Kept clear above the focused card for its icon and name.
    private static let headerReserve: CGFloat = 44
    /// Kept clear below it for the overview's buttons.
    private static let dockReserve: CGFloat = 100

    /// The largest scale at which the card still fits between its name and
    /// the buttons. Only a short screen needs it: an iPhone held sideways,
    /// where the usual scale ran the card under the buttons.
    private var fitScale: CGFloat {
        guard pageHeight > 0 else { return Self.focusScale }
        return max(0.3, (screen.height - Self.headerReserve - Self.dockReserve) / pageHeight)
    }

    private var focusScale: CGFloat { min(Self.focusScale, fitScale) }

    /// How far the cards behind tuck in, as a share of the design's own
    /// spread. Measured in fractions of the width, the fan puts a card far
    /// past the one in front on a short screen: sideways an iPhone left two
    /// thirds of the neighbour visible, and a dark page behind a dark one read
    /// as the focused card drawn twice. There the tuck keeps to a share of the
    /// card's *height* instead, which is what the eye reads as the card's
    /// size. Upright the two agree and this is 1, so the deck looks as before.
    ///
    /// Only the cards behind use it. Compressed, the cards ahead of the focus
    /// sat on top of it: on an iPad on its side the focused card was a narrow
    /// strip under them, the next card was cut by the right edge, and the card
    /// in the middle of the screen was not the one in focus. The cards ahead
    /// have the whole screen's width to run off into, so they keep the spread
    /// the design gives them, as they do on the iPhone upright.
    private var spreadScale: CGFloat {
        let naturalTuck = Self.behindSpread * screen.width * (1 - pow(Self.behindGrowth, -1))
        let wantedTuck = cardSize.height * Self.behindSliver
        guard naturalTuck > 0 else { return 1 }
        return min(1, max(0.18, wantedTuck / naturalTuck))
    }

    /// The strip of a card behind that stays visible under the one in front.
    private static let behindSliver: CGFloat = 0.145

    /// The focused card's middle: the usual place while the card clears its
    /// name and the buttons there, otherwise the middle of the room between
    /// them. A short window can need the move before the card has to shrink.
    private var middleY: CGFloat {
        let usual = screen.height * Self.middle
        let half = pageHeight * focusScale / 2
        let clears = usual - half >= Self.headerReserve
            && usual + half <= screen.height - Self.dockReserve
        guard !clears else { return usual }
        return (Self.headerReserve + screen.height - Self.dockReserve) / 2
    }

    var cardSize: CGSize {
        CGSize(width: screen.width * focusScale, height: pageHeight * focusScale)
    }

    func frame(index: CGFloat, focus: CGFloat) -> CGRect {
        let offset = index - focus
        let scale = focusScale + Self.scaleStep * min(2, max(-4, offset))
        let size = CGSize(width: screen.width * scale, height: pageHeight * scale)
        // Cards behind tuck in (`spreadScale`); the ones ahead keep the full
        // spread, so they clear the middle of the focused card instead of
        // lying on top of it (see `spreadScale`).
        let spread = offset < 0 ? spreadScale : 1
        let left = screen.width * Self.left(at: min(3, offset), spread: spread)
        return CGRect(
            x: left + endShift(focus: focus),
            y: middleY - size.height / 2,
            width: size.width,
            height: size.height
        )
    }

    /// With nothing on top of it the last card moves to the true middle.
    private func endShift(focus: CGFloat) -> CGFloat {
        let last = max(0, count - 1)
        let near = min(1, max(0, 1 - (last - focus)))
        let eased = near * near * (3 - 2 * near)
        let centered = (screen.width - cardSize.width) / 2
        return (centered - screen.width * Self.restingLeft) * eased
    }

    private static func left(at offset: CGFloat, spread: CGFloat = 1) -> CGFloat {
        offset < 0
            ? restingLeft + behindSpread * spread * (pow(behindGrowth, offset) - 1)
            : restingLeft + aheadSpread * spread * (pow(aheadGrowth, offset) - 1)
    }
}

/// One card's place in the deck. The focus is interpolated here, frame by
/// frame, so a card follows the deck's curve while it settles instead of
/// cutting straight across to where it ends.
private struct DeckCardPlacement: ViewModifier, Animatable {
    let deck: PageDeckGeometry
    var index: CGFloat
    var focus: CGFloat
    var reveal: CGFloat
    var lift: CGFloat
    /// 1 is this card grown to the whole screen.
    var expansion: CGFloat
    /// The cards the deck holds. Fractional while one leaves, and animated
    /// with the rest, so the deck's end moves along the same curve.
    var count: CGFloat

    var animatableData: AnimatablePair<AnimatablePair<CGFloat, CGFloat>, AnimatablePair<CGFloat, AnimatablePair<CGFloat, AnimatablePair<CGFloat, CGFloat>>>> {
        get { AnimatablePair(AnimatablePair(index, focus), AnimatablePair(reveal, AnimatablePair(lift, AnimatablePair(expansion, count)))) }
        set {
            index = newValue.first.first
            focus = newValue.first.second
            reveal = newValue.second.first
            lift = newValue.second.second.first
            expansion = newValue.second.second.second.first
            count = newValue.second.second.second.second
        }
    }

    func body(content: Content) -> some View {
        let deck = PageDeckGeometry(screen: self.deck.screen, count: count, topInset: self.deck.topInset)
        let resting = deck.frame(index: index, focus: focus)
        // Grown all the way, the card is the page: below the status bar.
        let frame = CGRect(
            x: resting.minX * (1 - expansion),
            y: resting.minY + (deck.topInset - resting.minY) * expansion,
            width: resting.width + (deck.screen.width - resting.width) * expansion,
            height: resting.height + (deck.pageHeight - resting.height) * expansion
        )
        let offset = index - focus
        // The neighbours come in from the sides as the page shrinks.
        let aside = abs(offset) < 0.01 || expansion > 0
            ? 0
            : (offset < 0 ? -1 : 1) * deck.screen.width * 0.75 * (1 - reveal)
        return content
            .scaleEffect(frame.width / max(deck.cardSize.width, 1))
            .position(x: frame.midX + aside, y: frame.midY + lift)
    }
}

/// Cards the deck is not resting on sit a little in the dark, the ones behind
/// more than the one lying on top, so the focused card stands out. On a dark
/// background the shadows hardly show, so the dimming does more of the work.
private struct DeckCardDim: ViewModifier, Animatable {
    var offset: CGFloat
    let isDark: Bool

    var animatableData: CGFloat {
        get { offset }
        set { offset = newValue }
    }

    func body(content: Content) -> some View {
        let dim = isDark
            ? (offset < 0 ? min(0.45, -offset * 0.3) : min(0.26, offset * 0.22))
            : (offset < 0 ? min(0.3, -offset * 0.2) : min(0.16, offset * 0.14))
        return content.opacity(Double(dim))
    }
}

/// Fades a card's icon and name with its place in the deck.
private struct DeckHeaderFade: ViewModifier, Animatable {
    var offset: CGFloat
    var reveal: CGFloat
    /// Only the focused card has room for its name.
    let isName: Bool

    var animatableData: AnimatablePair<CGFloat, CGFloat> {
        get { AnimatablePair(offset, reveal) }
        set {
            offset = newValue.first
            reveal = newValue.second
        }
    }

    func body(content: Content) -> some View {
        let place = isName
            ? 1 - min(1, abs(offset) * 2.5)
            : 1 - min(1, max(0, -offset - 1.5) * 2)
        return content.opacity(Double(place * reveal))
    }
}

/// Every open page as a card, the way the iPhone shows its running apps. The
/// deck slides sideways under the finger and comes to rest on a card. A card
/// opens with a tap and closes when it is pulled up; long press has the rest.
/// It sits between the page and the browser's dock, which stays on screen and
/// changes its controls, so the two never stack.
struct OpenPagesOverview: View {
    let pages: OpenPagesStore
    let spaces: [ZenSpace]
    /// How a pin from here is written; folders are offered only for pins.
    let saveKind: SaveKind
    /// The card the page itself stands in for right now.
    var hiddenCardID: String?
    /// The card growing back into its page, and how far it has got.
    var expandingCardID: String?
    var expansion: CGFloat
    /// Where each grid card's picture is, in the overview's own space. The
    /// browser reads it to fly the page into its cell and back out of it.
    let gridFrames: GridCardFrames
    /// A page that is not part of the deck yet.
    var excludedCardID: String?
    /// 0 with only the page on screen, 1 with the deck fully there.
    var reveal: CGFloat
    /// Cards that lie on top of the page's own card wait until it has landed:
    /// the page flies above the deck and could not pass under them.
    var aheadReveal: CGFloat
    /// Status bar height: the page, and so each card, starts below it.
    var topInset: CGFloat
    /// Height of the browser's dock, which stays over the overview.
    var bottomClearance: CGFloat
    /// Settings, from the deck's top trailing corner. Nil hides the button:
    /// screens without a settings sheet (the browser's own previews) keep none.
    var onOpenSettings: (() -> Void)?
    /// Signed in to Mozilla: a page's menu can send it to another device.
    var canSendToDevice = false
    /// Opens the device list for a page's address and title. Nil offers no row.
    var onSendToDevice: ((URL, String) -> Void)?
    var onOpen: (OpenPage) -> Void

    @Environment(\.colorScheme) private var scheme
    @Environment(\.spacesDrawer) private var spacesDrawer
    /// A pull into the spaces is under way (see `DrawerDragCancellation`).
    @GestureState private var pullingDrawer = false
    @State private var pinError: String?
    /// The bookmark sheet a card's menu opened, with the page it saves.
    @State private var bookmarkTarget: BookmarkTarget?
    /// The card in focus; between two whole numbers while the deck moves.
    @State private var focus: CGFloat
    /// Page ids, least recently used first, fixed when the deck comes up: like
    /// the running apps, the deck reorders only the next time it opens, never
    /// under the finger or under a card that was just tapped.
    @State private var order: [String]
    @State private var dragStartFocus: CGFloat?
    @State private var dragAxis: DragAxis?
    /// The card being pulled up, and how far.
    @State private var liftedID: String?
    @State private var lift: CGFloat = 0
    /// How the other cards have closed the gap the lifted one will leave.
    @State private var gap: CGFloat = 0
    /// The tab layout from Settings, live: switching it reorders the very
    /// overview that is on screen.
    @AppStorage(PreferenceKeys.tabLayout) private var storedLayout = ""

    private var layout: TabLayout {
        TabLayout(rawValue: storedLayout) ?? TabLayout.stored(in: AppServices.preferences)
    }

    private enum DragAxis { case sideways, up, ignored }
    /// The grid's one decision per finger: a swipe that sets off to the left
    /// is the spaces drawer's pull, one to the right a card's, and up and down
    /// belong to the scroll view. Nil until the
    /// finger has moved far enough to tell, and nil again the moment the
    /// gesture ends — even when it is cancelled, which never reaches
    /// `onEnded` and would leave a plain state stuck on the last answer.
    @GestureState private var gridDragIsSideways: Bool?
    /// A grid card being swiped to the right to close it, and how far. Gesture
    /// state, so a swipe that is cancelled springs the card back as well.
    @GestureState(resetTransaction: Transaction(animation: .spring(duration: 0.3, bounce: 0.15)))
    private var gridSwipe: GridSwipe?
    /// The grid card on its way off to the right after a swipe that closes it.
    @State private var thrownGridCardID: String?

    /// One finger on a grid card. Left is the spaces drawer's pull, up and
    /// down the scroll's, so only a swipe that starts to the right moves it.
    private struct GridSwipe {
        let id: String
        let sideways: Bool
        var x: CGFloat = 0
    }

    init(
        pages: OpenPagesStore,
        spaces: [ZenSpace],
        saveKind: SaveKind,
        hiddenCardID: String?,
        expandingCardID: String?,
        expansion: CGFloat,
        gridFrames: GridCardFrames,
        excludedCardID: String?,
        reveal: CGFloat,
        aheadReveal: CGFloat,
        topInset: CGFloat,
        bottomClearance: CGFloat,
        onOpenSettings: (() -> Void)? = nil,
        canSendToDevice: Bool = false,
        onSendToDevice: ((URL, String) -> Void)? = nil,
        onOpen: @escaping (OpenPage) -> Void
    ) {
        self.pages = pages
        self.spaces = spaces
        self.saveKind = saveKind
        self.hiddenCardID = hiddenCardID
        self.expandingCardID = expandingCardID
        self.expansion = expansion
        self.gridFrames = gridFrames
        self.excludedCardID = excludedCardID
        self.reveal = reveal
        self.aheadReveal = aheadReveal
        self.topInset = topInset
        self.bottomClearance = bottomClearance
        self.onOpenSettings = onOpenSettings
        self.canSendToDevice = canSendToDevice
        self.onSendToDevice = onSendToDevice
        self.onOpen = onOpen
        let ordered = pages.deckOrder.filter { $0.id != excludedCardID }
        _order = State(initialValue: ordered.map(\.id))
        // Right after a swipe the page on screen need not be the front card.
        let start = pages.activeID.flatMap { id in ordered.firstIndex { $0.id == id } }
            ?? max(0, ordered.count - 1)
        _focus = State(initialValue: CGFloat(start))
    }

    private var visiblePages: [OpenPage] {
        let open = pages.pages.filter { $0.id != excludedCardID }
        let known = order.compactMap { id in open.first { $0.id == id } }
        // A popup can arrive while the deck is up; it is the newest.
        return known + open.filter { !order.contains($0.id) }
    }

    var body: some View {
        GeometryReader { proxy in
            let deck = PageDeckGeometry(screen: proxy.size, count: CGFloat(visiblePages.count), topInset: topInset)
            // The gestures sit on the screen-filling container, as they do at
            // HEAD, so a swipe may start above, below or beside a card and
            // still page the deck or pull the spaces over it.
            Group {
                if layout == .grid {
                    stack(deck)
                        // No deck moves in the grid, but the spaces drawer is
                        // still pulled over the browser by a sideways swipe,
                        // as it is past the deck's last card.
                        .simultaneousGesture(gridDrawerPullGesture())
                } else {
                    stack(deck)
                        // The deck's own moves only: the grid scrolls instead.
                        .simultaneousGesture(deckGesture(deck))
                        .simultaneousGesture(drawerPullGesture(deck))
                }
            }
            // A card is the page at the size the window gives it now. Turning
            // the iPhone changes that size, so the pages still on screen have
            // their picture taken again; a card left with the other
            // orientation's picture showed a crop of the page. Pages with no
            // live view keep the picture they have.
            .task(id: proxy.size) {
                // The web view lays out at the new size first, after the
                // rotation's own animation: a picture asked for sooner is the
                // page still laid out for the old width, white to one side.
                try? await Task.sleep(for: .milliseconds(500))
                guard !Task.isCancelled else { return }
                await pages.refreshShots()
            }
            .modifier(OptionalDrawerDragCancellation(drawer: spacesDrawer, dragging: pullingDrawer))
            // A flick can still be settling when the drawer is grabbed: the
            // deck ends it at once, so it does not glide on inside the card
            // while the card moves aside.
            .onChange(of: spacesDrawer?.isTracking ?? false) { _, tracking in
                if tracking { stopDeckSettle() }
            }
            .onChange(of: spacesDrawer?.isOpen ?? false) { _, open in
                if open { stopDeckSettle() }
            }
            // On the spaces drawer, the spaces open from here and only here.
            .overlay(alignment: .trailing) {
                if let spacesDrawer, reveal > 0.99 {
                    DrawerGrip(drawer: spacesDrawer)
                        .padding(.bottom, bottomClearance / 2)
                }
            }
        }
        // The cards are laid out from the reader's origin, so the finger is
        // read from there too. In global space it would be off by the side
        // strip on iPhone Duo.
        .coordinateSpace(.named(Self.deckSpace))
        // Top to bottom like the page, but not into a safe area at the side:
        // iPhone Duo keeps its status bar and camera in a strip there, and the
        // page ends before it. Measured over the full width, every card would
        // be a little wider than its page, and the page would jump sideways
        // and resize as it turns into its card.
        .ignoresSafeArea(edges: .vertical)
        // Settings sits in the deck's top corner, under the status bar. Only
        // once the deck has come to rest, so it never rides a transition.
        .overlay(alignment: .topTrailing) {
            if let onOpenSettings, reveal > 0.99 {
                // The overlay already keeps out of the status bar's safe area.
                settingsButton(onOpenSettings)
                    .padding(.top, 8)
                    .padding(.trailing, 20)
            }
        }
        .onChange(of: pages.pages.map(\.id)) { _, _ in
            // A page can go without passing through `close`: a popup that
            // closes itself, a page that expires. The deck must rest on a
            // card that still exists: the cards it shows, which leave out the
            // one the page on screen stands in for.
            let last = CGFloat(max(0, visiblePages.count - 1))
            if focus > last { focus = last }
        }
        .alert(
            Text("browser.pin_failed"),
            isPresented: Binding(get: { pinError != nil }, set: { if !$0 { pinError = nil } })
        ) {
            Button("common.done", role: .cancel) {}
        } message: {
            Text(pinError ?? "")
        }
        .sheet(item: $bookmarkTarget) { target in
            BrowserBookmarkSheet(draft: target.draft, model: target.model, scheme: scheme)
        }
        // A private page that locks takes its bookmark sheet along, as the
        // browser's own Save does.
        .onReceive(NotificationCenter.default.publisher(for: PrivateTabLock.didLock)) { _ in
            if let target = bookmarkTarget, PrivateTabLock.shared.isLocked(page: target.model.privateLockID) {
                bookmarkTarget = nil
            }
        }
    }

    /// Everything the overview draws, deck or grid. One screen-filling view,
    /// so the gestures attached to it answer a touch anywhere on the screen.
    private func stack(_ deck: PageDeckGeometry) -> some View {
        ZStack {
            backdrop
                .ignoresSafeArea()

            if pages.pages.isEmpty {
                emptyState
                    .padding(.bottom, bottomClearance)
                    .opacity(Double(reveal))
            } else if layout == .grid {
                grid(width: deck.screen.width)
                if let id = expandingCardID,
                   let page = visiblePages.first(where: { $0.id == id }),
                   let cell = gridFrames.frames[id] {
                    GridCardFlight(
                        page: page,
                        store: pages,
                        cell: cell,
                        target: CGRect(
                            x: 0,
                            y: deck.topInset,
                            width: deck.screen.width,
                            height: deck.pageHeight
                        ),
                        expansion: expansion
                    )
                    .transition(.identity)
                    .allowsHitTesting(false)
                }
            } else {
                cards(deck)
            }
        }
    }

    // MARK: - Deck

    private func cards(_ deck: PageDeckGeometry) -> some View {
        ZStack {
            let cards = visiblePages
            let lifted = liftedID.flatMap { id in cards.firstIndex { $0.id == id } }
            let closedFocus = lifted.map { focusAfterClosing($0, count: cards.count) } ?? focus
            ForEach(Array(cards.enumerated()), id: \.element.id) { index, page in
                // Where the lifted card is going to leave a hole, the others
                // are already on their way into it. The card itself stays.
                let closing = lifted != nil && index != lifted
                let place = closing && index > lifted! ? CGFloat(index) - gap : CGFloat(index)
                let deckFocus = closing ? focus + (closedFocus - focus) * gap : focus
                OpenPageCard(
                    page: page,
                    store: pages,
                    isCurrent: page.id == pages.activeID,
                    hidesPicture: page.id == hiddenCardID,
                    isFrontCard: index == cards.count - 1,
                    size: deck.cardSize,
                    offset: place - deckFocus,
                    reveal: reveal,
                    isExpanding: page.id == expandingCardID,
                    expansion: page.id == expandingCardID ? expansion : 0,
                    onOpen: {
                        // The deck parts around the card in the same move:
                        // the cards on top of it run off, it never jumps in
                        // front of them.
                        withAnimation(PageDeckGeometry.openMotion) { focus = CGFloat(index) }
                        onOpen(page)
                    },
                    onClose: { close(page) }
                ) {
                    menu(for: page)
                }
                .modifier(DeckCardPlacement(
                    deck: deck,
                    index: place,
                    focus: deckFocus,
                    reveal: place > deckFocus ? min(reveal, aheadReveal) : reveal,
                    lift: page.id == liftedID ? lift : 0,
                    expansion: page.id == expandingCardID ? expansion : 0,
                    // A lifted card already counts as gone for the deck's end, so
                    // the others settle once instead of moving again when it goes.
                    count: max(1, deck.count - gap)
                ))
                // Further right is further on top, as with the running apps.
                .zIndex(Double(index))
            }
        }
        .allowsHitTesting(reveal > 0.99)
    }

    // MARK: - Grid

    /// The tab grid: two columns of page cards, top to bottom, the way Safari
    /// lays its tabs out. The same cards as the deck — picture, name, close —
    /// and the same long-press menu, only arranged in a list instead.
    private func grid(width: CGFloat) -> some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVGrid(
                    columns: [
                        GridItem(.flexible(), spacing: 14),
                        GridItem(.flexible(), spacing: 14)
                    ],
                    alignment: .center,
                    spacing: 20
                ) {
                    ForEach(visiblePages) { page in
                        gridCard(page, screenWidth: width)
                            .opacity(Double(reveal))
                            .id(page.id)
                    }
                }
                .padding(.horizontal, 20)
                // The gear floats in the top corner over this scroll view: the
                // first row starts under it, not behind it.
                .padding(.top, topInset + 68)
                // Room for the dock at the end of the scroll, with air under
                // the last row's title.
                .padding(.bottom, bottomClearance + 32)
            }
            .scrollIndicators(.hidden)
            .allowsHitTesting(reveal > 0.99)
            // Like Safari's tab grid, it opens on the tab the reader came
            // from, even when that is not one of the first cells.
            .onAppear {
                guard let activeID = pages.activeID else { return }
                proxy.scrollTo(activeID, anchor: .center)
            }
        }
    }

    private func gridCard(_ page: OpenPage, screenWidth: CGFloat) -> some View {
        let swipe = gridSwipeOffset(of: page, screenWidth: screenWidth)
        return VStack(alignment: .leading, spacing: 8) {
            Group {
                if page.model.isPrivate {
                    PrivatePageCover()
                } else {
                    OpenPageShot(page: page, store: pages)
                }
            }
            .aspectRatio(Self.gridCardAspect, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: Self.gridCorner, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: Self.gridCorner, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
            }
            // The page flies into this picture and grows back out of it, so
            // the browser has to know where it is; the page itself stands
            // in for it while it is on its way.
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .named(Self.deckSpace)) } action: {
                gridFrames.frames[page.id] = $0
            }
            .opacity(page.id == hiddenCardID || page.id == expandingCardID ? 0 : 1)

            HStack(spacing: 6) {
                if page.model.isPrivate {
                    Image("incognito")
                        .resizable()
                        .scaledToFit()
                        .foregroundStyle(Color.secondary)
                        .frame(width: 14, height: 11)
                } else if let url = page.url {
                    Favicon(urlString: url.absoluteString, size: 14)
                }
                Text(gridTitle(page))
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Color.primary)
                    .lineLimit(1)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 2)
        }
        // The whole card opens its page: picture, title row and the gap
        // between them. The close button sits on top of this tap and takes
        // its own taps.
        .contentShape(Rectangle())
        .onTapGesture { onOpen(page) }
        .overlay(alignment: .topLeading) { closeButton(page) }
        // A swipe to the right throws the card away, the way Safari's tab
        // grid closes a tab with a swipe. It fades as it goes.
        .offset(x: swipe)
        .opacity(1 - Double(min(0.7, swipe / max(screenWidth, 1))))
        .simultaneousGesture(gridSwipeGesture(page, screenWidth: screenWidth))
        .contextMenu { menu(for: page) }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(Text(verbatim: gridTitle(page)))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction(.default) { onOpen(page) }
        .accessibilityAction(named: Text("kept.close_page")) { close(page) }
        .accessibilityHidden(spacesDrawer?.isOpen == true)
        .task { await pages.loadShot(of: page) }
        // A cell the scroll leaves behind lets go of its picture, the way the
        // deck's cards far from the focus do (see `pages.dropShot`): the store
        // keeps it only when the page is the active one, lives in a web view or
        // is not kept, and the file can give it back. A layout switch to the
        // deck takes every cell with it, and there the deck wants the pictures
        // its cards need: only a cell the grid itself leaves behind lets go.
        .onDisappear {
            gridFrames.frames[page.id] = nil
            guard TabLayout.stored(in: AppServices.preferences) == .grid else { return }
            pages.dropShot(of: page)
        }
    }

    /// How far a grid card has been swiped to the right.
    private func gridSwipeOffset(of page: OpenPage, screenWidth: CGFloat) -> CGFloat {
        if thrownGridCardID == page.id { return screenWidth }
        guard let gridSwipe, gridSwipe.id == page.id else { return 0 }
        return gridSwipe.x
    }

    /// Right closes the card: far enough, or flicked, and it flies off and
    /// the grid closes the gap; short of that it springs back. Left stays the
    /// spaces drawer's, so the card never follows the finger that way.
    private func gridSwipeGesture(_ page: OpenPage, screenWidth: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 12, coordinateSpace: .global)
            .updating($gridSwipe) { value, swipe, _ in
                if swipe == nil {
                    let width = value.translation.width
                    swipe = GridSwipe(
                        id: page.id,
                        sideways: width > 0 && width > abs(value.translation.height) * 1.2
                    )
                }
                guard swipe?.sideways == true, spacesDrawer?.isTracking != true else { return }
                swipe?.x = max(0, value.translation.width)
            }
            .onEnded { value in
                guard thrownGridCardID == nil, spacesDrawer?.isTracking != true else { return }
                let width = value.translation.width
                guard width > 0, width > abs(value.translation.height) * 1.2 else { return }
                let flicked = width > 30 && value.predictedEndTranslation.width > screenWidth * 0.6
                guard width > screenWidth * 0.3 || flicked else { return }
                withAnimation(.easeOut(duration: 0.2)) { thrownGridCardID = page.id }
                Task { @MainActor in
                    try? await Task.sleep(for: .milliseconds(200))
                    close(page)
                    thrownGridCardID = nil
                }
            }
    }

    /// A page's entry in the grid: the same name the deck's card shows.
    private func gridTitle(_ page: OpenPage) -> String {
        page.model.isPrivate ? String(localized: "kept.private_tab") : page.title
    }

    private func closeButton(_ page: OpenPage) -> some View {
        Button {
            close(page)
        } label: {
            Image(systemName: "xmark")
                .font(.system(size: 11, weight: .bold))
                .foregroundStyle(Palette.ink(scheme))
                .frame(width: 24, height: 24)
                .background(.ultraThinMaterial, in: Circle())
                // The glyph stays 24 pt; the button answers a full 44 pt box,
                // so a near miss closes the card instead of opening its page.
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text("kept.close_page"))
    }

    private static let deckSpace = "OpenPagesOverview.deck"
    /// A grid card's shape: about a phone page's width for its height.
    private static let gridCardAspect: CGFloat = 0.66
    /// A grid card's corner on screen.
    static let gridCorner: CGFloat = 16

    /// One finger, one decision: sideways moves the deck, up lifts the card
    /// under the finger. Both follow the finger exactly and hand its speed on.
    private func deckGesture(_ deck: PageDeckGeometry) -> some Gesture {
        DragGesture(minimumDistance: 8, coordinateSpace: .named(Self.deckSpace))
            .onChanged { value in
                // Once the drawer moves, the swipe is the drawer's: a flick's
                // settle must not carry the deck on, and the pull's own first
                // points must not page the deck behind an already moving card.
                if let spacesDrawer, spacesDrawer.isTracking || spacesDrawer.progress > 0 {
                    if dragAxis == .sideways { dragAxis = .ignored }
                    return
                }
                if dragAxis == nil { chooseAxis(for: value, in: deck) }
                switch dragAxis {
                case .sideways:
                    let start = dragStartFocus ?? focus
                    let position = start - value.translation.width / span(deck)
                    let last = CGFloat(max(0, visiblePages.count - 1))
                    // On the spaces drawer, past the last card the browser
                    // moves aside instead (see `drawerPullGesture`) and the
                    // deck holds. While the card moves, this space moves with
                    // it, so the drawer's own pull decides, not this one.
                    if let spacesDrawer, position > last {
                        focus = last
                        return
                    }
                    focus = rubberBanded(position)
                case .up:
                    let height = value.translation.height
                    // Up is one to one. Down gives a little and comes back.
                    lift = height < 0 ? height : 70 * (1 - exp(-height / 140))
                    gap = min(0.4, max(0, -lift) / max(deck.cardSize.height * 0.75, 1))
                default:
                    break
                }
            }
            .onEnded { value in
                let axis = dragAxis
                dragAxis = nil
                dragStartFocus = nil
                // The drawer settles the swipe it took over, from the card
                // the deck was stopped on.
                if let spacesDrawer, spacesDrawer.isTracking || spacesDrawer.progress > 0 { return }
                switch axis {
                case .sideways:
                    settle(velocity: value.velocity.width, in: deck)
                case .up: releaseLift(value, in: deck)
                default: break
                }
            }
    }

    /// The deck and the spaces are one row: a swipe to the left that runs
    /// past the last card goes on to pull the browser aside, in the same
    /// move. Measured on the screen, since the deck's own space moves with
    /// the browser card and in it the finger would seem to stand still.
    private func drawerPullGesture(_ deck: PageDeckGeometry) -> some Gesture {
        DragGesture(minimumDistance: 8, coordinateSpace: .global)
            .updating($pullingDrawer) { _, pulling, _ in pulling = true }
            .onChanged { value in
                // The deck steps aside once the drawer is the one moving, but
                // its finger is still the drawer's pull.
                guard let drawer = spacesDrawer, let start = dragStartFocus,
                      dragAxis == .sideways || drawer.isTracking else { return }
                let last = CGFloat(max(0, visiblePages.count - 1))
                // Points the finger has gone past the place where the deck
                // reached its last card.
                let pull = (start - last) * span(deck) - value.translation.width
                if pull > 0 || drawer.isTracking { drawer.track(max(0, pull)) }
            }
            .onEnded { value in
                guard let drawer = spacesDrawer, drawer.isTracking else { return }
                drawer.endTracking(velocity: -value.velocity.width)
            }
    }

    /// The grid's share of the deck's pull: the grid scrolls vertically, so
    /// a sideways swipe is free to pull the spaces drawer over the browser,
    /// the way a swipe past the deck's last card does.
    private func gridDrawerPullGesture() -> some Gesture {
        DragGesture(minimumDistance: 8, coordinateSpace: .global)
            .updating($pullingDrawer) { _, pulling, _ in pulling = true }
            // The one decision is latched here, in the gesture's own state:
            // SwiftUI drops it when the finger lifts or the gesture is
            // cancelled, so the next pull starts from nothing.
            .updating($gridDragIsSideways) { value, sideways, _ in
                if sideways == nil {
                    sideways = Self.startsDrawerPull(value.translation)
                }
            }
            .onChanged { value in
                guard let drawer = spacesDrawer else { return }
                // The latched answer, or the same rule on the travel so far if
                // this is the very first event and it has not landed yet.
                let sideways = gridDragIsSideways ?? Self.startsDrawerPull(value.translation)
                guard sideways || drawer.isTracking else { return }
                // The grid sits where the deck's last card is, so the pull is
                // the finger's travel alone.
                let pull = -value.translation.width
                if pull > 0 || drawer.isTracking { drawer.track(max(0, pull)) }
            }
            .onEnded { value in
                guard let drawer = spacesDrawer, drawer.isTracking else { return }
                drawer.endTracking(velocity: -value.velocity.width)
            }
    }

    /// Only a swipe that sets off to the left pulls the drawer. One that sets
    /// off to the right is a grid card being thrown away, and stays that even
    /// when the finger turns back past where it started.
    private static func startsDrawerPull(_ translation: CGSize) -> Bool {
        translation.width < 0 && abs(translation.width) > abs(translation.height)
    }

    /// How far the finger travels to move the deck by one card.
    private func span(_ deck: PageDeckGeometry) -> CGFloat {
        max(deck.screen.width * 0.5, 1)
    }

    private func chooseAxis(for value: DragGesture.Value, in deck: PageDeckGeometry) {
        let width = abs(value.translation.width)
        let height = abs(value.translation.height)
        if width > height {
            dragAxis = .sideways
            dragStartFocus = focus
        } else if let id = cardID(at: value.startLocation, in: deck) {
            dragAxis = .up
            liftedID = id
            lift = 0
        } else {
            dragAxis = .ignored
        }
    }

    /// The topmost card under the finger.
    private func cardID(at point: CGPoint, in deck: PageDeckGeometry) -> String? {
        let cards = visiblePages
        for index in cards.indices.reversed()
        where deck.frame(index: CGFloat(index), focus: focus).contains(point) {
            return cards[index].id
        }
        return nil
    }

    private func rubberBanded(_ position: CGFloat) -> CGFloat {
        let last = CGFloat(max(0, visiblePages.count - 1))
        if position < 0 { return position * 0.3 }
        if position > last { return last + (position - last) * 0.3 }
        return position
    }

    /// Ends a settle still on its way, on the card it was going to. While the
    /// drawer moves, the deck has to move as one piece with it; a spring that
    /// went on would read as the cards scrolling inside the moving card.
    private func stopDeckSettle() {
        let rest = focus.rounded()
        // The state already holds where the spring ends, so setting it again
        // changes nothing. A hair past it, with animations off, is a real
        // change: that update ends the spring at once, on its card. The exact
        // card goes back on the next turn, unseen.
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) {
            focus = rest + 0.0001
        }
        DispatchQueue.main.async {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                focus = rest
            }
        }
    }

    /// The deck coasts on at the finger's speed and comes to rest on a card.
    private func settle(velocity: CGFloat, in deck: PageDeckGeometry) {
        let last = CGFloat(max(0, visiblePages.count - 1))
        let cardsPerSecond = -velocity / span(deck)
        let coasted = focus + cardsPerSecond * 0.18
        let reach = max(focus.rounded() - 4, min(focus.rounded() + 4, coasted.rounded()))
        let target = min(last, max(0, reach))
        let distance = target - focus
        let speed = distance == 0 ? 0 : min(12, max(-12, cardsPerSecond / distance))
        withAnimation(.interpolatingSpring(duration: 0.42, bounce: 0, initialVelocity: speed)) {
            focus = target
        }
    }

    /// Thrown or pulled far enough the card leaves over the top; otherwise it
    /// drops back into the deck.
    private func releaseLift(_ value: DragGesture.Value, in deck: PageDeckGeometry) {
        guard let id = liftedID, let page = visiblePages.first(where: { $0.id == id }) else {
            liftedID = nil
            lift = 0
            return
        }
        let thrown = value.velocity.height < -700
        guard lift < 0, thrown || lift < -deck.cardSize.height * 0.22 else {
            let speed = lift == 0 ? 0 : min(12, max(-12, -value.velocity.height / lift))
            withAnimation(.interpolatingSpring(duration: 0.46, bounce: 0.32, initialVelocity: speed)) {
                lift = 0
                gap = 0
            } completion: {
                if lift == 0 { liftedID = nil }
            }
            return
        }
        AppServices.haptics.selectionChanged()
        let destination = -deck.screen.height
        let distance = destination - lift
        let speed = distance == 0 ? 0 : min(8, max(0, value.velocity.height / distance))
        withAnimation(
            .interpolatingSpring(duration: 0.3, bounce: 0, initialVelocity: speed),
            completionCriteria: .logicallyComplete
        ) {
            lift = destination
            gap = 1
        } completion: {
            close(page)
        }
    }

    // MARK: - Backdrop

    /// The app's own background, the one the overview always had. While a
    /// card grows into its page the page stays hidden behind it: only the
    /// status bar's strip, which is no part of a card, lets the page's own
    /// show through as the deck goes.
    private var backdrop: some View {
        // One fog, whole, behind both parts: the status bar's strip and the
        // deck are windows onto it, so the artwork never squeezes into a
        // strip and never restarts halfway down the screen.
        let holds = expandingCardID != nil
        return NebelwaldBackground()
            .mask {
                VStack(spacing: 0) {
                    Color.black
                        .frame(height: topInset)
                        .opacity(Double(reveal))
                    Color.black
                        .opacity(holds ? 1 : Double(reveal))
                }
            }
        // Nothing reaches the browser underneath.
        .contentShape(Rectangle())
        .onTapGesture {}
        .task(id: pages.activeID ?? pages.pages.first?.id) {
            if let page = pages.active ?? pages.pages.first { await pages.loadShot(of: page) }
        }
    }

    // MARK: - Settings

    /// The dock's own round glass control, in the deck's top corner. It is the
    /// only way into Settings from the browser now that the spaces carry no
    /// action bar.
    private func settingsButton(_ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: "gearshape")
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(Palette.ink(scheme))
                .frame(
                    width: MiniBrowserChromeMetrics.overviewDockHeight,
                    height: MiniBrowserChromeMetrics.overviewDockHeight
                )
                .contentShape(Capsule())
                .floatingGlassCapsule()
        }
        .buttonStyle(PressedButtonStyle())
        .accessibilityLabel(Text("Settings"))
        .accessibilityHidden(spacesDrawer?.isOpen == true)
    }

    // MARK: - Empty

    private var emptyState: some View {
        VStack(spacing: 8) {
            Text("kept.empty_title")
                .font(.system(size: 20, weight: .semibold))
                .foregroundStyle(Color.primary)
            Text("kept.empty_message")
                .font(.system(size: 15))
                .foregroundStyle(Color.secondary)
                .multilineTextAlignment(.center)
        }
        .padding(.horizontal, 40)
    }

    // MARK: - Menu

    /// Long press. Pin to space offers each space and, for a pin, its folders:
    /// the choice the browser's Pin offers.
    @ViewBuilder
    private func menu(for page: OpenPage) -> some View {
        if let url = page.url {
            if !spaces.isEmpty {
                Menu {
                    ForEach(spaces) { space in
                        let folders = saveKind == .pinned ? PinDestinationModel.folderEntries(in: space) : []
                        if folders.isEmpty {
                            Button(space.name) { pin(page, url: url, to: PinDestination(spaceId: space.id)) }
                        } else {
                            Menu(space.name) {
                                Button(space.name) { pin(page, url: url, to: PinDestination(spaceId: space.id)) }
                                ForEach(folders, id: \.folderId) { folder in
                                    Button(String(repeating: "   ", count: folder.depth) + folder.name) {
                                        pin(page, url: url, to: PinDestination(spaceId: space.id, folderId: folder.folderId))
                                    }
                                }
                            }
                        }
                    }
                } label: {
                    Label {
                        // A save as a normal tab reads as one, as the browser's own Save does.
                        Text(saveKind == .normal ? "kept.save_to_space" : "kept.pin_to_space")
                    } icon: {
                        Image(systemName: "pin")
                    }
                }
            }

            // A locked private card keeps its page under the cover: no sheet for it.
            if page.model.canBookmarkPage, !BookmarksSaving.effectiveSources().isEmpty,
               !PrivateTabLock.shared.isLocked(page: page.model.privateLockID) {
                Button {
                    beginBookmark(page)
                } label: {
                    Label {
                        Text("bookmark.add")
                    } icon: {
                        Image(systemName: "bookmark")
                    }
                }
            }

            SwiftUI.ShareLink(item: url) {
                Label {
                    Text("browser.share")
                } icon: {
                    Image(systemName: "square.and.arrow.up")
                }
            }

            if let onSendToDevice,
               SendToDeviceMenu.isVisible(signedIn: canSendToDevice, isPrivate: page.model.isPrivate, url: url) {
                Button {
                    onSendToDevice(url, page.model.pageTitle)
                } label: {
                    Label {
                        Text("send_tab.title")
                    } icon: {
                        Image(systemName: "laptopcomputer.and.iphone")
                    }
                }
            }
        }

        Divider()

        Button(role: .destructive) {
            close(page)
        } label: {
            Label {
                Text("kept.close_page")
            } icon: {
                Image(systemName: "xmark")
            }
        }
    }

    // MARK: - Actions

    /// The cards close the gap: the next one slides in from the right, the
    /// last one hands the focus to the card before it.
    private func close(_ page: OpenPage) {
        let cards = visiblePages
        guard let index = cards.firstIndex(where: { $0.id == page.id }) else { return }
        let target = focusAfterClosing(index, count: cards.count)
        withAnimation(.spring(duration: 0.34, bounce: 0)) {
            _ = pages.close(page.id)
            focus = target
            if liftedID == page.id {
                liftedID = nil
                lift = 0
                gap = 0
            }
        }
    }

    private func focusAfterClosing(_ index: Int, count: Int) -> CGFloat {
        var target = focus.rounded()
        if CGFloat(index) < target { target -= 1 }
        return min(CGFloat(max(0, count - 2)), max(0, target))
    }

    /// The bookmark sheet for a card's page, as the page's own Save opens it.
    private func beginBookmark(_ page: OpenPage) {
        Task { @MainActor in
            guard let draft = await page.model.prepareBookmarkDraft(),
                  !PrivateTabLock.shared.isLocked(page: page.model.privateLockID) else { return }
            bookmarkTarget = BookmarkTarget(draft: draft, model: page.model)
        }
    }

    /// Once the page belongs to a space it leaves the list; a failed write
    /// leaves it where it was.
    private func pin(_ page: OpenPage, url: URL, to destination: PinDestination) {
        let kind = saveKind
        Task { @MainActor in
            do {
                try await AppServices.pinWriter.addTab(
                    url: url,
                    title: page.title,
                    to: destination.spaceId,
                    // Normal tabs are never placed in a folder.
                    folderId: kind == .normal ? nil : destination.folderId,
                    kind: kind
                )
                AppServices.haptics.pinSucceeded()
                close(page)
            } catch {
                pinError = error.zenUserMessage
            }
        }
    }
}

/// Cards this far from the deck's focus hold their picture; the others let go
/// of it once the disk can give it back. A card ahead is off screen past about
/// 1.4 cards (`PageDeckGeometry.frame`); cards behind tuck in with a sliver of
/// at least a few points up to about 5 cards back. One card of margin on top.
private let pictureCardsAhead: CGFloat = 3
private let pictureCardsBehind: CGFloat = 6
/// `focus` jumps to where an animation ends, so a card can still be crossing
/// the screen after it left the window: it lets go only once the deck's
/// longest move (0.42 s) is over.
private let pictureDropDelay: Duration = .milliseconds(600)

/// One page: the whole screen in small, its icon and name above it.
private struct OpenPageCard<Menu: View>: View {
    let page: OpenPage
    let store: OpenPagesStore
    let isCurrent: Bool
    let hidesPicture: Bool
    /// Nothing lies on top of this card, so its name has the whole width.
    let isFrontCard: Bool
    let size: CGSize
    let offset: CGFloat
    let reveal: CGFloat
    /// Growing to the whole screen: it casts nothing that could show through
    /// when it fades into the live page.
    let isExpanding: Bool
    /// 1 is grown to the whole page.
    let expansion: CGFloat
    var onOpen: () -> Void
    var onClose: () -> Void
    @ViewBuilder var menu: () -> Menu

    @Environment(\.colorScheme) private var scheme
    @Environment(\.spacesDrawer) private var spacesDrawer

    private let iconSide: CGFloat = 22
    private let headerInset: CGFloat = 20
    private let iconGap: CGFloat = 8
    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: PageDeckGeometry.cornerRadius, style: .continuous)
    }

    /// Near enough the deck's focus to hold its picture.
    private var isNear: Bool {
        offset > -pictureCardsBehind && offset < pictureCardsAhead
    }

    /// Up to the icon of the card lying on top.
    private var nameWidth: CGFloat {
        let room = isFrontCard ? size.width - headerInset * 2 : size.width * 0.727 - 12
        return max(0, room - iconSide - iconGap)
    }

    /// A private page keeps its site to itself: one name for all of them.
    private var cardTitle: String {
        page.model.isPrivate ? String(localized: "kept.private_tab") : page.title
    }

    var body: some View {
        Group {
            if page.model.isPrivate {
                PrivatePageCover()
            } else {
                OpenPageShot(page: page, store: store)
            }
        }
            .frame(width: size.width, height: size.height)
            .overlay {
                Color.black
                    .modifier(DeckCardDim(offset: offset, isDark: scheme == .dark))
                    .allowsHitTesting(false)
            }
            .clipShape(CardOutline(radius: PageDeckGeometry.cornerRadius, expansion: expansion))
            // Dark: the shadow is lost on the background, so a faint light rim
            // draws each card's edge over the one below.
            .overlay {
                if scheme == .dark && !isExpanding {
                    shape
                        .strokeBorder(Color.white.opacity(0.14), lineWidth: 0.75)
                        .allowsHitTesting(false)
                }
            }
            // One picture, so the page's color under it never shows through
            // while the card fades.
            .compositingGroup()
            // Light: every card in the pile adds its own to the one below.
            .shadow(color: .black.opacity(isExpanding ? 0 : 0.26), radius: 14, x: -3, y: 0)
            .opacity(hidesPicture ? 0 : 1)
            .overlay(alignment: .topLeading) {
                header.offset(x: headerInset, y: -(iconSide + 8))
            }
            .contentShape(shape)
            .contentShape(.contextMenuPreview, shape)
            .onTapGesture(perform: onOpen)
            .contextMenu { menu() }
            .accessibilityElement(children: .contain)
            .accessibilityLabel(isCurrent ? Text(verbatim: "\(cardTitle), \(String(localized: "kept.current_page"))") : Text(verbatim: cardTitle))
            .accessibilityAddTraits(.isButton)
            .accessibilityAction(.default, onOpen)
            .accessibilityAction(named: Text("kept.close_page")) { onClose() }
            .accessibilityHidden(hidesPicture || spacesDrawer?.isOpen == true)
            .task(id: isNear) {
                if isNear {
                    await store.loadShot(of: page)
                } else {
                    // Cancelled when the card comes back before the deck has settled.
                    try? await Task.sleep(for: pictureDropDelay)
                    guard !Task.isCancelled else { return }
                    store.dropShot(of: page)
                }
            }
    }

    private var header: some View {
        HStack(spacing: iconGap) {
            icon
                .modifier(DeckHeaderFade(offset: offset, reveal: reveal, isName: false))
            Text(cardTitle)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(Color.primary)
                .lineLimit(1)
                .frame(maxWidth: nameWidth, alignment: .leading)
                .modifier(DeckHeaderFade(offset: offset, reveal: reveal, isName: true))
        }
        .allowsHitTesting(false)
    }

    @ViewBuilder
    private var icon: some View {
        if page.model.isPrivate {
            Image("incognito")
                .resizable()
                .scaledToFit()
                .foregroundStyle(Color.primary)
                .frame(width: iconSide, height: iconSide)
        } else if let url = page.url {
            Favicon(urlString: url.absoluteString, size: iconSide)
                .shadow(color: .black.opacity(0.28), radius: 4, y: 2)
        } else {
            RoundedRectangle(cornerRadius: 5.5, style: .continuous)
                .fill(Color.secondary.opacity(0.25))
                .frame(width: iconSide, height: iconSide)
                .overlay {
                    Image(systemName: "globe")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(Color.secondary)
                }
        }
    }
}

/// Where the grid's cards are, in the overview's space, for the browser to
/// fly its page into and out of. A plain reference, not observed: the cells
/// write it on every scroll, and only a flight's start reads it.
@MainActor
final class GridCardFrames {
    var frames: [String: CGRect] = [:]
}

/// A tapped grid card growing out of its cell into the whole page. The
/// picture keeps the page's width-to-height and its top edge, so the cell's
/// crop opens up into the full page as the card grows; the live page takes
/// over under it once it is there.
private struct GridCardFlight: View, Animatable {
    let page: OpenPage
    let store: OpenPagesStore
    let cell: CGRect
    let target: CGRect
    var expansion: CGFloat

    var animatableData: CGFloat {
        get { expansion }
        set { expansion = newValue }
    }

    var body: some View {
        let t = expansion
        let rect = CGRect(
            x: cell.minX + (target.minX - cell.minX) * t,
            y: cell.minY + (target.minY - cell.minY) * t,
            width: cell.width + (target.width - cell.width) * t,
            height: cell.height + (target.height - cell.height) * t
        )
        // The page's own shape at this width: never shorter than the cell.
        let pictureHeight = max(rect.height, rect.width * target.height / max(target.width, 1))
        let late = min(1, max(0, (t - 0.7) / 0.3))
        let top = OpenPagesOverview.gridCorner * (1 - late * late * (3 - 2 * late))
        let bottom = OpenPagesOverview.gridCorner
            + (max(OpenPagesOverview.gridCorner, DisplayCorners.radius) - OpenPagesOverview.gridCorner) * t
        Group {
            if page.model.isPrivate {
                PrivatePageCover()
            } else {
                OpenPageShot(page: page, store: store)
            }
        }
        .frame(width: rect.width, height: pictureHeight)
        .frame(width: rect.width, height: rect.height, alignment: .top)
        .clipShape(UnevenRoundedRectangle(
            topLeadingRadius: top,
            bottomLeadingRadius: bottom,
            bottomTrailingRadius: bottom,
            topTrailingRadius: top,
            style: .continuous
        ))
        .position(x: rect.midX, y: rect.midY)
    }
}

/// A card's outline. Grown back into its page, the card meets the status
/// bar's strip with a straight edge, so its top corners square off, but only
/// over the last stretch: until then it is a card like the others.
private struct CardOutline: Shape {
    let radius: CGFloat
    var expansion: CGFloat

    var animatableData: CGFloat {
        get { expansion }
        set { expansion = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let late = min(1, max(0, (expansion - 0.7) / 0.3))
        let top = radius * (1 - late * late * (3 - 2 * late))
        return UnevenRoundedRectangle(
            topLeadingRadius: top,
            bottomLeadingRadius: radius,
            bottomTrailingRadius: radius,
            topTrailingRadius: top,
            style: .continuous
        ).path(in: rect)
    }
}

/// The page as it looked when it was last on screen, on its own color; its
/// favicon until then. Only the page: the status bar's strip is not part of
/// a card. The card loads and lets go of the picture.
struct OpenPageShot: View {
    let page: OpenPage
    let store: OpenPagesStore

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            (page.model.themeColor ?? Palette.background(scheme))
            if let image = page.shot {
                Color.clear
                    .overlay(alignment: .top) {
                        Image(uiImage: image)
                            .resizable()
                            .scaledToFill()
                    }
                    .clipped()
            } else if let url = page.url {
                Favicon(urlString: url.absoluteString, size: 36)
            }
        }
    }
}

/// The page count in a rounded square, the way Safari shows open tabs.
struct PageCountBadge: View {
    let count: Int
    var side: CGFloat = 22

    var body: some View {
        Text(verbatim: count > 99 ? "99+" : "\(count)")
            .font(.system(size: side > 22 ? 14 : 13, weight: .heavy, design: .rounded))
            .lineLimit(1)
            .padding(.horizontal, 4)
            .frame(minWidth: side, minHeight: side)
            .overlay(
                RoundedRectangle(cornerRadius: side * 0.32, style: .continuous)
                    .strokeBorder(lineWidth: 2)
            )
    }
}

/// A private page in the overview, and on its way there: no picture of the
/// site, only the private page's dark surface, its eyes and its name, in the
/// system's own white.
///
/// Laid out at a card's size and only scaled to the size it is shown at: the
/// flying page is the whole screen, and type set at that size takes other
/// letter widths than the card's, so the name would shift as the card takes over.
struct PrivatePageCover: View {
    /// A focused card's width on a phone, where the layout below is set.
    private static let cardWidth: CGFloat = 276

    var body: some View {
        GeometryReader { geometry in
            ZStack {
                Palette.background(.dark)
                VStack(spacing: 10) {
                    Image("incognito")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 44, height: 35)
                    Text("browser.incognito")
                        .zenFont(17, weight: .semibold, design: .rounded)
                }
                .foregroundStyle(.secondary)
                .fixedSize()
                .scaleEffect(geometry.size.width / Self.cardWidth)
            }
            .frame(width: geometry.size.width, height: geometry.size.height)
        }
        .environment(\.colorScheme, .dark)
    }
}

/// `DrawerDragCancellation` for a view that may not sit on a drawer.
private struct OptionalDrawerDragCancellation: ViewModifier {
    let drawer: SpacesDrawer?
    let dragging: Bool

    func body(content: Content) -> some View {
        if let drawer {
            content.modifier(DrawerDragCancellation(drawer: drawer, dragging: dragging))
        } else {
            content
        }
    }
}

/// A card's page and the bookmark sheet's starting point for it.
private struct BookmarkTarget: Identifiable {
    let draft: MiniBrowserModel.BookmarkDraft
    let model: MiniBrowserModel
    var id: UUID { draft.id }
}
