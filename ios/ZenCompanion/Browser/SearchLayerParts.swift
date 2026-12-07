import SwiftUI

// The pieces of the search layer that the settings preview draws too, so the
// preview is the real thing rather than a copy of its look.

/// The glass the suggestions, the essentials and the bar sit on while the
/// address is edited. Round on top, square below: the real sheet runs on
/// under the keyboard and off the screen.
struct SearchSheetGlass: View {
    var cornerRadius: CGFloat

    var body: some View {
        let shape = UnevenRoundedRectangle(
            topLeadingRadius: cornerRadius,
            bottomLeadingRadius: 0,
            bottomTrailingRadius: 0,
            topTrailingRadius: cornerRadius,
            style: .continuous
        )
        Group {
            if #available(iOS 26.0, *) {
                Color.clear
                    .glassEffect(.regular, in: shape)
                    .shadow(color: .black.opacity(0.16), radius: 18, y: -2)
            } else {
                shape.fill(.ultraThinMaterial)
                    .overlay(shape.strokeBorder(Color.primary.opacity(0.10), lineWidth: 0.6))
                    .shadow(color: .black.opacity(0.14), radius: 16, y: -2)
            }
        }
    }
}

/// The way out of editing. Safari keeps it outside the field, as a circle.
struct AddressCloseCircle: View {
    var ink: Color
    var action: () -> Void

    private let size = MiniBrowserChromeMetrics.navBarHeight

    var body: some View {
        Button(action: action) {
            Image(systemName: "xmark")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(ink.opacity(0.8))
                .frame(width: size, height: size)
                .contentShape(Circle())
                .floatingGlassCapsule()
        }
        .buttonStyle(GlassPressStyle())
        .accessibilityLabel(Text("common.cancel"))
    }
}

extension View {
    /// The essentials' place in the search layer: the air around the grid,
    /// with the larger gap towards the bar below.
    func searchEssentialsInsets() -> some View {
        padding(.horizontal, 2)
            .padding(.top, 4)
            .padding(.bottom, 14)
    }
}

/// The search layer as it opens on a new page: the essentials over the empty
/// field, on the sheet's glass. Laid out at the width of the screen and scaled
/// down to fit, so the settings page shows it in the real proportions.
struct SearchLayerPreview<Grid: View>: View {
    @ViewBuilder var grid: () -> Grid

    @Environment(\.colorScheme) private var scheme
    @State private var availableWidth: CGFloat = 0
    @State private var contentHeight: CGFloat = 0

    /// The width the real layer has: the screen, capped like the chrome.
    private var layoutWidth: CGFloat {
        min(UIScreen.main.bounds.width, MiniBrowserChromeMetrics.maxWidth + 32)
    }

    private var scale: CGFloat {
        guard availableWidth > 0 else { return 1 }
        return min(1, availableWidth / layoutWidth)
    }

    var body: some View {
        // The space the card offers sets the size; the layer is laid out at
        // the screen's width on top of it and scaled into that space, so it
        // never pushes the page wider.
        Color.clear
            .frame(height: contentHeight * scale)
            .frame(maxWidth: .infinity)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { availableWidth = $0 }
            .overlay(alignment: .top) {
                layer
                    .frame(width: layoutWidth)
                    .fixedSize(horizontal: false, vertical: true)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { contentHeight = $0 }
                    .scaleEffect(scale, anchor: .top)
            }
    }

    private var layer: some View {
        let height = MiniBrowserChromeMetrics.navBarHeight
        let ink = Palette.ink(scheme)
        return VStack(spacing: 4) {
            grid()
                .searchEssentialsInsets()
            HStack(spacing: 8) {
                // The real field, unfocused and empty, so the placeholder and
                // its type are the bar's own.
                NativeAddressField(
                    text: .constant(""),
                    placeholder: String(localized: "browser.search_placeholder"),
                    ink: UIColor(ink),
                    caret: UIColor.tintColor,
                    isFocused: false,
                    onSubmit: {},
                    onFocusChange: { _ in }
                )
                .allowsHitTesting(false)
                .padding(.leading, 16)
                .padding(.trailing, 2)
                .frame(height: height)
                .floatingGlassCapsule()
                AddressCloseCircle(ink: ink, action: {})
                    .allowsHitTesting(false)
            }
            .accessibilityHidden(true)
        }
        .padding(.horizontal, 16)
        .padding(.top, MiniBrowserChromeMetrics.searchSheetTopInset)
        .padding(.bottom, 16)
        .background(SearchSheetGlass(cornerRadius: MiniBrowserChromeMetrics.searchSheetCornerRadius))
    }
}
