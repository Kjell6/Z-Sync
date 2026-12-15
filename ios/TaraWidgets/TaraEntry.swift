import SwiftUI
import UIKit
import WidgetKit

/// What every widget draws from: the app's widget data and its spaces.
struct TaraEntry: TimelineEntry {
    let date: Date
    let data: WidgetData
    let spaces: [ZenSpace]

    /// The current state, read from the app group.
    static func current() -> TaraEntry {
        let data = WidgetData.load()
        // The spaces cache goes on sign-out; signed out the widgets show none.
        let spaces = data.signedIn ? (SpacesSyncService.cachedSnapshot()?.spaces ?? []) : []
        return TaraEntry(date: .now, data: data, spaces: spaces)
    }

    /// The widget gallery before the app ever wrote anything.
    static let sample = TaraEntry(
        date: .now,
        data: WidgetData(
            essentials: [
                .init(id: "1", url: "https://github.com", title: "GitHub", iconFile: nil, tintsIcon: false, letter: "G"),
                .init(id: "2", url: "https://youtube.com", title: "YouTube", iconFile: nil, tintsIcon: false, letter: "Y"),
                .init(id: "3", url: "https://mail.google.com", title: "Gmail", iconFile: nil, tintsIcon: false, letter: "M"),
                .init(id: "4", url: "https://wikipedia.org", title: "Wikipedia", iconFile: nil, tintsIcon: false, letter: "W"),
            ],
            signedIn: false
        ),
        spaces: []
    )
}

struct TaraProvider: TimelineProvider {
    func placeholder(in context: Context) -> TaraEntry { .sample }

    func getSnapshot(in context: Context, completion: @escaping (TaraEntry) -> Void) {
        let entry = TaraEntry.current()
        completion(context.isPreview && entry.data.essentials.isEmpty && !entry.data.signedIn ? .sample : entry)
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<TaraEntry>) -> Void) {
        // The app reloads the widgets whenever their data changes.
        completion(Timeline(entries: [.current()], policy: .never))
    }
}

// MARK: - Essentials grid

/// Rows of essentials, filled the way the app's essentials are: every row
/// spans the whole width and a shorter last row stretches its tiles. A tile
/// is never taller than it is wide.
struct EssentialsGrid: View {
    let essentials: [WidgetData.Essential]
    let rows: [Int]
    var gap: CGFloat = 8

    var body: some View {
        GeometryReader { geo in
            let columns = CGFloat(rows.max() ?? 1)
            let count = CGFloat(rows.count)
            let columnWidth = (geo.size.width - gap * (columns - 1)) / columns
            let rowHeight = min((geo.size.height - gap * (count - 1)) / count, columnWidth)
            let iconSide = min(40, max(22, min(columnWidth, rowHeight) * 0.5))
            VStack(spacing: gap) {
                ForEach(Array(rowItems.enumerated()), id: \.offset) { _, row in
                    HStack(spacing: gap) {
                        ForEach(row) { essential in
                            Link(destination: link(for: essential)) {
                                EssentialIcon(essential: essential, side: iconSide)
                                    .frame(maxWidth: .infinity)
                                    .frame(height: rowHeight)
                                    .glass()
                            }
                        }
                    }
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
    }

    private var rowItems: [[WidgetData.Essential]] {
        var result: [[WidgetData.Essential]] = []
        var index = 0
        for size in rows {
            let end = min(index + size, essentials.count)
            guard index < end else { break }
            result.append(Array(essentials[index..<end]))
            index = end
        }
        return result
    }

    private func link(for essential: WidgetData.Essential) -> URL {
        guard let url = URL(string: essential.url),
              let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https"
        else { return WidgetLink.search.url }
        return WidgetLink.open(url).url
    }

    // MARK: Layouts

    static func chunk(_ count: Int, columns: Int) -> [Int] {
        guard count > 0, columns > 0 else { return [] }
        var rows: [Int] = []
        var left = count
        while left > 0 {
            rows.append(min(columns, left))
            left -= columns
        }
        return rows
    }

    /// The app's own rule: 1–4 in one row, 5–6 in three columns, then four.
    static func appColumns(_ count: Int) -> Int {
        count <= 4 ? max(count, 1) : count <= 6 ? 3 : 4
    }

    /// The small widget: the column count whose rows fill the most height,
    /// tiles never taller than wide. A tie goes to more columns.
    static func fillingRows(_ count: Int, in size: CGSize, gap: CGFloat = 8) -> [Int] {
        guard count > 0 else { return [] }
        var best = (columns: 1, used: -1.0)
        for columns in 1...min(4, count) {
            let rows = CGFloat((count + columns - 1) / columns)
            let width = (size.width - gap * CGFloat(columns - 1)) / CGFloat(columns)
            let height = min((size.height - gap * (rows - 1)) / rows, width)
            let used = Double(rows * height + (rows - 1) * gap)
            if used >= best.used - 0.5 { best = (columns, used) }
        }
        return chunk(count, columns: best.columns)
    }
}

/// An essential's icon as the search shows it, or its first letter.
struct EssentialIcon: View {
    let essential: WidgetData.Essential
    let side: CGFloat
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        if let file = essential.iconFile,
           let image = UIImage(contentsOfFile: WidgetData.iconsDirectory.appendingPathComponent(file).path) {
            if essential.tintsIcon {
                Image(uiImage: image)
                    .resizable()
                    .renderingMode(.template)
                    .aspectRatio(contentMode: .fit)
                    .foregroundStyle(WidgetInk.primary(scheme))
                    .frame(width: side, height: side)
            } else {
                Image(uiImage: image)
                    .resizable()
                    .interpolation(.high)
                    .aspectRatio(contentMode: .fit)
                    .frame(width: side, height: side)
                    .clipShape(RoundedRectangle(cornerRadius: side * 0.22, style: .continuous))
                    .widgetAccentable(false)
            }
        } else {
            RoundedRectangle(cornerRadius: side * 0.22, style: .continuous)
                .fill(WidgetInk.primary(scheme).opacity(0.12))
                .frame(width: side, height: side)
                .overlay {
                    Text(essential.letter)
                        .font(.system(size: side * 0.5, weight: .semibold, design: .rounded))
                        .foregroundStyle(WidgetInk.primary(scheme))
                }
        }
    }
}

/// No essentials yet: pale tiles and the way to add some.
struct EmptyEssentials: View {
    let rows: [Int]
    var gap: CGFloat = 8
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Link(destination: WidgetLink.essentials.url) {
            ZStack {
                VStack(spacing: gap) {
                    ForEach(Array(rows.enumerated()), id: \.offset) { _, count in
                        HStack(spacing: gap) {
                            ForEach(0..<count, id: \.self) { _ in
                                Color.clear.frame(maxWidth: .infinity, maxHeight: .infinity).ghost()
                            }
                        }
                    }
                }
                AddEssentialsLabel()
            }
        }
    }
}

struct AddEssentialsLabel: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        Label("Add essentials", systemImage: "plus")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(renderingMode == .fullColor ? WidgetInk.onAccent(scheme) : .white)
            .padding(.horizontal, 14)
            .frame(height: 34)
            .background(Capsule().fill(renderingMode == .fullColor ? WidgetInk.accent(scheme) : Color.white.opacity(0.3)))
    }
}
