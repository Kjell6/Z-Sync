import SwiftUI
import WidgetKit

/// The widgets' look: the tab switcher's fog without its sand, glass tiles,
/// and the app's own ink and accent from `Palette`. The app has no brand
/// colour, so neither do the widgets.
enum WidgetInk {
    static func primary(_ scheme: ColorScheme) -> Color { Palette.ink(scheme) }

    static func secondary(_ scheme: ColorScheme) -> Color {
        primary(scheme).opacity(0.55)
    }

    /// The fill of the one filled control, as the app's filled buttons.
    static func accent(_ scheme: ColorScheme) -> Color { Palette.accent(scheme) }

    /// Text and glyphs on `accent`.
    static func onAccent(_ scheme: ColorScheme) -> Color { Palette.onAccent(scheme) }
}

/// The widget background: one flat colour, the settings pages' ground.
struct WidgetFog: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Palette.groupedBackground(scheme)
    }
}

/// The shape every tile and card shares.
enum TileShape {
    /// The widget's corner radius less the 12 pt inset, so tiles in a corner
    /// sit concentric to it. A fixed radius rather than
    /// `ContainerRelativeShape`: that one squares off tiles away from the
    /// widget's corners, such as the middle essentials of a row, and
    /// `ConcentricRectangle`'s minimum does not hold inside a widget.
    static let shape = RoundedRectangle(cornerRadius: 13, style: .continuous)
}

/// A tile in the tile shape: the app's lift tint, or the accent when filled. When
/// iOS draws the widget tinted or clear, it turns into a plain light veil.
struct GlassSurface: ViewModifier {
    var filled: Color? = nil

    @Environment(\.colorScheme) private var scheme
    @Environment(\.widgetRenderingMode) private var renderingMode

    func body(content: Content) -> some View {
        surface(content, TileShape.shape)
    }

    private func surface<S: Shape>(_ content: Content, _ shape: S) -> some View {
        content
            .background {
                if renderingMode != .fullColor {
                    shape.fill(Color.white.opacity(filled == nil ? 0.16 : 0.32))
                } else {
                    // As the app's essentials tiles: the ground a shade darker
                    // (lighter in Dark Mode), flat, no rim.
                    shape.fill(filled ?? Palette.lift(scheme))
                }
            }
    }
}

/// A placeholder in the tile's shape, for an empty widget.
struct GhostSurface: ViewModifier {
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        surface(content, TileShape.shape)
    }

    private func surface<S: Shape>(_ content: Content, _ shape: S) -> some View {
        let ink = WidgetInk.primary(scheme)
        return content.background {
            shape.fill(ink.opacity(0.06))
                .overlay(shape.stroke(ink.opacity(0.10), lineWidth: 2).clipShape(shape))
        }
    }
}

extension View {
    func glass(filled: Color? = nil) -> some View { modifier(GlassSurface(filled: filled)) }
    func ghost() -> some View { modifier(GhostSurface()) }
}

/// Tara's logo on the widgets: the app icon's two rings alone, in the ink,
/// straight on the widget's ground.
struct TaraMark: View {
    var side: CGFloat = 30
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Image("TaraRings")
            .resizable()
            .renderingMode(.template)
            .interpolation(.high)
            .aspectRatio(contentMode: .fit)
            .foregroundStyle(WidgetInk.primary(scheme).opacity(0.85))
            .frame(width: side, height: side)
            .accessibilityHidden(true)
    }
}

/// The search field the Search and Actions widgets share: one tap opens the
/// app's search with the keyboard up.
struct SearchPill: View {
    var showsMark = false
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Link(destination: WidgetLink.search.url) {
            HStack(spacing: 9) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 16, weight: .semibold))
                Text("Search")
                    .font(.system(size: 15.5, weight: .medium))
                Spacer(minLength: 0)
                if showsMark { TaraMark(side: 22) }
            }
            .foregroundStyle(WidgetInk.primary(scheme))
            .padding(.leading, 16)
            .padding(.trailing, showsMark ? 12 : 16)
            .frame(height: 46)
            .frame(maxWidth: .infinity)
            .glass()
        }
    }
}
