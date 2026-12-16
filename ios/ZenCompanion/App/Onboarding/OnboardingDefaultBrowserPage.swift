import SwiftUI

/// What being the default browser means, in one picture: a link in Messages,
/// in Mail and in Notes. Each is a screen of its own: a tap on the link, and
/// Tara comes up over the app like a sheet, the app's edge still showing
/// above it. Then the whole screen is swiped away for the next one.
struct DefaultBrowserDemo: View {
    private static let samples = LinkSample.allCases
    private static let shape = RoundedRectangle(cornerRadius: 54, style: .continuous)
    /// The room the sheet leaves at the top, and its height below that.
    private static let sheetTop: CGFloat = 52
    private static let sheetHeight = MockScreenSize.height - sheetTop

    /// The screen in front, and how far the next one has pushed it away.
    @State private var current = 0
    @State private var swipe: CGFloat = 0
    /// Tara has come up over the app the link was in.
    @State private var opened = false
    /// The browser's bars follow the page a moment later.
    @State private var barsShown = false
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
        return ZStack {
            // Behind the app while it steps back.
            Color(red: 0.16, green: 0.25, blue: 0.20)
            LinkAppScreen(sample: sample, pressed: inFront && pressed)
                .overlay(Color.black.opacity(opened ? 0.28 : 0))
                .clipShape(Self.shape)
                .scaleEffect(opened ? 0.92 : 1)
            sample.page
                .frame(height: Self.sheetHeight, alignment: .top)
                .overlay(alignment: .bottom) {
                    BrowserChromeMock(domains: [sample.domain], pageCount: 1)
                        // The pages are light; dark glass turns gray on them.
                        .environment(\.colorScheme, .light)
                        .offset(y: inFront && barsShown ? 0 : 150)
                }
                .clipShape(RoundedRectangle(cornerRadius: 44, style: .continuous))
                .shadow(color: .black.opacity(0.3), radius: 20)
                .offset(y: Self.sheetTop / 2 + (opened ? 0 : Self.sheetHeight + 40))
            MockFingertip(color: scheme == .dark ? .white : .black)
                .scaleEffect(!fingerShown ? 1.25 : pressed ? 0.8 : 1)
                .opacity(inFront && fingerShown ? 1 : 0)
                .position(sample.fingertip)
        }
        .frame(width: MockScreenSize.width, height: MockScreenSize.height)
        .clipShape(Self.shape)
        .shadow(color: .black.opacity(0.18), radius: 30, y: 14)
    }

    private func play() async {
        // The setting may change in the middle of a round: start clean.
        show(0, opened: reduceMotion)
        // Standing still, the page in Tara says the most.
        if reduceMotion { return }
        do {
            while true {
                try await Task.sleep(for: .seconds(0.53))
                withAnimation(Self.inOut(0.3)) { fingerShown = true }
                try await Task.sleep(for: .seconds(0.31))
                withAnimation(.linear(duration: 0.14)) { pressed = true }
                try await Task.sleep(for: .seconds(0.14))
                withAnimation(.linear(duration: 0.14)) { pressed = false }
                try await Task.sleep(for: .seconds(0.2))
                withAnimation(Self.inOut(0.25)) { fingerShown = false }
                // Time to take in the tap before anything opens.
                try await Task.sleep(for: .seconds(0.35))
                withAnimation(Self.out(0.65)) { opened = true }
                try await Task.sleep(for: .seconds(0.3))
                withAnimation(Self.out(0.55)) { barsShown = true }
                try await Task.sleep(for: .seconds(1.6))
                withAnimation(Self.inOut(0.6)) { swipe = 1 }
                try await Task.sleep(for: .seconds(0.65))
                show(next, opened: false)
            }
        } catch {}
    }

    /// Fast off the mark, then a long, soft landing.
    private static func out(_ duration: Double) -> Animation {
        .timingCurve(0.25, 1, 0.5, 1, duration: duration)
    }

    private static func inOut(_ duration: Double) -> Animation {
        .timingCurve(0.65, 0, 0.35, 1, duration: duration)
    }

    /// Puts a screen in front, at rest, without any movement.
    private func show(_ index: Int, opened: Bool) {
        var still = Transaction()
        still.disablesAnimations = true
        withTransaction(still) {
            current = index
            swipe = 0
            self.opened = opened
            barsShown = opened
            pressed = false
            fingerShown = false
        }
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
            .opacity(min(1, max(0, (1 - abs(position)) * 10)))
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
