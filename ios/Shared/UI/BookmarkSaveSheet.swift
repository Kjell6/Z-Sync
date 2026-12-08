import SwiftUI

/// Where a bookmark goes, as one small native sheet: a navigation bar with
/// the system's close and confirm buttons (Liquid Glass on iOS 26), then a
/// grouped list with the page's favicon and title, the source as a segmented
/// picker when both are on, and every place of that source, folders stepped
/// in by depth. No nested menus: each place is one tap.
///
/// Used by the browser's Save tile and by the Share Extension.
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

    private var canSave: Bool {
        !isSaving && !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    titleRow
                } footer: {
                    if let error { Text(error) }
                }

                Section {
                    places
                } header: {
                    // The source sits right above its places, as the list's
                    // own header, instead of a section of its own.
                    if sources.count > 1 {
                        sourcePicker
                            .textCase(nil)
                            // Flush with the cards, not the header's text inset.
                            .padding(.horizontal, -16)
                            .padding(.bottom, 8)
                    }
                }
            }
            .listStyle(.insetGrouped)
            // The settings sheet's ground, not the system's grey.
            .scrollContentBackground(.hidden)
            .background(Palette.groupedBackground(scheme).ignoresSafeArea())
            // Tighter than a settings page: three short groups in half a screen.
            .listSectionSpacing(.custom(16))
            .contentMargins(.top, 4, for: .scrollContent)
            .navigationTitle(Text("bookmark.sheet_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { toolbar }
            .disabled(isSaving)
        }
        // The share extension has no app accent: without this the checkmark,
        // the cursor and the segmented control fall back to system blue.
        .tint(Palette.accent(scheme))
    }

    // MARK: - Parts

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
                // The primary action takes the fallback fill; the rest of the
                // sheet keeps the system's look. The glyph takes the on-accent
                // colour itself: the system draws a white check on the tint,
                // which would vanish on the near-white fill of Dark Mode.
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

    private var titleRow: some View {
        HStack(spacing: 12) {
            Favicon(urlString: pageURL, size: 28)
                .frame(width: 30, height: 30)
            VStack(alignment: .leading, spacing: -1) {
                TextField(String(localized: "bookmarks.rename_placeholder"), text: $title, axis: .vertical)
                    .lineLimit(1...3)
                    .disabled(!titleEditable)
                    .submitLabel(.done)
                // The link, small under the title: which page this is.
                if !shownURL.isEmpty {
                    Text(shownURL)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .truncationMode(.middle)
                }
            }
        }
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

    private var sourcePicker: some View {
        Picker(selection: Binding(
            get: { destination.source },
            set: { source in
                guard source != destination.source else { return }
                destination = BookmarkDestination(source: source)
            }
        )) {
            ForEach(sources, id: \.self) { source in
                Text(BookmarkDestinationNames.shortTitle(source)).tag(source)
            }
        } label: {
            EmptyView()
        }
        .pickerStyle(.segmented)
    }

    @ViewBuilder
    private var places: some View {
        let source = destination.source
        let folders = BookmarkDestinationNames.folders(in: trees[source] ?? [], source: source)
        placeRow(
            title: String(localized: "bookmarks.title"),
            symbol: BookmarkSourceIcon.symbol(source),
            depth: 0,
            selected: destination.folderId == nil
        ) {
            destination = BookmarkDestination(source: source)
        }
        ForEach(folders, id: \.id) { folder in
            placeRow(
                title: folder.name,
                symbol: "folder",
                depth: folder.depth + 1,
                selected: destination.folderId == folder.id
            ) {
                destination = BookmarkDestination(source: source, folderId: folder.id)
            }
        }
    }

    private func placeRow(
        title: String,
        symbol: String,
        depth: Int,
        selected: Bool,
        select: @escaping () -> Void
    ) -> some View {
        Button {
            select()
            UISelectionFeedbackGenerator().selectionChanged()
        } label: {
            HStack {
                Label {
                    Text(title)
                        .foregroundStyle(Color.primary)
                        .lineLimit(1)
                } icon: {
                    Image(systemName: symbol)
                        .foregroundStyle(.secondary)
                }
                .padding(.leading, CGFloat(depth) * 18)
                Spacer(minLength: 8)
                if selected {
                    Image(systemName: "checkmark")
                        .fontWeight(.semibold)
                        .foregroundStyle(.tint)
                }
            }
            .contentShape(Rectangle())
        }
        .accessibilityAddTraits(selected ? .isSelected : [])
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
