import SwiftUI

// MARK: - List rows

/// The one shape every list row in a grouped card shares: settings, the
/// blocking switches, the search engines. A row grows with its text, so a
/// two-line subtitle gets the same air above and below as a one-line title
/// instead of being squeezed into a fixed box.
///
/// The browser's page menu keeps its own, tighter rows
/// (`MiniBrowserChromeMetrics.menuRowMinHeight`).
enum ListRowMetrics {
    static let horizontalInset: CGFloat = 16
    /// Above and below the text, whatever its line count.
    static let verticalInset: CGFloat = 18
    /// A one-line row is never shorter than this.
    static let minHeight: CGFloat = 54
    static let iconWidth: CGFloat = 20
    static let iconSpacing: CGFloat = 12
    /// Where the hairline between rows starts: past the icon column.
    static let hairlineLeading: CGFloat = horizontalInset + iconWidth + iconSpacing - 4
}

extension View {
    /// The insets of a list row: the same padding on every row, and a minimum
    /// height a single line centres in.
    func listRowFrame() -> some View {
        padding(.horizontal, ListRowMetrics.horizontalInset)
            .padding(.vertical, ListRowMetrics.verticalInset)
            .frame(minHeight: ListRowMetrics.minHeight)
    }
}

/// Icon, title and an optional subtitle: the leading half of a list row.
struct ListRowLabel: View {
    let title: Text
    let systemImage: String
    var subtitle: Text? = nil
    /// The title's colour. The icon takes it at reduced strength.
    let tint: Color
    /// The subtitle's colour.
    let secondary: Color

    var body: some View {
        HStack(spacing: ListRowMetrics.iconSpacing) {
            Image(systemName: systemImage)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(tint.opacity(0.6))
                .frame(width: ListRowMetrics.iconWidth, alignment: .center)

            VStack(alignment: .leading, spacing: 3) {
                title
                    .zenFont(16, weight: .medium, design: .rounded)
                    .foregroundStyle(tint)
                    .fixedSize(horizontal: false, vertical: true)
                if let subtitle {
                    subtitle
                        .zenFont(12, design: .rounded)
                        .foregroundStyle(secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }
}

/// A list row: the label on the left, whatever the caller puts on the right.
/// Accessibility sizes stack the label over its control; every other size
/// keeps a single row, wrapping the label if needed.
struct ListRow<Trailing: View>: View {
    let title: Text
    let systemImage: String
    var subtitle: Text? = nil
    let tint: Color
    let secondary: Color
    @ViewBuilder var trailing: () -> Trailing

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let label = ListRowLabel(
            title: title,
            systemImage: systemImage,
            subtitle: subtitle,
            tint: tint,
            secondary: secondary
        )
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 10) {
                    label
                    trailing()
                        .frame(maxWidth: .infinity, alignment: .trailing)
                }
            } else {
                HStack(spacing: ListRowMetrics.iconSpacing) {
                    label
                    Spacer(minLength: 8)
                    trailing()
                }
            }
        }
        .listRowFrame()
        .contentShape(Rectangle())
    }
}

/// The same row with a switch on the right; the whole row toggles.
struct ListToggleRow: View {
    let title: Text
    let systemImage: String
    var subtitle: Text? = nil
    let tint: Color
    let secondary: Color
    let switchTint: Color
    @Binding var isOn: Bool

    var body: some View {
        Toggle(isOn: $isOn) {
            ListRowLabel(
                title: title,
                systemImage: systemImage,
                subtitle: subtitle,
                tint: tint,
                secondary: secondary
            )
        }
        .tint(switchTint)
        .listRowFrame()
    }
}
