import SwiftUI
import UIKit

/// The Bookmarks page: the pager's first page, before the first space, and
/// the same page as a sheet when there is no pager (signed out, no spaces).
///
/// Layout follows the main app rather than the Essentials grid: a page title
/// like a space's, plain TabRow-like rows at 20pt insets, and hairline
/// separators between them.
struct BookmarksPageView: View {
    let scheme: ColorScheme
    /// Opens a bookmark in the mini-browser, the same way a tab row does.
    var onOpen: (BookmarkRow) -> Void = { _ in }
    /// Shown as a sheet: the page gets a Done button and its own background.
    var onClose: (() -> Void)? = nil
    /// The pager's page draws over the shared blended background; the sheet
    /// draws the app's own page surface (not bare paper: dark mode shows the
    /// same neutral the rest of the app's pages use).
    var drawsBackground = false
    /// The page is the one on screen: Zen refreshes from the network only
    /// then, like Android's `isActive`. The sheet is always active.
    var isActive = true

    @State private var model: BookmarksModel
    @Environment(\.scenePhase) private var scenePhase

    @State private var renameRow: BookmarkRow?
    @State private var renameDraft = ""
    @State private var isAddingFolder = false
    @State private var folderDraft = ""

    init(
        model: BookmarksModel,
        scheme: ColorScheme,
        onOpen: @escaping (BookmarkRow) -> Void = { _ in },
        onClose: (() -> Void)? = nil,
        drawsBackground: Bool = false,
        isActive: Bool = true
    ) {
        _model = State(initialValue: model)
        self.scheme = scheme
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

            if model.loading && model.rows.isEmpty {
                ProgressView()
                    .controlSize(.large)
                    .tint(Palette.coral(scheme))
                    .frame(maxWidth: .infinity)
                    .padding(.top, 60)
            } else if model.showsEmptyState {
                emptyState
            } else {
                rows
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background {
            if drawsBackground {
                Palette.background(scheme).ignoresSafeArea()
            }
        }
        .task(id: isActive) { await model.setActive(isActive) }
        // The page left the screen (pager, sheet dismissed): Zen must not
        // fetch for it any more.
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
            // The icon occupies the same 28pt leading slot and 12pt gap as a
            // tab row's favicon, so header and rows share one text column.
            if model.canGoBack {
                Button {
                    model.goBack()
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                        .frame(width: 28, height: 28)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
                .accessibilityLabel(Text("common.back"))
            } else {
                Image(systemName: "bookmark")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme))
                    .frame(width: 28, height: 28)
            }

            VStack(alignment: .leading, spacing: 1) {
                Text(model.folderTitle ?? String(localized: "bookmarks.title"))
                    .zenFont(20, weight: .bold, design: .rounded)
                    .tracking(-0.3)
                    .foregroundStyle(Palette.ink(scheme))
                    .lineLimit(1)
                if model.folderTitle == nil {
                    Text(model.sourceCaption)
                        .zenFont(12, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.45))
                }
            }

            Spacer(minLength: 0)

            if model.isLocal {
                Menu {
                    Button {
                        folderDraft = ""
                        isAddingFolder = true
                    } label: {
                        Label(String(localized: "bookmarks.new_folder"), systemImage: "folder.badge.plus")
                    }
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                        .frame(width: 28, height: 28)
                        .contentShape(Rectangle())
                }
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

    // MARK: - Rows

    private var rows: some View {
        ScrollView(.vertical, showsIndicators: false) {
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(model.rows) { row in
                    if row.kind == .separator {
                        Rectangle()
                            .fill(Palette.ink(scheme).opacity(0.2))
                            .frame(height: 1)
                            .padding(.vertical, 8)
                            .padding(.horizontal, 20)
                            .contentShape(Rectangle())
                            // A separator is a kept record §7.6 allows deleting;
                            // it has no rename, open or move action.
                            .contextMenu { menu(for: row) }
                            .accessibilityElement()
                            .accessibilityLabel(Text(row.title.isEmpty
                                ? String(localized: "bookmarks.untitled")
                                : row.title))
                    } else {
                        rowView(row)
                        if row.id != model.rows.last?.id {
                            Rectangle()
                                .fill(Palette.separator(scheme))
                                .frame(height: 0.5)
                                .padding(.leading, 60)
                                .padding(.trailing, 20)
                        }
                    }
                }
            }
            .padding(.top, 4)
            .padding(.bottom, 10)
        }
        .scrollBounceBehavior(.always, axes: .vertical)
        .refreshable { await model.refresh() }
    }

    private func rowView(_ row: BookmarkRow) -> some View {
        Button {
            if row.isFolder { model.enter(row) } else { onOpen(row) }
        } label: {
            HStack(spacing: 12) {
                icon(for: row)
                Text(row.title.isEmpty ? String(localized: "bookmarks.untitled") : row.title)
                    .zenFont(17, weight: .medium)
                    .foregroundStyle(Palette.ink(scheme))
                    .lineLimit(1)
                Spacer(minLength: 0)
                if row.isFolder {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(Palette.ink(scheme).opacity(0.3))
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 9)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .contextMenu { menu(for: row) }
        .accessibilityLabel(Text(row.title.isEmpty
            ? String(localized: "bookmarks.untitled")
            : row.title))
        .accessibilityHint(Text(row.url ?? ""))
    }

    @ViewBuilder
    private func icon(for row: BookmarkRow) -> some View {
        if row.isFolder {
            ZenFolderSidebarIcon(isExpanded: false, scheme: scheme)
                .frame(width: 28, height: 28)
        } else if let url = row.url {
            Favicon(urlString: url, size: 28)
        } else {
            Image(systemName: "bookmark")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                .frame(width: 28, height: 28)
        }
    }

    // MARK: - Menus

    @ViewBuilder
    private func menu(for row: BookmarkRow) -> some View {
        if row.kind != .separator {
            if !row.isFolder {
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
            // Zen folders are read-only; Zen bookmarks may still be renamed
            // and deleted. Local folders and bookmarks are fully editable.
            let editable = row.isFolder ? model.isLocal : true
            if !row.isRoot && editable {
                Button {
                    renameDraft = row.title
                    renameRow = row
                } label: {
                    Label(String(localized: "bookmarks.rename"), systemImage: "pencil")
                }
            }
            if model.isLocal {
                Menu {
                    ForEach(model.moveDestinations(for: row.id)) { destination in
                        Button {
                            model.move(id: row.id, toParent: destination.id.isEmpty ? nil : destination.id)
                        } label: {
                            Text(destination.title)
                        }
                    }
                } label: {
                    Label(String(localized: "bookmarks.move"), systemImage: "folder")
                }
            }
        }
        // §7.6 rule 6: a kept bookmark or separator may be deleted; roots and
        // folders never can.
        let deletable = !row.isRoot && (row.isFolder ? model.isLocal : true)
        if deletable {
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
        // Inside a folder the top-level copy is wrong: nothing is "yet" about
        // an empty folder the reader just opened (Android: inFolder).
        let inFolder = model.folderTitle != nil
        return VStack(spacing: 8) {
            Text(inFolder ? "bookmarks.folder_empty_title" : "bookmarks.empty_title")
                .zenFont(17, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.ink(scheme))
            Text(inFolder ? "bookmarks.folder_empty_body" : "bookmarks.empty_body")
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
