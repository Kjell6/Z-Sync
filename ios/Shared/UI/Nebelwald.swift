import CoreGraphics
import SwiftUI

/// The Nebelwald redesign's colours and its one background: a soft green fog
/// with a bright core and fine sand grain over it. The fog is the app's own
/// artwork, not a placeholder: it is drawn from the same four colours every
/// time and never regenerated while it shows.
enum Nebelwald {
    /// The green the fog is made of.
    static let fog = Color(.sRGB, red: 108 / 255, green: 152 / 255, blue: 123 / 255, opacity: 1)
    /// The pale green at the fog's bright core.
    static let light = Color(.sRGB, red: 223 / 255, green: 236 / 255, blue: 223 / 255, opacity: 1)
    /// The redesign's accent, for the controls that sit on the fog.
    static let accent = Color(.sRGB, red: 82 / 255, green: 129 / 255, blue: 99 / 255, opacity: 1)
    /// The base under the fog in light mode.
    static let baseLight = Color(.sRGB, red: 248 / 255, green: 250 / 255, blue: 249 / 255, opacity: 1)
    /// The base under the fog in dark mode.
    static let baseDark = Color(.sRGB, red: 15 / 255, green: 20 / 255, blue: 17 / 255, opacity: 1)

    static func base(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? baseDark : baseLight
    }


    /// One 128 × 128 tile of grey pixel noise for the light background. Sharp,
    /// one pixel to the point, and built once for the whole app.
    static let lightGrain: CGImage? = noiseTile(inverted: false)
    /// The same noise, inverted, for dark mode's `.screen` grain.
    static let darkGrain: CGImage? = noiseTile(inverted: true)

    /// A fixed seed, so the grain is the same texture on every launch and in
    /// every screenshot instead of shimmering between builds.
    private static let noiseSeed: UInt64 = 0x5EED_9E37_79B9_7F4A
    private static let noiseSide = 128

    private static func noiseTile(inverted: Bool) -> CGImage? {
        let side = noiseSide
        guard let context = CGContext(
            data: nil,
            width: side,
            height: side,
            bitsPerComponent: 8,
            bytesPerRow: side,
            space: CGColorSpaceCreateDeviceGray(),
            bitmapInfo: CGImageAlphaInfo.none.rawValue
        ), let data = context.data else {
            return nil
        }
        let pixels = data.bindMemory(to: UInt8.self, capacity: side * side)
        var state = noiseSeed
        for index in 0..<(side * side) {
            // 64-bit LCG, the top bits kept: evenly spread and quiet to compute.
            state = state &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
            // Near-white: the grain must read as sand, not as dirt.
            let grey = UInt8(200 + (state >> 33) % 56)
            pixels[index] = inverted ? 255 - grey : grey
        }
        return context.makeImage()
    }
}

/// The Nebelwald backdrop: the base, soft green, sage and sand fog drifting
/// slowly over it, the sand grain on top. The same backdrop as the onboarding's
/// later pages, a touch quieter.
///
/// Lay it out as a background, `NebelwaldBackground().ignoresSafeArea()` on a
/// screen that runs under the status bar. It draws no controls and takes no
/// touches: the screen's own content stays the only thing readable by touch or
/// VoiceOver.
///
/// The drift is read off the clock, not started per view: every copy on screen
/// shows the same moment, so a backdrop handing over to another one in a
/// transition never jumps. Pass `drifts: false` while the backdrop is hidden,
/// so it stops redrawing.
struct NebelwaldBackground: View {
    var drifts = true

    @Environment(\.colorScheme) private var scheme
    @Environment(\.displayScale) private var displayScale
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// One drift there and back, in seconds.
    private static let period: TimeInterval = 18

    /// Where the drift stands at `date`, 0 to 1 and back, eased at both ends.
    static func drift(at date: Date) -> CGFloat {
        let half = period / 2
        let t = date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: period) / half
        let tri = t <= 1 ? t : 2 - t
        return CGFloat(tri * tri * (3 - 2 * tri))
    }

    var body: some View {
        let still = reduceMotion || !drifts
        GeometryReader { geo in
            let size = geo.size
            ZStack {
                Nebelwald.base(scheme)
                if size.width > 0, size.height > 0 {
                    TimelineView(.animation(minimumInterval: 1 / 30, paused: still)) { context in
                        NebelwaldFog(size: size, drift: reduceMotion ? 0 : Self.drift(at: context.date), scheme: scheme)
                    }
                    grain
                }
            }
            .frame(width: size.width, height: size.height)
            .clipped()
        }
        .allowsHitTesting(false)
    }

    @ViewBuilder
    private var grain: some View {
        if let tile = scheme == .dark ? Nebelwald.darkGrain : Nebelwald.lightGrain {
            // One noise pixel per device pixel: sharp and fine, never 3 × 3 blocks.
            Image(decorative: tile, scale: displayScale)
                .resizable(resizingMode: .tile)
                .opacity(scheme == .dark ? 0.03 : 0.06)
                .blendMode(scheme == .dark ? .screen : .multiply)
        }
    }
}

/// The fog alone, without base and grain, at one moment of its drift.
private struct NebelwaldFog: View {
    let size: CGSize
    let drift: CGFloat
    let scheme: ColorScheme
    var blur: CGFloat = 60

    private static let sage = Color(.sRGB, red: 0xA9 / 255, green: 0xC9 / 255, blue: 0xB8 / 255, opacity: 1)
    private static let sand = Color(.sRGB, red: 0xE8 / 255, green: 0xD5 / 255, blue: 0xBF / 255, opacity: 1)

    var body: some View {
        let w = size.width
        ZStack {
            blob(Nebelwald.fog, size: w * 1.15, x: lerp(0.12, -0.05), y: lerp(0.0, 0.08))
            blob(Self.sage, size: w * 1.0, x: lerp(0.85, 1.0), y: lerp(0.42, 0.30))
            blob(Self.sand, size: w * 0.9, x: lerp(0.3, 0.15), y: lerp(0.62, 0.70))
            blob(Nebelwald.fog, size: w * 1.1, x: lerp(0.75, 0.95), y: lerp(0.92, 1.02))
            blob(.white, size: w * 0.8, x: 0.5, y: lerp(0.5, 0.42))
        }
        .frame(width: size.width, height: size.height)
        .blur(radius: blur)
        .opacity(scheme == .dark ? 0.19 : 0.48)
    }

    private func lerp(_ a: CGFloat, _ b: CGFloat) -> CGFloat { a + (b - a) * drift }

    private func blob(_ color: Color, size side: CGFloat, x: CGFloat, y: CGFloat) -> some View {
        Circle()
            .fill(color)
            .frame(width: side, height: side)
            .position(x: size.width * x, y: size.height * y)
    }
}

/// The whole backdrop as a small still picture, for a widget's cards: a
/// phone screen of fog in miniature, stretched over the card, so the card
/// shows the full gradient and not one corner of it. Drawn small because a
/// widget has little memory for blurs. Android: `widget_space_fog`.
struct NebelwaldCard: View {
    @Environment(\.colorScheme) private var scheme

    private static let mini = CGSize(width: 120, height: 260)

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Nebelwald.base(scheme)
                NebelwaldFog(size: Self.mini, drift: 0, scheme: scheme, blur: 60 * Self.mini.width / 390)
                    .frame(width: Self.mini.width, height: Self.mini.height)
                    .clipped()
                    // A touch over the card, so no soft edge shows at its rim.
                    .scaleEffect(x: geo.size.width / Self.mini.width * 1.03, y: geo.size.height / Self.mini.height * 1.03)
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .clipped()
        }
    }
}

#Preview("Nebelwald — Light") {
    NebelwaldPreview()
        .preferredColorScheme(.light)
}

#Preview("Nebelwald — Dark") {
    NebelwaldPreview()
        .preferredColorScheme(.dark)
}

private struct NebelwaldPreview: View {
    var body: some View {
        VStack(spacing: 10) {
            Text("Nebelwald")
                .font(.system(size: 30, weight: .semibold, design: .rounded))
                .foregroundStyle(Nebelwald.accent)
            Text("Soft green fog, a pale core, fine sand grain.")
                .font(.system(size: 15))
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background { NebelwaldBackground().ignoresSafeArea() }
    }
}

