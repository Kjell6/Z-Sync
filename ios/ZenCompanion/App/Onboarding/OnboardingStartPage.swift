import SwiftUI

struct StartCards: View {
    @Binding var selection: LaunchDestination
    /// Zen Spaces is a choice only once the Zen account is signed in.
    let showsSpaces: Bool
    @Environment(\.colorScheme) private var scheme

    /// Titles only, on slim cards: four fit where three used to, and the
    /// picture above gets the room back.
    var body: some View {
        cards
    }

    private var cards: some View {
        let ink = Palette.ink(scheme)
        return VStack(spacing: 8) {
            ForEach(LaunchDestination.allCases.filter { showsSpaces || $0 != .spaces }) { destination in
                OnboardingChoiceCard(
                    title: title(destination),
                    detail: nil,
                    selected: selection == destination,
                    height: 54,
                    action: { selection = destination }
                ) {
                    if destination == .tabs {
                        AppSwitcherGlyph(tint: ink)
                    } else {
                        Image(systemName: symbol(destination))
                            .font(.system(size: 20, weight: .semibold))
                            .foregroundStyle(ink.opacity(0.75))
                    }
                }
            }
        }
        .padding(.horizontal, 20)
    }

    private func symbol(_ destination: LaunchDestination) -> String {
        switch destination {
        case .search: "magnifyingglass"
        case .tabs: "square.grid.2x2"
        case .lastTab: "clock.arrow.circlepath"
        case .spaces: "laptopcomputer"
        }
    }

    private func title(_ destination: LaunchDestination) -> String {
        switch destination {
        case .search: destination.title
        case .tabs: destination.title
        case .lastTab: destination.title
        case .spaces: String(localized: "onboarding.start.zen_spaces")
        }
    }
}

/// One screen for all the start choices, moving between them the way the
/// app does, one step at a time: the bar swipes on to an empty new tab (or,
/// in the tab switcher, the plus adds one to the front of the deck and it
/// opens) and the search comes up on it; the page shrinks into the tab switcher's deck;
/// the newest card, in front, grows back into its page; the deck slides
/// aside for the Zen spaces drawer.
struct StartPreview: View {
    let selection: LaunchDestination
    @Environment(\.colorScheme) private var scheme
    /// How far the empty new tab has joined the tab switcher's deck.
    @State private var newPage: CGFloat = 0
    @State private var searchOpen = false
    @State private var deck: CGFloat = 0
    @State private var drawer: CGFloat = 0
    /// 2 is the newest page; 3 the empty new tab after it.
    @State private var swipe: CGFloat = 2

    private static let step = Animation.spring(response: 0.5, dampingFraction: 0.88)
    private static let shrink = Animation.spring(response: 0.6, dampingFraction: 0.88)
    private static let slide = Animation.spring(response: 0.6, dampingFraction: 0.92)
    private static let quick = Animation.spring(response: 0.42, dampingFraction: 0.9)

    var body: some View {
        MockScreen {
            ZStack(alignment: .topLeading) {
                SpacesDrawerPage()
                ZStack(alignment: .bottom) {
                    // The newest tab is the last one, in front of the deck.
                    BrowserScene(
                        swipe: swipe, deck: deck, focus: 2 + newPage, showsHeaders: true,
                        contentOrder: [2, 1, 0],
                        domains: ["github.com", "youtube.com", "aurora-guide.com", ""],
                        newPageAfter: true,
                        newPage: newPage
                    )
                    Color.black.opacity(searchOpen ? 0.06 : 0)
                    SearchLayerMock(essentials: SearchLayerMock.coolSites, text: "", rows: [], keyboard: true)
                        .frame(width: MockScreenSize.width - 16)
                        .padding(.bottom, 8)
                        .offset(y: searchOpen ? 0 : MockScreenSize.height)
                }
                .frame(width: MockScreenSize.width, height: MockScreenSize.height)
                .overlay(Color.black.opacity(0.47 * drawer))
                .clipShape(RoundedRectangle(cornerRadius: 54 * min(1, drawer * 8), style: .continuous))
                .shadow(color: .black.opacity(0.18 * drawer), radius: 18, x: 4)
                .offset(x: -SpacesDrawerPage.travel * drawer)
            }
            .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .topLeading)
        }
        .onAppear {
            swipe = selection == .search ? 3 : 2
            newPage = selection == .search ? 1 : 0
            searchOpen = selection == .search
            deck = Self.showsDeck(selection) ? 1 : 0
            drawer = selection == .spaces ? 1 : 0
        }
        .task(id: selection) {
            let wantsSearch = selection == .search
            let wantsDeck = Self.showsDeck(selection)
            let wantsDrawer = selection == .spaces
            // Undo what is in the way first, in the reverse order it came.
            // Quick, so the new choice does not keep you waiting.
            if searchOpen && !wantsSearch {
                withAnimation(Self.step) { searchOpen = false }
                try? await Task.sleep(for: .seconds(0.18))
                if Task.isCancelled { return }
            }
            if swipe > 2.5 && !wantsSearch {
                if wantsDeck {
                    // The new tab shrinks into the deck and leaves it in
                    // one motion.
                    withAnimation(Self.quick) { deck = 1; newPage = 0 }
                    try? await Task.sleep(for: .seconds(wantsDrawer ? 0.25 : 0.35))
                    if Task.isCancelled { return }
                    swipe = 2
                } else {
                    // The bar swipes back to the page before.
                    withAnimation(Self.slide) { swipe = 2 }
                    try? await Task.sleep(for: .seconds(0.4))
                    if Task.isCancelled { return }
                    newPage = 0
                }
            }
            if Task.isCancelled { return }
            // Picked again before the new tab had opened: it goes as it came.
            if swipe < 2.5 && newPage > 0 && !wantsSearch {
                withAnimation(Self.quick) { newPage = 0 }
            }
            if drawer > 0.5 && !wantsDrawer {
                withAnimation(Self.quick) { drawer = 0 }
                try? await Task.sleep(for: .seconds(0.25))
            }
            if Task.isCancelled { return }
            if wantsSearch {
                if swipe < 2.5 {
                    if deck > 0.5 {
                        // In the tab switcher: the plus adds an empty tab
                        // to the front of the deck, and it opens.
                        withAnimation(Self.quick) { newPage = 1 }
                        try? await Task.sleep(for: .seconds(0.32))
                        if Task.isCancelled { return }
                        swipe = 3
                        withAnimation(Self.shrink) { deck = 0 }
                    } else {
                        // On a page: swipe the bar on to an empty new tab.
                        newPage = 1
                        withAnimation(Self.slide) { swipe = 3 }
                    }
                    try? await Task.sleep(for: .seconds(0.45))
                }
                if Task.isCancelled { return }
                if !searchOpen {
                    withAnimation(Self.step) { searchOpen = true }
                }
                return
            }
            if (deck > 0.5) != wantsDeck {
                withAnimation(Self.shrink) { deck = wantsDeck ? 1 : 0 }
                if wantsDrawer { try? await Task.sleep(for: .seconds(0.3)) }
            }
            if Task.isCancelled { return }
            if wantsDrawer && drawer < 0.5 {
                withAnimation(Self.shrink) { drawer = 1 }
            }
        }
    }

    /// The tab switcher, and Zen Spaces, whose drawer opens beside it.
    private static func showsDeck(_ destination: LaunchDestination) -> Bool {
        destination == .tabs || destination == .spaces
    }

}

/// The settings' tab-layout picture of the app-switcher deck, without its
/// frame: three cards fanned to the right.
private struct AppSwitcherGlyph: View {
    let tint: Color

    var body: some View {
        ZStack {
            card(tint.opacity(0.3)).scaleEffect(0.82).offset(x: -7)
            card(tint.opacity(0.55)).scaleEffect(0.91).offset(x: -3)
            card(tint).offset(x: 3)
        }
        .frame(width: 30, height: 30)
    }

    private func card(_ fill: Color) -> some View {
        RoundedRectangle(cornerRadius: 3, style: .continuous)
            .fill(fill)
            .frame(width: 14, height: 24)
    }
}
