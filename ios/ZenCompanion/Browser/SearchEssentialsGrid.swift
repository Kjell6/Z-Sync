import SwiftUI

/// The essentials as tiles: at most five on a row, rows as even as they can
/// be (see `SearchEssentialsStore.columnCount`). Used in the search layer and,
/// with the add tile, on the settings page.
struct SearchEssentialsGrid: View {
    let essentials: [SearchEssential]
    var tileHeight: CGFloat = 50
    var spacing: CGFloat = 8
    /// Draws a dashed "+" tile after the essentials (settings page only).
    var showsAddTile = false
    var onOpen: (SearchEssential) -> Void = { _ in }
    var onAdd: () -> Void = {}
    /// Long-press actions for a custom tile. Nil leaves the tile without a menu.
    var onRemove: ((SearchEssential) -> Void)?
    var onRename: ((SearchEssential) -> Void)?
    var onMove: ((SearchEssential, Int) -> Void)?

    @Environment(\.colorScheme) private var scheme

    private enum Cell: Identifiable {
        case essential(SearchEssential)
        case add

        var id: String {
            switch self {
            case .essential(let essential): return essential.id
            case .add: return "add"
            }
        }
    }

    private var cells: [Cell] {
        essentials.map(Cell.essential) + (showsAddTile ? [.add] : [])
    }

    private var rows: [[Cell]] {
        let all = cells
        let size = SearchEssentialsStore.columnCount(forItemCount: all.count)
        return stride(from: 0, to: all.count, by: size).map { Array(all[$0..<min($0 + size, all.count)]) }
    }

    var body: some View {
        let columns = SearchEssentialsStore.columnCount(forItemCount: cells.count)
        VStack(spacing: spacing) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                HStack(spacing: spacing) {
                    ForEach(row) { cell in
                        switch cell {
                        case .essential(let essential): tile(essential)
                        case .add: addTile
                        }
                    }
                    // A short last row keeps the columns of the rows above.
                    ForEach(0..<max(0, columns - row.count), id: \.self) { _ in
                        Color.clear.frame(maxWidth: .infinity).frame(height: tileHeight)
                    }
                }
            }
        }
    }

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: 16, style: .continuous)
    }

    private func tile(_ essential: SearchEssential) -> some View {
        Button {
            onOpen(essential)
        } label: {
            ZStack {
                shape.fill(Color.primary.opacity(scheme == .dark ? 0.10 : 0.06))
                icon(essential)
            }
            .frame(maxWidth: .infinity)
            .frame(height: tileHeight)
            .contentShape(shape)
        }
        .buttonStyle(LiquidPressButtonStyle())
        .contextMenu {
            if essential.isCustom {
                if let onRename {
                    Button {
                        onRename(essential)
                    } label: {
                        Label(String(localized: "tabs.rename"), systemImage: "pencil")
                    }
                }
                if let onMove {
                    Button {
                        onMove(essential, -1)
                    } label: {
                        Label(String(localized: "essentials.move_left"), systemImage: "arrow.left")
                    }
                    .disabled(essentials.first?.id == essential.id)
                    Button {
                        onMove(essential, 1)
                    } label: {
                        Label(String(localized: "essentials.move_right"), systemImage: "arrow.right")
                    }
                    .disabled(essentials.last?.id == essential.id)
                }
                if let onRemove {
                    Button(role: .destructive) {
                        onRemove(essential)
                    } label: {
                        Label(String(localized: "essentials.remove"), systemImage: "minus.circle")
                    }
                }
            }
        }
        .accessibilityLabel(Text(verbatim: essential.title))
    }

    @ViewBuilder
    private func icon(_ essential: SearchEssential) -> some View {
        if let tab = essential.tab {
            ZenTabIcon(tab: tab, size: 22, scheme: scheme)
        } else {
            Favicon(urlString: essential.url, size: 22, fallbackLetter: essential.initial)
        }
    }

    private var addTile: some View {
        Button(action: onAdd) {
            ZStack {
                shape.strokeBorder(
                    Color.primary.opacity(0.22),
                    style: StrokeStyle(lineWidth: 1, dash: [4, 3])
                )
                Image(systemName: "plus")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(Color.primary.opacity(0.5))
            }
            .frame(maxWidth: .infinity)
            .frame(height: tileHeight)
            .contentShape(shape)
        }
        .buttonStyle(LiquidPressButtonStyle())
        .accessibilityLabel(Text("essentials.add"))
    }
}
