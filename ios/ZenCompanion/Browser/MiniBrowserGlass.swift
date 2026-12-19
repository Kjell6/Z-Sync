import SwiftUI

// MARK: - Liquid Glass View Modifier Helper

extension View {
    /// Untinted capsule. `interactive` is the same touch flex native glass
    /// buttons get.
    @ViewBuilder
    func liquidGlassCapsule(interactive: Bool = false) -> some View {
        if #available(iOS 26.0, *) {
            self.glassEffect(interactive ? .regular.interactive() : .regular, in: Capsule())
        } else {
            self
                .background(.ultraThinMaterial, in: Capsule())
                .overlay(
                    Capsule().strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.6)
                )
        }
    }

    /// Soft lift. No fill: the page stays what the glass samples.
    func floatingGlassShadow(scheme: ColorScheme) -> some View {
        shadow(
            color: Color.black.opacity(scheme == .dark ? 0.35 : 0.16),
            radius: 14,
            x: 0,
            y: 6
        )
    }

    /// Floating glass capsule: a pill that hovers over the page.
    @ViewBuilder
    func floatingGlassCapsule() -> some View {
        let shape = Capsule(style: .continuous)
        if #available(iOS 26.0, *) {
            self
                .clipShape(shape)
                .glassEffect(.regular, in: shape)
                .shadow(color: .black.opacity(0.20), radius: 16, y: 6)
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .clipShape(shape)
                .overlay(shape.strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.6))
                .shadow(color: .black.opacity(0.16), radius: 14, y: 5)
        }
    }

    /// The capsule's glass for the address field, which grows with a long
    /// address: its ends keep the bar's round, so one line is the pill as it
    /// was and more lines make a rounded card of the same look.
    @ViewBuilder
    func floatingGlassField() -> some View {
        let shape = RoundedRectangle(cornerRadius: MiniBrowserChromeMetrics.navBarHeight / 2, style: .continuous)
        if #available(iOS 26.0, *) {
            self
                .clipShape(shape)
                .glassEffect(.regular, in: shape)
                .shadow(color: .black.opacity(0.20), radius: 16, y: 6)
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .clipShape(shape)
                .overlay(shape.strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.6))
                .shadow(color: .black.opacity(0.16), radius: 14, y: 5)
        }
    }

    /// The same floating glass on any shape, for a surface that is not a pill.
    /// The caller brings its own shadow, so a card keeps the one it had.
    @ViewBuilder
    func floatingGlass<S: InsettableShape>(in shape: S) -> some View {
        if #available(iOS 26.0, *) {
            self
                .clipShape(shape)
                .glassEffect(.regular, in: shape)
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .clipShape(shape)
                .overlay(shape.strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.6))
        }
    }

    /// Floating glass panel, for the open menu.
    @ViewBuilder
    func floatingGlassPanel(cornerRadius: CGFloat) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        if #available(iOS 26.0, *) {
            self
                .clipShape(shape)
                .glassEffect(.regular, in: shape)
                .shadow(color: .black.opacity(0.22), radius: 18, y: 8)
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .clipShape(shape)
                .overlay(shape.strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.6))
                .shadow(color: .black.opacity(0.18), radius: 16, y: 6)
        }
    }

    /// Untinted regular glass, for a floating card over the page.
    @ViewBuilder
    func liquidGlassCard(cornerRadius: CGFloat) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        if #available(iOS 26.0, *) {
            self
                .clipShape(shape)
                .glassEffect(.regular, in: shape)
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .clipShape(shape)
                .overlay(
                    shape.strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.6)
                )
        }
    }
}

/// Soft bottom fade over the page. A live blur that ramps in towards the screen
/// bottom and stops at half strength, so the page dissolves into the controls
/// instead of being cut off by them.
struct PageBottomFade: View {
    /// Height of the ramp. The fade starts this far above the physical bottom.
    var height: CGFloat = 92

    /// Each layer blurs what the one below already blurred. The ramp stays
    /// linear because every layer is kept weak instead of saturating early.
    ///
    /// Few, weak layers on purpose: a material cannot blur without also laying
    /// a little of its own tone over the page. Every extra layer adds that tone
    /// faster than it adds blur, which is what turned the fade grey.
    private let layers = 2

    /// Strength of a single layer at the very bottom. Two layers end up at
    /// roughly 0.64 combined.
    private let strength = 0.4

    var body: some View {
        ZStack(alignment: .bottom) {
            ForEach(0..<layers, id: \.self) { _ in
                layer
            }
        }
        .frame(height: height)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    private var layer: some View {
        Rectangle()
            // Ultra-thin keeps the veil near invisible: thicker materials read
            // as a grey (over dark pages: brownish) panel rather than a blur.
            .fill(.ultraThinMaterial)
            .mask(
                LinearGradient(
                    colors: [.clear, .white.opacity(strength)],
                    startPoint: .top,
                    endPoint: .bottom
                )
            )
            .frame(height: height)
    }
}
