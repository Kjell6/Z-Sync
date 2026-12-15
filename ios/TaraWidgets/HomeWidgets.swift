import SwiftUI
import WidgetKit

// MARK: - Search

/// Small: the search field. Medium: the search essentials above it, as in the
/// app's search.
struct SearchWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "search", provider: TaraProvider()) { entry in
            SearchWidgetView(entry: entry)
                .containerBackground(for: .widget) { WidgetFog() }
        }
        .configurationDisplayName("Search")
        .description("Search or open an essential.")
        .supportedFamilies([.systemSmall, .systemMedium])
        .contentMarginsDisabled()
    }
}

struct SearchWidgetView: View {
    let entry: TaraEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        if family == .systemSmall {
            VStack(alignment: .leading, spacing: 0) {
                TaraMark(side: 28).padding([.top, .leading], 4)
                Spacer(minLength: 0)
                SearchPill()
            }
            .padding(12)
            // Beside the field too.
            .widgetURL(WidgetLink.search.url)
        } else {
            VStack(spacing: 8) {
                // Laid out as in the Essentials widget, at most two rows: the
                // first eight when there are more.
                let essentials = Array(entry.data.essentials.prefix(8))
                if essentials.isEmpty {
                    EmptyEssentials(rows: [3, 3])
                } else {
                    EssentialsGrid(
                        essentials: essentials,
                        rows: EssentialsGrid.chunk(essentials.count, columns: EssentialsGrid.appColumns(essentials.count)),
                        gap: 6
                    )
                }
                SearchPill(showsMark: true)
            }
            .padding(12)
        }
    }
}

// MARK: - Actions

/// Search and the app's main ways in: the tab switcher, the spaces, the
/// bookmarks. Spaces only with an account.
struct ActionsWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "actions", provider: TaraProvider()) { entry in
            ActionsWidgetView(entry: entry)
                .containerBackground(for: .widget) { WidgetFog() }
        }
        .configurationDisplayName("Actions")
        .description("Search, your tabs, spaces and bookmarks.")
        .supportedFamilies([.systemSmall, .systemMedium])
        .contentMarginsDisabled()
    }
}

struct ActionsWidgetView: View {
    let entry: TaraEntry
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var scheme

    private var showsSpaces: Bool { entry.data.signedIn }

    var body: some View {
        if family == .systemSmall {
            Grid(horizontalSpacing: 8, verticalSpacing: 8) {
                if showsSpaces {
                    GridRow {
                        searchTile
                        tile(.tabs)
                    }
                    GridRow {
                        tile(.spaces)
                        tile(.bookmarks)
                    }
                } else {
                    GridRow {
                        searchTile.gridCellColumns(2)
                    }
                    GridRow {
                        tile(.tabs)
                        tile(.bookmarks)
                    }
                }
            }
            .padding(10)
        } else {
            VStack(spacing: 0) {
                SearchPill(showsMark: true)
                Spacer(minLength: 8)
                HStack(spacing: 8) {
                    tile(.tabs)
                    if showsSpaces { tile(.spaces) }
                    tile(.bookmarks)
                }
                .frame(height: 72)
            }
            .padding(12)
        }
    }

    private var searchTile: some View {
        Link(destination: WidgetLink.search.url) {
            label(symbol: "magnifyingglass", title: "Search", horizontal: !showsSpaces)
                .foregroundStyle(WidgetInk.onAccent(scheme))
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .glass(filled: WidgetInk.accent(scheme))
        }
    }

    private enum Action { case tabs, spaces, bookmarks }

    private func tile(_ action: Action) -> some View {
        let link: WidgetLink
        let symbol: String
        let title: String
        switch action {
        case .tabs: (link, symbol, title) = (.tabs, "square.on.square", "Tabs")
        case .spaces: (link, symbol, title) = (.spaces, "sidebar.right", "Spaces")
        case .bookmarks: (link, symbol, title) = (.bookmarks, "bookmark", "Bookmarks")
        }
        return Link(destination: link.url) {
            label(symbol: symbol, title: title, horizontal: false)
                .foregroundStyle(WidgetInk.primary(scheme))
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .glass()
        }
    }

    @ViewBuilder
    private func label(symbol: String, title: String, horizontal: Bool) -> some View {
        if horizontal {
            HStack(spacing: 7) {
                Image(systemName: symbol).font(.system(size: 18, weight: .semibold))
                Text(title).font(.system(size: 13, weight: .semibold))
            }
        } else {
            VStack(spacing: 7) {
                // A fixed box so every tile's icon and title sit on one line.
                Image(systemName: symbol)
                    .font(.system(size: 19, weight: .medium))
                    .frame(width: 24, height: 22)
                Text(title)
                    .font(.system(size: 12, weight: .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
                    .frame(height: 15)
            }
            .padding(.horizontal, 4)
        }
    }
}

// MARK: - Essentials

/// The search essentials, nothing else: icons only, every row filling the
/// width as in the app.
struct EssentialsWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "essentials", provider: TaraProvider()) { entry in
            EssentialsWidgetView(entry: entry)
                .containerBackground(for: .widget) { WidgetFog() }
        }
        .configurationDisplayName("Essentials")
        .description("Your essentials, one tap away.")
        .supportedFamilies([.systemSmall, .systemMedium])
        .contentMarginsDisabled()
    }
}

struct EssentialsWidgetView: View {
    let entry: TaraEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        GeometryReader { geo in
            let small = family == .systemSmall
            // The app keeps up to twenty; the widget shows the first ones
            // that still fit as tappable tiles: six small, three rows medium.
            let essentials = Array(entry.data.essentials.prefix(small ? 6 : 12))
            Group {
                if essentials.isEmpty {
                    EmptyEssentials(rows: small ? [2, 2] : [4])
                } else {
                    EssentialsGrid(
                        essentials: essentials,
                        rows: small
                            ? EssentialsGrid.fillingRows(essentials.count, in: geo.size)
                            : EssentialsGrid.chunk(essentials.count, columns: EssentialsGrid.appColumns(essentials.count))
                    )
                }
            }
        }
        .padding(10)
    }
}
