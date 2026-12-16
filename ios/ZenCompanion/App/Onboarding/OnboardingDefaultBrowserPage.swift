import SwiftUI

/// What being the default browser means, in one picture: a link in Messages,
/// in Mail and in Notes. Each is a screen of its own: a tap on the link
/// switches over to Tara inside it, the way iOS switches between apps, then
/// the whole screen is swiped away for the next one.
struct DefaultBrowserDemo: View {
    private static let samples = LinkSample.allCases

    /// The screen in front, and how far the next one has pushed it away.
    @State private var current = 0
    @State private var swipe: CGFloat = 0
    /// Both apps are drawn back a little while they change places.
    @State private var drawnBack = false
    /// Tara is in front of the app the link was in.
    @State private var opened = false
    @State private var pressed = false
    @State private var fingerShown = false
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var next: Int { (current + 1) % Self.samples.count }

    var body: some View {
        OnboardingFitScaled(size: MockScreenSize.screen) {
            ZStack {
                ForEach(Array(Self.samples.enumerated()), id: \.element) { index, sample in
                    screen(sample, inFront: index == current)
                        .modifier(ScreenSwipe(position: index == current ? -swipe : 1 - swipe))
                        .opacity(index == current || index == next ? 1 : 0)
                }
            }
        }
        .padding(.horizontal, 24)
        .accessibilityHidden(true)
        .task(id: reduceMotion) { await play() }
    }

    /// One phone screen with the app and, beside it, Tara.
    private func screen(_ sample: LinkSample, inFront: Bool) -> some View {
        let opened = inFront && opened
        let drawnBack = inFront && drawnBack
        return ZStack {
            // Behind the apps while they are drawn back.
            LinearGradient(
                colors: [Color(red: 0.36, green: 0.49, blue: 0.42), Color(red: 0.16, green: 0.25, blue: 0.20)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            LinkAppScreen(sample: sample, pressed: inFront && pressed)
                .modifier(AppCard(side: opened ? -1 : 0, drawnBack: drawnBack))
            sample.page
                .overlay(alignment: .bottom) {
                    BrowserChromeMock(domains: [sample.domain], pageCount: 1)
                        // The pages are light; dark glass turns gray on them.
                        .environment(\.colorScheme, .light)
                }
                .modifier(AppCard(side: opened ? 0 : 1, drawnBack: drawnBack))
            MockFingertip(color: scheme == .dark ? .white : .black)
                .scaleEffect(pressed ? 1 : 1.4)
                .opacity(inFront && fingerShown ? 1 : 0)
                .position(sample.fingertip)
        }
        .frame(width: MockScreenSize.width, height: MockScreenSize.height)
        .clipShape(RoundedRectangle(cornerRadius: AppCard.corner, style: .continuous))
        .shadow(color: .black.opacity(0.18), radius: 30, y: 14)
    }

    private func play() async {
        // The setting may change in the middle of a round: start clean.
        show(0, opened: reduceMotion)
        // Standing still, the page in Tara says the most.
        if reduceMotion { return }
        do {
            while true {
                try await Task.sleep(for: .seconds(1.3))
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
                withAnimation(.easeOut(duration: 0.28)) { pressed = true }
                try await Task.sleep(for: .seconds(0.36))
                withAnimation(.easeIn(duration: 0.14)) { fingerShown = false }
                // Back a little, over to Tara, and up to full size again.
                withAnimation(.spring(response: 0.32, dampingFraction: 1)) { drawnBack = true }
                try await Task.sleep(for: .seconds(0.2))
                withAnimation(.spring(response: 0.5, dampingFraction: 0.95)) { opened = true }
                try await Task.sleep(for: .seconds(0.32))
                withAnimation(.spring(response: 0.42, dampingFraction: 0.86)) { drawnBack = false }
                try await Task.sleep(for: .seconds(2.2))
                withAnimation(.spring(response: 0.6, dampingFraction: 0.95)) { swipe = 1 }
                try await Task.sleep(for: .seconds(0.9))
                show(next, opened: false)
            }
        } catch {}
    }

    /// Puts a screen in front, at rest, without any movement.
    private func show(_ index: Int, opened: Bool) {
        var still = Transaction()
        still.disablesAnimations = true
        withTransaction(still) {
            current = index
            swipe = 0
            drawnBack = false
            self.opened = opened
            pressed = false
            fingerShown = false
        }
    }
}

/// An app in the app switch: in front at 0, beside it at -1 or 1, and
/// smaller while it is drawn back.
private struct AppCard: ViewModifier {
    let side: CGFloat
    let drawnBack: Bool

    static let corner: CGFloat = 54
    /// Two apps keep a little room between them.
    private static let span = MockScreenSize.width + 24
    private static let smaller: CGFloat = 0.84

    func body(content: Content) -> some View {
        content
            .clipShape(RoundedRectangle(cornerRadius: Self.corner, style: .continuous))
            .shadow(color: .black.opacity(drawnBack ? 0.3 : 0), radius: 18, y: 8)
            .offset(x: side * Self.span)
            .scaleEffect(drawnBack ? Self.smaller : 1)
    }
}

/// A whole screen on its way: in front at 0, gone to the left at -1, waiting
/// on the right at 1. Where the display is wider than that, it fades out
/// before it stops.
private struct ScreenSwipe: ViewModifier, Animatable {
    var position: CGFloat

    nonisolated var animatableData: CGFloat {
        get { position }
        set { position = newValue }
    }

    func body(content: Content) -> some View {
        content
            .offset(x: position * 520)
            .opacity(min(1, max(0, (1 - abs(position)) * 4)))
    }
}

extension View {
    /// Runs `perform` with the system's new answer once the reader is back
    /// from its Default Apps page. `away` is set when they leave for it.
    func onReturnFromDefaultBrowserSettings(away: Binding<Bool>, perform: @escaping (Bool) -> Void) -> some View {
        modifier(DefaultBrowserReturn(away: away, perform: perform))
    }
}

private struct DefaultBrowserReturn: ViewModifier {
    @Binding var away: Bool
    let perform: (Bool) -> Void
    @Environment(\.scenePhase) private var scenePhase

    func body(content: Content) -> some View {
        content.onChange(of: scenePhase) { _, phase in
            guard phase == .active, away else { return }
            away = false
            perform(DefaultBrowser().refresh())
        }
    }
}
