import SwiftUI

enum OnboardingFeature: String, CaseIterable, Identifiable {
    case peek, bookmarks, essentials, gestures
    var id: String { rawValue }

    var title: String {
        switch self {
        case .peek: String(localized: "onboarding.more.peek")
        case .bookmarks: String(localized: "onboarding.more.bookmarks")
        case .essentials: String(localized: "onboarding.more.essentials")
        case .gestures: String(localized: "onboarding.more.gestures")
        }
    }

    var hint: String {
        switch self {
        case .peek: String(localized: "onboarding.more.peek.hint")
        case .bookmarks: String(localized: "onboarding.more.bookmarks.hint")
        case .essentials: String(localized: "onboarding.more.essentials.hint")
        case .gestures: String(localized: "onboarding.more.gestures.hint")
        }
    }
}

struct MorePreview: View {
    let feature: OnboardingFeature

    var body: some View {
        MoreScene(feature: feature)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

/// One glass element per feature; the one being shown turns solid.
struct MoreList: View {
    @Binding var selection: OnboardingFeature
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let ink = Palette.ink(scheme)
        VStack(spacing: 6) {
            ForEach(OnboardingFeature.allCases) { feature in
                let on = selection == feature
                Button {
                    withAnimation(.spring(response: 0.4, dampingFraction: 0.85)) { selection = feature }
                } label: {
                    // Large type puts the hint under the name.
                    let line = typeSize.isAccessibilitySize
                        ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
                        : AnyLayout(HStackLayout())
                    line {
                        Text(verbatim: feature.title)
                            .zenFont(17, weight: .semibold, design: .rounded)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text(verbatim: feature.hint).zenFont(13, design: .rounded).opacity(0.65)
                    }
                    .padding(.vertical, 6)
                    .foregroundStyle(on ? Palette.onInk(scheme) : ink)
                    .padding(.horizontal, 20)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background { if on { Capsule().fill(ink) } }
                    .contentShape(Capsule())
                    .onboardingGlass(Capsule(), interactive: true)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(.horizontal, 20)
    }
}

/// "More to discover" as one app, used the whole time: picking a feature
/// leaves the last one the way it came, back to the article, and goes on from
/// there into the new one, whose run then repeats. Like the start page.
private struct MoreScene: View {
    let feature: OnboardingFeature
    @State private var swipe: CGFloat = 0
    @State private var focus: CGFloat = 0
    @State private var deck: CGFloat = 0
    @State private var drawer: CGFloat = 0
    @State private var folderOpen = false
    @State private var searchOpen = false
    @State private var essentials = 3
    @State private var peek = 0
    @State private var finger = CGPoint(x: 200, y: 520)
    @State private var fingerShown = false
    @State private var pressed = false

    private static let travel = BookmarksDrawerPage.travel
    private static let quick = Animation.spring(response: 0.4, dampingFraction: 0.9)
    private static let slide = Animation.spring(response: 0.6, dampingFraction: 0.92)
    private static let shrink = Animation.spring(response: 0.55, dampingFraction: 0.88)
    private static let step = Animation.spring(response: 0.5, dampingFraction: 0.88)

    var body: some View {
        MockScreen {
            ZStack(alignment: .topLeading) {
                BookmarksDrawerPage(folderOpen: folderOpen)
                ZStack(alignment: .bottom) {
                    BrowserScene(
                        swipe: swipe, deck: deck, focus: focus, showsHeaders: true,
                        domains: ["aurora-guide.com", "youtube.com", "github.com"],
                        linkHighlighted: peek == 1,
                        chromeAway: peek >= 2
                    )
                    PeekOverlay(step: peek)
                    Color.black.opacity(searchOpen ? 0.12 : 0)
                    // The keyboard up under the field says "search" at a glance.
                    SearchLayerMock(
                        essentials: Array(SearchLayerMock.coolSites.prefix(essentials)),
                        text: "", rows: [], keyboard: true
                    )
                    .frame(width: MockScreenSize.width - 16)
                    .padding(.bottom, 8)
                    .offset(y: searchOpen ? 0 : MockScreenSize.height)
                }
                .frame(width: MockScreenSize.width, height: MockScreenSize.height)
                .overlay(Color.black.opacity(0.47 * drawer))
                .clipShape(RoundedRectangle(cornerRadius: 54 * min(1, drawer * 8), style: .continuous))
                .shadow(color: .black.opacity(0.18 * drawer), radius: 18, x: 4)
                .offset(x: -Self.travel * drawer)
                MockFingertip()
                    .scaleEffect(pressed ? 0.8 : 1)
                    .position(finger)
                    .opacity(fingerShown ? 1 : 0)
            }
            .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .topLeading)
        }
        .animation(.spring(response: 0.45, dampingFraction: 0.75), value: essentials)
        .task(id: feature) {
            do {
                try await settle()
                try await play(feature)
            } catch {}
        }
    }

    private func wait(_ seconds: Double) async throws {
        try await Task.sleep(for: .seconds(seconds))
    }

    /// Back to the article, undoing what is open in the reverse order, but
    /// quickly: the switch should not keep the new feature waiting.
    private func settle() async throws {
        withAnimation(.easeOut(duration: 0.12)) { fingerShown = false; pressed = false }
        if peek > 0 {
            withAnimation(.spring(response: 0.3, dampingFraction: 0.9)) { peek = 0 }
            try await wait(0.25)
        }
        if searchOpen || folderOpen {
            withAnimation(Self.quick) { searchOpen = false; folderOpen = false }
            essentials = 3
            try await wait(0.2)
        }
        if drawer > 0 || deck > 0 || swipe != 0 {
            // Drawer, deck and tab go back in one motion.
            withAnimation(Self.quick) { drawer = 0; deck = 0; swipe = 0; focus = 0 }
            try await wait(0.4)
        }
        focus = 0
    }

    private func play(_ feature: OnboardingFeature) async throws {
        switch feature {
        case .peek:
            var lead = 0.3
            while true {
                try await wait(lead)
                lead = 0.8
                withAnimation(.easeOut(duration: 0.25)) { peek = 1 }
                try await wait(0.7)
                withAnimation(.spring(response: 0.42, dampingFraction: 0.84)) { peek = 2 }
                try await wait(1.0)
                withAnimation(.easeOut(duration: 0.25)) { peek = 3 }
                try await wait(0.3)
                withAnimation(.easeInOut(duration: 0.9)) { peek = 4 }
                try await wait(1.8)
                withAnimation(.spring(response: 0.38, dampingFraction: 0.9)) { peek = 0 }
                try await wait(0.4)
            }
        case .essentials:
            try await wait(0.25)
            withAnimation(Self.step) { searchOpen = true }
            while true {
                try await wait(1.0)
                for next in 4...6 {
                    essentials = next
                    try await wait(0.6)
                }
                try await wait(2.0)
                // They leave the way they came, and the run starts over.
                for next in (3...5).reversed() {
                    essentials = next
                    try await wait(0.45)
                }
            }
        case .bookmarks:
            // Up into the tab switcher, and along to the last card.
            // Quick on the way in: one pull up lands on the last card.
            try await wait(0.15)
            try await drag(from: CGPoint(x: 200, y: 520), to: CGPoint(x: 120, y: 400), Self.shrink, quick: true) {
                deck = 1; focus = 2
            }
            var first = true
            while true {
                // On past the last card, to the bookmarks.
                try await wait(first ? 0.05 : 0.6)
                try await drag(from: CGPoint(x: 330, y: 330), to: CGPoint(x: 40, y: 330), Self.slide, quick: first) { drawer = 1 }
                first = false
                // Tap the folder open, and closed again.
                try await wait(0.7)
                try await tap(at: BookmarksDrawerPage.folderPoint)
                withAnimation(.easeInOut(duration: 0.4)) { folderOpen = true }
                try await wait(2.2)
                try await tap(at: BookmarksDrawerPage.folderPoint)
                withAnimation(.easeInOut(duration: 0.4)) { folderOpen = false }
                // Swipe back to the tabs.
                try await wait(0.9)
                try await drag(from: CGPoint(x: 30, y: 330), to: CGPoint(x: 330, y: 330), Self.slide) { drawer = 0 }
            }
        case .gestures:
            while true {
                // Swipe the bar to the next tab.
                try await wait(0.9)
                try await drag(from: CGPoint(x: 300, y: 520), to: CGPoint(x: 80, y: 520), Self.slide) {
                    swipe = 1; focus = 1
                }
                // Pull the bar up into the tab switcher.
                try await wait(0.9)
                try await drag(from: CGPoint(x: 200, y: 520), to: CGPoint(x: 210, y: 400), Self.shrink) { deck = 1 }
                // Tap the card to go back into the tab.
                try await wait(1.2)
                try await tap(at: CGPoint(x: 200, y: 290))
                withAnimation(Self.shrink) { deck = 0 }
                // And swipe back to where it all began.
                try await wait(1.0)
                try await drag(from: CGPoint(x: 100, y: 520), to: CGPoint(x: 320, y: 520), Self.slide) {
                    swipe = 0; focus = 0
                }
            }
        }
    }

    /// The finger comes down, moves with the change, and lifts.
    private func drag(
        from start: CGPoint, to end: CGPoint, _ animation: Animation, quick: Bool = false,
        change: () -> Void
    ) async throws {
        finger = start
        withAnimation(.easeOut(duration: quick ? 0.1 : 0.2)) { fingerShown = true }
        try await wait(quick ? 0.12 : 0.25)
        withAnimation(animation) {
            change()
            finger = end
        }
        try await wait(quick ? 0.3 : 0.4)
        withAnimation(.easeOut(duration: 0.2)) { fingerShown = false }
    }

    /// The finger comes down on a point, presses, and lifts.
    private func tap(at point: CGPoint) async throws {
        finger = point
        withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
        try await wait(0.35)
        withAnimation(.easeOut(duration: 0.12)) { pressed = true }
        try await wait(0.14)
        withAnimation(.easeOut(duration: 0.15)) { pressed = false }
        withAnimation(.easeOut(duration: 0.2).delay(0.15)) { fingerShown = false }
    }
}
