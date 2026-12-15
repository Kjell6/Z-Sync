import AppIntents
import SwiftUI
import WidgetKit

/// The lock screen's way into search: a round magnifier, or a wider
/// "Search". iOS draws both in its own single tint.
struct LockScreenSearchWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "lock-search", provider: TaraProvider()) { _ in
            LockScreenSearchView()
                .containerBackground(for: .widget) {}
        }
        .configurationDisplayName("Search")
        .description("Open Tara's search from the lock screen.")
        .supportedFamilies([.accessoryCircular, .accessoryRectangular])
    }
}

struct LockScreenSearchView: View {
    @Environment(\.widgetFamily) private var family

    var body: some View {
        ZStack {
            if family == .accessoryCircular {
                AccessoryWidgetBackground()
            } else {
                AccessoryWidgetBackground()
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            if family == .accessoryCircular {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 24, weight: .semibold))
            } else {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 20, weight: .semibold))
                    Text("Search")
                        .font(.system(size: 19, weight: .bold))
                }
            }
        }
        .widgetURL(WidgetLink.search.url)
        .accessibilityLabel(Text("Search"))
    }
}

// MARK: - Control Center

/// A Search button for Control Center, the lock screen and the Action
/// button (Android: the Quick Settings tile).
@available(iOS 18.0, *)
struct SearchControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "de.kjell.zencompanion.search-control") {
            ControlWidgetButton(action: OpenTaraSearchIntent()) {
                Label("Search", systemImage: "magnifyingglass")
            }
        }
        .displayName("Tara Search")
        .description("Open Tara Browser's search.")
    }
}
