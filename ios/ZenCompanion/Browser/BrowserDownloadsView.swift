import QuickLook
import SwiftUI
import UIKit

/// The browser's downloads: the files still arriving, then every download it
/// has finished, newest first. A saved file opens in Quick Look; a record whose
/// file is gone says so and leads back to the page it came from instead.
struct BrowserDownloadsView: View {
    /// Opens a page a download came from: in the page behind the sheet, or in
    /// a new one when there is none.
    var onOpen: (URL) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @State private var confirmClear = false
    @State private var previewURL: URL?
    /// The saved files found when the list appeared, by record.
    @State private var availableFiles: [UUID: URL] = [:]
    /// The file whose security-scoped access the preview is holding.
    @State private var accessedFile: URL?

    private var downloads: BrowserDownloads { .shared }
    private var store: BrowserDownloadHistoryStore { .shared }

    private var activeTasks: [BrowserDownloadTask] {
        downloads.tasks.filter(\.isActive)
    }

    private var showsNothing: Bool {
        activeTasks.isEmpty && store.records.isEmpty
    }

    var body: some View {
        NavigationStack {
            content
                .background(Palette.background(scheme).ignoresSafeArea())
                .navigationTitle(Text("browser.downloads.title"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) {
                        Button {
                            confirmClear = true
                        } label: {
                            Text("browser.downloads.clear")
                        }
                        .disabled(store.records.isEmpty)
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        ToolbarIconButton(systemName: "xmark", accessibilityKey: "common.done") {
                            dismiss()
                        }
                    }
                }
                .confirmationDialog(
                    Text("browser.downloads.clear_title"),
                    isPresented: $confirmClear,
                    titleVisibility: .visible
                ) {
                    Button(role: .destructive) {
                        store.removeAll()
                    } label: {
                        Text("browser.downloads.clear")
                    }
                } message: {
                    Text("browser.downloads.clear_message")
                }
                .quickLookPreview($previewURL)
                .onAppear(perform: checkAvailability)
                .onChange(of: store.records) { _, _ in checkAvailability() }
                .onChange(of: previewURL) { _, url in
                    guard url == nil else { return }
                    releaseAccess()
                }
                .onDisappear(perform: releaseAccess)
        }
    }

    @ViewBuilder
    private var content: some View {
        if showsNothing {
            emptyState
        } else {
            // A List, not a stack of cards: the swipe to delete a record is the
            // system's own, and only a List has it.
            List {
                if !activeTasks.isEmpty {
                    Section {
                        ForEach(activeTasks) { task in
                            activeRow(task)
                        }
                    }
                }
                if !store.records.isEmpty {
                    Section {
                        ForEach(store.records) { record in
                            recordRow(record)
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
        }
    }

    private func activeRow(_ task: BrowserDownloadTask) -> some View {
        HStack(spacing: 12) {
            Image(systemName: "arrow.down.circle")
                .font(.system(size: 20, weight: .regular))
                .frame(width: 26)
                .foregroundStyle(Palette.ink(scheme).opacity(0.55))
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: task.fileName)
                    .zenFont(15.5, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme))
                    .lineLimit(1)
                    .truncationMode(.middle)
                Text(verbatim: activeDetail(task))
                    .zenFont(12, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                    .lineLimit(1)
            }
            Spacer(minLength: 8)
            Button {
                BrowserDownloads.shared.cancel(taskIDs: [task.id])
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                    .frame(width: 26, height: 26)
                    .background(Circle().fill(Palette.ink(scheme).opacity(0.1)))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("browser.download.cancel"))
        }
        .padding(.vertical, 3)
        .listRowBackground(Palette.lift(scheme))
        .listRowSeparatorTint(Palette.ink(scheme).opacity(0.12))
    }

    private func activeDetail(_ task: BrowserDownloadTask) -> String {
        switch task.stage {
        case .fetching:
            guard let fraction = task.fraction else {
                return String(localized: "browser.downloads.downloading")
            }
            return BrowserDownloadCapsule.percentLabel(fraction)
        case .choosingFolder:
            return String(localized: "browser.downloads.waiting_folder")
        case .saved, .failed:
            return ""
        }
    }

    private func recordRow(_ record: BrowserDownloadRecord) -> some View {
        Button {
            open(record)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: Self.symbol(for: record.outcome))
                    .font(.system(size: 18, weight: .regular))
                    .frame(width: 26)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                VStack(alignment: .leading, spacing: 1) {
                    Text(verbatim: record.fileName)
                        .zenFont(15.5, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                        .lineLimit(1)
                        .truncationMode(.middle)
                    Text(verbatim: secondaryText(record))
                        .zenFont(12, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(.vertical, 3)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .listRowBackground(Palette.lift(scheme))
        .listRowSeparatorTint(Palette.ink(scheme).opacity(0.12))
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
            Button(role: .destructive) {
                store.remove(id: record.id)
            } label: {
                Label {
                    Text("browser.downloads.delete")
                } icon: {
                    Image(systemName: "trash")
                }
            }
        }
        .contextMenu {
            if let file = availableFiles[record.id] {
                Button {
                    showInFiles(file)
                } label: {
                    Label {
                        Text("browser.downloads.show_in_files")
                    } icon: {
                        Image(systemName: "folder")
                    }
                }
            }
        }
        .accessibilityHint(Text(verbatim: record.pageAddress?.absoluteString ?? ""))
    }

    /// The same three marks the Android list uses: a file, a warning, a stop.
    private static func symbol(for outcome: BrowserDownloadRecord.Outcome) -> String {
        switch outcome {
        case .saved: "doc"
        case .failed: "exclamationmark.triangle"
        case .cancelled: "xmark.circle"
        }
    }

    /// The line under a name: the host, the size and the time, and the status
    /// word when the download did not end as a file.
    private func secondaryText(_ record: BrowserDownloadRecord) -> String {
        var parts: [String] = []
        switch record.outcome {
        case .saved:
            if availableFiles[record.id] == nil {
                parts.append(String(localized: "browser.downloads.not_found"))
            }
        case .failed:
            let failed = String(localized: "browser.downloads.failed")
            if let reason = record.failureReason, !reason.isEmpty {
                parts.append("\(failed) · \(reason)")
            } else {
                parts.append(failed)
            }
        case .cancelled:
            parts.append(String(localized: "browser.downloads.cancelled"))
        }
        if let host = record.host { parts.append(host) }
        if record.outcome == .saved, record.byteCount >= 0 {
            parts.append(ByteCountFormatter.string(fromByteCount: record.byteCount, countStyle: .file))
        }
        parts.append(record.finishedAt.formatted(.relative(presentation: .named)))
        return parts.joined(separator: " · ")
    }

    /// A file that is still there opens where it is; anything else goes back to
    /// the page it came from, which is all the list can offer.
    private func open(_ record: BrowserDownloadRecord) {
        if let file = availableFiles[record.id] {
            if file.startAccessingSecurityScopedResource() {
                accessedFile = file
            }
            previewURL = file
            return
        }
        guard let page = record.pageAddress else { return }
        onOpen(page)
        dismiss()
    }

    /// Whether each saved record's bookmark still leads to a file. Worked out
    /// when the list appears and after it changes, not on every row draw.
    private func checkAvailability() {
        var found: [UUID: URL] = [:]
        for record in store.records where record.outcome == .saved {
            guard let file = fileURL(for: record) else { continue }
            let access = file.startAccessingSecurityScopedResource()
            let exists = FileManager.default.fileExists(atPath: file.path)
            if access { file.stopAccessingSecurityScopedResource() }
            if exists { found[record.id] = file }
        }
        availableFiles = found
    }

    private func fileURL(for record: BrowserDownloadRecord) -> URL? {
        guard let bookmark = record.bookmark else { return nil }
        var stale = false
        return try? URL(
            resolvingBookmarkData: bookmark,
            options: [],
            relativeTo: nil,
            bookmarkDataIsStale: &stale
        )
    }

    private func releaseAccess() {
        guard let file = accessedFile else { return }
        file.stopAccessingSecurityScopedResource()
        accessedFile = nil
    }

    /// Files' own scheme, which shows the folder that holds the file.
    private func showInFiles(_ file: URL) {
        let path = file.path.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? file.path
        guard let link = URL(string: "shareddocuments://" + path) else { return }
        UIApplication.shared.open(link)
    }

    private var emptyState: some View {
        VStack(spacing: 10) {
            Image(systemName: "arrow.down.circle")
                .font(.system(size: 30, weight: .medium))
                .foregroundStyle(Palette.ink(scheme).opacity(0.3))
            VStack(spacing: 4) {
                Text("browser.downloads.empty")
                    .zenFont(15, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                Text("browser.downloads.empty_message")
                    .zenFont(13, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.4))
            }
            .multilineTextAlignment(.center)
            .padding(.horizontal, 32)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
