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

    /// `fog` with 15% black mixed in: the corners' deepening, dark enough to
    /// hold the eye at the edges without turning grey.
    static let cornerFog = Color(
        .sRGB,
        red: 108 * 0.85 / 255,
        green: 152 * 0.85 / 255,
        blue: 123 * 0.85 / 255,
        opacity: 1
    )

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

/// The Nebelwald backdrop: the base, the fog over it, the sand grain on top.
///
/// Lay it out as a background, `NebelwaldBackground().ignoresSafeArea()` on a
/// screen that runs under the status bar. It draws no controls and takes no
/// touches: the screen's own content stays the only thing readable by touch or
/// VoiceOver.
struct NebelwaldBackground: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.displayScale) private var displayScale

    var body: some View {
        GeometryReader { proxy in
            let size = proxy.size
            ZStack {
                Nebelwald.base(scheme)
                if size.width > 0, size.height > 0 {
                    NebelwaldFog(size: size)
                        // A defocused photo, not flat blobs: the fog layer is
                        // blurred on its own, and the base underneath stays
                        // crisp.
                        .blur(radius: Self.blurRadius)
                        .opacity(scheme == .dark ? 0.08 : 0.34)
                    grain
                }
            }
            .clipped()
        }
        .allowsHitTesting(false)
    }

    /// A strong, even defocus. The fog is padded before it is blurred, so the
    /// visible edge never fades into the base.
    private static let blurRadius: CGFloat = 40

    @ViewBuilder
    private var grain: some View {
        if let tile = scheme == .dark ? Nebelwald.darkGrain : Nebelwald.lightGrain {
            // One noise pixel per device pixel: sharp and fine, never 3 × 3 blocks.
            Image(decorative: tile, scale: displayScale)
                .resizable(resizingMode: .tile)
                .opacity(scheme == .dark ? 0.03 : 0.05)
                .blendMode(scheme == .dark ? .screen : .multiply)
        }
    }
}

/// The fog alone, at the colour and shape the design fixes: green fill, a
/// pale core a little above the middle, and four deepened corners.
///
/// It is drawn `bleed` points past the visible rect on every side so the blur
/// has fog to sample instead of the base. The gradients themselves are
/// measured from the visible rect, so the padding changes nothing on screen.
private struct NebelwaldFog: View {
    let size: CGSize

    private let bleed: CGFloat = 120

    private var canvas: CGSize {
        CGSize(width: size.width + bleed * 2, height: size.height + bleed * 2)
    }

    private var visible: CGRect {
        CGRect(x: bleed, y: bleed, width: size.width, height: size.height)
    }

    var body: some View {
        ZStack {
            Rectangle()
                .fill(Nebelwald.fog)
            Rectangle()
                .fill(
                    RadialGradient(
                        stops: [
                            .init(color: .white, location: 0),
                            .init(color: Nebelwald.light, location: 0.35),
                            .init(color: Nebelwald.fog, location: 1)
                        ],
                        center: unit(x: visible.midX, y: visible.minY + visible.height * 0.45),
                        startRadius: 0,
                        endRadius: 0.75 * max(size.width, size.height)
                    )
                )
            corner(x: visible.minX, y: visible.minY, opacity: 1)
            corner(x: visible.maxX, y: visible.maxY, opacity: 1)
            corner(x: visible.maxX, y: visible.minY, opacity: 0.6)
            corner(x: visible.minX, y: visible.maxY, opacity: 0.6)
        }
        .frame(width: canvas.width, height: canvas.height)
    }

    /// One corner pulled back towards `cornerFog`, fading out at `0.55 × width`.
    private func corner(x: CGFloat, y: CGFloat, opacity: Double) -> some View {
        Rectangle()
            .fill(
                RadialGradient(
                    stops: [
                        .init(color: Nebelwald.cornerFog, location: 0),
                        .init(color: Nebelwald.cornerFog.opacity(0), location: 1)
                    ],
                    center: unit(x: x, y: y),
                    startRadius: 0,
                    endRadius: 0.55 * size.width
                )
            )
            .opacity(opacity)
    }

    private func unit(x: CGFloat, y: CGFloat) -> UnitPoint {
        UnitPoint(x: x / canvas.width, y: y / canvas.height)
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
