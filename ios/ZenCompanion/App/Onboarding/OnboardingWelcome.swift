import SwiftUI

/// The first page's own background: the tab switcher's Nebelwald, the same
/// greens and grain, deeper and with gray mist, but as a mesh that keeps flowing, stronger than on
/// the other pages.
struct WelcomeGradient: View {
    /// Off once it has faded out, so it does not draw every frame unseen.
    var flowing = true
    @Environment(\.colorScheme) private var scheme
    @Environment(\.displayScale) private var displayScale

    private static let sage = Color(red: 0xA9 / 255, green: 0xC9 / 255, blue: 0xB8 / 255)
    private static let deep = Color(red: 28 / 255, green: 48 / 255, blue: 38 / 255)
    private static let moss = Color(red: 0x3A / 255, green: 0x58 / 255, blue: 0x4A / 255)
    private static let sageDeep = Color(red: 0x5E / 255, green: 0x80 / 255, blue: 0x6E / 255)
    private static let fogDeep = Color(red: 0x7C / 255, green: 0x9C / 255, blue: 0x8A / 255)
    /// A lighter gray-green in place of the sand of the other pages.
    private static let mist = Color(red: 0x8E / 255, green: 0x9A / 255, blue: 0x95 / 255)

    private var colors: [Color] {
        let fog = Nebelwald.fog
        if scheme == .dark {
            let base = Nebelwald.baseDark
            let dim = fog.opacity(0.55)
            return [
                base, Self.deep, base,
                Self.deep, Nebelwald.accent.opacity(0.8), Self.deep,
                dim, base, Self.deep,
                base, Self.deep, dim,
            ]
        }
        // Deeper than the other pages, so the light mark, title and button
        // read on it; darkest at the bottom, where the text sits.
        return [
            Self.fogDeep, Self.sageDeep, Self.fogDeep,
            Self.sageDeep, Self.fogDeep, Self.moss,
            Self.mist, Self.sageDeep, Self.moss,
            Self.moss, Self.mist, Self.sageDeep,
        ]
    }

    var body: some View {
        ZStack {
            scheme == .dark ? Nebelwald.base(scheme) : Self.sageDeep
            TimelineView(.animation(minimumInterval: nil, paused: !flowing)) { timeline in
                let t = timeline.date.timeIntervalSinceReferenceDate
                if #available(iOS 18.0, *) {
                    MeshGradient(width: 3, height: 4, points: Self.points(t), colors: colors)
                } else {
                    fallback(t)
                }
            }
            if let tile = scheme == .dark ? Nebelwald.darkGrain : Nebelwald.lightGrain {
                Image(decorative: tile, scale: displayScale)
                    .resizable(resizingMode: .tile)
                    .opacity(scheme == .dark ? 0.03 : 0.06)
                    .blendMode(scheme == .dark ? .screen : .multiply)
            }
        }
        .allowsHitTesting(false)
    }

    /// The inner points wander slowly; the edges stay on the edges.
    private static func points(_ t: Double) -> [SIMD2<Float>] {
        func w(_ speed: Double, _ phase: Double, _ amount: Double) -> Float {
            Float(sin(t * speed + phase) * amount)
        }
        return [
            [0, 0], [0.5 + w(0.25, 0, 0.22), 0], [1, 0],
            [0, 0.33 + w(0.3, 1, 0.1)], [0.5 + w(0.28, 2, 0.2), 0.35 + w(0.35, 3, 0.12)], [1, 0.3 + w(0.25, 4, 0.1)],
            [0, 0.68 + w(0.3, 5, 0.1)], [0.45 + w(0.33, 6, 0.22), 0.66 + w(0.25, 7, 0.1)], [1, 0.7 + w(0.35, 8, 0.1)],
            [0, 1], [0.55 + w(0.25, 9, 0.22), 1], [1, 1],
        ]
    }

    private func fallback(_ t: Double) -> some View {
        ZStack {
            Circle().fill(Self.sage).frame(width: 420)
                .offset(x: CGFloat(sin(t * 0.3) * 80), y: -160)
            Circle().fill(Nebelwald.fog.opacity(0.6)).frame(width: 380)
                .offset(x: CGFloat(cos(t * 0.25) * 90) + 60, y: 60)
            Circle().fill(Self.mist).frame(width: 320)
                .offset(x: -90, y: CGFloat(sin(t * 0.35) * 60) + 240)
        }
        .blur(radius: 80)
        .opacity(scheme == .dark ? 0.3 : 0.8)
    }
}

/// The one color of the welcome: the mark's glass, the title, the dots and
/// the button are all this light, warm sage white, over the darker welcome fog.
func welcomeInk(_ scheme: ColorScheme) -> Color {
    Color(red: 0.92, green: 0.94, blue: 0.88)
}

/// How the welcome comes to rest: the title, dots and button come in
/// together once the mark is drawn.
let welcomeSettle = Animation.spring(duration: 0.9, bounce: 0.25)

/// How the welcome's deep background and light chrome fade into the next
/// pages, and back.
let welcomeFade = Animation.easeInOut(duration: 0.8)

/// The welcome: the two rings of the Z-Sync mark draw themselves in white
/// Liquid Glass, both at once, one each way round. Then the title, dots and button come
/// in together. Coming back to the page skips straight to the end. A tap on
/// the mark draws it again.
///
/// For a reader who had the app before, the same page says what the app is
/// called now and that nothing they used is gone.
struct WelcomeIntro: View {
    var opening: OnboardingOpening = .welcome
    let animated: Bool
    let onReady: () -> Void

    @State private var draw: CGFloat = 0
    @State private var settled = false
    @State private var replays = 0
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Group {
            switch opening {
            case .welcome: welcome
            case .update: update
            }
        }
        .task(id: replays) {
            // Coming back to the page, or with Reduce Motion: drawn at once.
            if replays == 0 && (!animated || reduceMotion) {
                draw = 1
                settled = true
                onReady()
                return
            }
            // A tap on the mark redraws only the mark.
            let withTitle = replays == 0
            draw = 0
            if withTitle { settled = false }
            try? await Task.sleep(for: .seconds(0.3))
            await run(duration: 1.6) { draw = $0 }
            guard withTitle else { return }
            withAnimation(welcomeSettle) {
                settled = true
                onReady()
            }
        }
    }

    /// Only once the page is complete: before that a tap would cancel the
    /// drawing that brings in the button.
    private func redraw() {
        if settled { replays += 1 }
    }

    private var welcome: some View {
        GeometryReader { geo in
            let h = geo.size.height
            let markSize = min(290, h * 0.52, geo.size.width * 0.72)
            ZStack {
                DrawnMark(progress: draw)
                    .frame(width: markSize, height: markSize)
                    .contentShape(Rectangle())
                    .onTapGesture(perform: redraw)
                    .position(x: geo.size.width / 2, y: h * 0.42)
                Text("onboarding.welcome.title")
                    .zenFont(36, weight: .bold, design: .rounded)
                    .foregroundStyle(welcomeInk(scheme))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 24)
                    .opacity(settled ? 1 : 0)
                    .offset(y: settled ? 0 : 16)
                    .position(x: geo.size.width / 2, y: h - 60)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text("onboarding.welcome.title"))
        .accessibilityAddTraits(.isHeader)
    }

    /// The mark takes what the text leaves free, so a long name or large type
    /// makes it smaller. With no room left at all, the page scrolls.
    private var update: some View {
        ViewThatFits(in: .vertical) {
            updatePage(scrolls: false)
            ScrollView {
                updatePage(scrolls: true)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    private func updatePage(scrolls: Bool) -> some View {
        VStack(spacing: 0) {
            GeometryReader { geo in
                let markSize = min(290, geo.size.height * 0.8, geo.size.width * 0.72)
                DrawnMark(progress: draw)
                    .frame(width: markSize, height: markSize)
                    .contentShape(Rectangle())
                    .onTapGesture(perform: redraw)
                    .position(x: geo.size.width / 2, y: geo.size.height * 0.52)
            }
            .frame(idealHeight: scrolls ? 160 : 80, maxHeight: scrolls ? 160 : .infinity)
            .accessibilityHidden(true)
            VStack(spacing: 12) {
                Text("onboarding.update.title \(AppRename.newName)")
                    .zenFont(36, weight: .bold, design: .rounded)
                    .accessibilityAddTraits(.isHeader)
                Text("onboarding.update.body")
                    .zenFont(17, design: .rounded)
                    .opacity(0.85)
                Link(destination: Legal.changelogURL) {
                    HStack(spacing: 5) {
                        Text("onboarding.update.changelog")
                        Image(systemName: "arrow.up.right")
                            .font(.system(size: 11, weight: .bold))
                            .accessibilityHidden(true)
                    }
                    .zenFont(15, weight: .semibold, design: .rounded)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
            }
            .foregroundStyle(welcomeInk(scheme))
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 28)
            .opacity(settled ? 1 : 0)
            .offset(y: settled ? 0 : 16)
            .allowsHitTesting(settled)
        }
    }

    /// Steps the drawing from 0 to 1 by hand, frame by frame, so the glass
    /// (whose shape SwiftUI cannot animate for it) moves smoothly.
    private func run(duration: Double, _ apply: (CGFloat) -> Void) async {
        let clock = ContinuousClock()
        let start = clock.now
        while !Task.isCancelled {
            let t = min(1, (clock.now - start) / .seconds(duration))
            apply(CGFloat(t))
            if t >= 1 { break }
            try? await Task.sleep(for: .milliseconds(8))
        }
    }
}

private func markEase(_ t: CGFloat) -> CGFloat {
    t < 0.5 ? 2 * t * t : 1 - pow(-2 * t + 2, 2) / 2
}

/// The Z-Sync mark, drawn in white Liquid Glass. Over `progress` 0...1 (1.6 s)
/// both rings draw together, one each way round, eased in and out.
private struct DrawnMark: View {
    var progress: CGFloat
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        // One ring each way round: both start together and close together.
        let shape = MarkShape(left: markEase(progress), right: markEase(progress))
        // Plain white: the glass lets the green fog through, which already
        // warms it about as much as the title.
        let tint = Color.white.opacity(scheme == .dark ? 0.5 : 0.7)
        // Glass clearly tinted, but still letting the fog through.
        if #available(iOS 26.0, *) {
            Color.clear
                .glassEffect(.regular.tint(tint), in: shape)
                .shadow(color: .black.opacity(0.05), radius: 6, y: 2)
        } else {
            Color.clear
                .background(.ultraThinMaterial, in: shape)
                .overlay(shape.fill(welcomeInk(scheme).opacity(0.6)))
                .shadow(color: .black.opacity(0.06), radius: 6, y: 2)
        }
    }
}

/// The two rings of the mark as one filled shape: equal ellipses, measured
/// on the 1024-point app icon, the right one in front of the left with a thin
/// gap around it. The left one draws from the bottom, the right one from the
/// top, the right one the other way round.
private struct MarkShape: Shape {
    var left: CGFloat
    var right: CGFloat

    var animatableData: AnimatablePair<CGFloat, CGFloat> {
        get { AnimatablePair(left, right) }
        set {
            left = newValue.first
            right = newValue.second
        }
    }

    private static let radii = CGSize(width: 237, height: 354)

    func path(in rect: CGRect) -> Path {
        let k = rect.width / 1024
        guard left > 0 || right > 0 else { return Path() }
        let line = StrokeStyle(lineWidth: 80 * k, lineCap: .round)
        let leftRing = ring(CGPoint(x: 425, y: 508), start: 90, clockwise: false, k: k, in: rect)
            .trimmedPath(from: 0, to: left)
        let rightRing = ring(CGPoint(x: 598, y: 513), start: -90, clockwise: true, k: k, in: rect)
            .trimmedPath(from: 0, to: right)
        guard right > 0 else { return leftRing.strokedPath(line) }
        let gap = rightRing.strokedPath(StrokeStyle(lineWidth: 112 * k, lineCap: .round))
        return leftRing.strokedPath(line).subtracting(gap).union(rightRing.strokedPath(line))
    }

    private func ring(_ center: CGPoint, start: Double, clockwise: Bool, k: CGFloat, in rect: CGRect) -> Path {
        var path = Path()
        path.addArc(
            center: .zero,
            radius: 1,
            startAngle: .degrees(start),
            endAngle: .degrees(start + (clockwise ? -360 : 360)),
            clockwise: clockwise
        )
        return path.applying(
            CGAffineTransform(scaleX: Self.radii.width * k, y: Self.radii.height * k)
                .concatenating(CGAffineTransform(translationX: rect.minX + center.x * k, y: rect.minY + center.y * k))
        )
    }
}
