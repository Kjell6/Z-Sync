import SwiftUI

extension KeptPageLifetime {
    /// The short label the onboarding's pills show.
    var onboardingTitle: String {
        switch self {
        case .twelveHours: String(localized: "onboarding.archive.twelve_hours")
        case .day: String(localized: "onboarding.archive.twenty_four_hours")
        case .threeDays: String(localized: "onboarding.archive.three_days")
        case .week: String(localized: "onboarding.archive.week")
        case .month: String(localized: "onboarding.archive.month")
        case .never: String(localized: "onboarding.archive.never")
        }
    }
}

/// Open tabs and the Archive as two glass panes. Picking a time moves every
/// older tab down into the Archive; "Never" brings them back.
struct ArchiveDemo: View {
    let after: KeptPageLifetime
    @Environment(\.colorScheme) private var scheme
    @Namespace private var space

    private struct Tab: Identifiable {
        let id: String
        let icon: String
        let title: String
        let age: String
        let hours: Double
    }

    /// One tab for every step between two choices, so each choice moves a tab.
    private let tabs = [
        Tab(id: "a", icon: "fav-wikipedia", title: "Aurora", age: "Now", hours: 0),
        Tab(id: "b", icon: "fav-googledocs", title: "Packing list", age: "13 hours", hours: 13),
        Tab(id: "f", icon: "fav-github", title: "Side project", age: "2 days", hours: 48),
        Tab(id: "c", icon: "fav-youtube", title: "Bike repair", age: "4 days", hours: 96),
        Tab(id: "d", icon: "fav-nytimes", title: "Best films", age: "2 weeks", hours: 336),
        Tab(id: "e", icon: "fav-reddit", title: "Headphones", age: "6 weeks", hours: 1008),
    ]

    private func archived(_ tab: Tab) -> Bool {
        guard let limit = after.interval else { return false }
        return tab.hours * 3600 >= limit
    }

    /// The panes' height at full size: both headers, six rows and the
    /// empty line. Only the height scales them down; the width then grows
    /// back so they stand as wide as the ads demo.
    private static let designHeight: CGFloat = 358
    private static let rowHeight: CGFloat = 36

    var body: some View {
        GeometryReader { geo in
            // A little under full size, so the page breathes.
            let scale = min(0.88, geo.size.height / Self.designHeight)
            let width = min(geo.size.width - 40, onboardingDemoWidth - 20) / scale
            VStack(spacing: 12) {
                pane("onboarding.archive.open_tabs", symbol: "square.on.square", rows: tabs.filter { !archived($0) })
                pane("onboarding.archive.archive", symbol: "archivebox", rows: tabs.filter(archived))
            }
            .frame(width: width, height: Self.designHeight)
            .scaleEffect(scale)
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .animation(.spring(response: 0.5, dampingFraction: 0.85), value: after)
    }

    private func pane(_ title: LocalizedStringKey, symbol: String, rows: [Tab]) -> some View {
        let ink = Palette.ink(scheme)
        return VStack(alignment: .leading, spacing: 0) {
            Label(title, systemImage: symbol)
                .font(.system(size: 16, weight: .bold, design: .rounded))
                .foregroundStyle(ink.opacity(0.45))
                .padding(.bottom, 8)
            if rows.isEmpty {
                Text("onboarding.archive.empty")
                    .font(.system(size: 17, weight: .medium, design: .rounded))
                    .foregroundStyle(ink.opacity(0.35))
                    .frame(height: 32)
            }
            ForEach(rows) { tab in
                HStack(spacing: 12) {
                    onboardingAsset(tab.icon, size: 26, radius: 7)
                    Text(verbatim: tab.title)
                        .font(.system(size: 18, weight: .semibold, design: .rounded))
                        .lineLimit(1)
                    Spacer(minLength: 8)
                    Text(verbatim: tab.age)
                        .font(.system(size: 15, weight: .medium, design: .rounded))
                        .foregroundStyle(ink.opacity(0.45))
                }
                .foregroundStyle(ink)
                .frame(height: Self.rowHeight)
                .matchedGeometryEffect(id: tab.id, in: space)
            }
        }
        .padding(.horizontal, 18)
        .padding(.top, 12)
        .padding(.bottom, 14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .onboardingGlass(RoundedRectangle(cornerRadius: 26, style: .continuous))
    }
}

/// All six choices as glass pills in two rows of three, the picked one
/// solid.
struct ArchiveChoices: View {
    @Binding var selection: KeptPageLifetime
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        // More air per choice in large type: two to a row instead of three.
        let perRow = typeSize.isAccessibilitySize ? 2 : 3
        let options = KeptPageLifetime.allCases
        Grid(horizontalSpacing: 10, verticalSpacing: 10) {
            ForEach(Array(stride(from: 0, to: options.count, by: perRow)), id: \.self) { start in
                GridRow {
                    ForEach(options[start..<min(start + perRow, options.count)], id: \.self, content: choice)
                }
            }
        }
        .padding(.horizontal, 20)
        .animation(.easeInOut(duration: 0.2), value: selection)
    }

    private func choice(_ option: KeptPageLifetime) -> some View {
        let on = selection == option
        let ink = Palette.ink(scheme)
        return Button { selection = option } label: {
            Text(verbatim: option.onboardingTitle)
                .zenFont(17, weight: .semibold, design: .rounded)
                .foregroundStyle(on ? Palette.onInk(scheme) : ink)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .padding(.horizontal, 6)
                .frame(maxWidth: .infinity, minHeight: 52)
                .background { if on { Capsule().fill(ink) } }
                .contentShape(Capsule())
                .onboardingGlass(Capsule(), interactive: true)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
