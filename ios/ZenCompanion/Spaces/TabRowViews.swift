import SwiftUI

// MARK: - One tab row

struct TabRow: View {
    let tab: ZenTab
    let scheme: ColorScheme
    var deletable: Bool
    /// Normal (unpinned) tabs never carry a `folderId`, so they rename but do not move.
    var isNormalTab: Bool = false
    /// Nil when the tab sits at the space root. Marked in the picker and not written.
    var currentFolderId: String? = nil
    /// Space the tab already lives in. Move stays inside this space and reuses
    /// the share sheet's folder menu. Nil hides the action (normal tabs).
    var moveSpace: ZenSpace? = nil
    var onOpen: () -> Void = {}
    var onDelete: () async -> Void = {}
    var onRename: (String) async -> Void = { _ in }
    var onMove: (String?) async -> Void = { _ in }
    /// Pins the tab to its space root. Only offered on normal tabs.
    var onPin: () async -> Void = {}

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var deleting = false
    @State private var showingRename = false
    @State private var renameDraft = ""
    @State private var rowWidth: CGFloat = 0

    var body: some View {
        Button(action: onOpen) {
            HStack(spacing: 12) {
                ZenTabIcon(tab: tab, size: 28, scheme: scheme)
                Text(tab.displayTitle)
                    .zenFont(17, weight: .medium)
                    .foregroundStyle(Palette.ink(scheme))
                    // At accessibility sizes a single line would truncate
                    // every title; two lines keep the row usable.
                    .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
                Spacer(minLength: 0)
                if deleting {
                    ProgressView().controlSize(.mini)
                }
            }
            .padding(.vertical, 9)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { rowWidth = $0 }
        .tabRowPressShape()
        // The same held card as a bookmark row: opaque, a little narrower
        // than the row. The system's own snapshot of the row is transparent.
        .contextMenu {
            menuItems
        } preview: {
            TabMenuPreview(width: rowWidth) { card in
                ZenTabIcon(tab: tab, size: 28, scheme: card)
                Text(tab.displayTitle)
                    .zenFont(17, weight: .medium)
                    .foregroundStyle(Palette.ink(card))
                    .lineLimit(1)
            }
        }
        .alert(String(localized: "tabs.rename_title"), isPresented: $showingRename) {
            TextField(String(localized: "tabs.rename_placeholder"), text: $renameDraft)
            Button("common.cancel", role: .cancel) {}
            Button("tabs.rename") {
                let value = renameDraft
                Task { await onRename(value) }
            }
        }
        .accessibilityLabel(Text(tab.displayTitle))
        .accessibilityHint(Text(tab.url))
    }

    @ViewBuilder
    private var menuItems: some View {
        if TabPin.offersPin(isNormalTab: isNormalTab) {
            Button {
                Task { await onPin() }
            } label: {
                Label(String(localized: "tabs.pin"), systemImage: "pin")
            }
        }
        Button {
            renameDraft = renameSeed
            showingRename = true
        } label: {
            Label(String(localized: "tabs.rename"), systemImage: "pencil")
        }
        if let moveSpace, offersMove(in: moveSpace) {
            Menu {
                moveDestinations(in: moveSpace)
            } label: {
                Label(String(localized: "tabs.move"), systemImage: "folder")
            }
        }
        if let url = tab.shareURL {
            SwiftUI.ShareLink(item: url) {
                Label(String(localized: "browser.share"), systemImage: "square.and.arrow.up")
            }
        }
        if deletable {
            Button(role: .destructive) {
                Task { await remove() }
            } label: {
                Label(String(localized: "tabs.delete"), systemImage: "trash")
            }
            .disabled(deleting)
        }
    }

    /// Space name first, then folders in sidebar order. A folder that contains
    /// other folders opens that next level, in the same order as the sidebar.
    @ViewBuilder
    private func moveDestinations(in space: ZenSpace) -> some View {
        let spaceName = space.name.isEmpty ? String(localized: "share.workspace") : space.name
        let atRoot = currentFolderId?.isEmpty ?? true
        Button {
            guard TabMove.shouldWrite(currentFolderId: currentFolderId, selectedFolderId: nil) else { return }
            Task { await onMove(nil) }
        } label: {
            if atRoot {
                Label(spaceName, systemImage: "checkmark")
            } else {
                Text(spaceName)
            }
        }
        MoveFolderDestinations(
            folders: PinDestinationModel.folders(in: space),
            currentFolderId: currentFolderId,
            onMove: onMove
        )
    }

    /// Pinned and folder rows that have somewhere else to land. A root tab in a
    /// space with no folders has only its current place, so the action stays hidden.
    private func offersMove(in space: ZenSpace) -> Bool {
        guard TabMove.offersMove(renames: true, isNormalTab: isNormalTab) else { return false }
        let name = space.name.isEmpty ? String(localized: "share.workspace") : space.name
        return TabMove.destinations(
            spaceName: name,
            folders: PinDestinationModel.folderEntries(in: space),
            currentFolderId: currentFolderId
        ).contains { !$0.isCurrent }
    }

    private var renameSeed: String {
        let label = tab.staticLabel?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !label.isEmpty { return label }
        return tab.title.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func remove() async {
        deleting = true
        defer { deleting = false }
        await onDelete()
    }
}

/// One level of the move menu. A folder with children opens the next level,
/// and its own row is the first item there, so the tab can still land in it.
private struct MoveFolderDestinations: View {
    let folders: [ZenFolder]
    let currentFolderId: String?
    let onMove: (String?) async -> Void

    var body: some View {
        ForEach(folders) { folder in
            let children = folder.subfolders ?? []
            if children.isEmpty {
                destinationButton(folder)
            } else {
                Menu {
                    destinationButton(folder)
                    MoveFolderDestinations(
                        folders: children,
                        currentFolderId: currentFolderId,
                        onMove: onMove
                    )
                } label: {
                    if TabMove.samePlace(currentFolderId: currentFolderId, selectedFolderId: folder.id) {
                        Label(Self.displayName(folder), systemImage: "checkmark")
                    } else {
                        Text(Self.displayName(folder))
                    }
                }
            }
        }
    }

    private func destinationButton(_ folder: ZenFolder) -> some View {
        let current = TabMove.samePlace(currentFolderId: currentFolderId, selectedFolderId: folder.id)
        return Button {
            guard TabMove.shouldWrite(
                currentFolderId: currentFolderId,
                selectedFolderId: folder.id
            ) else { return }
            let folderId = folder.id
            Task { await onMove(folderId) }
        } label: {
            if current {
                Label(Self.displayName(folder), systemImage: "checkmark")
            } else {
                Text(Self.displayName(folder))
            }
        }
    }

    private static func displayName(_ folder: ZenFolder) -> String {
        folder.name.isEmpty ? String(localized: "tabs.folder") : folder.name
    }
}

// MARK: - One split row (members side by side, equal width)

struct SplitRow: View {
    let split: ZenSplit
    let scheme: ColorScheme
    var onOpenTab: (ZenTab) -> Void = { _ in }
    var onDelete: () async -> Void = {}

    @State private var deleting = false
    @State private var rowWidth: CGFloat = 0

    private var displayTitle: String {
        split.tabs.isEmpty ? "" : split.tabs[0].displayTitle
    }

    var body: some View {
        HStack(spacing: 0) {
            ForEach(Array(split.tabs.enumerated()), id: \.element.id) { index, tab in
                if index > 0 {
                    Spacer(minLength: 8)
                    Rectangle()
                        .fill(Palette.ink(scheme).opacity(0.28))
                        .frame(width: 1, height: 24)
                    Spacer(minLength: 8)
                }
                SplitCell(tab: tab, scheme: scheme) { onOpenTab(tab) }
                    .frame(maxWidth: .infinity)
            }
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { rowWidth = $0 }
        .tabRowPressShape()
        .contextMenu {
            if deleting {
                Button(role: .destructive) {} label: {
                    Label("tabs.delete", systemImage: "trash")
                }
                .disabled(true)
            } else {
                Button(role: .destructive) {
                    Task { await remove() }
                } label: {
                    Label(String(localized: "tabs.unsplit"), systemImage: "rectangle.split.2x1")
                }
            }
        } preview: {
            TabMenuPreview(width: rowWidth) { card in
                ForEach(Array(split.tabs.enumerated()), id: \.element.id) { index, tab in
                    if index > 0 {
                        Rectangle()
                            .fill(Palette.ink(card).opacity(0.28))
                            .frame(width: 1, height: 24)
                    }
                    ZenTabIcon(tab: tab, size: 28, scheme: card)
                    Text(tab.displayTitle)
                        .zenFont(17, weight: .medium)
                        .foregroundStyle(Palette.ink(card))
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(Text(accessibilitySummary))
    }

    private var accessibilitySummary: String {
        let names = split.tabs.map(\.displayTitle).joined(separator: ", ")
        return names.isEmpty ? displayTitle : names
    }

    private func remove() async {
        deleting = true
        defer { deleting = false }
        await onDelete()
    }
}

/// One equal-width pane inside a split row: favicon + faded-out title.
/// Icon and text sizing mirror a normal `TabRow` so split rows read at the
/// same visual weight — they just hold several panes side by side.
private struct SplitCell: View {
    let tab: ZenTab
    let scheme: ColorScheme
    var onOpen: () -> Void = {}

    var body: some View {
        Button(action: onOpen) {
            HStack(spacing: 12) {
                ZenTabIcon(tab: tab, size: 28, scheme: scheme)
                FadeOutTitle(
                    text: tab.displayTitle,
                    scheme: scheme,
                    size: 17,
                    weight: .medium
                )
            }
            .padding(.vertical, 9)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .accessibilityLabel(Text(tab.displayTitle))
        .accessibilityHint(Text(tab.url))
    }
}

/// Single-line title truncated with an ellipsis when it overflows, exactly
/// like a regular `TabRow`.
private struct FadeOutTitle: View {
    let text: String
    let scheme: ColorScheme
    var size: CGFloat = 15
    var weight: Font.Weight = .medium

    var body: some View {
        Text(text)
            .zenFont(size, weight: weight)
            .foregroundStyle(Palette.ink(scheme))
            // A split pane is half the row wide at the best of times. Two
            // lines at accessibility sizes break words mid-way, so the pane
            // truncates like a normal tab row instead.
            .lineLimit(1)
            .truncationMode(.tail)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}

/// The held row of a long press: the row's content, a little narrower than
/// the row, on the system's own preview platter. The platter is the card:
/// a fill of our own left its light rim showing at the rounded ends. The
/// platter follows the system appearance, so the content does too (`card`),
/// whatever the space's theme.
struct TabMenuPreview<Content: View>: View {
    let width: CGFloat
    @ViewBuilder let content: (ColorScheme) -> Content

    @Environment(\.colorScheme) private var card

    var body: some View {
        HStack(spacing: 12) {
            content(card)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .frame(width: max(200, width - 8), height: 46)
    }
}

extension View {
    /// The shape a long press draws: a rounded rectangle a little wider than
    /// the row, so the system's press and menu preview stay a card inside the
    /// page instead of a full-bleed strip that spills over the edge.
    func tabRowPressShape() -> some View {
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        return padding(.horizontal, 10)
            .contentShape(.contextMenuPreview, shape)
            .contentShape(.dragPreview, shape)
            .padding(.horizontal, -10)
    }
}

extension ZenTab {
    /// The tab's address as a web link the share sheet can send; nil for
    /// anything else (a blank tab, an internal page).
    var shareURL: URL? {
        guard let url = URL(string: url),
              ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { return nil }
        return url
    }
}
