import SwiftUI

/// Where a bookmark goes: a native sheet with the system's close and confirm
/// buttons, then, drawn like the drawer's bookmarks page, the page as a card,
/// the sources as Liquid Glass buttons (`BookmarkSourceSwitcher`) and the
/// source's folders (`BookmarkFolderPicker`).
///
/// Used by the browser's Save tile. The Share Extension shows the same
/// switcher and folder picker under its own page header.
/// Android port: `BookmarkSaveSheet` in `ui/components/BookmarkSaveSheet.kt`.
struct BookmarkSaveSheet: View {
    @Binding var title: String
    let pageURL: String
    let sources: [BookmarksSource]
    let trees: [BookmarksSource: [BookmarkNode]]
    @Binding var destination: BookmarkDestination
    /// The title edits only for a new bookmark.
    var titleEditable = true
    var isSaving = false
    var error: String? = nil
    let onCancel: () -> Void
    let onSave: () -> Void

    @Environment(\.colorScheme) private var scheme

    private static let sideMargin: CGFloat = 22
    private static let rowPadding: CGFloat = 14

    private var canSave: Bool {
        !isSaving && !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        NavigationStack {
            ScrollView(.vertical) {
                VStack(alignment: .leading, spacing: 0) {
                    pageCard
                    if let error {
                        Text(error)
                            .font(.subheadline)
                            .foregroundStyle(.red)
                            .padding(.horizontal, Self.sideMargin + Self.rowPadding)
                            .padding(.top, 10)
                    }
                    if sources.count > 1 {
                        BookmarkSourceSwitcher(
                            sources: sources,
                            selected: destination.source,
                            scheme: scheme,
                            onSelect: { destination = BookmarkDestination(source: $0) }
                        )
                        .padding(.horizontal, Self.sideMargin)
                        .padding(.top, 22)
                    }
                    BookmarkFolderPicker(
                        destination: destination,
                        trees: trees,
                        scheme: scheme,
                        onSelect: { destination = $0 }
                    )
                    .padding(.horizontal, Self.sideMargin)
                    .padding(.top, sources.count > 1 ? 14 : 22)
                }
                .padding(.top, 8)
                .padding(.bottom, 28)
            }
            .scrollIndicators(.hidden)
            .scrollBounceBehavior(.basedOnSize, axes: .vertical)
            .background(Palette.background(scheme).ignoresSafeArea())
            .navigationTitle(Text("bookmark.sheet_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { toolbar }
            .disabled(isSaving)
        }
        // Without this the checkmark and the cursor fall back to system blue.
        .tint(Palette.accent(scheme))
    }

    @ToolbarContentBuilder
    private var toolbar: some ToolbarContent {
        ToolbarItem(placement: .cancellationAction) {
            if #available(iOS 26.0, *) {
                Button(role: .close, action: onCancel)
            } else {
                Button("common.cancel", action: onCancel)
            }
        }
        ToolbarItem(placement: .confirmationAction) {
            if isSaving {
                ProgressView()
            } else if #available(iOS 26.0, *) {
                // The glyph takes the on-accent colour itself: the system
                // draws a white check on the tint, which would vanish on the
                // near-white fill of Dark Mode.
                Button(role: .confirm, action: onSave) {
                    Image(systemName: "checkmark")
                        .foregroundStyle(Palette.onAccent(scheme))
                }
                .accessibilityLabel(Text("bookmark.save_button"))
                .tint(Palette.accent(scheme))
                .disabled(!canSave)
            } else {
                Button("bookmark.save_button", action: onSave)
                    .fontWeight(.semibold)
                    .tint(Palette.accent(scheme))
                    .disabled(!canSave)
            }
        }
    }

    private var pageCard: some View {
        HStack(spacing: 14) {
            Favicon(urlString: pageURL, size: 30)
                .frame(width: 32, height: 32)
            VStack(alignment: .leading, spacing: 2) {
                TextField(String(localized: "bookmarks.rename_placeholder"), text: $title, axis: .vertical)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(Palette.ink(scheme))
                    .lineLimit(1...3)
                    .disabled(!titleEditable)
                    .submitLabel(.done)
                if !shownURL.isEmpty {
                    Text(shownURL)
                        .font(.subheadline)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                        .lineLimit(1)
                        .truncationMode(.middle)
                }
            }
        }
        .padding(.horizontal, Self.rowPadding)
        .padding(.vertical, 14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            BookmarkFolderPicker.cardFill(scheme),
            in: RoundedRectangle(cornerRadius: BookmarkFolderPicker.cardRadius, style: .continuous)
        )
        .padding(.horizontal, Self.sideMargin)
    }

    /// The page's address without its scheme, as a browser's bar shows it.
    private var shownURL: String {
        var text = pageURL
        for prefix in ["https://", "http://"] where text.hasPrefix(prefix) {
            text.removeFirst(prefix.count)
        }
        if text.hasSuffix("/") { text.removeLast() }
        return text
    }
}

/// The bookmark sources as round Liquid Glass buttons: the chosen one grows
/// sideways into a capsule that also names its source, tinted with the
/// accent. Leading in the browser's sheet, centred in the Share Extension.
struct BookmarkSourceSwitcher: View {
    let sources: [BookmarksSource]
    let selected: BookmarksSource
    let scheme: ColorScheme
    var centered = false
    let onSelect: (BookmarksSource) -> Void

    @Namespace private var glassSpace

    var body: some View {
        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: 10) { row { glassButton($0) } }
        } else {
            row { source in
                Button { choose(source) } label: {
                    label(source)
                        .background(
                            source == selected ? AnyShapeStyle(Palette.accent(scheme)) : AnyShapeStyle(.ultraThinMaterial),
                            in: Capsule()
                        )
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text(BookmarkDestinationNames.sourceTitle(source)))
                .accessibilityAddTraits(source == selected ? .isSelected : [])
            }
        }
    }

    private func row<B: View>(@ViewBuilder _ button: @escaping (BookmarksSource) -> B) -> some View {
        HStack(spacing: 10) {
            if centered { Spacer(minLength: 0) }
            ForEach(sources, id: \.self) { button($0) }
            Spacer(minLength: 0)
        }
    }

    @available(iOS 26.0, *)
    private func glassButton(_ source: BookmarksSource) -> some View {
        let on = source == selected
        return Button { choose(source) } label: {
            label(source)
                .glassEffect(
                    on ? .regular.tint(Palette.accent(scheme)).interactive() : .regular.interactive(),
                    in: .capsule
                )
                .glassEffectID(source, in: glassSpace)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(BookmarkDestinationNames.sourceTitle(source)))
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func label(_ source: BookmarksSource) -> some View {
        let on = source == selected
        return HStack(spacing: 8) {
            BookmarkSourceIcon(source: source, size: 18)
            if on {
                Text(BookmarkDestinationNames.shortTitle(source))
                    .font(.body.weight(.semibold))
                    .lineLimit(1)
                    .fixedSize()
                    .transition(.asymmetric(
                        insertion: .opacity.combined(with: .scale(scale: 0.6, anchor: .leading)),
                        removal: .opacity
                    ))
            }
        }
        .foregroundStyle(on ? Palette.onAccent(scheme) : Palette.ink(scheme))
        .padding(.horizontal, on ? 18 : 0)
        .frame(minWidth: 48, minHeight: 48)
        .contentShape(Capsule())
    }

    private func choose(_ source: BookmarksSource) {
        guard source != selected else { return }
        UISelectionFeedbackGenerator().selectionChanged()
        withAnimation(.bouncy(duration: 0.4, extraBounce: 0.08)) { onSelect(source) }
    }
}

/// A source's folders as the drawer's bookmarks page draws them: one card
/// whose first row is the source's top level, open folders as nested cards
/// inside it (`BookmarksPageView.folderCard`).
///
/// Opening and choosing are separate: a tap on a folder opens or closes it,
/// the round mark on the right chooses it. The folders above the chosen one
/// start open; a closed one that holds the choice tints its icon.
struct BookmarkFolderPicker: View {
    let destination: BookmarkDestination
    let trees: [BookmarksSource: [BookmarkNode]]
    let scheme: ColorScheme
    let onSelect: (BookmarkDestination) -> Void

    @State private var expanded: Set<String> = []

    static let cardRadius: CGFloat = 20
    static func cardFill(_ scheme: ColorScheme) -> Color {
        Palette.ink(scheme).opacity(scheme == .dark ? 0.07 : 0.045)
    }

    private static let rowHeight: CGFloat = 50
    private static let rowPadding: CGFloat = 14
    private static let levelIndent: CGFloat = 14
    private static let cardBottom: CGFloat = 6
    private static let cardTrailingStep: CGFloat = 8
    private static let rootID = "\u{0}root"

    private var folderTree: [FolderTreeNode] {
        FolderTreeNode.tree(in: trees[destination.source] ?? [], source: destination.source)
    }

    private var ancestorIDs: Set<String> {
        Self.ancestors(of: destination.folderId, in: folderTree)
    }

    private static func ancestors(of folderId: String?, in tree: [FolderTreeNode]) -> Set<String> {
        guard let folderId else { return [] }
        return Set((FolderTreeNode.path(to: folderId, in: tree) ?? []).dropLast().map(\.id))
    }

    var body: some View {
        // The tree and the chosen folder's ancestors, once per render: the
        // rows read them instead of walking the tree each.
        let tree = folderTree
        let ancestors = Self.ancestors(of: destination.folderId, in: tree)
        folderCard(
            FolderTreeNode(
                id: Self.rootID,
                name: BookmarkDestinationNames.sourceTitle(destination.source),
                children: tree
            ),
            level: 0,
            ancestors: ancestors
        )
        .animation(.snappy(duration: 0.28), value: expanded)
        .animation(.snappy(duration: 0.2), value: destination)
        .onAppear { expanded.formUnion(ancestorIDs) }
        // The Share Extension's trees arrive after it appears.
        .onChange(of: trees) { _, _ in expanded.formUnion(ancestorIDs) }
        .onChange(of: destination.source) { _, _ in expanded = ancestorIDs }
    }

    private func folderCard(_ node: FolderTreeNode, level: Int, ancestors: Set<String>) -> AnyView {
        let isRoot = node.id == Self.rootID
        let isOpen = isRoot || (expanded.contains(node.id) && !node.children.isEmpty)
        let margin: CGFloat = isRoot ? 0 : 2
        let insets = Self.cardInsets(level: level)
        return AnyView(
            VStack(alignment: .leading, spacing: 0) {
                row(node, level: level, isOpen: isOpen, isRoot: isRoot, ancestors: ancestors)
                if isOpen {
                    ForEach(node.children) { child in
                        folderCard(child, level: level + 1, ancestors: ancestors)
                    }
                }
            }
            .padding(.bottom, isOpen ? Self.cardBottom + 2 * margin : 0)
            .background(alignment: .top) {
                RoundedRectangle(
                    cornerRadius: isRoot ? Self.cardRadius : Self.cardRadius - 4 - CGFloat(min(level, 3)),
                    style: .continuous
                )
                .fill(Self.cardFill(scheme))
                .padding(.top, -margin)
                .padding(.bottom, 2 * margin)
                .padding(.leading, insets.leading)
                .padding(.trailing, insets.trailing)
                .opacity(isOpen ? 1 : 0)
            }
        )
    }

    private static func cardInsets(level: Int) -> (leading: CGFloat, trailing: CGFloat) {
        guard level > 0 else { return (0, 0) }
        let step = CGFloat(level - 1)
        return (8 + step * levelIndent, 8 + step * cardTrailingStep)
    }

    private func row(_ node: FolderTreeNode, level: Int, isOpen: Bool, isRoot: Bool, ancestors: Set<String>) -> some View {
        let chosen = isRoot ? destination.folderId == nil : destination.folderId == node.id
        let holdsChoice = !isOpen && ancestors.contains(node.id)
        let canOpen = !isRoot && !node.children.isEmpty
        return HStack(spacing: 0) {
            Button {
                if canOpen { toggle(node) } else { choose(node, isRoot: isRoot) }
            } label: {
                HStack(spacing: 14) {
                    Group {
                        if isRoot {
                            BookmarkSourceIcon(source: destination.source, size: 19)
                        } else {
                            Image(systemName: isOpen ? "folder.fill" : "folder")
                                .font(.system(size: 20, weight: .regular))
                        }
                    }
                    .foregroundStyle(holdsChoice ? Palette.accent(scheme) : Palette.ink(scheme).opacity(0.7))
                    .frame(width: 28, height: 28)
                    HStack(spacing: 6) {
                        Text(node.name)
                            .font(.body.weight(.semibold))
                            .foregroundStyle(Palette.ink(scheme))
                            .lineLimit(1)
                        if canOpen {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundStyle(Palette.ink(scheme).opacity(0.3))
                                .rotationEffect(.degrees(isOpen ? 90 : 0))
                        }
                    }
                    Spacer(minLength: 8)
                }
                .padding(.leading, Self.rowPadding + CGFloat(level) * Self.levelIndent)
                .frame(height: Self.rowHeight)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text(node.name))
            .accessibilityHint(Text(verbatim: canOpen ? (isOpen ? "Closes the folder" : "Opens the folder") : ""))

            // The choice: its own target, so opening a folder never picks it.
            Button { choose(node, isRoot: isRoot) } label: {
                Image(systemName: chosen ? "checkmark.circle.fill" : "circle")
                    .font(.system(size: 22, weight: chosen ? .semibold : .light))
                    .foregroundStyle(chosen ? Palette.accent(scheme) : Palette.ink(scheme).opacity(0.28))
                    .contentTransition(.symbolEffect(.replace))
                    .frame(width: 52, height: Self.rowHeight)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.trailing, 2 + (level > 0 ? 8 + CGFloat(level - 1) * Self.cardTrailingStep : 0))
            .accessibilityLabel(Text(verbatim: "Save in \(node.name)"))
            .accessibilityAddTraits(chosen ? .isSelected : [])
        }
    }

    private func toggle(_ node: FolderTreeNode) {
        withAnimation(.snappy(duration: 0.28)) {
            if expanded.contains(node.id) { expanded.remove(node.id) } else { expanded.insert(node.id) }
        }
    }

    private func choose(_ node: FolderTreeNode, isRoot: Bool) {
        let next = BookmarkDestination(source: destination.source, folderId: isRoot ? nil : node.id)
        guard next != destination else { return }
        UISelectionFeedbackGenerator().selectionChanged()
        withAnimation(.snappy(duration: 0.24)) { onSelect(next) }
    }
}

/// A folder of a bookmark source with its subfolders, for
/// `BookmarkFolderPicker`. Mirrors `BookmarkDestinationNames.folders`:
/// Zen's Mobile Bookmarks is the root, the synthetic `unfiled` is skipped.
struct FolderTreeNode: Identifiable, Hashable {
    let id: String
    let name: String
    let children: [FolderTreeNode]

    static func tree(in tree: [BookmarkNode], source: BookmarksSource) -> [FolderTreeNode] {
        var visited = Set<String>()
        func build(_ nodes: [BookmarkNode]) -> [FolderTreeNode] {
            var out: [FolderTreeNode] = []
            for node in nodes where node.kind == .folder && visited.insert(node.id).inserted {
                if node.isSynthetic {
                    out += build(node.children)
                    continue
                }
                out.append(FolderTreeNode(
                    id: node.id,
                    name: BookmarkDestinationNames.folderName(node),
                    children: build(node.children)
                ))
            }
            return out
        }
        switch source {
        case .local:
            return build(tree)
        case .zen:
            var out: [FolderTreeNode] = []
            if let mobile = tree.first(where: { $0.id == "mobile" }) {
                out += build(mobile.children)
            }
            out += build(tree.filter { $0.id != "mobile" })
            return out
        }
    }

    /// The folders from the outermost one down to `id`, or nil.
    static func path(to id: String, in nodes: [FolderTreeNode]) -> [FolderTreeNode]? {
        for node in nodes {
            if node.id == id { return [node] }
            if let rest = path(to: id, in: node.children) { return [node] + rest }
        }
        return nil
    }

    static func find(_ id: String, in nodes: [FolderTreeNode]) -> FolderTreeNode? {
        for node in nodes {
            if node.id == id { return node }
            if let found = find(id, in: node.children) { return found }
        }
        return nil
    }
}

/// A bookmark source's mark: the bookmark for the app's own bookmarks, a
/// plain ring for Zen's (Zen's logo is not ours to use).
struct BookmarkSourceIcon: View {
    let source: BookmarksSource
    var size: CGFloat = 17

    static func symbol(_ source: BookmarksSource) -> String {
        switch source {
        case .local: return "bookmark"
        case .zen: return "circle.circle"
        }
    }

    var body: some View {
        Image(systemName: Self.symbol(source))
            .font(.system(size: size, weight: .medium))
    }
}

/// A round icon button in the system's glass: Liquid Glass on iOS 26, a
/// material circle before.
struct GlassIconButton: View {
    let systemName: String
    var prominent = false
    let scheme: ColorScheme
    let label: LocalizedStringKey
    let action: () -> Void

    var body: some View {
        if #available(iOS 26.0, *) {
            Group {
                if prominent {
                    Button(action: action) { glyph }
                        .buttonStyle(.glassProminent)
                        .tint(Palette.accent(scheme))
                } else {
                    Button(action: action) { glyph }
                        .buttonStyle(.glass)
                }
            }
            .buttonBorderShape(.circle)
            .accessibilityLabel(Text(label))
        } else {
            Button(action: action) {
                glyph
                    .padding(8)
                    .background(
                        prominent ? AnyShapeStyle(Palette.accent(scheme)) : AnyShapeStyle(.ultraThinMaterial),
                        in: Circle()
                    )
            }
            .buttonStyle(PressedButtonStyle())
            .accessibilityLabel(Text(label))
        }
    }

    /// Toolbar size: the glyph and its glass come to the system's 44pt.
    private var glyph: some View {
        Image(systemName: systemName)
            .font(.system(size: 17, weight: .medium))
            .foregroundStyle(prominent ? Palette.onAccent(scheme) : Palette.ink(scheme))
            .frame(width: 28, height: 28)
    }
}
