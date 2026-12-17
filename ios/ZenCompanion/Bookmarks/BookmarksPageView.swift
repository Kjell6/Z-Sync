import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// A bookmarks page: one per source that is on, before the first space in the
/// pager, and the same page as a sheet when there is no pager (signed out, no
/// spaces).
///
/// A plain list of favicon-and-title rows. An open folder becomes a card that
/// holds its own row and its contents; a folder open inside it is a card
/// inside that card, stepped in, so each level reads as its own layer.
///
/// A long press is the system's: the row presses in to a rounded shape and the
/// menu opens under it. Moving the finger instead picks the row up: a
/// translucent gap shows where it lands, and resting on a closed folder opens
/// it. The pencil icon shows delete buttons.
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

    /// The list's width, for the long-press preview to match a row.
    @State private var listWidth: CGFloat = 0
    @State private var renameRow: BookmarkRow?
    @State private var renameDraft = ""
    @State private var isAddingFolder = false
    @State private var folderDraft = ""
    /// The folder a new subfolder goes into; nil is the top level.
    @State private var folderParentID: String?
    /// The row being dragged, and where a drop would land right now.
    @State private var draggedID: String?
    @State private var dropTarget: DropTarget?
    /// Clears the target shortly after the finger leaves it, unless another
    /// row or the gap takes it over first; keeps the gap from flickering.
    @State private var clearTask: Task<Void, Never>?
    /// Opens a closed folder the finger rests on.
    @State private var hoverOpenTask: Task<Void, Never>?

    /// Where a drop lands: into a folder, or before / after a row.
    struct DropTarget: Equatable {
        enum Zone: Equatable { case before, into, after }
        let rowID: String
        let zone: Zone
    }

    static let rowHeight: CGFloat = 46
    static let separatorHeight: CGFloat = 12
    /// The page's side margin to a card; rows add `rowPadding` inside, so
    /// text sits `sideMargin + rowPadding` from the edge.
    static let sideMargin: CGFloat = 12
    static let rowPadding: CGFloat = 12
    /// How far each folder level steps in: its rows, and a nested card.
    static let levelIndent: CGFloat = 14
    /// Air under a card's last row, so an outer card always reaches past the
    /// card inside it.
    static let cardBottom: CGFloat = 6
    static let cardRadius: CGFloat = 18
    /// How far each nested card stays in from its parent card's right edge.
    static let cardTrailingStep: CGFloat = 8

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
            Button("common.cancel", role: .cancel) {
                folderDraft = ""
                folderParentID = nil
            }
            Button(String(localized: "bookmarks.create")) {
                let title = folderDraft
                let parent = folderParentID
                folderDraft = ""
                folderParentID = nil
                model.newFolder(title: title, parentId: parent)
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
        HStack(spacing: 10) {
            // System type throughout this page: a large-title-like heading,
            // body rows with semibold folders.
            Text(title)
                .font(.title.weight(.bold))
                .foregroundStyle(Palette.ink(scheme))
                .lineLimit(1)
                .minimumScaleFactor(0.75)

            Spacer(minLength: 8)

            // No edit mode: long press holds every row action, and a held
            // row drags to its new place.
            if model.isLocal {
                GlassIconButton(systemName: "folder.badge.plus", scheme: scheme, label: "bookmarks.new_folder") {
                    folderDraft = ""
                    folderParentID = nil
                    isAddingFolder = true
                }
            }

            if let onClose {
                GlassIconButton(systemName: "xmark", scheme: scheme, label: "common.done", action: onClose)
            }
        }
        .padding(.leading, Self.sideMargin + Self.rowPadding)
        .padding(.trailing, Self.sideMargin + 4)
        .padding(.top, 14)
        .padding(.bottom, 14)
        .accessibilityElement(children: .contain)
    }

    // MARK: - List

    private var list: some View {
        ScrollView(.vertical) {
            VStack(alignment: .leading, spacing: 0) {
                let layout = model.layout
                nodes(layout.entries, parent: layout.parent, level: 0)
                nodes(layout.folders, parent: nil, level: 0)
                // Room under the last row to drop at the end of the top level.
                Color.clear
                    .frame(height: 90)
                    .contentShape(Rectangle())
                    .onDrop(of: [UTType.text], delegate: EndDropDelegate(page: self))
            }
            .padding(.horizontal, Self.sideMargin)
            // Room for a top-level card, which reaches a little above its
            // row, when the first folder is open.
            .padding(.top, Self.cardMargin(level: 0))
            .padding(.bottom, 10)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { listWidth = $0 }
            .animation(Self.folderSpring, value: model.expanded)
            .animation(Self.folderSpring, value: model.tree)
            .animation(.snappy(duration: 0.22), value: dropTarget)
        }
        .scrollIndicators(.hidden)
        .scrollBounceBehavior(.always, axes: .vertical)
        .refreshable { await model.refresh() }
    }

    /// One level of the tree. An open folder becomes a card holding its row
    /// and its contents.
    private func nodes(_ list: [BookmarkNode], parent: String?, level: Int) -> AnyView {
        AnyView(
            ForEach(Array(list.enumerated()), id: \.element.id) { index, node in
                let row = row(for: node, parent: parent, index: index, level: level)
                // A folder is the same view open or closed, so its row is not
                // swapped (and cross-faded) for a new one when it toggles.
                if row.isFolder {
                    folderCard(node, row: row, level: level)
                } else {
                    rowWithGaps(row)
                }
            }
        )
    }

    /// A folder's row and, while it is open, its contents on a card. The card
    /// is only drawn behind the row: it reaches above it and steps in at the
    /// sides without moving the row, so the folder's icon and title stay put
    /// while it opens and closes.
    private func folderCard(_ node: BookmarkNode, row: BookmarkRow, level: Int) -> some View {
        let isOpen = row.isExpanded
        let margin = Self.cardMargin(level: level)
        let insets = Self.cardInsets(level: level)
        return VStack(alignment: .leading, spacing: 0) {
            rowWithGaps(row)
            if isOpen {
                nodes(node.children, parent: node.id, level: level + 1)
                    .transition(.opacity)
            }
        }
        // Air under the last row inside the card, then twice the margin
        // outside it: the next card reaches one margin up into that.
        .padding(.bottom, isOpen ? Self.cardBottom + 2 * margin : 0)
        .background(alignment: .top) {
            RoundedRectangle(cornerRadius: level == 0 ? Self.cardRadius : Self.cardRadius - 4, style: .continuous)
                .fill(Palette.ink(scheme).opacity(scheme == .dark ? 0.07 : 0.045))
                .padding(.top, -margin)
                .padding(.bottom, 2 * margin)
                .padding(.leading, insets.leading)
                .padding(.trailing, insets.trailing)
                .opacity(isOpen ? 1 : 0)
        }
    }

    /// How a folder opens and closes: the spring a folder in a space uses,
    /// critically damped so the rows never overshoot their place.
    private static let folderSpring = Animation.spring(response: 0.35, dampingFraction: 1)

    /// How far a card of `level` reaches above its folder's row.
    static func cardMargin(level: Int) -> CGFloat { level == 0 ? 4 : 2 }

    /// Where a card of `level` sits inside the list's width. A nested card
    /// steps in from its parent's left edge, and in a little from the right,
    /// so both edges of the outer card stay visible.
    static func cardInsets(level: Int) -> (leading: CGFloat, trailing: CGFloat) {
        (CGFloat(level) * levelIndent, CGFloat(level) * cardTrailingStep)
    }

    /// The card a row sits on: its own while it is an open folder, otherwise
    /// its parent's. Nil for a row at the top level.
    private func enclosingCardInsets(_ row: BookmarkRow) -> (leading: CGFloat, trailing: CGFloat)? {
        let cardLevel = row.isExpanded ? row.level : row.level - 1
        return cardLevel < 0 ? nil : Self.cardInsets(level: cardLevel)
    }

    /// A row with the translucent gap above or below it while a drag would
    /// land there.
    @ViewBuilder
    private func rowWithGaps(_ row: BookmarkRow) -> some View {
        if dropTarget == DropTarget(rowID: row.id, zone: .before) {
            dropGap(for: DropTarget(rowID: row.id, zone: .before), level: row.level)
        }
        rowView(row)
        if dropTarget == DropTarget(rowID: row.id, zone: .after) {
            dropGap(for: DropTarget(rowID: row.id, zone: .after), level: row.level + (row.isExpanded ? 1 : 0))
        }
    }

    /// Where the dragged row would land: a half-transparent card, no outline.
    /// It keeps the target while the finger is over it, so it does not flicker.
    private func dropGap(for target: DropTarget, level: Int) -> some View {
        RoundedRectangle(cornerRadius: 14, style: .continuous)
            .fill(Palette.ink(scheme).opacity(scheme == .dark ? 0.12 : 0.08))
            .frame(height: Self.rowHeight - 6)
            .padding(.vertical, 3)
            .padding(.leading, CGFloat(level) * Self.levelIndent)
            .padding(.trailing, CGFloat(level) * Self.cardTrailingStep)
            .transition(.opacity.combined(with: .scale(scale: 0.96, anchor: .top)))
            .onDrop(of: [UTType.text], delegate: GapDropDelegate(target: target, page: self))
    }

    private func row(for node: BookmarkNode, parent: String?, index: Int, level: Int = 0) -> BookmarkRow {
        BookmarkRow(
            id: node.id,
            kind: Self.kind(node.kind),
            title: node.title,
            url: node.url,
            isRoot: node.isRoot,
            parentId: parent,
            isAppended: node.isAppended,
            index: index,
            groups: Array(repeating: "", count: level),
            isExpanded: node.kind == .folder && model.expanded.contains(node.id),
            hasChildren: !node.children.isEmpty
        )
    }

    private static func kind(_ kind: BookmarkNode.Kind) -> BookmarkRow.Kind {
        switch kind {
        case .folder: return .folder
        case .bookmark: return .bookmark
        case .separator: return .separator
        }
    }

    @ViewBuilder
    private func rowView(_ row: BookmarkRow) -> some View {
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        Group {
            if row.kind == .separator {
                Color.clear
                    .frame(height: Self.separatorHeight)
                    .accessibilityElement()
                    .accessibilityLabel(Text("bookmarks.separator"))
            } else {
                Button {
                    if row.isFolder {
                        AppServices.haptics.selectionChanged()
                        withAnimation(Self.folderSpring) { model.toggle(row) }
                    } else {
                        onOpen(row)
                    }
                } label: {
                    rowLabel(row)
                }
                .buttonStyle(BookmarkRowPressStyle(
                    scheme: scheme,
                    insets: highlightInsets(row),
                    // A folder answers a tap with its card, so a press
                    // highlight would only be a second background.
                    highlights: !row.isFolder
                ))
                .accessibilityLabel(Text(displayTitle(row)))
                .accessibilityHint(Text(row.url ?? ""))
                .accessibilityAddTraits(row.isFolder && row.isExpanded ? [.isSelected] : [])
            }
        }
        // The system long press: the row presses in to this rounded shape,
        // the menu opens under it, and a move picks the row up.
        .contentShape(.dragPreview, shape)
        // An explicit preview: the system's snapshot of the row is
        // transparent (text and a blurred shadow floated), and the row as its
        // own preview drifted sideways. The preview is the row on an opaque
        // card with the folder card's corners, a little narrower than the row.
        .contextMenu {
            menu(for: row)
        } preview: {
            menuPreview(row)
        }
        .onDrag {
            draggedID = row.id
            return NSItemProvider(object: row.id as NSString)
        } preview: {
            dragPreview(row)
        }
        .onDrop(of: [UTType.text], delegate: RowDropDelegate(row: row, page: self))
    }

    private func rowLabel(_ row: BookmarkRow) -> some View {
        let intoTarget = dropTarget == DropTarget(rowID: row.id, zone: .into)
        return HStack(spacing: 13) {
            icon(for: row)
            Text(displayTitle(row))
                .font(.body.weight(row.isFolder ? .semibold : .medium))
                .foregroundStyle(Palette.ink(scheme))
                .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(.leading, leadingInset(row))
        .padding(.trailing, Self.rowPadding + 4 + CGFloat(row.level) * Self.cardTrailingStep)
        .frame(height: Self.rowHeight)
        .background {
            if intoTarget {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(Palette.accent(scheme).opacity(0.2))
                    .padding(highlightInsets(row))
            }
        }
        .contentShape(Rectangle())
    }

    private func leadingInset(_ row: BookmarkRow) -> CGFloat {
        Self.rowPadding + CGFloat(row.level) * Self.levelIndent
    }

    /// A row's press and drop highlight stays inside the card it sits on.
    private func highlightInsets(_ row: BookmarkRow) -> EdgeInsets {
        guard let card = enclosingCardInsets(row) else { return EdgeInsets() }
        return EdgeInsets(top: 0, leading: card.leading, bottom: 0, trailing: card.trailing)
    }

    private func dragPreview(_ row: BookmarkRow) -> some View {
        HStack(spacing: 13) {
            icon(for: row)
            Text(displayTitle(row))
                .font(.body.weight(row.isFolder ? .semibold : .medium))
                .foregroundStyle(Palette.ink(scheme))
                .lineLimit(1)
        }
        .padding(.horizontal, 14)
        .frame(height: Self.rowHeight)
        .background(Palette.lift(scheme), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    /// The long-press preview: the row, a little narrower than the row, on
    /// the system's platter (the same card a held tab gets, `TabMenuPreview`).
    private func menuPreview(_ row: BookmarkRow) -> some View {
        TabMenuPreview(width: listWidth - 2 * Self.sideMargin - 24) { card in
            icon(for: row, in: card)
            Text(displayTitle(row))
                .font(.body.weight(row.isFolder ? .semibold : .medium))
                .foregroundStyle(Palette.ink(card))
                .lineLimit(1)
        }
    }

    private func displayTitle(_ row: BookmarkRow) -> String {
        if row.kind == .separator { return String(localized: "bookmarks.separator") }
        if row.title.isEmpty {
            return String(localized: row.isFolder ? "bookmarks.untitled_folder" : "bookmarks.untitled")
        }
        return row.title
    }

    @ViewBuilder
    private func icon(for row: BookmarkRow, in scheme: ColorScheme? = nil) -> some View {
        let scheme = scheme ?? self.scheme
        if row.isFolder {
            // The folder of a space, folding open with the row.
            ZenFolderSidebarIcon(isExpanded: row.isExpanded, scheme: scheme)
                .frame(width: 28, height: 28)
        } else if let url = row.url {
            Favicon(urlString: url, size: 26)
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
        let height = row.kind == .separator ? Self.separatorHeight : Self.rowHeight
        let fraction = y / max(height, 1)
        if row.isFolder, fraction > 0.25, fraction < 0.75 { return .into }
        return fraction < 0.5 ? .before : .after
    }

    /// Where `zone` of `row` puts the dragged entry: its parent, index, and
    /// the sibling relation the planner gets (an index read off the page does
    /// not survive a fresh read whose order changed, §7.6 rule 10), or nil
    /// when nothing can land there. `dragged` overrides the page's state so a
    /// drop can be resolved after the drag was cleared.
    fileprivate func placement(
        for row: BookmarkRow,
        zone: DropTarget.Zone,
        dragged draggedOverride: String? = nil
    ) -> (parent: String?, index: Int?, anchor: BookmarkMovePlacement)? {
        guard let dragged = draggedOverride ?? draggedID, dragged != row.id else { return nil }
        switch zone {
        case .into:
            guard row.isFolder, model.canDrop(dragged, into: row.id) else { return nil }
            return (row.id, nil, .end)
        case .before, .after:
            // Dropping right under an open folder's row lands at its top. The
            // first slot is a relation of its own: the folder's first child in
            // the fresh read may differ from the one on the page, and a fresh
            // child the tree only appends under `unfiled` is not a writable
            // anchor at all (§7.6 rule 10).
            if zone == .after, row.isExpanded {
                guard model.canDrop(dragged, into: row.id) else { return nil }
                return (row.id, 0, .start)
            }
            // Zen's roots have no order of their own to drop between.
            guard !row.isRoot else { return nil }
            // A row the tree only appends under `unfiled` has no child edge
            // (rule 2): a sibling slot next to it would rewrite a record the
            // move does not own.
            guard !row.isAppended else { return nil }
            guard model.canDrop(dragged, into: row.parentId) else { return nil }
            var index = row.index + (zone == .after ? 1 : 0)
            // The index counts the parent's children once the dragged entry
            // is out of them.
            if let current = model.tree.location(of: dragged), current.parent == row.parentId, current.index < index {
                index -= 1
            }
            let anchor: BookmarkMovePlacement = zone == .after ? .after(row.id) : .before(row.id)
            return (row.parentId, index, anchor)
        }
    }

    fileprivate func updateTarget(_ target: DropTarget?, row: BookmarkRow? = nil) {
        clearTask?.cancel()
        guard dropTarget != target else { return }
        dropTarget = target
        hoverOpenTask?.cancel()
        guard let target else { return }
        UISelectionFeedbackGenerator().selectionChanged()
        // Resting on a closed folder opens it, so the row can go deeper.
        if target.zone == .into, let row, row.isFolder, !row.isExpanded {
            hoverOpenTask = Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(700))
                guard !Task.isCancelled, dropTarget == target else { return }
                withAnimation(Self.folderSpring) { model.expand(row.id) }
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
            }
        }
    }

    /// The finger left a row or gap: clear the target unless something else
    /// takes it within a moment.
    fileprivate func scheduleClear() {
        clearTask?.cancel()
        clearTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(120))
            guard !Task.isCancelled else { return }
            dropTarget = nil
            hoverOpenTask?.cancel()
        }
    }

    fileprivate func keepTarget(_ target: DropTarget) {
        clearTask?.cancel()
        if dropTarget != target { dropTarget = target }
    }

    fileprivate func performDrop(row: BookmarkRow?, zone: DropTarget.Zone?, providers: [NSItemProvider]) -> Bool {
        let dragged = draggedID
        dropTarget = nil
        draggedID = nil
        clearTask?.cancel()
        hoverOpenTask?.cancel()
        guard let dragged,
              let provider = providers.first(where: { $0.canLoadObject(ofClass: NSString.self) }) else {
            return false
        }
        // A drag that ended without a drop leaves `draggedID` behind, so a
        // later text drop could move that row. Only a drop carrying the row's
        // own id may move it.
        provider.loadObject(ofClass: NSString.self) { object, _ in
            guard let payload = object as? NSString, payload as String == dragged else { return }
            Task { @MainActor in
                // The tree may have been refreshed while the payload loaded:
                // resolve the target again so the relation is read from the
                // row that is on screen now, not the one the drop started on.
                // A zone whose row is gone (the original or the re-resolved
                // one) has nowhere to land: abort instead of falling through
                // to the top level's end slot, which would move the entry.
                if let zone {
                    guard let current = row.flatMap({ visibleRow(id: $0.id) }),
                          let place = placement(for: current, zone: zone, dragged: dragged)
                    else { return }
                    await model.move(
                        id: dragged,
                        toParent: place.parent,
                        index: place.index,
                        anchor: place.anchor
                    )
                } else {
                    guard model.canDrop(dragged, into: nil) else { return }
                    await model.move(id: dragged, toParent: nil, index: nil)
                }
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
            }
        }
        return true
    }

    /// The visible row with `id`, with its place in the tree.
    fileprivate func visibleRow(id: String) -> BookmarkRow? {
        model.rows.first { $0.id == id }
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
        // A folder's own menu makes a subfolder: the header button still
        // makes top-level ones.
        if model.isLocal, row.isFolder {
            Button {
                folderDraft = ""
                folderParentID = row.id
                isAddingFolder = true
            } label: {
                Label(String(localized: "bookmarks.new_folder"), systemImage: "folder.badge.plus")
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
                .font(.footnote)
                .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            if model.source == .zen {
                Button {
                    Task { await model.refresh() }
                } label: {
                    Text("spaces.retry")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                }
                .buttonStyle(PressedButtonStyle())
            }
        }
        .padding(.horizontal, Self.sideMargin + Self.rowPadding)
        .padding(.bottom, 6)
    }

    private var emptyState: some View {
        ScrollView(.vertical) {
            ContentUnavailableView {
                Label("bookmarks.empty_title", systemImage: "bookmark")
            } description: {
                Text("bookmarks.empty_body")
            } actions: {
                if #available(iOS 26.4, *), model.isLocal {
                    Button { BrowserImportTransfer.start() } label: {
                        Text("import.title")
                            .font(.body.weight(.medium))
                            .foregroundStyle(Palette.ink(scheme))
                            .padding(.horizontal, 6)
                            .padding(.vertical, 4)
                    }
                    .buttonStyle(.glass)
                }
            }
            .containerRelativeFrame(.vertical)
        }
        .scrollBounceBehavior(.always, axes: .vertical)
        // Its own task: an empty tree shows the spinner instead of this view
        // while it loads, which would cancel the read.
        .refreshable { await Task { await model.refresh() }.value }
    }
}


/// A row's press: a soft rounded highlight, like a list cell. The row never
/// grows.
private struct BookmarkRowPressStyle: ButtonStyle {
    let scheme: ColorScheme
    /// Keeps the highlight on the card the row sits on.
    var insets = EdgeInsets()
    var highlights = true

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(Palette.ink(scheme).opacity(highlights && configuration.isPressed ? 0.08 : 0))
                    .padding(insets)
            )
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
            page.updateTarget(.init(rowID: row.id, zone: zone), row: row)
            return DropProposal(operation: .move)
        }
        page.updateTarget(nil)
        return DropProposal(operation: .forbidden)
    }

    func dropExited(info: DropInfo) { page.scheduleClear() }

    func performDrop(info: DropInfo) -> Bool {
        let zone = page.zone(for: row, y: info.location.y)
        return page.performDrop(row: row, zone: zone, providers: info.itemProviders(for: [.text]))
    }
}

/// Drops over the gap: it stands for the target that opened it.
private struct GapDropDelegate: DropDelegate {
    let target: BookmarksPageView.DropTarget
    let page: BookmarksPageView

    func validateDrop(info: DropInfo) -> Bool { page.hasDrag }

    func dropUpdated(info: DropInfo) -> DropProposal? {
        page.keepTarget(target)
        return DropProposal(operation: .move)
    }

    func dropExited(info: DropInfo) { page.scheduleClear() }

    func performDrop(info: DropInfo) -> Bool {
        page.performDrop(
            row: page.visibleRow(id: target.rowID),
            zone: target.zone,
            providers: info.itemProviders(for: [.text])
        )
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

    func performDrop(info: DropInfo) -> Bool {
        page.performDrop(row: nil, zone: nil, providers: info.itemProviders(for: [.text]))
    }
}
