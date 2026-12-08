import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// A bookmarks page: one per source that is on, before the first space in the
/// pager, and the same page as a sheet when there is no pager (signed out, no
/// spaces).
///
/// It reads like a plain native list: a favicon and a title per row, hairline
/// separators, no card behind the rows. Folders open in place; an open
/// folder's children sit on a rounded background right under it, like an
/// inset grouped section, without being indented. A row can be dragged onto a
/// folder (into it) or between rows (to that spot).
struct BookmarksPageView: View {
    let scheme: ColorScheme
    /// The page title: "Bookmarks", or the source's own name when both
    /// sources have a page.
    var title: String = String(localized: "bookmarks.title")
    var onOpen: (BookmarkRow) -> Void = { _ in }
    var onClose: (() -> Void)? = nil
    var drawsBackground = false
    var isActive = true

    @State private var model: BookmarksModel
    @Environment(\.scenePhase) private var scenePhase

    @State private var renameRow: BookmarkRow?
    @State private var renameDraft = ""
    @State private var isAddingFolder = false
    @State private var folderDraft = ""
    /// The row being dragged, and where a drop would land right now.
    @State private var draggedID: String?
    @State private var dropTarget: DropTarget?

    /// Where a drop lands: into a folder, or before / after a row.
    struct DropTarget: Equatable {
        enum Zone: Equatable { case before, into, after }
        let rowID: String
        let zone: Zone
    }

    static let rowHeight: CGFloat = 46
    /// The side inset of an open folder's background; nested ones step in a
    /// little each, so the layers stay visible without indenting the text.
    private static let groupInset: CGFloat = 10
    private static let nestedStep: CGFloat = 5

    init(
        model: BookmarksModel,
        scheme: ColorScheme,
        title: String = String(localized: "bookmarks.title"),
        onOpen: @escaping (BookmarkRow) -> Void = { _ in },
        onClose: (() -> Void)? = nil,
        drawsBackground: Bool = false,
        isActive: Bool = true
    ) {
        _model = State(initialValue: model)
        self.scheme = scheme
        self.title = title
        self.onOpen = onOpen
        self.onClose = onClose
        self.drawsBackground = drawsBackground
        self.isActive = isActive
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            header

            if let error = model.error {
                errorLine(error)
            }

            if model.loading && model.tree.isEmpty {
                ProgressView()
                    .controlSize(.large)
                    .tint(Palette.coral(scheme))
                    .frame(maxWidth: .infinity)
                    .padding(.top, 60)
            } else if model.showsEmptyState {
                emptyState
            } else {
                list
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background {
            if drawsBackground {
                Palette.background(scheme).ignoresSafeArea()
            }
        }
        .task(id: isActive) { await model.setActive(isActive) }
        .onDisappear { Task { await model.setActive(false) } }
        // A write from the Share Extension lands in another process: coming
        // back to the app reads the file again, if this page is the visible one.
        .onChange(of: scenePhase) { _, phase in
            guard phase == .active, model.isActive else { return }
            Task { await model.load() }
        }
        .alert(String(localized: "bookmarks.rename_title"), isPresented: renameShown) {
            TextField(String(localized: "bookmarks.rename_placeholder"), text: $renameDraft)
            Button("common.cancel", role: .cancel) { renameRow = nil }
            Button(String(localized: "bookmarks.rename")) {
                guard let row = renameRow else { return }
                let title = renameDraft
                renameRow = nil
                Task { await model.rename(id: row.id, title: title) }
            }
        }
        .alert(String(localized: "bookmarks.new_folder"), isPresented: $isAddingFolder) {
            TextField(String(localized: "bookmarks.new_folder_placeholder"), text: $folderDraft)
            Button("common.cancel", role: .cancel) { folderDraft = "" }
            Button(String(localized: "bookmarks.create")) {
                let title = folderDraft
                folderDraft = ""
                model.newFolder(title: title)
            }
        }
    }

    private var renameShown: Binding<Bool> {
        Binding(
            get: { renameRow != nil },
            set: { if !$0 { renameRow = nil } }
        )
    }

    // MARK: - Header

    private var header: some View {
        HStack(spacing: 12) {
            Image(systemName: "bookmark")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(Palette.ink(scheme))
                .frame(width: 28, height: 28)

            Text(title)
                .zenFont(20, weight: .bold, design: .rounded)
                .tracking(-0.3)
                .foregroundStyle(Palette.ink(scheme))
                .lineLimit(1)

            Spacer(minLength: 0)

            if model.isLocal {
                Button {
                    folderDraft = ""
                    isAddingFolder = true
                } label: {
                    Image(systemName: "folder.badge.plus")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                        .frame(width: 32, height: 28)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
                .accessibilityLabel(Text("bookmarks.new_folder"))
            }

            if let onClose {
                Button(action: onClose) {
                    Text("common.done")
                        .zenFont(15, weight: .semibold, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                        .padding(.horizontal, 4)
                }
                .buttonStyle(PressedButtonStyle())
            }
        }
        .padding(.horizontal, 20)
        .padding(.top, 2)
        .padding(.bottom, 8)
        .accessibilityElement(children: .contain)
    }

    // MARK: - List

    private var list: some View {
        let rows = model.rows
        return ScrollView(.vertical, showsIndicators: false) {
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(Array(rows.enumerated()), id: \.element.id) { offset, row in
                    let next = offset + 1 < rows.count ? rows[offset + 1] : nil
                    rowView(row, next: next)
                }
                // Room under the last row to drop at the end of the top level.
                Color.clear
                    .frame(height: 80)
                    .contentShape(Rectangle())
                    .onDrop(of: [UTType.text], delegate: EndDropDelegate(page: self))
            }
            .padding(.top, 4)
            .padding(.bottom, 10)
            .animation(.spring(response: 0.3, dampingFraction: 0.86), value: model.expanded)
            .animation(.spring(response: 0.3, dampingFraction: 0.86), value: model.tree)
        }
        .scrollBounceBehavior(.always, axes: .vertical)
        .refreshable { await model.refresh() }
    }

    @ViewBuilder
    private func rowView(_ row: BookmarkRow, next: BookmarkRow?) -> some View {
        Group {
            if row.kind == .separator {
                Rectangle()
                    .fill(Palette.ink(scheme).opacity(0.2))
                    .frame(height: 1)
                    .padding(.horizontal, 20)
                    .frame(height: 17)
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
                    .accessibilityElement()
                    .accessibilityLabel(Text("bookmarks.separator"))
            } else {
                Button {
                    if row.isFolder {
                        model.toggle(row)
                    } else {
                        onOpen(row)
                    }
                } label: {
                    rowLabel(row, next: next)
                }
                .buttonStyle(BookmarkRowPressStyle(scheme: scheme))
                .accessibilityLabel(Text(displayTitle(row)))
                .accessibilityHint(Text(row.url ?? ""))
                .accessibilityAddTraits(row.isFolder && row.isExpanded ? [.isSelected] : [])
            }
        }
        .background(alignment: .center) { groupBackground(row) }
        .overlay(alignment: .top) { insertionLine(row, zone: .before) }
        .overlay(alignment: .bottom) { insertionLine(row, zone: .after) }
        .contextMenu { menu(for: row) }
        .onDrag {
            draggedID = row.id
            return NSItemProvider(object: row.id as NSString)
        } preview: {
            dragPreview(row)
        }
        .onDrop(of: [UTType.text], delegate: RowDropDelegate(row: row, page: self))
    }

    private func rowLabel(_ row: BookmarkRow, next: BookmarkRow?) -> some View {
        let intoTarget = dropTarget == DropTarget(rowID: row.id, zone: .into)
        return HStack(spacing: 12) {
            icon(for: row)
            Text(displayTitle(row))
                .font(.body)
                .foregroundStyle(Palette.ink(scheme))
                .lineLimit(1)
            Spacer(minLength: 0)
            if row.isFolder {
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.3))
                    .rotationEffect(.degrees(row.isExpanded ? 90 : 0))
            }
        }
        .padding(.horizontal, 20)
        .frame(height: Self.rowHeight)
        .background {
            if intoTarget {
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(Palette.coral(scheme).opacity(0.18))
                    .padding(.horizontal, Self.groupInset)
            }
        }
        .overlay(alignment: .bottom) {
            // A hairline under the row, inset to the text column, unless the
            // next row starts or ends an open folder's background.
            if showsSeparator(row, next: next) {
                Rectangle()
                    .fill(Palette.separator(scheme))
                    .frame(height: 0.5)
                    .padding(.leading, 60)
                    .padding(.trailing, 20)
            }
        }
        .contentShape(Rectangle())
    }

    private func showsSeparator(_ row: BookmarkRow, next: BookmarkRow?) -> Bool {
        guard let next, next.kind != .separator, row.kind != .separator else { return false }
        if row.isExpanded { return false }
        return next.groups == row.groups
    }

    /// One rounded layer per open folder the row sits in. Each layer rounds
    /// its top on the folder's first child and its bottom on the last.
    @ViewBuilder
    private func groupBackground(_ row: BookmarkRow) -> some View {
        if row.level > 0 {
            ZStack {
                ForEach(0..<row.level, id: \.self) { k in
                    let inset = Self.groupInset + CGFloat(k) * Self.nestedStep
                    UnevenRoundedRectangle(
                        topLeadingRadius: row.opensGroup[k] ? 12 : 0,
                        bottomLeadingRadius: row.closesGroup[k] ? 12 : 0,
                        bottomTrailingRadius: row.closesGroup[k] ? 12 : 0,
                        topTrailingRadius: row.opensGroup[k] ? 12 : 0,
                        style: .continuous
                    )
                    .fill(Palette.ink(scheme).opacity(scheme == .dark ? 0.07 : 0.045))
                    .padding(.horizontal, inset)
                }
            }
        }
    }

    @ViewBuilder
    private func insertionLine(_ row: BookmarkRow, zone: DropTarget.Zone) -> some View {
        if dropTarget == DropTarget(rowID: row.id, zone: zone) {
            Capsule()
                .fill(Palette.coral(scheme))
                .frame(height: 3)
                .padding(.leading, 56)
                .padding(.trailing, 20)
                .offset(y: zone == .before ? -1.5 : 1.5)
                .allowsHitTesting(false)
        }
    }

    private func dragPreview(_ row: BookmarkRow) -> some View {
        HStack(spacing: 12) {
            icon(for: row)
            Text(displayTitle(row))
                .font(.body)
                .foregroundStyle(Palette.ink(scheme))
                .lineLimit(1)
        }
        .padding(.horizontal, 16)
        .frame(height: Self.rowHeight)
        .background(Palette.background(scheme), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private func displayTitle(_ row: BookmarkRow) -> String {
        if row.kind == .separator { return String(localized: "bookmarks.separator") }
        if row.title.isEmpty {
            return String(localized: row.isFolder ? "bookmarks.untitled_folder" : "bookmarks.untitled")
        }
        return row.title
    }

    @ViewBuilder
    private func icon(for row: BookmarkRow) -> some View {
        if row.isFolder {
            Image(systemName: row.isExpanded ? "folder.fill" : "folder")
                .font(.system(size: 19, weight: .regular))
                .foregroundStyle(Palette.ink(scheme).opacity(0.75))
                .frame(width: 28, height: 28)
        } else if let url = row.url {
            Favicon(urlString: url, size: 24)
                .frame(width: 28, height: 28)
        } else {
            Image(systemName: "bookmark")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                .frame(width: 28, height: 28)
        }
    }

    // MARK: - Drag and drop

    /// The zone of a row the finger is over: a folder takes the middle half
    /// as "into"; any row splits the rest into before and after.
    fileprivate func zone(for row: BookmarkRow, y: CGFloat) -> DropTarget.Zone {
        let height = row.kind == .separator ? 17 : Self.rowHeight
        let fraction = y / max(height, 1)
        if row.isFolder, fraction > 0.25, fraction < 0.75 { return .into }
        return fraction < 0.5 ? .before : .after
    }

    /// Where `zone` of `row` puts the dragged entry: its parent and index,
    /// or nil when nothing can land there.
    fileprivate func placement(for row: BookmarkRow, zone: DropTarget.Zone) -> (parent: String?, index: Int?)? {
        guard let dragged = draggedID, dragged != row.id else { return nil }
        switch zone {
        case .into:
            guard row.isFolder, model.canDrop(dragged, into: row.id) else { return nil }
            return (row.id, nil)
        case .before, .after:
            // Dropping right under an open folder's row lands at its top.
            if zone == .after, row.isExpanded {
                guard model.canDrop(dragged, into: row.id) else { return nil }
                return (row.id, 0)
            }
            guard model.canDrop(dragged, into: row.parentId) else { return nil }
            var index = row.index + (zone == .after ? 1 : 0)
            // The index counts the parent's children once the dragged entry
            // is out of them.
            if let current = model.tree.location(of: dragged), current.parent == row.parentId, current.index < index {
                index -= 1
            }
            return (row.parentId, index)
        }
    }

    fileprivate func updateTarget(_ target: DropTarget?) {
        guard dropTarget != target else { return }
        dropTarget = target
        if target != nil { UISelectionFeedbackGenerator().selectionChanged() }
    }

    fileprivate func performDrop(row: BookmarkRow?, zone: DropTarget.Zone) -> Bool {
        defer {
            dropTarget = nil
            draggedID = nil
        }
        guard let dragged = draggedID else { return false }
        if let row {
            guard let place = placement(for: row, zone: zone) else { return false }
            Task { await model.move(id: dragged, toParent: place.parent, index: place.index) }
        } else {
            guard model.canDrop(dragged, into: nil) else { return false }
            Task { await model.move(id: dragged, toParent: nil, index: nil) }
        }
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        return true
    }

    fileprivate func endDragHover() {
        dropTarget = nil
    }

    fileprivate var hasDrag: Bool { draggedID != nil }

    fileprivate func canDropAtEnd() -> Bool {
        guard let dragged = draggedID else { return false }
        return model.canDrop(dragged, into: nil)
    }

    // MARK: - Menus

    @ViewBuilder
    private func menu(for row: BookmarkRow) -> some View {
        if row.kind == .bookmark {
            Button {
                onOpen(row)
            } label: {
                Label(String(localized: "bookmarks.open"), systemImage: "safari")
            }
            if let url = row.url {
                Button {
                    UIPasteboard.general.string = url
                } label: {
                    Label(String(localized: "bookmarks.copy_link"), systemImage: "doc.on.doc")
                }
            }
        }
        if model.canRename(row) {
            Button {
                renameDraft = row.title
                renameRow = row
            } label: {
                Label(String(localized: "bookmarks.rename"), systemImage: "pencil")
            }
        }
        if model.canMove(row) {
            let destinations = model.moveDestinations(for: row.id)
            if !destinations.isEmpty {
                Menu {
                    ForEach(destinations) { destination in
                        Button {
                            Task { await model.move(id: row.id, toParent: destination.folderId) }
                        } label: {
                            let indent = String(repeating: "\u{2003}", count: destination.depth)
                            if destination.isCurrent {
                                Label(indent + destination.title, systemImage: "checkmark")
                            } else {
                                Text(indent + destination.title)
                            }
                        }
                        .disabled(destination.isCurrent)
                    }
                } label: {
                    Label(String(localized: "bookmarks.move"), systemImage: "folder")
                }
            }
        }
        if model.canDelete(row) {
            Button(role: .destructive) {
                Task { await model.delete(id: row.id) }
            } label: {
                Label(String(localized: "bookmarks.delete"), systemImage: "trash")
            }
        }
    }

    // MARK: - States

    private func errorLine(_ message: String) -> some View {
        HStack(alignment: .top, spacing: 8) {
            Image(systemName: "exclamationmark.triangle")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                .padding(.top, 1)
            Text(message)
                .zenFont(12, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            if model.source == .zen {
                Button {
                    Task { await model.refresh() }
                } label: {
                    Text("spaces.retry")
                        .zenFont(12, weight: .semibold, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                }
                .buttonStyle(PressedButtonStyle())
            }
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 6)
    }

    private var emptyState: some View {
        VStack(spacing: 8) {
            Text("bookmarks.empty_title")
                .zenFont(17, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.ink(scheme))
            Text("bookmarks.empty_body")
                .zenFont(13, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 32)
        .padding(.top, 60)
    }
}

/// A row's press: a soft highlight across the row, like a list cell.
private struct BookmarkRowPressStyle: ButtonStyle {
    let scheme: ColorScheme

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(Palette.ink(scheme).opacity(configuration.isPressed ? 0.06 : 0))
    }
}

/// Drops over a row: into a folder, or before / after it.
private struct RowDropDelegate: DropDelegate {
    let row: BookmarkRow
    let page: BookmarksPageView

    func validateDrop(info: DropInfo) -> Bool { page.hasDrag }

    func dropUpdated(info: DropInfo) -> DropProposal? {
        let zone = page.zone(for: row, y: info.location.y)
        if page.placement(for: row, zone: zone) != nil {
            page.updateTarget(.init(rowID: row.id, zone: zone))
            return DropProposal(operation: .move)
        }
        page.updateTarget(nil)
        return DropProposal(operation: .forbidden)
    }

    func dropExited(info: DropInfo) { page.endDragHover() }

    func performDrop(info: DropInfo) -> Bool {
        page.performDrop(row: row, zone: page.zone(for: row, y: info.location.y))
    }
}

/// The space under the last row: the end of the top level.
private struct EndDropDelegate: DropDelegate {
    let page: BookmarksPageView

    func validateDrop(info: DropInfo) -> Bool { page.hasDrag }

    func dropUpdated(info: DropInfo) -> DropProposal? {
        page.updateTarget(nil)
        return DropProposal(operation: page.canDropAtEnd() ? .move : .forbidden)
    }

    func performDrop(info: DropInfo) -> Bool { page.performDrop(row: nil, zone: .after) }
}
